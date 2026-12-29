package com.neko.neuecode.data.repository

import com.neko.neuecode.data.remote.enrollment.EnrollmentEndpoint
import com.neko.neuecode.data.remote.enrollment.EnrollmentEnvelope
import com.neko.neuecode.data.remote.enrollment.EnrollmentHttpClient
import com.neko.neuecode.data.remote.enrollment.EnrollmentNotOpenException
import com.neko.neuecode.data.remote.enrollment.EnrollmentPayloadParser
import com.neko.neuecode.data.remote.enrollment.EnrollmentProtocolException
import com.neko.neuecode.data.remote.enrollment.EnrollmentRequestBody
import com.neko.neuecode.data.remote.enrollment.EnrollmentSession
import com.neko.neuecode.data.remote.enrollment.EnrollmentSessionExpiredException
import com.neko.neuecode.data.remote.enrollment.EnrollmentSessionSignal
import com.neko.neuecode.data.remote.enrollment.EnrollmentSessionStore
import com.neko.neuecode.data.remote.enrollment.EnrollmentTiming
import com.neko.neuecode.data.remote.enrollment.EnrollmentTransportException
import com.neko.neuecode.domain.enrollment.EnrollmentAction
import com.neko.neuecode.domain.enrollment.EnrollmentCatalogPage
import com.neko.neuecode.domain.enrollment.EnrollmentClassTypes
import com.neko.neuecode.domain.enrollment.EnrollmentCourse
import com.neko.neuecode.domain.enrollment.EnrollmentOutcome
import com.neko.neuecode.domain.enrollment.EnrollmentResponseClassifier
import com.neko.neuecode.domain.enrollment.EnrollmentSelectedCourse
import com.neko.neuecode.domain.enrollment.EnrollmentSelectedSource
import com.neko.neuecode.domain.enrollment.EnrollmentSessionMeta
import kotlinx.coroutines.delay
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 选课仓库：按《东北大学选课系统 API 文档》封装读接口（列表/刷新/已选）和写接口（选课/投放权重/撤回）。
 * 只做事、不猜结果：写接口的响应交给 [EnrollmentResponseClassifier] 归类，权重与撤回会回读已选确认。
 */
@Singleton
class EnrollmentRepository @Inject constructor(
    private val http: EnrollmentHttpClient,
    private val sessionStore: EnrollmentSessionStore,
) {
    internal var timing: EnrollmentTiming = EnrollmentTiming()

    fun meta(): EnrollmentSessionMeta? = sessionStore.meta()

    fun hasSession(): Boolean = sessionStore.current() != null

    fun clearSession() = sessionStore.clear()

    fun storeSession(session: EnrollmentSession) = sessionStore.replace(session)

    // ---------------------------------------------------------------- 读接口

    /** 刷新官网课程缓存；失败按文档降级为继续读列表（会话失效与未开放仍然抛出）。 */
    suspend fun refreshCache() {
        val session = sessionStore.current() ?: return
        val res = http.post(EnrollmentEndpoint.REFRESH, session.headers, EnrollmentRequestBody.Json())
        if (res.httpCode == 429 || res.httpCode in 500..599) return
        val env = runCatching { EnrollmentPayloadParser.envelope(res.body) }.getOrNull() ?: return
        if (env.code != 200) {
            when (val outcome = EnrollmentResponseClassifier.classify(EnrollmentAction.READ, res.httpCode, env.code, env.message)) {
                is EnrollmentOutcome.SessionExpired -> throw EnrollmentSessionExpiredException(
                    EnrollmentSessionSignal.BUSINESS_MESSAGE, outcome.message,
                )
                is EnrollmentOutcome.NotOpen -> throw EnrollmentNotOpenException(outcome.message)
                else -> Unit
            }
        }
    }

    suspend fun loadCatalog(
        clazzType: String,
        pageNumber: Int = 1,
        pageSize: Int = DEFAULT_PAGE_SIZE,
    ): EnrollmentCatalogPage {
        require(pageNumber > 0) { "pageNumber must be positive" }
        val session = requireSession()
        val fields = linkedMapOf<String, Any?>(
            "teachingClassType" to clazzType,
            "pageNumber" to pageNumber,
            "pageSize" to pageSize,
            "orderBy" to "",
        )
        if (clazzType != EnrollmentClassTypes.ALL && session.meta.campus.isNotBlank()) {
            fields["campus"] = session.meta.campus
        }
        val env = postJson(session, EnrollmentEndpoint.CATALOG, EnrollmentRequestBody.Json(fields))
        return EnrollmentPayloadParser.parseCatalogPage(env.data, pageNumber, pageSize)
    }

    /** 三个已选接口串行读取并去重合并；单个接口普通失败不打断，全部失败才抛出。 */
    suspend fun loadSelected(): List<EnrollmentSelectedCourse> {
        val session = requireSession()
        val merged = linkedMapOf<String, EnrollmentSelectedCourse>()
        var successes = 0
        var sessionFailure: EnrollmentSessionExpiredException? = null
        var notOpenFailure: EnrollmentNotOpenException? = null
        var lastFailure: Throwable? = null
        for (source in EnrollmentSelectedSource.entries) {
            try {
                val env = postJson(session, endpointFor(source), EnrollmentRequestBody.Json())
                EnrollmentPayloadParser.parseSelected(env.data, source).forEach { course ->
                    val existing = merged[course.clazzId]
                    merged[course.clazzId] = if (existing == null) course
                    else EnrollmentPayloadParser.preferSelected(existing, course)
                }
                successes++
            } catch (error: EnrollmentSessionExpiredException) {
                // 只有一个来源返回「像掉线」的信号时先记下来：另两个来源正常就按局部失败处理，
                // 不至于因为一个分类的跳转把整个会话判死、触发自动刷新死循环。
                sessionFailure = error
            } catch (error: EnrollmentNotOpenException) {
                notOpenFailure = error
            } catch (error: Exception) {
                lastFailure = error
            }
        }
        if (successes == 0) {
            sessionFailure?.let { throw it }
            notOpenFailure?.let { throw it }
            if (lastFailure != null) throw lastFailure
        }
        return merged.values.toList()
    }

    // ---------------------------------------------------------------- 写接口

    /** 先到先得选课（clazz/add）。200 只代表入队。 */
    suspend fun submitSelect(course: EnrollmentCourse): EnrollmentOutcome {
        val session = sessionStore.current() ?: return EnrollmentOutcome.Failed("请先打开选课官网同步当前轮次")
        val fields = linkedMapOf(
            "clazzType" to course.clazzType,
            "clazzId" to course.clazzId,
            "secretVal" to course.secretVal,
        )
        return postAction(session, EnrollmentEndpoint.ADD, EnrollmentAction.SELECT, fields)
    }

    /**
     * 投放/修改权重：refresh → 重新读取已选拿最新 secretVal → weightAdd → 轮询已选确认 TRQZ。
     */
    suspend fun changeWeight(clazzId: String, target: Int): EnrollmentOutcome {
        val session = sessionStore.current() ?: return EnrollmentOutcome.Failed("请先打开选课官网同步当前轮次")
        return try {
            refreshCache()
            val fresh = loadSelected().firstOrNull { it.clazzId == clazzId }
                ?: return EnrollmentOutcome.Failed("已选列表里找不到这门课，可能已被撤回或官网状态已变化")
            if (!fresh.weightEditable(session.meta)) {
                return EnrollmentOutcome.Failed("当前轮次或官网状态不允许调权")
            }
            val fields = linkedMapOf(
                "clazzType" to fresh.clazzType,
                "clazzId" to fresh.clazzId,
                "secretVal" to fresh.secretVal,
                "testClazzId" to fresh.testClazzId,
                "weight" to target.toString(),
            )
            val outcome = retryTransient {
                postAction(session, EnrollmentEndpoint.WEIGHT_ADD, EnrollmentAction.WEIGHT_ADD, fields)
            }
            if (outcome !is EnrollmentOutcome.Success) return outcome
            confirmWeight(session, fresh, target)
        } catch (error: EnrollmentSessionExpiredException) {
            EnrollmentOutcome.SessionExpired(error.message ?: "选课登录态已失效")
        } catch (error: EnrollmentNotOpenException) {
            EnrollmentOutcome.NotOpen(error.message ?: "当前不在选课时段")
        } catch (error: IOException) {
            EnrollmentOutcome.Failed(error.message?.takeIf { it.isNotBlank() } ?: "网络异常，请稍后重试")
        }
    }

    /** 撤回已投权重（del）：refresh → 重新读取已选 → del → 轮询确认该课程从已选消失。 */
    suspend fun withdrawWeight(clazzId: String): EnrollmentOutcome {
        val session = sessionStore.current() ?: return EnrollmentOutcome.Failed("请先打开选课官网同步当前轮次")
        return try {
            refreshCache()
            val fresh = loadSelected().firstOrNull { it.clazzId == clazzId }
                ?: return EnrollmentOutcome.Success("这门课已不在已选列表中")
            if (!fresh.weightEditable(session.meta)) {
                return EnrollmentOutcome.Failed("当前轮次或官网状态不允许撤回")
            }
            val source = if (fresh.clazzType.equals("XGKC", ignoreCase = true)) "xgxkyx" else "fakcyx"
            val fields = linkedMapOf(
                "clazzType" to fresh.clazzType,
                "clazzId" to fresh.clazzId,
                "secretVal" to fresh.secretVal,
                "source" to source,
            )
            val outcome = retryTransient {
                postAction(session, EnrollmentEndpoint.DEL, EnrollmentAction.WITHDRAW, fields)
            }
            if (outcome !is EnrollmentOutcome.Success && outcome !is EnrollmentOutcome.AlreadyWithdrawn) return outcome
            confirmWithdrawn(session, fresh)
        } catch (error: EnrollmentSessionExpiredException) {
            EnrollmentOutcome.SessionExpired(error.message ?: "选课登录态已失效")
        } catch (error: EnrollmentNotOpenException) {
            EnrollmentOutcome.NotOpen(error.message ?: "当前不在选课时段")
        } catch (error: IOException) {
            EnrollmentOutcome.Failed(error.message?.takeIf { it.isNotBlank() } ?: "网络异常，请稍后重试")
        }
    }

    // ---------------------------------------------------------------- 内部

    private suspend fun confirmWeight(
        session: EnrollmentSession,
        course: EnrollmentSelectedCourse,
        target: Int,
    ): EnrollmentOutcome {
        val endpoint = endpointFor(course.source)
        val attempts = timing.confirmAttempts.coerceAtLeast(1)
        repeat(attempts) { index ->
            if (index > 0) delay(timing.pollIntervalMs)
            val env = postJson(session, endpoint, EnrollmentRequestBody.Json())
            val list = EnrollmentPayloadParser.parseSelected(env.data, course.source)
            val current = list.firstOrNull { it.clazzId == course.clazzId }
                ?: return EnrollmentOutcome.Success("权重请求已接受，但这门课已不在已选列表中，请刷新核对")
            if (current.weight == target) {
                return EnrollmentOutcome.Success("权重已投放并确认：${course.name} → $target 点")
            }
        }
        val seconds = timing.pollIntervalMs * (attempts - 1) / 1000
        return EnrollmentOutcome.Failed("权重请求已接受，但 ${seconds} 秒内未确认到新权重，请刷新已选核对")
    }

    private suspend fun confirmWithdrawn(
        session: EnrollmentSession,
        course: EnrollmentSelectedCourse,
    ): EnrollmentOutcome {
        val endpoint = endpointFor(course.source)
        val attempts = timing.confirmAttempts.coerceAtLeast(1)
        repeat(attempts) { index ->
            if (index > 0) delay(timing.pollIntervalMs)
            val env = postJson(session, endpoint, EnrollmentRequestBody.Json())
            val list = EnrollmentPayloadParser.parseSelected(env.data, course.source)
            if (list.none { it.clazzId == course.clazzId }) {
                return EnrollmentOutcome.Success("已撤回并确认：${course.name}")
            }
        }
        return EnrollmentOutcome.Failed("撤回请求已提交，但未确认到撤回结果，请刷新已选核对")
    }

    private suspend fun retryTransient(block: suspend () -> EnrollmentOutcome): EnrollmentOutcome {
        var outcome = block()
        var attempt = 0
        while (
            (outcome is EnrollmentOutcome.Retryable || outcome is EnrollmentOutcome.RateLimited) &&
            attempt < timing.maxRetries
        ) {
            delay(timing.retryBaseDelayMs shl attempt)
            attempt++
            outcome = block()
        }
        return outcome
    }

    private suspend fun postAction(
        session: EnrollmentSession,
        endpoint: EnrollmentEndpoint,
        action: EnrollmentAction,
        fields: Map<String, String>,
    ): EnrollmentOutcome {
        return try {
            val res = http.post(endpoint, session.headers, EnrollmentRequestBody.Form(fields))
            val env = runCatching { EnrollmentPayloadParser.envelope(res.body) }.getOrNull()
            val outcome = EnrollmentResponseClassifier.classify(action, res.httpCode, env?.code, env?.message.orEmpty())
            if (env == null && outcome is EnrollmentOutcome.Unrecognized) {
                EnrollmentOutcome.Unrecognized("官网返回了非 JSON 响应（HTTP ${res.httpCode}）")
            } else {
                outcome
            }
        } catch (error: EnrollmentSessionExpiredException) {
            EnrollmentOutcome.SessionExpired(error.message ?: "选课登录态已失效")
        } catch (error: IOException) {
            EnrollmentOutcome.Failed(error.message?.takeIf { it.isNotBlank() } ?: "网络异常，请稍后重试")
        }
    }

    private suspend fun postJson(
        session: EnrollmentSession,
        endpoint: EnrollmentEndpoint,
        body: EnrollmentRequestBody = EnrollmentRequestBody.Json(),
    ): EnrollmentEnvelope {
        val res = http.post(endpoint, session.headers, body)
        if (res.httpCode == 429) throw EnrollmentTransportException("官网限流，请稍后重试")
        if (res.httpCode in 500..599) throw EnrollmentTransportException("官网服务繁忙（HTTP ${res.httpCode}）")
        val env = EnrollmentPayloadParser.envelope(res.body)
        if (env.code != 200) {
            when (val outcome = EnrollmentResponseClassifier.classify(EnrollmentAction.READ, res.httpCode, env.code, env.message)) {
                is EnrollmentOutcome.SessionExpired -> throw EnrollmentSessionExpiredException(
                    EnrollmentSessionSignal.BUSINESS_MESSAGE, outcome.message,
                )
                is EnrollmentOutcome.NotOpen -> throw EnrollmentNotOpenException(outcome.message)
                is EnrollmentOutcome.RateLimited -> throw EnrollmentTransportException(outcome.message)
                is EnrollmentOutcome.Retryable -> throw EnrollmentTransportException(outcome.message)
                is EnrollmentOutcome.Success -> Unit
                else -> throw EnrollmentProtocolException(
                    outcome.message.ifBlank { "选课接口返回业务码 ${env.code ?: res.httpCode}" },
                )
            }
        }
        return env
    }

    private fun endpointFor(source: EnrollmentSelectedSource): EnrollmentEndpoint = when (source) {
        EnrollmentSelectedSource.VOLUNTEER -> EnrollmentEndpoint.VOLUNTEER_SELECTED
        EnrollmentSelectedSource.GENERAL -> EnrollmentEndpoint.GENERAL_SELECTED
        EnrollmentSelectedSource.ALL -> EnrollmentEndpoint.ALL_SELECTED
    }

    private fun requireSession(): EnrollmentSession =
        sessionStore.current() ?: throw EnrollmentSessionExpiredException(
            EnrollmentSessionSignal.LOGIN_REDIRECT, "请先打开选课官网同步当前选课轮次",
        )

    companion object {
        const val DEFAULT_PAGE_SIZE = 100
    }
}

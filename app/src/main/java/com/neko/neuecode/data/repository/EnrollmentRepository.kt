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
import com.neko.neuecode.domain.enrollment.EnrollmentBatchMode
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

    /** 写操作/长流程的步骤进度（给界面状态条用）。 */
    var progressListener: ((String) -> Unit)? = null

    private fun report(message: String) {
        progressListener?.invoke(message)
    }

    /** 更新缓存的剩余权重（termWeight）：撤/投成功后由上层按差值调用。 */
    fun updateRemainingWeight(value: Int) {
        val session = sessionStore.current() ?: return
        sessionStore.replace(session.copy(meta = session.meta.copy(remainingWeight = value)))
    }

    /** 当前分类是否支持服务端关键词搜索（官网 searchString 里带 KEY）。 */
    fun keywordSupported(clazzType: String): Boolean =
        sessionStore.meta()?.searchFields?.get(clazzType.trim().uppercase())?.contains("KEY") == true

    // ---------------------------------------------------------------- 读接口

    /**
     * 刷新官网课程缓存。跟脚本 refreshElectiveCache 一致：刷新本身失败（限流/5xx/业务码非 200/跳转）只当降级，
     * 不在这里判登录失效——紧接着的列表/已选请求才是会话状态的真判定。
     */
    suspend fun refreshCache() {
        val session = sessionStore.current() ?: return
        try {
            http.post(EnrollmentEndpoint.REFRESH, session.headers, EnrollmentRequestBody.Json())
        } catch (_: IOException) {
            // 刷新失败只当降级（脚本 refreshElectiveCache 同款），真正的会话判定交给后续列表/已选请求。
        }
    }

    suspend fun loadCatalog(
        clazzType: String,
        pageNumber: Int = 1,
        pageSize: Int = DEFAULT_PAGE_SIZE,
        keyword: String = "",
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
        // 官网 searchString：只有列了 KEY 的分类才吃服务端关键词（XGKC/XGKC 等），其余分类走本地过滤。
        if (keyword.isNotBlank() && keywordSupported(clazzType)) fields["KEY"] = keyword.trim()
        val env = postJson(session, EnrollmentEndpoint.CATALOG, EnrollmentRequestBody.Json(fields))
        return EnrollmentPayloadParser.parseCatalogPage(
            data = env.data,
            pageNumber = pageNumber,
            pageSize = pageSize,
            queryClazzType = clazzType.trim(),
            queryBatchId = session.meta.batchId,
        )
    }

    /**
     * 剩余权重（termWeight）兜底接口：POST /elective/neu/refreshWeight → data = [{termCode, weight}]，
     * 取 termCode == 当前轮次 schoolTerm 的那条。页面里的 termWeight 要等 studentInfo 加载后才会从 {} 变成数字，
     * 快照阶段经常抓不到，所以用这个接口补。失败/解析不到返回 null。
     */
    suspend fun refreshTermWeight(): Int? {
        return try {
            val session = requireSession()
            val env = postJson(session, EnrollmentEndpoint.TERM_WEIGHT, EnrollmentRequestBody.Json())
            val list = env.data?.takeIf { it.isJsonArray }?.asJsonArray ?: return null
            val term = session.meta.schoolTerm
            var picked: Int? = null
            var first: Int? = null
            list.forEach { el ->
                val obj = el.takeIf { it.isJsonObject }?.asJsonObject ?: return@forEach
                val w = obj.get("weight")?.takeIf { it.isJsonPrimitive }?.asString?.trim()?.toDoubleOrNull()?.toInt()
                    ?: return@forEach
                if (first == null) first = w
                val code = obj.get("termCode")?.takeIf { it.isJsonPrimitive }?.asString?.trim().orEmpty()
                if (term.isNotBlank() && code == term) picked = w
            }
            picked ?: first
        } catch (_: IOException) {
            null
        }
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
                EnrollmentPayloadParser.parseSelected(env.data, source, session.meta.batchId).forEach { course ->
                    // 脚本 selectedKey = batchId\0clazzType\0clazzId；重复时优先保留可调权重的那条。
                    val key = selectedKey(course)
                    val existing = merged[key]
                    val candidateEditable = course.weightEditable(session.meta)
                    merged[key] = when {
                        existing == null -> course
                        !existing.weightEditable(session.meta) && candidateEditable -> course.fillStatsFrom(existing)
                        else -> existing.fillStatsFrom(course)
                    }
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
        return merged.values.sortedWith(
            compareByDescending<EnrollmentSelectedCourse> { it.weightEditable(session.meta) }
                .thenBy { it.source.ordinal }
                .thenBy { it.name },
        )
    }

    private fun selectedKey(course: EnrollmentSelectedCourse): String =
        course.batchId + '\u0000' + course.clazzType + '\u0000' + course.clazzId

    // ---------------------------------------------------------------- 写接口

    /** 先到先得选课（clazz/add）。200 只代表入队。 */
    suspend fun submitSelect(course: EnrollmentCourse): EnrollmentOutcome {
        val session = sessionStore.current() ?: return EnrollmentOutcome.Failed("请先登录选课系统")
        val fields = linkedMapOf(
            "clazzType" to course.clazzType,
            "clazzId" to course.clazzId,
            "secretVal" to course.secretVal,
        )
        return postAction(session, EnrollmentEndpoint.ADD, EnrollmentAction.SELECT, fields)
    }

    /**
     * 改权重（真机实测流程）：预读 clazz/list 参数 → del 撤回旧权重（官网会退选这门课）→ 等它从已选消失
     * → 用预读的 secretVal 直接 weightAdd（不认就刷新列表重取再投）（自己会把课选上）→ 轮询已选确认 TRQZ == 目标。
     * 投放失败/未确认时按原权重再 weightAdd 一次回滚。
     */
    suspend fun changeWeight(clazzId: String, target: Int): EnrollmentOutcome {
        val session = sessionStore.current() ?: return EnrollmentOutcome.Failed("请先登录选课系统")
        return try {
            refreshCache()
            val course = loadSelected().firstOrNull { it.clazzId == clazzId }
                ?: return EnrollmentOutcome.Failed("这门课已不在已选中，请刷新后重试")
            if (!course.weightEditable(session.meta)) {
                return EnrollmentOutcome.Failed("这门课当前不能调整权重")
            }
            val originalWeight = course.weight ?: 0
            // 实测（2026-12-30）：del 前最后一次 clazz/list 拿到的 secretVal，在 del 确认后直接 weightAdd 仍可用。
            // 所以先把参数预读好，退选一确认就重投，缩短这门课处于退选状态的时间。
            report("正在准备…")
            val preRead = resolveFreshCourse(session, course.clazzType, clazzId, refresh = false)
            report("正在退选…")
            // 真机验证：del 只带 clazzType/clazzId/secretVal（不带 source）就能撤回成功。
            val delFields = linkedMapOf(
                "clazzType" to course.clazzType,
                "clazzId" to course.clazzId,
                "secretVal" to course.secretVal,
            )
            val delOutcome = retryTransient {
                postAction(session, EnrollmentEndpoint.DEL, EnrollmentAction.WITHDRAW, delFields)
            }
            if (delOutcome !is EnrollmentOutcome.Success && delOutcome !is EnrollmentOutcome.AlreadyWithdrawn) {
                return stepFailure("退选", delOutcome)
            }
            report("正在确认退选…")
            if (!awaitSelectedState(session, course.source, course.clazzId) { it == null }) {
                return EnrollmentOutcome.Failed("退选结果未确认，已停止操作，请刷新后核对")
            }
            report("正在投放 $target 点…")
            var granted = if (preRead != null) {
                grantWithParams(session, course.clazzType, clazzId, target, preRead)
            } else {
                null
            }
            if (granted == null || (!granted.accepted && granted.outcome !is EnrollmentOutcome.Success)) {
                // 预读不到或官网不认预读的参数：按老办法刷新缓存、重新取参数再投一次。
                granted = GrantResult(
                    selectAndGrantWeight(session, course.clazzType, clazzId, target, fallbackSecretVal = course.secretVal),
                    accepted = false,
                )
            }
            if (granted.outcome is EnrollmentOutcome.Success) {
                return EnrollmentOutcome.Success("已将「${course.name}」改为 $target 点")
            }
            val grantedOutcome = granted.outcome
            report("正在恢复原来的 $originalWeight 点…")
            val rollback = selectAndGrantWeight(session, course.clazzType, clazzId, originalWeight, fallbackSecretVal = course.secretVal)
            return if (rollback is EnrollmentOutcome.Success) {
                EnrollmentOutcome.Failed("改权重失败（${grantedOutcome.message}），已恢复原来的 $originalWeight 点")
            } else {
                EnrollmentOutcome.Failed("改权重失败（${grantedOutcome.message}），$RESTORE_FAILED_MARK $originalWeight 点，可在「课程」中重新投放")
            }
        } catch (error: EnrollmentSessionExpiredException) {
            EnrollmentOutcome.SessionExpired(error.message ?: "登录已过期")
        } catch (error: EnrollmentNotOpenException) {
            EnrollmentOutcome.NotOpen(error.message ?: "当前不在选课时间")
        } catch (error: IOException) {
            EnrollmentOutcome.Failed(error.message?.takeIf { it.isNotBlank() } ?: "网络连接失败，请重试")
        }
    }

    /** 给还不在已选里的课程投放权重：先选上，再投权重（撤回/退选后重新选回）。 */
    suspend fun addWithWeight(course: EnrollmentCourse, target: Int): EnrollmentOutcome {
        val session = sessionStore.current() ?: return EnrollmentOutcome.Failed("请先登录选课系统")
        if (session.meta.mode != EnrollmentBatchMode.WEIGHT) {
            return EnrollmentOutcome.Failed("当前轮次不支持投权重")
        }
        return try {
            val outcome = selectAndGrantWeight(session, course.clazzType, course.clazzId, target, fallbackSecretVal = course.secretVal)
            if (outcome is EnrollmentOutcome.Success) {
                EnrollmentOutcome.Success("已为「${course.name}」投放 $target 点")
            } else {
                outcome
            }
        } catch (error: EnrollmentSessionExpiredException) {
            EnrollmentOutcome.SessionExpired(error.message ?: "登录已过期")
        } catch (error: EnrollmentNotOpenException) {
            EnrollmentOutcome.NotOpen(error.message ?: "当前不在选课时间")
        } catch (error: IOException) {
            EnrollmentOutcome.Failed(error.message?.takeIf { it.isNotBlank() } ?: "网络连接失败，请重试")
        }
    }

    /** 撤回已投权重（del）：refresh → 重新读取已选 → del → 轮询确认该课程从已选消失。 */
    suspend fun withdrawWeight(clazzId: String): EnrollmentOutcome {
        val session = sessionStore.current() ?: return EnrollmentOutcome.Failed("请先登录选课系统")
        return try {
            refreshCache()
            val fresh = loadSelected().firstOrNull { it.clazzId == clazzId }
                ?: return EnrollmentOutcome.Success("这门课已撤回")
            if (!fresh.weightEditable(session.meta)) {
                return EnrollmentOutcome.Failed("这门课当前不能撤回")
            }
            report("正在撤回…")
            val fields = linkedMapOf(
                "clazzType" to fresh.clazzType,
                "clazzId" to fresh.clazzId,
                "secretVal" to fresh.secretVal,
            )
            val outcome = retryTransient {
                postAction(session, EnrollmentEndpoint.DEL, EnrollmentAction.WITHDRAW, fields)
            }
            if (outcome !is EnrollmentOutcome.Success && outcome !is EnrollmentOutcome.AlreadyWithdrawn) {
                return stepFailure("撤回", outcome)
            }
            report("正在确认…")
            if (awaitSelectedState(session, fresh.source, clazzId) { it == null }) {
                EnrollmentOutcome.Success("已撤回「${fresh.name}」")
            } else {
                EnrollmentOutcome.Failed("撤回结果未确认，请刷新后核对")
            }
        } catch (error: EnrollmentSessionExpiredException) {
            EnrollmentOutcome.SessionExpired(error.message ?: "登录已过期")
        } catch (error: EnrollmentNotOpenException) {
            EnrollmentOutcome.NotOpen(error.message ?: "当前不在选课时间")
        } catch (error: IOException) {
            EnrollmentOutcome.Failed(error.message?.takeIf { it.isNotBlank() } ?: "网络连接失败，请重试")
        }
    }

    // ---------------------------------------------------------------- 内部

    /** 轮询某个已选查询接口，直到课程状态满足 predicate（返回 false 表示超时）。 */
    private suspend fun awaitSelectedState(
        session: EnrollmentSession,
        source: EnrollmentSelectedSource,
        clazzId: String,
        predicate: (EnrollmentSelectedCourse?) -> Boolean,
    ): Boolean {
        val endpoint = endpointFor(source)
        val attempts = timing.confirmAttempts.coerceAtLeast(1)
        repeat(attempts) { index ->
            if (index > 0) delay(timing.pollIntervalMs)
            val env = postJson(session, endpoint, EnrollmentRequestBody.Json())
            val list = EnrollmentPayloadParser.parseSelected(env.data, source)
            if (predicate(list.firstOrNull { it.clazzId == clazzId })) return true
        }
        return false
    }

    /**
     * 撤回/刷新后要拿当前会话的最新 secretVal：先 refresh 缓存，再翻课程列表
     * （先 clazzType，再 ALLKC），找 JXBID == clazzId 且带 secretVal 的那条 —— 和脚本 resolveFreshWeightCourse 一致。
     */
    private suspend fun resolveFreshCourse(
        session: EnrollmentSession,
        clazzType: String,
        clazzId: String,
        refresh: Boolean = true,
    ): EnrollmentCourse? {
        if (refresh) refreshCache()
        val types = listOf(clazzType, EnrollmentClassTypes.ALL)
            .filter { it.isNotBlank() }
            .distinct()
        for (type in types) {
            var pageNumber = 1
            while (pageNumber <= MAX_PROTOCOL_PAGES) {
                val page = loadCatalog(type, pageNumber)
                page.courses.firstOrNull { it.clazzId == clazzId && it.secretVal.isNotBlank() }?.let { return it }
                if (!page.hasMore) break
                pageNumber++
            }
        }
        return null
    }

    /**
     * 给课程投放（或改投）权重：直接 weightAdd，不需要先 clazz/add——
     * 真机验证：权重轮次的 clazz/add 返回 {"code":500,"msg":"null"}（界面显示成“官网繁忙 null”），
     * 而 weightAdd 自己就能把没选的课选上并带权重（已选接口随即出现 TRQZ=目标）。
     * 301（需人工确认）时带 isConfirm=1 重发一次，与已验证的 CDP 工具一致。
     */
    private suspend fun selectAndGrantWeight(
        session: EnrollmentSession,
        clazzType: String,
        clazzId: String,
        target: Int,
        fallbackSecretVal: String = "",
    ): EnrollmentOutcome {
        report("正在准备…")
        val fresh = resolveFreshCourse(session, clazzType, clazzId)
        return grantWithParams(session, clazzType, clazzId, target, fresh, fallbackSecretVal).outcome
    }

    private class GrantResult(val outcome: EnrollmentOutcome, val accepted: Boolean)

    /** 用已经拿到的课程参数直接 weightAdd + 回读确认。accepted=官网接受了 weightAdd（即使没确认到权重）。 */
    private suspend fun grantWithParams(
        session: EnrollmentSession,
        clazzType: String,
        clazzId: String,
        target: Int,
        fresh: EnrollmentCourse?,
        fallbackSecretVal: String = "",
    ): GrantResult {
        val secret = fresh?.secretVal?.takeIf { it.isNotBlank() } ?: fallbackSecretVal.trim()
        if (secret.isBlank()) {
            return GrantResult(
                EnrollmentOutcome.Failed("没有找到这门课，未投放"),
                accepted = false,
            )
        }
        val fields = linkedMapOf(
            "clazzType" to (fresh?.clazzType?.takeIf { it.isNotBlank() } ?: clazzType),
            "clazzId" to clazzId,
            "secretVal" to secret,
            "weight" to target.toString(),
        )
        val testClazzId = fresh?.testClazzId.orEmpty().trim()
        if (testClazzId.isNotBlank()) fields["testClazzId"] = testClazzId
        report("正在投放 $target 点…")
        val outcome = postWeightAdd(session, fields)
        if (outcome !is EnrollmentOutcome.Success) {
            return GrantResult(EnrollmentOutcome.Failed("投放失败：${outcome.message}"), accepted = false)
        }
        report("正在确认…")
        val confirmed = awaitSelectedWeight(session, clazzId, target)
        return if (confirmed) {
            GrantResult(EnrollmentOutcome.Success("已投放 $target 点"), accepted = true)
        } else {
            GrantResult(EnrollmentOutcome.Failed("投放结果未确认，请刷新后核对"), accepted = true)
        }
    }

    /** weightAdd 返回 301 时带 isConfirm=1 重发一次（已验证的 CDP 工具就是这么做的）。 */
    private suspend fun postWeightAdd(
        session: EnrollmentSession,
        fields: Map<String, String>,
    ): EnrollmentOutcome {
        val first = retryTransient {
            postAction(session, EnrollmentEndpoint.WEIGHT_ADD, EnrollmentAction.WEIGHT_ADD, fields)
        }
        if (first !is EnrollmentOutcome.NeedsConfirm) return first
        val confirmFields = LinkedHashMap(fields).apply { put("isConfirm", "1") }
        return retryTransient {
            postAction(session, EnrollmentEndpoint.WEIGHT_ADD, EnrollmentAction.WEIGHT_ADD, confirmFields)
        }
    }

    /** 轮询三个已选接口，直到这门课在已选里且 TRQZ == target。 */
    private suspend fun awaitSelectedWeight(
        session: EnrollmentSession,
        clazzId: String,
        target: Int,
    ): Boolean {
        val attempts = timing.confirmAttempts.coerceAtLeast(1)
        repeat(attempts) { index ->
            if (index > 0) delay(timing.pollIntervalMs)
            try {
                val found = loadSelected().firstOrNull { it.clazzId == clazzId }
                if (found != null && found.weight == target) return true
            } catch (error: EnrollmentSessionExpiredException) {
                throw error
            } catch (error: EnrollmentNotOpenException) {
                throw error
            } catch (_: IOException) {
                // 局部读失败继续等下一轮
            }
        }
        return false
    }

    /** 给失败结果加上出错的步骤名；其余结果原样返回。 */
    private fun stepFailure(step: String, outcome: EnrollmentOutcome): EnrollmentOutcome =
        if (outcome is EnrollmentOutcome.Failed) EnrollmentOutcome.Failed("${step}失败：${outcome.message}") else outcome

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
            if (outcome is EnrollmentOutcome.RateLimited) http.noteRateLimited()
            if (env == null && outcome is EnrollmentOutcome.Unrecognized) {
                EnrollmentOutcome.Unrecognized("选课系统返回异常（HTTP ${res.httpCode}）")
            } else {
                outcome
            }
        } catch (error: EnrollmentSessionExpiredException) {
            EnrollmentOutcome.SessionExpired(error.message ?: "登录已过期")
        } catch (error: IOException) {
            EnrollmentOutcome.Failed(error.message?.takeIf { it.isNotBlank() } ?: "网络连接失败，请重试")
        }
    }

    private suspend fun postJson(
        session: EnrollmentSession,
        endpoint: EnrollmentEndpoint,
        body: EnrollmentRequestBody = EnrollmentRequestBody.Json(),
    ): EnrollmentEnvelope {
        val res = http.post(endpoint, session.headers, body)
        if (res.httpCode == 429) throw EnrollmentTransportException("操作太频繁，请稍后再试")
        if (res.httpCode in 500..599) throw EnrollmentTransportException("选课系统繁忙，请稍后再试")
        val env = EnrollmentPayloadParser.envelope(res.body)
        if (env.code != 200) {
            when (val outcome = EnrollmentResponseClassifier.classify(EnrollmentAction.READ, res.httpCode, env.code, env.message)) {
                is EnrollmentOutcome.SessionExpired -> throw EnrollmentSessionExpiredException(
                    EnrollmentSessionSignal.BUSINESS_MESSAGE, outcome.message,
                )
                is EnrollmentOutcome.NotOpen -> throw EnrollmentNotOpenException(outcome.message)
                is EnrollmentOutcome.RateLimited -> {
                    http.noteRateLimited()
                    throw EnrollmentTransportException(outcome.message)
                }
                is EnrollmentOutcome.Retryable -> throw EnrollmentTransportException(outcome.message)
                is EnrollmentOutcome.Success -> Unit
                else -> throw EnrollmentProtocolException(
                    outcome.message.ifBlank { "选课系统返回错误（${env.code ?: res.httpCode}）" },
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
            EnrollmentSessionSignal.LOGIN_REDIRECT, "请先登录选课系统",
        )

    companion object {
        const val DEFAULT_PAGE_SIZE = 100
        /** 改权重失败且恢复原权重也没确认时消息里的固定片段；ViewModel 靠它记「再投一次」。 */
        const val RESTORE_FAILED_MARK = "未能恢复原来的"
        private const val MAX_PROTOCOL_PAGES = 50
    }
}


/** 三个已选来源字段不一样全：保留的那条缺投注人数/容量/时间时，从重复的那条补上。 */
internal fun EnrollmentSelectedCourse.fillStatsFrom(other: EnrollmentSelectedCourse): EnrollmentSelectedCourse = copy(
    bidCount = bidCount ?: other.bidCount,
    capacity = capacity ?: other.capacity,
    timeText = timeText.ifBlank { other.timeText },
)

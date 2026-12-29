package com.neko.neuecode.data.remote.enrollment

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException

/**
 * 选课系统 HTTP 客户端：请求串行化 + 限速 + 统一鉴权头。
 *
 * - Authorization 与 batchId 只放在请求头，绝不写入请求体（文档 1.3）。
 * - Cookie 由共享 OkHttpClient 的 PersistentCookieJar 携带，随 Set-Cookie 轮换。
 * - 重定向/HTML/401 统一抛出 [EnrollmentSessionExpiredException]，并带信号给上层判断是否自动刷新登录态。
 */
class EnrollmentHttpClient(
    client: OkHttpClient,
    cookieStore: EnrollmentCookieStore = EnrollmentCookieStore(),
    private val baseUrl: String = JWXK_BASE_URL,
    private val minRequestIntervalMs: Long = DEFAULT_MIN_REQUEST_INTERVAL_MS,
) {
    /** 换掉共享 CookieJar：选课会话必须同名覆盖，不能按 path 留两份（见 EnrollmentCookieStore）。 */
    private val client: OkHttpClient = client.newBuilder().cookieJar(cookieStore).build()

    private val requestMutex = Mutex()
    private var lastRequestStartedNanos = 0L

    /** 被限流后的一段时间内退回 [SLOW_REQUEST_INTERVAL_MS]；0 = 未降速。 */
    @Volatile
    private var slowUntilNanos = 0L

    /** 官网返回 429 / 「请求过于频繁」时调用：接下来 [SLOW_DOWN_WINDOW_MS] 内按慢间隔发请求。 */
    fun noteRateLimited() {
        slowUntilNanos = System.nanoTime() + SLOW_DOWN_WINDOW_MS * 1_000_000L
    }

    internal fun currentIntervalMs(): Long =
        if (minRequestIntervalMs > 0 && System.nanoTime() < slowUntilNanos) {
            maxOf(minRequestIntervalMs, SLOW_REQUEST_INTERVAL_MS)
        } else {
            minRequestIntervalMs
        }

    suspend fun post(
        endpoint: EnrollmentEndpoint,
        headers: EnrollmentSessionHeaders,
        body: EnrollmentRequestBody = EnrollmentRequestBody.Json(),
    ): EnrollmentHttpResponse = requestMutex.withLock {
        paceRequests()
        withContext(Dispatchers.IO) {
            val request = Request.Builder()
                .url(baseUrl.trimEnd('/') + endpoint.path)
                .header("Authorization", headers.authorization)
                .header("batchId", headers.batchId)
                .header("Accept", "application/json, text/plain, */*")
                .post(body.toRequestBody(endpoint.contentType))
                .build()

            client.newCall(request).execute().use { response ->
                if (response.code == 429) noteRateLimited()
                if (response.isRedirect) {
                    val location = response.header("Location").orEmpty()
                    val signal = if (
                        location.contains("/tpass/login") || location.contains("pass.neu.edu.cn")
                    ) EnrollmentSessionSignal.LOGIN_REDIRECT else EnrollmentSessionSignal.HOME_REDIRECT
                    throw EnrollmentSessionExpiredException(
                        signal,
                        "选课系统跳转到了 ${location.substringBefore('?').take(120)}",
                    )
                }
                val contentType = response.header("Content-Type").orEmpty()
                val text = response.body?.string().orEmpty()
                when {
                    response.code == 401 || response.code == 403 -> {
                        if (contentType.contains("json", ignoreCase = true)) {
                            EnrollmentHttpResponse(response.code, text)
                        } else {
                            throw EnrollmentSessionExpiredException(
                                EnrollmentSessionSignal.UNAUTHORIZED,
                                "选课接口返回 HTTP ${response.code}",
                            )
                        }
                    }
                    !response.isSuccessful -> EnrollmentHttpResponse(response.code, text)
                    !contentType.contains("json", ignoreCase = true) -> throw EnrollmentSessionExpiredException(
                        EnrollmentSessionSignal.HTML_RESPONSE,
                        "选课接口返回了网页而不是数据，登录态可能已变化",
                    )
                    else -> EnrollmentHttpResponse(response.code, text)
                }
            }
        }
    }

    private suspend fun paceRequests() {
        val interval = currentIntervalMs()
        if (interval <= 0L) return
        val elapsedMs = (System.nanoTime() - lastRequestStartedNanos) / 1_000_000L
        if (lastRequestStartedNanos != 0L && elapsedMs < interval) {
            delay(interval - elapsedMs)
        }
        lastRequestStartedNanos = System.nanoTime()
    }

    private fun EnrollmentRequestBody.toRequestBody(contentType: String): RequestBody = when (this) {
        is EnrollmentRequestBody.Form -> FormBody.Builder().apply {
            fields.forEach { (name, value) -> add(name, value) }
        }.build()

        is EnrollmentRequestBody.Json -> {
            val gson = com.google.gson.Gson()
            gson.toJson(fields.ifEmpty { emptyMap<String, Any?>() }).toRequestBody(contentType.toMediaType())
        }
    }

    companion object {
        /** 主人实测官网极限约 500ms，留 50ms 给网络抖动。 */
        const val DEFAULT_MIN_REQUEST_INTERVAL_MS = 550L
        /** 被限流后退回的间隔与持续时长。 */
        const val SLOW_REQUEST_INTERVAL_MS = 800L
        const val SLOW_DOWN_WINDOW_MS = 30_000L
    }
}

/** 业务响应里的非 2xx HTTP 错误（限流/5xx 等）与网络异常都在仓库层转成文案。 */
internal fun IOException.toEnrollmentMessage(fallback: String): String =
    message?.takeIf { it.isNotBlank() } ?: fallback

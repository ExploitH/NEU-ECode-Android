package com.neko.neuecode.data.remote.enrollment

import java.io.IOException

const val JWXK_BASE_URL = "https://jwxk.neu.edu.cn/xsxk"
const val JWXK_COOKIE_URL = "https://jwxk.neu.edu.cn/xsxk/"
const val JWXK_PORTAL_URL = "https://jwxk.neu.edu.cn/xsxk/profile/index.html"

private const val JSON_CONTENT_TYPE = "application/json;charset=UTF-8"
private const val FORM_CONTENT_TYPE = "application/x-www-form-urlencoded"

data class EnrollmentSessionHeaders(
    val authorization: String,
    val batchId: String,
) {
    init {
        require(authorization.isNotBlank()) { "Authorization must not be blank" }
        require(batchId.isNotBlank()) { "batchId must not be blank" }
    }

    override fun toString(): String = "EnrollmentSessionHeaders(authorization=***, batchId=$batchId)"
}

/** 选课系统业务接口（路径相对 https://jwxk.neu.edu.cn/xsxk）。 */
enum class EnrollmentEndpoint(val path: String, val contentType: String) {
    CATALOG("/elective/clazz/list", JSON_CONTENT_TYPE),
    REFRESH("/elective/refresh", JSON_CONTENT_TYPE),
    TERM_WEIGHT("/elective/neu/refreshWeight", JSON_CONTENT_TYPE),
    ADD("/elective/clazz/add", FORM_CONTENT_TYPE),
    WEIGHT_ADD("/elective/neu/clazz/weightAdd", FORM_CONTENT_TYPE),
    DEL("/elective/neu/clazz/del", FORM_CONTENT_TYPE),
    VOLUNTEER_SELECTED("/volunteer/select", JSON_CONTENT_TYPE),
    GENERAL_SELECTED("/volunteer/xgxk/select", JSON_CONTENT_TYPE),
    ALL_SELECTED("/elective/select", JSON_CONTENT_TYPE),
}

sealed interface EnrollmentRequestBody {
    data class Json(val fields: Map<String, Any?> = emptyMap()) : EnrollmentRequestBody
    data class Form(val fields: Map<String, String>) : EnrollmentRequestBody
}

data class EnrollmentHttpResponse(
    val httpCode: Int,
    val body: String,
)

/** 会话失效信号；区分「跳登录页」和「跳回选课首页」等可疑信号，避免把未开放时段误判为掉线。 */
enum class EnrollmentSessionSignal {
    LOGIN_REDIRECT,
    HOME_REDIRECT,
    UNAUTHORIZED,
    HTML_RESPONSE,
    BUSINESS_MESSAGE,
}

open class EnrollmentTransportException(
    message: String,
    cause: Throwable? = null,
) : IOException(message, cause)

class EnrollmentSessionExpiredException(
    val signal: EnrollmentSessionSignal,
    message: String = "选课登录态已失效",
) : EnrollmentTransportException(message)

class EnrollmentSessionMissingException(
    message: String = "请先打开选课官网同步当前选课轮次",
) : IOException(message)

/** 官网明确返回「不在选课时段/尚未开放」等业务提示。 */
class EnrollmentNotOpenException(
    message: String,
) : IOException(message)

class EnrollmentProtocolException(
    message: String,
    cause: Throwable? = null,
) : IOException(message, cause)

/** 写接口（weightAdd / del）的瞬时错误退避与结果确认轮询参数。 */
data class EnrollmentTiming(
    val maxRetries: Int = 3,
    val retryBaseDelayMs: Long = 1000L,
    val pollIntervalMs: Long = 2000L,
    val confirmAttempts: Int = 8,
)

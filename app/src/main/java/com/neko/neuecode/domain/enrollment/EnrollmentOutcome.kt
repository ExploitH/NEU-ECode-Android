package com.neko.neuecode.domain.enrollment

sealed interface EnrollmentOutcome {
    val message: String

    /** 官网已接收选课请求并入队（不代表选中）。 */
    data class Enqueued(override val message: String) : EnrollmentOutcome

    /** 业务成功（权重投放、撤回，或官网明确提示选课成功）。 */
    data class Success(override val message: String) : EnrollmentOutcome

    /** 撤回接口的幂等成功提示。 */
    data class AlreadyWithdrawn(override val message: String) : EnrollmentOutcome

    /** 301：需要到官网人工确认。 */
    data class NeedsConfirm(override val message: String) : EnrollmentOutcome

    data class SessionExpired(override val message: String) : EnrollmentOutcome

    data class RateLimited(override val message: String) : EnrollmentOutcome

    /** 5xx/超时等瞬时错误，权重接口可退避重试。 */
    data class Retryable(override val message: String) : EnrollmentOutcome

    data class NotOpen(override val message: String) : EnrollmentOutcome

    data class Full(override val message: String) : EnrollmentOutcome

    data class Failed(override val message: String) : EnrollmentOutcome

    data class Unrecognized(override val message: String) : EnrollmentOutcome

    val ok: Boolean get() = this is Success || this is AlreadyWithdrawn
}

enum class EnrollmentAction { READ, SELECT, WEIGHT_ADD, WITHDRAW }

/**
 * 把官网响应归类成脚本同款策略（见《东北大学选课系统 API 文档》3.1 节）。
 *
 * 关键顺序：未到选课时段/尚未开始的提示先判断，避免把「系统还没开」误当成 token 失效；
 * 只有明确的登录提示或 401/402/403 才算登录态失效，跳转与网页响应交给调用方做自动刷新探测。
 */
object EnrollmentResponseClassifier {

    private val NOT_OPEN = listOf(
        "本轮次选课暂未开始",
        "选课暂未开始",
        "尚未开始",
        "未到选课时间",
        "不在选课时间",
        "暂未开放",
        "未到开放时间",
    )
    private val SESSION = listOf(
        "请重新登录",
        "登录失效",
        "登录已失效",
        "token 失效",
        "token失效",
        "未登录",
    )
    private val SUCCESS = listOf("选课成功", "抢课成功")
    private val QUEUED = listOf("已进入选课队列", "排队中")
    private val WITHDRAWN = listOf("当前选课结果已退", "已经退选", "已退选", "选课结果已退")
    private val RATE = listOf("过于频繁", "请稍后", "繁忙", "选课队列已满")
    private val RETRY = listOf("超时", "稍后重试", "系统错误")
    private val FULL = listOf("人数已满", "名额已满", "暂无余量")
    private val FAILED = listOf(
        "你已选", "时间冲突", "考试冲突", "学分上限",
        "重复选课", "课程不存在", "选课已结束",
    )

    fun classify(action: EnrollmentAction, httpCode: Int, code: Int?, message: String): EnrollmentOutcome {
        val msg = message.trim()

        // 1. 未开放优先于一切「像掉线」的判断。
        if (containsAny(msg, NOT_OPEN)) return EnrollmentOutcome.NotOpen(msg.ifBlank { "当前不在选课时段" })

        // 2. 明确的登录失效信号。
        if (containsAny(msg, SESSION)) {
            return EnrollmentOutcome.SessionExpired(msg)
        }
        if (httpCode == 401 || httpCode == 403 || code == 401 || code == 402 || code == 403) {
            return EnrollmentOutcome.SessionExpired(msg.ifBlank { "选课登录态已失效，请重新进入选课系统" })
        }

        // 3. 限流 / 人工确认。
        if (httpCode == 429 || code == 429 || containsAny(msg, RATE)) {
            return EnrollmentOutcome.RateLimited(msg.ifBlank { "操作过于频繁，请稍后重试" })
        }
        if (code == 301) {
            return EnrollmentOutcome.NeedsConfirm(msg.ifBlank { "需要到选课官网人工确认" })
        }

        // 4. 读接口成功。
        if (action == EnrollmentAction.READ && (code == 200 || (code == null && httpCode in 200..299))) {
            return EnrollmentOutcome.Success(msg)
        }

        when (action) {
            EnrollmentAction.SELECT -> {
                if (containsAny(msg, SUCCESS)) return EnrollmentOutcome.Success(msg)
                if (containsAny(msg, QUEUED) || code == 200) {
                    return EnrollmentOutcome.Enqueued(msg.ifBlank { "已进入选课队列" })
                }
            }
            EnrollmentAction.WEIGHT_ADD -> {
                if (code == 200) return EnrollmentOutcome.Success(msg.ifBlank { "权重请求已接受" })
            }
            EnrollmentAction.WITHDRAW -> {
                if (containsAny(msg, WITHDRAWN)) return EnrollmentOutcome.AlreadyWithdrawn(msg)
                if (code == 200) return EnrollmentOutcome.Success(msg.ifBlank { "撤回请求已接受" })
            }
            EnrollmentAction.READ -> Unit
        }

        if (containsAny(msg, FULL)) return EnrollmentOutcome.Full(msg.ifBlank { "名额已满" })
        if (containsAny(msg, FAILED)) return EnrollmentOutcome.Failed(msg)
        if (httpCode in 500..599 || code == 500 || code == 502 || code == 503 || code == 504 || containsAny(msg, RETRY)) {
            return EnrollmentOutcome.Retryable(msg.ifBlank { "官网服务繁忙，请稍后重试" })
        }
        return when (action) {
            EnrollmentAction.SELECT -> EnrollmentOutcome.Unrecognized(msg.ifBlank { "官网返回了未识别的结果" })
            else -> EnrollmentOutcome.Failed(msg.ifBlank { "操作未成功" })
        }
    }

    private fun containsAny(haystack: String, needles: List<String>): Boolean =
        needles.any { haystack.contains(it, ignoreCase = true) }
}

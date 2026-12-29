package com.neko.neuecode.ui.navigation

/**
 * Frozen three-tab information architecture.
 *
 * Bottom bar is pay / schedule / me only. Recharge, intranet, and the eCode
 * WebView fallback are secondary routes, never bottom-bar destinations.
 */
object MainDestinations {
    const val PAY = "pay"
    const val SCHEDULE = "schedule"
    const val ME = "me"
    const val RECHARGE = "recharge"
    const val INTRANET = "intranet"
    const val ECODE_WEBVIEW = "ecodeWebView"
    const val NOTICES = "notices"
    const val ENROLLMENT = "enrollment"
    const val SCORES = "scores"
    const val EXAMS = "exams"
    const val ACADEMIC = "academic/{kind}"

    const val LABEL_PAY = "付款码"
    const val LABEL_SCHEDULE = "课表"
    const val LABEL_ME = "我的"

    val bottomBar: List<String> = listOf(PAY, SCHEDULE, ME)
    val secondary: List<String> = listOf(RECHARGE, INTRANET, ECODE_WEBVIEW, NOTICES)

    fun academicRoute(kind: String): String = "academic/$kind"

    /** Route used when protocol pay-code fetch fails and user taps 「打开付款码」. */
    val openPayCodeRoute: String
        get() = if (com.neko.neuecode.domain.ecode.EcodeModuleAvailability.shouldOpenPayCodeWebView()) {
            ECODE_WEBVIEW
        } else {
            PAY
        }

    /** Start route requested by both schedule home-screen widgets. */
    const val widgetStartRoute: String = SCHEDULE
    const val widgetExamRoute: String = "academic/exams"

    fun resolveStartRoute(requestedRoute: String?): String {
        if (requestedRoute == widgetStartRoute) return SCHEDULE
        if (requestedRoute == widgetExamRoute) return widgetExamRoute
        return com.neko.neuecode.domain.ecode.EcodeModuleAvailability.defaultStartRoute()
    }

    fun shouldRefreshScheduleWidgets(requestedRoute: String?): Boolean {
        return requestedRoute == widgetStartRoute
    }

    /** Exam widget / exam page never auto-syncs; only the in-page 同步 button fetches. */
    @Suppress("UNUSED_PARAMETER")
    fun shouldTriggerExamSync(requestedRoute: String?): Boolean = false

    fun isBottomBar(route: String): Boolean = route in bottomBar
    fun isSecondary(route: String): Boolean =
        route in secondary || route == ENROLLMENT || route.startsWith("academic/")
}

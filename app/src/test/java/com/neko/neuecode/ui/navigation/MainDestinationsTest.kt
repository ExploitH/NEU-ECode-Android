package com.neko.neuecode.ui.navigation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MainDestinationsTest {

    @Test
    fun enrollment_isSecondaryAndDoesNotChangeWidgetLaunch() {
        assertTrue(MainDestinations.isSecondary("enrollment"))
        assertFalse(MainDestinations.isBottomBar("enrollment"))
        assertFalse(MainDestinations.shouldRefreshScheduleWidgets("enrollment"))
        assertEquals(MainDestinations.PAY, MainDestinations.resolveStartRoute("enrollment"))
    }

    @Test
    fun bottomBar_isExactlyPayScheduleMeInThatOrder() {
        assertEquals(
            listOf("pay", "schedule", "me"),
            MainDestinations.bottomBar,
        )
        assertEquals(3, MainDestinations.bottomBar.size)
    }

    @Test
    fun rechargeIntranetAndEcodeWebView_areSecondaryAndNotInBottomBar() {
        assertEquals(
            listOf("recharge", "intranet", "ecodeWebView", "notices"),
            MainDestinations.secondary,
        )
        assertFalse(MainDestinations.bottomBar.contains("recharge"))
        assertFalse(MainDestinations.bottomBar.contains("intranet"))
        assertFalse(MainDestinations.bottomBar.contains("ecodeWebView"))
        assertFalse(MainDestinations.bottomBar.contains("notices"))
        assertTrue(MainDestinations.isSecondary("recharge"))
        assertTrue(MainDestinations.isSecondary("intranet"))
        assertTrue(MainDestinations.isSecondary("ecodeWebView"))
        assertTrue(MainDestinations.isSecondary("notices"))
        assertFalse(MainDestinations.isBottomBar("recharge"))
        assertFalse(MainDestinations.isBottomBar("intranet"))
        assertFalse(MainDestinations.isBottomBar("ecodeWebView"))
        assertFalse(MainDestinations.isBottomBar("notices"))
    }

    @Test
    fun payCodeFailureStart_opensEcodeWebView() {
        assertEquals("ecodeWebView", MainDestinations.openPayCodeRoute)
        assertEquals(MainDestinations.ECODE_WEBVIEW, MainDestinations.openPayCodeRoute)
        assertFalse(MainDestinations.isBottomBar(MainDestinations.openPayCodeRoute))
        assertTrue(MainDestinations.isSecondary(MainDestinations.openPayCodeRoute))
    }

    @Test
    fun academicRoutes_areSecondaryAndNotInBottomBar() {
        assertEquals("academic/scores", MainDestinations.academicRoute(MainDestinations.SCORES))
        assertEquals("academic/exams", MainDestinations.academicRoute(MainDestinations.EXAMS))
        assertTrue(MainDestinations.isSecondary("academic/scores"))
        assertTrue(MainDestinations.isSecondary("academic/exams"))
        assertFalse(MainDestinations.isBottomBar("academic/scores"))
        assertFalse(MainDestinations.bottomBar.contains("scores"))
        assertFalse(MainDestinations.bottomBar.contains("exams"))
    }

    @Test
    fun ecodeWebView_isNotABottomBarDestination() {
        assertFalse(MainDestinations.isBottomBar(MainDestinations.ECODE_WEBVIEW))
        assertFalse(MainDestinations.bottomBar.contains(MainDestinations.ECODE_WEBVIEW))
        assertTrue(MainDestinations.isSecondary(MainDestinations.ECODE_WEBVIEW))
    }

    @Test
    fun bottomBarRoutes_areRecognizedAsBottomBarNotSecondary() {
        assertTrue(MainDestinations.isBottomBar(MainDestinations.PAY))
        assertTrue(MainDestinations.isBottomBar(MainDestinations.SCHEDULE))
        assertTrue(MainDestinations.isBottomBar(MainDestinations.ME))
        assertFalse(MainDestinations.isSecondary(MainDestinations.PAY))
        assertFalse(MainDestinations.isSecondary(MainDestinations.SCHEDULE))
        assertFalse(MainDestinations.isSecondary(MainDestinations.ME))
    }

    @Test
    fun launch_opensPayByDefaultAndKeepsScheduleWidgetRoute() {
        assertEquals(MainDestinations.SCHEDULE, MainDestinations.widgetStartRoute)
        assertEquals(MainDestinations.SCHEDULE, MainDestinations.resolveStartRoute("schedule"))
        assertEquals(MainDestinations.PAY, MainDestinations.resolveStartRoute(null))
        assertEquals(MainDestinations.PAY, MainDestinations.resolveStartRoute("pay"))
        assertEquals(MainDestinations.PAY, MainDestinations.resolveStartRoute("unexpected"))
        assertTrue(MainDestinations.shouldRefreshScheduleWidgets("schedule"))
        assertFalse(MainDestinations.shouldRefreshScheduleWidgets(null))
        assertFalse(MainDestinations.shouldRefreshScheduleWidgets("unexpected"))
        assertEquals(MainDestinations.widgetExamRoute, MainDestinations.resolveStartRoute("academic/exams"))
        assertTrue(MainDestinations.isSecondary("academic/exams"))
        assertFalse(MainDestinations.shouldTriggerExamSync("academic/exams"))
        assertFalse(MainDestinations.shouldTriggerExamSync(MainDestinations.widgetExamRoute))
        assertFalse(MainDestinations.shouldRefreshScheduleWidgets(MainDestinations.widgetExamRoute))
    }
}

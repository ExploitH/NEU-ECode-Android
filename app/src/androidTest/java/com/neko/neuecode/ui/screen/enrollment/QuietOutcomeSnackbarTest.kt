package com.neko.neuecode.ui.screen.enrollment

import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.neko.neuecode.domain.enrollment.EnrollmentOutcome
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class QuietOutcomeSnackbarTest {
    @get:Rule val rule = createComposeRule()

    @Test fun successOutcome_showsSnackbar_andIsConsumed() {
        var outcome by mutableStateOf<EnrollmentOutcome?>(null)
        rule.setContent {
            val host = remember { SnackbarHostState() }
            Box {
                QuietOutcomeSnackbar(outcome = outcome, host = host, onConsumed = { outcome = null })
                SnackbarHost(host)
            }
        }
        rule.runOnIdle { outcome = EnrollmentOutcome.Success("已改为 30 点") }
        rule.waitUntil(5_000) { rule.onAllNodes(androidx.compose.ui.test.hasText("已改为 30 点")).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("已改为 30 点").assertIsDisplayed()
        rule.runOnIdle { assertNull(outcome) }
    }
}

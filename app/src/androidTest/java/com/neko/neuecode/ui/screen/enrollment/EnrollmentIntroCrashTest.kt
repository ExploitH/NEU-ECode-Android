package com.neko.neuecode.ui.screen.enrollment

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class EnrollmentIntroCrashTest {
    @get:Rule val rule = createComposeRule()

    @Test fun introAlone_renders() {
        rule.setContent { EnrollmentIntro(acknowledged = false, onAcknowledgedChange = {}, onLogin = {}) }
        rule.onNodeWithText("这是一个实验性功能").assertIsDisplayed()
    }

    @Test fun introThenContent_ifElseInColumn() {
        rule.setContent {
            var passed by remember { mutableStateOf(false) }
            Column {
                if (!passed) {
                    EnrollmentIntro(acknowledged = true, onAcknowledgedChange = {}, onLogin = { passed = true })
                } else {
                    Text("after")
                }
            }
        }
        rule.onNodeWithText("这是一个实验性功能").assertIsDisplayed()
        rule.onNodeWithText("登录选课系统").performClick()
        rule.onNodeWithText("after").assertIsDisplayed()
    }
}


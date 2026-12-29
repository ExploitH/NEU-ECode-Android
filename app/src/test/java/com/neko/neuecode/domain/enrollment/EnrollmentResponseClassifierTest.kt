package com.neko.neuecode.domain.enrollment

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EnrollmentResponseClassifierTest {

    @Test
    fun notOpenMessage_winsOverSessionLookingCodes() {
        val outcome = EnrollmentResponseClassifier.classify(
            EnrollmentAction.SELECT, httpCode = 200, code = 401, message = "本轮次选课暂未开始",
        )
        assertTrue(outcome is EnrollmentOutcome.NotOpen)
    }

    @Test
    fun explicitLoginMessage_isSessionExpired() {
        val outcome = EnrollmentResponseClassifier.classify(
            EnrollmentAction.READ, httpCode = 200, code = 500, message = "登录失效，请重新登录",
        )
        assertTrue(outcome is EnrollmentOutcome.SessionExpired)
    }

    @Test
    fun code402_isSessionExpired() {
        val outcome = EnrollmentResponseClassifier.classify(
            EnrollmentAction.SELECT, httpCode = 200, code = 402, message = "请重新登录",
        )
        assertTrue(outcome is EnrollmentOutcome.SessionExpired)
    }

    @Test
    fun select200_isEnqueued_andSuccessMessageWins() {
        val enqueued = EnrollmentResponseClassifier.classify(
            EnrollmentAction.SELECT, httpCode = 200, code = 200, message = "已进入选课队列，请等待结果",
        )
        assertTrue(enqueued is EnrollmentOutcome.Enqueued)

        val success = EnrollmentResponseClassifier.classify(
            EnrollmentAction.SELECT, httpCode = 200, code = 200, message = "选课成功",
        )
        assertTrue(success is EnrollmentOutcome.Success)
    }

    @Test
    fun select301_needsConfirm() {
        val outcome = EnrollmentResponseClassifier.classify(
            EnrollmentAction.SELECT, httpCode = 200, code = 301, message = "请确认",
        )
        assertTrue(outcome is EnrollmentOutcome.NeedsConfirm)
    }

    @Test
    fun select429_rateLimited() {
        val outcome = EnrollmentResponseClassifier.classify(
            EnrollmentAction.SELECT, httpCode = 200, code = 429, message = "操作过于频繁",
        )
        assertTrue(outcome is EnrollmentOutcome.RateLimited)
    }

    @Test
    fun selectFull_andDefinitiveFailure() {
        assertTrue(
            EnrollmentResponseClassifier.classify(
                EnrollmentAction.SELECT, 200, 500, "人数已满",
            ) is EnrollmentOutcome.Full,
        )
        assertTrue(
            EnrollmentResponseClassifier.classify(
                EnrollmentAction.SELECT, 200, 500, "时间冲突",
            ) is EnrollmentOutcome.Failed,
        )
    }

    @Test
    fun weightAdd200_isSuccess_and5xxIsRetryable() {
        assertTrue(
            EnrollmentResponseClassifier.classify(
                EnrollmentAction.WEIGHT_ADD, 200, 200, "操作成功",
            ) is EnrollmentOutcome.Success,
        )
        assertTrue(
            EnrollmentResponseClassifier.classify(
                EnrollmentAction.WEIGHT_ADD, 502, null, "",
            ) is EnrollmentOutcome.Retryable,
        )
    }

    @Test
    fun withdrawIdempotentMessage_isAlreadyWithdrawn() {
        val outcome = EnrollmentResponseClassifier.classify(
            EnrollmentAction.WITHDRAW, 200, 500, "当前选课结果已退",
        )
        assertTrue(outcome is EnrollmentOutcome.AlreadyWithdrawn)
    }

    @Test
    fun read200_isSuccess_andHttp401IsSessionExpired() {
        assertTrue(
            EnrollmentResponseClassifier.classify(
                EnrollmentAction.READ, 200, 200, "",
            ) is EnrollmentOutcome.Success,
        )
        assertTrue(
            EnrollmentResponseClassifier.classify(
                EnrollmentAction.READ, 401, null, "",
            ) is EnrollmentOutcome.SessionExpired,
        )
    }

    @Test
    fun unknownSelectMessage_isUnrecognized() {
        val outcome = EnrollmentResponseClassifier.classify(
            EnrollmentAction.SELECT, 200, 418, "oops",
        )
        assertEquals("oops", (outcome as EnrollmentOutcome.Unrecognized).message)
    }
}

package com.neko.neuecode.domain.enrollment

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EnrollmentBatchPlanTest {
    private fun c(id: String, w: Int) = EnrollmentSelectedCourse(
        clazzId = id, name = id, clazzType = "XGKC", weight = w, source = EnrollmentSelectedSource.ALL,
    )

    private val a = c("A", 40)
    private val b = c("B", 30)
    private val d = c("D", 35)

    @Test
    fun fullBudget_decreaseRunsBeforeIncrease() {
        val plan = EnrollmentBatchPlanner.plan(listOf(b, a), mapOf("A" to 30, "B" to 40), remaining = 0)
        plan as EnrollmentBatchPlan.Ready
        assertEquals(listOf("A", "B"), plan.steps.map { it.clazzId })
        assertEquals(listOf(10, 0), plan.steps.map { it.remainingAfter })
        assertEquals(0, plan.remainingAfter)
    }

    @Test
    fun withdrawFirst_thenDecreases_thenIncreases_neverNegative() {
        val plan = EnrollmentBatchPlanner.plan(
            listOf(a, b, d),
            mapOf("A" to 60, "B" to 0, "D" to 25),
            remaining = 0,
        ) as EnrollmentBatchPlan.Ready
        assertEquals(listOf("B", "D", "A"), plan.steps.map { it.clazzId })
        assertEquals(EnrollmentBatchStepKind.WITHDRAW, plan.steps[0].kind)
        assertTrue(plan.steps.all { it.remainingAfter >= 0 })
        assertEquals(20, plan.remainingAfter)
    }

    @Test
    fun unchangedCourses_areLeftAlone() {
        assertEquals(EnrollmentBatchPlan.Empty, EnrollmentBatchPlanner.plan(listOf(a, b), mapOf("A" to 40), 5))
        val plan = EnrollmentBatchPlanner.plan(listOf(a, b), mapOf("A" to 40, "B" to 35), 5) as EnrollmentBatchPlan.Ready
        assertEquals(listOf("B"), plan.steps.map { it.clazzId })
    }

    @Test
    fun rejectsOverBudget_belowMinimum_andUnknownRemaining() {
        val over = EnrollmentBatchPlanner.plan(listOf(a, b), mapOf("A" to 50), remaining = 5)
        assertEquals("超出可用权重 5 点", (over as EnrollmentBatchPlan.Invalid).reason)
        val low = EnrollmentBatchPlanner.plan(listOf(a), mapOf("A" to 3), remaining = 5)
        assertEquals("A", (low as EnrollmentBatchPlan.Invalid).clazzId)
        assertTrue(EnrollmentBatchPlanner.plan(listOf(a), mapOf("A" to 30), remaining = null) is EnrollmentBatchPlan.Invalid)
    }

    @Test
    fun runner_stopsAtFailure_andSkipsTheRest() = runBlocking {
        val plan = EnrollmentBatchPlanner.plan(
            listOf(a, b, d), mapOf("A" to 60, "B" to 0, "D" to 25), remaining = 0,
        ) as EnrollmentBatchPlan.Ready
        val executed = mutableListOf<String>()
        val updates = mutableListOf<EnrollmentBatchRun>()
        val run = EnrollmentBatchRunner.run(plan, execute = { step ->
            executed += step.clazzId
            if (step.clazzId == "D") EnrollmentOutcome.Failed("选课系统繁忙") else EnrollmentOutcome.Success("ok")
        }, onUpdate = { updates += it })
        assertEquals(listOf("B", "D"), executed)
        assertEquals(
            listOf(EnrollmentBatchStepStatus.DONE, EnrollmentBatchStepStatus.FAILED, EnrollmentBatchStepStatus.SKIPPED),
            run.statuses,
        )
        assertEquals("选课系统繁忙", run.failure)
        assertEquals(30, run.remainingNow)
        assertTrue(updates.any { it.runningIndex == 1 })
    }

    @Test
    fun runner_allDone() = runBlocking {
        val plan = EnrollmentBatchPlanner.plan(listOf(a, b), mapOf("A" to 30, "B" to 40), 0) as EnrollmentBatchPlan.Ready
        val run = EnrollmentBatchRunner.run(plan, execute = { EnrollmentOutcome.Success("ok") }, onUpdate = {})
        assertTrue(run.succeeded)
        assertEquals(2, run.doneCount)
    }
}

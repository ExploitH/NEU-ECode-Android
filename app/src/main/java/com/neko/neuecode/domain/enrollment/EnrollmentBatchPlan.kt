package com.neko.neuecode.domain.enrollment

/**
 * 批量调整权重。
 *
 * 官网没有「直接改权重」，每门课都是退选再重投：退选时返还旧权重，重投时扣新权重。
 * 权重通常是用满的，所以顺序很重要：先做会返还权重的（退选、调低），再做要多花权重的（调高）。
 * 调高阶段剩余权重单调减少，只要最终剩余 ≥ 0，中间每一步都够用。
 */
enum class EnrollmentBatchStepKind { WITHDRAW, DECREASE, INCREASE }

data class EnrollmentBatchStep(
    val clazzId: String,
    val name: String,
    val clazzType: String,
    val from: Int,
    val to: Int,
    /** 这一步做完后的剩余权重。 */
    val remainingAfter: Int,
) {
    val kind: EnrollmentBatchStepKind
        get() = when {
            to == 0 -> EnrollmentBatchStepKind.WITHDRAW
            to < from -> EnrollmentBatchStepKind.DECREASE
            else -> EnrollmentBatchStepKind.INCREASE
        }

    /** 正数 = 返还给剩余，负数 = 从剩余里扣。 */
    val refund: Int get() = from - to
}

sealed interface EnrollmentBatchPlan {
    data class Ready(
        val steps: List<EnrollmentBatchStep>,
        val remainingBefore: Int,
        val remainingAfter: Int,
    ) : EnrollmentBatchPlan

    /** 没有改动。 */
    data object Empty : EnrollmentBatchPlan

    data class Invalid(val reason: String, val clazzId: String? = null) : EnrollmentBatchPlan
}

object EnrollmentBatchPlanner {

    /**
     * @param courses 当前轮次可调权重的已选课
     * @param targets clazzId → 目标权重；没有的或等于当前值的不动；0 = 退选
     * @param remaining 当前剩余权重；未知时不能规划
     */
    fun plan(
        courses: List<EnrollmentSelectedCourse>,
        targets: Map<String, Int>,
        remaining: Int?,
    ): EnrollmentBatchPlan {
        data class Change(val course: EnrollmentSelectedCourse, val from: Int, val to: Int)

        val changes = courses.mapNotNull { course ->
            val from = course.weight ?: return@mapNotNull null
            val to = targets[course.clazzId] ?: return@mapNotNull null
            if (to == from) null else Change(course, from, to)
        }
        if (changes.isEmpty()) return EnrollmentBatchPlan.Empty
        changes.firstOrNull { it.to != 0 && (it.to < EnrollmentWeightBudget.MIN_COURSE_WEIGHT || it.to > EnrollmentWeightBudget.MAX_COURSE_WEIGHT) }
            ?.let {
                return EnrollmentBatchPlan.Invalid(
                    "「${it.course.name}」至少 ${EnrollmentWeightBudget.MIN_COURSE_WEIGHT} 点，填 0 表示退选",
                    it.course.clazzId,
                )
            }
        changes.firstOrNull { it.to < 0 }?.let {
            return EnrollmentBatchPlan.Invalid("「${it.course.name}」的权重不能为负数", it.course.clazzId)
        }
        val start = remaining ?: return EnrollmentBatchPlan.Invalid("暂时无法获取剩余权重，请刷新后再试")
        val end = start + changes.sumOf { it.from - it.to }
        if (end < 0) return EnrollmentBatchPlan.Invalid("超出可用权重 ${-end} 点")

        // 返还的先做：退选 → 调低（返还多的在前，尽早腾出权重）→ 调高（花得少的在前）。
        val ordered = changes.filter { it.to == 0 } +
            changes.filter { it.to in 1 until it.from }.sortedByDescending { it.from - it.to } +
            changes.filter { it.to > it.from }.sortedBy { it.to - it.from }
        var left = start
        val steps = ordered.map { change ->
            // 重投那一刻：先退选返还 from，再扣 to。
            check(left + change.from >= change.to) { "plan ordering broke budget" }
            left += change.from - change.to
            EnrollmentBatchStep(
                clazzId = change.course.clazzId,
                name = change.course.name,
                clazzType = change.course.clazzType,
                from = change.from,
                to = change.to,
                remainingAfter = left,
            )
        }
        return EnrollmentBatchPlan.Ready(steps, remainingBefore = start, remainingAfter = left)
    }
}

enum class EnrollmentBatchStepStatus { PENDING, RUNNING, DONE, FAILED, SKIPPED }

data class EnrollmentBatchRun(
    val plan: EnrollmentBatchPlan.Ready,
    val statuses: List<EnrollmentBatchStepStatus> = plan.steps.map { EnrollmentBatchStepStatus.PENDING },
    /** 失败那一步的原因。 */
    val failure: String? = null,
    val finished: Boolean = false,
) {
    val doneCount: Int get() = statuses.count { it == EnrollmentBatchStepStatus.DONE }
    val runningIndex: Int get() = statuses.indexOf(EnrollmentBatchStepStatus.RUNNING)
    val succeeded: Boolean get() = finished && failure == null

    /** 已完成步骤之后的剩余权重（还没开始就是起始值）。 */
    val remainingNow: Int
        get() = plan.steps.withIndex().lastOrNull { statuses[it.index] == EnrollmentBatchStepStatus.DONE }
            ?.value?.remainingAfter ?: plan.remainingBefore
}

/**
 * 按顺序执行。某一步失败就停，后面的步骤标记为跳过：
 * 因为返还权重的步骤排在前面，中途停下只会让剩余变多，不会出现权重不够的状态。
 */
object EnrollmentBatchRunner {
    suspend fun run(
        plan: EnrollmentBatchPlan.Ready,
        execute: suspend (EnrollmentBatchStep) -> EnrollmentOutcome,
        onUpdate: (EnrollmentBatchRun) -> Unit,
    ): EnrollmentBatchRun {
        var run = EnrollmentBatchRun(plan)
        onUpdate(run)
        for ((index, step) in plan.steps.withIndex()) {
            run = run.copy(statuses = run.statuses.with(index, EnrollmentBatchStepStatus.RUNNING))
            onUpdate(run)
            val outcome = execute(step)
            val ok = outcome is EnrollmentOutcome.Success ||
                (step.kind == EnrollmentBatchStepKind.WITHDRAW && outcome is EnrollmentOutcome.AlreadyWithdrawn)
            if (ok) {
                run = run.copy(statuses = run.statuses.with(index, EnrollmentBatchStepStatus.DONE))
                onUpdate(run)
                continue
            }
            val statuses = run.statuses.mapIndexed { i, s ->
                when {
                    i == index -> EnrollmentBatchStepStatus.FAILED
                    i > index -> EnrollmentBatchStepStatus.SKIPPED
                    else -> s
                }
            }
            run = run.copy(
                statuses = statuses,
                failure = outcome.message.ifBlank { "操作失败" },
                finished = true,
            )
            onUpdate(run)
            return run
        }
        run = run.copy(finished = true)
        onUpdate(run)
        return run
    }

    private fun <T> List<T>.with(index: Int, value: T): List<T> = mapIndexed { i, v -> if (i == index) value else v }
}

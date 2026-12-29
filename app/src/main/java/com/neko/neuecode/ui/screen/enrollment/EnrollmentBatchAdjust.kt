package com.neko.neuecode.ui.screen.enrollment

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateIntAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Remove
import androidx.compose.material.icons.outlined.Undo
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.neko.neuecode.domain.enrollment.EnrollmentBatchPlan
import com.neko.neuecode.domain.enrollment.EnrollmentBatchPlanner
import com.neko.neuecode.domain.enrollment.EnrollmentBatchRun
import com.neko.neuecode.domain.enrollment.EnrollmentBatchStep
import com.neko.neuecode.domain.enrollment.EnrollmentBatchStepKind
import com.neko.neuecode.domain.enrollment.EnrollmentBatchStepStatus
import com.neko.neuecode.domain.enrollment.EnrollmentSelectedCourse
import com.neko.neuecode.domain.enrollment.EnrollmentWeightBudget
import com.neko.neuecode.ui.components.PanelShape

private val DoneGreen = Color(0xFF2E9D5B)

/** 「已选」页的批量调整：先编辑目标权重，确认后按规划好的顺序一步步执行，全程在同一个全屏页里展示。 */
@Composable
internal fun BatchAdjustDialog(
    state: EnrollmentUiState,
    onStart: (Map<String, Int>) -> Unit,
    onClose: () -> Unit,
) {
    val run = state.batchRun
    val running = run != null && !run.finished
    Dialog(
        onDismissRequest = { if (!running) onClose() },
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnBackPress = !running,
            dismissOnClickOutside = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(
                Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding(),
            ) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = onClose, enabled = !running) {
                        Icon(Icons.Outlined.Close, contentDescription = "关闭")
                    }
                    Text(
                        if (run == null) "批量调整" else "正在调整权重".takeIf { running } ?: "调整结果",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                if (run == null) {
                    BatchEditPane(state = state, onStart = onStart)
                } else {
                    BatchRunPane(run = run, progressMessage = state.message, onClose = onClose)
                }
            }
        }
    }
}

// ------------------------------------------------------------------ 编辑

@Composable
private fun BatchEditPane(state: EnrollmentUiState, onStart: (Map<String, Int>) -> Unit) {
    val courses = state.editableSelected
    val remaining = state.session?.remainingWeight
    val inputs = remember { mutableStateMapOf<String, String>() }
    fun textOf(course: EnrollmentSelectedCourse) = inputs[course.clazzId] ?: (course.weight ?: 0).toString()

    val targets = courses.associate { course -> course.clazzId to (textOf(course).toIntOrNull() ?: -1) }
        .filter { (id, v) -> v != courses.first { it.clazzId == id }.weight }
    val blank = courses.firstOrNull { textOf(it).isBlank() }
    val plan = if (blank != null) {
        EnrollmentBatchPlan.Invalid("请填写「${blank.name}」的权重", blank.clazzId)
    } else {
        EnrollmentBatchPlanner.plan(courses, targets, remaining)
    }
    val after = remaining?.let { r ->
        r + courses.sumOf { c -> (c.weight ?: 0) - (textOf(c).toIntOrNull() ?: (c.weight ?: 0)) }
    }
    val total = remaining?.let { it + courses.sumOf { c -> c.weight ?: 0 } }

    Column(Modifier.fillMaxSize()) {
        BudgetSummary(before = remaining, after = after, total = total)
        Text(
            "改成想要的权重，没改的课不会动。填 0 表示退选。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        )
        LazyColumn(
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            itemsIndexed(courses, key = { _, c -> c.clazzId }) { _, course ->
                BatchCourseRow(
                    course = course,
                    text = textOf(course),
                    invalid = (plan as? EnrollmentBatchPlan.Invalid)?.clazzId == course.clazzId,
                    onText = { inputs[course.clazzId] = it },
                )
            }
        }
        HorizontalDivider()
        BatchPlanFooter(plan = plan, onStart = { onStart(targets) })
    }
}

@Composable
private fun BudgetSummary(before: Int?, after: Int?, total: Int?) {
    val over = after != null && after < 0
    val shown by animateIntAsState(after ?: 0, tween(250), label = "after")
    Surface(
        shape = PanelShape,
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp),
    ) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.Bottom) {
                Column(Modifier.weight(1f)) {
                    Text("调整后剩余", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(
                        if (after == null) "—" else "$shown",
                        fontSize = 32.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (over) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                    )
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text("现在剩余 ${before ?: "—"}", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (total != null) {
                        Text("共 $total 点", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            if (total != null && total > 0 && after != null) {
                val used by animateFloatAsState(((total - after).toFloat() / total).coerceIn(0f, 1f), tween(250), label = "used")
                LinearProgressIndicator(
                    progress = { used },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(8.dp)
                        .clip(RoundedCornerShape(4.dp)),
                    color = if (over) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                    trackColor = MaterialTheme.colorScheme.surface,
                )
                if (over) {
                    Text(
                        "超出 ${-after} 点，请调低其他课程",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        }
    }
}

@Composable
private fun BatchCourseRow(
    course: EnrollmentSelectedCourse,
    text: String,
    invalid: Boolean,
    onText: (String) -> Unit,
) {
    val from = course.weight ?: 0
    val to = text.toIntOrNull()
    val changed = to != null && to != from
    val withdraw = to == 0
    val borderColor by animateColorAsState(
        when {
            invalid -> MaterialTheme.colorScheme.error
            withdraw -> MaterialTheme.colorScheme.error.copy(alpha = 0.6f)
            changed -> MaterialTheme.colorScheme.primary
            else -> Color.Transparent
        },
        label = "rowBorder",
    )
    Surface(
        shape = PanelShape,
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 1.dp,
        modifier = Modifier
            .fillMaxWidth()
            .border(1.5.dp, borderColor, PanelShape),
    ) {
        Column(Modifier.padding(start = 14.dp, end = 6.dp, top = 10.dp, bottom = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        course.name,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textDecoration = if (withdraw) TextDecoration.LineThrough else null,
                        color = if (withdraw) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        listOfNotNull(
                            "当前 $from 点",
                            course.bidCount?.let { b -> course.capacity?.let { "投注 $b / $it" } ?: "投注 $b" },
                        ).joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(onClick = {
                    val next = ((to ?: from) - 5).let { if (it in 1 until EnrollmentWeightBudget.MIN_COURSE_WEIGHT) 0 else it }
                    onText(next.coerceAtLeast(0).toString())
                }) { Icon(Icons.Outlined.Remove, contentDescription = "减 5") }
                OutlinedTextField(
                    value = text,
                    onValueChange = { if (it.length <= 4 && it.all { ch -> ch in '0'..'9' }) onText(it) },
                    singleLine = true,
                    isError = invalid,
                    textStyle = MaterialTheme.typography.titleMedium.copy(textAlign = TextAlign.Center, fontWeight = FontWeight.SemiBold),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.width(76.dp),
                )
                IconButton(onClick = {
                    val base = to ?: from
                    val next = if (base == 0) EnrollmentWeightBudget.MIN_COURSE_WEIGHT else base + 5
                    onText(next.coerceAtMost(EnrollmentWeightBudget.MAX_COURSE_WEIGHT).toString())
                }) { Icon(Icons.Outlined.Add, contentDescription = "加 5") }
            }
            Row(
                Modifier
                    .fillMaxWidth()
                    .height(36.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.weight(1f)) {
                    when {
                        withdraw -> DeltaChip("将退选 · 返还 $from 点", MaterialTheme.colorScheme.error)
                        changed -> DeltaChip(
                            "$from → $to · " + if (to!! < from) "返还 ${from - to}" else "多投 ${to - from}",
                            if (to < from) DoneGreen else MaterialTheme.colorScheme.primary,
                        )
                    }
                }
                if (changed) {
                    TextButton(onClick = { onText(from.toString()) }) {
                        Icon(Icons.Outlined.Undo, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("还原")
                    }
                }
                if (!withdraw) {
                    TextButton(onClick = { onText("0") }) {
                        Text("退选", color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        }
    }
}

@Composable
private fun DeltaChip(text: String, color: Color) {
    Surface(shape = RoundedCornerShape(8.dp), color = color.copy(alpha = 0.12f)) {
        Text(
            text,
            color = color,
            style = MaterialTheme.typography.labelLarge,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
        )
    }
}

@Composable
private fun BatchPlanFooter(plan: EnrollmentBatchPlan, onStart: () -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        when (plan) {
            is EnrollmentBatchPlan.Ready -> {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { expanded = !expanded }
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "将按 ${plan.steps.size} 步进行，先返还、后多投，全程权重够用",
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f),
                    )
                    Icon(if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, contentDescription = "查看顺序")
                }
                AnimatedVisibility(expanded) {
                    Column(
                        Modifier.fillMaxWidth().heightIn(max = 220.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        plan.steps.forEachIndexed { i, step ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    "${i + 1}",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onPrimary,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier
                                        .size(20.dp)
                                        .background(MaterialTheme.colorScheme.primary, CircleShape)
                                        .padding(top = 1.dp),
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(stepTitle(step), style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text("剩余 ${step.remainingAfter}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
                Button(onClick = onStart, modifier = Modifier.fillMaxWidth()) {
                    Text("开始调整")
                }
            }
            is EnrollmentBatchPlan.Invalid -> {
                Text(plan.reason, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                Button(onClick = {}, enabled = false, modifier = Modifier.fillMaxWidth()) { Text("开始调整") }
            }
            EnrollmentBatchPlan.Empty -> {
                Text("还没有改动", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Button(onClick = {}, enabled = false, modifier = Modifier.fillMaxWidth()) { Text("开始调整") }
            }
        }
    }
}

private fun stepTitle(step: EnrollmentBatchStep): String = when (step.kind) {
    EnrollmentBatchStepKind.WITHDRAW -> "退选「${step.name}」"
    EnrollmentBatchStepKind.DECREASE -> "「${step.name}」${step.from} → ${step.to}"
    EnrollmentBatchStepKind.INCREASE -> "「${step.name}」${step.from} → ${step.to}"
}

private fun stepDetail(step: EnrollmentBatchStep): String = when (step.kind) {
    EnrollmentBatchStepKind.WITHDRAW -> "返还 ${step.from} 点"
    EnrollmentBatchStepKind.DECREASE -> "返还 ${step.refund} 点"
    EnrollmentBatchStepKind.INCREASE -> "多投 ${-step.refund} 点"
}

// ------------------------------------------------------------------ 执行

@Composable
private fun BatchRunPane(run: EnrollmentBatchRun, progressMessage: String, onClose: () -> Unit) {
    val steps = run.plan.steps
    val remaining by animateIntAsState(run.remainingNow, tween(500), label = "remaining")
    val progress by animateFloatAsState(run.doneCount.toFloat() / steps.size.coerceAtLeast(1), tween(500), label = "progress")
    val failedIndex = run.statuses.indexOf(EnrollmentBatchStepStatus.FAILED)
    Column(Modifier.fillMaxSize()) {
        Surface(
            shape = PanelShape,
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 4.dp),
        ) {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.Bottom) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            when {
                                !run.finished -> "第 ${run.runningIndex.coerceAtLeast(0) + 1} / ${steps.size} 步"
                                run.succeeded -> "全部完成"
                                else -> "完成 ${run.doneCount} / ${steps.size} 步"
                            },
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = when {
                                run.succeeded -> DoneGreen
                                run.finished -> MaterialTheme.colorScheme.error
                                else -> MaterialTheme.colorScheme.onSurface
                            },
                        )
                        Text("剩余权重", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Text("$remaining", fontSize = 32.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                }
                LinearProgressIndicator(
                    progress = { progress },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(8.dp)
                        .clip(RoundedCornerShape(4.dp)),
                    color = if (run.finished && !run.succeeded) MaterialTheme.colorScheme.error
                    else if (run.succeeded) DoneGreen else MaterialTheme.colorScheme.primary,
                    trackColor = MaterialTheme.colorScheme.surface,
                )
            }
        }
        LazyColumn(
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
        ) {
            itemsIndexed(steps, key = { i, s -> "$i-${s.clazzId}" }) { index, step ->
                TimelineRow(
                    step = step,
                    status = run.statuses[index],
                    isLast = index == steps.lastIndex,
                    detail = when (run.statuses[index]) {
                        EnrollmentBatchStepStatus.RUNNING -> progressMessage.ifBlank { "正在处理…" }
                        EnrollmentBatchStepStatus.FAILED -> run.failure.orEmpty()
                        else -> ""
                    },
                )
            }
        }
        HorizontalDivider()
        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            when {
                !run.finished -> Text(
                    "调整完成前请不要离开这个页面",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                !run.succeeded -> Text(
                    if (failedIndex >= 0 && failedIndex < steps.lastIndex) {
                        "后面的步骤没有进行。已完成的步骤都保留着，剩余权重可以再次分配。"
                    } else {
                        "已完成的步骤都保留着，剩余权重可以再次分配。"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Button(onClick = onClose, enabled = run.finished, modifier = Modifier.fillMaxWidth()) {
                Text(if (run.finished) "完成" else "调整中…")
            }
        }
    }
}

@Composable
private fun TimelineRow(
    step: EnrollmentBatchStep,
    status: EnrollmentBatchStepStatus,
    isLast: Boolean,
    detail: String,
) {
    val lineColor by animateColorAsState(
        if (status == EnrollmentBatchStepStatus.DONE) DoneGreen else MaterialTheme.colorScheme.outlineVariant,
        label = "line",
    )
    Row(Modifier.height(IntrinsicSize.Min)) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .width(28.dp)
                .fillMaxHeight(),
        ) {
            StatusDot(status)
            if (!isLast) {
                Box(
                    Modifier
                        .width(2.dp)
                        .weight(1f)
                        .background(lineColor),
                )
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(
            Modifier
                .weight(1f)
                .padding(bottom = if (isLast) 0.dp else 18.dp),
        ) {
            val dim = status == EnrollmentBatchStepStatus.SKIPPED || status == EnrollmentBatchStepStatus.PENDING
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stepTitle(step),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = if (status == EnrollmentBatchStepStatus.RUNNING) FontWeight.Bold else FontWeight.SemiBold,
                    color = if (dim) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    "剩余 ${step.remainingAfter}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.widthIn(min = 48.dp),
                    textAlign = TextAlign.End,
                )
            }
            Text(
                when (status) {
                    EnrollmentBatchStepStatus.SKIPPED -> "未进行"
                    else -> stepDetail(step)
                },
                style = MaterialTheme.typography.bodySmall,
                color = when {
                    status == EnrollmentBatchStepStatus.SKIPPED -> MaterialTheme.colorScheme.onSurfaceVariant
                    step.refund > 0 -> DoneGreen
                    else -> MaterialTheme.colorScheme.primary
                },
            )
            if (detail.isNotBlank()) {
                Text(
                    detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (status == EnrollmentBatchStepStatus.FAILED) MaterialTheme.colorScheme.error
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
    }
}

@Composable
private fun StatusDot(status: EnrollmentBatchStepStatus) {
    val size = 24.dp
    when (status) {
        EnrollmentBatchStepStatus.RUNNING -> Box(Modifier.size(size), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.5.dp)
        }
        EnrollmentBatchStepStatus.DONE -> Box(
            Modifier
                .size(size)
                .background(DoneGreen, CircleShape),
            contentAlignment = Alignment.Center,
        ) { Icon(Icons.Outlined.Check, contentDescription = "已完成", tint = Color.White, modifier = Modifier.size(16.dp)) }
        EnrollmentBatchStepStatus.FAILED -> Box(
            Modifier
                .size(size)
                .background(MaterialTheme.colorScheme.error, CircleShape),
            contentAlignment = Alignment.Center,
        ) { Icon(Icons.Outlined.Close, contentDescription = "失败", tint = MaterialTheme.colorScheme.onError, modifier = Modifier.size(16.dp)) }
        EnrollmentBatchStepStatus.PENDING, EnrollmentBatchStepStatus.SKIPPED -> Box(
            Modifier
                .size(size)
                .border(2.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape),
        )
    }
}

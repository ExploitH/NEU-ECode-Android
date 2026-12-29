package com.neko.neuecode.ui.screen.enrollment

import android.app.Activity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.Checklist
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.MenuBook
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.SearchOff
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.neko.neuecode.domain.enrollment.EnrollmentBatch
import com.neko.neuecode.domain.enrollment.EnrollmentBatchMode
import com.neko.neuecode.domain.enrollment.EnrollmentClassTypes
import com.neko.neuecode.domain.enrollment.EnrollmentCourse
import com.neko.neuecode.domain.enrollment.EnrollmentOutcome
import com.neko.neuecode.domain.enrollment.EnrollmentSelectedCourse
import com.neko.neuecode.domain.enrollment.EnrollmentSessionMeta
import com.neko.neuecode.domain.enrollment.EnrollmentWeightBudget
import com.neko.neuecode.ui.components.BrandLoadingMark
import com.neko.neuecode.ui.components.EmptyState
import com.neko.neuecode.ui.components.InfoBanner
import com.neko.neuecode.ui.components.Panel
import com.neko.neuecode.ui.enrollment.EnrollmentPortalActivity

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EnrollmentScreen(
    onBack: () -> Unit,
    viewModel: EnrollmentViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val portalLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        viewModel.onPortalReturned(result.resultCode == Activity.RESULT_OK)
    }
    val openPortal: () -> Unit = {
        portalLauncher.launch(EnrollmentPortalActivity.createIntent(context))
    }
    val openPortalForBatch: (String) -> Unit = { code ->
        portalLauncher.launch(EnrollmentPortalActivity.createIntent(context, code))
    }

    LaunchedEffect(Unit) { viewModel.onScreenStarted() }

    Box(Modifier.fillMaxSize()) {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = { Text("选课") },
                    navigationIcon = {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                        }
                    },
                    actions = {
                        IconButton(
                            onClick = viewModel::refreshCurrentTab,
                            enabled = state.session != null && !state.busy,
                        ) {
                            if (state.busy) {
                                CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                            } else {
                                Icon(Icons.Outlined.Sync, contentDescription = "刷新")
                            }
                        }
                    },
                )
            },
        ) { padding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
            ) {
                SessionHeader(state = state, onOpenPortal = openPortal, onSelectBatch = { batch -> openPortalForBatch(batch.code) })
                if (state.message.isNotBlank()) {
                    InfoBanner(
                        icon = if (state.outsideWindow) Icons.Outlined.Schedule else Icons.Outlined.Info,
                        message = state.message,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 2.dp),
                    )
                }
                if (state.session != null) {
                    TabRow(selectedTabIndex = state.tab.ordinal) {
                        EnrollmentTab.entries.forEach { tab ->
                            Tab(
                                selected = state.tab == tab,
                                onClick = { viewModel.selectTab(tab) },
                                text = { Text(tab.label) },
                            )
                        }
                    }
                    when (state.tab) {
                        EnrollmentTab.COURSES -> CoursesTab(state, viewModel, onOpenPortal = openPortal)
                        EnrollmentTab.SELECTED -> SelectedTab(state, viewModel, onOpenPortal = openPortal)
                    }
                } else {
                    Spacer(Modifier.height(4.dp))
                }
            }
        }
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomEnd) {
            EnrollmentSessionProbe(
                request = state.refreshRequest,
                batchId = state.session?.batchId,
                onResult = viewModel::onProbeResult,
            )
        }
        state.outcome?.let { outcome ->
            OutcomeDialog(outcome = outcome, onDismiss = viewModel::dismissOutcome)
        }
    }
}

@Composable
private fun SessionHeader(
    state: EnrollmentUiState,
    onOpenPortal: () -> Unit,
    onSelectBatch: (EnrollmentBatch) -> Unit,
) {
    val session = state.session
    Panel(Modifier.padding(horizontal = 12.dp, vertical = 4.dp)) {
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
            if (session == null) {
                Text(
                    if (state.outsideWindow) "当前没有可用的选课轮次" else "尚未同步选课会话",
                    style = MaterialTheme.typography.titleMedium,
                )
                Text(
                    "先打开选课官网完成登录并进入当前轮次；返回后这里会显示课程、已选和权重。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp),
                )
                if (state.autoRefreshing) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(top = 4.dp),
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        Text("正在自动刷新登录态…", style = MaterialTheme.typography.bodySmall)
                    }
                }
                Button(
                    onClick = onOpenPortal,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp),
                ) { Text("打开选课官网") }
            } else {
                var expanded by remember { mutableStateOf(false) }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(Modifier.weight(1f)) {
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable(enabled = !state.busy) { expanded = true }
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Text(
                                listOf(session.schoolTerm, session.displayName)
                                    .filter { it.isNotBlank() }
                                    .joinToString(" "),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            Icon(
                                Icons.Outlined.ExpandMore,
                                contentDescription = "切换阶段 / 重新同步",
                                modifier = Modifier.size(20.dp),
                            )
                        }
                        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                            session.batches.forEach { batch ->
                                DropdownMenuItem(
                                    text = {
                                        Column {
                                            Text(
                                                batch.name.ifBlank { "未命名轮次" },
                                                fontWeight = if (batch.code == session.batchId) FontWeight.SemiBold
                                                else FontWeight.Normal,
                                            )
                                            val sub = listOf(
                                                batch.schoolTerm,
                                                batch.modeLabel,
                                                if (batch.canSelect) "" else batch.reason.ifBlank { "当前不可选" },
                                            ).filter { it.isNotBlank() }.joinToString(" · ")
                                            if (sub.isNotBlank()) {
                                                Text(
                                                    sub,
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                )
                                            }
                                        }
                                    },
                                    enabled = batch.canSelect && !state.busy,
                                    onClick = {
                                        expanded = false
                                        if (batch.code != session.batchId) onSelectBatch(batch)
                                    },
                                    trailingIcon = if (batch.code == session.batchId) {
                                        { Icon(Icons.Outlined.Check, contentDescription = "当前轮次") }
                                    } else {
                                        null
                                    },
                                )
                            }
                            if (session.batches.isNotEmpty()) HorizontalDivider()
                            DropdownMenuItem(
                                text = { Text("重新同步选课会话") },
                                onClick = {
                                    expanded = false
                                    onOpenPortal()
                                },
                            )
                        }
                    }
                    if (state.autoRefreshing) {
                        Text(
                            "自动刷新中",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else {
                        Tag(session.modeLabel, emphasized = session.mode != EnrollmentBatchMode.UNKNOWN)
                    }
                }
                if (session.mode == EnrollmentBatchMode.WEIGHT || session.remainingWeight != null) {
                    val remaining = session.remainingWeight
                    val assigned = if (state.selectedLoaded) state.selected.mapNotNull { it.weight }.sum() else null
                    val total = if (remaining != null && assigned != null) remaining + assigned else null
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            if (remaining != null) {
                                "剩余 $remaining" + (total?.let { " / 共 $it" } ?: "")
                            } else {
                                "剩余 —"
                            },
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = if (remaining == 0) MaterialTheme.colorScheme.error
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (total != null && total > 0) {
                            LinearProgressIndicator(
                                progress = { (remaining ?: 0).toFloat() / total.toFloat() },
                                modifier = Modifier
                                    .weight(1f)
                                    .height(6.dp)
                                    .clip(RoundedCornerShape(3.dp)),
                                color = if (remaining == 0) MaterialTheme.colorScheme.error
                                else MaterialTheme.colorScheme.primary,
                                trackColor = MaterialTheme.colorScheme.surfaceVariant,
                            )
                        } else {
                            LinearProgressIndicator(
                                modifier = Modifier
                                    .weight(1f)
                                    .height(6.dp)
                                    .clip(RoundedCornerShape(3.dp)),
                                color = MaterialTheme.colorScheme.outlineVariant,
                                trackColor = MaterialTheme.colorScheme.surfaceVariant,
                            )
                        }
                    }
                    if (session.mode == EnrollmentBatchMode.UNKNOWN && session.batchId.isNotBlank()) {
                        Text(
                            "未识别轮次类型",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun Tag(text: String, emphasized: Boolean = false) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = if (emphasized) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
    ) {
        Text(
            text,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
            style = MaterialTheme.typography.labelMedium,
            color = if (emphasized) MaterialTheme.colorScheme.onPrimaryContainer
            else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CoursesTab(
    state: EnrollmentUiState,
    viewModel: EnrollmentViewModel,
    onOpenPortal: () -> Unit,
) {
    val types = state.classTypes.ifEmpty { EnrollmentClassTypes.fallback }
    val mode = state.session?.mode ?: EnrollmentBatchMode.UNKNOWN
    var confirmCourse by remember { mutableStateOf<EnrollmentCourse?>(null) }
    var weightCourse by remember { mutableStateOf<EnrollmentCourse?>(null) }
    var pendingDialog by remember { mutableStateOf(false) }
    var searchOpen by remember { mutableStateOf(false) }
    var showEmptyTypes by remember { mutableStateOf(false) }
    // 探测到 0 门的分类默认收起，放进「其他 N」里，不再占一整排。
    val hiddenTypes = if (showEmptyTypes) emptyList() else types.filter {
        (state.categoryCounts[it.code] ?: -1) == 0 && it.code != state.classType
    }
    val visibleTypes = if (hiddenTypes.isEmpty()) types else types - hiddenTypes.toSet()
    Column(Modifier.fillMaxSize()) {
        state.pendingReadd?.let { pending ->
            val stillSelected = state.selectedLoaded && state.selected.any { it.clazzId == pending.clazzId }
            if (!stillSelected) {
                Panel(
                    Modifier
                        .padding(horizontal = 12.dp, vertical = 4.dp)
                        .fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                "上次撤回：${pending.name}",
                                style = MaterialTheme.typography.bodyMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                "原权重 ${pending.weight} 点 · 一点按钮就投回去",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        TextButton(onClick = { pendingDialog = true }) { Text("再投一次") }
                        IconButton(onClick = viewModel::dismissPendingReadd) {
                            Icon(Icons.Outlined.Close, contentDescription = "忽略")
                        }
                    }
                }
            }
        }
        LazyRow(
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            items(visibleTypes, key = { it.code }) { type ->
                val count = state.categoryCounts[type.code]
                FilterChip(
                    selected = type.code == state.classType,
                    onClick = { viewModel.selectClassType(type.code) },
                    label = { Text(if (count != null) "${type.name} $count" else type.name, maxLines = 1) },
                )
            }
            if (hiddenTypes.isNotEmpty()) {
                item(key = "__empty_types__") {
                    FilterChip(
                        selected = false,
                        onClick = { showEmptyTypes = true },
                        label = { Text("其他 ${hiddenTypes.size}") },
                    )
                }
            }
        }
        if (searchOpen || state.search.isNotBlank()) {
            OutlinedTextField(
                value = state.search,
                onValueChange = viewModel::setSearch,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp),
                placeholder = { Text("搜索课程：课程名 / 教师 / 班号") },
                leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
                trailingIcon = if (state.search.isNotEmpty()) {
                    {
                        IconButton(onClick = { viewModel.setSearch("") }) {
                            Icon(Icons.Outlined.Close, contentDescription = "清空筛选")
                        }
                    }
                } else {
                    null
                },
                singleLine = true,
            )
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                if (state.search.isBlank()) {
                    "已加载 ${state.courses.size} 门" +
                        (state.total?.takeIf { it > state.courses.size }?.let { " / 共 $it 门" } ?: "") +
                        (if (state.hasMore) " · 还有更多" else "")
                } else {
                    "匹配 ${state.visibleCourses.size} / 已加载 ${state.courses.size} 门" +
                        (if (state.hasMore) " · 还有更多未加载" else "")
                },
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            IconButton(
                onClick = {
                    if (searchOpen && state.search.isBlank()) searchOpen = false else searchOpen = true
                },
            ) {
                Icon(Icons.Outlined.Search, contentDescription = "搜索课程")
            }
            TextButton(
                onClick = viewModel::refreshCacheAndReload,
                enabled = !state.refreshingCache && !state.loadingCourses && !state.autoRefreshing,
            ) {
                Text(if (state.refreshingCache) "刷新中…" else "刷新缓存")
            }
        }
        when {
            state.loadingCourses && state.courses.isEmpty() -> {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    BrandLoadingMark(caption = "正在读取课程列表")
                }
            }
            state.courses.isEmpty() -> {
                EmptyState(
                    icon = Icons.Outlined.MenuBook,
                    title = "还没有课程",
                    message = if (state.loadedOnce) "这个分类下没有课程" else "点下方按钮读取当前分类的课程列表",
                    action = {
                        Button(
                            onClick = { viewModel.loadCatalog(reset = true) },
                            enabled = !state.loadingCourses,
                        ) { Text("读取课程") }
                    },
                )
            }
            state.visibleCourses.isEmpty() -> {
                EmptyState(
                    icon = Icons.Outlined.SearchOff,
                    title = "没有匹配的课程",
                    message = "换个关键词试试",
                )
            }
            else -> {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    val selectedIds = state.selected.map { it.clazzId }.toSet()
                    items(state.visibleCourses, key = { it.clazzId }) { course ->
                        CourseCard(
                            course = course,
                            mode = mode,
                            busy = state.busy,
                            selectedKnown = state.selectedLoaded,
                            inSelectedList = if (state.selectedLoaded) course.clazzId in selectedIds else course.selected,
                            onSelect = { confirmCourse = course },
                            onGrantWeight = { weightCourse = course },
                            onOpenPortal = onOpenPortal,
                        )
                    }
                    if (state.hasMore) {
                        item {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 8.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                if (state.loadingMore) {
                                    CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp)
                                } else {
                                    OutlinedButton(onClick = viewModel::loadMore, enabled = !state.busy) {
                                        Text("加载更多")
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    weightCourse?.let { course ->
        WeightDialog(
            title = "投放权重",
            name = course.name,
            clazzId = course.clazzId,
            currentWeight = null,
            hint = "会先刷新缓存取最新课程参数，直接投放权重（weightAdd 会把课选上），再回读已选确认。",
            budget = state.budget,
            busy = state.writing,
            onConfirm = { target ->
                weightCourse = null
                viewModel.grantWeight(course, target)
            },
            onDismiss = { if (!state.writing) weightCourse = null },
        )
    }
    state.pendingReadd?.let { pending ->
        if (pendingDialog) {
            WeightDialog(
                title = "再投一次",
                name = pending.name,
                clazzId = pending.clazzId,
                currentWeight = null,
                initialWeight = pending.weight,
                hint = "按记下来的参数直接把课投回去（weightAdd 自己会把课选上），并回读已选确认。",
                budget = state.budget,
                busy = state.writing,
                onConfirm = { target ->
                    pendingDialog = false
                    viewModel.grantPendingReadd(target)
                },
                onDismiss = { if (!state.writing) pendingDialog = false },
            )
        }
    }
    confirmCourse?.let { course ->
        AlertDialog(
            onDismissRequest = { if (!state.writing) confirmCourse = null },
            title = { Text("提交选课？") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(course.name, fontWeight = FontWeight.SemiBold)
                    Text(
                        listOf(course.teacher, course.clazzId, course.typeLabel)
                            .filter { it.isNotBlank() }
                            .joinToString(" · "),
                    )
                    Text(
                        "会向官网发送一次选课请求。官网返回「入队」不代表选中，最终结果以官网和「已选」为准。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmCourse = null
                        viewModel.submitSelect(course)
                    },
                    enabled = !state.writing,
                ) { Text("提交") }
            },
            dismissButton = {
                TextButton(onClick = { confirmCourse = null }, enabled = !state.writing) { Text("取消") }
            },
        )
    }
}

@Composable
private fun CourseCard(
    course: EnrollmentCourse,
    mode: EnrollmentBatchMode,
    busy: Boolean,
    selectedKnown: Boolean,
    inSelectedList: Boolean,
    onSelect: () -> Unit,
    onGrantWeight: () -> Unit,
    onOpenPortal: () -> Unit,
) {
    Panel {
        Column(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    course.name,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                Tag(course.typeLabel)
            }
            val sub = listOf(course.teacher, course.clazzId).filter { it.isNotBlank() }.joinToString(" · ")
            if (sub.isNotBlank()) {
                Text(
                    sub,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            val stats = buildList {
                if (mode == EnrollmentBatchMode.WEIGHT) {
                    // 权重批次的 QZXKRS 是「已投注人数」（预选人数），YXRS 恒为 0 不显示；
                    // 只有已选课程上的 TRQZ 才是「我的权重」，不能拿人数当权重。
                    course.bidCount?.let { add("投注人数 $it") }
                    course.capacity?.let { add("容量 $it") }
                    if (inSelectedList) course.weight?.let { add("我的权重 $it") }
                } else {
                    course.bidCount?.let { add("已投注 $it") }
                    course.enrolledCount?.let { add("已选 $it") }
                    course.capacity?.let { add("容量 $it") }
                    course.weight?.takeIf { it > 0 }?.let { add("已投权重 $it") }
                }
            }
            if (stats.isNotEmpty()) {
                Text(
                    stats.joinToString(" · "),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (course.times.isNotEmpty() || course.conflict) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (course.times.isNotEmpty()) {
                        Text(
                            course.times.joinToString("；") { it.label } +
                                (if (course.conflict && course.conflictDesc.isNotBlank()) " · ${course.conflictDesc}" else ""),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                    }
                    if (course.conflict) Tag("时间冲突", emphasized = true)
                }
            }
            if (inSelectedList || course.hasTest || course.hasBook) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (inSelectedList) Tag("已选", emphasized = true)
                    if (course.hasTest) Tag("含实验班")
                    if (course.hasBook) Tag("需选教材")
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                when {
                    mode == EnrollmentBatchMode.GRAB && !inSelectedList -> {
                        Button(
                            onClick = onSelect,
                            enabled = !busy && course.secretVal.isNotBlank(),
                        ) { Text("选这门课") }
                    }
                    mode == EnrollmentBatchMode.GRAB && inSelectedList -> {
                        Text(
                            "已在已选里",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    mode == EnrollmentBatchMode.WEIGHT && !selectedKnown -> {
                        Text(
                            "正在读取已选状态…",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    mode == EnrollmentBatchMode.WEIGHT && !inSelectedList -> {
                        Button(
                            onClick = onGrantWeight,
                            enabled = !busy && course.secretVal.isNotBlank(),
                        ) { Text("投权重") }
                    }
                    mode == EnrollmentBatchMode.WEIGHT && inSelectedList -> {
                        Text(
                            "已选 · 到「已选」调权重",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    else -> {
                        TextButton(onClick = onOpenPortal) { Text("去官网操作") }
                    }
                }
            }
        }
    }
}

@Composable
private fun SelectedTab(
    state: EnrollmentUiState,
    viewModel: EnrollmentViewModel,
    onOpenPortal: () -> Unit,
) {
    val session = state.session ?: return
    val budget = state.budget
    var weightTarget by remember { mutableStateOf<EnrollmentSelectedCourse?>(null) }
    var withdrawTarget by remember { mutableStateOf<EnrollmentSelectedCourse?>(null) }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 12.dp),
    ) {
        Panel(Modifier.padding(top = 4.dp)) {
            Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("可调已投 ${budget.assigned}", style = MaterialTheme.typography.labelLarge)
                    Text(
                        if (budget.remaining != null) "剩余 ${budget.remaining}" else "剩余 —",
                        style = MaterialTheme.typography.labelLarge,
                    )
                    budget.allocatable?.let {
                        Text(
                            "可分配 $it",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
                if (session.mode != EnrollmentBatchMode.WEIGHT) {
                    Text(
                        "当前轮次「${session.modeLabel}」不是权重轮次，不能在 App 里调权重。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "已选 ${state.selected.size} 门",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            TextButton(
                onClick = viewModel::loadSelected,
                enabled = !state.loadingSelected && !state.busy,
            ) {
                Text(if (state.loadingSelected) "刷新中…" else "刷新已选")
            }
        }
        when {
            state.loadingSelected && state.selected.isEmpty() -> {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    BrandLoadingMark(caption = "正在读取已选课程")
                }
            }
            state.selected.isEmpty() -> {
                EmptyState(
                    icon = Icons.Outlined.Checklist,
                    title = "暂无已选课程",
                    message = if (state.selectedLoaded) "官网已选列表是空的" else "点下方按钮读取已选课程",
                    action = {
                        Button(
                            onClick = viewModel::loadSelected,
                            enabled = !state.loadingSelected,
                        ) { Text("刷新已选") }
                    },
                )
            }
            else -> {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    contentPadding = PaddingValues(bottom = 16.dp),
                ) {
                    items(state.selected, key = { it.clazzId }) { course ->
                        SelectedCard(
                            course = course,
                            session = session,
                            busy = state.busy,
                            onWeight = { weightTarget = course },
                            onWithdraw = { withdrawTarget = course },
                        )
                    }
                    item {
                        TextButton(
                            onClick = onOpenPortal,
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text("到官网查看 / 调整选课") }
                    }
                }
            }
        }
    }
    weightTarget?.let { course ->
        WeightDialog(
            title = "改投权重",
            name = course.name,
            clazzId = course.clazzId,
            currentWeight = course.weight,
            hint = "提交后会先撤回旧权重（官网会退选这门课），再用最新课程参数直接投新权重并回读确认；中途失败会按原权重回滚。",
            budget = budget,
            busy = state.writing,
            onConfirm = { target ->
                weightTarget = null
                viewModel.changeWeight(course, target)
            },
            onDismiss = { if (!state.writing) weightTarget = null },
        )
    }
    withdrawTarget?.let { course ->
        AlertDialog(
            onDismissRequest = { if (!state.writing) withdrawTarget = null },
            title = { Text("撤回已投权重？") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(course.name, fontWeight = FontWeight.SemiBold)
                    Text(
                        "会在官网撤回这门课（当前已投 ${course.weight ?: 0} 点，撤退后即被退选）；之后可在「课程」页再点「投权重」把它投回来。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        withdrawTarget = null
                        viewModel.withdrawWeight(course)
                    },
                    enabled = !state.writing,
                ) { Text("撤回") }
            },
            dismissButton = {
                TextButton(onClick = { withdrawTarget = null }, enabled = !state.writing) { Text("取消") }
            },
        )
    }
}

@Composable
private fun SelectedCard(
    course: EnrollmentSelectedCourse,
    session: EnrollmentSessionMeta,
    busy: Boolean,
    onWeight: () -> Unit,
    onWithdraw: () -> Unit,
) {
    val editable = course.weightEditable(session)
    Panel {
        Column(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    course.name,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                Tag(course.typeLabel)
            }
            val sub = listOf(course.teacher, course.source.label).filter { it.isNotBlank() }.joinToString(" · ")
            if (sub.isNotBlank()) {
                Text(
                    sub,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            val stats = buildList {
                add("已投权重 ${course.weight ?: "—"}")
                course.bidCount?.let { add("已投注 $it") }
                course.capacity?.let { add("容量 $it") }
            }
            Text(
                stats.joinToString(" · "),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                when {
                    editable -> {
                        OutlinedButton(onClick = onWeight, enabled = !busy) { Text("改权重") }
                        Spacer(Modifier.width(8.dp))
                        TextButton(onClick = onWithdraw, enabled = !busy) { Text("撤回") }
                    }
                    session.mode != EnrollmentBatchMode.WEIGHT -> {
                        Text(
                            "权重轮次才能调权",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    course.batchId.isNotBlank() && course.batchId != session.batchId -> {
                        Text(
                            "不在当前轮次，不可调",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    course.secretVal.isBlank() || course.clazzType.isBlank() -> {
                        Text(
                            "官网未返回可调权参数",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    course.weight == null -> {
                        Text(
                            "官网未返回权重数值",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    else -> {
                        Text(
                            "当前状态不可调权",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun WeightDialog(
    title: String,
    name: String,
    clazzId: String,
    currentWeight: Int?,
    hint: String,
    budget: EnrollmentWeightBudget,
    busy: Boolean,
    initialWeight: Int? = null,
    onConfirm: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    var text by remember(clazzId) { mutableStateOf((currentWeight ?: initialWeight)?.toString() ?: "") }
    val target = text.toIntOrNull()
    val error = when {
        target == null -> if (text.isBlank()) "请输入目标权重" else "请输入整数"
        else -> budget.check(target, currentWeight)
    }
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(name, fontWeight = FontWeight.SemiBold)
                Text(
                    if (currentWeight != null) "当前 $currentWeight 点 · 每门最低 ${EnrollmentWeightBudget.MIN_COURSE_WEIGHT} 点"
                    else "还未选上 · 每门最低 ${EnrollmentWeightBudget.MIN_COURSE_WEIGHT} 点",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = text,
                    onValueChange = { if (it.length <= 4 && it.all { ch -> ch in '0'..'9' }) text = it },
                    label = { Text("目标权重") },
                    singleLine = true,
                    isError = error != null,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    val maxForThis = budget.allocatable?.let {
                        it - (budget.assigned - (currentWeight ?: 0))
                    }
                    if (maxForThis != null && maxForThis >= EnrollmentWeightBudget.MIN_COURSE_WEIGHT) {
                        TextButton(onClick = {
                            text = maxForThis.coerceAtMost(EnrollmentWeightBudget.MAX_COURSE_WEIGHT).toString()
                        }) { Text("填满 $maxForThis") }
                    }
                    TextButton(onClick = {
                        val next = (target ?: currentWeight ?: 0) + 5
                        text = next.coerceAtMost(EnrollmentWeightBudget.MAX_COURSE_WEIGHT).toString()
                    }) { Text("+5") }
                    TextButton(onClick = {
                        val next = (target ?: currentWeight ?: EnrollmentWeightBudget.MIN_COURSE_WEIGHT) - 5
                        text = next.coerceAtLeast(0).toString()
                    }) { Text("−5") }
                }
                if (error != null) {
                    Text(error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
                val allocatable = budget.allocatable
                if (allocatable != null) {
                    Text(
                        "已投 ${budget.assigned} · 可分配 $allocatable",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    Text(
                        "官网没有给出剩余权重，提交前请自行核对余额。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text(
                    hint,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { if (target != null) onConfirm(target) },
                enabled = target != null && error == null && !busy,
            ) { Text("提交") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !busy) { Text("取消") }
        },
    )
}

@Composable
private fun OutcomeDialog(outcome: EnrollmentOutcome, onDismiss: () -> Unit) {
    val (title, detail) = when (outcome) {
        is EnrollmentOutcome.Enqueued -> "已进入选课队列" to
            "官网已接收这次选课请求（入队），最终结果以官网为准。稍后可在「已选」里刷新确认。"
        is EnrollmentOutcome.Success -> "操作成功" to ""
        is EnrollmentOutcome.AlreadyWithdrawn -> "已撤回" to ""
        is EnrollmentOutcome.NeedsConfirm -> "需要到官网确认" to
            "官网返回 301，要求人工确认。请打开选课官网完成确认。"
        is EnrollmentOutcome.SessionExpired -> "登录态失效" to ""
        is EnrollmentOutcome.RateLimited -> "官网限流" to "请求过于频繁，请稍后重试。"
        is EnrollmentOutcome.Retryable -> "官网繁忙" to "服务端瞬时错误，请稍后重试。"
        is EnrollmentOutcome.NotOpen -> "尚未开放" to ""
        is EnrollmentOutcome.Full -> "名额已满" to ""
        is EnrollmentOutcome.Failed -> "未成功" to ""
        is EnrollmentOutcome.Unrecognized -> "官网返回了未识别结果" to "以官网页面显示为准。"
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (detail.isNotBlank()) Text(detail)
                if (outcome.message.isNotBlank() && outcome.message != detail) {
                    Text(
                        outcome.message,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("知道了") } },
    )
}

package com.neko.neuecode.ui.screen.enrollment

import kotlinx.coroutines.launch
import androidx.compose.runtime.rememberCoroutineScope
import android.app.Activity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.border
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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.Checklist
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.FilterList
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.MenuBook
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.SearchOff
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.pulltorefresh.PullToRefreshContainer
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.SpanStyle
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
import com.neko.neuecode.ui.components.PanelShape
import com.neko.neuecode.ui.enrollment.EnrollmentPortalActivity
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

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
    // 没有登录会话时先看实验性功能说明；本次进入页面内看过一次就不再拦。
    var introChecked by rememberSaveable { mutableStateOf(false) }
    var introPassed by rememberSaveable { mutableStateOf(false) }
    var batchOpen by rememberSaveable { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }
    QuietOutcomeSnackbar(outcome = state.outcome, host = snackbar, onConsumed = viewModel::dismissOutcome)

    Box(Modifier.fillMaxSize()) {
        Scaffold(
            snackbarHost = { SnackbarHost(snackbar) },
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
                if (state.session == null && !introPassed) {
                    EnrollmentIntro(
                        acknowledged = introChecked,
                        onAcknowledgedChange = { introChecked = it },
                        onLogin = {
                            introPassed = true
                            openPortal()
                        },
                    )
                } else {
                    // 不能在 Column（inline）里 return@Column：Compose 1.5.10 会在首帧 SlotTable 越界闪退。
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
                            EnrollmentTab.SELECTED -> SelectedTab(state, viewModel, onOpenPortal = openPortal, onOpenBatch = { batchOpen = true })
                        }
                    } else {
                        Spacer(Modifier.height(4.dp))
                    }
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
        if (batchOpen || state.batchRun != null) {
            BatchAdjustPage(
                state = state,
                onStart = viewModel::runBatch,
                onClose = {
                    viewModel.dismissBatchRun()
                    batchOpen = false
                },
            )
        }
        state.outcome?.takeIf { !it.isQuiet }?.let { outcome ->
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
                    "登录选课系统并进入当前轮次后，这里会显示课程、已选和权重。",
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
                        Text("正在重新连接选课系统…", style = MaterialTheme.typography.bodySmall)
                    }
                }
                Button(
                    onClick = onOpenPortal,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp),
                ) { Text("登录选课系统") }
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
                                contentDescription = "切换轮次",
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
                                text = { Text("重新登录选课系统") },
                                onClick = {
                                    expanded = false
                                    onOpenPortal()
                                },
                            )
                        }
                    }
                    if (state.autoRefreshing) {
                        Text(
                            "连接中",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else {
                        Tag(session.modeLabel, emphasized = session.mode != EnrollmentBatchMode.UNKNOWN)
                    }
                }
                session.batches.firstOrNull { it.code == session.batchId }?.let { BatchCountdown(it) }
                if (session.mode == EnrollmentBatchMode.WEIGHT || session.remainingWeight != null) {
                    val remaining = session.remainingWeight
                    // 总数用 VM 里的稳定值：写操作/回读中途不跟着剩余或已选单边跳。
                    val total = state.weightTotal?.takeIf { remaining != null }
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
                                progress = { ((remaining ?: 0).toFloat() / total.toFloat()).coerceIn(0f, 1f) },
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
    var changeTarget by remember { mutableStateOf<EnrollmentSelectedCourse?>(null) }
    var withdrawTarget by remember { mutableStateOf<EnrollmentSelectedCourse?>(null) }
    var searchOpen by remember { mutableStateOf(false) }
    var showEmptyTypes by remember { mutableStateOf(false) }
    // 探测到 0 门的分类默认收起，放进「其他 N」里，不再占一整排。
    val hiddenTypes = if (showEmptyTypes) emptyList() else types.filter {
        (state.categoryCounts[it.code] ?: -1) == 0 && it.code != state.classType
    }
    val visibleTypes = if (hiddenTypes.isEmpty()) types else types - hiddenTypes.toSet()
    Column(Modifier.fillMaxSize()) {
        val pendingVisible = state.pendingReadd?.let { pending ->
            !(state.selectedLoaded && state.selected.any { it.clazzId == pending.clazzId })
        } == true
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
                placeholder = { Text("搜索课程名、教师或班号") },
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
                if (state.search.isBlank() && !state.hideConflict && !state.hideOversubscribed) {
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
            CourseFilterMenu(state = state, viewModel = viewModel)
        }
        val listState = rememberLazyListState()
        // 滑到倒数第 3 张卡就自动拉下一页（loadMore 自己会拦住并发/没有更多）。
        val nearEnd by remember {
            derivedStateOf {
                val info = listState.layoutInfo
                val last = info.visibleItemsInfo.lastOrNull()?.index ?: -1
                info.totalItemsCount > 0 && last >= info.totalItemsCount - 3
            }
        }
        LaunchedEffect(nearEnd, state.hasMore, state.loadingMore, state.courses.size) {
            if (nearEnd && state.hasMore && !state.loadingMore) viewModel.loadMore()
        }
        PullRefreshArea(
            refreshing = state.refreshingCache || state.loadingCourses,
            enabled = state.session != null && !state.busy,
            onRefresh = viewModel::refreshCurrentTab,
        ) {
        when {
            state.loadingCourses && state.courses.isEmpty() -> {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    BrandLoadingMark(caption = "正在读取课程列表")
                }
            }
            state.courses.isEmpty() -> Column {
                if (pendingVisible) {
                    state.pendingReadd?.let { pending ->
                        PendingReaddCard(
                            name = pending.name,
                            weight = pending.weight,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                            onReadd = { pendingDialog = true },
                            onDismiss = viewModel::dismissPendingReadd,
                        )
                    }
                }
                EmptyState(
                    icon = Icons.Outlined.MenuBook,
                    title = "还没有课程",
                    message = if (state.loadedOnce) "这个分类下没有课程" else "点击下方按钮加载课程",
                    action = {
                        Button(
                            onClick = { viewModel.loadCatalog(reset = true) },
                            enabled = !state.loadingCourses,
                        ) { Text("加载课程") }
                    },
                )
            }
            state.visibleCourses.isEmpty() -> {
                EmptyState(
                    icon = Icons.Outlined.SearchOff,
                    title = "没有匹配的课程",
                    message = if (state.hideConflict || state.hideOversubscribed) "换个关键词，或在筛选里放宽条件"
                    else "换个关键词试试",
                )
            }
            else -> {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    // 「上次撤回」放成列表第一张卡：滑上去就不占位置。
                    if (pendingVisible) {
                        state.pendingReadd?.let { pending ->
                            item(key = "__pending_readd__") {
                                PendingReaddCard(
                                    name = pending.name,
                                    weight = pending.weight,
                                    onReadd = { pendingDialog = true },
                                    onDismiss = viewModel::dismissPendingReadd,
                                )
                            }
                        }
                    }
                    val selectedById = state.selected.associateBy { it.clazzId }
                    items(state.visibleCourses, key = { it.clazzId }) { course ->
                        val mine = selectedById[course.clazzId]
                        CourseCard(
                            course = course,
                            mode = mode,
                            busy = state.busy,
                            selectedKnown = state.selectedLoaded,
                            inSelectedList = if (state.selectedLoaded) mine != null else course.selected,
                            selectedCourse = mine,
                            editable = mine != null && state.session?.let { mine.weightEditable(it) } == true,
                            onSelect = { confirmCourse = course },
                            onGrantWeight = { weightCourse = course },
                            onChangeWeight = { changeTarget = mine },
                            onWithdraw = { withdrawTarget = mine },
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
                                    // 正常滑到底会自动加载；留一个文字按钮给加载失败后手动重试。
                                    TextButton(onClick = viewModel::loadMore, enabled = !state.busy) {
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
    }
    SelectedCourseDialogs(
        state = state,
        viewModel = viewModel,
        weightTarget = changeTarget,
        withdrawTarget = withdrawTarget,
        onWeightClosed = { changeTarget = null },
        onWithdrawClosed = { withdrawTarget = null },
    )
    weightCourse?.let { course ->
        WeightDialog(
            title = "投放权重",
            name = course.name,
            clazzId = course.clazzId,
            currentWeight = null,
            hint = "投放后这门课会自动选上。",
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
                hint = "按原来的权重重新投放这门课。",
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
                        "提交后由选课系统排队处理，结果以「已选」为准。",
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
    selectedCourse: EnrollmentSelectedCourse?,
    editable: Boolean,
    onSelect: () -> Unit,
    onGrantWeight: () -> Unit,
    onChangeWeight: () -> Unit,
    onWithdraw: () -> Unit,
    onOpenPortal: () -> Unit,
) {
    val mineWeight = (selectedCourse?.weight ?: course.weight)?.takeIf { inSelectedList }
    // 已投的课加一圈主色描边，和没投的课一眼分开。
    val highlight = mode == EnrollmentBatchMode.WEIGHT && inSelectedList
    Panel(
        if (highlight) Modifier.border(1.5.dp, MaterialTheme.colorScheme.primary, PanelShape) else Modifier,
    ) {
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
                    // 投注人数/容量单独一行带颜色；我的权重放在下面的「已投」标签里。
                } else {
                    course.bidCount?.let { add("投注人数 $it") }
                    course.enrolledCount?.let { add("已选 $it") }
                    course.capacity?.let { add("容量 $it") }
                    course.weight?.takeIf { it > 0 }?.let { add("已投权重 $it") }
                }
            }
            if (mode == EnrollmentBatchMode.WEIGHT && (course.bidCount != null || course.capacity != null)) {
                BidLine(bidCount = course.bidCount, capacity = course.capacity, extra = stats)
            } else if (stats.isNotEmpty()) {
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
                    if (inSelectedList) {
                        Tag(
                            if (mode == EnrollmentBatchMode.WEIGHT && mineWeight != null) "已投 $mineWeight 点" else "已选",
                            emphasized = true,
                        )
                    }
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
                        ) {
                            Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("投权重")
                        }
                    }
                    mode == EnrollmentBatchMode.WEIGHT && inSelectedList && editable -> {
                        TextButton(onClick = onWithdraw, enabled = !busy) { Text("撤回") }
                        Spacer(Modifier.width(8.dp))
                        FilledTonalButton(onClick = onChangeWeight, enabled = !busy) {
                            Icon(Icons.Outlined.Edit, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("改权重")
                        }
                    }
                    mode == EnrollmentBatchMode.WEIGHT && inSelectedList -> {
                        Text(
                            "本轮次不可调整",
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
    onOpenBatch: () -> Unit,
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
                        "「${session.modeLabel}」轮次不需要投权重。",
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
                "已选 ${state.selected.size} 门" + if (state.loadingSelected) " · 刷新中…" else "",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .weight(1f)
                    .padding(vertical = 8.dp),
            )
            if (session.mode == EnrollmentBatchMode.WEIGHT && state.editableSelected.isNotEmpty()) {
                TextButton(
                    onClick = onOpenBatch,
                    enabled = !state.busy && budget.remaining != null,
                ) {
                    Icon(Icons.Outlined.Tune, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("批量调整")
                }
            }
        }
        PullRefreshArea(
            refreshing = state.loadingSelected || state.weightRefreshing,
            enabled = !state.busy,
            onRefresh = viewModel::refreshCurrentTab,
        ) {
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
                    message = if (state.selectedLoaded) "当前轮次还没有已选课程" else "点击下方按钮加载",
                    action = {
                        Button(
                            onClick = viewModel::loadSelected,
                            enabled = !state.loadingSelected,
                        ) { Text("加载已选") }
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
                        ) { Text("在选课官网中查看") }
                    }
                }
            }
        }
        }
    }
    SelectedCourseDialogs(
        state = state,
        viewModel = viewModel,
        weightTarget = weightTarget,
        withdrawTarget = withdrawTarget,
        onWeightClosed = { weightTarget = null },
        onWithdrawClosed = { withdrawTarget = null },
    )
}

/** 改权重 / 撤回两个对话框：「课程」和「已选」两页共用。 */
@Composable
private fun SelectedCourseDialogs(
    state: EnrollmentUiState,
    viewModel: EnrollmentViewModel,
    weightTarget: EnrollmentSelectedCourse?,
    withdrawTarget: EnrollmentSelectedCourse?,
    onWeightClosed: () -> Unit,
    onWithdrawClosed: () -> Unit,
) {
    val budget = state.budget
    weightTarget?.let { course ->
        WeightDialog(
            title = "改投权重",
            name = course.name,
            clazzId = course.clazzId,
            currentWeight = course.weight,
            hint = "改权重会先退选这门课，再按新权重投放，通常几秒内完成。中途失败会自动恢复原权重。",
            budget = budget,
            busy = state.writing,
            onConfirm = { target ->
                onWeightClosed()
                viewModel.changeWeight(course, target)
            },
            onDismiss = { if (!state.writing) onWeightClosed() },
        )
    }
    withdrawTarget?.let { course ->
        AlertDialog(
            onDismissRequest = { if (!state.writing) onWithdrawClosed() },
            title = { Text("撤回这门课？") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(course.name, fontWeight = FontWeight.SemiBold)
                    Text(
                        "将退选这门课，已投的 ${course.weight ?: 0} 点权重会返还。之后可在「课程」中重新投放。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onWithdrawClosed()
                        viewModel.withdrawWeight(course)
                    },
                    enabled = !state.writing,
                ) { Text("撤回") }
            },
            dismissButton = {
                TextButton(onClick = { onWithdrawClosed() }, enabled = !state.writing) { Text("取消") }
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
            BidLine(
                bidCount = course.bidCount,
                capacity = course.capacity,
                extra = listOf("已投权重 ${course.weight ?: "—"}"),
                extraFirst = true,
            )
            if (course.timeText.isNotBlank()) {
                Text(
                    course.timeText,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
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
                            "本轮次不可调整权重",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    course.batchId.isNotBlank() && course.batchId != session.batchId -> {
                        Text(
                            "非本轮次课程",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    course.secretVal.isBlank() || course.clazzType.isBlank() -> {
                        Text(
                            "暂不可调整",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    course.weight == null -> {
                        Text(
                            "权重未知",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    else -> {
                        Text(
                            "暂不可调整",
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
                    if (currentWeight != null) "当前 $currentWeight 点 · 每门至少 ${EnrollmentWeightBudget.MIN_COURSE_WEIGHT} 点"
                    else "每门至少 ${EnrollmentWeightBudget.MIN_COURSE_WEIGHT} 点",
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
                val remaining = budget.remaining
                if (allocatable != null && remaining != null) {
                    // 提交前预览：改权重只算差值，新投算全额。
                    val after = target?.let { remaining - (it - (currentWeight ?: 0)) }
                    Text(
                        when {
                            after == null -> "剩余 $remaining · 共 $allocatable"
                            currentWeight != null -> "$currentWeight → $target 点 · 提交后剩余 $after"
                            else -> "提交后剩余 $after / 共 $allocatable"
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = if (after != null && after < 0) MaterialTheme.colorScheme.error
                        else MaterialTheme.colorScheme.primary,
                    )
                } else {
                    Text(
                        "暂时无法获取剩余权重",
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
        is EnrollmentOutcome.Enqueued -> "已提交" to "选课请求正在排队处理，结果以「已选」为准。"
        is EnrollmentOutcome.Success -> "操作成功" to ""
        is EnrollmentOutcome.AlreadyWithdrawn -> "已撤回" to ""
        is EnrollmentOutcome.NeedsConfirm -> "需要确认" to "请在选课官网中完成确认。"
        is EnrollmentOutcome.SessionExpired -> "登录已过期" to ""
        is EnrollmentOutcome.RateLimited -> "操作太频繁" to "请稍后再试。"
        is EnrollmentOutcome.Retryable -> "选课系统繁忙" to "请稍后再试。"
        is EnrollmentOutcome.NotOpen -> "不在选课时间" to ""
        is EnrollmentOutcome.Full -> "名额已满" to ""
        is EnrollmentOutcome.Failed -> "操作失败" to ""
        is EnrollmentOutcome.Unrecognized -> "结果未知" to "请在选课官网中核对结果。"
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
        confirmButton = { TextButton(onClick = onDismiss) { Text("好") } },
    )
}


/** 成功类结果走底部提示，不弹对话框。 */
private val EnrollmentOutcome.isQuiet: Boolean
    get() = this is EnrollmentOutcome.Success || this is EnrollmentOutcome.AlreadyWithdrawn

/** 「投注人数 17 / 容量 10 · 超额」：超额标红，快满（≥ 80%）标橙。一段文字，窄屏自动换行。 */
@Composable
internal fun BidLine(
    bidCount: Int?,
    capacity: Int?,
    extra: List<String> = emptyList(),
    extraFirst: Boolean = false,
    small: Boolean = false,
) {
    val cap = capacity?.takeIf { it > 0 }
    val over = bidCount != null && cap != null && bidCount > cap
    val near = !over && bidCount != null && cap != null && bidCount * 5 >= cap * 4
    val bid = buildString {
        bidCount?.let { append("投注人数 $it") }
        capacity?.let { if (isNotEmpty()) append(" / "); append("容量 $it") }
        if (over) append(" · 超额")
    }
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val bidColor = when {
        over -> MaterialTheme.colorScheme.error
        near -> Color(0xFFE08A00)
        else -> muted
    }
    val rest = extra.filter { it.isNotBlank() }.joinToString(" · ")
    if (bid.isBlank() && rest.isBlank()) return
    val text = buildAnnotatedString {
        if (extraFirst && rest.isNotBlank()) {
            append(rest)
            if (bid.isNotBlank()) append(" · ")
        }
        if (bid.isNotBlank()) {
            withStyle(
                SpanStyle(color = bidColor, fontWeight = if (over || near) FontWeight.SemiBold else FontWeight.Normal),
            ) { append(bid) }
        }
        if (!extraFirst && rest.isNotBlank()) append(if (bid.isNotBlank()) " · $rest" else rest)
    }
    Text(
        text,
        style = if (small) MaterialTheme.typography.bodySmall else MaterialTheme.typography.bodyMedium,
        color = muted,
    )
}

@Composable
private fun CourseFilterMenu(state: EnrollmentUiState, viewModel: EnrollmentViewModel) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) {
            Icon(
                Icons.Outlined.FilterList,
                contentDescription = "排序与筛选",
                tint = if (state.filtersActive) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            EnrollmentSort.entries.forEach { sort ->
                DropdownMenuItem(
                    text = { Text(sort.label) },
                    onClick = {
                        viewModel.setSort(sort)
                        open = false
                    },
                    trailingIcon = if (state.sort == sort) {
                        { Icon(Icons.Outlined.Check, contentDescription = "当前排序") }
                    } else {
                        null
                    },
                )
            }
            HorizontalDivider()
            DropdownMenuItem(
                text = { Text("隐藏时间冲突的课") },
                onClick = viewModel::toggleHideConflict,
                trailingIcon = if (state.hideConflict) {
                    { Icon(Icons.Outlined.Check, contentDescription = "已开启") }
                } else {
                    null
                },
            )
            DropdownMenuItem(
                text = { Text("只看没超额的课") },
                onClick = viewModel::toggleHideOversubscribed,
                trailingIcon = if (state.hideOversubscribed) {
                    { Icon(Icons.Outlined.Check, contentDescription = "已开启") }
                } else {
                    null
                },
            )
        }
    }
}

@Composable
private fun PendingReaddCard(
    name: String,
    weight: Int,
    onReadd: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Panel(modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    "上次撤回：$name",
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    "原权重 $weight 点",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            TextButton(onClick = onReadd) { Text("再投一次") }
            IconButton(onClick = onDismiss) {
                Icon(Icons.Outlined.Close, contentDescription = "忽略")
            }
        }
    }
}

/**
 * 下拉刷新容器（material3 1.2 的 PullToRefreshContainer）。拉下触发 onRefresh，
 * 等 refreshing 从 true 回到 false 再收起；请求被拦住（没开始加载）时短暂转一下就收。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PullRefreshArea(
    refreshing: Boolean,
    enabled: Boolean,
    onRefresh: () -> Unit,
    content: @Composable () -> Unit,
) {
    val latestEnabled by rememberUpdatedState(enabled)
    val latestRefreshing = rememberUpdatedState(refreshing)
    val pull = rememberPullToRefreshState(enabled = { latestEnabled })
    if (pull.isRefreshing) {
        LaunchedEffect(Unit) {
            onRefresh()
            delay(400)
            snapshotFlow { latestRefreshing.value }.first { !it }
            pull.endRefresh()
        }
    }
    // 指示器静止时停在容器上方一个身位；不裁剪就会画到上面的工具栏上。
    Box(
        Modifier
            .fillMaxSize()
            .clipToBounds()
            .nestedScroll(pull.nestedScrollConnection),
    ) {
        content()
        if (pull.isRefreshing || pull.progress > 0f) {
            PullToRefreshContainer(state = pull, modifier = Modifier.align(Alignment.TopCenter))
        }
    }
}

/** 轮次开放/截止倒计时：官网 beginTime/endTime 是北京时间。没给时间就不显示。 */
@Composable
private fun BatchCountdown(batch: EnrollmentBatch) {
    val begin = remember(batch.beginTime) { parseBatchTime(batch.beginTime) }
    val end = remember(batch.endTime) { parseBatchTime(batch.endTime) }
    if (begin == null && end == null) return
    val now by produceState(System.currentTimeMillis()) {
        while (true) {
            value = System.currentTimeMillis()
            delay(30_000)
        }
    }
    val (label, urgent) = when {
        begin != null && now < begin -> "${shortTime(batch.beginTime)} 开始 · 还有 ${formatSpan(begin - now)}" to false
        end != null && now < end -> "${shortTime(batch.endTime)} 截止 · 还剩 ${formatSpan(end - now)}" to (end - now < 3_600_000L)
        end != null -> "已于 ${shortTime(batch.endTime)} 截止" to true
        else -> return
    }
    Text(
        label,
        style = MaterialTheme.typography.bodySmall,
        fontWeight = if (urgent) FontWeight.SemiBold else FontWeight.Normal,
        color = if (urgent) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

private fun parseBatchTime(raw: String): Long? {
    if (raw.isBlank()) return null
    return runCatching {
        SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("Asia/Shanghai")
            isLenient = false
        }.parse(raw.trim())?.time
    }.getOrNull()
}

/** 「2026-12-30 13:00:00」→「12-30 13:00」。 */
private fun shortTime(raw: String): String =
    raw.trim().let { if (it.length >= 16) it.substring(5, 16) else it }

private fun formatSpan(ms: Long): String {
    val minutes = (ms / 60_000L).coerceAtLeast(0)
    val days = minutes / (24 * 60)
    val hours = (minutes / 60) % 24
    val mins = minutes % 60
    return when {
        days > 0 -> "$days 天 $hours 小时"
        hours > 0 -> "$hours 小时 $mins 分"
        mins > 0 -> "$mins 分钟"
        else -> "不到 1 分钟"
    }
}

/**
 * 成功不弹「知道了」对话框：底部提示几秒自己消失。失败/回滚/需确认仍走对话框。
 *
 * 提示必须放在不随 outcome 变化而取消的作用域里显示：onConsumed 会把 outcome 清空，
 * 如果在以 outcome 为 key 的 LaunchedEffect 里 showSnackbar，下一帧 key 变了，提示还没出来就被取消（test18–24 的成功提示全没了）。
 */
@Composable
internal fun QuietOutcomeSnackbar(outcome: EnrollmentOutcome?, host: SnackbarHostState, onConsumed: () -> Unit) {
    val scope = rememberCoroutineScope()
    val quiet = outcome?.takeIf { it.isQuiet }
    LaunchedEffect(quiet) {
        val shown = quiet ?: return@LaunchedEffect
        val text = shown.message.ifBlank { if (shown is EnrollmentOutcome.AlreadyWithdrawn) "已撤回" else "操作成功" }
        scope.launch { host.showSnackbar(text) }
        onConsumed()
    }
}

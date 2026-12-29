package com.neko.neuecode.ui.screen.enrollment

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.neko.neuecode.data.remote.enrollment.EnrollmentCookieStore
import com.neko.neuecode.data.remote.enrollment.EnrollmentNotOpenException
import com.neko.neuecode.data.remote.enrollment.EnrollmentPortalSessionDecoder
import com.neko.neuecode.data.remote.enrollment.EnrollmentSession
import com.neko.neuecode.data.remote.enrollment.EnrollmentSessionExpiredException
import com.neko.neuecode.data.repository.EnrollmentRecentStore
import com.neko.neuecode.data.repository.EnrollmentRepository
import com.neko.neuecode.domain.enrollment.EnrollmentBatchPlan
import com.neko.neuecode.domain.enrollment.EnrollmentBatchPlanner
import com.neko.neuecode.domain.enrollment.EnrollmentBatchRun
import com.neko.neuecode.domain.enrollment.EnrollmentBatchRunner
import com.neko.neuecode.domain.enrollment.EnrollmentBatchStepKind
import com.neko.neuecode.domain.enrollment.EnrollmentBatchMode
import com.neko.neuecode.domain.enrollment.EnrollmentClassType
import com.neko.neuecode.domain.enrollment.EnrollmentClassTypes
import com.neko.neuecode.domain.enrollment.EnrollmentCourse
import com.neko.neuecode.domain.enrollment.EnrollmentOutcome
import com.neko.neuecode.domain.enrollment.EnrollmentPendingReadd
import com.neko.neuecode.domain.enrollment.EnrollmentSelectedCourse
import com.neko.neuecode.domain.enrollment.EnrollmentSessionMeta
import com.neko.neuecode.domain.enrollment.EnrollmentWeightBudget
import com.neko.neuecode.ui.enrollment.EnrollmentPortalWeb
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.IOException
import javax.inject.Inject

enum class EnrollmentTab(val label: String) {
    COURSES("课程"),
    SELECTED("已选"),
}

/** 课程列表排序：热度 = 投注人数 / 容量。 */
enum class EnrollmentSort(val label: String) {
    DEFAULT("默认顺序"),
    HOT_FIRST("热度从高到低"),
    COLD_FIRST("热度从低到高"),
}

/** 投注人数超过容量（两个数都有时才算）。 */
val EnrollmentCourse.oversubscribed: Boolean
    get() {
        val bids = bidCount ?: return false
        val cap = capacity?.takeIf { it > 0 } ?: return false
        return bids > cap
    }

private val EnrollmentCourse.heat: Double
    get() {
        val bids = bidCount ?: return -1.0
        val cap = capacity?.takeIf { it > 0 } ?: return bids.toDouble()
        return bids.toDouble() / cap
    }

/** 只是为了触发本地搜索时自动翻完所有页的上限：课太多就不自动拉。 */
const val ENROLLMENT_SEARCH_AUTOLOAD_MAX = 300

data class EnrollmentUiState(
    val session: EnrollmentSessionMeta? = null,
    val tab: EnrollmentTab = EnrollmentTab.COURSES,
    val classTypes: List<EnrollmentClassType> = EnrollmentClassTypes.fallback,
    val classType: String = EnrollmentClassTypes.fallback.first().code,
    val search: String = "",
    val courses: List<EnrollmentCourse> = emptyList(),
    val page: Int = 0,
    val hasMore: Boolean = false,
    val loadedOnce: Boolean = false,
    val loadingCourses: Boolean = false,
    val loadingMore: Boolean = false,
    val loadingSelected: Boolean = false,
    val refreshingCache: Boolean = false,
    val writing: Boolean = false,
    val selected: List<EnrollmentSelectedCourse> = emptyList(),
    val selectedLoaded: Boolean = false,
    val message: String = "",
    val outsideWindow: Boolean = false,
    val outcome: EnrollmentOutcome? = null,
    val autoRefreshing: Boolean = false,
    /** 每次自增都会触发一次隐藏 WebView 会话探测（自动刷新登录态）。 */
    val refreshRequest: Int = 0,
    /** 当前分类服务端/本地列表总量（展示「共 N 门」用）。 */
    val total: Int? = null,
    /** 最近一次撤回/被退选的课：课程页顶部给「再投一次」快捷入口。 */
    val pendingReadd: EnrollmentPendingReadd? = null,
    /** 各分类课程总数（探测 pageSize=1 的 total）；null=探测中/失败。 */
    val categoryCounts: Map<String, Int?> = emptyMap(),
    /** refreshWeight 请求在路上。 */
    val weightRefreshing: Boolean = false,
    /**
     * 顶部权重条的「总数」= 已选可调权重 + 剩余，只在两边都回读完、没有写操作时才重算；
     * 中间态（剩余已变、已选还没回来，或反过来）一律沿用上一次的稳定值，避免 105→140→105 跳动。
     */
    val weightTotal: Int? = null,
    val sort: EnrollmentSort = EnrollmentSort.DEFAULT,
    val hideConflict: Boolean = false,
    val hideOversubscribed: Boolean = false,
    /** 批量调整正在执行/刚执行完；界面用它画步骤进度。 */
    val batchRun: EnrollmentBatchRun? = null,
) {
    /** 当前轮次里可以调权重的已选课（批量调整只动这些）。 */
    val editableSelected: List<EnrollmentSelectedCourse>
        get() {
            val meta = session ?: return emptyList()
            return selected.filter { it.weightEditable(meta) }
        }

    val filtersActive: Boolean get() = sort != EnrollmentSort.DEFAULT || hideConflict || hideOversubscribed

    /** 已选与剩余都处于同一次回读之后，可以重算总数；否则返回 null。 */
    val settledWeightTotal: Int?
        get() {
            if (writing || loadingSelected || weightRefreshing || autoRefreshing || !selectedLoaded) return null
            val remaining = session?.remainingWeight ?: return null
            return remaining + budget.assigned
        }

    val busy: Boolean
        get() = loadingCourses || loadingMore || loadingSelected || refreshingCache || writing || autoRefreshing

    /** 脚本 getWeightBudgetState：总额 = 「可调权重」的已选课已投合计 + 页面剩余权重，非本轮次/不可调的课不计。 */
    val budget: EnrollmentWeightBudget
        get() {
            val meta = session
            val editableWeight = if (meta == null) 0 else {
                selected.filter { it.weightEditable(meta) }.sumOf { it.weight ?: 0 }
            }
            return EnrollmentWeightBudget(
                assigned = editableWeight,
                remaining = session?.remainingWeight,
            )
        }

    val visibleCourses: List<EnrollmentCourse>
        get() {
            val query = search.trim()
            var list = if (query.isEmpty()) courses else courses.filter { course ->
                course.name.contains(query, ignoreCase = true) ||
                    course.teacher.contains(query, ignoreCase = true) ||
                    course.clazzId.contains(query, ignoreCase = true) ||
                    course.clazzType.contains(query, ignoreCase = true)
            }
            if (hideConflict) list = list.filterNot { it.conflict }
            if (hideOversubscribed) list = list.filterNot { it.oversubscribed }
            return when (sort) {
                EnrollmentSort.DEFAULT -> list
                EnrollmentSort.HOT_FIRST -> list.sortedByDescending { it.heat }
                EnrollmentSort.COLD_FIRST -> list.sortedBy { if (it.heat < 0) Double.MAX_VALUE else it.heat }
            }
        }
}

@HiltViewModel
class EnrollmentViewModel @Inject constructor(
    private val repository: EnrollmentRepository,
    private val cookieStore: EnrollmentCookieStore,
    private val recentStore: EnrollmentRecentStore,
) : ViewModel() {

    private val _uiState = MutableStateFlow(EnrollmentUiState())
    val uiState: StateFlow<EnrollmentUiState> = _uiState

    private var started = false
    private var searchJob: Job? = null
    private var servedKeyword: String = ""
    private var categoryProbeJob: Job? = null

    init {
        // 写操作/长流程的步骤进度直接显示到状态条。
        repository.progressListener = { message -> _uiState.update { it.copy(message = message) } }
        viewModelScope.launch {
            _uiState.collect { state ->
                val settled = state.settledWeightTotal
                if (settled != null && settled != state.weightTotal) {
                    _uiState.update { it.copy(weightTotal = it.settledWeightTotal ?: it.weightTotal) }
                }
            }
        }
    }

    /** 会话失效时暂存的「刷新完再试一次」动作（读、写分开，避免重复弹窗）。 */
    private var pendingReadRetry: (() -> Unit)? = null
    private var pendingWriteRetry: (() -> Unit)? = null
    private var lastAutoRefreshAt = 0L

    fun onScreenStarted() {
        if (started) return
        started = true
        _uiState.update { it.copy(pendingReadd = recentStore.load()) }
        val meta = repository.meta() ?: return
        applySession(meta)
        loadInitial()
    }

    /**
     * 进页面/同步后的请求顺序：请求按 Mutex 排队、串行限速，先发的先返回。
     * 当前分类的课 → 已选（决定按钮能不能点）→ 剩余权重 → 其他分类计数；当前分类的数量直接用列表 total。
     */
    private fun loadInitial() {
        loadCatalog(reset = true)
        loadSelected()
        refreshTermWeight()
        probeCategories()
    }

    fun onPortalReturned(ok: Boolean) {
        val meta = repository.meta()
        if (!ok || meta == null) return
        lastAutoRefreshAt = 0L
        pendingReadRetry = null
        pendingWriteRetry = null
        applySession(meta)
        _uiState.update { it.copy(message = "", outcome = null, autoRefreshing = false) }
        loadInitial()
    }

    /** 逐个探测分类的课程数（pageSize=1 只看 total）：chip 上显示数量、0 门的隐藏。 */
    private fun probeCategories() {
        val types = _uiState.value.session?.classTypes.orEmpty().filter { it.code != EnrollmentClassTypes.ALL }
        if (types.isEmpty()) return
        categoryProbeJob?.cancel()
        _uiState.update { it.copy(categoryCounts = types.associate { t -> t.code to null }) }
        categoryProbeJob = viewModelScope.launch {
            for (type in types) {
                // 当前分类的数量由课程列表的 total 填，不再重复探测。
                if (_uiState.value.categoryCounts[type.code] != null) continue
                val total = try {
                    repository.loadCatalog(type.code, 1, pageSize = 1).total
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                } ?: continue
                _uiState.update { state ->
                    if (state.categoryCounts[type.code] != null) state
                    else state.copy(categoryCounts = state.categoryCounts + (type.code to total))
                }
            }
            // 当前选中的分类一门课都没有时，自动跳到第一个有课的分类（仅探测完成后一次）。
            val state = _uiState.value
            if (state.session != null && state.categoryCounts[state.classType] == 0) {
                state.session?.classTypes?.firstOrNull { (state.categoryCounts[it.code] ?: 0) > 0 }
                    ?.let { selectClassType(it.code) }
            }
        }
    }

    /** 用 refreshWeight 接口刷新剩余权重（页面 termWeight 常为 {}，快照抓不到）。 */
    private fun refreshTermWeight() {
        if (_uiState.value.session == null) return
        _uiState.update { it.copy(weightRefreshing = true) }
        viewModelScope.launch {
            val weight = runCatching { repository.refreshTermWeight() }.getOrNull()
            if (weight == null || _uiState.value.session == null) {
                _uiState.update { it.copy(weightRefreshing = false) }
                return@launch
            }
            repository.updateRemainingWeight(weight)
            _uiState.update { state ->
                state.copy(weightRefreshing = false, session = state.session?.copy(remainingWeight = weight))
            }
        }
    }

    private fun applySession(meta: EnrollmentSessionMeta) {
        val types = meta.classTypes.ifEmpty { EnrollmentClassTypes.fallback }
        _uiState.update { state ->
            val keep = state.classType.takeIf { code -> types.any { it.code == code } }
            state.copy(
                session = meta,
                classTypes = types,
                classType = keep ?: types.firstOrNull()?.code.orEmpty(),
                outsideWindow = false,
                // 换轮次后总权重口径不同，丢掉旧的稳定值，等新一轮回读。
                weightTotal = state.weightTotal.takeIf { state.session?.batchId == meta.batchId },
            )
        }
    }

    fun selectTab(tab: EnrollmentTab) {
        _uiState.update { it.copy(tab = tab) }
        if (tab == EnrollmentTab.SELECTED && !_uiState.value.selectedLoaded && _uiState.value.session != null) {
            loadSelected()
        }
    }

    fun setSearch(value: String) {
        val next = value.take(60)
        _uiState.update { it.copy(search = next) }
        val state = _uiState.value
        // 只有官网给这个分类列了 KEY 才走服务端搜索；否则继续本地过滤已加载的课。
        if (state.session == null) return
        if (!repository.keywordSupported(state.classType)) {
            autoLoadForLocalSearch()
            return
        }
        val keyword = next.trim()
        if (keyword == servedKeyword) return
        searchJob?.cancel()
        searchJob = viewModelScope.launch {
            delay(350)
            if (_uiState.value.search.trim() == keyword) loadCatalog(reset = true)
        }
    }

    private fun currentKeyword(): String {
        val state = _uiState.value
        return if (repository.keywordSupported(state.classType)) state.search.trim() else ""
    }

    fun setSort(sort: EnrollmentSort) = _uiState.update { it.copy(sort = sort) }

    fun toggleHideConflict() = _uiState.update { it.copy(hideConflict = !it.hideConflict) }

    fun toggleHideOversubscribed() = _uiState.update { it.copy(hideOversubscribed = !it.hideOversubscribed) }

    /**
     * 不支持服务端关键词的分类（如 TJKC）只能在已加载的课里搜：总数不多时把剩下的页自动拉完，
     * 免得「搜不到」其实是没翻页。每页拉完在 [loadMore] 里会再调一次，直到没有更多。
     */
    private fun autoLoadForLocalSearch() {
        val state = _uiState.value
        if (state.search.isBlank() || !state.hasMore || repository.keywordSupported(state.classType)) return
        if ((state.total ?: Int.MAX_VALUE) > ENROLLMENT_SEARCH_AUTOLOAD_MAX) return
        loadMore()
    }

    fun selectClassType(code: String) {
        if (code == _uiState.value.classType) return
        servedKeyword = ""
        _uiState.update {
            it.copy(classType = code, courses = emptyList(), page = 0, hasMore = false, loadedOnce = false, total = null)
        }
        if (_uiState.value.session != null) loadCatalog(reset = true)
    }

    /** 下拉刷新 / 顶栏刷新：课程页刷官网缓存+列表+已选，已选页刷已选；两边都顺手刷剩余权重。 */
    fun refreshCurrentTab() {
        val state = _uiState.value
        if (state.session == null || state.busy) return
        when (state.tab) {
            EnrollmentTab.COURSES -> refreshCacheAndReload()
            EnrollmentTab.SELECTED -> loadSelected()
        }
        refreshTermWeight()
    }

    // ---------------------------------------------------------------- 读

    fun loadCatalog(reset: Boolean = true) {
        val state = _uiState.value
        if (state.session == null || state.autoRefreshing) return
        if (!reset) {
            loadMore()
            return
        }
        if (state.loadingCourses) return
        _uiState.update {
            it.copy(
                loadingCourses = true,
                message = "",
                courses = emptyList(),
                page = 0,
                hasMore = false,
                loadedOnce = false,
            )
        }
        readBlock(retry = { loadCatalog(reset = true) }) {
            val keyword = currentKeyword()
            val page = repository.loadCatalog(_uiState.value.classType, 1, keyword = keyword)
            rememberStats(page.courses)
            servedKeyword = keyword
            val type = _uiState.value.classType
            _uiState.update {
                it.copy(
                    loadingCourses = false,
                    courses = page.courses,
                    page = page.pageNumber,
                    hasMore = page.hasMore,
                    total = page.total,
                    loadedOnce = true,
                    categoryCounts = if (keyword.isBlank() && type in it.categoryCounts) {
                        it.categoryCounts + (type to page.total)
                    } else {
                        it.categoryCounts
                    },
                )
            }
            autoLoadForLocalSearch()
        }
    }

    fun loadMore() {
        val state = _uiState.value
        if (state.session == null || state.autoRefreshing || state.loadingMore || state.loadingCourses || !state.hasMore) return
        _uiState.update { it.copy(loadingMore = true) }
        readBlock(retry = { loadMore() }) {
            val nextPage = _uiState.value.page + 1
            val page = repository.loadCatalog(_uiState.value.classType, nextPage, keyword = currentKeyword())
            rememberStats(page.courses)
            _uiState.update { current ->
                current.copy(
                    loadingMore = false,
                    courses = (current.courses + page.courses).distinctBy { it.clazzId },
                    page = page.pageNumber,
                    hasMore = page.hasMore,
                    total = page.total,
                )
            }
            autoLoadForLocalSearch()
        }
    }

    fun loadSelected() {
        val state = _uiState.value
        if (state.session == null || state.autoRefreshing || state.loadingSelected) return
        _uiState.update { it.copy(loadingSelected = true) }
        readBlock(retry = { loadSelected() }) {
            val list = repository.loadSelected()
            _uiState.update { state ->
                val pending = state.pendingReadd
                val cleared = pending != null && list.any { it.clazzId == pending.clazzId }
                if (cleared) recentStore.clear()
                state.copy(
                    loadingSelected = false,
                    selected = withStats(list),
                    selectedLoaded = true,
                    pendingReadd = if (cleared) null else pending,
                )
            }
            fillMissingStats()
        }
    }

    /**
     * 已选接口不一定带投注人数/容量：用课程列表里读到过的同一门课补上。
     * 已选接口自己有值时以它为准。
     */
    private val statsById = mutableMapOf<String, Pair<Int?, Int?>>()
    private var statsFillJob: Job? = null

    private fun rememberStats(courses: List<EnrollmentCourse>) {
        var changed = false
        courses.forEach { course ->
            if (course.bidCount != null || course.capacity != null) {
                statsById[course.clazzId] = course.bidCount to course.capacity
                changed = true
            }
        }
        if (changed) _uiState.update { it.copy(selected = withStats(it.selected)) }
    }

    private fun withStats(list: List<EnrollmentSelectedCourse>): List<EnrollmentSelectedCourse> = list.map { course ->
        val (bids, cap) = statsById[course.clazzId] ?: return@map course
        if (course.bidCount != null && course.capacity != null) course
        else course.copy(bidCount = course.bidCount ?: bids, capacity = course.capacity ?: cap)
    }

    /**
     * 还缺数据的当前轮次已选课：按它们的分类去读课程列表（只读），每类最多 3 页。
     * 写操作进行中不读，免得与改权重的请求挤在一起；失败就算了，不提示。
     */
    private fun fillMissingStats() {
        val state = _uiState.value
        if (state.writing || state.batchRun?.finished == false || statsFillJob?.isActive == true) return
        val missing = state.editableSelected.filter { it.bidCount == null || it.capacity == null }
        if (missing.isEmpty()) return
        statsFillJob = viewModelScope.launch {
            try {
                for ((type, group) in missing.groupBy { it.clazzType }) {
                    val wanted = group.map { it.clazzId }.toMutableSet()
                    var pageNumber = 1
                    while (wanted.isNotEmpty() && pageNumber <= 3) {
                        if (_uiState.value.writing) return@launch
                        val page = repository.loadCatalog(type, pageNumber)
                        rememberStats(page.courses)
                        page.courses.forEach { wanted.remove(it.clazzId) }
                        if (!page.hasMore) break
                        pageNumber++
                    }
                }
            } catch (error: Exception) {
                if (error is kotlinx.coroutines.CancellationException) throw error
            }
        }
    }

    fun refreshCacheAndReload() {
        val state = _uiState.value
        if (state.session == null || state.autoRefreshing || state.refreshingCache) return
        _uiState.update { it.copy(refreshingCache = true, message = "正在刷新…") }
        readBlock(retry = { refreshCacheAndReload() }) {
            repository.refreshCache()
            val keyword = currentKeyword()
            val page = repository.loadCatalog(_uiState.value.classType, 1, keyword = keyword)
            rememberStats(page.courses)
            servedKeyword = keyword
            _uiState.update {
                it.copy(
                    refreshingCache = false,
                    courses = page.courses,
                    page = page.pageNumber,
                    hasMore = page.hasMore,
                    total = page.total,
                    loadedOnce = true,
                    message = "",
                )
            }
            loadSelected()
        }
    }

    private fun readBlock(retry: () -> Unit, block: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                block()
            } catch (error: EnrollmentSessionExpiredException) {
                when (triggerAuthRefresh(retry = retry, write = false)) {
                    AuthRefreshDecision.COOLDOWN -> finishSessionLost(error.message)
                    AuthRefreshDecision.SCHEDULED, AuthRefreshDecision.ALREADY_RUNNING -> Unit
                }
            } catch (error: EnrollmentNotOpenException) {
                clearLoadingFlags()
                _uiState.update {
                    it.copy(
                        outsideWindow = true,
                        message = error.message?.takeIf { text -> text.isNotBlank() } ?: "当前不在选课时间",
                    )
                }
            } catch (error: IOException) {
                clearLoadingFlags()
                _uiState.update {
                    it.copy(message = error.message?.takeIf { text -> text.isNotBlank() } ?: "网络连接失败，请重试")
                }
            }
        }
    }

    // ---------------------------------------------------------------- 写

    fun submitSelect(course: EnrollmentCourse) {
        runWrite(retried = false) { repository.submitSelect(course) }
    }

    fun changeWeight(course: EnrollmentSelectedCourse, target: Int) {
        val error = _uiState.value.budget.check(target, course.weight)
        if (error != null) {
            _uiState.update { it.copy(outcome = EnrollmentOutcome.Failed(error)) }
            return
        }
        val previous = course.weight ?: 0
        runWrite(retried = false) {
            val outcome = repository.changeWeight(course.clazzId, target)
            if (outcome is EnrollmentOutcome.Success) {
                bumpRemaining(previous - target)
            } else if (outcome is EnrollmentOutcome.Failed && outcome.message.contains(EnrollmentRepository.RESTORE_FAILED_MARK)) {
                rememberPending(course.clazzId, course.name, course.clazzType, previous)
            }
            outcome
        }
    }

    /** 给课程列表里「还没选上」的课投权重（weightAdd 自己会把课选上）。 */
    fun grantWeight(course: EnrollmentCourse, target: Int) {
        val error = _uiState.value.budget.check(target, previousWeight = null)
        if (error != null) {
            _uiState.update { it.copy(outcome = EnrollmentOutcome.Failed(error)) }
            return
        }
        runWrite(retried = false) {
            val outcome = repository.addWithWeight(course, target)
            if (outcome is EnrollmentOutcome.Success) bumpRemaining(-target)
            outcome
        }
    }

    fun withdrawWeight(course: EnrollmentSelectedCourse) {
        val previous = course.weight ?: 0
        runWrite(retried = false) {
            val outcome = repository.withdrawWeight(course.clazzId)
            if (outcome is EnrollmentOutcome.Success || outcome is EnrollmentOutcome.AlreadyWithdrawn) {
                bumpRemaining(previous)
                rememberPending(course.clazzId, course.name, course.clazzType, previous)
            }
            outcome
        }
    }

    /**
     * 批量调整：按 [EnrollmentBatchPlanner] 排好的顺序一步步做。每步复用单门课的改权重/撤回流程（自带恢复原权重），
     * 某步失败就停。登录过期也直接停，不自动重试：半途重连后再接着写太冒险。
     */
    fun runBatch(targets: Map<String, Int>) {
        val state = _uiState.value
        if (state.writing || state.autoRefreshing || state.batchRun?.finished == false) return
        val plan = EnrollmentBatchPlanner.plan(state.editableSelected, targets, state.session?.remainingWeight)
        if (plan !is EnrollmentBatchPlan.Ready) {
            if (plan is EnrollmentBatchPlan.Invalid) _uiState.update { it.copy(outcome = EnrollmentOutcome.Failed(plan.reason)) }
            return
        }
        _uiState.update { it.copy(writing = true, message = "", batchRun = EnrollmentBatchRun(plan)) }
        viewModelScope.launch {
            try {
                EnrollmentBatchRunner.run(
                    plan,
                    execute = { step ->
                        val outcome = if (step.kind == EnrollmentBatchStepKind.WITHDRAW) {
                            repository.withdrawWeight(step.clazzId)
                        } else {
                            repository.changeWeight(step.clazzId, step.to)
                        }
                        when {
                            outcome is EnrollmentOutcome.Success || outcome is EnrollmentOutcome.AlreadyWithdrawn ->
                                bumpRemaining(step.refund)
                            outcome is EnrollmentOutcome.Failed && outcome.message.contains(EnrollmentRepository.RESTORE_FAILED_MARK) ->
                                rememberPending(step.clazzId, step.name, step.clazzType, step.from)
                        }
                        if (step.kind == EnrollmentBatchStepKind.WITHDRAW &&
                            (outcome is EnrollmentOutcome.Success || outcome is EnrollmentOutcome.AlreadyWithdrawn)
                        ) {
                            rememberPending(step.clazzId, step.name, step.clazzType, step.from)
                        }
                        outcome
                    },
                    onUpdate = { run -> _uiState.update { it.copy(batchRun = run) } },
                )
            } catch (error: Exception) {
                if (error is kotlinx.coroutines.CancellationException) throw error
                _uiState.update { s ->
                    val run = s.batchRun
                    s.copy(batchRun = run?.copy(finished = true, failure = error.message ?: "网络连接失败，请重试"))
                }
            } finally {
                _uiState.update { it.copy(writing = false, weightRefreshing = true, message = "") }
                loadSelected()
                refreshTermWeight()
            }
        }
    }

    fun dismissBatchRun() {
        if (_uiState.value.batchRun?.finished == false) return
        _uiState.update { it.copy(batchRun = null) }
    }

    /** 「再投一次」：用记下来的 clazzType/clazzId 直接按新权重投回去。 */
    fun grantPendingReadd(target: Int) {
        val pending = _uiState.value.pendingReadd ?: return
        grantWeight(
            EnrollmentCourse(clazzId = pending.clazzId, name = pending.name, clazzType = pending.clazzType),
            target,
        )
    }

    fun dismissPendingReadd() {
        recentStore.clear()
        _uiState.update { it.copy(pendingReadd = null) }
    }

    private fun bumpRemaining(delta: Int) {
        if (delta == 0) return
        val session = _uiState.value.session ?: return
        val current = session.remainingWeight ?: return
        val next = (current + delta).coerceAtLeast(0)
        repository.updateRemainingWeight(next)
        _uiState.update { state -> state.copy(session = state.session?.copy(remainingWeight = next)) }
    }

    private fun rememberPending(clazzId: String, name: String, clazzType: String, weight: Int) {
        val pending = EnrollmentPendingReadd(clazzId, name, clazzType, weight)
        recentStore.save(pending)
        _uiState.update { it.copy(pendingReadd = pending) }
    }

    private fun runWrite(retried: Boolean, block: suspend () -> EnrollmentOutcome) {
        if (_uiState.value.writing || _uiState.value.autoRefreshing) return
        _uiState.update { it.copy(writing = true, message = "") }
        viewModelScope.launch {
            try {
                val outcome = block()
                if (outcome is EnrollmentOutcome.SessionExpired && !retried) {
                    val decision = triggerAuthRefresh(retry = { runWrite(retried = true, block = block) }, write = true)
                    if (decision == AuthRefreshDecision.COOLDOWN) {
                        finishSessionLost(outcome.message, forceOutcome = true)
                    }
                    return@launch
                }
                val resync = outcome is EnrollmentOutcome.Success ||
                    outcome is EnrollmentOutcome.AlreadyWithdrawn ||
                    outcome is EnrollmentOutcome.Enqueued
                // 与 writing=false 同一次提交：不留「写完了但还没开始回读」的空档让总数被重算。
                _uiState.update { it.copy(writing = false, weightRefreshing = resync || it.weightRefreshing, outcome = outcome, message = "") }
                when (outcome) {
                    is EnrollmentOutcome.Success,
                    is EnrollmentOutcome.AlreadyWithdrawn,
                    is EnrollmentOutcome.Enqueued -> {
                        loadSelected()
                        refreshTermWeight()
                    }
                    is EnrollmentOutcome.NotOpen -> _uiState.update { it.copy(outsideWindow = true) }
                    else -> Unit
                }
            } catch (error: EnrollmentSessionExpiredException) {
                val decision = if (retried) {
                    AuthRefreshDecision.COOLDOWN
                } else {
                    triggerAuthRefresh(retry = { runWrite(retried = true, block = block) }, write = true)
                }
                if (decision == AuthRefreshDecision.COOLDOWN) finishSessionLost(error.message, forceOutcome = true)
            } catch (error: EnrollmentNotOpenException) {
                clearLoadingFlags()
                _uiState.update {
                    it.copy(outsideWindow = true, outcome = EnrollmentOutcome.NotOpen(error.message ?: "当前不在选课时间"))
                }
            } catch (error: IOException) {
                clearLoadingFlags()
                _uiState.update {
                    it.copy(outcome = EnrollmentOutcome.Failed(error.message?.takeIf { text -> text.isNotBlank() } ?: "网络连接失败，请重试"))
                }
            }
        }
    }

    // ---------------------------------------------------------------- 自动刷新登录态

    /**
     * 触发一次隐藏 WebView 重探，返回是否真的排了这次刷新。
     * 冷却窗口内的再次触发直接拒绝——否则「刷新 → 重试 → 又被判失效 → 再刷新」会变成
     * 每秒重建 WebView 的死循环，界面一直闪、点不动。
     */
    private enum class AuthRefreshDecision { SCHEDULED, ALREADY_RUNNING, COOLDOWN }

    private fun triggerAuthRefresh(retry: () -> Unit, write: Boolean): AuthRefreshDecision {
        val now = System.currentTimeMillis()
        if (_uiState.value.autoRefreshing) {
            // 探测已经在跑：把这次失败的操作也记下来，等探测结果回来一起重试，绝不另起一个探测。
            if (write) {
                if (pendingWriteRetry == null) pendingWriteRetry = retry
            } else if (pendingReadRetry == null) {
                pendingReadRetry = retry
            }
            clearLoadingFlags()
            return AuthRefreshDecision.ALREADY_RUNNING
        }
        if (now - lastAutoRefreshAt < AUTO_REFRESH_COOLDOWN_MS) {
            clearLoadingFlags()
            return AuthRefreshDecision.COOLDOWN
        }
        lastAutoRefreshAt = now
        if (write) pendingWriteRetry = retry else pendingReadRetry = retry
        clearLoadingFlags()
        _uiState.update {
            it.copy(
                autoRefreshing = true,
                refreshRequest = it.refreshRequest + 1,
                message = "正在重新连接选课系统…",
            )
        }
        return AuthRefreshDecision.SCHEDULED
    }

    /** 自动刷新也没拿到可用登录态：停手，清掉会话，让用户重新打开选课官网同步。 */
    private fun finishSessionLost(detail: String? = null, forceOutcome: Boolean = false) {
        val hadWrite = forceOutcome || pendingWriteRetry != null
        pendingWriteRetry = null
        pendingReadRetry = null
        clearLoadingFlags()
        repository.clearSession()
        val reason = detail?.trim()?.takeIf { it.isNotBlank() && it.length <= 80 }
        val text = if (reason != null) {
            "登录已过期，请重新登录选课系统"
        } else {
            "登录已过期，请重新登录选课系统"
        }
        _uiState.update {
            it.copy(
                session = null,
                autoRefreshing = false,
                outsideWindow = false,
                message = text,
                outcome = if (hadWrite) EnrollmentOutcome.SessionExpired(text) else it.outcome,
            )
        }
    }

    /** 由隐藏 WebView 探测回传原始 JSON；null 表示超时没有任何会话线索。 */
    fun onProbeResult(raw: String?) {
        viewModelScope.launch {
            val snapshot = EnrollmentPortalSessionDecoder.decode(raw)
            when {
                snapshot != null && snapshot.hasSession -> {
                    runCatching { EnrollmentPortalWeb.snapshotCookies(cookieStore) }
                    val session = mergeProbeSession(snapshot.toSession())
                    repository.storeSession(session)
                    applySession(session.meta)
                    _uiState.update { it.copy(autoRefreshing = false, message = "", outcome = null) }
                    val writeRetry = pendingWriteRetry
                    val readRetry = pendingReadRetry
                    pendingWriteRetry = null
                    pendingReadRetry = null
                    var ran = false
                    if (writeRetry != null) {
                        writeRetry()
                        ran = true
                    }
                    if (readRetry != null) {
                        readRetry()
                        ran = true
                    }
                    if (!ran) {
                        loadCatalog(reset = true)
                        loadSelected()
                    }
                }
                snapshot != null && snapshot.tokenPresent -> {
                    // 已登录但没有可用轮次：这是未到选课时段/没进轮次，不是登录态失效。
                    repository.clearSession()
                    val text = "当前没有开放的选课轮次"
                    finishProbeFailure(text, message = text)
                    _uiState.update { it.copy(session = null, outsideWindow = true) }
                }
                else -> {
                    repository.clearSession()
                    finishProbeFailure("登录已过期，请重新登录选课系统", message = "登录已过期，请重新登录选课系统")
                    _uiState.update { it.copy(session = null, outsideWindow = false) }
                }
            }
        }
    }

    private fun finishProbeFailure(outcomeText: String, message: String) {
        val hadWrite = pendingWriteRetry != null
        pendingWriteRetry = null
        pendingReadRetry = null
        clearLoadingFlags()
        _uiState.update {
            it.copy(
                autoRefreshing = false,
                message = message,
                outcome = if (hadWrite) EnrollmentOutcome.SessionExpired(outcomeText) else it.outcome,
            )
        }
    }

    /**
     * 隐藏探测拿到的快照缺 termWeight（页面脚本被挡）/缺菜单分类，直接用会把已知信息擦成 null；
     * 这里用旧 meta 补齐缺失字段。
     */
    private fun mergeProbeSession(fresh: EnrollmentSession): EnrollmentSession {
        val prev = _uiState.value.session ?: return fresh
        val m = fresh.meta
        return fresh.copy(
            meta = m.copy(
                remainingWeight = m.remainingWeight ?: prev.remainingWeight,
                classTypes = m.classTypes.ifEmpty { prev.classTypes },
                searchFields = m.searchFields.ifEmpty { prev.searchFields },
                campus = m.campus.ifBlank { prev.campus },
                batchName = m.batchName.ifBlank { prev.batchName },
                typeName = m.typeName.ifBlank { prev.typeName },
                schoolTerm = m.schoolTerm.ifBlank { prev.schoolTerm },
                batches = m.batches.ifEmpty { prev.batches },
                mode = if (m.mode == EnrollmentBatchMode.UNKNOWN) prev.mode else m.mode,
            ),
        )
    }

    fun dismissOutcome() {
        _uiState.update { it.copy(outcome = null) }
    }

    private fun clearLoadingFlags() {
        _uiState.update {
            it.copy(
                loadingCourses = false,
                loadingMore = false,
                loadingSelected = false,
                refreshingCache = false,
                writing = false,
            )
        }
    }

    companion object {
        private const val AUTO_REFRESH_COOLDOWN_MS = 20_000L
    }
}

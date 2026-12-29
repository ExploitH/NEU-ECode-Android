package com.neko.neuecode.domain.enrollment

/** 选课批次类型（见选课系统协议文档 typeCode）。 */
enum class EnrollmentBatchMode(val typeCode: String, val label: String) {
    GRAB("02", "先到先得"),
    WEIGHT("04", "权重选课"),
    UNKNOWN("", "选课");

    companion object {
        fun from(typeCode: String?): EnrollmentBatchMode =
            entries.firstOrNull { it != UNKNOWN && it.typeCode == typeCode?.trim() } ?: UNKNOWN
    }
}

data class EnrollmentClassType(
    val code: String,
    val name: String,
)

object EnrollmentClassTypes {
    const val ALL = "ALLKC"

    private val labels = linkedMapOf(
        "XGKC" to "校公选课",
        "TYKC" to "体育课",
        "FANKC" to "方案内课",
        "FAWKC" to "方案外课",
        "CXKC" to "重修课",
        "ZYNKC" to "专业内课",
        "FXKC" to "辅修课",
        "TJKC" to "推荐课",
        "BYKC" to "毕业课",
        "YJSKC" to "研究生课",
        ALL to "全部课程",
    )

    /** 官网菜单没给分类时的兜底（不含聚合分类 ALLKC，避免默认拉全量）。 */
    val fallback: List<EnrollmentClassType> = labels
        .filterKeys { it != ALL }
        .map { (code, name) -> EnrollmentClassType(code, name) }

    fun nameFor(code: String): String {
        val key = code.trim().uppercase()
        return labels[key] ?: code
    }

    fun withName(code: String, name: String = ""): EnrollmentClassType {
        val key = code.trim().uppercase()
        return EnrollmentClassType(key, name.trim().ifBlank { nameFor(key) })
    }
}

data class EnrollmentSessionMeta(
    val batchId: String,
    val batchName: String,
    val mode: EnrollmentBatchMode,
    val typeName: String = "",
    val campus: String = "",
    val classTypes: List<EnrollmentClassType> = emptyList(),
    /** 官网选课页剩余权重（termWeight）；未知为 null。 */
    val remainingWeight: Int? = null,
    /** 官网 searchString 映射：clazzType → 该分类支持的服务端筛选字段（含 KEY 才支持关键词搜索）。 */
    val searchFields: Map<String, List<String>> = emptyMap(),
    /** 当前轮次的学期码（currentBatch.schoolTerm），用于匹配 termWeightList 里的 termCode。 */
    val schoolTerm: String = "",
    /** 官网页面的轮次列表（electiveBatchList），顶部阶段下拉用。 */
    val batches: List<EnrollmentBatch> = emptyList(),
) {
    val displayName: String get() = batchName.ifBlank { "当前选课轮次" }
    val modeLabel: String get() = typeName.ifBlank { mode.label }
}

/** 选课轮次（官网 lcParam.electiveBatchList 的一项）。 */
data class EnrollmentBatch(
    val code: String,
    val name: String,
    val schoolTerm: String = "",
    val typeCode: String = "",
    val typeName: String = "",
    val canSelect: Boolean = true,
    /** 不能选时的官网原话（noSelectReason / noSelectXjztMc）。 */
    val reason: String = "",
    /** 官网 beginTime / endTime 原文（yyyy-MM-dd HH:mm:ss，北京时间）；没有为空。 */
    val beginTime: String = "",
    val endTime: String = "",
) {
    val mode: EnrollmentBatchMode get() = EnrollmentBatchMode.from(typeCode)
    val modeLabel: String get() = typeName.ifBlank { mode.label }
}

/** 撤回/被退选后记下来的一句「再投一次」提示：clazzType + clazzId + 原来投的权重。 */
data class EnrollmentPendingReadd(
    val clazzId: String,
    val name: String,
    val clazzType: String,
    val weight: Int,
)

/** 上课时间（官网 SKSJ 数组的一项）。 */
data class EnrollmentTime(
    val weeks: String = "",
    val weekday: Int = 0,
    val start: Int = 0,
    val end: Int = 0,
) {
    val label: String
        get() {
            val day = WEEKDAYS.getOrNull(weekday - 1)?.let { "周$it" }.orEmpty()
            val block = if (start > 0) "${start}-${end}节" else ""
            val week = weeks.takeIf { it.isNotBlank() }?.let { " $it" }.orEmpty()
            return listOf(day, block).filter { it.isNotBlank() }.joinToString(" ") + week
        }

    companion object {
        private val WEEKDAYS = listOf("一", "二", "三", "四", "五", "六", "日")
    }
}

/** 课程列表中的教学班。secretVal 只留在内存，不写日志、不落盘（toString 已剔除）。 */
data class EnrollmentCourse(
    val clazzId: String,
    val name: String,
    val teacher: String = "",
    val clazzType: String = "",
    val clazzTypeName: String = "",
    val credit: Double? = null,
    /** QZXKRS：已投注人数（权重轮次的实时人数）。 */
    val bidCount: Int? = null,
    /** YXRS：已选人数。 */
    val enrolledCount: Int? = null,
    val capacity: Int? = null,
    /** TRQZ：当前已投权重。 */
    val weight: Int? = null,
    /** SFYX == "1"。 */
    val selected: Boolean = false,
    val hasTest: Boolean = false,
    val hasBook: Boolean = false,
    val batchId: String = "",
    val testClazzId: String = "",
    val secretVal: String = "",
    val times: List<EnrollmentTime> = emptyList(),
    val conflict: Boolean = false,
    val conflictDesc: String = "",
) {
    val typeLabel: String get() = clazzTypeName.ifBlank { EnrollmentClassTypes.nameFor(clazzType) }

    override fun toString(): String =
        "EnrollmentCourse(clazzId=$clazzId, name=$name, teacher=$teacher, clazzType=$clazzType, selected=$selected)"
}

enum class EnrollmentSelectedSource(val label: String) {
    VOLUNTEER("方案/推荐课"),
    GENERAL("校公选课"),
    ALL("全部已选"),
}

data class EnrollmentSelectedCourse(
    val clazzId: String,
    val name: String,
    val teacher: String = "",
    val clazzType: String = "",
    val clazzTypeName: String = "",
    val source: EnrollmentSelectedSource = EnrollmentSelectedSource.ALL,
    val weight: Int? = null,
    val bidCount: Int? = null,
    val capacity: Int? = null,
    val batchId: String = "",
    val testClazzId: String = "",
    val secretVal: String = "",
    /** 已选接口没有 SKSJ，只有 YPSJDD 文本；这里存整理过的「周五 7-8节 1-8周」。 */
    val timeText: String = "",
) {
    val typeLabel: String get() = clazzTypeName.ifBlank { EnrollmentClassTypes.nameFor(clazzType) }

    /** 文档可编辑判定：权重轮次 + 课程属于当前批次 + TRQZ 为有限非负数 + 有 secretVal 与 clazzType。 */
    fun weightEditable(session: EnrollmentSessionMeta): Boolean =
        session.mode == EnrollmentBatchMode.WEIGHT &&
            batchId == session.batchId &&
            weight != null && weight >= 0 &&
            secretVal.isNotBlank() && clazzType.isNotBlank()

    override fun toString(): String =
        "EnrollmentSelectedCourse(clazzId=$clazzId, name=$name, source=$source, weight=$weight)"
}

data class EnrollmentCatalogPage(
    val courses: List<EnrollmentCourse>,
    val pageNumber: Int,
    val pageSize: Int,
    val total: Int,
    val hasMore: Boolean,
)

data class EnrollmentWeightBudget(
    val assigned: Int,
    val remaining: Int?,
) {
    /** 可分配总额 = 已投合计 + 页面剩余权重；未知为 null。 */
    val allocatable: Int? get() = remaining?.let { it + assigned }

    /** 返回 null 表示校验通过，否则是给用户看的原因。 */
    fun check(target: Int, previousWeight: Int?): String? {
        if (target < MIN_COURSE_WEIGHT || target > MAX_COURSE_WEIGHT) {
            return "权重需为 $MIN_COURSE_WEIGHT–$MAX_COURSE_WEIGHT 的整数"
        }
        val allocatable = allocatable ?: return null
        val nextAssigned = assigned - (previousWeight ?: 0) + target
        if (nextAssigned > allocatable) {
            return "剩余权重不够，这门课最多可投 ${allocatable - (assigned - (previousWeight ?: 0))} 点"
        }
        return null
    }

    companion object {
        const val MIN_COURSE_WEIGHT = 5
        const val MAX_COURSE_WEIGHT = 9999
    }
}

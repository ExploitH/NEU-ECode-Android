package com.neko.neuecode.data.remote.enrollment

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.neko.neuecode.domain.enrollment.EnrollmentCatalogPage
import com.neko.neuecode.domain.enrollment.EnrollmentCourse
import com.neko.neuecode.domain.enrollment.EnrollmentSelectedCourse
import com.neko.neuecode.domain.enrollment.EnrollmentSelectedSource

data class EnrollmentEnvelope(
    val code: Int?,
    val message: String,
    val data: JsonElement?,
)

internal object EnrollmentPayloadParser {

    fun envelope(raw: String): EnrollmentEnvelope {
        val root = runCatching { JsonParser.parseString(raw).asJsonObject }.getOrNull()
            ?: throw EnrollmentProtocolException("选课接口返回了无法解析的数据")
        val codeElement = root.get("code") ?: root.get("status")
        val code = codeElement
            ?.takeIf { it.isJsonPrimitive }
            ?.asString
            ?.trim()
            ?.toDoubleOrNull()
            ?.toInt()
        val message = root.string("msg").ifBlank { root.string("message") }
            .let { if (it.trim().equals("null", true) || it.trim().equals("undefined", true)) "" else it }
        val data = root.get("data")?.takeIf { !it.isJsonNull }
        return EnrollmentEnvelope(code, message, data)
    }

    fun parseCatalogPage(
        data: JsonElement?,
        pageNumber: Int,
        pageSize: Int,
        queryClazzType: String = "",
        queryBatchId: String = "",
    ): EnrollmentCatalogPage {
        val obj = data?.takeIf { it.isJsonObject }?.asJsonObject ?: JsonObject()
        val rows = obj.get("rows")?.takeIf { it.isJsonArray }?.asJsonArray ?: JsonArray()
        val courses = mutableListOf<EnrollmentCourse>()
        rows.forEach { row -> collect(row, Inherited(), queryClazzType, queryBatchId, courses) }
        val unique = courses.distinctBy { it.clazzId }
        val declaredTotal = obj.intOrNull("total")?.takeIf { it >= 0 }
        val hasMore = declaredTotal?.let { pageNumber * pageSize < it } ?: (rows.size() >= pageSize)
        val inferredTotal = declaredTotal
            ?: ((pageNumber - 1) * pageSize + unique.size + if (hasMore) 1 else 0)
        return EnrollmentCatalogPage(
            courses = unique,
            pageNumber = pageNumber,
            pageSize = pageSize,
            total = inferredTotal,
            hasMore = hasMore,
        )
    }

    fun parseSelected(
        data: JsonElement?,
        source: EnrollmentSelectedSource,
        fallbackBatchId: String = "",
    ): List<EnrollmentSelectedCourse> {
        val output = mutableListOf<EnrollmentSelectedCourse>()
        if (data != null) {
            collectSelected(data, SelectedInherited(source = source), fallbackBatchId, output)
        }
        return output.distinctBy { it.clazzId }
    }

    /** 合并多个已选查询结果时，优先保留带可调权参数（secretVal/clazzType/TRQZ）的那条。 */
    fun preferSelected(
        current: EnrollmentSelectedCourse,
        candidate: EnrollmentSelectedCourse,
    ): EnrollmentSelectedCourse {
        fun score(item: EnrollmentSelectedCourse): Int =
            (if (item.secretVal.isNotBlank()) 4 else 0) +
                (if (item.weight != null) 2 else 0) +
                (if (item.clazzType.isNotBlank()) 1 else 0)
        return if (score(candidate) > score(current)) candidate else current
    }

    // ---------------------------------------------------------------------

    private data class Inherited(
        val name: String = "",
        val teacher: String = "",
        val clazzType: String = "",
        val clazzTypeName: String = "",
        val credit: Double? = null,
        val bidCount: Int? = null,
        val enrolledCount: Int? = null,
        val capacity: Int? = null,
        val weight: Int? = null,
        val selected: Boolean? = null,
        val hasTest: Boolean = false,
        val hasBook: Boolean = false,
        val batchId: String = "",
        val testClazzId: String = "",
        val secretVal: String = "",
        val times: List<com.neko.neuecode.domain.enrollment.EnrollmentTime> = emptyList(),
        val conflict: Boolean = false,
        val conflictDesc: String = "",
    )

    private fun collect(
        element: JsonElement,
        inherited: Inherited,
        queryClazzType: String,
        queryBatchId: String,
        output: MutableList<EnrollmentCourse>,
    ) {
        when {
            element.isJsonArray -> element.asJsonArray.forEach { collect(it, inherited, queryClazzType, queryBatchId, output) }
            !element.isJsonObject -> Unit
            else -> {
                val item = element.asJsonObject
                val context = inherited.copy(
                    name = item.firstString("KCM", "courseName", "kcName", "course_name").ifBlank { inherited.name },
                    teacher = dedupeTeachers(
                        item.firstString("SKJS", "teacherName", "JSXM", "jsxm", "teacher", "instructorName"),
                    ).ifBlank { inherited.teacher },
                    clazzType = item.firstString("teachingClassType", "clazzType", "courseType")
                        .ifBlank { inherited.clazzType },
                    clazzTypeName = item.firstString("teachingClassTypeName", "clazzTypeName", "KCLB")
                        .ifBlank { inherited.clazzTypeName },
                    credit = item.firstDoubleOrNull("XF", "credit") ?: inherited.credit,
                    bidCount = item.firstIntOrNull("QZXKRS") ?: inherited.bidCount,
                    enrolledCount = item.firstIntOrNull("YXRS", "numberOfSelected") ?: inherited.enrolledCount,
                    capacity = item.firstIntOrNull("KRL", "classCapacity") ?: inherited.capacity,
                    weight = item.firstIntOrNull("TRQZ") ?: inherited.weight,
                    selected = item.firstFlagOrNull("SFYX") ?: inherited.selected,
                    hasTest = item.firstFlag("hasTest", "SFKSY") || inherited.hasTest,
                    hasBook = item.firstFlag("hasBook", "SFXJC") || inherited.hasBook,
                    batchId = item.firstString("electiveBatchCode", "batchId", "batchid", "courseBatch")
                        .ifBlank { inherited.batchId },
                    testClazzId = item.firstString("testTeachingClassID", "testClazzId").ifBlank { inherited.testClazzId },
                    secretVal = item.firstString("secretVal", "SECRETVAL", "secretValue").ifBlank { inherited.secretVal },
                    times = parseTimes(item).ifEmpty { inherited.times },
                    conflict = (item.firstFlagOrNull("SFCT") == true) || inherited.conflict,
                    conflictDesc = item.firstString("conflictDesc").ifBlank { inherited.conflictDesc },
                )
                val clazzId = item.firstString(
                    "JXBID", "jxbid", "clazzId", "clazzID", "teachingClassID", "teachingClassId", "classId",
                )
                if (clazzId.isNotBlank()) {
                    // 脚本 parse 列表行时 meta.clazzType / meta.batchId（也就是本次请求带的分类与批次）优先，
                    // 行里的 teachingClassType 不一定是请求用的代码（可能是展示名），照抄会让后续按类型再查列表查不到。
                    val rowClazzType = context.clazzType
                    val courseClazzType = queryClazzType.ifBlank { rowClazzType }
                    val courseClazzTypeName = context.clazzTypeName.ifBlank {
                        if (rowClazzType.isNotBlank() && rowClazzType != courseClazzType) rowClazzType else ""
                    }
                    val course = EnrollmentCourse(
                        clazzId = clazzId,
                        name = context.name.ifBlank { "未命名课程" },
                        teacher = context.teacher,
                        clazzType = courseClazzType,
                        clazzTypeName = courseClazzTypeName,
                        credit = context.credit,
                        bidCount = context.bidCount,
                        enrolledCount = context.enrolledCount,
                        capacity = context.capacity,
                        weight = context.weight,
                        selected = context.selected == true,
                        hasTest = context.hasTest,
                        hasBook = context.hasBook,
                        batchId = queryBatchId.ifBlank { context.batchId },
                        testClazzId = context.testClazzId,
                        secretVal = context.secretVal,
                        times = context.times,
                        conflict = context.conflict,
                        conflictDesc = context.conflictDesc,
                    )
                    output += course
                }
                item.entrySet().forEach { (key, child) ->
                    if (key != "secretVal" && key != "SECRETVAL" && key != "secretValue") {
                        collect(child, context, queryClazzType, queryBatchId, output)
                    }
                }
            }
        }
    }

    private data class SelectedInherited(
        val name: String = "",
        val teacher: String = "",
        val clazzType: String = "",
        val clazzTypeName: String = "",
        val weight: Int? = null,
        val bidCount: Int? = null,
        val capacity: Int? = null,
        val batchId: String = "",
        val testClazzId: String = "",
        val secretVal: String = "",
        val timeText: String = "",
        val source: EnrollmentSelectedSource,
    )

    private fun collectSelected(
        element: JsonElement,
        inherited: SelectedInherited,
        fallbackBatchId: String,
        output: MutableList<EnrollmentSelectedCourse>,
    ) {
        when {
            element.isJsonArray -> element.asJsonArray.forEach { collectSelected(it, inherited, fallbackBatchId, output) }
            !element.isJsonObject -> Unit
            else -> {
                val item = element.asJsonObject
                val context = inherited.copy(
                    name = item.firstString("KCM", "courseName", "kcName", "course_name").ifBlank { inherited.name },
                    teacher = dedupeTeachers(
                        item.firstString("SKJS", "teacherName", "JSXM", "jsxm", "teacher", "instructorName"),
                    ).ifBlank { inherited.teacher },
                    clazzType = item.firstString("teachingClassType", "clazzType", "courseType")
                        .ifBlank { inherited.clazzType },
                    clazzTypeName = item.firstString("teachingClassTypeName", "clazzTypeName", "KCLB")
                        .ifBlank { inherited.clazzTypeName },
                    weight = item.firstIntOrNull("TRQZ") ?: inherited.weight,
                    bidCount = item.firstIntOrNull("QZXKRS") ?: inherited.bidCount,
                    capacity = item.firstIntOrNull("KRL", "classCapacity") ?: inherited.capacity,
                    batchId = item.firstString("electiveBatchCode", "batchId", "batchid", "courseBatch")
                        .ifBlank { inherited.batchId },
                    testClazzId = item.firstString("testTeachingClassID", "testClazzId").ifBlank { inherited.testClazzId },
                    secretVal = item.firstString("secretVal", "SECRETVAL", "secretValue").ifBlank { inherited.secretVal },
                    timeText = formatPlaceTime(item.firstString("YPSJDD")).ifBlank { inherited.timeText },
                )
                val clazzId = item.firstString(
                    "JXBID", "jxbid", "clazzId", "clazzID", "teachingClassID", "teachingClassId", "classId",
                )
                if (clazzId.isNotBlank()) {
                    output += EnrollmentSelectedCourse(
                        clazzId = clazzId,
                        name = context.name.ifBlank { "未命名课程" },
                        teacher = context.teacher,
                        clazzType = context.clazzType,
                        clazzTypeName = context.clazzTypeName,
                        source = context.source,
                        weight = context.weight,
                        bidCount = context.bidCount,
                        capacity = context.capacity,
                        // 官网节点没带批次时，脚本用查询时上下文/请求的 batchId 兜底；否则可编辑判定会整片失败。
                        batchId = context.batchId.ifBlank { fallbackBatchId },
                        testClazzId = context.testClazzId,
                        secretVal = context.secretVal,
                        timeText = context.timeText,
                    )
                }
                item.entrySet().forEach { (key, child) ->
                    if (key != "secretVal" && key != "SECRETVAL" && key != "secretValue") {
                        collectSelected(child, context, fallbackBatchId, output)
                    }
                }
            }
        }
    }

    // ---------------------------------------------------------------------

    private fun JsonObject.string(name: String): String =
        get(name)?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()

    private fun JsonObject.intOrNull(name: String): Int? =
        get(name)?.takeIf { it.isJsonPrimitive }?.asString?.trim()?.toDoubleOrNull()?.toInt()

    private fun JsonObject.firstString(vararg names: String): String =
        names.firstNotNullOfOrNull { name -> string(name).takeIf { it.isNotBlank() } }.orEmpty()

    private fun JsonObject.firstIntOrNull(vararg names: String): Int? =
        names.firstNotNullOfOrNull { name -> intOrNull(name) }

    private fun JsonObject.firstDoubleOrNull(vararg names: String): Double? =
        names.firstNotNullOfOrNull { name ->
            get(name)?.takeIf { it.isJsonPrimitive }?.asString?.trim()?.toDoubleOrNull()
        }

    private fun JsonObject.firstFlagOrNull(vararg names: String): Boolean? =
        names.firstNotNullOfOrNull { name ->
            val raw = get(name)?.takeIf { it.isJsonPrimitive }?.asString?.trim()?.lowercase() ?: return@firstNotNullOfOrNull null
            when (raw) {
                "1", "true", "y", "yes", "是" -> true
                "0", "false", "n", "no", "否" -> false
                else -> null
            }
        }

    private fun JsonObject.firstFlag(vararg names: String): Boolean = firstFlagOrNull(*names) == true
    /** 官网 SKJS 偶尔重复同一老师（如「陈震宇,陈震宇」），去重后用顿号连接。 */
    internal fun dedupeTeachers(raw: String): String {
        val parts = raw.split(',', '，', '、', ';', '；').map { it.trim() }.filter { it.isNotBlank() }
        return parts.distinct().joinToString("、")
    }

    /**
     * 已选接口的 YPSJDD：「1-8周[理论]/星期五/第七节-第八节/曾荣飞[主讲]，1-8周[理论]/星期一/第九节-第十节/…」
     * → 「周五 7-8节 1-8周；周一 9-10节 1-8周」，格式与课程卡 [EnrollmentTime.label] 一致。认不出的段原样保留。
     */
    internal fun formatPlaceTime(raw: String): String {
        if (raw.isBlank()) return ""
        return raw.split('，', ',', ';', '；').map { it.trim() }.filter { it.isNotBlank() }.map { seg ->
            val parts = seg.split('/').map { it.trim() }
            if (parts.size < 3) return@map seg
            val weeks = parts[0].replace(Regex("\\[[^\\]]*\\]"), "").trim()
            val day = parts[1].replace("星期", "周").replace("周天", "周日")
            val nums = Regex("第([一二三四五六七八九十\\d]+)节").findAll(parts[2]).map { chineseNumber(it.groupValues[1]) }.toList()
            val block = when {
                nums.size >= 2 && nums.all { it != null } -> "${nums.first()}-${nums.last()}节"
                nums.size == 1 && nums[0] != null -> "${nums[0]}节"
                else -> parts[2]
            }
            listOf(day, block, weeks).filter { it.isNotBlank() }.joinToString(" ")
        }.distinct().joinToString("；")
    }

    private fun chineseNumber(text: String): Int? {
        text.toIntOrNull()?.let { return it }
        val digits = "一二三四五六七八九"
        val ten = text.indexOf('十')
        if (ten < 0) return digits.indexOf(text.singleOrNull() ?: return null).takeIf { it >= 0 }?.plus(1)
        val tens = if (ten == 0) 1 else digits.indexOf(text[0]) + 1
        val ones = if (ten == text.lastIndex) 0 else digits.indexOf(text[ten + 1]) + 1
        return if (tens <= 0 || ones < 0) null else tens * 10 + ones
    }

    /** 解析上课时间数组 SKSJ（SKZCMC/SKXQ/KSJC/JSJC）。 */
    private fun parseTimes(item: JsonObject): List<com.neko.neuecode.domain.enrollment.EnrollmentTime> {
        val arr = item.get("SKSJ")?.takeIf { it.isJsonArray }?.asJsonArray ?: return emptyList()
        return arr.mapNotNull { el ->
            val obj = el.takeIf { it.isJsonObject }?.asJsonObject ?: return@mapNotNull null
            com.neko.neuecode.domain.enrollment.EnrollmentTime(
                weeks = obj.string("SKZCMC").ifBlank { obj.string("ZCMC") }.trim(),
                weekday = obj.firstIntOrNull("SKXQ") ?: 0,
                start = obj.firstIntOrNull("KSJC") ?: 0,
                end = obj.firstIntOrNull("JSJC") ?: 0,
            )
        }
    }

}

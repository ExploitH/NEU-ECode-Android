package com.neko.neuecode.data.remote.enrollment

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.neko.neuecode.domain.enrollment.EnrollmentClassType
import com.neko.neuecode.domain.enrollment.EnrollmentClassTypes

/**
 * 解码 WebView `evaluateJavascript` 返回的会话提取结果。
 *
 * - evaluateJavascript 返回的是被字符串化的 JSON，需要剥一层引号。
 * - token 在但 batch 不在（例如不在选课时段）仍是有效快照：调用方据此区分「未开放」和「未登录」。
 */
object EnrollmentPortalSessionDecoder {
    fun decode(raw: String?): EnrollmentPortalSnapshot? {
        if (raw.isNullOrBlank() || raw == "null") return null
        return runCatching {
            val evaluated = JsonParser.parseString(raw)
            val json = if (evaluated.isJsonPrimitive && evaluated.asJsonPrimitive.isString) {
                evaluated.asString
            } else {
                evaluated.toString()
            }
            val root = JsonParser.parseString(json).asJsonObject
            val authorization = root.string("authorization")
            val batchId = root.string("batchId")
            val loggedIn = root.bool("loggedIn")
            val loggedOut = root.bool("loggedOut")
            if (authorization.isBlank() && batchId.isBlank() && !loggedIn && !loggedOut) return null
            EnrollmentPortalSnapshot(
                authorization = authorization,
                batchId = batchId,
                batchName = root.string("batchName"),
                typeName = root.string("typeName"),
                typeCode = root.string("typeCode"),
                campus = root.string("campus"),
                classTypes = root.array("classTypes").mapNotNull { item ->
                    item.takeIf { it.isJsonObject }?.asJsonObject?.let { obj ->
                        val code = obj.string("code").trim().uppercase()
                        if (code.isBlank() || code == "YXKC" || code == "SCKC") return@let null
                        EnrollmentClassTypes.withName(code, obj.string("name"))
                    }
                }.distinctBy { it.code },
                remainingWeight = root.intOrNull("remainingWeight"),
                loggedIn = loggedIn,
                loggedOut = loggedOut,
                searchFields = root.searchFields(),
                schoolTerm = root.string("schoolTerm").trim(),
                batches = root.array("batches").mapNotNull { item ->
                    val obj = item.takeIf { it.isJsonObject }?.asJsonObject ?: return@mapNotNull null
                    val code = obj.string("code").trim()
                    if (code.isBlank()) return@mapNotNull null
                    com.neko.neuecode.domain.enrollment.EnrollmentBatch(
                        code = code,
                        name = obj.string("name").trim(),
                        schoolTerm = obj.string("schoolTerm").trim(),
                        typeCode = obj.string("typeCode").trim(),
                        typeName = obj.string("typeName").trim(),
                        canSelect = obj.get("canSelect")?.takeIf { it.isJsonPrimitive }?.let { el ->
                            val raw = el.asString.trim()
                            raw == "1" || raw.equals("true", true) || raw == "是"
                        } ?: true,
                        reason = obj.string("reason").trim(),
                        beginTime = obj.string("beginTime").trim(),
                        endTime = obj.string("endTime").trim(),
                    )
                }.distinctBy { it.code },
            )
        }.getOrNull()
    }

    private fun JsonObject.string(name: String): String =
        get(name)?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()

    private fun JsonObject.bool(name: String): Boolean =
        get(name)?.takeIf { it.isJsonPrimitive }?.asBoolean == true

    private fun JsonObject.intOrNull(name: String): Int? =
        get(name)?.takeIf { it.isJsonPrimitive }?.asString?.trim()?.toDoubleOrNull()?.toInt()

    private fun JsonObject.array(name: String): JsonArray =
        get(name)?.takeIf { it.isJsonArray }?.asJsonArray ?: JsonArray()

    /** {"TJKC":["SFCT","KCXZ",...],"XGKC":["KKDW","KEY",...]} */
    private fun JsonObject.searchFields(): Map<String, List<String>> {
        val map = get("searchFields")?.takeIf { it.isJsonObject }?.asJsonObject ?: return emptyMap()
        val out = linkedMapOf<String, List<String>>()
        map.entrySet().forEach { (key, value) ->
            val code = key.trim().uppercase()
            val list = value.takeIf { it.isJsonArray }?.asJsonArray?.mapNotNull { el ->
                el.takeIf { it.isJsonPrimitive }?.asString?.trim()?.uppercase()?.takeIf { it.isNotBlank() }
            }.orEmpty()
            if (code.isNotBlank() && list.isNotEmpty()) out[code] = list
        }
        return out
    }
}

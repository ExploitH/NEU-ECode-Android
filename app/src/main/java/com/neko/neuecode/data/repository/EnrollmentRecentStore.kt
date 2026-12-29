package com.neko.neuecode.data.repository

import android.content.Context
import com.neko.neuecode.domain.enrollment.EnrollmentPendingReadd
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 只记「最近一次撤回/被退选的课」，给课程页的「再投一次」快捷入口用。
 * 只存 clazzId / 课程名 / clazzType / 权重，不存 secretVal、token 之类会话参数。
 */
@Singleton
class EnrollmentRecentStore @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    private val prefs by lazy { context.getSharedPreferences(PREFS, Context.MODE_PRIVATE) }

    fun load(): EnrollmentPendingReadd? {
        val p = prefs
        val id = p.getString(KEY_ID, null)?.takeIf { it.isNotBlank() } ?: return null
        return EnrollmentPendingReadd(
            clazzId = id,
            name = p.getString(KEY_NAME, "").orEmpty(),
            clazzType = p.getString(KEY_TYPE, "").orEmpty(),
            weight = p.getInt(KEY_WEIGHT, 0).coerceAtLeast(0),
        )
    }

    fun save(pending: EnrollmentPendingReadd) {
        prefs.edit()
            .putString(KEY_ID, pending.clazzId)
            .putString(KEY_NAME, pending.name)
            .putString(KEY_TYPE, pending.clazzType)
            .putInt(KEY_WEIGHT, pending.weight)
            .apply()
    }

    fun clear() {
        prefs.edit().clear().apply()
    }

    companion object {
        private const val PREFS = "enrollment_recent"
        private const val KEY_ID = "pending_clazz_id"
        private const val KEY_NAME = "pending_name"
        private const val KEY_TYPE = "pending_clazz_type"
        private const val KEY_WEIGHT = "pending_weight"
    }
}

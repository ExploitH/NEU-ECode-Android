package com.neko.neuecode.data.remote.enrollment

import com.neko.neuecode.domain.enrollment.EnrollmentBatchMode
import com.neko.neuecode.domain.enrollment.EnrollmentClassType
import com.neko.neuecode.domain.enrollment.EnrollmentClassTypes
import com.neko.neuecode.domain.enrollment.EnrollmentSessionMeta
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 从已登录的选课页面（WebView）提取出来的会话快照。
 * token/batchId 只存在进程内存，不落盘、不进日志。
 */
data class EnrollmentSession(
    val headers: EnrollmentSessionHeaders,
    val meta: EnrollmentSessionMeta,
)

data class EnrollmentPortalSnapshot(
    val authorization: String,
    val batchId: String,
    val batchName: String = "",
    val typeName: String = "",
    val typeCode: String = "",
    val campus: String = "",
    val classTypes: List<EnrollmentClassType> = emptyList(),
    val remainingWeight: Int? = null,
    val loggedIn: Boolean = false,
    /** 选课页 loginVue 明确 isLogined === false（脚本 isExplicitlyLoggedOut）。 */
    val loggedOut: Boolean = false,
    val searchFields: Map<String, List<String>> = emptyMap(),
    val schoolTerm: String = "",
    val batches: List<com.neko.neuecode.domain.enrollment.EnrollmentBatch> = emptyList(),
) {
    val tokenPresent: Boolean get() = authorization.isNotBlank() && !loggedOut
    val batchPresent: Boolean get() = batchId.isNotBlank()
    val hasSession: Boolean get() = tokenPresent && batchPresent

    fun toSession(): EnrollmentSession = EnrollmentSession(
        headers = EnrollmentSessionHeaders(authorization, batchId),
        meta = EnrollmentSessionMeta(
            batchId = batchId,
            batchName = batchName,
            mode = EnrollmentBatchMode.from(typeCode),
            typeName = typeName,
            campus = campus,
            classTypes = classTypes,
            remainingWeight = remainingWeight,
            searchFields = searchFields,
            schoolTerm = schoolTerm,
            batches = batches,
        ),
    )
}

@Singleton
class EnrollmentSessionStore @Inject constructor() {
    @Volatile
    private var session: EnrollmentSession? = null

    fun replace(value: EnrollmentSession) {
        session = value
    }

    fun current(): EnrollmentSession? = session

    fun meta(): EnrollmentSessionMeta? = session?.meta

    fun clear() {
        session = null
    }
}

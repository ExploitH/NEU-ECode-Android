package com.neko.neuecode.data.repository

import com.neko.neuecode.data.remote.enrollment.EnrollmentHttpClient
import com.neko.neuecode.data.remote.enrollment.EnrollmentSession
import com.neko.neuecode.data.remote.enrollment.EnrollmentSessionExpiredException
import com.neko.neuecode.data.remote.enrollment.EnrollmentSessionHeaders
import com.neko.neuecode.data.remote.enrollment.EnrollmentSessionStore
import com.neko.neuecode.data.remote.enrollment.EnrollmentTiming
import com.neko.neuecode.domain.enrollment.EnrollmentBatchMode
import com.neko.neuecode.domain.enrollment.EnrollmentOutcome
import com.neko.neuecode.domain.enrollment.EnrollmentSelectedSource
import com.neko.neuecode.domain.enrollment.EnrollmentSessionMeta
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.util.Collections

class EnrollmentRepositoryTest {

    private val paths = Collections.synchronizedList(mutableListOf<String>())
    private val bodies = Collections.synchronizedList(mutableListOf<String>())

    private class Fixture(
        val server: MockWebServer,
        val repository: EnrollmentRepository,
        val paths: List<String>,
        val bodies: List<String>,
    ) : AutoCloseable {
        override fun close() = server.shutdown()
    }

    private fun json(body: String) = MockResponse()
        .setBody(body)
        .setHeader("Content-Type", "application/json;charset=UTF-8")

    private fun fixture(
        weightedAfterAdd: Boolean = false,
        withdrawnAfterDel: Boolean = false,
        failGeneralSelected: Boolean = false,
        searchFields: Map<String, List<String>> = emptyMap(),
        schoolTerm: String = "",
        extra: ((String) -> MockResponse?)? = null,
    ): Fixture {
        val server = MockWebServer()
        var weighted = false
        var withdrawn = false
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                paths += path
                bodies += request.body.readUtf8()
                extra?.invoke(path)?.let { return it }
                return when {
                    path == "/xsxk/elective/refresh" -> json("""{"code":200,"msg":"ok"}""")
                    path == "/xsxk/elective/neu/clazz/weightAdd" -> {
                        weighted = weightedAfterAdd
                        withdrawn = false
                        json("""{"code":200,"msg":"操作成功"}""")
                    }
                    path == "/xsxk/elective/neu/clazz/del" -> {
                        withdrawn = withdrawnAfterDel
                        json("""{"code":200,"msg":"已退选"}""")
                    }
                    path == "/xsxk/elective/clazz/add" -> {
                        withdrawn = false
                        json("""{"code":200,"msg":"已进入选课队列"}""")
                    }
                    path == "/xsxk/volunteer/xgxk/select" && failGeneralSelected ->
                        MockResponse().setResponseCode(500).setBody("boom")
                    path == "/xsxk/volunteer/select" -> json("""{"code":200,"data":[]}""")
                    path == "/xsxk/volunteer/xgxk/select" ||
                        path == "/xsxk/elective/select" -> json(selectedBody(weighted, withdrawn))
                    path == "/xsxk/elective/clazz/list" ->
                        json("""{"code":200,"data":{"total":1,"rows":[{"JXBID":"C1","KCM":"电影鉴赏","SKJS":"张三","teachingClassType":"XGKC","QZXKRS":3,"KRL":50,"secretVal":"S1"}]}}""")
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()
        val http = EnrollmentHttpClient(
            client = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false).build(),
            baseUrl = server.url("/xsxk").toString().trimEnd('/'),
            minRequestIntervalMs = 0,
        )
        val store = EnrollmentSessionStore()
        store.replace(
            EnrollmentSession(
                headers = EnrollmentSessionHeaders("TOKEN", "B1"),
                meta = EnrollmentSessionMeta(
                    batchId = "B1",
                    batchName = "2026 秋季权重选课",
                    mode = EnrollmentBatchMode.WEIGHT,
                    campus = "1",
                    classTypes = emptyList(),
                    remainingWeight = 20,
                    searchFields = searchFields,
                    schoolTerm = schoolTerm,
                ),
            ),
        )
        val repository = EnrollmentRepository(http, store).apply {
            timing = EnrollmentTiming(maxRetries = 1, retryBaseDelayMs = 5, pollIntervalMs = 5, confirmAttempts = 3)
        }
        return Fixture(server, repository, paths, bodies)
    }

    /** 模拟「课程还没选上 → clazz/add → 已选出现 → weightAdd → TRQZ 变目标值」的官网状态。 */
    private fun grantFixture(extra: ((String) -> MockResponse?)? = null): Fixture {
        val server = MockWebServer()
        var selected = false
        var weight = 0
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                paths += path
                bodies += request.body.readUtf8()
                extra?.invoke(path)?.let { return it }
                return when {
                    path == "/xsxk/elective/refresh" -> json("""{"code":200,"msg":"ok"}""")
                    path == "/xsxk/elective/clazz/list" -> {
                        // 只有用请求码 ZNK 查才返回这门课；行里的 teachingClassType 是展示名（真实官网的坑）
                        val body = bodies.last()
                        if (body.contains("\"teachingClassType\":\"ZNK\"")) {
                            json(
                                """{"code":200,"data":{"total":1,"rows":[{"JXBID":"C1","KCM":"电影鉴赏","SKJS":"张三","teachingClassType":"专业方向类","QZXKRS":3,"KRL":50,"secretVal":"S-FRESH"}]}}""",
                            )
                        } else {
                            json("""{"code":200,"data":{"total":0,"rows":[]}}""")
                        }
                    }
                    path == "/xsxk/elective/neu/clazz/weightAdd" -> {
                        selected = true
                        weight = 17
                        json("""{"code":200,"msg":"操作成功"}""")
                    }
                    path == "/xsxk/volunteer/select" -> json("""{"code":200,"data":[]}""")
                    path == "/xsxk/volunteer/xgxk/select" || path == "/xsxk/elective/select" ->
                        if (selected) json(
                            """{"code":200,"data":[{"JXBID":"C1","KCM":"电影鉴赏","teachingClassType":"ZNK","TRQZ":$weight,"secretVal":"S-SEL","electiveBatchCode":"B1"}]}""",
                        ) else json("""{"code":200,"data":[]}""")
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()
        val http = EnrollmentHttpClient(
            client = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false).build(),
            baseUrl = server.url("/xsxk").toString().trimEnd('/'),
            minRequestIntervalMs = 0,
        )
        val store = EnrollmentSessionStore()
        store.replace(
            EnrollmentSession(
                headers = EnrollmentSessionHeaders("TOKEN", "B1"),
                meta = EnrollmentSessionMeta(
                    batchId = "B1", batchName = "2026 秋季权重选课", mode = EnrollmentBatchMode.WEIGHT,
                    campus = "1", classTypes = emptyList(), remainingWeight = 20,
                ),
            ),
        )
        val repository = EnrollmentRepository(http, store).apply {
            timing = EnrollmentTiming(maxRetries = 1, retryBaseDelayMs = 5, pollIntervalMs = 5, confirmAttempts = 3)
        }
        return Fixture(server, repository, paths, bodies)
    }

    private fun selectedBody(weighted: Boolean, withdrawn: Boolean): String {
        if (withdrawn) return """{"code":200,"data":[]}"""
        val weight = if (weighted) 15 else 10
        return """{"code":200,"data":[{"JXBID":"C1","KCM":"电影鉴赏","SKJS":"张三","TRQZ":$weight,"teachingClassType":"XGKC","secretVal":"S1","electiveBatchCode":"B1","testTeachingClassID":"","KRL":50,"QZXKRS":4}]}"""
    }

    @Test
    fun loadCatalog_includesCampusExceptForAllCourses() = runBlocking {
        fixture().use { fx ->
            val page = fx.repository.loadCatalog("XGKC", 1)
            assertEquals(1, page.courses.size)
            assertEquals("电影鉴赏", page.courses.single().name)
            assertTrue(fx.bodies.first().contains("\"campus\":\"1\""))

            fx.repository.loadCatalog("ALLKC", 1)
            val allBody = fx.bodies.last()
            assertFalse(allBody.contains("campus"))
        }
    }

    @Test
    fun loadSelected_mergesAndToleratesSingleSourceFailure() = runBlocking {
        fixture(failGeneralSelected = true).use { fx ->
            val list = fx.repository.loadSelected()
            assertEquals(1, list.size)
            assertEquals(10, list.single().weight)
            assertTrue(fx.paths.contains("/xsxk/volunteer/xgxk/select"))
        }
    }

    @Test
    fun loadSelected_prefersEditableDuplicate_andFallsBackToQueriedBatchId() = runBlocking {
        fixture(extra = { path ->
            if (path == "/xsxk/volunteer/select") {
                // 缺 secretVal/TRQZ 的同一门课：不可调权重
                json("""{"code":200,"data":[{"JXBID":"C1","KCM":"电影鉴赏","teachingClassType":"XGKC","TRQZ":10}]}""")
            } else null
        }).use { fx ->
            val list = fx.repository.loadSelected()
            assertEquals(1, list.size)
            assertEquals(EnrollmentSelectedSource.GENERAL, list.single().source)
            assertTrue(list.single().secretVal.isNotBlank())
            // 节点没带 electiveBatchCode → 用请求的 batchId 兜底，否则整片不可调权重
            assertTrue(list.single().weightEditable(EnrollmentSessionMeta(
                batchId = "B1", batchName = "", mode = EnrollmentBatchMode.WEIGHT,
            )))
        }
    }

    private fun loginRedirect() = MockResponse()
        .setResponseCode(302)
        .addHeader("Location", "https://pass.neu.edu.cn/tpass/login?service=x")

    @Test
    fun loadSelected_singleSourceSessionSignal_isTreatedAsPartial() = runBlocking {
        fixture(extra = { path -> if (path == "/xsxk/volunteer/select") loginRedirect() else null }).use { fx ->
            val list = fx.repository.loadSelected()
            assertEquals(1, list.size)
            assertEquals(EnrollmentSelectedSource.GENERAL, list.single().source)
        }
    }

    @Test
    fun loadSelected_allSourcesSessionSignal_throwsSessionExpired() = runBlocking {
        val selectedPaths = setOf("/xsxk/volunteer/select", "/xsxk/volunteer/xgxk/select", "/xsxk/elective/select")
        fixture(extra = { path -> if (path in selectedPaths) loginRedirect() else null }).use { fx ->
            try {
                fx.repository.loadSelected()
                fail("expected session expired")
            } catch (_: EnrollmentSessionExpiredException) {
                // expected
            }
        }
    }

    @Test
    fun submitSelect_postsOnlyDocumentedFormFields_andReturnsEnqueued() = runBlocking {
        fixture().use { fx ->
            val page = fx.repository.loadCatalog("XGKC", 1)
            val outcome = fx.repository.submitSelect(page.courses.single())
            assertTrue(outcome is EnrollmentOutcome.Enqueued)
            assertEquals("/xsxk/elective/clazz/add", fx.paths.last())
            assertEquals("clazzType=XGKC&clazzId=C1&secretVal=S1", fx.bodies.last())
        }
    }

    @Test
    fun changeWeight_withdrawsFirstThenUsesFreshSecretFromListAndConfirms() = runBlocking {
        fixture(weightedAfterAdd = true, withdrawnAfterDel = true).use { fx ->
            val outcome = fx.repository.changeWeight("C1", 15)
            assertTrue("got ${outcome.message}", outcome is EnrollmentOutcome.Success)
            val delIndex = fx.paths.indexOf("/xsxk/elective/neu/clazz/del")
            val addWeightIndex = fx.paths.indexOf("/xsxk/elective/neu/clazz/weightAdd")
            assertTrue("del → weightAdd order", delIndex in 1 until addWeightIndex)
            // 权重轮次不能用 clazz/add（官网回 500/null，界面显示成“官网繁忙”）
            assertFalse(fx.paths.contains("/xsxk/elective/clazz/add"))

            // del 只带 clazzType/clazzId/secretVal（真机验证不带 source 也能撤回）
            assertEquals("clazzType=XGKC&clazzId=C1&secretVal=S1", fx.bodies[delIndex])

            // 预读：课程列表在 del 之前读，del 确认后直接用预读参数 weightAdd，中间不再翻列表
            val listBefore = (0 until delIndex).any { fx.paths[it] == "/xsxk/elective/clazz/list" }
            assertTrue("catalog pre-read must happen before del", listBefore)
            val listBetween = (delIndex + 1 until addWeightIndex).any { fx.paths[it] == "/xsxk/elective/clazz/list" }
            assertFalse("no catalog read between del and weightAdd", listBetween)

            val body = fx.bodies[addWeightIndex]
            assertTrue(body.contains("clazzType=XGKC"))
            assertTrue(body.contains("secretVal=S1"))
            assertTrue(body.contains("weight=15"))
            assertFalse(body.contains("batchId"))
            assertFalse(body.contains("testClazzId"))
            assertTrue(fx.paths.lastIndexOf("/xsxk/volunteer/xgxk/select") > addWeightIndex)
        }
    }

    @Test
    fun changeWeight_needsConfirmOnWithdraw_stopsBeforeWeightAdd() = runBlocking {
        fixture(withdrawnAfterDel = true, extra = { path ->
            if (path == "/xsxk/elective/neu/clazz/del") {
                json("""{"code":301,"msg":"请到官网确认"}""")
            } else null
        }).use { fx ->
            val outcome = fx.repository.changeWeight("C1", 15)
            assertTrue(outcome is EnrollmentOutcome.NeedsConfirm)
            assertFalse(fx.paths.contains("/xsxk/elective/neu/clazz/weightAdd"))
        }
    }

    @Test
    fun changeWeight_whenAddKeepsFailing_rollsBackToOriginalWeight() = runBlocking {
        var addCalls = 0
        fixture(weightedAfterAdd = false, withdrawnAfterDel = true, extra = { path ->
            if (path == "/xsxk/elective/neu/clazz/weightAdd") {
                addCalls++
                // 预读参数那次（2 次含重试）+ 重取参数那次（2 次）都失败，第 5 次是回滚
                if (addCalls <= 4) json("""{"code":500,"msg":"系统繁忙"}""") else null
            } else null
        }).use { fx ->
            val outcome = fx.repository.changeWeight("C1", 15)
            assertTrue("got ${outcome.message}", outcome is EnrollmentOutcome.Failed)
            assertTrue(outcome.message.contains("已恢复原来的 10 点"))
            assertEquals(5, addCalls)
            // 回滚那次按原权重 10 投
            val rollbackBody = fx.bodies[fx.paths.lastIndexOf("/xsxk/elective/neu/clazz/weightAdd")]
            assertTrue(rollbackBody.contains("weight=10"))
        }
    }

    @Test
    fun addWithWeight_selectsCourseFirstThenAddsWeight() = runBlocking {
        grantFixture().use { fx ->
            val course = com.neko.neuecode.domain.enrollment.EnrollmentCourse(
                clazzId = "C1",
                name = "电影鉴赏",
                clazzType = "ZNK",
                clazzTypeName = "专业方向类",
                secretVal = "S-CATALOG",
            )
            val outcome = fx.repository.addWithWeight(course, 17)
            assertTrue("got ${outcome.message}", outcome is EnrollmentOutcome.Success)
            val addWeightIndex = fx.paths.indexOf("/xsxk/elective/neu/clazz/weightAdd")
            assertTrue(addWeightIndex > 0)
            // 权重轮次直接 weightAdd，不发 clazz/add
            assertFalse(fx.paths.contains("/xsxk/elective/clazz/add"))
            // weightAdd 前先用请求码 ZNK 查列表拿 fresh secretVal
            val listBefore = (0 until addWeightIndex).any { fx.paths[it] == "/xsxk/elective/clazz/list" }
            assertTrue("list refresh must happen before weightAdd", listBefore)
            assertEquals(
                "clazzType=ZNK&clazzId=C1&secretVal=S-FRESH&weight=17",
                fx.bodies[addWeightIndex],
            )
        }
    }

    @Test
    fun addWithWeight_rejectsNonWeightBatch() = runBlocking {
        grantFixture().use { fx ->
            // 把会话改成先到先得轮次
            fx.repository.storeSession(
                EnrollmentSession(
                    headers = EnrollmentSessionHeaders("TOKEN", "B1"),
                    meta = EnrollmentSessionMeta(batchId = "B1", batchName = "抢选", mode = EnrollmentBatchMode.GRAB),
                ),
            )
            val outcome = fx.repository.addWithWeight(
                com.neko.neuecode.domain.enrollment.EnrollmentCourse(clazzId = "C1", name = "电影鉴赏", clazzType = "XGKC"),
                17,
            )
            assertTrue(outcome is EnrollmentOutcome.Failed)
            assertFalse(fx.paths.contains("/xsxk/elective/clazz/add"))
        }
    }

    @Test
    fun withdrawWeight_confirmsCourseDisappearsFromSelected() = runBlocking {
        fixture(withdrawnAfterDel = true).use { fx ->
            val outcome = fx.repository.withdrawWeight("C1")
            assertTrue("got ${outcome.message}", outcome is EnrollmentOutcome.Success)
            val delIndex = fx.paths.indexOf("/xsxk/elective/neu/clazz/del")
            assertTrue(delIndex > 0)
            assertEquals("clazzType=XGKC&clazzId=C1&secretVal=S1", fx.bodies[delIndex])
            assertTrue(fx.paths.lastIndexOf("/xsxk/volunteer/xgxk/select") > delIndex)
        }
    }

    @Test
    fun loadCatalog_sendsKeyKeywordOnlyWhenTypeSupportsIt() = runBlocking {
        fixture(searchFields = mapOf("XGKC" to listOf("KKDW", "KEY"))).use { fx ->
            assertTrue(fx.repository.keywordSupported("XGKC"))
            assertFalse(fx.repository.keywordSupported("TJKC"))
            fx.repository.loadCatalog("XGKC", 1, keyword = "管理")
            assertTrue(fx.bodies.last().contains("\"KEY\":\"管理\""))
            fx.repository.loadCatalog("TJKC", 1, keyword = "管理")
            assertFalse(fx.bodies.last().contains("KEY"))
        }
    }

    @Test
    fun addWithWeight_on301_resendsWithIsConfirm() = runBlocking {
        var addCount = 0
        grantFixture(extra = { path ->
            if (path == "/xsxk/elective/neu/clazz/weightAdd") {
                addCount++
                if (addCount == 1) json("""{"code":301,"msg":"请确认"}""") else null
            } else null
        }).use { fx ->
            val outcome = fx.repository.addWithWeight(
                com.neko.neuecode.domain.enrollment.EnrollmentCourse(clazzId = "C1", name = "电影鉴赏", clazzType = "ZNK"),
                17,
            )
            assertTrue("got ${outcome.message}", outcome is EnrollmentOutcome.Success)
            assertEquals(2, addCount)
            val last = fx.bodies[fx.paths.lastIndexOf("/xsxk/elective/neu/clazz/weightAdd")]
            assertTrue(last.contains("isConfirm=1"))
        }
    }

    @Test
    fun refreshTermWeight_picksEntryMatchingSchoolTerm() = runBlocking {
        fixture(schoolTerm = "2026-2027-2", extra = { path ->
            if (path == "/xsxk/elective/neu/refreshWeight") {
                json("""{"code":200,"msg":"刷新权重成功","data":[{"termCode":"old-term","weight":"99"},{"termCode":"2026-2027-2","weight":"70"}]}""")
            } else null
        }).use { fx ->
            assertEquals(70, fx.repository.refreshTermWeight())
        }
    }
}

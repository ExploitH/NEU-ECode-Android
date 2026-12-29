package com.neko.neuecode.data.remote.enrollment

import com.neko.neuecode.domain.enrollment.EnrollmentSelectedSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EnrollmentPayloadParserTest {

    @Test
    fun formatPlaceTime_turnsYpsjddIntoCompactLabels() {
        assertEquals(
            "周五 7-8节 1-8周；周一 9-10节 1-8周",
            EnrollmentPayloadParser.formatPlaceTime(
                "1-8周[理论]/星期五/第七节-第八节/曾荣飞[主讲]，1-8周[理论]/星期一/第九节-第十节/曾荣飞[主讲]",
            ),
        )
        assertEquals("周日 11-12节 9-16周", EnrollmentPayloadParser.formatPlaceTime("9-16周/星期日/第十一节-第十二节/某老师"))
        assertEquals("待定", EnrollmentPayloadParser.formatPlaceTime("待定"))
        assertEquals("", EnrollmentPayloadParser.formatPlaceTime(""))
    }

    @Test
    fun envelope_acceptsStringOrNumberCode() {
        val stringCode = EnrollmentPayloadParser.envelope("""{"code":"200","msg":"ok","data":{"total":1}}""")
        assertEquals(200, stringCode.code)
        assertEquals("ok", stringCode.message)
        assertNotNull(stringCode.data)

        val numberCode = EnrollmentPayloadParser.envelope("""{"code":301,"msg":"需要确认"}""")
        assertEquals(301, numberCode.code)
    }

    @Test
    fun parseCatalogPage_readsNestedClasses_andDoesNotInheritExplicitZero() {
        val raw = """
            {
              "code": 200,
              "data": {
                "total": 3,
                "rows": [
                  {
                    "KCM": "电影鉴赏",
                    "SKJS": "张三",
                    "KCH": "12345",
                    "tcList": [
                      {
                        "JXBID": "C1",
                        "teachingClassType": "XGKC",
                        "QZXKRS": 0,
                        "YXRS": 12,
                        "KRL": 60,
                        "secretVal": "S1"
                      },
                      {
                        "JXBID": "C2",
                        "QZXKRS": 7,
                        "KRL": 60,
                        "secretVal": "S2"
                      }
                    ]
                  }
                ]
              }
            }
        """.trimIndent()
        val page = EnrollmentPayloadParser.parseCatalogPage(
            EnrollmentPayloadParser.envelope(raw).data, pageNumber = 1, pageSize = 100,
        )
        assertEquals(2, page.courses.size)
        assertEquals(3, page.total)
        assertFalse(page.hasMore)
        val first = page.courses.first { it.clazzId == "C1" }
        assertEquals("电影鉴赏", first.name)
        assertEquals("张三", first.teacher)
        assertEquals("XGKC", first.clazzType)
        assertEquals(0, first.bidCount)
        assertEquals(12, first.enrolledCount)
        assertEquals(60, first.capacity)
        assertFalse(first.selected)
        assertFalse(first.toString().contains("S1"))
    }

    @Test
    fun parseCatalogPage_missingTotal_fallsBackToRowCount() {
        val raw = """{"code":200,"data":{"rows":[{"JXBID":"C1"},{"JXBID":"C2"}]}}"""
        val data = EnrollmentPayloadParser.envelope(raw).data
        val exact = EnrollmentPayloadParser.parseCatalogPage(data, pageNumber = 1, pageSize = 2)
        assertTrue(exact.hasMore)
        val short = EnrollmentPayloadParser.parseCatalogPage(data, pageNumber = 1, pageSize = 100)
        assertFalse(short.hasMore)
    }

    @Test
    fun parseCatalogPage_flagsForWeightAndSelection() {
        val raw = """
            {"code":200,"data":{"total":1,"rows":[{
              "JXBID":"C9","KCM":"篮球","SKJS":"李四","teachingClassType":"TYKC",
              "TRQZ":10,"SFYX":"1","hasTest":"1","SFXJC":"1",
              "electiveBatchCode":"B1","testTeachingClassID":"T7"
            }]}}
        """.trimIndent()
        val page = EnrollmentPayloadParser.parseCatalogPage(
            EnrollmentPayloadParser.envelope(raw).data, 1, 100,
        )
        val course = page.courses.single()
        assertEquals(10, course.weight)
        assertTrue(course.selected)
        assertTrue(course.hasTest)
        assertTrue(course.hasBook)
        assertEquals("B1", course.batchId)
        assertEquals("T7", course.testClazzId)
    }

    @Test
    fun parseSelected_readsWeightAndParams() {
        val raw = """
            {"code":"200","data":[{
              "KCM":"羽毛球","SKJS":"王五","JXBID":"C3","TRQZ":"15","KRL":"30",
              "teachingClassType":"TYKC","secretVal":"SV","electiveBatchCode":"B2",
              "testTeachingClassID":"T1","QZXKRS":"23"
            }]}
        """.trimIndent()
        val list = EnrollmentPayloadParser.parseSelected(
            EnrollmentPayloadParser.envelope(raw).data,
            EnrollmentSelectedSource.GENERAL,
        )
        val course = list.single()
        assertEquals("C3", course.clazzId)
        assertEquals(15, course.weight)
        assertEquals(30, course.capacity)
        assertEquals(23, course.bidCount)
        assertEquals("B2", course.batchId)
        assertEquals("T1", course.testClazzId)
        assertEquals("SV", course.secretVal)
        assertEquals(EnrollmentSelectedSource.GENERAL, course.source)
    }

    @Test
    fun parseCatalogPage_prefersQueriedClazzTypeOverRowDisplayName() {
        val raw = """{"code":200,"data":{"total":1,"rows":[{"JXBID":"C1","KCM":"商务智能","teachingClassType":"专业方向类","secretVal":"S1"}]}}"""
        val page = EnrollmentPayloadParser.parseCatalogPage(
            EnrollmentPayloadParser.envelope(raw).data,
            pageNumber = 1,
            pageSize = 100,
            queryClazzType = "ZNK",
            queryBatchId = "B7",
        )
        val course = page.courses.single()
        assertEquals("ZNK", course.clazzType)
        assertEquals("专业方向类", course.clazzTypeName)
        assertEquals("B7", course.batchId)
    }

    @Test
    fun parseSelected_usesQueriedBatchIdWhenNodeHasNoBatch() {
        val raw = """{"data":[{"JXBID":"C3","KCM":"羽毛球","TRQZ":12,"teachingClassType":"XGKC","secretVal":"SV"}]}"""
        val list = EnrollmentPayloadParser.parseSelected(
            EnrollmentPayloadParser.envelope(raw).data,
            EnrollmentSelectedSource.GENERAL,
            fallbackBatchId = "B9",
        )
        assertEquals("B9", list.single().batchId)
        assertTrue(
            list.single().weightEditable(
                com.neko.neuecode.domain.enrollment.EnrollmentSessionMeta(
                    batchId = "B9",
                    batchName = "",
                    mode = com.neko.neuecode.domain.enrollment.EnrollmentBatchMode.WEIGHT,
                ),
            ),
        )
    }

    @Test
    fun preferSelected_keepsRecordWithWeightParams() {
        val bare = EnrollmentPayloadParser.parseSelected(
            """{"data":[{"JXBID":"C1","KCM":"课"}]}""".let(EnrollmentPayloadParser::envelope).data,
            EnrollmentSelectedSource.ALL,
        ).single()
        val rich = EnrollmentPayloadParser.parseSelected(
            """{"data":[{"JXBID":"C1","KCM":"课","TRQZ":10,"teachingClassType":"XGKC","secretVal":"SV"}]}""".let(EnrollmentPayloadParser::envelope).data,
            EnrollmentSelectedSource.VOLUNTEER,
        ).single()
        val merged = EnrollmentPayloadParser.preferSelected(bare, rich)
        assertEquals(10, merged.weight)
        assertEquals("SV", merged.secretVal)
    }

    @Test
    fun dedupeTeachers_removesRepeatedNames() {
        assertEquals("陈震宇", EnrollmentPayloadParser.dedupeTeachers("陈震宇,陈震宇"))
        assertEquals("张三、李四", EnrollmentPayloadParser.dedupeTeachers("张三,李四,张三"))
    }

    @Test
    fun parseCatalogPage_readsTimesAndConflictFlag() {
        val raw = """{"code":200,"data":{"total":1,"rows":[{"JXBID":"C1","KCM":"课","SKJS":"陈震宇,陈震宇","SFCT":"1","conflictDesc":"与已选冲突","SKSJ":[{"SKZCMC":"1-16周","SKXQ":1,"KSJC":3,"JSJC":4},{"SKZCMC":"1-16周","SKXQ":3,"KSJC":1,"JSJC":2}]}]}}"""
        val page = EnrollmentPayloadParser.parseCatalogPage(EnrollmentPayloadParser.envelope(raw).data, 1, 100)
        val course = page.courses.single()
        assertEquals("陈震宇", course.teacher)
        assertEquals(2, course.times.size)
        assertTrue(course.conflict)
        assertEquals("与已选冲突", course.conflictDesc)
        assertEquals("周一 3-4节 1-16周", course.times[0].label)
    }

    @Test
    fun envelope_treatsLiteralNullMessageAsBlank() {
        val env = EnrollmentPayloadParser.envelope("""{"code":500,"msg":"null"}""")
        assertEquals("", env.message)
    }
}

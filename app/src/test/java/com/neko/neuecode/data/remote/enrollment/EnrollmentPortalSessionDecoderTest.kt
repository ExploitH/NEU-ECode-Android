package com.neko.neuecode.data.remote.enrollment

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EnrollmentPortalSessionDecoderTest {

    @Test
    fun decodesDoubleEncodedSnapshot() {
        val inner = """
            {"ok":true,"authorization":"TOKEN","batchId":"B1","batchName":"2026 秋季权重选课",
             "typeName":"权重选课","typeCode":"04","campus":"1",
             "classTypes":[{"code":"xgkc","name":""},{"code":"TYKC","name":"体育课"}],
             "remainingWeight":12,"loggedIn":true}
        """.trimIndent()
        val raw = com.google.gson.Gson().toJson(inner)
        val snapshot = EnrollmentPortalSessionDecoder.decode(raw)
        assertNotNull(snapshot)
        snapshot!!
        assertTrue(snapshot.hasSession)
        assertEquals("TOKEN", snapshot.authorization)
        assertEquals("B1", snapshot.batchId)
        assertEquals(12, snapshot.remainingWeight)
        assertEquals(2, snapshot.classTypes.size)
        // 空名字回退到文档分类表
        assertEquals("校公选课", snapshot.classTypes.first().name)
        val session = snapshot.toSession()
        assertEquals("权重选课", session.meta.modeLabel)
        assertEquals("04", session.meta.mode.typeCode)
    }

    @Test
    fun tokenWithoutBatch_isStillAPartialSnapshot() {
        val raw = """{"ok":false,"authorization":"TOKEN","batchId":"","loggedIn":true}"""
        val snapshot = EnrollmentPortalSessionDecoder.decode(raw)
        assertNotNull(snapshot)
        snapshot!!
        assertTrue(snapshot.tokenPresent)
        assertFalse(snapshot.batchPresent)
        assertFalse(snapshot.hasSession)
    }

    @Test
    fun emptyOrErrorPayload_isNull() {
        assertNull(EnrollmentPortalSessionDecoder.decode(null))
        assertNull(EnrollmentPortalSessionDecoder.decode("null"))
        assertNull(EnrollmentPortalSessionDecoder.decode("""{"ok":false,"error":true}"""))
    }

    @Test
    fun yxkAndSckc_typesAreExcluded() {
        val raw = """{"ok":false,"authorization":"T","batchId":"B","classTypes":[{"code":"YXKC"},{"code":"SCKC"},{"code":"XGKC","name":"校公选课"}],"loggedIn":true}"""
        val snapshot = EnrollmentPortalSessionDecoder.decode(raw)!!
        assertEquals(listOf("XGKC"), snapshot.classTypes.map { it.code })
    }

    @Test
    fun decodesBatchListWithSelectFlagsAndReasons() {
        val raw = """{"ok":true,"authorization":"TOKEN","batchId":"B1","batchName":"选修课初选","typeCode":"04",
            "batches":[
              {"code":"B1","name":"选修课初选","schoolTerm":"2026-2027-2","typeCode":"04","typeName":"权重","canSelect":true,"reason":""},
              {"code":"B2","name":"辅修选课","schoolTerm":"2026-2027-2","typeCode":"02","typeName":"抢选","canSelect":false,"reason":"不在选课轮次名单内"}
            ]}"""
        val snapshot = EnrollmentPortalSessionDecoder.decode(raw)!!
        val batches = snapshot.batches
        assertEquals(2, batches.size)
        assertEquals("B1", batches[0].code)
        assertTrue(batches[0].canSelect)
        assertEquals("权重", batches[0].modeLabel)
        assertFalse(batches[1].canSelect)
        assertEquals("不在选课轮次名单内", batches[1].reason)
        assertEquals("抢选", batches[1].modeLabel)
        assertEquals(2, snapshot.toSession().meta.batches.size)
    }
}

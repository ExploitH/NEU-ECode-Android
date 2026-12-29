package com.neko.neuecode.data.remote.enrollment

import okhttp3.Cookie
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EnrollmentCookieStoreTest {

    private val url = "https://jwxk.neu.edu.cn/xsxk/elective/clazz/list".toHttpUrl()

    @Test
    fun rotatedSessionCookie_replacesSnapshotInsteadOfDuplicating() {
        val store = EnrollmentCookieStore()
        store.seed("jwxk.neu.edu.cn", listOf("JSESSIONID" to "old", "route" to "r1"))
        assertEquals(2, store.loadForRequest(url).size)

        store.saveFromResponse(
            url,
            listOf(
                Cookie.Builder().name("JSESSIONID").value("new")
                    .domain("jwxk.neu.edu.cn").path("/xsxk").build(),
            ),
        )

        val cookies = store.loadForRequest(url)
        assertEquals(1, cookies.count { it.name == "JSESSIONID" })
        assertEquals("new", cookies.first { it.name == "JSESSIONID" }.value)
        assertEquals("r1", cookies.first { it.name == "route" }.value)
    }

    @Test
    fun freshWebViewSnapshot_winsOverStaleResponseCookie() {
        val store = EnrollmentCookieStore()
        store.saveFromResponse(
            url,
            listOf(
                Cookie.Builder().name("JSESSIONID").value("old")
                    .domain("jwxk.neu.edu.cn").path("/xsxk").build(),
            ),
        )
        store.seed("jwxk.neu.edu.cn", listOf("JSESSIONID" to "fresh"))
        val cookies = store.loadForRequest(url)
        assertEquals(listOf("fresh"), cookies.filter { it.name == "JSESSIONID" }.map { it.value })
    }

    @Test
    fun expiredCookieFromResponse_isDropped() {
        val store = EnrollmentCookieStore()
        store.seed("jwxk.neu.edu.cn", listOf("token" to "t"))
        store.saveFromResponse(
            url,
            listOf(
                Cookie.Builder().name("token").value("gone")
                    .domain("jwxk.neu.edu.cn").path("/")
                    .expiresAt(System.currentTimeMillis() - 10_000).build(),
            ),
        )
        assertTrue(store.loadForRequest(url).none { it.name == "token" })
    }
}

package com.neko.neuecode.data.remote.enrollment

import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class EnrollmentHttpClientTest {

    private fun client(server: MockWebServer) = EnrollmentHttpClient(
        client = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false).build(),
        baseUrl = server.url("/xsxk").toString().trimEnd('/'),
        minRequestIntervalMs = 0,
    )

    private val headers = EnrollmentSessionHeaders(authorization = "TOKEN", batchId = "B1")

    @Test
    fun pacing_defaults550_andSlowsTo800AfterRateLimit() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(429).setBody("{}").setHeader("Content-Type", "application/json"))
            val http = EnrollmentHttpClient(
                client = OkHttpClient.Builder().followRedirects(false).build(),
                baseUrl = server.url("/xsxk").toString().trimEnd('/'),
            )
            assertEquals(550L, http.currentIntervalMs())
            http.post(EnrollmentEndpoint.CATALOG, headers)
            assertEquals(800L, http.currentIntervalMs())
        }
    }

    @Test
    fun catalog_postsJsonWithAuthAndBatchHeaders() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("""{"code":200,"data":{}}""").setHeader("Content-Type", "application/json;charset=UTF-8"))
            val http = client(server)
            http.post(
                EnrollmentEndpoint.CATALOG,
                headers,
                EnrollmentRequestBody.Json(mapOf("teachingClassType" to "XGKC", "pageNumber" to 1, "pageSize" to 100, "orderBy" to "", "campus" to "1")),
            )
            val request = server.takeRequest()
            assertEquals("POST", request.method)
            assertEquals("/xsxk/elective/clazz/list", request.path)
            assertEquals("TOKEN", request.getHeader("Authorization"))
            assertEquals("B1", request.getHeader("batchId"))
            assertEquals("application/json, text/plain, */*", request.getHeader("Accept"))
            assertTrue(request.getHeader("Content-Type")!!.startsWith("application/json"))
            val body = request.body.readUtf8()
            assertTrue(body.contains("\"teachingClassType\":\"XGKC\""))
            assertTrue(body.contains("\"campus\":\"1\""))
        }
    }

    @Test
    fun add_postsFormWithOnlyThreeFields_andNoBatchInBody() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("""{"code":200,"msg":"已进入选课队列"}""").setHeader("Content-Type", "application/json"))
            val http = client(server)
            http.post(
                EnrollmentEndpoint.ADD,
                headers,
                EnrollmentRequestBody.Form(mapOf("clazzType" to "XGKC", "clazzId" to "C1", "secretVal" to "SV")),
            )
            val request = server.takeRequest()
            assertEquals("/xsxk/elective/clazz/add", request.path)
            assertTrue(request.getHeader("Content-Type")!!.startsWith("application/x-www-form-urlencoded"))
            val body = request.body.readUtf8()
            assertEquals("clazzType=XGKC&clazzId=C1&secretVal=SV", body)
            assertFalse(body.contains("batchId"))
        }
    }

    @Test
    fun loginRedirect_isSessionExpiredWithLoginSignal() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(
                MockResponse().setResponseCode(302).addHeader("Location", "https://pass.neu.edu.cn/tpass/login?service=x"),
            )
            try {
                client(server).post(EnrollmentEndpoint.CATALOG, headers)
                fail("expected session expired")
            } catch (error: EnrollmentSessionExpiredException) {
                assertEquals(EnrollmentSessionSignal.LOGIN_REDIRECT, error.signal)
            }
        }
    }

    @Test
    fun homeRedirect_isHomeSignalNotLoginSignal() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(
                MockResponse().setResponseCode(302).addHeader("Location", "https://jwxk.neu.edu.cn/xsxk/profile/index.html"),
            )
            try {
                client(server).post(EnrollmentEndpoint.CATALOG, headers)
                fail("expected session expired")
            } catch (error: EnrollmentSessionExpiredException) {
                assertEquals(EnrollmentSessionSignal.HOME_REDIRECT, error.signal)
            }
        }
    }

    @Test
    fun html200_isHtmlSignal() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("<html>login</html>").setHeader("Content-Type", "text/html"))
            try {
                client(server).post(EnrollmentEndpoint.CATALOG, headers)
                fail("expected session expired")
            } catch (error: EnrollmentSessionExpiredException) {
                assertEquals(EnrollmentSessionSignal.HTML_RESPONSE, error.signal)
            }
        }
    }

    @Test
    fun rotatedSessionCookie_isSentOnceOnNextRequest() = runBlocking {
        MockWebServer().use { server ->
            server.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
                override fun dispatch(request: okhttp3.mockwebserver.RecordedRequest): MockResponse =
                    if (request.path == "/xsxk/elective/clazz/list") {
                        MockResponse().setBody("""{"code":200,"data":{}}""")
                            .setHeader("Content-Type", "application/json")
                            .addHeader("Set-Cookie", "JSESSIONID=new; Path=/xsxk; HttpOnly")
                    } else {
                        MockResponse().setBody("""{"code":200,"data":[]}""").setHeader("Content-Type", "application/json")
                    }
            }
            val host = server.url("/xsxk").host
            val store = EnrollmentCookieStore()
            store.seed(host, listOf("JSESSIONID" to "old", "route" to "r1"), secure = false)
            val http = EnrollmentHttpClient(
                client = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false).build(),
                cookieStore = store,
                baseUrl = server.url("/xsxk").toString().trimEnd('/'),
                minRequestIntervalMs = 0,
            )
            http.post(EnrollmentEndpoint.CATALOG, headers)
            server.takeRequest()
            http.post(EnrollmentEndpoint.VOLUNTEER_SELECTED, headers)
            val second = server.takeRequest()
            val cookie = second.getHeader("Cookie").orEmpty()
            assertEquals(1, Regex("JSESSIONID=").findAll(cookie).count())
            assertTrue(cookie.contains("JSESSIONID=new"))
        }
    }

    @Test
    fun json401And429_areReturnedToCallerForClassification() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(401).setBody("""{"code":401,"msg":"未登录"}""").setHeader("Content-Type", "application/json"))
            server.enqueue(MockResponse().setResponseCode(429).setBody("""{"code":429,"msg":"操作过于频繁"}""").setHeader("Content-Type", "application/json"))
            val http = client(server)
            val unauthorized = http.post(EnrollmentEndpoint.ADD, headers, EnrollmentRequestBody.Form(mapOf("clazzType" to "XGKC")))
            assertEquals(401, unauthorized.httpCode)
            val limited = http.post(EnrollmentEndpoint.ADD, headers, EnrollmentRequestBody.Form(mapOf("clazzType" to "XGKC")))
            assertEquals(429, limited.httpCode)
        }
    }
}

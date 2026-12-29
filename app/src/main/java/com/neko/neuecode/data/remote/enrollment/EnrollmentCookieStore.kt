package com.neko.neuecode.data.remote.enrollment

import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 选课客户端专用 Cookie 罐：按 (host, name) 只保存"最新一条"，不区分 Path。
 *
 * 为什么不用共享的 PersistentCookieJar：
 * - WebView 的 CookieManager.getCookie() 只给 name=value，拿不到 Path，快照只能按 path="/" 存；
 * - 服务端 Set-Cookie 常带 `Path=/xsxk`，按 path 保存就会和快照那条同名 cookie 并存；
 * - 下一请求就会带两条 JSESSIONID（旧的在前还是新的在前不确定），
 *   服务端轮换会话后第二次请求就被判定未登录——选课登录态本来就很脆。
 * 这里一律同名覆盖：快照/响应谁最后写，谁生效。
 */
@Singleton
class EnrollmentCookieStore @Inject constructor() : CookieJar {

    private val lock = Any()
    private val byHost = LinkedHashMap<String, LinkedHashMap<String, Cookie>>()

    /** 用 WebView 里读到的 name=value 覆盖该 host 下同名 cookie。 */
    fun seed(host: String, pairs: List<Pair<String, String>>, secure: Boolean = true) {
        if (pairs.isEmpty()) return
        synchronized(lock) {
            val map = byHost.getOrPut(host.lowercase()) { LinkedHashMap() }
            pairs.forEach { (name, value) ->
                val cookie = runCatching {
                    Cookie.Builder()
                        .name(name)
                        .value(value)
                        .hostOnlyDomain(host.lowercase())
                        .path("/")
                        .apply { if (secure) secure() }
                        .build()
                }.getOrNull() ?: return@forEach
                map[name] = cookie
            }
        }
    }

    fun clear() {
        synchronized(lock) { byHost.clear() }
    }

    override fun loadForRequest(url: HttpUrl): List<Cookie> {
        val host = url.host.lowercase()
        synchronized(lock) {
            return byHost[host]?.values?.filter { it.matches(url) }.orEmpty().toList()
        }
    }

    override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
        if (cookies.isEmpty()) return
        val host = url.host.lowercase()
        val now = System.currentTimeMillis()
        synchronized(lock) {
            val map = byHost.getOrPut(host) { LinkedHashMap() }
            cookies.forEach { cookie ->
                if (cookie.expiresAt <= now) map.remove(cookie.name) else map[cookie.name] = cookie
            }
        }
    }
}

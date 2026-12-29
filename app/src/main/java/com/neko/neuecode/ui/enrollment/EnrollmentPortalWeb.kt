package com.neko.neuecode.ui.enrollment

import android.annotation.SuppressLint
import android.webkit.CookieManager
import android.webkit.WebSettings
import android.webkit.WebView
import com.neko.neuecode.data.remote.enrollment.EnrollmentCookieStore

/** 选课官网 WebView 的共享配置与页面上下文提取脚本（见《东北大学选课系统 API 文档》8 节）。 */
internal object EnrollmentPortalWeb {
    const val JWXK_HOST = "jwxk.neu.edu.cn"
    const val PASS_HOST = "pass.neu.edu.cn"
    /** 直接进 CAS 登录页；未登录时 profile 首页是空壳，不会渲染登录表单。 */
    const val START_URL =
        "https://pass.neu.edu.cn/tpass/login?service=https%3A%2F%2Fjwxk.neu.edu.cn%2Fxsxk%2Fauth%2Fcas"

    const val GRABLESONS_URL = "https://jwxk.neu.edu.cn/xsxk/elective/grablessons"

    /**
     * 隐藏探测用的入口：已知轮次时直接打开该轮次的选课页（页面从 URL 读 batchId，
     * 不会再要求重新选轮次）；没有轮次时退回 CAS 登录页。
     */
    fun probeUrl(batchId: String?): String {
        val code = batchId?.trim().orEmpty()
        if (code.isEmpty()) return START_URL
        return GRABLESONS_URL + "?batchId=" + android.net.Uri.encode(code)
    }
    /** 入口：有指定轮次时直接打开该轮次的选课页（登录态有效时不必再手动点轮次）；没有就走 CAS。 */
    fun entryUrl(batchId: String?): String {
        val code = batchId?.trim().orEmpty()
        if (code.isEmpty()) return START_URL
        return GRABLESONS_URL + "?batchId=" + android.net.Uri.encode(code)
    }
    const val COOKIE_URL = "https://jwxk.neu.edu.cn/xsxk/"

    /** 自动刷新探测的等待上限；到点仍没有 token 视为未登录。 */
    const val PROBE_TIMEOUT_MS = 9000L

    val EXTRACTION_DELAYS_MS = listOf(300L, 900L, 1800L, 3200L)

    /**
     * 把 WebView 里 jwxk 域的 cookie 以 name=value 写进选课专用 Cookie 罐（同名覆盖）。
     * CookieManager.getCookie() 不返回 Path，所以不能用共享的按 path 去重的 PersistentCookieJar。
     */
    fun snapshotCookies(store: EnrollmentCookieStore) {
        val manager = CookieManager.getInstance()
        val pairs = linkedMapOf<String, String>()
        listOf("https://jwxk.neu.edu.cn/xsxk/", "https://jwxk.neu.edu.cn/").forEach { url ->
            val header = runCatching { manager.getCookie(url) }.getOrNull().orEmpty()
            header.split(';').forEach { part ->
                if (part.contains('=')) {
                    val name = part.substringBefore('=').trim()
                    val value = part.substringAfter('=').trim()
                    if (name.isNotBlank() && value.isNotBlank() && !value.equals("deleted", ignoreCase = true)) {
                        pairs[name] = value
                    }
                }
            }
        }
        if (pairs.isNotEmpty()) store.seed(JWXK_HOST, pairs.toList())
    }

    /**
     * 读取 CAS 登录页的服务端错误提示（#errormsghide 或可见的 .errorMsgStyle）。
     * 只用于把「账号与密码不匹配」「验证码错误」之类的原文显示到顶部状态条，方便诊断。
     */
    val READ_CAS_ERROR_JS: String = """
        (function () {
          try {
            var nodes = [].slice.call(document.querySelectorAll('#errormsghide, #errormsg, .errorMsgStyle'));
            for (var i = 0; i < nodes.length; i++) {
              var n = nodes[i];
              var text = (n.innerText || n.textContent || '').trim();
              if (text && (n.offsetWidth || n.offsetHeight || n.getClientRects().length)) return text.slice(0, 80);
            }
            return '';
          } catch (_) { return ''; }
        })();
    """.trimIndent()

    fun decodeJsString(raw: String?): String? {
        if (raw.isNullOrBlank() || raw == "null") return null
        return runCatching { org.json.JSONTokener(raw).nextValue() as? String }.getOrNull()
    }

    @SuppressLint("SetJavaScriptEnabled")
    fun configure(webView: WebView) {
        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            cacheMode = WebSettings.LOAD_DEFAULT
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            allowFileAccess = false
            allowContentAccess = false
            setSupportMultipleWindows(false)
        }
    }

    /**
     * 从当前页面读取 token / batchId / 轮次信息 / 课程分类 / 剩余权重。
     * token 优先级：sessionStorage.token → Cookie Authorization/token → 页面 axios 默认头（文档 1.3、8 节）。
     */
    val EXTRACT_SESSION_JS: String = """
        (() => {
          try {
            const text = (value) => String(value == null ? '' : value).trim();
            const parseStored = (key) => {
              try { return JSON.parse(sessionStorage.getItem(key) || 'null'); }
              catch (_) { return null; }
            };
            const normalizeToken = (raw) => {
              let value = text(raw);
              if (value.startsWith('"') && value.endsWith('"')) {
                try { const parsed = JSON.parse(value); if (typeof parsed === 'string') value = parsed.trim(); }
                catch (_) {}
              }
              return value;
            };
            const cookieValue = (name) => {
              const prefix = name + '=';
              const pair = document.cookie.split(';').map((part) => part.trim())
                .find((part) => part.startsWith(prefix));
              if (!pair) return '';
              const value = pair.substring(prefix.length);
              try { return decodeURIComponent(value); } catch (_) { return value; }
            };
            const grab = window.grablessonsVue || document.querySelector('.grablessons')?.__vue__ || null;
            const profile = window.loginVue || document.querySelector('.indexPage')?.__vue__ || null;
            const storedBatch = parseStored('currentBatch');
            const batch = grab?.lcParam?.currentBatch || profile?.lcParam?.currentBatch || storedBatch || null;
            let token = normalizeToken(sessionStorage.getItem('token'));
            if (!token) token = normalizeToken(cookieValue('Authorization') || cookieValue('token'));
            if (!token) token = normalizeToken(
              window.axios?.defaults?.headers?.common?.Authorization ||
              window.axios?.defaults?.headers?.Authorization || '');
            const params = new URLSearchParams(location.search);
            const batchId = text(params.get('batchId') || batch?.code);
            const schoolTerm = text((storedBatch && storedBatch.schoolTerm) || batch?.schoolTerm);
            const batches = [];
            try {
              const seenBatch = {};
              const list = [].concat(
                Array.isArray(grab?.lcParam?.electiveBatchList) ? grab.lcParam.electiveBatchList : [],
                Array.isArray(grab?.lcParam?.expElectiveBatchList) ? grab.lcParam.expElectiveBatchList : []
              );
              list.forEach((b) => {
                const code = text(b?.code || b?.batchId);
                if (!code || seenBatch[code]) return;
                seenBatch[code] = true;
                const raw = b?.canSelect;
                batches.push({
                  code,
                  name: text(b?.name),
                  schoolTerm: text(b?.schoolTerm),
                  typeCode: text(b?.typeCode),
                  typeName: text(b?.typeName),
                  canSelect: raw === undefined || raw === null ? true : (raw === 1 || raw === true || String(raw).trim() === '1' || String(raw).trim().toLowerCase() === 'true'),
                  reason: text(b?.noSelectReason || b?.noSelectXjztMc),
                  beginTime: text(b?.beginTime),
                  endTime: text(b?.endTime)
                });
              });
            } catch (_) {}
            const menu = grab?.menuData?.menuList || grab?.lcParam?.currentBatch?.menuList || batch?.menuList || [];
            const seen = {};
            const classTypes = [];
            const pushType = (codeRaw, nameRaw) => {
              const code = text(codeRaw).toUpperCase();
              if (!code || code === 'YXKC' || code === 'SCKC' || seen[code]) return;
              seen[code] = true;
              classTypes.push({ code, name: text(nameRaw) });
            };
            (Array.isArray(menu) ? menu : []).forEach((item) => {
              pushType(item?.teachingClassType || item?.clazzType,
                item?.teachingClassName || item?.name || item?.typeName || item?.label);
            });
            const currentType = text(grab?.teachingClassType || sessionStorage.getItem('teachingClassType')).toUpperCase();
            if (currentType) pushType(currentType, '');
            const weightRaw = grab?.termWeight;
            const weightNum = Number(weightRaw);
            const remainingWeight = (weightRaw !== null && weightRaw !== undefined && weightRaw !== '' &&
              Number.isFinite(weightNum) && weightNum >= 0) ? Math.floor(weightNum) : null;
            // 与脚本 isExplicitlyLoggedOut 一致：loginVue 明确 isLogined === false 就是已退出；
            // sessionStorage 里残留的旧 currentBatch（storedBatch）不能算已登录。
            const searchStringMap = grab?.searchParam?.searchString || {};
            const searchFields = {};
            try {
              Object.keys(searchStringMap || {}).forEach((key) => {
                const list = text(searchStringMap[key]).split(',').map((s) => s.trim().toUpperCase()).filter(Boolean);
                if (list.length) searchFields[text(key).toUpperCase()] = list;
              });
            } catch (_) {}
            const explicitlyLoggedOut = Boolean(profile && profile.isLogined === false) ||
              Boolean(window.loginVue && window.loginVue.isLogined === false);
            const loggedIn = Boolean(token && batchId) && !explicitlyLoggedOut;
            return JSON.stringify({
              ok: Boolean(token && batchId) && !explicitlyLoggedOut,
              authorization: token,
              batchId,
              batchName: text(batch?.name),
              typeName: text(batch?.typeName),
              typeCode: text(batch?.typeCode),
              campus: text(grab?.currentCampus?.code),
              classTypes,
              remainingWeight,
              loggedIn,
              loggedOut: explicitlyLoggedOut,
              searchFields,
              schoolTerm,
              batches
            });
          } catch (e) {
            return JSON.stringify({ ok: false, error: true });
          }
        })();
    """.trimIndent()
}

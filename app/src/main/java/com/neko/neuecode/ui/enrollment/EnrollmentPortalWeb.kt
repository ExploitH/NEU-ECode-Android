package com.neko.neuecode.ui.enrollment

import android.annotation.SuppressLint
import android.webkit.WebSettings
import android.webkit.WebView

/** 选课官网 WebView 的共享配置与页面上下文提取脚本（见《东北大学选课系统 API 文档》8 节）。 */
internal object EnrollmentPortalWeb {
    const val JWXK_HOST = "jwxk.neu.edu.cn"
    const val PASS_HOST = "pass.neu.edu.cn"
    /** 直接进 CAS 登录页；未登录时 profile 首页是空壳，不会渲染登录表单。 */
    const val START_URL =
        "https://pass.neu.edu.cn/tpass/login?service=https%3A%2F%2Fjwxk.neu.edu.cn%2Fxsxk%2Fauth%2Fcas"
    const val COOKIE_URL = "https://jwxk.neu.edu.cn/xsxk/"

    /** 自动刷新探测的等待上限；到点仍没有 token 视为未登录。 */
    const val PROBE_TIMEOUT_MS = 9000L

    val EXTRACTION_DELAYS_MS = listOf(300L, 900L, 1800L, 3200L)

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
            const loggedIn = Boolean(profile?.isLogined || window.loginVue?.isLogined || batch || grab?.lcParam);
            return JSON.stringify({
              ok: Boolean(token && batchId),
              authorization: token,
              batchId,
              batchName: text(batch?.name),
              typeName: text(batch?.typeName),
              typeCode: text(batch?.typeCode),
              campus: text(grab?.currentCampus?.code),
              classTypes,
              remainingWeight,
              loggedIn
            });
          } catch (e) {
            return JSON.stringify({ ok: false, error: true });
          }
        })();
    """.trimIndent()
}

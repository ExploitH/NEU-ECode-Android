package com.neko.neuecode.ui.screen.enrollment

import android.annotation.SuppressLint
import android.net.Uri
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.neko.neuecode.data.remote.enrollment.EnrollmentPortalSessionDecoder
import com.neko.neuecode.ui.enrollment.EnrollmentPortalWeb
import kotlinx.coroutines.delay

/**
 * 隐藏在界面角落的 1dp WebView：登录态疑似失效时重新加载选课官网，
 * 用页面上下文重新提取 token / batchId。不弹 UI、不自动提交表单，只在用户操作触发后运行一次。
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun EnrollmentSessionProbe(request: Int, batchId: String? = null, onResult: (String?) -> Unit) {
    if (request <= 0) return
    key(request) {
        val delivered = remember { BooleanArray(1) }
        val latest = remember { arrayOfNulls<String>(1) }
        AndroidView(
            modifier = Modifier.size(1.dp),
            factory = { context ->
                WebView(context).apply {
                    EnrollmentPortalWeb.configure(this)
                    webViewClient = object : WebViewClient() {
                        override fun onPageFinished(view: WebView, url: String?) {
                            val uri = url?.let(Uri::parse) ?: return
                            if (!uri.host.equals(EnrollmentPortalWeb.JWXK_HOST, ignoreCase = true)) return
                            EnrollmentPortalWeb.EXTRACTION_DELAYS_MS.forEach { delayMs ->
                                view.postDelayed({
                                    if (delivered[0]) return@postDelayed
                                    view.evaluateJavascript(EnrollmentPortalWeb.EXTRACT_SESSION_JS) { raw ->
                                        if (delivered[0]) return@evaluateJavascript
                                        latest[0] = raw
                                        val snapshot = EnrollmentPortalSessionDecoder.decode(raw)
                                        if (snapshot != null && (snapshot.tokenPresent || snapshot.batchPresent)) {
                                            delivered[0] = true
                                            onResult(raw)
                                        }
                                    }
                                }, delayMs)
                            }
                        }
                    }
                    loadUrl(EnrollmentPortalWeb.probeUrl(batchId))
                }
            },
            onRelease = { view ->
                view.stopLoading()
                view.loadUrl("about:blank")
                view.destroy()
            },
        )
        LaunchedEffect(request) {
            delay(EnrollmentPortalWeb.PROBE_TIMEOUT_MS)
            if (!delivered[0]) {
                delivered[0] = true
                onResult(latest[0])
            }
        }
    }
}

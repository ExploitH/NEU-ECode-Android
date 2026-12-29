package com.neko.neuecode.ui.screen.enrollment

import android.annotation.SuppressLint
import android.net.Uri
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.neko.neuecode.data.remote.enrollment.EnrollmentPortalSessionDecoder
import com.neko.neuecode.ui.enrollment.EnrollmentPortalWeb
import kotlinx.coroutines.delay
import java.io.ByteArrayInputStream

/**
 * 隐藏在界面角落的 1dp WebView：登录态疑似失效时重新加载当前轮次的选课页，
 * 用页面上下文（cookie / URL 参数）重新提取 token 与 batchId。
 *
 * 只放行主文档，其它子资源一律挡掉：这个 WebView 里没有页面自己的 sessionStorage token，
 * 若让页面脚本跑起来，它会拿空 token 去打业务接口，401 后又自己跳回 profile，
 * 来回刷新还可能把共享的 CookieManager 搅乱。
 * 结果一拿到就立刻销毁 WebView，不留在后台继续发请求。
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun EnrollmentSessionProbe(request: Int, batchId: String? = null, onResult: (String?) -> Unit) {
    if (request <= 0) return
    key(request) {
        var finished by remember { mutableStateOf(false) }
        if (!finished) {
            val delivered = remember { BooleanArray(1) }
            val latest = remember { arrayOfNulls<String>(1) }
            val deliver: (String?) -> Unit = { raw ->
                if (!delivered[0]) {
                    delivered[0] = true
                    finished = true
                    onResult(raw)
                }
            }
            AndroidView(
                modifier = Modifier.size(1.dp),
                factory = { context ->
                    WebView(context).apply {
                        EnrollmentPortalWeb.configure(this)
                        webViewClient = object : WebViewClient() {
                            override fun shouldInterceptRequest(
                                view: WebView,
                                request: WebResourceRequest,
                            ): WebResourceResponse? {
                                if (request.isForMainFrame) return null
                                return WebResourceResponse(
                                    "text/plain",
                                    "utf-8",
                                    ByteArrayInputStream(ByteArray(0)),
                                )
                            }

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
                                                deliver(raw)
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
                deliver(latest[0])
            }
        }
    }
}

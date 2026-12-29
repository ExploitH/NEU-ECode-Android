package com.neko.neuecode.ui.enrollment

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.webkit.CookieManager
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.lifecycleScope
import com.neko.neuecode.data.remote.enrollment.EnrollmentCookieStore
import com.neko.neuecode.data.remote.enrollment.EnrollmentPortalSessionDecoder
import com.neko.neuecode.data.remote.enrollment.EnrollmentPortalSnapshot
import com.neko.neuecode.data.remote.enrollment.EnrollmentSessionStore
import com.neko.neuecode.ui.theme.NeuECodeTheme
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * 可见的选课官网会话同步页：用户在这里完成 CAS 登录 / 进入当前轮次，
 * 页面上下文里的 token、batchId、分类与剩余权重提取成功后回传调用方。
 */
@AndroidEntryPoint
class EnrollmentPortalActivity : ComponentActivity() {
    @Inject
    lateinit var cookieStore: EnrollmentCookieStore

    @Inject
    lateinit var sessionStore: EnrollmentSessionStore

    private lateinit var webView: WebView
    private var statusText by mutableStateOf("正在进入选课系统")
    private var isCompleting by mutableStateOf(false)
    private var lastUpgradedUrl: String? = null
    private var upgradeRepeats = 0
    private var targetBatchId: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setResult(Activity.RESULT_CANCELED)
        targetBatchId = intent.getStringExtra(EXTRA_BATCH_ID)?.takeIf { it.isNotBlank() }
        setContent {
            NeuECodeTheme {
                EnrollmentPortalScreen(
                    statusText = statusText,
                    isCompleting = isCompleting,
                    onClose = ::finish,
                    onReload = ::reloadPortal,
                    onWebViewReady = { view ->
                        webView = view
                        configureWebView(view)
                        view.loadUrl(EnrollmentPortalWeb.entryUrl(targetBatchId))
                    },
                )
            }
        }
    }

    override fun onDestroy() {
        if (::webView.isInitialized) {
            webView.stopLoading()
            webView.loadUrl("about:blank")
            webView.destroy()
        }
        super.onDestroy()
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun configureWebView(view: WebView) {
        EnrollmentPortalWeb.configure(view)
        CookieManager.getInstance().apply {
            setAcceptCookie(true)
            setAcceptThirdPartyCookies(view, true)
        }
        view.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean =
                handleNavigation(view, request?.url)

            @Deprecated("Deprecated in Java")
            override fun shouldOverrideUrlLoading(view: WebView?, url: String?): Boolean =
                handleNavigation(view, url?.let(Uri::parse))

            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                super.onPageStarted(view, url, favicon)
                if (!isCompleting) statusText = "正在加载选课官网…"
            }

            override fun onReceivedError(view: WebView?, request: WebResourceRequest?, error: WebResourceError?) {
                super.onReceivedError(view, request, error)
                if (request?.isForMainFrame == true && !isCompleting) {
                    statusText = "页面加载失败：" + (error?.description?.toString().orEmpty().ifBlank { "网络异常" })
                }
            }

            @Suppress("DEPRECATION")
            override fun onReceivedError(view: WebView?, errorCode: Int, description: String?, failingUrl: String?) {
                super.onReceivedError(view, errorCode, description, failingUrl)
                if (!isCompleting && description != null) statusText = "页面加载失败：$description"
            }

            override fun onReceivedHttpError(view: WebView?, request: WebResourceRequest?, errorResponse: WebResourceResponse?) {
                super.onReceivedHttpError(view, request, errorResponse)
                if (request?.isForMainFrame == true && !isCompleting) {
                    statusText = "页面加载异常：HTTP " + errorResponse?.statusCode
                }
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                val safeView = view ?: return
                val uri = url?.let(Uri::parse) ?: return
                if (!uri.host.equals(EnrollmentPortalWeb.JWXK_HOST, ignoreCase = true)) {
                    statusText = "请完成统一身份认证"
                    if (uri.host.equals(EnrollmentPortalWeb.PASS_HOST, ignoreCase = true)) {
                        listOf(400L, 1500L).forEach { d ->
                            safeView.postDelayed({ readCasMessage(safeView) }, d)
                        }
                    }
                    return
                }
                statusText = if (uri.path?.contains("/elective/grablessons") == true) {
                    "正在同步当前选课轮次"
                } else {
                    "请进入当前选课轮次并打开课程列表"
                }
                EnrollmentPortalWeb.EXTRACTION_DELAYS_MS.forEachIndexed { index, delayMs ->
                    val isLast = index == EnrollmentPortalWeb.EXTRACTION_DELAYS_MS.lastIndex
                    safeView.postDelayed({ extractSession(safeView, isLast) }, delayMs)
                }
            }
        }
    }

    /**
     * 只允许 jwxk / pass 两个域；jwxk 的 /xsxk/auth/cas 会 302 到 http 的 CAS 登录页，
     * 这里把 http 升级成 https 再放行，避免把 CAS 表单按明文提交。
     */
    private fun handleNavigation(view: WebView?, uri: Uri?): Boolean {
        if (uri == null) return true
        val host = uri.host.orEmpty().lowercase()
        if (host != EnrollmentPortalWeb.JWXK_HOST && host != EnrollmentPortalWeb.PASS_HOST) return true
        return when (uri.scheme?.lowercase()) {
            "https" -> false
            "http" -> {
                val upgraded = uri.buildUpon().scheme("https").build().toString()
                // 同一个地址连续被升级两次说明站点在 http/https 之间来回跳，直接拦掉，避免死循环。
                if (upgraded == lastUpgradedUrl) upgradeRepeats++ else {
                    lastUpgradedUrl = upgraded
                    upgradeRepeats = 1
                }
                if (upgradeRepeats > 2) return true
                view?.loadUrl(upgraded)
                true
            }
            else -> true
        }
    }

    /** 重新加载：卡在选课首页但没登录态时，带 renew 参数重开 CAS 登录页（不支持 renew 也只是回到同一流程）。 */
    private fun reloadPortal() {
        if (!::webView.isInitialized) return
        isCompleting = false
        lastUpgradedUrl = null
        upgradeRepeats = 0
        val current = webView.url.orEmpty()
        val target = if (current.contains(EnrollmentPortalWeb.JWXK_HOST)) {
            EnrollmentPortalWeb.START_URL + "&renew=true"
        } else {
            EnrollmentPortalWeb.entryUrl(targetBatchId)
        }
        statusText = "正在重新加载选课官网…"
        webView.loadUrl(target)
    }

    private fun readCasMessage(view: WebView) {
        if (isCompleting) return
        view.evaluateJavascript(EnrollmentPortalWeb.READ_CAS_ERROR_JS) { raw ->
            val text = EnrollmentPortalWeb.decodeJsString(raw).orEmpty()
            if (text.isNotBlank()) statusText = "统一身份认证：$text"
        }
    }

    private fun extractSession(view: WebView, isLast: Boolean = true) {
        if (isCompleting || view.url?.let(Uri::parse)?.host != EnrollmentPortalWeb.JWXK_HOST) return
        view.evaluateJavascript(EnrollmentPortalWeb.EXTRACT_SESSION_JS) { raw ->
            val snapshot = EnrollmentPortalSessionDecoder.decode(raw)
            when {
                snapshot == null -> {
                    statusText = "已到选课页面，但没有检测到登录态；点右上角刷新重新加载"
                }
                // 会话已拿到但 termWeight 还没出来：等后面几次延迟再取，最后一次再没有也照常完成。
                snapshot.hasSession -> if (snapshot.remainingWeight == null && !isLast) {
                    statusText = "正在读取剩余权重…"
                } else {
                    complete(snapshot)
                }
                snapshot.tokenPresent -> {
                    statusText = "已登录，但还没进入选课轮次；请在页面里打开当前轮次"
                }
                else -> {
                    statusText = "已到选课页面，但没有检测到登录态；点右上角刷新重新加载"
                }
            }
        }
    }

    private fun complete(snapshot: EnrollmentPortalSnapshot) {
        if (isCompleting) return
        isCompleting = true
        statusText = "会话已同步，正在返回"
        lifecycleScope.launch {
            try {
                EnrollmentPortalWeb.snapshotCookies(cookieStore)
                sessionStore.replace(snapshot.toSession())
                setResult(Activity.RESULT_OK)
                finish()
            } catch (_: Exception) {
                isCompleting = false
                statusText = "会话同步失败，请重新进入当前轮次"
            }
        }
    }

    companion object {
        const val EXTRA_BATCH_ID = "batch_id"

        fun createIntent(context: Context, batchId: String? = null): Intent =
            Intent(context, EnrollmentPortalActivity::class.java).apply {
                if (!batchId.isNullOrBlank()) putExtra(EXTRA_BATCH_ID, batchId)
            }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun EnrollmentPortalScreen(
    statusText: String,
    isCompleting: Boolean,
    onClose: () -> Unit,
    onReload: () -> Unit,
    onWebViewReady: (WebView) -> Unit,
) {
    BackHandler(onBack = onClose)
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("同步选课会话") },
                navigationIcon = {
                    IconButton(onClick = onClose) {
                        Icon(Icons.Default.Close, contentDescription = "关闭")
                    }
                },
                actions = {
                    IconButton(onClick = onReload) {
                        Icon(Icons.Outlined.Refresh, contentDescription = "重新加载")
                    }
                },
            )
        },
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues),
        ) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                color = MaterialTheme.colorScheme.secondaryContainer,
            ) {
                Box(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    Text(statusText, style = MaterialTheme.typography.bodyMedium)
                    if (isCompleting) {
                        CircularProgressIndicator(
                            modifier = Modifier.align(Alignment.CenterEnd),
                            strokeWidth = 2.dp,
                        )
                    }
                }
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
            ) {
                AndroidView(
                    factory = { context -> WebView(context).also(onWebViewReady) },
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
    }
}

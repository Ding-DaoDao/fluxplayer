package com.fluxplayer.app.feature.tingshu

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.webkit.ConsoleMessage
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import com.fluxplayer.app.core.tingshu.AliyunOAuthLogin
import com.fluxplayer.app.core.tingshu.AliyunWebLogin
import com.fluxplayer.app.core.tingshu.SourceHost
import com.fluxplayer.app.core.ui.components.CloudLoginChrome
import com.fluxplayer.app.core.ui.theme.mediaPage
import com.fluxplayer.app.feature.player.AudioPlayerTheme
import java.util.concurrent.atomic.AtomicReference

/**
 * 书源 WebView 登录页。
 *
 * 天翼/夸克/移动等网盘书源实现了 `ILogin`，需要在 App 内打开真实登录页，
 * 让 Cookie 落进系统级 [CookieManager]；书源随后用 `SourceHost.cookie()` 读出
 * 并手动塞进 API 请求的 header（书源侧用 Fuel 发请求，自身不处理 Cookie）。
 *
 * 流程：书源声明 `getLoginUrl()` → 本页加载该地址 → 用户在页内完成登录 →
 * Cookie 由 WebView 自动写入 CookieManager → 返回 App 即可。
 * 登录是否成功由书源自行校验（它有各自的凭证解析逻辑），此处不做判断。
 */
class SourceLoginActivity : ComponentActivity() {

    private var webView: WebView? = null
    private var readingToken = false
    private var tokenReturned = false
    private fun returnOAuthCallback(target: String): Boolean {
        val loginUrl = intent.getStringExtra(EXTRA_URL).orEmpty()
        if (!AliyunOAuthLogin.isCallback(loginUrl, target)) return false
        if (!tokenReturned) {
            tokenReturned = true
            CookieManager.getInstance().flush()
            setResult(RESULT_OK, Intent().putExtra(EXTRA_TOKEN, target))
            finish()
        }
        return true
    }
    private val requestHeaders = AtomicReference<Map<String, String>>(emptyMap())
    private val tokenReader = object : Runnable {
        override fun run() {
            val web = webView ?: return
            if (isFinishing || isDestroyed || tokenReturned) return
            readAliyunToken(web)
            web.postDelayed(this, 1000)
        }
    }

    private fun readAliyunToken(web: WebView) {
        val loginUrl = intent.getStringExtra(EXTRA_URL).orEmpty()
        if (readingToken || !AliyunWebLogin.canReadToken(loginUrl, web.url.orEmpty())) return
        readingToken = true
        web.evaluateJavascript("(function(){try{return localStorage.getItem('token')||'';}catch(e){return '';}})()") { result ->
            readingToken = false
            if (isFinishing || isDestroyed || tokenReturned || !AliyunWebLogin.canReadToken(loginUrl, web.url.orEmpty())) return@evaluateJavascript
            val token = AliyunWebLogin.tokenFromJavascript(result.orEmpty()) ?: return@evaluateJavascript
            val headers = requestHeaders.get()
            val complete = AliyunWebLogin.tokenWithRequestHeaders(token, headers["authorization"].orEmpty(), headers["x-device-id"].orEmpty(), headers["x-signature"].orEmpty())
            tokenReturned = true
            CookieManager.getInstance().flush()
            setResult(RESULT_OK, Intent().putExtra(EXTRA_TOKEN, complete))
            finish()
        }
    }

    companion object {
        /** 便于 `adb logcat -s SourceLogin` 观察页面加载与 JS 报错 */
        private const val LOG_TAG = "SourceLogin"
        private const val EXTRA_URL = "url"
        private const val EXTRA_UA = "ua"
        private const val EXTRA_SOURCE_NAME = "name"
        private const val EXTRA_TOKEN = "aliyun_web_token"

        fun tokenFromResult(data: Intent?): String = data?.getStringExtra(EXTRA_TOKEN).orEmpty()

        fun intent(context: Context, sourceName: String, url: String, userAgent: String): Intent {
            val loggedUrl = if (AliyunOAuthLogin.isLoginUrl(url)) url.substringBefore('?') else url
            Log.i(LOG_TAG, "启动登录页 source=$sourceName url=$loggedUrl desktopUA=${userAgent == SourceHost.DESKTOP_UA}")
            return Intent(context, SourceLoginActivity::class.java)
                .putExtra(EXTRA_URL, url)
                .putExtra(EXTRA_UA, userAgent)
                .putExtra(EXTRA_SOURCE_NAME, sourceName)
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val url = intent.getStringExtra(EXTRA_URL)
        if (url.isNullOrBlank()) {
            finish()
            return
        }
        val userAgent = intent.getStringExtra(EXTRA_UA).orEmpty()
        val sourceName = intent.getStringExtra(EXTRA_SOURCE_NAME).orEmpty()

        // Cookie 必须落盘，否则进程被杀后登录态丢失，用户每次都要重新登录
        CookieManager.getInstance().setAcceptCookie(true)
        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    val web = webView
                    if (web != null && web.canGoBack()) web.goBack() else finish()
                }
            },
        )

        setContent {
            AudioPlayerTheme {
                val page = MaterialTheme.colorScheme.mediaPage
                LaunchedEffect(page) {
                    window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(page.toArgb()))
                    val light = page.luminance() > 0.5f
                    WindowCompat.getInsetsController(window, window.decorView).apply {
                        isAppearanceLightStatusBars = light
                        isAppearanceLightNavigationBars = light
                    }
                }
                Surface(modifier = Modifier.fillMaxSize(), color = page) {
                    LoginPage(
                        sourceName = sourceName,
                        url = url,
                        userAgent = userAgent,
                        onClose = {
                            if (AliyunOAuthLogin.isLoginUrl(url)) {
                                webView?.url?.let(::returnOAuthCallback)
                                return@LoginPage
                            }
                            if (AliyunWebLogin.isLoginUrl(url)) {
                                val web = webView
                                if (web != null && AliyunWebLogin.canReadToken(url, web.url.orEmpty())) {
                                    readAliyunToken(web)
                                } else {
                                    // 还停在登录页/首页等非 /drive 页面：直接读令牌会静默失败，
                                    // 按钮看起来像没反应。改为导航到网盘页——已登录会立刻被
                                    // tokenReader 读到令牌自动返回；未登录则落在登录页继续登录。
                                    web?.loadUrl("https://www.alipan.com/drive")
                                }
                                return@LoginPage
                            }
                            CookieManager.getInstance().flush()
                            setResult(RESULT_OK)
                            finish()
                        },
                        onWebViewReady = {
                            webView = it
                            if (AliyunWebLogin.isLoginUrl(url)) it.post(tokenReader)
                        },
                    )
                }
            }
        }
    }

    @Composable
    private fun LoginPage(
        sourceName: String,
        url: String,
        userAgent: String,
        onClose: () -> Unit,
        onWebViewReady: (WebView) -> Unit,
    ) {
        val colors = MaterialTheme.colorScheme
        var loading by remember { mutableStateOf(true) }
        var pageError by remember { mutableStateOf<String?>(null) }
        var desktop by remember { mutableStateOf(userAgent == SourceHost.DESKTOP_UA) }
        // 首次 new WebView 要初始化系统 WebView 提供者，可能把主线程占住几百毫秒到几秒；
        // 放在首帧之后，用户先看到标题和「正在打开登录页」，而不是一段黑屏/白屏。
        var webViewReady by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) {
            withFrameNanos { }
            webViewReady = true
        }

        Column(modifier = Modifier.fillMaxSize().systemBarsPadding()) {
            AndroidView(
                modifier = Modifier.fillMaxWidth(),
                factory = { context ->
                    CloudLoginChrome(
                        context = context,
                        providerName = sourceName.ifBlank { "网盘登录" },
                        backLabel = "返回书源",
                        onBack = {
                            CookieManager.getInstance().flush()
                            finish()
                        },
                        onReload = {
                            pageError = null
                            webView?.reload()
                        },
                    ).apply {
                        layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                    }
                },
                update = { chrome ->
                    chrome.applyColors(colors)
                    chrome.status.text = pageError ?: when {
                        loading -> "正在加载官网登录页面…"
                        AliyunOAuthLogin.isLoginUrl(url) -> "完成阿里云盘授权后会自动返回书源。"
                        AliyunWebLogin.isLoginUrl(url) -> "完成网页登录后会自动获取凭证并返回。"
                        else -> "登录后，请在右上角更多选项中选择完成登录。"
                    }
                    chrome.loading.visibility = if (loading) View.VISIBLE else View.INVISIBLE
                    chrome.setExtraActions(
                        listOf(
                            "完成登录" to onClose,
                            (if (desktop) "切换手机版" else "切换电脑版") to {
                                desktop = !desktop
                                pageError = null
                                webView?.apply {
                                    settings.userAgentString = if (desktop) SourceHost.DESKTOP_UA else WebSettings.getDefaultUserAgent(context)
                                    loadUrl(url)
                                }
                            },
                        ),
                    )
                },
            )

            if (webViewReady) {
                LoginWebView(
                    url = url,
                    userAgent = userAgent,
                    onWebViewReady = onWebViewReady,
                    onLoadingChange = { loading = it },
                    onError = { pageError = it },
                )
            } else {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("正在打开登录页…", style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    @Composable
    private fun LoginWebView(
        url: String,
        userAgent: String,
        onWebViewReady: (WebView) -> Unit,
        onLoadingChange: (Boolean) -> Unit,
        onError: (String?) -> Unit,
    ) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { context ->
                val web = WebView(context).apply {
                    layoutParams = FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        FrameLayout.LayoutParams.MATCH_PARENT,
                    )
                    settings.javaScriptEnabled = true
                    settings.javaScriptCanOpenWindowsAutomatically = true
                    settings.domStorageEnabled = true
                    settings.useWideViewPort = true
                    settings.loadWithOverviewMode = true
                    settings.allowFileAccess = false
                    settings.allowContentAccess = false
                    settings.databaseEnabled = true
                    settings.mediaPlaybackRequiresUserGesture = false
                    // 部分网盘登录页要 PC 版 UA，源通过 isLoginDesktop() 指定
                    if (userAgent.isNotBlank()) {
                        settings.userAgentString = userAgent
                    }
                    // 网盘登录页常混用 http 资源（如中移动认证 SDK），必须完全放开，
                    // 否则脚本加载失败会直接白屏。取值与原生网盘浏览器一致。
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                        settings.mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
                    }
                    webChromeClient = object : WebChromeClient() {
                        override fun onConsoleMessage(msg: ConsoleMessage): Boolean {
                            if (!AliyunWebLogin.isLoginUrl(url) && !AliyunOAuthLogin.isLoginUrl(url)) Log.i(LOG_TAG, "console[${msg.messageLevel()}] ${msg.message()} @${msg.lineNumber()}")
                            return true
                        }
                    }
                    webViewClient = object : WebViewClient() {
                        override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
                            returnOAuthCallback(url.orEmpty())
                        }

                        override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? {
                            request ?: return null
                            val uri = request.url
                            if (AliyunWebLogin.isLoginUrl(url) && uri.scheme == "https" && uri.host in setOf("api.aliyundrive.com", "user.aliyundrive.com")) {
                                val headers = request.requestHeaders.mapKeys { it.key.lowercase() }
                                if (!headers["authorization"].isNullOrBlank()) requestHeaders.set(headers.filterKeys { it in setOf("authorization", "x-device-id", "x-signature") })
                            }
                            return null
                        }

                        override fun onPageStarted(view: WebView?, u: String?, favicon: Bitmap?) {
                            if (returnOAuthCallback(u.orEmpty())) return
                            if (!AliyunWebLogin.isLoginUrl(url) && !AliyunOAuthLogin.isLoginUrl(url)) Log.i(LOG_TAG, "pageStarted $u")
                            onLoadingChange(true)
                            onError(null)
                        }

                        override fun onPageFinished(view: WebView?, u: String?) {
                            if (returnOAuthCallback(u.orEmpty())) return
                            if (!AliyunWebLogin.isLoginUrl(url) && !AliyunOAuthLogin.isLoginUrl(url)) Log.i(LOG_TAG, "pageFinished $u")
                            onLoadingChange(false)
                            // 登录完成后立刻落盘，不等进程被杀
                            CookieManager.getInstance().flush()
                            if (view != null && AliyunWebLogin.isLoginUrl(url)) readAliyunToken(view)
                        }

                        override fun onReceivedError(
                            view: WebView?,
                            request: WebResourceRequest?,
                            error: WebResourceError?,
                        ) {
                            if (AliyunOAuthLogin.isLoginUrl(url)) {
                                Log.w(LOG_TAG, "授权页面加载失败 code=${error?.errorCode}")
                            } else {
                                Log.w(LOG_TAG, "加载失败 ${request?.url} code=${error?.errorCode} ${error?.description}")
                            }
                            if (request?.isForMainFrame == true) {
                                onLoadingChange(false)
                                onError("网页加载失败：${error?.description ?: "网络不可用"}，可重新加载或切换网页版本")
                            }
                        }

                        override fun onReceivedHttpError(view: WebView?, request: WebResourceRequest?, response: WebResourceResponse?) {
                            if (request?.isForMainFrame == true) {
                                onLoadingChange(false)
                                onError("登录网站返回 HTTP ${response?.statusCode}，请稍后重新加载")
                            }
                        }

                        override fun shouldOverrideUrlLoading(
                            view: WebView?,
                            request: WebResourceRequest?,
                        ): Boolean {
                            val target = request?.url?.toString().orEmpty()
                            if (request?.isForMainFrame == true && returnOAuthCallback(target)) return true
                            // 拦截 mcloud:// / intent:// 等外部 scheme：网盘登录常跳自家App，
                            // 放行会让 WebView 直接白屏（页面被交给外部应用处理）。
                            if (target.isNotBlank() && !target.startsWith("http://") && !target.startsWith("https://")) {
                                if (!AliyunOAuthLogin.isLoginUrl(url)) Log.w(LOG_TAG, "拦截外部 scheme: $target")
                                return true
                            }
                            // http/https 正常加载，跳转第三方授权域时刷新 Cookie
                            CookieManager.getInstance().flush()
                            return false
                        }

                        @Suppress("DEPRECATION")
                        override fun shouldOverrideUrlLoading(view: WebView?, url: String?): Boolean {
                            val target = url.orEmpty()
                            if (returnOAuthCallback(target)) return true
                            if (target.isNotBlank() && !target.startsWith("http://") && !target.startsWith("https://")) {
                                if (!AliyunOAuthLogin.isLoginUrl(intent.getStringExtra(EXTRA_URL).orEmpty())) Log.w(LOG_TAG, "拦截外部 scheme(deprecated): $target")
                                return true
                            }
                            CookieManager.getInstance().flush()
                            return false
                        }
                    }
                }
                CookieManager.getInstance().setAcceptThirdPartyCookies(web, true)
                onWebViewReady(web)
                web.loadUrl(url)
                web
            },
        )
    }

    override fun onDestroy() {
        CookieManager.getInstance().flush()
        webView?.let { web ->
            web.removeCallbacks(tokenReader)
            web.stopLoading()
            (web.parent as? ViewGroup)?.removeView(web)
            web.destroy()
        }
        webView = null
        super.onDestroy()
    }
}

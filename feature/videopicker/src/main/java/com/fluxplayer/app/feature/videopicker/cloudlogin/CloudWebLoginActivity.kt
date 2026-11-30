package com.fluxplayer.app.feature.videopicker.cloudlogin

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.webkit.*
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import com.fluxplayer.app.core.data.guangya.GuangyaProtocol
import com.fluxplayer.app.core.data.persondrive.DriveLoginPolicy
import com.fluxplayer.app.core.data.persondrive.Pan115Protocol
import com.fluxplayer.app.core.data.repository.PreferencesRepository
import com.fluxplayer.app.core.model.ApplicationPreferences
import com.fluxplayer.app.core.ui.components.CloudLoginChrome
import com.fluxplayer.app.core.ui.theme.mediaPage
import com.fluxplayer.app.core.ui.theme.resolveMediaColorScheme
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.util.concurrent.atomic.AtomicInteger

@EntryPoint
@InstallIn(SingletonComponent::class)
interface CloudLoginPreferences {
    fun preferencesRepository(): PreferencesRepository
}

/** 网页独占原生窗口，避免被 Compose 的动画、背景采样和重组反复录制或释放。 */
class CloudWebLoginActivity : ComponentActivity() {
    companion object {
        internal const val PROVIDER = "cloud_login_provider"
        internal const val ACCOUNT = "cloud_login_account"
        internal const val REQUEST = "cloud_login_request"
        internal const val RESTORE = "cloud_login_restore"
        internal const val CREDENTIALS = "cloud_login_credentials"
    }
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var provider: String
    private lateinit var body: LinearLayout
    private lateinit var status: TextView
    private lateinit var loading: View
    private var web: WebView? = null
    private var completed = false
    private var resumed = false
    private var pageReady = false

    // 阿里网页自身的接口请求会带设备会话头，登录成功时与 token 一起交给业务层。
    @Volatile
    private var aliyunDeviceId: String? = null

    @Volatile
    private var aliyunSignature: String? = null

    @Volatile
    private var aliyunAuthorization: String? = null

    private var aliyunTokenSeenAt = 0L
    private val poll = object : Runnable {
        override fun run() {
            if (completed || !resumed) return
            capture()
            handler.postDelayed(this, 1500)
        }
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        provider = intent.getStringExtra(PROVIDER).orEmpty()
        if (provider !in CloudLoginPages.providers) { finish(); return }
        setResult(Activity.RESULT_CANCELED, resultIntent())
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.setWindowAnimations(0)
        val chrome = CloudLoginChrome(
            context = this,
            providerName = CloudLoginPages.name(provider),
            onBack = ::cancelLogin,
            onReload = {
                if (web == null) createWebView(false) else web?.loadUrl(CloudLoginPages.login(provider, false))
            },
        )
        body = chrome
        status = chrome.status
        loading = chrome.loading
        setContentView(body)
        ViewCompat.setOnApplyWindowInsetsListener(body) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            val keyboard = insets.getInsets(WindowInsetsCompat.Type.ime())
            view.setPadding(bars.left, bars.top, bars.right, maxOf(bars.bottom, keyboard.bottom))
            insets
        }
        fun applyAppearance(colors: ColorScheme) {
            chrome.applyColors(colors)
            val page = colors.mediaPage
            window.setBackgroundDrawable(ColorDrawable(page.toArgb()))
            val light = page.luminance() > 0.5f
            WindowCompat.getInsetsController(window, body).apply {
                isAppearanceLightStatusBars = light
                isAppearanceLightNavigationBars = light
            }
        }
        applyAppearance(resolveMediaColorScheme(this, ApplicationPreferences()))
        val preferences = runCatching { EntryPointAccessors.fromApplication(applicationContext, CloudLoginPreferences::class.java).preferencesRepository() }.getOrNull()
        if (preferences != null) {
            lifecycleScope.launch {
                preferences.applicationPreferences.collect { applyAppearance(resolveMediaColorScheme(this@CloudWebLoginActivity, it)) }
            }
        }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() { cancelLogin() }
        })
        createWebView(true)
    }
    private fun resultIntent(): Intent = Intent().putExtra(PROVIDER, intent.getStringExtra(PROVIDER))
        .putExtra(ACCOUNT, intent.getStringExtra(ACCOUNT)).putExtra(REQUEST, intent.getStringExtra(REQUEST))
    private fun cancelLogin() {
        if (completed) return
        completed = true
        handler.removeCallbacks(poll)
        setResult(Activity.RESULT_CANCELED, resultIntent())
        finish()
    }
    private fun accept(raw: String) {
        if (completed || !resumed || isFinishing || isDestroyed) return
        completed = true
        handler.removeCallbacks(poll)
        setResult(Activity.RESULT_OK, resultIntent().putExtra(CREDENTIALS, raw))
        finish()
    }
    @SuppressLint("SetJavaScriptEnabled")
    private fun createWebView(initial: Boolean) {
        if (completed) return
        val view = try { WebView(this) } catch (error: RuntimeException) {
            loading.visibility = View.INVISIBLE
            status.text = "无法启动系统网页登录组件，可以返回浏览后重试。"
            return
        }
        web = view
        pageReady = false
        loading.visibility = View.VISIBLE
        view.visibility = View.INVISIBLE
        view.setBackgroundColor(Color.WHITE)
        view.settings.apply {
            javaScriptEnabled = true; domStorageEnabled = true
            userAgentString = Pan115Protocol.USER_AGENT
            useWideViewPort = true; loadWithOverviewMode = true
            setSupportZoom(true); builtInZoomControls = true; displayZoomControls = false
            allowFileAccess = false; allowContentAccess = false
            setSupportMultipleWindows(false)
            if (provider == "yun139") {
                userAgentString = "Mozilla/5.0 (Linux; Android 14; 24031PN0DC) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.6649.40 Mobile Safari/537.36"
                mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
                mediaPlaybackRequiresUserGesture = false
            }
        }
        view.webChromeClient = WebChromeClient()
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(view, true)
        view.setOnKeyListener { _, code, event ->
            if (code != KeyEvent.KEYCODE_BACK) false else {
                if (event.action == KeyEvent.ACTION_UP && !event.isCanceled) cancelLogin()
                true
            }
        }
        view.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                if (!request.isForMainFrame) return false
                // 允许原登录流程进入第三方认证页，凭据仍仅在对应网盘的受信任域名读取。
                return !CloudLoginPages.allowsNavigation(provider, request.url.toString())
            }
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                if (provider == "alipan") captureAliyunDeviceHeaders(request)
                if (provider == "xunlei" && request.isForMainFrame && request.url.toString() == CloudLoginPages.PREPARE) {
                    return WebResourceResponse("text/html", "UTF-8", ByteArrayInputStream(CloudLoginPages.bootstrap("Xqp0kJBXWhwaTpB6", CloudLoginPages.login(provider, false)).toByteArray(Charsets.UTF_8)))
                }
                return null
            }
            override fun onPageStarted(view: WebView, url: String, favicon: android.graphics.Bitmap?) {
                if (web !== view || completed) return
                pageReady = false
                loading.visibility = View.VISIBLE
                status.text = "正在加载官网登录页面…"
            }
            override fun onPageCommitVisible(view: WebView, url: String) { showPage(view, url) }
            override fun onPageFinished(view: WebView, url: String) { showPage(view, url) }
            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                if (web === view && request.isForMainFrame && !completed) {
                    view.visibility = View.VISIBLE
                    loading.visibility = View.INVISIBLE
                    status.text = "官网登录页面加载失败，可以重新加载或返回浏览。"
                }
            }
            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                // 接管 Chromium 渲染进程退出，不让 WebView 默认行为结束整个应用。
                if (web === view) {
                    releaseWebView()
                    if (!completed && !isFinishing) {
                        loading.visibility = View.INVISIBLE
                        status.text = "登录网页渲染已中断，请重新加载登录页。"
                    }
                }
                return true
            }
        }
        body.addView(view, LinearLayout.LayoutParams(-1, 0, 1f))
        val restore = provider == "alipan" && intent.getBooleanExtra(RESTORE, false)
        if (!initial || restore) view.loadUrl(CloudLoginPages.login(provider, restore)) else prepare(view)
    }
    private fun showPage(view: WebView, url: String) {
        if (web !== view || completed || CloudLoginPages.isBootstrap(url)) return
        view.visibility = View.VISIBLE
        loading.visibility = View.INVISIBLE
        status.text = "请在官网页面完成登录，成功后自动返回。"
        pageReady = CloudLoginPages.trusted(provider, url)
    }
    private fun prepare(view: WebView) {
        clearCookies {
            if (web !== view || completed) return@clearCookies
            when (provider) {
                "xunlei" -> view.loadDataWithBaseURL("https://i.xunlei.com/fluxplayer-login-bootstrap",
                    CloudLoginPages.bootstrap("XW5SkOhLDjnOZP7J", CloudLoginPages.PREPARE), "text/html", "UTF-8", null)
                "guangya" -> view.loadDataWithBaseURL("${GuangyaProtocol.WEB}/fluxplayer-login-bootstrap",
                    CloudLoginPages.bootstrap(GuangyaProtocol.CLIENT_ID, CloudLoginPages.login(provider, false)), "text/html", "UTF-8", null)
                else -> view.loadUrl(CloudLoginPages.login(provider, false))
            }
        }
    }
    private fun clearCookies(done: () -> Unit) {
        val manager = CookieManager.getInstance()
        val tasks = if (provider in setOf("pan115", "xunlei")) DriveLoginPolicy.cookieCleanup(provider) { manager.getCookie(it).orEmpty() } else {
            val domains = CloudLoginCookies.domains(provider)
            domains.flatMap { domain -> manager.getCookie("https://$domain/").orEmpty().split(';').mapNotNull { pair ->
                pair.substringBefore('=').trim().takeIf(String::isNotEmpty)
            }.flatMap { key -> listOf(
                "https://$domain/" to "$key=; Max-Age=0; Path=/",
                "https://$domain/" to "$key=; Max-Age=0; Path=/; Domain=.$domain",
            ) } }
        }
        if (tasks.isEmpty()) { done(); return }
        val count = AtomicInteger(tasks.size)
        tasks.forEach { (url, value) -> manager.setCookie(url, value) { if (count.decrementAndGet() == 0) done() } }
    }
    private fun capture() {
        val view = web ?: return
        val url = view.url.orEmpty()
        if (!pageReady || !CloudLoginPages.trusted(provider, url)) return
        if (provider in setOf("quark", "uc")) {
            val manager = CookieManager.getInstance()
            CloudLoginCookies.quarkCredentials(CloudLoginCookies.domains(provider).map {
                manager.getCookie("https://$it/").orEmpty()
            })?.let(::accept)
            return
        }
        if (provider == "yun139") {
            val cookie = CookieManager.getInstance().getCookie("https://yun.139.com").orEmpty()
            CloudLoginCookies.yun139Credentials(cookie)?.let { (authorization, userDomainId) ->
                accept(JSONObject().put("authorization", authorization).put("userDomainId", userDomainId).toString())
            }
            return
        }
        if (provider == "pan115") {
            val manager = CookieManager.getInstance()
            val cookie = listOf("https://115.com", "https://webapi.115.com", "https://my.115.com").flatMap {
                Pan115Protocol.cookiePairs(manager.getCookie(it).orEmpty()).entries
            }.associate { it.key to it.value }.entries.joinToString("; ") { "${it.key}=${it.value}" }
            if (Pan115Protocol.validCookie(cookie)) accept(cookie)
        } else {
            if (provider == "xunlei" && Uri.parse(url).host != "pan.xunlei.com") return
            view.evaluateJavascript(CloudLoginPages.capture(provider)) { encoded ->
                runCatching {
                    if (web !== view || completed || !resumed || !CloudLoginPages.trusted(provider, view.url.orEmpty())) return@runCatching
                    var raw = JSONArray("[$encoded]").optString(0)
                    if (provider == "guangya") {
                        val envelope = JSONObject(raw)
                        if (!CloudLoginPages.trusted(provider, envelope.optString("origin"))) return@runCatching
                        raw = envelope.getString("credentials")
                    }
                    val data = GuangyaProtocol.credentials(raw)
                    val access = GuangyaProtocol.first(data, "access_token", "accessToken")
                    val refresh = GuangyaProtocol.first(data, "refresh_token", "refreshToken")
                    if (provider == "guangya" && (access.isBlank() || refresh.isBlank())) return@runCatching
                    if (provider == "alipan" && access.isBlank()) return@runCatching
                    if (provider == "alipan" && aliyunSignature == null) {
                        // token 先于接口请求出现时，最多再等 3 秒让网页把设备头带出来
                        if (aliyunTokenSeenAt == 0L) aliyunTokenSeenAt = System.currentTimeMillis()
                        if (System.currentTimeMillis() - aliyunTokenSeenAt < 3000) return@runCatching
                    }
                    if (access.isNotBlank() || refresh.isNotBlank()) accept(if (provider == "alipan") withAliyunDeviceHeaders(raw) else raw)
                }
            }
        }
    }

    /** 网页自身请求头才是与 token 配套的设备会话，这里按接口域名收集。 */
    private fun captureAliyunDeviceHeaders(request: WebResourceRequest) {
        val host = request.url.host.orEmpty()
        if (host != "api.aliyundrive.com" && host != "user.aliyundrive.com" &&
            host != "api.alipan.com" && host != "user.alipan.com"
        ) {
            return
        }
        val headers = request.requestHeaders ?: return
        headers["x-device-id"]?.takeIf { it.isNotBlank() }?.let { aliyunDeviceId = it }
        headers["x-signature"]?.takeIf { it.isNotBlank() }?.let { aliyunSignature = it }
        headers["authorization"]?.takeIf { it.isNotBlank() }?.let { aliyunAuthorization = it }
    }

    /** 只在设备头与本次 token 属于同一登录会话时合并，避免切换账号时串用。 */
    private fun withAliyunDeviceHeaders(raw: String): String {
        val deviceId = aliyunDeviceId ?: return raw
        val signature = aliyunSignature ?: return raw
        return runCatching {
            val token = JSONObject(raw)
            val access = token.optString("access_token", "")
            if (access.isBlank()) return@runCatching raw
            val authorization = aliyunAuthorization
            if (!authorization.isNullOrBlank() && authorization != "Bearer $access") return@runCatching raw
            token.put("device_id", deviceId).put("x_signature", signature).toString()
        }.getOrDefault(raw)
    }
    override fun onResume() { super.onResume(); resumed = true; handler.removeCallbacks(poll); handler.post(poll) }
    override fun onPause() { resumed = false; handler.removeCallbacks(poll); super.onPause() }
    private fun releaseWebView() {
        val view = web ?: return
        web = null; pageReady = false
        (view.parent as? ViewGroup)?.removeView(view)
        view.setOnKeyListener(null)
        runCatching { view.stopLoading() }
        runCatching { view.destroy() }
    }
    override fun onDestroy() { handler.removeCallbacksAndMessages(null); releaseWebView(); super.onDestroy() }
}

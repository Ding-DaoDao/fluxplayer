package com.fluxplayer.app.feature.videopicker.pan123

import android.annotation.SuppressLint
import android.graphics.Color as AndroidColor
import android.os.Handler
import android.os.Looper
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import com.fluxplayer.app.core.ui.components.MediaAlertDialog as AlertDialog
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.fluxplayer.app.core.data.pan123.Pan123ApiException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject

private const val PAN123_CAPTCHA_URL = "https://yun.123pan.cn/captcha.html"
private const val PAN123_CAPTCHA_ASSET = "pan123_captcha.html"

/**
 * 网易易盾滑块宿主（用于重置密码获取验证码，与 123Pan-Android CaptchaDialog 一致）。
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun Pan123NeteaseCaptchaDialog(
    onValidate: (String) -> Unit,
    onError: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    var loading by remember { mutableStateOf(true) }
    var finished by remember { mutableStateOf(false) }

    BackHandler { onDismiss() }

    val bridge = remember {
        object {
            @JavascriptInterface
            fun postMessage(message: String) {
                val parsed = runCatching { JSONObject(message) }.getOrNull() ?: return
                val type = parsed.optString("type")
                val validate = parsed.optString("validate")
                val text = parsed.optString("message")
                Handler(Looper.getMainLooper()).post {
                    when (type) {
                        "show" -> loading = false
                        "netease" -> {
                            if (validate.isNotEmpty() && !finished) {
                                finished = true
                                onValidate(validate)
                            }
                        }
                        "error" -> {
                            if (!finished) {
                                finished = true
                                onError(text.ifEmpty { "滑块验证未通过，请重试" })
                            }
                        }
                    }
                }
            }
        }
    }

    val webView = remember {
        WebView(context).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
            setBackgroundColor(AndroidColor.TRANSPARENT)
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.mediaPlaybackRequiresUserGesture = false
            settings.mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
            addJavascriptInterface(bridge, "123App")
            webViewClient = object : WebViewClient() {
                override fun shouldInterceptRequest(
                    view: WebView?,
                    request: WebResourceRequest?,
                ): WebResourceResponse? {
                    if (request?.url?.toString() == PAN123_CAPTCHA_URL) {
                        val stream = runCatching { context.assets.open(PAN123_CAPTCHA_ASSET) }.getOrNull()
                            ?: return super.shouldInterceptRequest(view, request)
                        return WebResourceResponse(
                            "text/html",
                            "utf-8",
                            200,
                            "OK",
                            mapOf("Access-Control-Allow-Origin" to "*"),
                            stream,
                        )
                    }
                    return super.shouldInterceptRequest(view, request)
                }

                override fun onPageFinished(view: WebView?, url: String?) {
                    super.onPageFinished(view, url)
                    view?.postDelayed({
                        view.evaluateJavascript("window.__startNeteaseCaptcha()", null)
                    }, 250)
                }
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            runCatching {
                webView.stopLoading()
                webView.removeJavascriptInterface("123App")
                webView.destroy()
            }
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        Box(Modifier.fillMaxSize().background(Color.Transparent)) {
            AndroidView(
                factory = { webView },
                modifier = Modifier.fillMaxSize(),
            )
            if (loading) {
                Box(
                    Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.4f)),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator(Modifier.size(36.dp), strokeWidth = 3.dp)
                }
            }
        }
    }

    LaunchedEffect(Unit) {
        webView.loadUrl(PAN123_CAPTCHA_URL)
    }
}

/**
 * 阿里云无痕/滑块安全验证 + 短信验证码弹窗（用于登录风控 operation=15、彻底删除 operation=11、踢设备 operation=6）。
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun Pan123SmsVerifyDialog(
    title: String,
    passport: String,
    onSendSms: suspend (captchaParam: String) -> Unit,
    onVerifyAndSubmit: suspend (vCode: String) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var vCode by remember { mutableStateOf("") }
    var countdown by remember { mutableIntStateOf(0) }
    var sending by remember { mutableStateOf(false) }
    var submitting by remember { mutableStateOf(false) }
    var showCaptchaBox by remember { mutableStateOf(false) }
    var errorText by remember { mutableStateOf<String?>(null) }
    var infoText by remember { mutableStateOf<String?>(null) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var pageReady by remember { mutableStateOf(false) }

    LaunchedEffect(countdown) {
        if (countdown > 0) {
            delay(1000)
            countdown -= 1
        }
    }

    val bridge = remember {
        object {
            @JavascriptInterface
            fun postMessage(message: String) {
                val parsed = runCatching { JSONObject(message) }.getOrNull() ?: return
                val type = parsed.optString("type")
                Handler(Looper.getMainLooper()).post {
                    when (type) {
                        "captcha" -> {
                            val param = parsed.optString("param")
                            val key = parsed.optString("key")
                            scope.launch {
                                sending = true
                                errorText = null
                                try {
                                    onSendSms(param)
                                    webViewRef?.evaluateJavascript(
                                        "window.__resolveSms(${JSONObject.quote(key)}, true)",
                                        null,
                                    )
                                    showCaptchaBox = false
                                    countdown = 60
                                    infoText = "验证码已发送至 $passport"
                                } catch (e: Exception) {
                                    val needsSlider = e is Pan123ApiException && e.code == 11003
                                    webViewRef?.evaluateJavascript(
                                        "window.__resolveSms(${JSONObject.quote(key)}, false)",
                                        null,
                                    )
                                    if (needsSlider) {
                                        showCaptchaBox = true
                                        infoText = "请完成下方滑块验证"
                                    } else {
                                        showCaptchaBox = false
                                        errorText = e.message ?: "发送验证码失败"
                                    }
                                } finally {
                                    sending = false
                                }
                            }
                        }
                        "error" -> {
                            sending = false
                            showCaptchaBox = false
                            errorText = parsed.optString("message").ifBlank { "安全验证失败，请重试" }
                        }
                    }
                }
            }
        }
    }

    val webView = remember {
        WebView(context).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
            setBackgroundColor(AndroidColor.TRANSPARENT)
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
            addJavascriptInterface(bridge, "123App")
            webViewClient = object : WebViewClient() {
                override fun shouldInterceptRequest(
                    view: WebView?,
                    request: WebResourceRequest?,
                ): WebResourceResponse? {
                    if (request?.url?.toString() == PAN123_CAPTCHA_URL) {
                        val stream = runCatching { context.assets.open(PAN123_CAPTCHA_ASSET) }.getOrNull()
                            ?: return super.shouldInterceptRequest(view, request)
                        return WebResourceResponse(
                            "text/html",
                            "utf-8",
                            200,
                            "OK",
                            mapOf("Access-Control-Allow-Origin" to "*"),
                            stream,
                        )
                    }
                    return super.shouldInterceptRequest(view, request)
                }

                override fun onPageFinished(view: WebView?, url: String?) {
                    super.onPageFinished(view, url)
                    pageReady = true
                }
            }
            loadUrl(PAN123_CAPTCHA_URL)
        }.also { webViewRef = it }
    }

    DisposableEffect(Unit) {
        onDispose {
            runCatching {
                webView.stopLoading()
                webView.removeJavascriptInterface("123App")
                webView.destroy()
            }
        }
    }

    AlertDialog(
        onDismissRequest = { if (!submitting) onDismiss() },
        title = { Text(title) },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    if (passport.contains('@')) {
                        "邮箱账号暂不支持短信安全验证，请先在官方客户端完成验证或改用 Token 登录"
                    } else {
                        "验证账号：$passport"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (passport.contains('@')) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedTextField(
                        value = vCode,
                        onValueChange = { vCode = it.filter(Char::isDigit).take(8) },
                        modifier = Modifier.weight(1f),
                        label = { Text("短信验证码") },
                        singleLine = true,
                        enabled = !submitting,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    )
                    OutlinedButton(
                        onClick = {
                            if (!pageReady) {
                                errorText = "验证组件加载中，请稍候"
                                return@OutlinedButton
                            }
                            errorText = null
                            sending = true
                            showCaptchaBox = true
                            webView.evaluateJavascript("window.__startCaptcha()", null)
                        },
                        enabled = !sending && !submitting && countdown == 0 && !passport.contains('@'),
                    ) {
                        Text(
                            when {
                                sending -> "验证中"
                                countdown > 0 -> "${countdown}s"
                                else -> "获取验证码"
                            },
                        )
                    }
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(if (showCaptchaBox) 240.dp else 1.dp),
                ) {
                    AndroidView(factory = { webView }, modifier = Modifier.fillMaxSize())
                }

                if (infoText != null) {
                    Text(
                        infoText!!,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                if (errorText != null) {
                    Text(
                        errorText!!,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !submitting) {
                Text("取消")
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    scope.launch {
                        submitting = true
                        errorText = null
                        try {
                            onVerifyAndSubmit(vCode.trim())
                        } catch (e: Exception) {
                            errorText = e.message ?: "验证失败，请重试"
                        } finally {
                            submitting = false
                        }
                    }
                },
                enabled = !submitting && vCode.trim().length >= 4 && !passport.contains('@'),
            ) {
                Text(if (submitting) "提交中..." else "确认")
            }
        },
    )
}

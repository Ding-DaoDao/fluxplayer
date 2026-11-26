package com.fluxplayer.app.feature.videopicker.cloudlogin

import android.app.Activity
import android.content.Context
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.fluxplayer.app.core.common.CloudAccountIdentity
import com.fluxplayer.app.core.data.cloud.CloudAccountStore
import com.fluxplayer.app.feature.videopicker.composables.CloudLoginNavigation
import java.util.UUID

/** 放在网盘内容层而非登录分支内，校验失败时不会再次自动打开网页形成循环。 */
@Stable
class CloudLoginLaunchState { internal var autoOpened by mutableStateOf(false) }

@Composable
fun rememberCloudLoginLaunchState(provider: String): CloudLoginLaunchState {
    val revisions by CloudAccountStore.revisions.collectAsStateWithLifecycle()
    val account = CloudAccountIdentity.active(provider)
    return remember(provider, account, revisions[provider]) { CloudLoginLaunchState() }
}

internal data class CloudLoginRequest(val provider: String, val account: String, val request: String, val restore: Boolean)
internal data class CloudLoginResult(val successful: Boolean, val provider: String?, val account: String?, val request: String?, val credentials: String?)
internal class CloudLoginContract : ActivityResultContract<CloudLoginRequest, CloudLoginResult>() {
    override fun createIntent(context: Context, input: CloudLoginRequest): Intent = Intent(context, CloudWebLoginActivity::class.java)
        .putExtra(CloudWebLoginActivity.PROVIDER, input.provider).putExtra(CloudWebLoginActivity.ACCOUNT, input.account)
        .putExtra(CloudWebLoginActivity.REQUEST, input.request).putExtra(CloudWebLoginActivity.RESTORE, input.restore)
    override fun parseResult(resultCode: Int, intent: Intent?): CloudLoginResult = CloudLoginResult(
        resultCode == Activity.RESULT_OK, intent?.getStringExtra(CloudWebLoginActivity.PROVIDER),
        intent?.getStringExtra(CloudWebLoginActivity.ACCOUNT), intent?.getStringExtra(CloudWebLoginActivity.REQUEST),
        intent?.getStringExtra(CloudWebLoginActivity.CREDENTIALS),
    )
}

/** Compose 中只保留启动入口，不再把 WebView 放进淡入淡出、背景采样或页面销毁流程。 */
@Composable
fun CloudWebLoginLauncher(
    provider: String,
    launchState: CloudLoginLaunchState,
    busy: Boolean = false,
    error: String? = null,
    restore: Boolean = false,
    onBackToBrowse: (() -> Unit)?,
    onCredentials: (String) -> Boolean,
    modifier: Modifier = Modifier,
) {
    var pendingRequest by rememberSaveable(provider) { mutableStateOf<String?>(null) }
    var pendingAccount by rememberSaveable(provider) { mutableStateOf<String?>(null) }
    val currentBack by rememberUpdatedState(onBackToBrowse)
    val currentCredentials by rememberUpdatedState(onCredentials)
    val launcher = rememberLauncherForActivityResult(CloudLoginContract()) { result ->
        val expected = pendingRequest
        val account = pendingAccount
        pendingRequest = null; pendingAccount = null
        when (loginResultDisposition(result, provider, CloudAccountIdentity.active(provider), account, expected)) {
            LoginResultDisposition.Accept -> currentCredentials(checkNotNull(result.credentials))
            LoginResultDisposition.Cancel -> currentBack?.invoke()
            LoginResultDisposition.Ignore -> Unit
        }
    }
    fun openPage() {
        if (pendingRequest != null || busy) return
        val request = UUID.randomUUID().toString()
        val account = CloudAccountIdentity.active(provider)
        pendingRequest = request; pendingAccount = account
        launcher.launch(CloudLoginRequest(provider, account, request, restore))
    }
    LaunchedEffect(launchState, busy) {
        if (!launchState.autoOpened && !busy) {
            launchState.autoOpened = true
            openPage()
        }
    }
    Column(modifier.fillMaxSize()) {
        CloudLoginNavigation(CloudLoginPages.name(provider) + "登录", onBackToBrowse)
        Text(error ?: if (busy) "正在验证登录信息…" else "请在官网页面完成登录，取消后返回浏览首页。", Modifier.padding(16.dp))
        TextButton(onClick = { openPage() }, enabled = !busy && pendingRequest == null) { Text("打开官网登录页") }
    }
}

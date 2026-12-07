package com.fluxplayer.app.feature.videopicker.pan123

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.FileProvider
import com.fluxplayer.app.core.data.pan123.Pan123FastlinkHelper
import com.fluxplayer.app.core.data.pan123.Pan123FastlinkResult
import com.fluxplayer.app.core.data.pan123.Pan123ShareFileItem
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.fluxplayer.app.core.data.pan123.Pan123ApiClient
import com.fluxplayer.app.core.data.pan123.Pan123ApiException
import com.fluxplayer.app.core.data.pan123.Pan123ArchiveListResult
import com.fluxplayer.app.core.data.pan123.Pan123ArchivePasswordRequired
import com.fluxplayer.app.core.data.pan123.Pan123DeviceListResult
import com.fluxplayer.app.core.data.pan123.Pan123FileItem
import com.fluxplayer.app.core.data.pan123.Pan123FolderStats
import com.fluxplayer.app.core.data.pan123.Pan123IdentifyProfile
import com.fluxplayer.app.core.data.pan123.Pan123ModifyPassportGate
import com.fluxplayer.app.core.data.pan123.Pan123OfflineTask
import com.fluxplayer.app.core.data.pan123.Pan123ShareRecord
import com.fluxplayer.app.core.data.pan123.Pan123UserInfo
import com.fluxplayer.app.core.data.pan123.Pan123WebdavList
import com.fluxplayer.app.core.ui.components.MediaAlertDialog as AlertDialog
import com.fluxplayer.app.core.ui.components.MediaLoadingIndicator
import com.fluxplayer.app.feature.videopicker.composables.formatFileSize
import kotlinx.coroutines.launch

private fun copyToClipboard(context: Context, label: String, text: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    clipboard.setPrimaryClip(ClipData.newPlainText(label, text))
}

// region ==================== 1. 账号信息与安全（含易盾滑块改密 / 邮箱 / 换绑手机 / 设备管理） ====================

@Composable
fun Pan123AccountSecurityDialog(
    apiClient: Pan123ApiClient,
    userInfo: Pan123UserInfo?,
    savedPassport: String,
    onRefreshUserInfo: () -> Unit,
    onMessage: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var subPage by remember { mutableStateOf("overview") } // overview / nickname / password / email / phone / devices
    var showNeteaseCaptcha by remember { mutableStateOf(false) }
    var verifyKickKey by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var statusMsg by remember { mutableStateOf<String?>(null) }

    val avatarPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            busy = true
            statusMsg = null
            val bytes = withContext(Dispatchers.IO) {
                runCatching { context.contentResolver.openInputStream(uri)?.use { it.readBytes() } }.getOrNull()
            }
            if (bytes == null || bytes.isEmpty()) {
                statusMsg = "读取图片失败"
            } else {
                val mime = context.contentResolver.getType(uri) ?: "image/jpeg"
                val ext = if (mime.contains("png")) "png" else "jpg"
                apiClient.uploadAvatar(bytes, "avatar.$ext", mime).fold(
                    onSuccess = {
                        onRefreshUserInfo()
                        onMessage("头像已更新")
                    },
                    onFailure = { statusMsg = it.message },
                )
            }
            busy = false
        }
    }

    // 改昵称
    var nicknameInput by remember(userInfo?.nickname) { mutableStateOf(userInfo?.nickname.orEmpty()) }
    // 重置密码
    var pwdVCode by remember { mutableStateOf("") }
    var newPwd by remember { mutableStateOf("") }
    // 邮箱
    var mailInput by remember(userInfo?.mail) { mutableStateOf(userInfo?.mail.orEmpty()) }
    var mailCode by remember { mutableStateOf("") }
    // 换绑手机
    var gate by remember { mutableStateOf<Pan123ModifyPassportGate?>(null) }
    var identify by remember { mutableStateOf<Pan123IdentifyProfile?>(null) }
    var newPhone by remember { mutableStateOf("") }
    var certName by remember { mutableStateOf("") }
    var certNo by remember { mutableStateOf("") }
    // 设备列表
    var deviceList by remember { mutableStateOf<Pan123DeviceListResult?>(null) }

    val passport = userInfo?.passport?.takeIf { it.isNotBlank() } ?: savedPassport

    LaunchedEffect(subPage) {
        statusMsg = null
        if (subPage == "devices") {
            busy = true
            apiClient.listDevices().fold(
                onSuccess = { deviceList = it },
                onFailure = { statusMsg = it.message },
            )
            busy = false
        } else if (subPage == "phone") {
            busy = true
            apiClient.modifyPassportGate().onSuccess { gate = it }.onFailure { statusMsg = it.message }
            apiClient.identifyProfile().onSuccess { identify = it }
            busy = false
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                when (subPage) {
                    "nickname" -> "修改昵称"
                    "password" -> "重置密码"
                    "email" -> if (userInfo?.mail.isNullOrBlank()) "绑定邮箱" else "解绑邮箱"
                    "phone" -> "换绑手机号"
                    "devices" -> "登录设备管理"
                    else -> "账号信息与安全"
                },
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 460.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                when (subPage) {
                    "overview" -> {
                        if (userInfo == null) {
                            Box(Modifier.fillMaxWidth().height(80.dp), contentAlignment = Alignment.Center) {
                                MediaLoadingIndicator(Modifier.size(28.dp), strokeWidth = 2.dp)
                            }
                        } else {
                            Text(userInfo.nickname.ifBlank { "未设置昵称" }, style = MaterialTheme.typography.titleMedium)
                            Text(
                                "UID: ${userInfo.uid}  ·  手机: ${userInfo.passport.ifBlank { "未绑定" }}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(
                                "邮箱: ${userInfo.mail.ifBlank { "未绑定" }}  ·  ${if (userInfo.isAuthenticated) "已实名" else "未实名"}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            val total = userInfo.spaceTotal
                            if (total > 0) {
                                LinearProgressIndicator(
                                    progress = { (userInfo.spaceUsed.toFloat() / total).coerceIn(0f, 1f) },
                                    modifier = Modifier.fillMaxWidth().height(8.dp),
                                )
                                Text(
                                    "空间: ${formatFileSize(userInfo.spaceUsed)} / ${formatFileSize(total)}",
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                            Text(
                                if (userInfo.isVip) {
                                    "${userInfo.vipDesc.ifBlank { "VIP 会员" }} ${userInfo.vipTimeDesc}".trim()
                                } else {
                                    "非会员"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = if (userInfo.isVip) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            HorizontalDivider()
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(onClick = { subPage = "nickname" }, modifier = Modifier.weight(1f)) { Text("改昵称") }
                                OutlinedButton(onClick = { avatarPicker.launch("image/*") }, enabled = !busy, modifier = Modifier.weight(1f)) { Text("换头像") }
                            }
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(onClick = { subPage = "password" }, modifier = Modifier.weight(1f)) { Text("重置密码") }
                                OutlinedButton(onClick = { subPage = "email" }, modifier = Modifier.weight(1f)) { Text("邮箱设置") }
                            }
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(onClick = { subPage = "phone" }, modifier = Modifier.weight(1f)) { Text("换绑手机") }
                                OutlinedButton(onClick = { subPage = "devices" }, modifier = Modifier.weight(1f)) { Text("设备管理") }
                            }
                        }
                    }

                    "nickname" -> {
                        OutlinedTextField(
                            value = nicknameInput,
                            onValueChange = { nicknameInput = it },
                            label = { Text("新昵称") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Button(
                            onClick = {
                                scope.launch {
                                    busy = true
                                    apiClient.modifyNickname(nicknameInput).fold(
                                        onSuccess = {
                                            onRefreshUserInfo()
                                            onMessage("昵称已更新")
                                            subPage = "overview"
                                        },
                                        onFailure = { statusMsg = it.message },
                                    )
                                    busy = false
                                }
                            },
                            enabled = !busy && nicknameInput.isNotBlank(),
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text("保存") }
                    }

                    "password" -> {
                        Text("账号：$passport", style = MaterialTheme.typography.bodySmall)
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = pwdVCode,
                                onValueChange = { pwdVCode = it.filter(Char::isDigit).take(8) },
                                label = { Text("短信验证码") },
                                singleLine = true,
                                modifier = Modifier.weight(1f),
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            )
                            OutlinedButton(
                                onClick = { showNeteaseCaptcha = true },
                                enabled = !busy && passport.isNotBlank(),
                            ) { Text("滑块发码") }
                        }
                        OutlinedTextField(
                            value = newPwd,
                            onValueChange = { newPwd = it },
                            label = { Text("新密码") },
                            singleLine = true,
                            visualTransformation = PasswordVisualTransformation(),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Button(
                            onClick = {
                                scope.launch {
                                    busy = true
                                    apiClient.resetPassword(passport, newPwd, pwdVCode).fold(
                                        onSuccess = {
                                            onMessage("密码已重置")
                                            subPage = "overview"
                                        },
                                        onFailure = { statusMsg = it.message },
                                    )
                                    busy = false
                                }
                            },
                            enabled = !busy && pwdVCode.isNotBlank() && newPwd.length >= 6,
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text("确认重置") }
                    }

                    "email" -> {
                        val isUnbind = !userInfo?.mail.isNullOrBlank()
                        val type = if (isUnbind) 2 else 1
                        OutlinedTextField(
                            value = mailInput,
                            onValueChange = { mailInput = it },
                            label = { Text("邮箱地址") },
                            singleLine = true,
                            enabled = !isUnbind,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = mailCode,
                                onValueChange = { mailCode = it },
                                label = { Text("邮箱验证码") },
                                singleLine = true,
                                modifier = Modifier.weight(1f),
                            )
                            OutlinedButton(
                                onClick = {
                                    scope.launch {
                                        busy = true
                                        apiClient.sendMailCode(mailInput, type).fold(
                                            onSuccess = { statusMsg = "验证码已发送至邮箱" },
                                            onFailure = { statusMsg = it.message },
                                        )
                                        busy = false
                                    }
                                },
                                enabled = !busy && mailInput.contains('@'),
                            ) { Text("发送") }
                        }
                        Button(
                            onClick = {
                                scope.launch {
                                    busy = true
                                    apiClient.updateEmail(mailInput, mailCode, type).fold(
                                        onSuccess = {
                                            onRefreshUserInfo()
                                            onMessage(if (isUnbind) "邮箱已解绑" else "邮箱已绑定")
                                            subPage = "overview"
                                        },
                                        onFailure = { statusMsg = it.message },
                                    )
                                    busy = false
                                }
                            },
                            enabled = !busy && mailInput.contains('@') && mailCode.isNotBlank(),
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text(if (isUnbind) "确认解绑" else "确认绑定") }
                    }

                    "phone" -> {
                        if (busy) {
                            MediaLoadingIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                        } else if (gate != null && !gate!!.allowed) {
                            Text(gate!!.reason.ifBlank { "当前暂不支持换绑手机号" }, color = MaterialTheme.colorScheme.error)
                        } else {
                            Text("原手机号：$passport", style = MaterialTheme.typography.bodySmall)
                            OutlinedTextField(
                                value = newPhone,
                                onValueChange = { newPhone = it.filter(Char::isDigit).take(15) },
                                label = { Text("新手机号") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            if (identify?.identified != true) {
                                OutlinedTextField(
                                    value = certName,
                                    onValueChange = { certName = it },
                                    label = { Text("姓名（未实名时必填）") },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                OutlinedTextField(
                                    value = certNo,
                                    onValueChange = { certNo = it },
                                    label = { Text("身份证号（未实名时必填）") },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                            Button(
                                onClick = {
                                    scope.launch {
                                        busy = true
                                        apiClient.changePassport(passport, newPhone, certName, certNo).fold(
                                            onSuccess = {
                                                onRefreshUserInfo()
                                                onMessage("手机号已换绑")
                                                subPage = "overview"
                                            },
                                            onFailure = { statusMsg = it.message },
                                        )
                                        busy = false
                                    }
                                },
                                enabled = !busy && newPhone.length >= 6,
                                modifier = Modifier.fillMaxWidth(),
                            ) { Text("提交换绑") }
                        }
                    }

                    "devices" -> {
                        if (busy) {
                            MediaLoadingIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                        } else {
                            val list = deviceList?.devices.orEmpty()
                            if (list.isEmpty()) {
                                Text("暂无在线设备", style = MaterialTheme.typography.bodySmall)
                            } else {
                                list.forEach { dev ->
                                    Surface(
    shape = MaterialTheme.shapes.medium,
    color = MaterialTheme.colorScheme.surfaceContainerHigh,
    modifier = Modifier.fillMaxWidth(),
) {
                                        Row(
                                            modifier = Modifier.padding(10.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Column(Modifier.weight(1f)) {
                                                Text(
                                                    "${dev.name}${if (dev.isCurrent) "（当前）" else ""}",
                                                    style = MaterialTheme.typography.bodyMedium,
                                                )
                                                Text(
                                                    "${dev.deviceType} · ${dev.ip} ${dev.address}".trim(),
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                )
                                                if (dev.lastLoginTime.isNotBlank()) {
                                                    Text(
                                                        dev.lastLoginTime,
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    )
                                                }
                                            }
                                            if (!dev.isCurrent && deviceList?.canKick == true) {
                                                TextButton(
                                                    onClick = {
                                                        scope.launch {
                                                            busy = true
                                                            apiClient.kickDevice(dev.key).fold(
                                                                onSuccess = {
                                                                    onMessage("已退出设备：${dev.name}")
                                                                    apiClient.listDevices().onSuccess { deviceList = it }
                                                                },
                                                                onFailure = { err ->
                                                                    if (err is Pan123ApiException && err.needsVerify) {
                                                                        verifyKickKey = dev.key
                                                                    } else {
                                                                        statusMsg = err.message
                                                                    }
                                                                },
                                                            )
                                                            busy = false
                                                        }
                                                    },
                                                ) { Text("踢出") }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                if (statusMsg != null) {
                    Text(statusMsg!!, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            if (subPage != "overview") {
                TextButton(onClick = { subPage = "overview" }) { Text("返回") }
            }
            TextButton(onClick = onDismiss) { Text("关闭") }
        },
    )

    if (showNeteaseCaptcha) {
        Pan123NeteaseCaptchaDialog(
            onValidate = { validate ->
                showNeteaseCaptcha = false
                scope.launch {
                    busy = true
                    apiClient.sendPasswordCode(passport, validate).fold(
                        onSuccess = { statusMsg = "短信验证码已发送" },
                        onFailure = { statusMsg = it.message },
                    )
                    busy = false
                }
            },
            onError = { err ->
                showNeteaseCaptcha = false
                statusMsg = err
            },
            onDismiss = { showNeteaseCaptcha = false },
        )
    }

    verifyKickKey?.let { key ->
        Pan123SmsVerifyDialog(
            title = "安全验证（退出设备）",
            passport = passport,
            onSendSms = { captcha ->
                apiClient.sendVerifySmsCode(passport, captcha, Pan123ApiException.OPERATION_DEVICE_KICK)
            },
            onVerifyAndSubmit = { vCode ->
                apiClient.checkVerifySmsCode(passport, vCode, Pan123ApiException.OPERATION_DEVICE_KICK)
                apiClient.kickDevice(key, vCode, passport).getOrThrow()
                verifyKickKey = null
                onMessage("设备已退出登录")
                apiClient.listDevices().onSuccess { deviceList = it }
            },
            onDismiss = { verifyKickKey = null },
        )
    }
}

// endregion

// region ==================== 2. 回收站（还原 / 彻底删除含风控验证 / 清空） ====================

@Composable
fun Pan123TrashDialog(
    apiClient: Pan123ApiClient,
    passport: String,
    onMutated: () -> Unit,
    onMessage: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var items by remember { mutableStateOf<List<Pan123FileItem>>(emptyList()) }
    var page by remember { mutableIntStateOf(1) }
    var hasMore by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var pendingVerifyAction by remember { mutableStateOf<Pair<String, List<String>>?>(null) } // "delete" or "clear"

    suspend fun reload() {
        loading = true
        error = null
        apiClient.listTrash(1).fold(
            onSuccess = {
                items = it.items
                page = 1
                hasMore = it.hasMore
            },
            onFailure = { error = it.message },
        )
        loading = false
    }

    suspend fun loadMore() {
        if (!hasMore || loading) return
        loading = true
        val nextPage = page + 1
        apiClient.listTrash(nextPage).fold(
            onSuccess = { res ->
                val existing = items.map { it.fileId }.toSet()
                items = items + res.items.filter { it.fileId !in existing }
                page = nextPage
                hasMore = res.hasMore
            },
            onFailure = { error = it.message },
        )
        loading = false
    }

    LaunchedEffect(Unit) { reload() }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("回收站") },
        text = {
            Column(Modifier.fillMaxWidth().heightIn(max = 420.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (loading) {
                    Box(Modifier.fillMaxWidth().height(80.dp), contentAlignment = Alignment.Center) {
                        MediaLoadingIndicator(Modifier.size(28.dp), strokeWidth = 2.dp)
                    }
                } else if (items.isEmpty()) {
                    Text(error ?: "回收站为空", style = MaterialTheme.typography.bodyMedium)
                } else {
                    LazyColumn(Modifier.weight(1f, fill = false), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(items, key = { it.fileId }) { file ->
                            Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.fillMaxWidth()) {
                                Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        Text(file.fileName, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                                        Text(
                                            if (file.isDirectory) "文件夹" else formatFileSize(file.size),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                    TextButton(
                                        onClick = {
                                            scope.launch {
                                                apiClient.restoreTrash(listOf(file.fileId)).fold(
                                                    onSuccess = {
                                                        onMessage("已还原：${file.fileName}")
                                                        onMutated()
                                                        reload()
                                                    },
                                                    onFailure = { error = it.message },
                                                )
                                            }
                                        },
                                    ) { Text("还原") }
                                    TextButton(
                                        onClick = {
                                            scope.launch {
                                                apiClient.deleteForever(listOf(file.fileId)).fold(
                                                    onSuccess = {
                                                        onMessage("已彻底删除")
                                                        reload()
                                                    },
                                                    onFailure = { err ->
                                                        if (err is Pan123ApiException && err.needsVerify) {
                                                            pendingVerifyAction = "delete" to listOf(file.fileId)
                                                        } else {
                                                            error = err.message
                                                        }
                                                    },
                                                )
                                            }
                                        },
                                    ) { Text("彻底删除", color = MaterialTheme.colorScheme.error) }
                                }
                            }
                        }
                        if (hasMore) {
                            item {
                                TextButton(
                                    onClick = { scope.launch { loadMore() } },
                                    modifier = Modifier.fillMaxWidth(),
                                ) { Text("加载更多") }
                            }
                        }
                    }
                }
                if (error != null && items.isNotEmpty()) {
                    Text(error!!, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
            }
        },
        dismissButton = {
            if (items.isNotEmpty()) {
                TextButton(
                    onClick = {
                        scope.launch {
                            apiClient.clearTrash().fold(
                                onSuccess = {
                                    onMessage("回收站已清空")
                                    reload()
                                },
                                onFailure = { err ->
                                    if (err is Pan123ApiException && err.needsVerify) {
                                        pendingVerifyAction = "clear" to emptyList()
                                    } else {
                                        error = err.message
                                    }
                                },
                            )
                        }
                    },
                ) { Text("清空回收站", color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("关闭") } },
    )

    pendingVerifyAction?.let { (action, ids) ->
        Pan123SmsVerifyDialog(
            title = "安全验证（彻底删除）",
            passport = passport,
            onSendSms = { captcha ->
                apiClient.sendVerifySmsCode(passport, captcha, Pan123ApiException.OPERATION_FILE_DELETE)
            },
            onVerifyAndSubmit = { vCode ->
                apiClient.checkVerifySmsCode(passport, vCode, Pan123ApiException.OPERATION_FILE_DELETE)
                if (action == "clear") {
                    apiClient.clearTrash(vCode).getOrThrow()
                    onMessage("回收站已清空")
                } else {
                    apiClient.deleteForever(ids, vCode).getOrThrow()
                    onMessage("已彻底删除")
                }
                pendingVerifyAction = null
                reload()
            },
            onDismiss = { pendingVerifyAction = null },
        )
    }
}

// endregion

// region ==================== 3. 我的分享管理 ====================

@Composable
fun Pan123SharesDialog(
    apiClient: Pan123ApiClient,
    currentFolderId: String,
    onSavedToFolder: () -> Unit,
    onMessage: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var mode by remember { mutableStateOf("mine") } // mine / link_search
    var keyword by remember { mutableStateOf("") }
    var records by remember { mutableStateOf<List<Pan123ShareRecord>>(emptyList()) }
    var nextCursor by remember { mutableStateOf("") }
    var hasMore by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(true) }
    var exporting by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    // 分享链接内搜索状态
    var linkUrl by remember { mutableStateOf("") }
    var linkKeyword by remember { mutableStateOf("") }
    var linkResults by remember { mutableStateOf<List<Pan123ShareFileItem>>(emptyList()) }
    var parsedKey by remember { mutableStateOf("") }
    var parsedPwd by remember { mutableStateOf<String?>(null) }

    suspend fun reload(q: String = keyword) {
        loading = true
        error = null
        apiClient.listMyShares(cursor = "", keyword = q).fold(
            onSuccess = {
                records = it.records
                nextCursor = it.nextCursor
                hasMore = it.hasMore
            },
            onFailure = { error = it.message },
        )
        loading = false
    }

    suspend fun loadMore() {
        if (!hasMore || loading || nextCursor.isBlank()) return
        loading = true
        apiClient.listMyShares(cursor = nextCursor, keyword = keyword).fold(
            onSuccess = { page ->
                val seen = records.map { it.shareKey }.toSet()
                records = records + page.records.filter { it.shareKey !in seen }
                nextCursor = page.nextCursor
                hasMore = page.hasMore
            },
            onFailure = { error = it.message },
        )
        loading = false
    }

    LaunchedEffect(Unit) { reload("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (mode == "mine") "我的分享" else "分享链接内搜索") },
        text = {
            Column(Modifier.fillMaxWidth().heightIn(max = 460.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = mode == "mine",
                        onClick = { mode = "mine"; error = null },
                        label = { Text("我的分享") },
                    )
                    FilterChip(
                        selected = mode == "link_search",
                        onClick = { mode = "link_search"; error = null },
                        label = { Text("分享内搜索") },
                    )
                }

                if (mode == "mine") {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = keyword,
                            onValueChange = { keyword = it },
                            label = { Text("搜索分享名") },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        OutlinedButton(onClick = { scope.launch { reload(keyword) } }) { Text("搜索") }
                    }
                    if (loading) {
                        Box(Modifier.fillMaxWidth().height(80.dp), contentAlignment = Alignment.Center) {
                            MediaLoadingIndicator(Modifier.size(28.dp), strokeWidth = 2.dp)
                        }
                    } else if (records.isEmpty()) {
                        Text(error ?: "暂无分享记录", style = MaterialTheme.typography.bodyMedium)
                    } else {
                        LazyColumn(Modifier.weight(1f, fill = false), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            items(records, key = { it.shareId.ifBlank { it.shareKey } }) { rec ->
                                Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.fillMaxWidth()) {
                                    Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Text(rec.shareName.ifBlank { rec.shareKey }, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                                        Text(
                                            "${rec.typeLabel} · 提取码: ${rec.sharePwd.ifBlank { "无" }} · 浏览 ${rec.previewCount} / 转存 ${rec.saveCount}",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            TextButton(
                                                onClick = {
                                                    copyToClipboard(context, "123分享链接", rec.url)
                                                    onMessage("已复制分享链接")
                                                },
                                            ) { Text("复制链接") }
                                            TextButton(
                                                onClick = {
                                                    scope.launch {
                                                        apiClient.cancelShare(rec.shareId).fold(
                                                            onSuccess = {
                                                                onMessage("已取消分享")
                                                                reload()
                                                            },
                                                            onFailure = { error = it.message },
                                                        )
                                                    }
                                                },
                                            ) { Text("取消分享", color = MaterialTheme.colorScheme.error) }
                                        }
                                    }
                                }
                            }
                            if (hasMore) {
                                item {
                                    TextButton(
                                        onClick = { scope.launch { loadMore() } },
                                        modifier = Modifier.fillMaxWidth(),
                                    ) { Text("加载更多") }
                                }
                            }
                        }
                    }
                } else {
                    OutlinedTextField(
                        value = linkUrl,
                        onValueChange = { linkUrl = it },
                        label = { Text("123 分享链接（可含提取码）") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = linkKeyword,
                            onValueChange = { linkKeyword = it },
                            label = { Text("搜索关键词") },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        Button(
                            onClick = {
                                val parsed = apiClient.parseShareUrl(linkUrl)
                                if (parsed == null) {
                                    error = "请输入有效的 123 分享链接"
                                    return@Button
                                }
                                parsedKey = parsed.first
                                parsedPwd = parsed.second
                                scope.launch {
                                    loading = true
                                    error = null
                                    apiClient.searchShareFiles(parsed.first, parsed.second, linkKeyword).fold(
                                        onSuccess = { linkResults = it.first },
                                        onFailure = { error = it.message },
                                    )
                                    loading = false
                                }
                            },
                            enabled = !loading && linkUrl.isNotBlank() && linkKeyword.isNotBlank(),
                        ) { Text("搜") }
                    }
                    if (loading) {
                        Box(Modifier.fillMaxWidth().height(60.dp), contentAlignment = Alignment.Center) {
                            MediaLoadingIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                        }
                    } else if (linkResults.isEmpty()) {
                        Text(error ?: "输入分享链接和关键词开始搜索", style = MaterialTheme.typography.bodySmall)
                    } else {
                        LazyColumn(Modifier.weight(1f, fill = false), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            items(linkResults, key = { it.fileId }) { file ->
                                Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.fillMaxWidth()) {
                                    Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                        Column(Modifier.weight(1f)) {
                                            Text(file.fileName, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                                            Text(
                                                if (file.isDirectory) "文件夹" else formatFileSize(file.size),
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }
                                        TextButton(
                                            onClick = {
                                                scope.launch {
                                                    apiClient.copySaveFiles(parsedKey, parsedPwd, listOf(file), currentFolderId).fold(
                                                        onSuccess = {
                                                            onMessage("已转存到当前目录：${file.fileName}")
                                                            onSavedToFolder()
                                                        },
                                                        onFailure = { error = it.message },
                                                    )
                                                }
                                            },
                                        ) { Text("转存") }
                                    }
                                }
                            }
                        }
                    }
                }

                if (error != null) {
                    Text(error!!, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
            }
        },
        dismissButton = {
            if (mode == "mine") {
                TextButton(
                    enabled = !exporting,
                    onClick = {
                        scope.launch {
                            exporting = true
                            error = null
                            apiClient.listAllMyShares(keyword).fold(
                                onSuccess = { (all, complete) ->
                                    val csv = apiClient.buildSharesCsv(all)
                                    val outFile = File(context.cacheDir, "123pan_shares_${System.currentTimeMillis()}.csv")
                                    withContext(Dispatchers.IO) { outFile.writeText(csv, Charsets.UTF_8) }
                                    val uri = runCatching {
                                        FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", outFile)
                                    }.getOrNull()
                                    if (uri != null) {
                                        val intent = Intent(Intent.ACTION_SEND).apply {
                                            type = "text/csv"
                                            putExtra(Intent.EXTRA_STREAM, uri)
                                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                        }
                                        context.startActivity(Intent.createChooser(intent, "导出 123 分享 CSV").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                                    } else {
                                        copyToClipboard(context, "123分享CSV", csv)
                                    }
                                    onMessage("已导出 ${all.size} 条分享${if (complete) "" else "（部分）"}")
                                },
                                onFailure = { error = it.message },
                            )
                            exporting = false
                        }
                    },
                ) { Text(if (exporting) "导出中..." else "导出 CSV") }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("关闭") } },
    )
}

// endregion

// region ==================== 4. 离线下载 ====================

@Composable
fun Pan123OfflineDialog(
    apiClient: Pan123ApiClient,
    onMessage: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var urlInput by remember { mutableStateOf("") }
    var tasks by remember { mutableStateOf<List<Pan123OfflineTask>>(emptyList()) }
    var page by remember { mutableIntStateOf(1) }
    var hasMore by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    suspend fun reload() {
        loading = true
        error = null
        apiClient.listOfflineTasks(1, 30).fold(
            onSuccess = {
                tasks = it.first
                page = 1
                hasMore = it.second
            },
            onFailure = { error = it.message },
        )
        loading = false
    }

    suspend fun loadMore() {
        if (!hasMore || loading) return
        loading = true
        val nextPage = page + 1
        apiClient.listOfflineTasks(nextPage, 30).fold(
            onSuccess = { res ->
                val seen = tasks.map { it.id }.toSet()
                tasks = tasks + res.first.filter { it.id !in seen }
                page = nextPage
                hasMore = res.second
            },
            onFailure = { error = it.message },
        )
        loading = false
    }

    LaunchedEffect(Unit) { reload() }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("离线下载") },
        text = {
            Column(Modifier.fillMaxWidth().heightIn(max = 440.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = urlInput,
                    onValueChange = { urlInput = it },
                    label = { Text("磁力 / HTTP / ed2k 链接") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Button(
                    onClick = {
                        scope.launch {
                            busy = true
                            error = null
                            apiClient.resolveOfflineUrl(urlInput).fold(
                                onSuccess = { resolved ->
                                    apiClient.submitOfflineTask(resolved.resourceId, resolved.fileIds).fold(
                                        onSuccess = {
                                            urlInput = ""
                                            onMessage("已提交离线任务：${resolved.name}")
                                            reload()
                                        },
                                        onFailure = { error = it.message },
                                    )
                                },
                                onFailure = { error = it.message },
                            )
                            busy = false
                        }
                    },
                    enabled = !busy && urlInput.isNotBlank(),
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(if (busy) "解析提交中..." else "新建离线任务") }

                HorizontalDivider()

                if (loading) {
                    Box(Modifier.fillMaxWidth().height(80.dp), contentAlignment = Alignment.Center) {
                        MediaLoadingIndicator(Modifier.size(28.dp), strokeWidth = 2.dp)
                    }
                } else if (tasks.isEmpty()) {
                    Text(error ?: "暂无离线任务", style = MaterialTheme.typography.bodyMedium)
                } else {
                    LazyColumn(Modifier.weight(1f, fill = false), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(tasks, key = { it.id }) { task ->
                            Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.fillMaxWidth()) {
                                Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text(task.name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                                    val statusLabel = when (task.status) {
                                        0 -> "下载中 ${task.progress}%"
                                        1 -> "失败：${task.failReason}"
                                        2 -> "已完成"
                                        3 -> "已暂停"
                                        else -> "排队中"
                                    }
                                    Text(
                                        "${formatFileSize(task.size)} · $statusLabel",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        if (task.status == 0 || task.status == 4) {
                                            TextButton(
                                                onClick = {
                                                    scope.launch {
                                                        apiClient.abortOfflineTasks(listOf(task.id), abort = true)
                                                        reload()
                                                    }
                                                },
                                            ) { Text("暂停") }
                                        } else if (task.status == 1 || task.status == 3) {
                                            TextButton(
                                                onClick = {
                                                    scope.launch {
                                                        apiClient.abortOfflineTasks(listOf(task.id), abort = false)
                                                        reload()
                                                    }
                                                },
                                            ) { Text("重试") }
                                        }
                                        TextButton(
                                            onClick = {
                                                scope.launch {
                                                    apiClient.removeOfflineTasks(listOf(task.id))
                                                    reload()
                                                }
                                            },
                                        ) { Text("删除", color = MaterialTheme.colorScheme.error) }
                                    }
                                }
                            }
                        }
                        if (hasMore) {
                            item {
                                TextButton(
                                    onClick = { scope.launch { loadMore() } },
                                    modifier = Modifier.fillMaxWidth(),
                                ) { Text("加载更多") }
                            }
                        }
                    }
                }
                if (error != null && tasks.isNotEmpty()) {
                    Text(error!!, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
            }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(
                    onClick = {
                        scope.launch {
                            apiClient.removeOfflineTasksByStatus(listOf(2)).fold(
                                onSuccess = {
                                    onMessage("已清空已完成任务")
                                    reload()
                                },
                                onFailure = { error = it.message },
                            )
                        }
                    },
                ) { Text("清已完成") }
                TextButton(
                    onClick = {
                        scope.launch {
                            apiClient.removeOfflineTasksByStatus(listOf(1)).fold(
                                onSuccess = {
                                    onMessage("已清空失败任务")
                                    reload()
                                },
                                onFailure = { error = it.message },
                            )
                        }
                    },
                ) { Text("清失败") }
            }
        },
        confirmButton = {
            TextButton(onClick = { scope.launch { reload() } }) { Text("刷新") }
            TextButton(onClick = onDismiss) { Text("关闭") }
        },
    )
}

// endregion

// region ==================== 5. 保险箱解锁 ====================

@Composable
fun Pan123SafeBoxUnlockDialog(
    apiClient: Pan123ApiClient,
    onUnlocked: (Long) -> Unit,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var password by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("解锁保险箱") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text("保险箱密码") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (error != null) {
                    Text(error!!, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
        confirmButton = {
            Button(
                onClick = {
                    scope.launch {
                        busy = true
                        error = null
                        apiClient.unlockSafeBox(password).fold(
                            onSuccess = { id -> onUnlocked(id) },
                            onFailure = { error = it.message },
                        )
                        busy = false
                    }
                },
                enabled = !busy && password.isNotBlank(),
            ) { Text(if (busy) "解锁中..." else "解锁进入") }
        },
    )
}

// endregion

// region ==================== 6. WebDAV 挂载管理 ====================

@Composable
fun Pan123WebdavDialog(
    apiClient: Pan123ApiClient,
    onMessage: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var listData by remember { mutableStateOf<Pan123WebdavList?>(null) }
    var appName by remember { mutableStateOf("FluxPlayer") }
    var permission by remember { mutableIntStateOf(2) } // 1=只读 2=读写
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }

    suspend fun reload() {
        loading = true
        error = null
        apiClient.listWebdavAccounts().fold(
            onSuccess = { listData = it },
            onFailure = { error = it.message },
        )
        loading = false
    }

    LaunchedEffect(Unit) { reload() }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("WebDAV 挂载管理") },
        text = {
            Column(Modifier.fillMaxWidth().heightIn(max = 440.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                listData?.let { info ->
                    if (info.serverAddress.isNotBlank()) {
                        Text("地址：${info.serverAddress}", style = MaterialTheme.typography.bodySmall)
                        Text("账号：${info.passport}", style = MaterialTheme.typography.bodySmall)
                        TextButton(
                            onClick = {
                                copyToClipboard(context, "WebDAV地址", info.serverAddress)
                                onMessage("已复制服务器地址")
                            },
                        ) { Text("复制服务器地址") }
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = appName,
                        onValueChange = { appName = it },
                        label = { Text("应用备注") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = { permission = if (permission == 2) 1 else 2 }) {
                        Text(if (permission == 2) "读写" else "只读")
                    }
                    Button(
                        onClick = {
                            scope.launch {
                                apiClient.createWebdavAccount(appName, 0L, permission).fold(
                                    onSuccess = { created ->
                                        copyToClipboard(context, "WebDAV密码", created.password)
                                        onMessage("已创建并复制密码：${created.password}")
                                        reload()
                                    },
                                    onFailure = { error = it.message },
                                )
                            }
                        },
                        enabled = appName.isNotBlank(),
                    ) { Text("新建") }
                }
                HorizontalDivider()
                if (loading) {
                    Box(Modifier.fillMaxWidth().height(60.dp), contentAlignment = Alignment.Center) {
                        MediaLoadingIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                    }
                } else {
                    val accounts = listData?.accounts.orEmpty()
                    if (accounts.isEmpty()) {
                        Text(error ?: "暂无 WebDAV 账号", style = MaterialTheme.typography.bodySmall)
                    } else {
                        LazyColumn(Modifier.weight(1f, fill = false), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            items(accounts, key = { it.id }) { acc ->
                                Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.fillMaxWidth()) {
                                    Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                        Column(Modifier.weight(1f)) {
                                            Text("${acc.app}（${if (acc.permission == 1) "只读" else "读写"}）", style = MaterialTheme.typography.bodyMedium)
                                            Text("目录：${acc.filePath} · 密码：${acc.password}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                        TextButton(
                                            onClick = {
                                                copyToClipboard(context, "WebDAV密码", acc.password)
                                                onMessage("已复制密码")
                                            },
                                        ) { Text("复制") }
                                        TextButton(
                                            onClick = {
                                                scope.launch {
                                                    apiClient.deleteWebdavAccount(acc.id)
                                                    reload()
                                                }
                                            },
                                        ) { Text("删除", color = MaterialTheme.colorScheme.error) }
                                    }
                                }
                            }
                        }
                    }
                }
                if (error != null) {
                    Text(error!!, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("关闭") } },
    )
}

// endregion

// region ==================== 7. 云端解压 / 文件夹统计 / 直链短链 ====================

@Composable
fun Pan123ArchiveDialog(
    apiClient: Pan123ApiClient,
    archives: List<Pan123FileItem>,
    targetFolderId: String,
    onUncompressed: () -> Unit,
    onMessage: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var selected by remember { mutableStateOf(archives.firstOrNull()) }
    var password by remember { mutableStateOf("") }
    var needPwd by remember { mutableStateOf(false) }
    var listResult by remember { mutableStateOf<Pan123ArchiveListResult?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    suspend fun loadArchive(file: Pan123FileItem, pwd: String) {
        busy = true
        error = null
        apiClient.listArchive(file.fileId, pwd).fold(
            onSuccess = {
                listResult = it
                needPwd = false
            },
            onFailure = { err ->
                if (err is Pan123ArchivePasswordRequired) {
                    needPwd = true
                    error = err.message
                } else {
                    error = err.message
                }
            },
        )
        busy = false
    }

    LaunchedEffect(selected?.fileId) {
        selected?.let { loadArchive(it, "") }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("云端解压") },
        text = {
            Column(Modifier.fillMaxWidth().heightIn(max = 420.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (archives.isEmpty()) {
                    Text("当前目录没有压缩包文件（zip/rar/7z/tar/gz）", style = MaterialTheme.typography.bodyMedium)
                } else {
                    if (archives.size > 1) {
                        Text("选择压缩包：", style = MaterialTheme.typography.labelMedium)
                        archives.take(5).forEach { file ->
                            TextButton(onClick = { selected = file }) {
                                Text(
                                    (if (selected?.fileId == file.fileId) "✓ " else "") + file.fileName,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    } else {
                        Text("文件：${selected?.fileName.orEmpty()}", style = MaterialTheme.typography.bodyMedium)
                    }
                    if (needPwd) {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                            OutlinedTextField(
                                value = password,
                                onValueChange = { password = it },
                                label = { Text("解压密码") },
                                singleLine = true,
                                modifier = Modifier.weight(1f),
                            )
                            Button(onClick = { selected?.let { f -> scope.launch { loadArchive(f, password) } } }) { Text("打开") }
                        }
                    }
                    if (busy) {
                        Box(Modifier.fillMaxWidth().height(60.dp), contentAlignment = Alignment.Center) {
                            MediaLoadingIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                        }
                    } else {
                        val nodes = listResult?.nodes.orEmpty()
                        if (nodes.isNotEmpty()) {
                            Text("共 ${nodes.size} 项顶层内容：", style = MaterialTheme.typography.labelMedium)
                            LazyColumn(Modifier.weight(1f, fill = false), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                items(nodes, key = { it.key }) { node ->
                                    Text(
                                        "${if (node.isFolder) "[目录] " else ""}${node.name} (${formatFileSize(node.size)})",
                                        style = MaterialTheme.typography.bodySmall,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                            Button(
                                onClick = {
                                    val file = selected ?: return@Button
                                    val res = listResult ?: return@Button
                                    scope.launch {
                                        busy = true
                                        error = null
                                        apiClient.uncompressArchive(
                                            fileId = file.fileId,
                                            password = password,
                                            targetFileId = targetFolderId,
                                            payloads = res.nodes.map { it.payload },
                                            taskId = res.taskId,
                                        ).fold(
                                            onSuccess = {
                                                onMessage("解压完成")
                                                onUncompressed()
                                                onDismiss()
                                            },
                                            onFailure = { error = it.message },
                                        )
                                        busy = false
                                    }
                                },
                                enabled = !busy,
                                modifier = Modifier.fillMaxWidth(),
                            ) { Text("全部解压到当前目录") }
                        }
                    }
                }
                if (error != null) {
                    Text(error!!, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("关闭") } },
    )
}

@Composable
fun Pan123FolderStatsDialog(
    apiClient: Pan123ApiClient,
    folders: List<Pan123FileItem>,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var results by remember { mutableStateOf<Map<String, Pan123FolderStats>>(emptyMap()) }
    var loadingId by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("文件夹大小统计") },
        text = {
            Column(Modifier.fillMaxWidth().heightIn(max = 420.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (folders.isEmpty()) {
                    Text("当前目录没有子文件夹", style = MaterialTheme.typography.bodyMedium)
                } else {
                    LazyColumn(Modifier.weight(1f, fill = false), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(folders, key = { it.fileId }) { folder ->
                            val stat = results[folder.fileId]
                            Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.fillMaxWidth()) {
                                Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        Text(folder.fileName, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                                        if (stat != null) {
                                            Text(
                                                "${formatFileSize(stat.size)} · ${stat.files} 个文件 · ${stat.dirs} 个文件夹",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.primary,
                                            )
                                        }
                                    }
                                    TextButton(
                                        onClick = {
                                            scope.launch {
                                                loadingId = folder.fileId
                                                error = null
                                                apiClient.folderStats(folder.fileId).fold(
                                                    onSuccess = { results = results + (folder.fileId to it) },
                                                    onFailure = { error = it.message },
                                                )
                                                loadingId = null
                                            }
                                        },
                                        enabled = loadingId == null,
                                    ) { Text(if (loadingId == folder.fileId) "统计中..." else "统计") }
                                }
                            }
                        }
                    }
                }
                if (error != null) {
                    Text(error!!, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("关闭") } },
    )
}

@Composable
fun Pan123DirectLinkDialog(
    apiClient: Pan123ApiClient,
    files: List<Pan123FileItem>,
    onMutated: () -> Unit,
    onMessage: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var error by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("直链空间与短链") },
        text = {
            Column(Modifier.fillMaxWidth().heightIn(max = 420.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (files.isEmpty()) {
                    Text("当前目录为空", style = MaterialTheme.typography.bodyMedium)
                } else {
                    LazyColumn(Modifier.weight(1f, fill = false), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(files, key = { it.fileId }) { file ->
                            Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.fillMaxWidth()) {
                                Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        Text(file.fileName, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                                        Text(
                                            if (file.isDirectory) {
                                                if (file.directLink == 1) "直链空间：已启用" else "直链空间：未启用"
                                            } else {
                                                formatFileSize(file.size)
                                            },
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                    if (file.isDirectory) {
                                        TextButton(
                                            onClick = {
                                                scope.launch {
                                                    val res = if (file.directLink == 1) {
                                                        apiClient.disableDirectLink(file.fileId)
                                                    } else {
                                                        apiClient.enableDirectLink(file.fileId)
                                                    }
                                                    res.fold(
                                                        onSuccess = {
                                                            onMessage(if (file.directLink == 1) "已关闭直链空间" else "已启用直链空间")
                                                            onMutated()
                                                        },
                                                        onFailure = { error = it.message },
                                                    )
                                                }
                                            },
                                        ) { Text(if (file.directLink == 1) "关闭" else "启用") }
                                    } else {
                                        TextButton(
                                            onClick = {
                                                scope.launch {
                                                    apiClient.shortDirectLink(file.fileId).fold(
                                                        onSuccess = { url ->
                                                            copyToClipboard(context, "123短链", url)
                                                            onMessage("已复制短链")
                                                        },
                                                        onFailure = { error = it.message },
                                                    )
                                                }
                                            },
                                        ) { Text("复制短链") }
                                    }
                                }
                            }
                        }
                    }
                }
                if (error != null) {
                    Text(error!!, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("关闭") } },
    )
}

// endregion

// region ==================== 8. 秒传码（生成与导入） ====================

@Composable
fun Pan123FastlinkDialog(
    apiClient: Pan123ApiClient,
    files: List<Pan123FileItem>,
    currentFolderId: String,
    onImported: () -> Unit,
    onMessage: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var mode by remember { mutableStateOf("import") } // import / export
    var inputText by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var progressText by remember { mutableStateOf<String?>(null) }
    var exportResults by remember { mutableStateOf<List<Pan123FastlinkResult>>(emptyList()) }
    var error by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text("123 秒传码") },
        text = {
            Column(Modifier.fillMaxWidth().heightIn(max = 440.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = mode == "import",
                        onClick = { mode = "import"; error = null },
                        label = { Text("导入秒传") },
                    )
                    FilterChip(
                        selected = mode == "export",
                        onClick = { mode = "export"; error = null },
                        label = { Text("生成秒传") },
                    )
                }

                if (mode == "import") {
                    OutlinedTextField(
                        value = inputText,
                        onValueChange = { inputText = it },
                        label = { Text("粘贴 123FLCPV2$ 或 etag#size#文件名") },
                        minLines = 3,
                        maxLines = 6,
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Button(
                        onClick = {
                            scope.launch {
                                busy = true
                                error = null
                                progressText = "正在解析并导入..."
                                val summary = Pan123FastlinkHelper.importFastlink(
                                    client = apiClient,
                                    rawText = inputText,
                                    targetParentId = currentFolderId,
                                ) { done, total, name ->
                                    progressText = "导入中 $done/$total：$name"
                                }
                                progressText = null
                                busy = false
                                if (summary.succeeded > 0) {
                                    onMessage("成功导入 ${summary.succeeded} 个文件${if (summary.failed > 0) "，失败 ${summary.failed} 个" else ""}")
                                    onImported()
                                    if (summary.failed == 0) {
                                        inputText = ""
                                    }
                                }
                                if (summary.errors.isNotEmpty()) {
                                    error = summary.errors.take(3).joinToString("\n")
                                }
                            }
                        },
                        enabled = !busy && inputText.isNotBlank(),
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text(if (busy) "导入中..." else "导入到当前目录") }
                } else {
                    if (files.isEmpty()) {
                        Text("当前目录为空", style = MaterialTheme.typography.bodySmall)
                    } else {
                        LazyColumn(Modifier.weight(1f, fill = false), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            items(files, key = { it.fileId }) { file ->
                                val generated = exportResults.firstOrNull { it.name == file.fileName }
                                Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.fillMaxWidth()) {
                                    Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                        Column(Modifier.weight(1f)) {
                                            Text(file.fileName, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                                            if (generated != null) {
                                                Text(
                                                    if (generated.error.isNotBlank()) generated.error else generated.link,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = if (generated.error.isNotBlank()) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                                                )
                                            }
                                        }
                                        if (generated != null && generated.link.isNotBlank()) {
                                            TextButton(
                                                onClick = {
                                                    copyToClipboard(context, "123秒传码", generated.copyText)
                                                    onMessage("已复制秒传码")
                                                },
                                            ) { Text("复制") }
                                        } else {
                                            TextButton(
                                                enabled = !busy,
                                                onClick = {
                                                    scope.launch {
                                                        busy = true
                                                        error = null
                                                        progressText = "正在生成：${file.fileName}"
                                                        val res = Pan123FastlinkHelper.generate(apiClient, listOf(file))
                                                        exportResults = exportResults.filterNot { it.name == file.fileName } + res
                                                        val first = res.firstOrNull()
                                                        if (first != null && first.link.isNotBlank()) {
                                                            copyToClipboard(context, "123秒传码", first.copyText)
                                                            onMessage("已生成并复制秒传码")
                                                        }
                                                        progressText = null
                                                        busy = false
                                                    }
                                                },
                                            ) { Text("生成") }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                if (progressText != null) {
                    Text(progressText!!, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                }
                if (error != null) {
                    Text(error!!, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss, enabled = !busy) { Text("关闭") } },
    )
}

// endregion

// region ==================== 9. 更多工具入口弹窗 ====================

@Composable
fun Pan123ToolboxDialog(
    onSelect: (Pan123ToolDialog) -> Unit,
    onDismiss: () -> Unit,
) {
    val entries = listOf(
        Triple(Pan123ToolDialog.FASTLINK, "秒传码", "生成或导入 123FLCPV2$ 秒传口令"),
        Triple(Pan123ToolDialog.WEBDAV, "WebDAV 挂载", "查看服务器地址与管理应用密码"),
        Triple(Pan123ToolDialog.ARCHIVE, "云端解压", "查看压缩包目录并解压到当前目录"),
        Triple(Pan123ToolDialog.FOLDER_STATS, "文件夹大小统计", "递归统计子目录体积与文件数"),
        Triple(Pan123ToolDialog.DIRECT_LINK, "直链空间与短链", "启停文件夹直链空间或复制短链"),
    )
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("123 更多工具") },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                entries.forEach { (dialog, title, subtitle) ->
                    Surface(
                        onClick = { onSelect(dialog) },
                        shape = MaterialTheme.shapes.medium,
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Text(title, style = MaterialTheme.typography.titleSmall)
                            Text(
                                subtitle,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("关闭") } },
    )
}

// endregion

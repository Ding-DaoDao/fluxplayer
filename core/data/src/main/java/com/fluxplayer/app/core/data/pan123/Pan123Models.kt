package com.fluxplayer.app.core.data.pan123

import org.json.JSONObject

class Pan123ApiException(
    message: String,
    val code: Int = 0,
) : Exception(message) {
    val needsVerify: Boolean get() = code == CODE_NEED_VERIFY || code == CODE_VERIFY_REJECTED

    companion object {
        const val CODE_NEED_VERIFY = 11000
        const val CODE_VERIFY_REJECTED = 5002
        const val OPERATION_DEVICE_KICK = 6
        const val OPERATION_FILE_DELETE = 11
        const val OPERATION_LOGIN = 15
        const val VERIFY_SCENE_ID = "unts8f61"
    }
}

sealed interface Pan123LoginOutcome {
    data class Ok(val result: LoginResult) : Pan123LoginOutcome
    data class NeedVerify(val passport: String) : Pan123LoginOutcome
    data class Failure(val message: String) : Pan123LoginOutcome
}

data class Pan123FolderStats(
    val size: Long,
    val files: Long,
    val dirs: Long,
)

data class Pan123ShareRecord(
    val shareId: String,
    val shareName: String,
    val shareKey: String,
    val sharePwd: String,
    val fileCount: Int,
    val createAt: String,
    val expiration: String = "",
    val expired: Boolean = false,
    val previewCount: Int = 0,
    val downloadCount: Int = 0,
    val saveCount: Int = 0,
    val fileIds: List<String> = emptyList(),
) {
    val plainUrl: String get() = Pan123ApiClient.shareUrl(shareKey, "")
    val url: String get() = Pan123ApiClient.shareUrl(shareKey, sharePwd)
    val typeLabel: String
        get() = when {
            expired -> "已失效"
            expiration.isBlank() || expiration.startsWith("2099") -> "永久有效"
            else -> "限时有效"
        }
}

data class Pan123SharePage(
    val records: List<Pan123ShareRecord>,
    val nextCursor: String,
    val hasMore: Boolean,
)

data class Pan123ShareInfo(
    val shareName: String,
    val sharerName: String,
    val sharerAvatar: String,
    val hasPwd: Boolean,
    val expired: Boolean,
    val expiration: String,
)

data class Pan123OfflineTask(
    val id: String,
    val name: String,
    val size: Long,
    val downloaded: Long,
    val progress: Int,
    val speed: Long,
    val status: Int,
    val failReason: String,
    val createTime: String,
    val finishTime: String,
    val type: Int,
) {
    val active: Boolean get() = status == 0 || status == 3 || status == 4
    val success: Boolean get() = status == 2
}

data class Pan123OfflineResolved(
    val resourceId: String,
    val name: String,
    val size: Long,
    val fileIds: List<String>,
)

data class Pan123ArchiveNode(
    val key: String,
    val name: String,
    val size: Long,
    val isFolder: Boolean,
    val children: List<Pan123ArchiveNode>,
    val payload: JSONObject,
)

data class Pan123ArchiveListResult(
    val taskId: Long,
    val nodes: List<Pan123ArchiveNode>,
)

class Pan123ArchivePasswordRequired(message: String) : Exception(message)

data class Pan123WebdavAccount(
    val id: Long,
    val app: String,
    val filePath: String,
    val password: String,
    val permission: Int,
    val date: String,
)

data class Pan123WebdavList(
    val accounts: List<Pan123WebdavAccount>,
    val serverAddress: String,
    val passport: String,
)

data class Pan123DeviceItem(
    val key: String,
    val name: String,
    val deviceType: String,
    val lastLoginTime: String,
    val ip: String,
    val address: String,
    val isCurrent: Boolean,
)

data class Pan123DeviceListResult(
    val devices: List<Pan123DeviceItem>,
    val canKick: Boolean,
)

data class Pan123ModifyPassportGate(
    val allowed: Boolean,
    val reason: String,
)

data class Pan123IdentifyProfile(
    val identified: Boolean,
    val certName: String,
    val certNo: String,
)

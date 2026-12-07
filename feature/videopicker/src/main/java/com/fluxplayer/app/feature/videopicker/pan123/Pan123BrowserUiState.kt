package com.fluxplayer.app.feature.videopicker.pan123

import com.fluxplayer.app.core.data.pan123.Pan123FileItem
import com.fluxplayer.app.core.data.pan123.Pan123UserInfo
import com.fluxplayer.app.core.model.WebDavResource

enum class Pan123ToolDialog {
    ACCOUNT_SECURITY,
    TOOLBOX,
    TRASH,
    SHARES,
    OFFLINE,
    SAFE_BOX_UNLOCK,
    WEBDAV,
    ARCHIVE,
    FOLDER_STATS,
    DIRECT_LINK,
    FASTLINK,
}

/**
 * 123云盘浏览页 UI 状态（单账号模式，含风控短信验证与独立网盘扩展功能）。
 */
data class Pan123BrowserUiState(
    val items: List<WebDavResource> = emptyList(),
    val currentFileId: String = "0",
    val breadcrumbs: List<Pan123Breadcrumb> = listOf(Pan123Breadcrumb("根目录", "0")),
    val isLoading: Boolean = false,
    val isLoadingMore: Boolean = false,
    val hasMore: Boolean = true,
    val currentPage: Int = 1,
    val isLoggedIn: Boolean = false,
    val initializing: Boolean = true,
    val error: String? = null,
    val playedUriStrings: Set<String> = emptySet(),
    val scrollTargetIndex: Int = -1,
    val scrollTargetParentKey: String? = null,
    val userInfo: Pan123UserInfo? = null,
    val orderBy: String = "file_name",
    val orderDirection: String = "asc",
    val pendingAction: String? = null,
    val moveFileId: String? = null,
    val pickerFolders: List<WebDavResource> = emptyList(),
    val pickerIsLoading: Boolean = false,
    val showAccountDialog: Boolean = false,
    val verifyPassport: String? = null,
    val inSafeBox: Boolean = false,
    val activeToolDialog: Pan123ToolDialog? = null,
    val selectedToolFile: Pan123FileItem? = null,
)

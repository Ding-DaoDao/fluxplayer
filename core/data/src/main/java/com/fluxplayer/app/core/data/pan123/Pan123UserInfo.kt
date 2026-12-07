package com.fluxplayer.app.core.data.pan123

data class Pan123UserInfo(
    val nickname: String,
    val uid: Long,
    val spaceUsed: Long,
    val spacePermanent: Long,
    val isVip: Boolean,
    val headImage: String,
    val vipDesc: String,
    val vipTimeDesc: String,
    val spaceTemp: Long = 0L,
    val passport: String = "",
    val mail: String = "",
    val isAuthenticated: Boolean = false,
    val vipLevel: Int = 0,
    val vipExpire: String = "",
    val fileCount: Long = 0L,
    val safeBoxFileId: Long = 0L,
) {
    val spaceTotal: Long get() = spacePermanent + spaceTemp
}

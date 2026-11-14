package com.fluxplayer.app.feature.player.service

import com.fluxplayer.app.core.model.DecoderPriority

/** 回退仅影响当前播放器实例，不修改用户保存的解码偏好。 */
internal class RuntimeDecoderPolicy {
    var active: DecoderPriority = DecoderPriority.DEVICE_ONLY
        private set

    fun created(priority: DecoderPriority) {
        active = priority
    }

    fun beginSoftwareFallback(): Boolean {
        if (active != DecoderPriority.PREFER_DEVICE) return false
        active = DecoderPriority.PREFER_APP
        return true
    }
}

internal interface VolumeBoostEffect {
    fun setGain(gain: Int)
    fun release()
}

/** 管理增强器与音频会话绑定，禁用时清除增益，重新启用从正常音量开始。 */
internal class VolumeBoostController(private val create: (Int) -> VolumeBoostEffect) {
    private var effect: VolumeBoostEffect? = null
    private var session = 0
    var gain: Int = 0
        private set
    val supported: Boolean get() = effect != null

    fun configure(enabled: Boolean, audioSessionId: Int) {
        if (enabled && audioSessionId > 0 && session == audioSessionId && effect != null) return
        val previous = effect
        effect = null
        session = 0
        if (!enabled) gain = 0
        previous?.release()
        if (enabled && audioSessionId > 0) {
            val created = try {
                create(audioSessionId)
            } catch (_: Exception) {
                gain = 0
                return
            }
            effect = created
            session = audioSessionId
            setGain(gain)
        }
    }

    fun setGain(value: Int) {
        val current = effect ?: return
        val target = value.coerceIn(0, 2000)
        current.setGain(target)
        gain = target
    }
}

/** 同进程界面观察当前增强能力，开关变化无需重建控制器。 */
internal object VolumeBoostAvailability {
    val supported = kotlinx.coroutines.flow.MutableStateFlow(false)
}

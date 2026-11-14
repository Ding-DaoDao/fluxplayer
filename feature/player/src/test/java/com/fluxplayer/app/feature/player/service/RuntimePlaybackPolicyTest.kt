package com.fluxplayer.app.feature.player.service

import com.fluxplayer.app.core.model.DecoderPriority
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RuntimePlaybackPolicyTest {
    @Test
    fun deviceOnlyNeverFallsBackToApplicationDecoder() {
        val policy = RuntimeDecoderPolicy()
        policy.created(DecoderPriority.DEVICE_ONLY)
        assertFalse(policy.beginSoftwareFallback())
        assertEquals(DecoderPriority.DEVICE_ONLY, policy.active)
    }

    @Test
    fun preferredDeviceFallsBackOnceWithoutChangingSavedPreference() {
        val policy = RuntimeDecoderPolicy()
        val saved = DecoderPriority.PREFER_DEVICE
        policy.created(saved)
        assertTrue(policy.beginSoftwareFallback())
        assertFalse(policy.beginSoftwareFallback())
        assertEquals(DecoderPriority.PREFER_APP, policy.active)
        policy.created(saved)
        assertEquals(DecoderPriority.PREFER_DEVICE, policy.active)
    }

    @Test
    fun togglingBoostOnExistingSessionCreatesAndReleasesEffect() {
        val effects = mutableListOf<FakeEffect>()
        val controller = VolumeBoostController { FakeEffect().also(effects::add) }
        controller.configure(false, 42)
        assertFalse(controller.supported)
        controller.configure(true, 42)
        controller.setGain(1000)
        assertEquals(1000, effects.single().value)
        controller.configure(false, 42)
        assertTrue(effects.single().released)
        assertEquals(0, controller.gain)
        assertFalse(controller.supported)
        controller.setGain(500)
        controller.configure(true, 42)
        assertEquals(0, effects.last().value)
        assertEquals(2, effects.size)
    }

    @Test
    fun sameSessionReusesEffectAndNewSessionReleasesPreviousEffect() {
        val effects = mutableListOf<FakeEffect>()
        val controller = VolumeBoostController { FakeEffect().also(effects::add) }
        controller.configure(true, 42)
        controller.configure(true, 42)
        assertEquals(1, effects.size)
        controller.configure(true, 43)
        assertTrue(effects.first().released)
        assertEquals(2, effects.size)
    }

    @Test
    fun unsupportedDeviceKeepsNormalVolumeAvailable() {
        val controller = VolumeBoostController { throw IllegalStateException("不支持增强") }
        controller.configure(true, 42)
        assertFalse(controller.supported)
        assertEquals(0, controller.gain)
    }

    private class FakeEffect : VolumeBoostEffect {
        var value = 0
        var released = false
        override fun setGain(gain: Int) {
            value = gain
        }
        override fun release() {
            released = true
        }
    }
}

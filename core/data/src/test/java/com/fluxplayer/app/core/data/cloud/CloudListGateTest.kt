package com.fluxplayer.app.core.data.cloud

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CloudListGateTest {
    @Test
    fun rateLimitedListingIsReplayedTwiceBeforeSucceeding() = runBlocking {
        val gate = CloudListGate(0, backoffMs = longArrayOf(0, 0))
        var attempts = 0
        val result = gate.run {
            attempts++
            if (attempts < 3) throw CloudRateLimitException()
            "ok"
        }
        assertEquals("ok", result)
        assertEquals(3, attempts)
    }

    @Test
    fun rateLimitedListingGivesUpAfterTwoReplays() = runBlocking {
        val gate = CloudListGate(0, backoffMs = longArrayOf(0, 0))
        var attempts = 0
        val failure = runCatching {
            gate.run<Unit> {
                attempts++
                throw CloudRateLimitException()
            }
        }.exceptionOrNull()
        assertTrue(failure is CloudRateLimitException)
        assertEquals(3, attempts)
    }

    @Test
    fun ordinaryFailuresAreNotReplayed() = runBlocking {
        val gate = CloudListGate(0, backoffMs = longArrayOf(0, 0))
        var attempts = 0
        val failure = runCatching {
            gate.run<Unit> {
                attempts++
                throw IllegalStateException("boom")
            }
        }.exceptionOrNull()
        assertEquals("boom", failure?.message)
        assertEquals(1, attempts)
    }

    @Test
    fun serverRetryAfterIsCarriedOnTheException() {
        assertEquals(7_000L, CloudRateLimitException(7_000L).retryAfterMs)
    }
}

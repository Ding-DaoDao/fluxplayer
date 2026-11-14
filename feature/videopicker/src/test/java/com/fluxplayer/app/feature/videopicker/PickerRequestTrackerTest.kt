package com.fluxplayer.app.feature.videopicker

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PickerRequestTrackerTest {
    @Test
    fun returningToParentRejectsLateChildDirectory() {
        val requests = PickerRequestTracker()
        val childRequest = requests.begin()
        val parentRequest = requests.begin()

        assertFalse(requests.isCurrent(childRequest))
        assertTrue(requests.isCurrent(parentRequest))
    }

    @Test
    fun closingAndReopeningPickerRejectsPreviousSession() {
        val requests = PickerRequestTracker()
        val previousSession = requests.begin()
        requests.invalidate()
        assertFalse(requests.isCurrent(previousSession))

        val nextSession = requests.begin()
        assertFalse(requests.isCurrent(previousSession))
        assertTrue(requests.isCurrent(nextSession))
    }

    @Test
    fun creationCompletingAfterReopenCannotRefreshOrCancelNewLoad() = runTest {
        val requests = PickerRequestTracker()
        val completion = CompletableDeferred<Result<Unit>>()
        val creation = requests.begin()
        var refreshed = false
        val job = launch {
            val result = requests.awaitCurrent(creation) { completion.await() } ?: return@launch
            result.onSuccess {
                requests.begin()
                refreshed = true
            }
        }
        runCurrent()
        requests.invalidate()
        val newDirectory = requests.begin()
        completion.complete(Result.success(Unit))
        job.join()
        assertFalse(refreshed)
        assertTrue(requests.isCurrent(newDirectory))
    }

    @Test
    fun lateCreationFailureCannotClearNewDirectoryLoadingState() = runTest {
        val requests = PickerRequestTracker()
        val completion = CompletableDeferred<Result<Unit>>()
        val creation = requests.begin()
        var loading = true
        var errorShown = false
        val job = launch {
            val result = requests.awaitCurrent(creation) { completion.await() } ?: return@launch
            result.onFailure {
                loading = false
                errorShown = true
            }
        }
        runCurrent()
        requests.begin()
        completion.complete(Result.failure(IllegalStateException("创建失败")))
        job.join()
        assertTrue(loading)
        assertFalse(errorShown)
    }

    @Test
    fun navigationAwayAndBackStillRejectsOldCreation() = runTest {
        val requests = PickerRequestTracker()
        val completion = CompletableDeferred<String>()
        val creation = requests.begin()
        var callback: String? = null
        val job = launch {
            callback = requests.awaitCurrent(creation) { completion.await() }
        }
        runCurrent()
        requests.begin()
        requests.begin()
        completion.complete("旧目录")
        job.join()
        assertEquals(null, callback)
    }

    @Test
    fun currentCreationCanRefreshAndReportFailure() = runTest {
        val requests = PickerRequestTracker()
        val success = requests.awaitCurrent(requests.begin()) { Result.success("新目录") }
        assertEquals("新目录", success?.getOrThrow())
        val failure = requests.awaitCurrent(requests.begin()) { Result.failure<Unit>(IllegalStateException("创建失败")) }
        assertTrue(failure?.isFailure == true)
    }

    @Test
    fun invalidatedCreationDoesNotStartRemoteOperation() = runTest {
        val requests = PickerRequestTracker()
        val creation = requests.begin()
        requests.invalidate()
        var started = false
        val result = requests.awaitCurrent(creation) {
            started = true
            Unit
        }
        assertEquals(null, result)
        assertFalse(started)
    }
}

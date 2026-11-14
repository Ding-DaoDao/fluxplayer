package com.fluxplayer.app.feature.videopicker.composables

import com.fluxplayer.app.core.model.WebDavResource
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ImageUrlLoaderTest {
    private val image = WebDavResource("picture.jpg", "/picture.jpg", false)

    @Test
    fun openingPreloadedPageSharesRequestAndShowsFailure() = runTest {
        val pending = CompletableDeferred<Pair<String, Map<String, String>>?>()
        var calls = 0
        val loader = ImageUrlLoader(this) {
            calls++
            pending.await()
        }
        loader.load(image)
        runCurrent()
        loader.load(image)
        pending.complete(null)
        runCurrent()
        assertEquals(1, calls)
        assertFalse(loader.loading.containsKey(image.path))
        assertTrue(loader.errors[image.path] == true)
    }

    @Test
    fun failedPageCanRetryAndReplaceErrorWithImage() = runTest {
        var calls = 0
        val loader = ImageUrlLoader(this) {
            calls++
            if (calls == 1) throw IllegalStateException("链接解析失败")
            "https://example.test/picture.jpg" to emptyMap()
        }
        loader.load(image)
        runCurrent()
        assertTrue(loader.errors[image.path] == true)
        loader.load(image, retry = true)
        runCurrent()
        assertEquals(2, calls)
        assertFalse(loader.errors.containsKey(image.path))
        assertFalse(loader.loading.containsKey(image.path))
        assertTrue(loader.urls.containsKey(image.path))
    }

    @Test
    fun imageDownloadFailureReResolvesUrlOnRetry() = runTest {
        var calls = 0
        val loader = ImageUrlLoader(this) {
            calls++
            "https://example.test/picture-$calls.jpg" to emptyMap()
        }
        loader.load(image)
        runCurrent()
        val first = checkNotNull(loader.urls[image.path])
        val firstRevision = loader.revision(image)
        loader.imageFailed(image, first, firstRevision)
        assertFalse(loader.urls.containsKey(image.path))
        assertTrue(loader.errors[image.path] == true)
        loader.load(image, retry = true)
        runCurrent()
        assertEquals(2, calls)
        assertEquals("https://example.test/picture-2.jpg", loader.urls[image.path]?.first)
        assertFalse(loader.errors.containsKey(image.path))
    }

    @Test
    fun lateImageFailureCannotDiscardNewlyResolvedResource() = runTest {
        var calls = 0
        val loader = ImageUrlLoader(this) {
            calls++
            "https://example.test/picture-$calls.jpg" to emptyMap()
        }
        loader.load(image)
        runCurrent()
        val old = checkNotNull(loader.urls[image.path])
        val oldRevision = loader.revision(image)
        loader.imageFailed(image, old, oldRevision)
        loader.load(image, retry = true)
        runCurrent()
        loader.imageFailed(image, old, oldRevision)
        assertEquals("https://example.test/picture-2.jpg", loader.urls[image.path]?.first)
        assertFalse(loader.errors.containsKey(image.path))
    }

    @Test
    fun oldFailureCannotDiscardRetryEvenWhenUrlIsUnchanged() = runTest {
        val loader = ImageUrlLoader(this) { "https://example.test/same.jpg" to emptyMap() }
        loader.load(image)
        runCurrent()
        val resource = checkNotNull(loader.urls[image.path])
        val oldRevision = loader.revision(image)
        loader.imageFailed(image, resource, oldRevision)
        loader.load(image, retry = true)
        runCurrent()
        loader.imageFailed(image, resource, oldRevision)
        assertTrue(loader.urls.containsKey(image.path))
        assertFalse(loader.errors.containsKey(image.path))
    }
}

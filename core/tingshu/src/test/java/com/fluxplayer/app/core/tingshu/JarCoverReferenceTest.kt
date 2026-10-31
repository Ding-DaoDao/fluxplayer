package com.fluxplayer.app.core.tingshu

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class JarCoverReferenceTest {
    @Test
    fun sameDirectoryInDifferentAccountsUsesDifferentImageCacheKeys() {
        val book = "aliyun://book?dir=01"
        val image = "https://images.example/a?sign=a%2Bb"
        val first = JarCoverReference.create(book, image, "account-a")
        val second = JarCoverReference.create(book, image, "account-b")
        assertNotEquals(first, second)
        assertEquals(book, JarCoverReference.bookUrl(first))
        assertEquals(image, JarCoverReference.fallback(first))
        assertEquals("account-a", JarCoverReference.scope(first))
    }

    @Test
    fun signedFallbackPreservesEncodedSlashesPlusAndQuerySeparators() {
        val book = "aliyun://book?file=01&name=书籍%2F01+A"
        val image = "https://images.example/a%2Fb?signature=a%2Bb%2Fc%3D&name=A+B#image"
        val reference = JarCoverReference.create(book, image)
        assertEquals(book, JarCoverReference.bookUrl(reference))
        assertEquals(image, JarCoverReference.fallback(reference))
    }

    @Test
    fun persistedLegacyReferencesRemainReadable() {
        val book = "aliyun://book?dir=01&name=书籍"
        assertEquals(book, JarCoverReference.bookUrl("jar-cover:$book"))
        assertNull(JarCoverReference.fallback("jar-cover:$book"))
    }

    @Test
    fun existingImageAddressesDoNotInvokeBookDetails() {
        listOf("file:///cache/image", "content://images/1", "https://images.example/cover").forEach {
            assertNull(JarCoverReference.bookUrl(it))
        }
    }
}

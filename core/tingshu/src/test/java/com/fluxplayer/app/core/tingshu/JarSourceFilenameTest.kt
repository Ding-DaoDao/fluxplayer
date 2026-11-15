package com.fluxplayer.app.core.tingshu

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class JarSourceFilenameTest {
    @Test
    fun preservesOriginalEntryAndHandlesExtensionCaseAndOuterWhitespace() {
        for (name in listOf("sources_by_aliyun.jar", "sources_by_aliyun.JAR", "  sources_by_aliyun.jar  ")) {
            assertEquals("sources_by_aliyun", jarSourceEntry(name))
        }
    }

    @Test
    fun removesOnlyTrailingDownloadCounters() {
        for (name in listOf("sources_by_aliyun(1).jar", "sources_by_aliyun (2).jar", "sources_by_aliyun（12）.jar", "sources_by_aliyun (1)(2).JAR", "sources_by_aliyun (1) （2）.jar")) {
            assertEquals("sources_by_aliyun", jarSourceEntry(name))
        }
        assertEquals("sources_by_provider123", jarSourceEntry("sources_by_provider123(4).jar"))
    }

    @Test
    fun rejectsArbitraryRenamingAndUnsafeOrAmbiguousNames() {
        for (name in listOf("阿里云盘.jar", "sources_by_aliyun-final.jar", "sources_by_aliyun(backup).jar", "sources_by_aliyun(1).jar.exe", "../sources_by_aliyun.jar", "sources_by_aliyun.jar.jar", "(1).jar", "sources_by_aliyun（1).jar")) {
            val result = runCatching { jarSourceEntry(name) }
            assertTrue(name, result.isFailure)
            assertTrue(result.exceptionOrNull()!!.message!!.contains(name))
        }
    }
}

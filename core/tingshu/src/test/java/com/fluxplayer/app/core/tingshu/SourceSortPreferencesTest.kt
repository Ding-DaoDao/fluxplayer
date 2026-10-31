package com.fluxplayer.app.core.tingshu

import org.junit.Assert.assertEquals
import org.junit.Test

class SourceSortPreferencesTest {
    @Test
    fun nestedOverridesRestoreOuterSortEvenAfterFailure() {
        SourceHost.withPreferences(mapOf("pan123.sortMode" to "最新优先")) {
            assertEquals("最新优先", SourceHost.getString("pan123.sortMode", null))
            runCatching {
                SourceHost.withPreferences(mapOf("pan123.sortMode" to "大小 ↑")) {
                    assertEquals("大小 ↑", SourceHost.getString("pan123.sortMode", null))
                    error("模拟目录请求失败")
                }
            }
            assertEquals("最新优先", SourceHost.getString("pan123.sortMode", null))
        }
    }

    @Test
    fun concurrentSourceCallsKeepTheirOwnSort() {
        SourceHost.withPreferences(mapOf("quark.sortMode" to "名称 A-Z")) {
            var observed: String? = null
            val worker = Thread {
                SourceHost.withPreferences(mapOf("quark.sortMode" to "名称 Z-A")) {
                    observed = SourceHost.getString("quark.sortMode", null)
                }
            }
            worker.start()
            worker.join()
            assertEquals("名称 Z-A", observed)
            assertEquals("名称 A-Z", SourceHost.getString("quark.sortMode", null))
        }
    }
}

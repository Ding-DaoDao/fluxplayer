package com.fluxplayer.app.feature.videopicker.composables

import org.junit.Assert.assertEquals
import org.junit.Test

class CloudListSortTest {
    @Test
    fun changingFieldPreservesDirectionForEverySupportedSort() {
        for (field in listOf("name", "time", "size")) {
            for (direction in listOf("asc", "desc")) {
                val sorting = CloudListSort.fromKey("$field:$direction")
                for (target in listOf("name", "time", "size")) {
                    assertEquals("$target:$direction", sorting.withField(target))
                }
                assertEquals("$field:${if (direction == "asc") "desc" else "asc"}", sorting.reversedKey())
                assertEquals("$field:$direction", CloudListSort.fromKey(sorting.reversedKey()).reversedKey())
            }
        }
    }

    @Test
    fun unsupportedFieldFallsBackToName() {
        val sorting = CloudListSort.fromKey("unknown:desc")
        assertEquals("名称", sorting.label)
        assertEquals("name:asc", sorting.reversedKey())
    }
}

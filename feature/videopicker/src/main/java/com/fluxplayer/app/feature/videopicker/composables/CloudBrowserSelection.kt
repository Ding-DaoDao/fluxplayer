package com.fluxplayer.app.feature.videopicker.composables

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.fluxplayer.app.core.model.WebDavResource

/** 统一网盘列表的选择交互，支持批量接口的网盘继续使用原有完整目录全选逻辑。 */
internal class CloudBrowserSelection(private val batch: CloudBatchSelection?) {
    private var localSelected by mutableStateOf(emptySet<String>())
    val busy: Boolean get() = batch?.busy == true
    val count: Int get() = batch?.selected?.size ?: localSelected.size
    val active: Boolean get() = busy || count > 0

    fun contains(item: WebDavResource): Boolean = containsPath(item.path)

    fun containsPath(path: String): Boolean = batch?.selected?.containsKey(path) ?: (path in localSelected)

    fun toggle(item: WebDavResource) {
        if (busy) return
        if (batch != null) {
            batch.toggle(item)
        } else {
            localSelected = if (item.path in localSelected) localSelected - item.path else localSelected + item.path
        }
    }

    fun select(item: WebDavResource) {
        if (!contains(item)) toggle(item)
    }

    fun allSelected(items: List<WebDavResource>): Boolean = batch?.allSelected ?: (items.isNotEmpty() && items.all(::contains))

    fun toggleAll(items: List<WebDavResource>) {
        if (busy) return
        if (batch != null) {
            batch.toggleAll()
        } else {
            localSelected = if (allSelected(items)) emptySet() else items.map { it.path }.toSet()
        }
    }

    fun clear() {
        if (busy) return
        batch?.clear()
        localSelected = emptySet()
    }
}

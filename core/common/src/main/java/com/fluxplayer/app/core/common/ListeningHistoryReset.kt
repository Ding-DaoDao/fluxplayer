package com.fluxplayer.app.core.common

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** 删除时间同时用于屏蔽已排队的旧会话保存，避免清除后又写回旧进度。 */
object ListeningHistoryReset {
    private val changes = MutableStateFlow(0L)
    val revision = changes.asStateFlow()

    @Synchronized
    fun notifyChanged() {
        changes.value += 1
    }

    fun cutoff(context: Context, key: String): Long {
        val prefs = context.getSharedPreferences("listening_home", Context.MODE_PRIVATE)
        return maxOf(prefs.getLong("historyClearedAt", -1), prefs.getLong("removed.$key", -1), prefs.getLong("restoreBarrier.$key", -1))
    }

    fun record(context: Context, key: String?, now: Long) {
        val prefs = context.getSharedPreferences("listening_home", Context.MODE_PRIVATE)
        val editor = prefs.edit()
        if (key == null) {
            editor.putLong("historyClearedAt", now)
            prefs.all.keys.filter { it.startsWith("removed.") || it.startsWith("restored.") }.forEach(editor::remove)
        } else {
            editor.putLong("removed.$key", now)
            editor.remove("restored.$key")
        }
        check(editor.commit()) { "清除收听记录失败" }
        notifyChanged()
    }

    /** 恢复只豁免指定书籍的可见性；旧播放会话仍被独立的保存屏障拦截。 */
    fun restore(context: Context, keys: Set<String>, now: Long) {
        val prefs = context.getSharedPreferences("listening_home", Context.MODE_PRIVATE)
        val editor = prefs.edit()
        keys.forEach { key ->
            val barrier = maxOf(now, cutoff(context, key))
            editor.putLong("restored.$key", barrier + 1).putLong("restoreBarrier.$key", barrier)
        }
        check(editor.commit()) { "恢复收听记录可见性失败" }
    }

    fun accepts(playedAt: Long?, cutoff: Long): Boolean = cutoff < 0 || playedAt != null && playedAt > cutoff
}

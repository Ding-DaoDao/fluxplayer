package com.fluxplayer.app.feature.videopicker.composables

import android.view.KeyEvent
import android.webkit.WebView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** 登录页自行接管返回，不把 WebView 的退出交给 Activity 默认行为。 */
@Composable
internal fun CloudLoginNavigation(title: String, onBackToBrowse: (() -> Unit)?) {
    BackHandler(enabled = onBackToBrowse != null) { onBackToBrowse?.invoke() }
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (onBackToBrowse != null) {
            TextButton(onClick = onBackToBrowse) { Text("返回浏览") }
        }
        Text(title)
    }
}

/** 键盘或遥控器返回键也执行同一入口，按下一次只在抬起时退出一次。 */
internal fun WebView.routeLoginBackToBrowse(onBackToBrowse: (() -> Unit)?) {
    setOnKeyListener { _, code, event ->
        if (code != KeyEvent.KEYCODE_BACK || onBackToBrowse == null) {
            false
        } else {
            if (event.action == KeyEvent.ACTION_UP && !event.isCanceled) onBackToBrowse()
            true
        }
    }
}

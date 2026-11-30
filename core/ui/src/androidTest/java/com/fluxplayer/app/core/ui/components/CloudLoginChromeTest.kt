package com.fluxplayer.app.core.ui.components

import android.content.Context
import android.graphics.drawable.ColorDrawable
import android.view.View
import androidx.compose.ui.graphics.toArgb
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.fluxplayer.app.core.model.ThemePaletteStyle
import com.fluxplayer.app.core.ui.theme.mediaCustomColorScheme
import com.fluxplayer.app.core.ui.theme.mediaPage
import com.google.android.material.loadingindicator.LoadingIndicator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** 登录网页顶栏与播放缓冲共用同一套形状动画，这里确认原生视图能创建、测量并保留布局。 */
@RunWith(AndroidJUnit4::class)
class CloudLoginChromeTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Test
    fun loadingUsesShapeIndicatorInsteadOfHorizontalBar() = onMain {
        val chrome = chrome()
        val colors = mediaCustomColorScheme(0xFF7761EC.toInt(), ThemePaletteStyle.VIBRANT, dark = true, pureBlack = true)
        chrome.applyColors(colors)
        val loading = chrome.loading
        assertTrue("登录顶栏应使用形状加载动画", loading is LoadingIndicator)
        assertEquals(View.VISIBLE, loading.visibility)
        assertTrue((loading as LoadingIndicator).indicatorColor.contains(colors.primary.toArgb()))
        assertEquals(colors.mediaPage.toArgb(), (chrome.background as ColorDrawable).color)
        assertEquals(colors.onSurfaceVariant.toArgb(), chrome.status.currentTextColor)
        assertTrue(chrome.status.text.isNotBlank())
        // 主题属性解析失败时构造会直接抛异常，这里再确认尺寸不会被压成 0。
        chrome.measureAndLayout()
        assertTrue("加载动画应有可见尺寸", loading.width > 0 && loading.height > 0)
        assertEquals(loading.height, loading.width)
    }

    @Test
    fun hiddenLoadingKeepsRowHeightSoStatusTextDoesNotJump() = onMain {
        val chrome = chrome()
        chrome.measureAndLayout()
        val visibleHeight = chrome.measuredHeight
        chrome.loading.visibility = View.INVISIBLE
        chrome.measureAndLayout()
        assertEquals(visibleHeight, chrome.measuredHeight)
    }

    private fun chrome() = CloudLoginChrome(context, "阿里云盘", onBack = {}, onReload = {})

    private fun CloudLoginChrome.measureAndLayout() {
        measure(
            View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
        )
        layout(0, 0, measuredWidth, measuredHeight)
    }

    private fun onMain(block: () -> Unit) {
        InstrumentationRegistry.getInstrumentation().runOnMainSync(block)
    }

}

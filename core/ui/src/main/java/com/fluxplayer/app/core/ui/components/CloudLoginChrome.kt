package com.fluxplayer.app.core.ui.components

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.TextView
import androidx.appcompat.view.ContextThemeWrapper
import androidx.appcompat.widget.TooltipCompat
import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.core.view.ViewCompat
import com.fluxplayer.app.core.model.ApplicationPreferences
import com.fluxplayer.app.core.ui.R
import com.fluxplayer.app.core.ui.theme.mediaFloating
import com.fluxplayer.app.core.ui.theme.mediaPage
import com.fluxplayer.app.core.ui.theme.resolveMediaColorScheme
import com.google.android.material.loadingindicator.LoadingIndicator

/** 保持原生视图结构，避免登录网页再次进入 Compose 的背景采样和动画层。 */
class CloudLoginChrome(
    context: Context,
    providerName: String,
    onBack: () -> Unit,
    onReload: () -> Unit,
    backLabel: String = "返回浏览",
    subtitle: String = "官网账号登录",
) : LinearLayout(context) {
    private var appliedColors: ColorScheme? = null
    private val actionButtons = mutableListOf<ImageButton>()
    private val titleView: TextView
    private val subtitleView: TextView
    private val statusRow: LinearLayout
    val status: TextView

    /** 与内容区缓冲提示同一套形状动画，登录页不再使用横向细线。 */
    private val indicator: LoadingIndicator
    val loading: View get() = indicator
    private val more: ImageButton
    private var extraActions: List<Pair<String, () -> Unit>> = emptyList()

    init {
        orientation = VERTICAL
        val toolbar = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(72)
            setPadding(dp(12), dp(8), dp(12), dp(8))
        }
        toolbar.addView(action(R.drawable.ic_cloud_login_back, backLabel, onBack), LayoutParams(dp(48), dp(48)))
        titleView = TextView(context).apply {
            text = providerName
            textSize = 18f
            setTypeface(typeface, Typeface.BOLD)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            ViewCompat.setAccessibilityHeading(this, true)
        }
        subtitleView = TextView(context).apply {
            text = subtitle
            textSize = 12f
            setPadding(0, dp(2), 0, 0)
        }
        val heading = LinearLayout(context).apply {
            orientation = VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), 0, dp(8), 0)
            addView(titleView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
            addView(subtitleView)
        }
        toolbar.addView(heading, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        toolbar.addView(action(R.drawable.ic_cloud_login_refresh, "重新加载登录页", onReload), LayoutParams(dp(48), dp(48)))
        more = action(R.drawable.ic_cloud_login_more, "更多登录选项") {
            val light = (appliedColors?.mediaPage?.luminance() ?: 1f) > 0.5f
            val popupTheme = if (light) android.R.style.Theme_Material_Light else android.R.style.Theme_Material
            PopupMenu(ContextThemeWrapper(context, popupTheme), more).apply {
                extraActions.forEachIndexed { index, (label, _) -> menu.add(0, index, index, label) }
                setOnMenuItemClickListener { item ->
                    extraActions.getOrNull(item.itemId)?.second?.invoke()
                    true
                }
                show()
            }
        }
        more.visibility = GONE
        toolbar.addView(more, LayoutParams(dp(48), dp(48)))
        addView(toolbar, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        statusRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(44)
            setPadding(dp(12), dp(8), dp(14), dp(8))
        }
        // 形状动画需要读取 Material 主题属性，这里仅为指示器提供绘制形状，颜色跟随应用主题。
        indicator = LoadingIndicator(ContextThemeWrapper(context, R.style.Theme_Flux_LoadingSpinner)).apply {
            setContainerColor(Color.TRANSPARENT)
            setIndicatorSize(dp(18))
            contentDescription = null
        }
        statusRow.addView(loading, LayoutParams(dp(24), dp(24)).apply { rightMargin = dp(10) })
        status = TextView(context).apply {
            text = "正在加载官网登录页面…"
            textSize = 12f
            gravity = Gravity.CENTER_VERTICAL
            accessibilityLiveRegion = ACCESSIBILITY_LIVE_REGION_POLITE
        }
        statusRow.addView(status, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        addView(statusRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            setMargins(dp(16), 0, dp(16), dp(12))
        })
        applyColors(resolveMediaColorScheme(context, ApplicationPreferences()))
    }

    /** 只更新应用外框，不改变第三方登录网页的背景或网页主题。 */
    fun applyColors(colors: ColorScheme) {
        if (appliedColors === colors) return
        appliedColors = colors
        setBackgroundColor(colors.mediaPage.toArgb())
        titleView.setTextColor(colors.onSurface.toArgb())
        subtitleView.setTextColor(colors.onSurfaceVariant.toArgb())
        status.setTextColor(colors.onSurfaceVariant.toArgb())
        statusRow.background = rounded(colors.mediaFloating.toArgb(), 16)
        indicator.setIndicatorColor(colors.primary.toArgb())
        actionButtons.forEach { button ->
            button.imageTintList = ColorStateList.valueOf(colors.onSurface.toArgb())
            button.background = RippleDrawable(
                ColorStateList.valueOf(colors.primary.copy(alpha = 0.15f).toArgb()),
                rounded(colors.mediaFloating.toArgb(), 16),
                rounded(Color.WHITE, 16),
            )
        }
    }

    fun setExtraActions(actions: List<Pair<String, () -> Unit>>) {
        extraActions = actions
        more.visibility = if (actions.isEmpty()) GONE else VISIBLE
    }

    private fun action(icon: Int, label: String, onClick: () -> Unit) = ImageButton(context).apply {
        setImageResource(icon)
        contentDescription = label
        setPadding(dp(13), dp(13), dp(13), dp(13))
        actionButtons.add(this)
        setOnClickListener { onClick() }
        TooltipCompat.setTooltipText(this, label)
    }

    private fun rounded(color: Int, radius: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radius).toFloat()
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
}

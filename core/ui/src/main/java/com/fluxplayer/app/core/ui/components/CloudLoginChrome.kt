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
import androidx.core.view.ViewCompat
import com.fluxplayer.app.core.ui.R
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
    private val primary = Color.rgb(52, 130, 255)
    private val ink = Color.rgb(26, 32, 44)
    private val secondary = Color.rgb(105, 116, 135)

    val status: TextView

    /** 与内容区缓冲提示同一套形状动画，登录页不再使用横向细线。 */
    val loading: View
    private lateinit var more: ImageButton
    private var extraActions: List<Pair<String, () -> Unit>> = emptyList()

    init {
        orientation = VERTICAL
        setBackgroundColor(Color.WHITE)
        val toolbar = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(72)
            setPadding(dp(12), dp(8), dp(12), dp(8))
        }
        toolbar.addView(action(R.drawable.ic_cloud_login_back, backLabel, onBack), LayoutParams(dp(48), dp(48)))
        val heading = LinearLayout(context).apply {
            orientation = VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), 0, dp(8), 0)
            addView(TextView(context).apply {
                text = providerName
                textSize = 18f
                setTextColor(ink)
                setTypeface(typeface, Typeface.BOLD)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                ViewCompat.setAccessibilityHeading(this, true)
            }, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
            addView(TextView(context).apply {
                text = subtitle
                textSize = 12f
                setTextColor(secondary)
                setPadding(0, dp(2), 0, 0)
            })
        }
        toolbar.addView(heading, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        toolbar.addView(action(R.drawable.ic_cloud_login_refresh, "重新加载登录页", onReload), LayoutParams(dp(48), dp(48)))
        more = action(R.drawable.ic_cloud_login_more, "更多登录选项") {
            PopupMenu(context, more).apply {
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

        val statusRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(44)
            setPadding(dp(12), dp(8), dp(14), dp(8))
            background = rounded(Color.rgb(241, 246, 255), 12)
        }
        // 形状动画需要读取 Material 主题属性，这里只为这个视图套一层主题，登录页本身仍是浅色原生窗口。
        loading = LoadingIndicator(ContextThemeWrapper(context, R.style.Theme_Flux_LoadingSpinner)).apply {
            setIndicatorColor(primary)
            setContainerColor(Color.TRANSPARENT)
            setIndicatorSize(dp(18))
            contentDescription = null
        }
        statusRow.addView(loading, LayoutParams(dp(24), dp(24)).apply { rightMargin = dp(10) })
        status = TextView(context).apply {
            text = "正在加载官网登录页面…"
            textSize = 12f
            setTextColor(Color.rgb(70, 96, 137))
            gravity = Gravity.CENTER_VERTICAL
            accessibilityLiveRegion = ACCESSIBILITY_LIVE_REGION_POLITE
        }
        statusRow.addView(status, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        addView(statusRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            setMargins(dp(16), 0, dp(16), dp(12))
        })
    }

    fun setExtraActions(actions: List<Pair<String, () -> Unit>>) {
        extraActions = actions
        more.visibility = if (actions.isEmpty()) GONE else VISIBLE
    }

    private fun action(icon: Int, label: String, onClick: () -> Unit) = ImageButton(context).apply {
        setImageResource(icon)
        imageTintList = ColorStateList.valueOf(ink)
        contentDescription = label
        setPadding(dp(13), dp(13), dp(13), dp(13))
        background = RippleDrawable(
            ColorStateList.valueOf(Color.argb(28, 52, 130, 255)),
            rounded(Color.rgb(245, 247, 251), 16),
            rounded(Color.WHITE, 16),
        )
        setOnClickListener { onClick() }
        TooltipCompat.setTooltipText(this, label)
    }

    private fun rounded(color: Int, radius: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radius).toFloat()
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
}

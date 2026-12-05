package com.playhm.android.core.designsystem.view

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.util.AttributeSet
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.dynamicanimation.animation.SpringAnimation
import androidx.dynamicanimation.animation.SpringForce
import com.playhm.android.core.designsystem.R
import com.playhm.android.core.designsystem.theme.PlayHmThemeManager
import com.playhm.android.core.model.MainTab

/**
 * Floating Liquid-Glass bottom pill navigation bar with Spring-animated sliding active capsule
 * (1:1 parity with `AppShell` bottom tab bar in `next-play-hm`).
 */
class SpringBottomNavBar @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : FrameLayout(context, attrs, defStyleAttr) {

    data class TabSpec(
        val tab: MainTab,
        val iconRes: Int,
        val labelRes: Int,
    )

    private val activePill = View(context)
    private val tabsRow = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }

    private val specs: List<TabSpec> = listOf(
        TabSpec(MainTab.HOME, R.drawable.ic_tab_article, R.string.tab_home),
        TabSpec(MainTab.PROJECT, R.drawable.ic_tab_project, R.string.tab_project),
        TabSpec(MainTab.OFFICIAL, R.drawable.ic_tab_account, R.string.tab_official),
        TabSpec(MainTab.SYSTEM, R.drawable.ic_tab_system, R.string.tab_system),
        TabSpec(MainTab.MINE, R.drawable.ic_tab_mine, R.string.tab_mine),
    )

    private val iconViews = mutableListOf<ImageView>()
    private val labelViews = mutableListOf<TextView>()
    private var selectedIndex: Int = 0
    private var pillSpring: SpringAnimation? = null
    private var onTabSelectedListener: ((MainTab) -> Unit)? = null

    init {
        setBackgroundResource(R.drawable.bg_bottom_bar)
        val pad = dp(5)
        setPadding(pad, pad, pad, pad)
        elevation = dp(8).toFloat()

        activePill.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(999).toFloat()
            setColor(PlayHmThemeManager.resolveAttrColor(context, R.attr.palPill))
        }
        addView(activePill, LayoutParams(0, LayoutParams.MATCH_PARENT))
        addView(tabsRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))

        specs.forEachIndexed { idx, spec ->
            val cell = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                isClickable = true
                isFocusable = true
                layoutParams = LinearLayout.LayoutParams(0, LayoutParams.MATCH_PARENT, 1f)
                setOnClickListener {
                    selectTab(spec.tab, animate = true, dispatch = true)
                }
            }
            val icon = ImageView(context).apply {
                setImageResource(spec.iconRes)
                contentDescription = context.getString(spec.labelRes)
                layoutParams = LinearLayout.LayoutParams(dp(22), dp(22))
            }
            val label = TextView(context).apply {
                setText(spec.labelRes)
                textSize = 11f
                maxLines = 1
                setPadding(0, dp(2), 0, 0)
            }
            iconViews += icon
            labelViews += label
            cell.addView(icon)
            cell.addView(label)
            tabsRow.addView(cell)
        }
        refreshTabVisuals()
    }

    fun setOnTabSelectedListener(listener: (MainTab) -> Unit) {
        onTabSelectedListener = listener
    }

    fun selectTab(tab: MainTab, animate: Boolean = true, dispatch: Boolean = false) {
        val index = specs.indexOfFirst { it.tab == tab }.coerceAtLeast(0)
        val changed = index != selectedIndex
        selectedIndex = index
        refreshTabVisuals()
        positionPill(animate = animate)
        if (dispatch && changed) {
            onTabSelectedListener?.invoke(tab)
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        post { positionPill(animate = false) }
    }

    private fun refreshTabVisuals() {
        val activeColor = PlayHmThemeManager.resolveAttrColor(context, R.attr.palAccent)
        val inactiveColor = PlayHmThemeManager.resolveAttrColor(context, R.attr.palTextSecondary)
        for (i in specs.indices) {
            val active = i == selectedIndex
            val tint = if (active) activeColor else inactiveColor
            iconViews[i].imageTintList = ColorStateList.valueOf(tint)
            iconViews[i].animate()
                .scaleX(if (active) 1.08f else 1f)
                .scaleY(if (active) 1.08f else 1f)
                .setDuration(180L)
                .start()
            labelViews[i].setTextColor(tint)
            labelViews[i].paint.isFakeBoldText = active
        }
    }

    private fun positionPill(animate: Boolean) {
        val count = specs.size
        if (count == 0 || tabsRow.width <= 0) return
        val slotW = tabsRow.width / count
        val lp = activePill.layoutParams as LayoutParams
        if (lp.width != slotW || lp.height != tabsRow.height) {
            lp.width = slotW
            lp.height = tabsRow.height
            activePill.layoutParams = lp
        }
        val targetX = (selectedIndex * slotW).toFloat()
        pillSpring?.cancel()
        if (!animate) {
            activePill.translationX = targetX
        } else {
            pillSpring = SpringAnimation(activePill, SpringAnimation.TRANSLATION_X, targetX).apply {
                spring = SpringForce(targetX).apply {
                    stiffness = 430f
                    dampingRatio = 0.76f
                }
                start()
            }
        }
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density + 0.5f).toInt()
}

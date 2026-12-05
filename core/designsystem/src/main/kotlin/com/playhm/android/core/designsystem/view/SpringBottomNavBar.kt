package com.playhm.android.core.designsystem.view

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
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
import kotlin.math.roundToInt

/**
 * Floating Liquid-Glass bottom pill navigation bar with Spring-animated sliding active capsule
 * (1:1 parity with `AppShell` bottom tab bar in `next-play-hm`).
 *
 * Alignment & geometry guarantees:
 * 1. Every tab cell uses horizontal & vertical `Gravity.CENTER` with an explicit `match_parent`
 *    single-line centered `TextView` (`includeFontPadding = false`), ensuring 1-char (`我`),
 *    2-char (`博文`/`项目`/`体系`), and 3-char (`公众号`) labels stay strictly aligned on both
 *    the horizontal center axis of the 22dp icon and the vertical baseline across all 5 tabs.
 * 2. Every vector icon uses `ScaleType.FIT_CENTER` inside a centered 22dp box.
 * 3. `positionPill` reads exact child cell `[left, width]` bounds (`cell.left` / `cell.width`)
 *    during `onLayout` instead of integer division (`tabsRow.width / count`), eliminating
 *    rightward cumulative pixel drift on the 4th/5th tabs and centering the active capsule
 *    to the exact sub-pixel midpoint of the selected icon + label column.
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

    private val cellViews = mutableListOf<LinearLayout>()
    private val iconViews = mutableListOf<ImageView>()
    private val labelViews = mutableListOf<TextView>()
    private var selectedIndex: Int = 0
    private var pillSpring: SpringAnimation? = null
    private var pillInitialized: Boolean = false
    private var onTabSelectedListener: ((MainTab) -> Unit)? = null

    init {
        setBackgroundResource(R.drawable.bg_bottom_bar)
        val pad = dp(4)
        setPadding(pad, pad, pad, pad)
        clipToPadding = false
        elevation = dp(8).toFloat()

        activePill.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(999).toFloat()
            setColor(PlayHmThemeManager.resolveAttrColor(context, R.attr.palPill))
        }
        addView(activePill, LayoutParams(0, LayoutParams.MATCH_PARENT))
        addView(tabsRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))

        specs.forEach { spec ->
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
                scaleType = ImageView.ScaleType.FIT_CENTER
                contentDescription = context.getString(spec.labelRes)
                layoutParams = LinearLayout.LayoutParams(dp(22), dp(22)).apply {
                    gravity = Gravity.CENTER_HORIZONTAL
                }
            }
            val label = TextView(context).apply {
                setText(spec.labelRes)
                gravity = Gravity.CENTER
                textAlignment = View.TEXT_ALIGNMENT_CENTER
                includeFontPadding = false
                textSize = 11f
                maxLines = 1
                isSingleLine = true
                ellipsize = TextUtils.TruncateAt.END
                layoutParams = LinearLayout.LayoutParams(
                    LayoutParams.MATCH_PARENT,
                    LayoutParams.WRAP_CONTENT,
                ).apply {
                    topMargin = dp(3)
                    gravity = Gravity.CENTER_HORIZONTAL
                }
            }
            cellViews += cell
            iconViews += icon
            labelViews += label
            cell.addView(icon)
            cell.addView(label)
            tabsRow.addView(cell)
        }
        refreshTabVisuals(animateIcons = false)
    }

    fun setOnTabSelectedListener(listener: (MainTab) -> Unit) {
        onTabSelectedListener = listener
    }

    fun refreshLocalizedLabels() {
        specs.forEachIndexed { idx, spec ->
            iconViews.getOrNull(idx)?.contentDescription = context.getString(spec.labelRes)
            labelViews.getOrNull(idx)?.setText(spec.labelRes)
        }
    }

    fun selectTab(tab: MainTab, animate: Boolean = true, dispatch: Boolean = false) {
        val index = specs.indexOfFirst { it.tab == tab }.coerceAtLeast(0)
        val changed = index != selectedIndex
        selectedIndex = index
        refreshTabVisuals(animateIcons = animate)
        positionPill(animate = animate && pillInitialized)
        if (dispatch && changed) {
            onTabSelectedListener?.invoke(tab)
        }
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        syncPillBoundsAndPosition(animate = false)
    }

    private fun refreshTabVisuals(animateIcons: Boolean) {
        val activeColor = PlayHmThemeManager.resolveAttrColor(context, R.attr.palAccent)
        val inactiveColor = PlayHmThemeManager.resolveAttrColor(context, R.attr.palTextSecondary)
        for (i in specs.indices) {
            val active = i == selectedIndex
            val tint = if (active) activeColor else inactiveColor
            val targetScale = if (active) 1.06f else 1f
            iconViews[i].imageTintList = ColorStateList.valueOf(tint)
            iconViews[i].animate().cancel()
            if (animateIcons) {
                iconViews[i].animate()
                    .scaleX(targetScale)
                    .scaleY(targetScale)
                    .setDuration(180L)
                    .start()
            } else {
                iconViews[i].scaleX = targetScale
                iconViews[i].scaleY = targetScale
            }
            labelViews[i].setTextColor(tint)
            labelViews[i].setTypeface(null, if (active) Typeface.BOLD else Typeface.NORMAL)
        }
    }

    private fun syncPillBoundsAndPosition(animate: Boolean) {
        val targetCell = cellViews.getOrNull(selectedIndex) ?: return
        val cellWidth = targetCell.width
        val rowHeight = tabsRow.height
        if (cellWidth <= 0 || rowHeight <= 0) return

        // Match exact laid-out cell width & height so active capsule never drifts from icon+label center
        if (activePill.width != cellWidth || activePill.height != rowHeight) {
            val lp = activePill.layoutParams as LayoutParams
            lp.width = cellWidth
            lp.height = rowHeight
            activePill.layoutParams = lp
            activePill.measure(
                MeasureSpec.makeMeasureSpec(cellWidth, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(rowHeight, MeasureSpec.EXACTLY),
            )
            activePill.layout(
                paddingLeft,
                paddingTop,
                paddingLeft + cellWidth,
                paddingTop + rowHeight,
            )
        }

        val targetX = targetCell.left.toFloat()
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
        pillInitialized = true
    }

    private fun positionPill(animate: Boolean) {
        if (tabsRow.width <= 0 || cellViews.getOrNull(selectedIndex)?.width ?: 0 <= 0) {
            requestLayout()
            return
        }
        syncPillBoundsAndPosition(animate = animate)
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).roundToInt()
}

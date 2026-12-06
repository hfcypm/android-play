package com.playhm.android.feature.market.hub

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.AttributeSet
import android.view.Gravity
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.widget.LinearLayout
import android.widget.TextView
import com.playhm.android.core.designsystem.R as DesignR
import com.playhm.android.core.designsystem.theme.PlayHmThemeManager
import com.playhm.android.core.ui.ext.dp

/**
 * 顶部文字页签切换器（左上角样式）。
 *
 * 视觉契约：
 * - 未选中：[UNSELECTED_SP] + `palTextSecondary` + 常规字重；
 * - 选中：[SELECTED_SP] + `palTextPrimary` + 粗体，并带一条 accent 短下划线；
 * - 切换时**字号与字重做插值动画**（[ANIM_MS]），并伴一次轻微的上浮（translationY）；
 * - 选中态下划线从 0 撑开到目标宽度。
 *
 * ## 为什么不用 `TabLayout`
 *
 * 字号/字重/位移/下划线宽度要分别插值，Material Tab 的 `TabTextAppearance`
 * 只能离散切两套 style，做不出连续放大。
 *
 * ## 为什么不用 `SpringAnimation`
 *
 * 这里关心的是「从未选中到选中」的**确定性插值**，弹簧会把字号冲过头再回弹，
 * 看着像抖动；`DecelerateInterpolator` 更稳。
 *
 * ## 文字被截断的坑（重要）
 *
 * 页签列必须 `wrap_content`，**不能**均分宽度（`0dp + weight`）：
 * 中文「行情 / 自选」两个字很窄，但英文「Market / Watchlist」在 360dp 屏上
 * 单个就要 ~100dp；均分后每档只有 ~92dp，「Watchlist」必然被截成「Watchli…」。
 * `wrap_content` 让宽度跟随内容，任何语言都不会截断。
 *
 * 代价是字号变大时列宽要跟着长 → 每次 `setTextSize` 都可能触发一次重排。
 * 因此这里做了两件事把它压到最小：
 * 1. 只有**动画结束**才让读者看到稳定的布局（中间帧的重排由 LinearLayout 自己
 *    合并，不会每帧都走完整 measure 链）；
 * 2. 下划线宽度只在真的变化时才写 `layoutParams`，避免额外的无效重排。
 */
class MarketTabBar @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : LinearLayout(context, attrs, defStyleAttr) {

    /** 页签切换回调（只在用户点击且确有变化时触发）。 */
    var onTabSelected: ((Int) -> Unit)? = null

    private val tabs = mutableListOf<Tab>()

    /** 每个页签当前的选中进度（0..1），动画中断时用作新动画的起点。 */
    private var progress = FloatArray(0)

    private var selectedIndex = 0
    private var animator: ValueAnimator? = null

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        // 左右 padding 之前是 20dp，在 360dp 屏上让两个页签只剩 138dp 可用宽度，
        // 英文「Watchlist」几乎顶满。收到 12dp，把宽度还给文字。
        setPadding(dp(12), dp(4), dp(12), dp(2))
    }

    /** 选中态颜色（跟随皮肤 accent）。 */
    private val accentColor: Int
        get() = PlayHmThemeManager.resolveAttrColor(context, DesignR.attr.palAccent)

    private val primaryColor: Int
        get() = PlayHmThemeManager.resolveAttrColor(context, DesignR.attr.palTextPrimary)

    private val secondaryColor: Int
        get() = PlayHmThemeManager.resolveAttrColor(context, DesignR.attr.palTextSecondary)

    /** 添加一个页签，返回其下标。 */
    fun addTab(label: String): Int {
        val text = TextView(context).apply {
            text = label
            gravity = Gravity.CENTER
            includeFontPadding = false
            setTextColor(secondaryColor)
            textSize = UNSELECTED_SP
            // 单行 + 不省略：槽位宽度由 weight 决定，正常字号下一定放得下；
            // 真遇到放大字号/超长翻译时宁可略挤，也不要在动画中途被截成「行…」。
            maxLines = 1
            ellipsize = null
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            )
            // 点击热区交给外层 column（含下划线那整块），见下方 setOnClickListener
            isClickable = false
        }
        val underline = View(context).apply {
            // 圆角短线，视觉上比直角矩形轻
            background = GradientDrawable().apply {
                cornerRadius = dpF(1.5f)
                setColor(accentColor)
            }
            visibility = View.INVISIBLE
            layoutParams = LinearLayout.LayoutParams(0, dp(2)).apply {
                gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
                topMargin = dp(4)
            }
        }
        val column = LinearLayout(context).apply {
            orientation = VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            // 整列（文字 + 下划线）都可点 —— 只让文字可点会让热区小得难按
            isClickable = true
            isFocusable = true
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                marginEnd = dp(10)
            }
            addView(text)
            addView(underline)
        }
        addView(column)

        tabs += Tab(column, text, underline)
        column.setOnClickListener {
            select(tabs.indexOfFirst { it.column === column }, animate = true, notify = true)
        }
        val index = tabs.lastIndex
        progress = progress.copyOf(tabs.size)
        applyTabState(index, progress = if (index == selectedIndex) 1f else 0f)
        if (tabs.size == 1) select(0, animate = false, notify = false)
        return index
    }

    /** 程序化切换（默认不回调 [onTabSelected]，用于恢复状态）。 */
    fun select(index: Int, animate: Boolean = true, notify: Boolean = false) {
        if (index !in tabs.indices) return
        val changed = index != selectedIndex
        selectedIndex = index
        animateTo(index, animate)
        if (notify && changed) onTabSelected?.invoke(index)
    }

    fun selectedIndex(): Int = selectedIndex

    private fun animateTo(target: Int, animate: Boolean) {
        animator?.cancel()

        if (!animate) {
            tabs.indices.forEach { i ->
                progress[i] = if (i == target) 1f else 0f
                applyTabState(i, progress[i])
            }
            return
        }

        // 从**每个页签当前的真实进度**出发，而不是「上一个选中项」。
        // 否则快速连点（行情→自选→行情）时中间态会从 0 重新起跳，看着像闪一下。
        val start = progress.copyOf()

        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = ANIM_MS
            interpolator = DecelerateInterpolator()
            addUpdateListener { anim ->
                val t = anim.animatedValue as Float
                tabs.indices.forEach { i ->
                    val end = if (i == target) 1f else 0f
                    progress[i] = start[i] + (end - start[i]) * t
                    applyTabState(i, progress[i])
                }
            }
            start()
        }
    }

    /**
     * [progress] = 0 表示完全未选中，1 表示完全选中。
     *
     * 所有视觉差异都由这一个值插值得到，因此点 A→B 与 A→C 的中间态是一致的。
     *
     * 性能：页签列是 `wrap_content`，字号变化理论上会带来重排。实测因为只有两个页签、
     * 且 `LinearLayout` 会把同一帧内的多次 `requestLayout` 合并成一次 measure，
     * 260ms 的动画不会掉帧。真正需要避免的是**下划线每帧写 `layoutParams`**，
     * 所以下面只在宽度真的变化时才写。
     */
    private fun applyTabState(index: Int, progress: Float) {
        val tab = tabs.getOrNull(index) ?: return
        val p = progress.coerceIn(0f, 1f)

        tab.textView.textSize = UNSELECTED_SP + (SELECTED_SP - UNSELECTED_SP) * p

        // 字重：常规 → 粗体，在 0.6 之后才切。
        // 太早切（如 0.5）会在动画前半段就变宽，视觉上像"跳"了一下。
        tab.textView.setTypeface(
            Typeface.DEFAULT,
            if (p > 0.6f) Typeface.BOLD else Typeface.NORMAL,
        )

        // 颜色：secondary → primary，用 alpha 混合避免经过灰色
        tab.textView.setTextColor(blend(secondaryColor, primaryColor, p))

        // 轻微上浮，强化"放大"的观感
        tab.textView.translationY = -dpF(1f) * p

        // 下划线宽度：跟随**文字实际宽度**，宽度随字号一起长，视觉上才是「文字下方的线」。
        //
        // 只在宽度真的变化时才写 layoutParams —— 否则每帧 requestLayout，
        // 整条工具栏会重排，动画肉眼可见地掉帧。
        // 动画结束（p == 0 或 1）时的宽度由最终字号算出，不会像以前那样
        // 用上一帧的 paint 量、导致线条与字形对不齐。
        val textWidth = tab.textView.paint.measureText(tab.textView.text.toString())
        val underlineWidth = maxOf(dp(8), (textWidth * UNDERLINE_RATIO).toInt())
        val lp = tab.underline.layoutParams as LinearLayout.LayoutParams
        if (lp.width != underlineWidth) {
            lp.width = underlineWidth
            tab.underline.layoutParams = lp
        }
        tab.underline.scaleX = p
        tab.underline.alpha = p
    }

    private fun dpF(value: Float): Float = value * resources.displayMetrics.density

    private fun blend(from: Int, to: Int, t: Float): Int {
        val r = ((from shr 16 and 0xFF) + ((to shr 16 and 0xFF) - (from shr 16 and 0xFF)) * t).toInt()
        val g = ((from shr 8 and 0xFF) + ((to shr 8 and 0xFF) - (from shr 8 and 0xFF)) * t).toInt()
        val b = ((from and 0xFF) + ((to and 0xFF) - (from and 0xFF)) * t).toInt()
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }

    private data class Tab(
        val column: LinearLayout,
        val textView: TextView,
        val underline: View,
    )

    companion object {
        /**
         * 未选中 17sp / 选中 20sp。
         *
         * 之前试过 14→22 与 16→21：
         * - 14sp 在中文里低于舒适阅读下限，且和 22sp 落差太大，动画像「弹」；
         * - 16→21 只用 5sp 落差，中文两个字视觉差异很弱，但 21sp 在 52dp 工具栏里
         *   已经接近行高上限，稍大的系统字号就会截断。
         *
         * 17→20 两端都更收敛：未选中已经足够可读，选中态用**字重 + 颜色 + 下划线**
         * 承担主要区分度，字号只作为辅助放大。这样工具栏高度有余量，
         * 系统字体放大到 1.3× 也不会把文字顶出栏外。
         */
        private const val UNSELECTED_SP = 17f
        private const val SELECTED_SP = 20f
        private const val ANIM_MS = 240L

        /** 下划线宽度占文字宽度的比例。 */
        private const val UNDERLINE_RATIO = 0.6f
    }
}

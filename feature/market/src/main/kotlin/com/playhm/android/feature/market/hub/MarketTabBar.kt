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
import androidx.core.view.isVisible
import com.playhm.android.core.designsystem.R as DesignR
import com.playhm.android.core.designsystem.theme.PlayHmThemeManager
import com.playhm.android.core.ui.ext.dp

/**
 * 顶部文字页签切换器（左上角样式）。
 *
 * 视觉契约：
 * - 未选中：`14sp` + `palTextSecondary` + 常规字重；
 * - 选中：`22sp` + `palTextPrimary` + 粗体，并带一条 accent 短下划线；
 * - 切换时**字号与字重做插值动画**（[ANIM_MS]），并伴一次轻微的上浮（translationY）→ 有"放大"的观感；
 * - 选中态下划线从 0 撑开到目标宽度。
 *
 * 为什么不用 `TabLayout`：字号/字重/位移/下划线宽度要分别插值，Material Tab 的
 * `TabTextAppearance` 只能离散切两套 style，做不出连续放大。
 *
 * 为什么不用 `SpringAnimation`（项目里 `SharedWidgets` 用过）：这里关心的是"从 14 到 22"
 * 的**确定性插值**，弹簧会把字号冲过头再回弹，看着像抖动；`DecelerateInterpolator` 更稳。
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
        setPadding(dp(20), dp(6), dp(20), dp(4))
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
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = dp(18)
            }
            // 点击热区交给外层 column（含下划线那整块），见下方 setOnClickListener
            isClickable = false
        }
        val underline = View(context).apply {
            setBackgroundColor(accentColor)
            // 圆角短线，视觉上比直角矩形轻
            background = GradientDrawable().apply {
                cornerRadius = dpF(1.5f)
                setColor(accentColor)
            }
            isVisible = false
            layoutParams = LinearLayout.LayoutParams(0, dp(2)).apply {
                gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
                topMargin = dp(5)
            }
        }
        val column = LinearLayout(context).apply {
            orientation = VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            // 整列（文字 + 下划线）都可点 —— 只让文字可点会让热区小得难按
            isClickable = true
            isFocusable = true
            addView(text)
            addView(underline)
        }
        addView(column)

        tabs += Tab(column, text, underline)
        column.setOnClickListener { select(tabs.indexOfFirst { it.column === column }, animate = true, notify = true) }
        val index = tabs.lastIndex
        progress = progress.copyOf(tabs.size)
        // 初始按未选中渲染；select() 会把第一个设成选中态
        applyTabState(index, progress = if (index == selectedIndex) 1f else 0f)
        if (tabs.size == 1) select(0, animate = false, notify = false)
        return index
    }

    /** 程序化切换（不回调 [onTabSelected]，用于恢复状态）。 */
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
     */
    private fun applyTabState(index: Int, progress: Float) {
        val tab = tabs.getOrNull(index) ?: return
        val p = progress.coerceIn(0f, 1f)

        // 字号：14sp → 22sp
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

        // 下划线：用 scaleX 而非改 width —— 每帧 requestLayout 会让整棵 Toolbar 重排，
        // 动画会肉眼可见地掉帧。scaleX 只触发重绘。
        val underlineWidth = maxOf(
            1,
            (tab.textView.paint.measureText(tab.textView.text.toString()) * UNDERLINE_RATIO).toInt(),
        )
        if (tab.underline.layoutParams.width != underlineWidth) {
            tab.underline.layoutParams = (tab.underline.layoutParams as LinearLayout.LayoutParams).apply {
                width = underlineWidth
            }
            tab.underline.requestLayout()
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
         * 未选中 16sp / 选中 21sp。
         *
         * 之前是 14→22：未选中偏小（14sp 在中文里低于舒适阅读下限），
         * 选中偏大（22sp 在 52dp 工具栏里会把行高压到极限，多语言/大字号无障碍下会截断）。
         * 16→21 的 5sp 差值仍然足够明显地"放大"，但两端都留了余量。
         */
        private const val UNSELECTED_SP = 16f
        private const val SELECTED_SP = 21f
        private const val ANIM_MS = 260L

        /** 下划线宽度占文字宽度的比例。 */
        private const val UNDERLINE_RATIO = 0.6f
    }
}

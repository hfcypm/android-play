package com.playhm.android.core.designsystem.view

import android.content.Context
import android.graphics.Canvas
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.core.view.NestedScrollingParent3
import androidx.core.view.NestedScrollingParentHelper
import androidx.core.view.ViewCompat
import androidx.core.widget.NestedScrollView
import androidx.recyclerview.widget.RecyclerView
import kotlin.math.abs

/**
 * Reusable container wrapper (`LiquidGlassBackdropHost`) that can wrap any screen content +
 * floating [LiquidGlassTabBar] in XML or code:
 *
 * 1. Automatically composites underlying background + page content into the [LiquidGlassTabBar]'s
 *    refraction sampler (excluding the bar itself so there is never self-feedback).
 * 2. Implements [NestedScrollingParent3] AND observes touch scroll deltas so ANY scrollable child
 *    (`RecyclerView`, `NestedScrollView`, `WebView`, custom `ViewPager2` pages, etc.) seamlessly
 *    drives fluid shrink-on-scroll-down and spring-expand-on-scroll-up (including fling momentum!)
 *    on [LiquidGlassTabBar] with zero boilerplate inside child Fragments.
 */
class LiquidGlassBackdropHost @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : FrameLayout(context, attrs, defStyleAttr), NestedScrollingParent3 {

    private val nestedParentHelper = NestedScrollingParentHelper(this)
    private var linkedTabBar: LiquidGlassTabBar<*>? = null
    internal var renderingBackdropCapture: Boolean = false

    private var lastTouchX: Float = 0f
    private var lastTouchY: Float = 0f
    private var touchStartedInTabBar: Boolean = false
    private var handledByNestedScrollThisGesture: Boolean = false
    private var accumulatedScrollDy: Float = 0f

    private val collapseDistancePx: Float = 22f * resources.displayMetrics.density
    private val expandDistancePx: Float = 14f * resources.displayMetrics.density

    /**
     * Explicitly links a [LiquidGlassTabBar]; if omitted, [LiquidGlassBackdropHost] automatically
     * discovers any direct or nested [LiquidGlassTabBar] child when attached/laid out.
     */
    fun bindTabBar(tabBar: LiquidGlassTabBar<*>?) {
        linkedTabBar = tabBar
        tabBar?.bindBackdropSource(this)
    }

    override fun onFinishInflate() {
        super.onFinishInflate()
        autoDiscoverTabBarIfNeeded()
    }

    override fun onViewAdded(child: View?) {
        super.onViewAdded(child)
        autoDiscoverTabBarIfNeeded()
    }

    private fun autoDiscoverTabBarIfNeeded() {
        if (linkedTabBar != null) return
        val found = findTabBarRecursive(this)
        if (found != null) {
            bindTabBar(found)
        }
    }

    private fun findTabBarRecursive(root: View): LiquidGlassTabBar<*>? {
        if (root is LiquidGlassTabBar<*>) return root
        if (root is ViewGroup) {
            for (i in 0 until root.childCount) {
                val match = findTabBarRecursive(root.getChildAt(i))
                if (match != null) return match
            }
        }
        return null
    }

    /**
     * When [LiquidGlassTabBar] samples this host for real-time refraction, skip drawing the
     * floating bar itself (and any transient transition overlay above it) so only pure underlying
     * backdrop & content cards are refracted through the liquid lens.
     */
    override fun drawChild(canvas: Canvas, child: View, drawingTime: Long): Boolean {
        if (renderingBackdropCapture && (child === linkedTabBar || child is LiquidGlassTabBar<*>)) {
            return false
        }
        return super.drawChild(canvas, child, drawingTime)
    }

    // =========================================================================================
    // NestedScrollingParent3: Exact Consumed Scroll + Fling Momentum Tracking
    // =========================================================================================

    override fun onStartNestedScroll(child: View, target: View, axes: Int, type: Int): Boolean =
        linkedTabBar?.autoCollapseOnScroll == true && (axes and ViewCompat.SCROLL_AXIS_VERTICAL) != 0

    override fun onNestedScrollAccepted(child: View, target: View, axes: Int, type: Int) {
        nestedParentHelper.onNestedScrollAccepted(child, target, axes, type)
    }

    override fun onStopNestedScroll(target: View, type: Int) {
        nestedParentHelper.onStopNestedScroll(target, type)
        if (type == ViewCompat.TYPE_TOUCH) {
            accumulatedScrollDy = 0f
        }
    }

    override fun onNestedPreScroll(target: View, dx: Int, dy: Int, consumed: IntArray, type: Int) = Unit

    override fun onNestedScroll(
        target: View,
        dxConsumed: Int,
        dyConsumed: Int,
        dxUnconsumed: Int,
        dyUnconsumed: Int,
        type: Int,
    ) {
        handleNestedVerticalScroll(target, dyConsumed)
    }

    override fun onNestedScroll(
        target: View,
        dxConsumed: Int,
        dyConsumed: Int,
        dxUnconsumed: Int,
        dyUnconsumed: Int,
        type: Int,
        consumed: IntArray,
    ) {
        handleNestedVerticalScroll(target, dyConsumed)
    }

    override fun getNestedScrollAxes(): Int = nestedParentHelper.nestedScrollAxes

    private fun handleNestedVerticalScroll(target: View, dyConsumed: Int) {
        val bar = linkedTabBar ?: return
        if (!bar.autoCollapseOnScroll || bar.visibility != View.VISIBLE) return
        handledByNestedScrollThisGesture = true
        if (!target.canScrollVertically(-1)) {
            accumulatedScrollDy = 0f
            if (bar.isCollapsed) {
                bar.setCollapsed(false, animate = true)
            }
            return
        }
        if (dyConsumed == 0) return
        applyScrollDelta(bar, dyConsumed.toFloat())
    }

    // =========================================================================================
    // Fallback Touch Observation (for non-nested-scrolling ScrollViews / WebViews)
    // =========================================================================================

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        val bar = linkedTabBar
        if (bar != null && bar.autoCollapseOnScroll && bar.visibility == View.VISIBLE) {
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    lastTouchX = ev.x
                    lastTouchY = ev.y
                    accumulatedScrollDy = 0f
                    handledByNestedScrollThisGesture = false
                    touchStartedInTabBar = isPointInsideView(ev.rawX, ev.rawY, bar)
                }
                MotionEvent.ACTION_MOVE -> {
                    if (!touchStartedInTabBar && !handledByNestedScrollThisGesture) {
                        val dx = ev.x - lastTouchX
                        val dy = ev.y - lastTouchY
                        lastTouchX = ev.x
                        lastTouchY = ev.y
                        val contentDy = -dy
                        if (abs(contentDy) > abs(dx) * 1.15f) {
                            if (isVisibleScrollableAtTop(this, bar)) {
                                accumulatedScrollDy = 0f
                                if (bar.isCollapsed) bar.setCollapsed(false, animate = true)
                            } else {
                                applyScrollDelta(bar, contentDy)
                            }
                        }
                    } else {
                        lastTouchX = ev.x
                        lastTouchY = ev.y
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    touchStartedInTabBar = false
                    handledByNestedScrollThisGesture = false
                    accumulatedScrollDy = 0f
                }
            }
        }
        return super.dispatchTouchEvent(ev)
    }

    private fun applyScrollDelta(bar: LiquidGlassTabBar<*>, contentDy: Float) {
        if ((contentDy > 0f && accumulatedScrollDy < 0f) || (contentDy < 0f && accumulatedScrollDy > 0f)) {
            accumulatedScrollDy = 0f
        }
        accumulatedScrollDy += contentDy
        if (accumulatedScrollDy >= collapseDistancePx && !bar.isCollapsed) {
            accumulatedScrollDy = 0f
            bar.setCollapsed(true, animate = true)
        } else if (accumulatedScrollDy <= -expandDistancePx && bar.isCollapsed) {
            accumulatedScrollDy = 0f
            bar.setCollapsed(false, animate = true)
        }
    }

    private fun isVisibleScrollableAtTop(root: View, exclude: View): Boolean {
        val res = findVisibleScrollableTopState(root, exclude)
        return res ?: false
    }

    private fun findVisibleScrollableTopState(root: View, exclude: View): Boolean? {
        if (root === exclude || root.visibility != View.VISIBLE || !root.isShown) return null
        if (root is RecyclerView || root is NestedScrollView) {
            return !root.canScrollVertically(-1)
        }
        if (root is ViewGroup) {
            for (i in 0 until root.childCount) {
                val res = findVisibleScrollableTopState(root.getChildAt(i), exclude)
                if (res != null) return res
            }
        }
        return null
    }

    private fun isPointInsideView(rawX: Float, rawY: Float, view: View): Boolean {
        val loc = IntArray(2)
        view.getLocationOnScreen(loc)
        return rawX >= loc[0] && rawX <= loc[0] + view.width &&
            rawY >= loc[1] && rawY <= loc[1] + view.height
    }
}

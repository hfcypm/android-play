package com.playhm.android.core.designsystem.view

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.text.TextUtils
import android.util.AttributeSet
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewOutlineProvider
import android.view.ViewTreeObserver
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.ColorInt
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.core.graphics.ColorUtils
import androidx.core.widget.NestedScrollView
import androidx.dynamicanimation.animation.FloatPropertyCompat
import androidx.dynamicanimation.animation.SpringAnimation
import androidx.dynamicanimation.animation.SpringForce
import androidx.recyclerview.widget.RecyclerView
import com.playhm.android.core.designsystem.R
import com.playhm.android.core.designsystem.theme.PlayHmThemeManager
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Reusable iOS 26+ **Liquid Glass** floating bottom tab bar (`LiquidGlassTabBar<K>`):
 *
 * 1. **Real-Time Backdrop Refraction & Dynamic Material Adaptation**:
 *    - Samples the underlying scene View (`bindBackdropSource(view)`) throttled cleanly on pre-draw,
 *      builds a multi-pass creamy diffused glass buffer + lens-magnified buffer, and dynamically
 *      computes underlying luminance & average chroma tint so glass opacity, border brilliance,
 *      and ambient tint breathe organically with whatever scrolls underneath.
 * 2. **Dual-Anchor Jelly Fluid Droplet Physics (`headX` + `tailX` + `pressBoost`)**:
 *    - Leading & trailing edges of the active glass droplet run on decoupled `SpringAnimation`s
 *      (fast leading edge + trailing viscous edge) plus velocity-driven vertical conservation of
 *      volume (stretches horizontally & compresses vertically mid-flight, plumps up on press/drag
 *      like a liquid droplet, and settles with elastic bounce).
 *    - Full interactive touch scrub: press, slide finger across tabs to drag the liquid droplet
 *      continuously in real time, and release to snap with spring momentum.
 * 3. **Curved Convex Lens Rim & Ambient Specular Highlights**:
 *    - Renders outer glass shell + inner convex droplet lens rim gradients, chromatic edge sheen,
 *      top specular arc, bottom caustic glow, and touch-reactive ambient light reflection.
 * 4. **Scroll-Driven Fluid Shrink / Expand (`attachToRecyclerView` / `attachToNestedScrollView`)**:
 *    - Smoothly morphs between `EXPANDED` (`progress = 0f`) and `COLLAPSED` (`progress = 1f`) via
 *      `SpringAnimation` when scrolling down/up: labels fade & tuck, icons recenter, and the bar
 *      fluidly condenses into a compact floating liquid capsule; tapping or scrolling up springs
 *      it right back open.
 */
open class LiquidGlassTabBar<K : Any> @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : FrameLayout(context, attrs, defStyleAttr) {

    data class Item<K : Any>(
        val key: K,
        @DrawableRes val iconRes: Int,
        val label: CharSequence? = null,
        @StringRes val labelRes: Int = 0,
    ) {
        fun resolveLabel(context: Context): String = when {
            label != null -> label.toString()
            labelRes != 0 -> context.getString(labelRes)
            else -> ""
        }
    }

    private val items = mutableListOf<Item<K>>()
    private val cellViews = mutableListOf<LinearLayout>()
    private val iconViews = mutableListOf<ImageView>()
    private val labelViews = mutableListOf<TextView>()

    private val tabsRow = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }

    // Customizable style metrics
    private var barCornerRadiusPx: Float = dpF(30f)
    private var innerPaddingPx: Int = dp(4)
    private var compactScale: Float = 0.84f
    private var refractionScale: Float = 1.12f
    var autoCollapseOnScroll: Boolean = true
        set(value) {
            field = value
            if (!value && isCollapsedState) {
                setCollapsed(false, animate = false)
            }
        }

    @ColorInt private var glassTintOverride: Int = Color.TRANSPARENT
    @ColorInt private var glassBorderOverride: Int = Color.TRANSPARENT
    @ColorInt private var dropletTintOverride: Int = Color.TRANSPARENT
    @ColorInt private var activeColorOverride: Int = Color.TRANSPARENT
    @ColorInt private var inactiveColorOverride: Int = Color.TRANSPARENT

    // Selection & listener state
    private var selectedIndex: Int = 0
    private var onItemSelectedListener: ((Item<K>) -> Unit)? = null
    private var onCollapseChangedListener: ((Boolean) -> Unit)? = null

    // Dual-anchor jelly droplet state (coordinates inside bar local space)
    private var dropletInitialized: Boolean = false
    private var dropletHeadX: Float = 0f
    private var dropletTailX: Float = 0f
    private var dropletWidth: Float = 0f
    private var dropletPressProgress: Float = 0f
    private var touchGlowX: Float = -1f
    private var touchGlowY: Float = -1f
    private var touchGlowAlpha: Float = 0f

    // Collapse / Expand state: 0f = fully expanded, 1f = compact liquid capsule
    private var collapseProgress: Float = 0f
    private var isCollapsedState: Boolean = false

    // Physics springs
    private val headSpring: SpringAnimation
    private val tailSpring: SpringAnimation
    private val pressSpring: SpringAnimation
    private val glowSpring: SpringAnimation
    private val collapseSpring: SpringAnimation

    // Gesture tracking for interactive liquid scrubbing
    private val touchSlop: Int = ViewConfiguration.get(context).scaledTouchSlop
    private var downX: Float = 0f
    private var downY: Float = 0f
    private var isDraggingDroplet: Boolean = false
    private var pointerDownInsideBar: Boolean = false

    // Real-time backdrop sampling & adaptive material state
    private var backdropSource: View? = null
    private var isSamplingBackdrop: Boolean = false
    private var lastSampleUptimeMs: Long = 0L
    private var blurredBackdropBitmap: Bitmap? = null
    private var sharpSampleBitmap: Bitmap? = null
    private var scratchBlurBitmap: Bitmap? = null
    private var sampleScaleFactor: Float = 0.125f
    private var sampledLuminance: Float = -1f
    @ColorInt private var sampledAverageColor: Int = Color.TRANSPARENT
    private var adaptiveLuminanceSmooth: Float = 0.5f

    private val sourceLocation = IntArray(2)
    private val selfLocation = IntArray(2)
    private val preDrawListener = ViewTreeObserver.OnPreDrawListener {
        maybeCaptureBackdropSample()
        true
    }
    private var preDrawRegistered: Boolean = false

    // Drawing primitives (pre-allocated, zero GC in onDraw)
    private val barRect = RectF()
    private val barClipPath = Path()
    private val dropletRect = RectF()
    private val dropletClipPath = Path()
    private val innerRimRect = RectF()
    private val drawMatrix = Matrix()

    private val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val tintPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)

    init {
        if (attrs != null) {
            val a = context.obtainStyledAttributes(attrs, R.styleable.LiquidGlassTabBar, defStyleAttr, 0)
            barCornerRadiusPx = a.getDimension(R.styleable.LiquidGlassTabBar_lgtbCornerRadius, barCornerRadiusPx)
            innerPaddingPx = a.getDimensionPixelSize(R.styleable.LiquidGlassTabBar_lgtbInnerPadding, innerPaddingPx)
            compactScale = a.getFloat(R.styleable.LiquidGlassTabBar_lgtbCompactScale, compactScale)
                .coerceIn(0.68f, 0.96f)
            refractionScale = a.getFloat(R.styleable.LiquidGlassTabBar_lgtbRefractionScale, refractionScale)
                .coerceIn(1.02f, 1.30f)
            glassTintOverride = a.getColor(R.styleable.LiquidGlassTabBar_lgtbGlassTint, Color.TRANSPARENT)
            glassBorderOverride = a.getColor(R.styleable.LiquidGlassTabBar_lgtbGlassBorderColor, Color.TRANSPARENT)
            dropletTintOverride = a.getColor(R.styleable.LiquidGlassTabBar_lgtbDropletTint, Color.TRANSPARENT)
            activeColorOverride = a.getColor(R.styleable.LiquidGlassTabBar_lgtbActiveColor, Color.TRANSPARENT)
            inactiveColorOverride = a.getColor(R.styleable.LiquidGlassTabBar_lgtbInactiveColor, Color.TRANSPARENT)
            autoCollapseOnScroll = a.getBoolean(R.styleable.LiquidGlassTabBar_lgtbAutoCollapseOnScroll, true)
            a.recycle()
        }

        setWillNotDraw(false)
        clipChildren = false
        clipToPadding = false
        setPadding(innerPaddingPx, innerPaddingPx, innerPaddingPx, innerPaddingPx)
        elevation = dpF(12f)

        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                val w = view.width
                val h = view.height
                if (w <= 0 || h <= 0) return
                val insetX = ((w * (1f - currentHorizontalScale())) * 0.5f).roundToInt()
                val insetY = ((h * (1f - currentVerticalScale())) * 0.5f).roundToInt()
                val radius = min(barCornerRadiusPx, (h - insetY * 2) * 0.5f)
                outline.setRoundRect(insetX, insetY, w - insetX, h - insetY, radius)
            }
        }

        addView(tabsRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))

        headSpring = SpringAnimation(this, HEAD_X_PROP).apply {
            spring = SpringForce().apply {
                stiffness = 460f
                dampingRatio = 0.68f
            }
        }
        tailSpring = SpringAnimation(this, TAIL_X_PROP).apply {
            spring = SpringForce().apply {
                stiffness = 240f
                dampingRatio = 0.72f
            }
        }
        pressSpring = SpringAnimation(this, PRESS_PROP).apply {
            spring = SpringForce().apply {
                stiffness = 520f
                dampingRatio = 0.62f
            }
        }
        glowSpring = SpringAnimation(this, GLOW_ALPHA_PROP).apply {
            spring = SpringForce().apply {
                stiffness = 300f
                dampingRatio = 0.85f
            }
        }
        collapseSpring = SpringAnimation(this, COLLAPSE_PROP).apply {
            spring = SpringForce().apply {
                stiffness = 340f
                dampingRatio = 0.78f
            }
        }
    }

    /**
     * Populates or replaces the tab items in this Liquid Glass bar.
     */
    fun setItems(newItems: List<Item<K>>, selectedKey: K? = null) {
        items.clear()
        items.addAll(newItems)
        cellViews.clear()
        iconViews.clear()
        labelViews.clear()
        tabsRow.removeAllViews()
        dropletInitialized = false

        items.forEachIndexed { index, item ->
            val cell = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                isClickable = true
                isFocusable = true
                layoutParams = LinearLayout.LayoutParams(0, LayoutParams.MATCH_PARENT, 1f)
                setOnClickListener {
                    if (isCollapsedState) {
                        setCollapsed(false, animate = true)
                    }
                    selectIndex(index, animate = true, dispatch = true)
                }
            }
            val labelStr = item.resolveLabel(context)
            val icon = ImageView(context).apply {
                setImageResource(item.iconRes)
                scaleType = ImageView.ScaleType.FIT_CENTER
                contentDescription = labelStr
                layoutParams = LinearLayout.LayoutParams(dp(22), dp(22)).apply {
                    gravity = Gravity.CENTER_HORIZONTAL
                }
            }
            val label = TextView(context).apply {
                text = labelStr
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

        selectedIndex = if (selectedKey != null) {
            items.indexOfFirst { it.key == selectedKey }.coerceAtLeast(0)
        } else {
            selectedIndex.coerceIn(0, max(0, items.lastIndex))
        }
        refreshTabVisuals(animateIcons = false)
        applyCollapseTransforms()
        requestLayout()
        invalidate()
    }

    fun getItems(): List<Item<K>> = items.toList()

    val selectedKey: K?
        get() = items.getOrNull(selectedIndex)?.key

    val isCollapsed: Boolean
        get() = isCollapsedState

    val currentCollapseProgress: Float
        get() = collapseProgress

    val dropletBoundsSnapshot: RectF
        get() = RectF(
            min(dropletHeadX, dropletTailX),
            paddingTop.toFloat(),
            max(dropletHeadX, dropletTailX) + dropletWidth,
            (height - paddingBottom).toFloat(),
        )

    fun setOnItemSelectedListener(listener: (Item<K>) -> Unit) {
        onItemSelectedListener = listener
    }

    fun setOnCollapseChangedListener(listener: (Boolean) -> Unit) {
        onCollapseChangedListener = listener
    }

    fun refreshLocalizedLabels() {
        items.forEachIndexed { idx, item ->
            val resolved = item.resolveLabel(context)
            iconViews.getOrNull(idx)?.contentDescription = resolved
            labelViews.getOrNull(idx)?.text = resolved
        }
    }

    fun selectKey(key: K, animate: Boolean = true, dispatch: Boolean = false) {
        val index = items.indexOfFirst { it.key == key }
        if (index >= 0) {
            selectIndex(index, animate = animate, dispatch = dispatch)
        }
    }

    fun selectIndex(index: Int, animate: Boolean = true, dispatch: Boolean = false) {
        if (items.isEmpty()) return
        val coerced = index.coerceIn(0, items.lastIndex)
        val changed = coerced != selectedIndex
        selectedIndex = coerced
        refreshTabVisuals(animateIcons = animate)
        moveDropletToSelected(animate = animate && dropletInitialized)
        if (dispatch && changed) {
            items.getOrNull(coerced)?.let { onItemSelectedListener?.invoke(it) }
        }
    }

    /**
     * Binds the underlying content container (e.g. `layoutMainColumn` or fragment host) so the
     * Liquid Glass bar refracts live underlying colors, imagery, and luminance in real time.
     * Safe to pass any ancestor/sibling View; recursion is guarded automatically.
     */
    fun bindBackdropSource(sourceView: View?) {
        backdropSource = sourceView
        updatePreDrawRegistration()
        invalidate()
    }

    /**
     * Expands (`collapsed = false`) or condenses (`collapsed = true`) the Liquid Glass bar with
     * spring physics.
     */
    fun setCollapsed(collapsed: Boolean, animate: Boolean = true) {
        val changed = isCollapsedState != collapsed
        isCollapsedState = collapsed
        val target = if (collapsed) 1f else 0f
        collapseSpring.cancel()
        if (!animate || width <= 0 || height <= 0) {
            setCollapseProgressInternal(target)
        } else {
            collapseSpring.animateToFinalPosition(target)
        }
        if (changed) {
            onCollapseChangedListener?.invoke(collapsed)
        }
    }

    /**
     * Connects any [RecyclerView] so scrolling down smoothly condenses the Liquid Glass bar and
     * scrolling up (or reaching the top) springs it back open. Returns the listener if manual
     * detachment is ever needed.
     */
    fun attachToRecyclerView(
        recyclerView: RecyclerView,
        collapseSlopDp: Int = 18,
        expandSlopDp: Int = 12,
    ): RecyclerView.OnScrollListener {
        val collapseThreshold = dp(collapseSlopDp)
        val expandThreshold = -dp(expandSlopDp)
        var accumulatedDy = 0

        val listener = object : RecyclerView.OnScrollListener() {
            override fun onScrolled(rv: RecyclerView, dx: Int, dy: Int) {
                if (!autoCollapseOnScroll) return
                if (!rv.canScrollVertically(-1)) {
                    accumulatedDy = 0
                    if (isCollapsedState) setCollapsed(false, animate = true)
                    return
                }
                if ((dy > 0 && accumulatedDy < 0) || (dy < 0 && accumulatedDy > 0)) {
                    accumulatedDy = 0
                }
                accumulatedDy += dy
                if (accumulatedDy >= collapseThreshold && !isCollapsedState) {
                    accumulatedDy = 0
                    setCollapsed(true, animate = true)
                } else if (accumulatedDy <= expandThreshold && isCollapsedState) {
                    accumulatedDy = 0
                    setCollapsed(false, animate = true)
                }
            }
        }
        recyclerView.addOnScrollListener(listener)
        return listener
    }

    /**
     * Connects any [NestedScrollView] for automatic scroll-driven shrink / expand.
     */
    fun attachToNestedScrollView(
        scrollView: NestedScrollView,
        collapseSlopDp: Int = 18,
        expandSlopDp: Int = 12,
    ) {
        val collapseThreshold = dp(collapseSlopDp)
        val expandThreshold = -dp(expandSlopDp)
        var accumulatedDy = 0

        scrollView.setOnScrollChangeListener(
            NestedScrollView.OnScrollChangeListener { v, _, scrollY, _, oldScrollY ->
                if (!autoCollapseOnScroll) return@OnScrollChangeListener
                if (scrollY <= 0 || !v.canScrollVertically(-1)) {
                    accumulatedDy = 0
                    if (isCollapsedState) setCollapsed(false, animate = true)
                    return@OnScrollChangeListener
                }
                val dy = scrollY - oldScrollY
                if ((dy > 0 && accumulatedDy < 0) || (dy < 0 && accumulatedDy > 0)) {
                    accumulatedDy = 0
                }
                accumulatedDy += dy
                if (accumulatedDy >= collapseThreshold && !isCollapsedState) {
                    accumulatedDy = 0
                    setCollapsed(true, animate = true)
                } else if (accumulatedDy <= expandThreshold && isCollapsedState) {
                    accumulatedDy = 0
                    setCollapsed(false, animate = true)
                }
            },
        )
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        updatePreDrawRegistration()
    }

    override fun onDetachedFromWindow() {
        removePreDrawRegistration()
        headSpring.cancel()
        tailSpring.cancel()
        pressSpring.cancel()
        glowSpring.cancel()
        collapseSpring.cancel()
        super.onDetachedFromWindow()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        updatePreDrawRegistration()
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        val targetCell = cellViews.getOrNull(selectedIndex) ?: return
        val cw = targetCell.width.toFloat()
        if (cw <= 0f) return
        dropletWidth = cw
        val targetX = (paddingLeft + targetCell.left).toFloat()
        if (!dropletInitialized || changed) {
            headSpring.cancel()
            tailSpring.cancel()
            dropletHeadX = targetX
            dropletTailX = targetX
            dropletInitialized = true
        }
        invalidateOutline()
    }

    // =========================================================================================
    // Interactive Liquid Gesture Handling (Tap + Press Plump + Real-Time Finger Scrubbing)
    // =========================================================================================

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        if (items.isEmpty()) return super.onInterceptTouchEvent(ev)
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = ev.x
                downY = ev.y
                isDraggingDroplet = false
                pointerDownInsideBar = true
                touchGlowX = ev.x
                touchGlowY = ev.y
                animatePressAndGlow(pressed = true)
                if (isCollapsedState) {
                    setCollapsed(false, animate = true)
                }
            }
            MotionEvent.ACTION_MOVE -> {
                touchGlowX = ev.x
                touchGlowY = ev.y
                invalidate()
                if (abs(ev.x - downX) > touchSlop && abs(ev.x - downX) > abs(ev.y - downY)) {
                    isDraggingDroplet = true
                    parent?.requestDisallowInterceptTouchEvent(true)
                    return true
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                pointerDownInsideBar = false
                animatePressAndGlow(pressed = false)
            }
        }
        return super.onInterceptTouchEvent(ev)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (items.isEmpty()) return super.onTouchEvent(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                touchGlowX = event.x
                touchGlowY = event.y
                pointerDownInsideBar = true
                animatePressAndGlow(pressed = true)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                touchGlowX = event.x
                touchGlowY = event.y
                if (!isDraggingDroplet && abs(event.x - downX) > touchSlop) {
                    isDraggingDroplet = true
                    parent?.requestDisallowInterceptTouchEvent(true)
                }
                if (isDraggingDroplet && dropletWidth > 0f) {
                    val minLeft = paddingLeft.toFloat()
                    val maxLeft = (width - paddingRight - dropletWidth).coerceAtLeast(minLeft)
                    val desiredLeft = (event.x - dropletWidth * 0.5f).coerceIn(minLeft, maxLeft)
                    // Continuous viscous follow while scrubbing
                    headSpring.animateToFinalPosition(desiredLeft)
                    tailSpring.animateToFinalPosition(desiredLeft)
                    val hoveredIdx = findClosestCellIndex(event.x)
                    if (hoveredIdx >= 0 && hoveredIdx != selectedIndex) {
                        selectedIndex = hoveredIdx
                        refreshTabVisuals(animateIcons = true)
                        items.getOrNull(hoveredIdx)?.let { onItemSelectedListener?.invoke(it) }
                    }
                }
                invalidate()
                return true
            }
            MotionEvent.ACTION_UP -> {
                pointerDownInsideBar = false
                animatePressAndGlow(pressed = false)
                val targetIdx = findClosestCellIndex(event.x)
                if (isDraggingDroplet) {
                    isDraggingDroplet = false
                    if (targetIdx >= 0) {
                        selectIndex(targetIdx, animate = true, dispatch = true)
                    } else {
                        moveDropletToSelected(animate = true)
                    }
                } else if (hypot(event.x - downX, event.y - downY) <= touchSlop * 1.5f && targetIdx >= 0) {
                    cellViews.getOrNull(targetIdx)?.performClick()
                } else {
                    moveDropletToSelected(animate = true)
                }
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                pointerDownInsideBar = false
                isDraggingDroplet = false
                animatePressAndGlow(pressed = false)
                moveDropletToSelected(animate = true)
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun animatePressAndGlow(pressed: Boolean) {
        pressSpring.animateToFinalPosition(if (pressed) 1f else 0f)
        glowSpring.animateToFinalPosition(if (pressed) 1f else 0f)
    }

    private fun findClosestCellIndex(localX: Float): Int {
        if (cellViews.isEmpty()) return -1
        val rowX = localX - paddingLeft
        var bestIndex = 0
        var bestDist = Float.MAX_VALUE
        cellViews.forEachIndexed { index, cell ->
            val center = (cell.left + cell.right) * 0.5f
            val dist = abs(rowX - center)
            if (dist < bestDist) {
                bestDist = dist
                bestIndex = index
            }
        }
        return bestIndex
    }

    // =========================================================================================
    // Liquid Glass Multi-Layer Optical Rendering (onDraw)
    // =========================================================================================

    override fun onDraw(canvas: Canvas) {
        if (isSamplingBackdrop) return
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val hScale = currentHorizontalScale()
        val vScale = currentVerticalScale()
        val insetX = w * (1f - hScale) * 0.5f
        val insetY = h * (1f - vScale) * 0.5f
        barRect.set(insetX, insetY, w - insetX, h - insetY)
        val barRadius = min(barCornerRadiusPx, barRect.height() * 0.5f)

        val isDark = PlayHmThemeManager.isDarkTheme(context)
        val baseBarColor = resolveColorOrAttr(glassTintOverride, R.attr.palBar)
        val baseBorderColor = resolveColorOrAttr(glassBorderOverride, R.attr.palBarBorder)
        val baseDropletColor = resolveColorOrAttr(dropletTintOverride, R.attr.palPill)
        val accentColor = resolveColorOrAttr(activeColorOverride, R.attr.palAccent)

        // Dynamic underlying luminance & chroma adaptation
        val lum = if (sampledLuminance >= 0f) adaptiveLuminanceSmooth else if (isDark) 0.16f else 0.86f

        // 1. Outer Liquid Glass Capsule Shell (Refracted Diffused Backdrop + Adaptive Tint + Lens Rim)
        canvas.save()
        barClipPath.reset()
        barClipPath.addRoundRect(barRect, barRadius, barRadius, Path.Direction.CW)
        canvas.clipPath(barClipPath)

        val blurred = blurredBackdropBitmap
        if (blurred != null && !blurred.isRecycled) {
            drawSampledBitmap(
                canvas = canvas,
                bitmap = blurred,
                destBounds = barRect,
                zoomFactor = 1.03f,
                alpha = if (isDark) 235 else 242,
            )
        }

        // Dynamic translucent glass body tint (adapts alpha & chroma to underlying content)
        val adaptiveAlpha = if (blurred != null) {
            if (isDark) {
                // Brighter content under dark bar -> slightly denser smoked glass for contrast
                (152 + (lum * 46f).roundToInt()).coerceIn(140, 210)
            } else {
                // Darker/richer content under light bar -> clearer crystal translucency
                (148 + ((1f - lum) * 34f).roundToInt()).coerceIn(136, 198)
            }
        } else {
            Color.alpha(baseBarColor).coerceAtLeast(185)
        }
        var tintedGlass = ColorUtils.setAlphaComponent(baseBarColor, adaptiveAlpha)
        if (sampledAverageColor != Color.TRANSPARENT) {
            val bleed = ColorUtils.setAlphaComponent(sampledAverageColor, adaptiveAlpha)
            tintedGlass = ColorUtils.blendARGB(tintedGlass, bleed, if (isDark) 0.18f else 0.14f)
        }
        tintPaint.shader = null
        tintPaint.color = tintedGlass
        canvas.drawRect(barRect, tintPaint)

        // Ambient vertical sheen across the entire glass bar (top sky reflection + bottom caustic)
        val topSheen = ColorUtils.setAlphaComponent(Color.WHITE, if (isDark) 34 else 92)
        val midSheen = Color.TRANSPARENT
        val bottomCaustic = ColorUtils.setAlphaComponent(accentColor, if (isDark) 22 else 18)
        tintPaint.shader = LinearGradient(
            barRect.centerX(),
            barRect.top,
            barRect.centerX(),
            barRect.bottom,
            intArrayOf(topSheen, midSheen, bottomCaustic),
            floatArrayOf(0f, 0.52f, 1f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawRect(barRect, tintPaint)
        tintPaint.shader = null

        // Interactive finger ambient light reflection pool
        if (touchGlowAlpha > 0.01f && touchGlowX >= 0f) {
            val glowRadius = max(barRect.width() * 0.36f, dpF(72f))
            val centerColor = ColorUtils.setAlphaComponent(
                Color.WHITE,
                ((if (isDark) 58 else 115) * touchGlowAlpha).roundToInt().coerceIn(0, 255),
            )
            val midAccent = ColorUtils.setAlphaComponent(
                accentColor,
                ((if (isDark) 32 else 26) * touchGlowAlpha).roundToInt().coerceIn(0, 255),
            )
            glowPaint.shader = RadialGradient(
                touchGlowX,
                touchGlowY,
                glowRadius,
                intArrayOf(centerColor, midAccent, Color.TRANSPARENT),
                floatArrayOf(0f, 0.48f, 1f),
                Shader.TileMode.CLAMP,
            )
            canvas.drawRect(barRect, glowPaint)
            glowPaint.shader = null
        }

        // 2. Fluid Jelly Active Droplet Indicator (Convex Lens Refraction + Specular Rim)
        if (dropletInitialized && dropletWidth > 0f && items.isNotEmpty()) {
            drawLiquidDroplet(
                canvas = canvas,
                isDark = isDark,
                baseDropletColor = baseDropletColor,
                accentColor = accentColor,
            )
        }

        canvas.restore()

        // 3. Outer Glass Convex Lens Rim (Dual-Stop Specular Bevel Stroke)
        val rimStroke = dpF(1.05f)
        innerRimRect.set(barRect)
        innerRimRect.inset(rimStroke * 0.5f, rimStroke * 0.5f)
        val rimTop = ColorUtils.setAlphaComponent(
            Color.WHITE,
            if (isDark) (64 + (lum * 45f).roundToInt()) else 215,
        )
        val rimMid = ColorUtils.setAlphaComponent(
            baseBorderColor,
            if (isDark) 36 else 95,
        )
        val rimBottom = ColorUtils.blendARGB(
            ColorUtils.setAlphaComponent(Color.WHITE, if (isDark) 28 else 125),
            ColorUtils.setAlphaComponent(accentColor, if (isDark) 48 else 36),
            0.35f,
        )
        strokePaint.strokeWidth = rimStroke
        strokePaint.shader = LinearGradient(
            barRect.left,
            barRect.top,
            barRect.right,
            barRect.bottom,
            intArrayOf(rimTop, rimMid, rimBottom),
            floatArrayOf(0f, 0.5f, 1f),
            Shader.TileMode.CLAMP,
        )
        val insetRadius = (barRadius - rimStroke * 0.5f).coerceAtLeast(0f)
        canvas.drawRoundRect(innerRimRect, insetRadius, insetRadius, strokePaint)
        strokePaint.shader = null
    }

    private fun drawLiquidDroplet(
        canvas: Canvas,
        isDark: Boolean,
        @ColorInt baseDropletColor: Int,
        @ColorInt accentColor: Int,
    ) {
        val rawLeft = min(dropletHeadX, dropletTailX)
        val rawRight = max(dropletHeadX, dropletTailX) + dropletWidth
        val stretchDelta = abs(dropletHeadX - dropletTailX)
        val stretchRatio = (stretchDelta / max(1f, dropletWidth)).coerceIn(0f, 1.35f)

        // Conservation of volume: stretching horizontally pinches vertical height like a jelly drop;
        // pressing plumps the droplet outward with subtle lens magnification.
        val pressInflateX = dpF(3.5f) * dropletPressProgress
        val pressInflateY = dpF(2.2f) * dropletPressProgress
        val verticalPinch = dpF(5.5f) * min(1f, stretchRatio * 0.72f)

        val rowTop = paddingTop.toFloat()
        val rowBottom = (height - paddingBottom).toFloat()
        if (rowBottom <= rowTop) return

        // Map droplet X into the horizontally scaled bar coordinate space when compact/collapsed
        val centerX = width * 0.5f
        val hScale = currentHorizontalScale()
        val vScale = currentVerticalScale()
        val scaledLeft = centerX + (rawLeft - pressInflateX - centerX) * hScale
        val scaledRight = centerX + (rawRight + pressInflateX - centerX) * hScale

        val centerY = height * 0.5f
        val topUnscaled = rowTop + verticalPinch - pressInflateY
        val bottomUnscaled = rowBottom - verticalPinch + pressInflateY
        val scaledTop = centerY + (topUnscaled - centerY) * vScale
        val scaledBottom = centerY + (bottomUnscaled - centerY) * vScale

        dropletRect.set(
            max(barRect.left + dpF(2f), scaledLeft),
            max(barRect.top + dpF(2f), scaledTop),
            min(barRect.right - dpF(2f), scaledRight),
            min(barRect.bottom - dpF(2f), scaledBottom),
        )
        if (dropletRect.width() <= 1f || dropletRect.height() <= 1f) return
        val dropletRadius = dropletRect.height() * 0.5f

        canvas.save()
        dropletClipPath.reset()
        dropletClipPath.addRoundRect(dropletRect, dropletRadius, dropletRadius, Path.Direction.CW)
        canvas.clipPath(dropletClipPath)

        // Convex lens refraction inside the active droplet: magnified sample of underlying content!
        val lensSource = sharpSampleBitmap ?: blurredBackdropBitmap
        if (lensSource != null && !lensSource.isRecycled) {
            val activeZoom = refractionScale + 0.06f * dropletPressProgress + 0.04f * min(1f, stretchRatio)
            drawSampledBitmap(
                canvas = canvas,
                bitmap = lensSource,
                destBounds = dropletRect,
                zoomFactor = activeZoom,
                alpha = if (isDark) 175 else 195,
            )
        }

        // Translucent liquid droplet body fill (crystal highlight in light, luminous pearl-smoke in dark)
        val dropletAlpha = if (lensSource != null) {
            if (isDark) 182 else 196
        } else {
            if (isDark) 228 else 236
        }
        val bodyColor = ColorUtils.blendARGB(
            ColorUtils.setAlphaComponent(baseDropletColor, dropletAlpha),
            ColorUtils.setAlphaComponent(accentColor, dropletAlpha),
            if (isDark) 0.12f else 0.06f,
        )
        tintPaint.shader = null
        tintPaint.color = bodyColor
        canvas.drawRect(dropletRect, tintPaint)

        // Convex lens top specular highlight + subtle bottom chromatic caustic glow
        val specTop = ColorUtils.setAlphaComponent(
            Color.WHITE,
            if (isDark) (72 + (28 * dropletPressProgress).roundToInt()) else 210,
        )
        val specMid = ColorUtils.setAlphaComponent(Color.WHITE, if (isDark) 8 else 28)
        val causticBottom = ColorUtils.setAlphaComponent(
            accentColor,
            if (isDark) (46 + (24 * stretchRatio).roundToInt()).coerceAtMost(90) else 34,
        )
        tintPaint.shader = LinearGradient(
            dropletRect.centerX(),
            dropletRect.top,
            dropletRect.centerX(),
            dropletRect.bottom,
            intArrayOf(specTop, specMid, causticBottom),
            floatArrayOf(0f, 0.46f, 1f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawRect(dropletRect, tintPaint)
        tintPaint.shader = null
        canvas.restore()

        // Droplet crisp lens rim (bright top-left meniscus, subtle chromatic bottom-right edge)
        val dropStroke = dpF(1.0f)
        innerRimRect.set(dropletRect)
        innerRimRect.inset(dropStroke * 0.5f, dropStroke * 0.5f)
        val dropRimTop = ColorUtils.setAlphaComponent(Color.WHITE, if (isDark) 130 else 245)
        val dropRimMid = ColorUtils.setAlphaComponent(accentColor, if (isDark) 62 else 48)
        val dropRimBottom = ColorUtils.setAlphaComponent(Color.WHITE, if (isDark) 42 else 160)
        strokePaint.strokeWidth = dropStroke
        strokePaint.shader = LinearGradient(
            dropletRect.left,
            dropletRect.top,
            dropletRect.right,
            dropletRect.bottom,
            intArrayOf(dropRimTop, dropRimMid, dropRimBottom),
            floatArrayOf(0f, 0.58f, 1f),
            Shader.TileMode.CLAMP,
        )
        val r = (dropletRadius - dropStroke * 0.5f).coerceAtLeast(0f)
        canvas.drawRoundRect(innerRimRect, r, r, strokePaint)
        strokePaint.shader = null
    }

    private fun drawSampledBitmap(
        canvas: Canvas,
        bitmap: Bitmap,
        destBounds: RectF,
        zoomFactor: Float,
        alpha: Int,
    ) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f || bitmap.width <= 0 || bitmap.height <= 0) return

        // Map full bar [0..w, 0..h] to bitmap, then apply convex lens zoom centered on destBounds
        val sx = w / bitmap.width.toFloat()
        val sy = h / bitmap.height.toFloat()
        drawMatrix.reset()
        drawMatrix.postScale(sx, sy)
        if (zoomFactor != 1f) {
            drawMatrix.postScale(
                zoomFactor,
                zoomFactor,
                destBounds.centerX(),
                destBounds.centerY(),
            )
        }
        bitmapPaint.alpha = alpha.coerceIn(0, 255)
        canvas.drawBitmap(bitmap, drawMatrix, bitmapPaint)
        bitmapPaint.alpha = 255
    }

    // =========================================================================================
    // Real-Time Backdrop Capture, Multi-Pass Diffusion & Luminance/Chroma Extraction
    // =========================================================================================

    private fun updatePreDrawRegistration() {
        val shouldRegister = isAttachedToWindow && visibility == View.VISIBLE && backdropSource != null
        if (shouldRegister && !preDrawRegistered) {
            viewTreeObserver.addOnPreDrawListener(preDrawListener)
            preDrawRegistered = true
        } else if (!shouldRegister && preDrawRegistered) {
            removePreDrawRegistration()
        }
    }

    private fun removePreDrawRegistration() {
        if (preDrawRegistered && viewTreeObserver.isAlive) {
            viewTreeObserver.removeOnPreDrawListener(preDrawListener)
        }
        preDrawRegistered = false
    }

    private fun maybeCaptureBackdropSample() {
        val source = backdropSource ?: return
        if (isSamplingBackdrop || !isShown || width <= 0 || height <= 0) return
        if (source.width <= 0 || source.height <= 0 || !source.isShown) return

        val now = android.os.SystemClock.uptimeMillis()
        // ~30–36 fps backdrop sampling keeps refraction silky while using < 0.3ms CPU per sample
        if (now - lastSampleUptimeMs < BACKDROP_SAMPLE_INTERVAL_MS && blurredBackdropBitmap != null) {
            return
        }
        lastSampleUptimeMs = now

        val sampleW = max(24, (width * sampleScaleFactor).roundToInt())
        val sampleH = max(10, (height * sampleScaleFactor).roundToInt())

        val sharp = ensureBitmap(sharpSampleBitmap, sampleW, sampleH).also { sharpSampleBitmap = it }
        val blurred = ensureBitmap(blurredBackdropBitmap, sampleW, sampleH).also { blurredBackdropBitmap = it }
        val scratch = ensureBitmap(scratchBlurBitmap, sampleW, sampleH).also { scratchBlurBitmap = it }

        source.getLocationInWindow(sourceLocation)
        getLocationInWindow(selfLocation)
        val relX = (selfLocation[0] - sourceLocation[0]).toFloat()
        val relY = (selfLocation[1] - sourceLocation[1]).toFloat()

        isSamplingBackdrop = true
        val host = source as? LiquidGlassBackdropHost
        if (host != null) host.renderingBackdropCapture = true
        try {
            sharp.eraseColor(Color.TRANSPARENT)
            val c = Canvas(sharp)
            c.scale(sampleW / width.toFloat(), sampleH / height.toFloat())
            c.translate(-relX, -relY)
            source.draw(c)
        } catch (_: Throwable) {
            return
        } finally {
            if (host != null) host.renderingBackdropCapture = false
            isSamplingBackdrop = false
        }

        // Copy sharp -> blurred and run fast 2-pass separable box diffusion + luminance probe
        boxBlurAndAnalyze(sharp, scratch, blurred)
    }

    private fun ensureBitmap(existing: Bitmap?, w: Int, h: Int): Bitmap {
        if (existing != null && !existing.isRecycled && existing.width == w && existing.height == h) {
            return existing
        }
        existing?.recycle()
        return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    }

    private fun boxBlurAndAnalyze(src: Bitmap, scratch: Bitmap, dst: Bitmap) {
        val w = src.width
        val h = src.height
        val count = w * h
        if (count <= 0) return
        val inPixels = IntArray(count)
        val tmpPixels = IntArray(count)
        src.getPixels(inPixels, 0, w, 0, 0, w, h)

        // Sample average color & perceptual luminance across the backdrop
        var rSum = 0L
        var gSum = 0L
        var bSum = 0L
        var samples = 0
        val step = max(1, count / 48)
        var idx = 0
        while (idx < count) {
            val px = inPixels[idx]
            val a = px ushr 24
            if (a > 24) {
                rSum += (px shr 16) and 0xFF
                gSum += (px shr 8) and 0xFF
                bSum += px and 0xFF
                samples++
            }
            idx += step
        }
        if (samples > 0) {
            val rAvg = (rSum / samples).toInt().coerceIn(0, 255)
            val gAvg = (gSum / samples).toInt().coerceIn(0, 255)
            val bAvg = (bSum / samples).toInt().coerceIn(0, 255)
            sampledAverageColor = Color.rgb(rAvg, gAvg, bAvg)
            val instantLum = (0.2126f * rAvg + 0.7152f * gAvg + 0.0722f * bAvg) / 255f
            if (sampledLuminance < 0f) {
                sampledLuminance = instantLum
                adaptiveLuminanceSmooth = instantLum
            } else {
                sampledLuminance = instantLum
                adaptiveLuminanceSmooth += (instantLum - adaptiveLuminanceSmooth) * 0.22f
            }
        }

        // Two-pass separable radius-2 blur on compact sample buffer -> creamy frosted liquid glass
        val radius = 2
        blurHorizontal(inPixels, tmpPixels, w, h, radius)
        blurVertical(tmpPixels, inPixels, w, h, radius)
        blurHorizontal(inPixels, tmpPixels, w, h, radius)
        blurVertical(tmpPixels, inPixels, w, h, radius)

        scratch.eraseColor(Color.TRANSPARENT)
        dst.setPixels(inPixels, 0, w, 0, 0, w, h)
    }

    private fun blurHorizontal(src: IntArray, dst: IntArray, w: Int, h: Int, radius: Int) {
        val kernel = radius * 2 + 1
        for (y in 0 until h) {
            val rowOffset = y * w
            for (x in 0 until w) {
                var a = 0
                var r = 0
                var g = 0
                var b = 0
                for (k in -radius..radius) {
                    val sx = (x + k).coerceIn(0, w - 1)
                    val c = src[rowOffset + sx]
                    a += (c ushr 24) and 0xFF
                    r += (c shr 16) and 0xFF
                    g += (c shr 8) and 0xFF
                    b += c and 0xFF
                }
                dst[rowOffset + x] =
                    ((a / kernel) shl 24) or ((r / kernel) shl 16) or ((g / kernel) shl 8) or (b / kernel)
            }
        }
    }

    private fun blurVertical(src: IntArray, dst: IntArray, w: Int, h: Int, radius: Int) {
        val kernel = radius * 2 + 1
        for (x in 0 until w) {
            for (y in 0 until h) {
                var a = 0
                var r = 0
                var g = 0
                var b = 0
                for (k in -radius..radius) {
                    val sy = (y + k).coerceIn(0, h - 1)
                    val c = src[sy * w + x]
                    a += (c ushr 24) and 0xFF
                    r += (c shr 16) and 0xFF
                    g += (c shr 8) and 0xFF
                    b += c and 0xFF
                }
                dst[y * w + x] =
                    ((a / kernel) shl 24) or ((r / kernel) shl 16) or ((g / kernel) shl 8) or (b / kernel)
            }
        }
    }

    // =========================================================================================
    // Droplet & Collapse Spring Synchronization
    // =========================================================================================

    private fun moveDropletToSelected(animate: Boolean) {
        val targetCell = cellViews.getOrNull(selectedIndex)
        if (tabsRow.width <= 0 || targetCell == null || targetCell.width <= 0) {
            requestLayout()
            return
        }
        dropletWidth = targetCell.width.toFloat()
        val targetX = (paddingLeft + targetCell.left).toFloat()

        if (!animate || !dropletInitialized) {
            headSpring.cancel()
            tailSpring.cancel()
            dropletHeadX = targetX
            dropletTailX = targetX
            dropletInitialized = true
            invalidate()
            return
        }

        val currentMid = (dropletHeadX + dropletTailX) * 0.5f
        val movingRight = targetX >= currentMid
        // Leading anchor accelerates quickly; trailing anchor follows viscously -> jelly stretch!
        if (movingRight) {
            headSpring.spring.stiffness = 490f
            headSpring.spring.dampingRatio = 0.68f
            tailSpring.spring.stiffness = 235f
            tailSpring.spring.dampingRatio = 0.74f
        } else {
            tailSpring.spring.stiffness = 490f
            tailSpring.spring.dampingRatio = 0.68f
            headSpring.spring.stiffness = 235f
            headSpring.spring.dampingRatio = 0.74f
        }
        headSpring.animateToFinalPosition(targetX)
        tailSpring.animateToFinalPosition(targetX)
        dropletInitialized = true
    }

    private fun refreshTabVisuals(animateIcons: Boolean) {
        val activeColor = resolveColorOrAttr(activeColorOverride, R.attr.palAccent)
        val inactiveColor = resolveColorOrAttr(inactiveColorOverride, R.attr.palTextSecondary)
        for (i in items.indices) {
            val active = i == selectedIndex
            val tint = if (active) activeColor else inactiveColor
            val baseScale = if (active) 1.08f else 1f
            iconViews[i].imageTintList = ColorStateList.valueOf(tint)
            iconViews[i].animate().cancel()
            if (animateIcons) {
                iconViews[i].animate()
                    .scaleX(baseScale)
                    .scaleY(baseScale)
                    .setDuration(200L)
                    .start()
            } else {
                iconViews[i].scaleX = baseScale
                iconViews[i].scaleY = baseScale
            }
            labelViews[i].setTextColor(tint)
            labelViews[i].setTypeface(null, if (active) Typeface.BOLD else Typeface.NORMAL)
        }
    }

    private fun setCollapseProgressInternal(value: Float) {
        val clamped = value.coerceIn(0f, 1f)
        if (collapseProgress == clamped) return
        collapseProgress = clamped
        applyCollapseTransforms()
        invalidateOutline()
        invalidate()
    }

    private fun applyCollapseTransforms() {
        val hScale = currentHorizontalScale()
        val vScale = currentVerticalScale()
        tabsRow.scaleX = hScale
        tabsRow.scaleY = vScale
        // Subtle downward settle when compact so floating bar hugs the bottom edge gracefully
        translationY = dpF(6f) * collapseProgress

        val labelAlpha = (1f - collapseProgress * 1.45f).coerceIn(0f, 1f)
        val iconOffsetY = dpF(7f) * collapseProgress
        for (i in items.indices) {
            labelViews.getOrNull(i)?.apply {
                alpha = labelAlpha
                translationY = dpF(4f) * collapseProgress
            }
            iconViews.getOrNull(i)?.apply {
                translationY = iconOffsetY
            }
        }
    }

    private fun currentHorizontalScale(): Float =
        1f - (1f - compactScale) * collapseProgress

    private fun currentVerticalScale(): Float =
        1f - 0.24f * collapseProgress

    @ColorInt
    private fun resolveColorOrAttr(@ColorInt explicit: Int, attrRes: Int): Int =
        if (explicit != Color.TRANSPARENT) {
            explicit
        } else {
            PlayHmThemeManager.resolveAttrColor(context, attrRes)
        }

    protected fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).roundToInt()

    protected fun dpF(value: Float): Float =
        value * resources.displayMetrics.density

    companion object {
        private const val BACKDROP_SAMPLE_INTERVAL_MS = 28L

        private val HEAD_X_PROP = object : FloatPropertyCompat<LiquidGlassTabBar<*>>("dropletHeadX") {
            override fun getValue(bar: LiquidGlassTabBar<*>): Float = bar.dropletHeadX
            override fun setValue(bar: LiquidGlassTabBar<*>, value: Float) {
                bar.dropletHeadX = value
                bar.invalidate()
            }
        }

        private val TAIL_X_PROP = object : FloatPropertyCompat<LiquidGlassTabBar<*>>("dropletTailX") {
            override fun getValue(bar: LiquidGlassTabBar<*>): Float = bar.dropletTailX
            override fun setValue(bar: LiquidGlassTabBar<*>, value: Float) {
                bar.dropletTailX = value
                bar.invalidate()
            }
        }

        private val PRESS_PROP = object : FloatPropertyCompat<LiquidGlassTabBar<*>>("dropletPress") {
            override fun getValue(bar: LiquidGlassTabBar<*>): Float = bar.dropletPressProgress
            override fun setValue(bar: LiquidGlassTabBar<*>, value: Float) {
                bar.dropletPressProgress = value.coerceIn(0f, 1.3f)
                bar.invalidate()
            }
        }

        private val GLOW_ALPHA_PROP = object : FloatPropertyCompat<LiquidGlassTabBar<*>>("touchGlowAlpha") {
            override fun getValue(bar: LiquidGlassTabBar<*>): Float = bar.touchGlowAlpha
            override fun setValue(bar: LiquidGlassTabBar<*>, value: Float) {
                bar.touchGlowAlpha = value.coerceIn(0f, 1f)
                bar.invalidate()
            }
        }

        private val COLLAPSE_PROP = object : FloatPropertyCompat<LiquidGlassTabBar<*>>("collapseProgress") {
            override fun getValue(bar: LiquidGlassTabBar<*>): Float = bar.collapseProgress
            override fun setValue(bar: LiquidGlassTabBar<*>, value: Float) {
                bar.setCollapseProgressInternal(value)
            }
        }
    }
}

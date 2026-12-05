package com.playhm.android.core.ui.view

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.util.AttributeSet
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.isVisible
import androidx.dynamicanimation.animation.SpringAnimation
import androidx.dynamicanimation.animation.SpringForce
import androidx.recyclerview.widget.RecyclerView
import androidx.viewpager2.widget.ViewPager2
import coil.load
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.playhm.android.core.common.error.WanError
import com.playhm.android.core.designsystem.R as DesignR
import com.playhm.android.core.designsystem.theme.PlayHmThemeManager
import com.playhm.android.core.model.Banner
import com.playhm.android.core.model.TrendBarPoint
import com.playhm.android.core.ui.databinding.ItemBannerSlideBinding
import com.playhm.android.core.ui.databinding.ViewBannerCarouselBinding
import com.playhm.android.core.ui.databinding.ViewPageStateBinding
import com.playhm.android.core.ui.ext.dp
import com.playhm.android.core.ui.ext.toFriendlyMessage

/**
 * Auto-rotating 3-second banner carousel with expanding pill indicators
 * (1:1 parity with `BannerCarousel` in `next-play-hm`).
 */
class BannerCarouselView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : FrameLayout(context, attrs, defStyleAttr) {

    private val binding = ViewBannerCarouselBinding.inflate(LayoutInflater.from(context), this, true)
    private var banners: List<Banner> = emptyList()
    private var onBannerClick: ((Banner) -> Unit)? = null
    private val handler = Handler(Looper.getMainLooper())
    private val autoAdvanceRunnable = object : Runnable {
        override fun run() {
            val count = banners.size
            if (count > 1 && isAttachedToWindow && isShown && isViewportVisible()) {
                val next = (binding.vpBanners.currentItem + 1) % count
                binding.vpBanners.setCurrentItem(next, true)
            }
            handler.postDelayed(this, AUTO_ADVANCE_MS)
        }
    }
    private val visibleCheckRect = android.graphics.Rect()

    private fun isViewportVisible(): Boolean =
        getGlobalVisibleRect(visibleCheckRect) && visibleCheckRect.height() >= height / 20

    private val slideAdapter = object : RecyclerView.Adapter<SlideViewHolder>() {
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): SlideViewHolder {
            val slideBinding = ItemBannerSlideBinding.inflate(
                LayoutInflater.from(parent.context),
                parent,
                false,
            )
            return SlideViewHolder(slideBinding)
        }

        override fun getItemCount(): Int = banners.size

        override fun onBindViewHolder(holder: SlideViewHolder, position: Int) {
            holder.bind(banners[position])
        }
    }

    init {
        binding.vpBanners.adapter = slideAdapter
        binding.vpBanners.registerOnPageChangeCallback(
            object : ViewPager2.OnPageChangeCallback() {
                override fun onPageSelected(position: Int) {
                    updateIndicators(position)
                }

                override fun onPageScrollStateChanged(state: Int) {
                    if (state == ViewPager2.SCROLL_STATE_DRAGGING) {
                        stopAutoAdvance()
                    } else if (state == ViewPager2.SCROLL_STATE_IDLE) {
                        startAutoAdvance()
                    }
                }
            },
        )
    }

    fun submitBanners(items: List<Banner>, onClick: ((Banner) -> Unit)? = null) {
        onBannerClick = onClick
        if (banners == items) return
        banners = items
        isVisible = items.isNotEmpty()
        slideAdapter.notifyDataSetChanged()
        rebuildIndicators(items.size)
        updateIndicators(binding.vpBanners.currentItem.coerceAtLeast(0))
        startAutoAdvance()
    }

    private fun rebuildIndicators(count: Int) {
        binding.layoutBannerIndicators.removeAllViews()
        binding.layoutBannerIndicators.isVisible = count > 1
        if (count <= 1) return
        repeat(count) { idx ->
            val dot = View(context).apply {
                layoutParams = LinearLayout.LayoutParams(dp(6), dp(6)).apply {
                    marginStart = dp(3)
                    marginEnd = dp(3)
                }
                setOnClickListener {
                    binding.vpBanners.setCurrentItem(idx, true)
                }
            }
            binding.layoutBannerIndicators.addView(dot)
        }
    }

    private fun updateIndicators(activeIndex: Int) {
        val count = binding.layoutBannerIndicators.childCount
        if (count == 0) return
        val accent = PlayHmThemeManager.resolveAttrColor(context, DesignR.attr.palAccent)
        val muted = PlayHmThemeManager.resolveAttrColor(context, DesignR.attr.palMuted)
        for (i in 0 until count) {
            val child = binding.layoutBannerIndicators.getChildAt(i)
            val active = i == activeIndex
            val lp = child.layoutParams as LinearLayout.LayoutParams
            lp.width = if (active) dp(18) else dp(6)
            lp.height = dp(6)
            child.layoutParams = lp
            child.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(99).toFloat()
                setColor(if (active) accent else muted)
            }
        }
    }

    private fun startAutoAdvance() {
        handler.removeCallbacks(autoAdvanceRunnable)
        if (banners.size > 1 && isAttachedToWindow) {
            handler.postDelayed(autoAdvanceRunnable, AUTO_ADVANCE_MS)
        }
    }

    private fun stopAutoAdvance() {
        handler.removeCallbacks(autoAdvanceRunnable)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        startAutoAdvance()
    }

    override fun onDetachedFromWindow() {
        stopAutoAdvance()
        super.onDetachedFromWindow()
    }

    private inner class SlideViewHolder(
        private val slideBinding: ItemBannerSlideBinding,
    ) : RecyclerView.ViewHolder(slideBinding.root) {
        fun bind(item: Banner) {
            slideBinding.tvBannerTitle.text = item.title
            slideBinding.ivBannerImage.load(item.imageUrl) {
                crossfade(true)
            }
            slideBinding.root.setOnClickListener {
                onBannerClick?.invoke(item)
            }
        }
    }

    companion object {
        private const val AUTO_ADVANCE_MS = 3_000L
    }
}

/**
 * 7-day trend bar chart (`TrendBars` 1:1 with `next-play-hm/src/components/mine/trend-bars.tsx`).
 * Active days render as accent rounded bars proportional to max; zero days render a subtle 2dp baseline.
 */
class TrendBarsView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {

    private var buckets: List<TrendBarPoint> = emptyList()
    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
    }
    private val rect = RectF()

    fun setData(data: List<TrendBarPoint>) {
        buckets = data
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val desiredH = dp(82)
        val resolvedH = resolveSize(desiredH, heightMeasureSpec)
        super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(resolvedH, MeasureSpec.EXACTLY))
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (buckets.isEmpty()) return
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val density = resources.displayMetrics.density
        val accent = PlayHmThemeManager.resolveAttrColor(context, DesignR.attr.palAccent)
        val muted = PlayHmThemeManager.resolveAttrColor(context, DesignR.attr.palMuted)
        val labelColor = PlayHmThemeManager.resolveAttrColor(context, DesignR.attr.palTextTertiary)
        val labelActiveColor = PlayHmThemeManager.resolveAttrColor(context, DesignR.attr.palTextSecondary)

        val maxValue = (buckets.maxOfOrNull { it.value } ?: 0).coerceAtLeast(1)
        val count = buckets.size
        val slotW = w / count
        val barAreaTop = 18f * density
        val barAreaBottom = h - 18f * density
        val maxBarH = (barAreaBottom - barAreaTop).coerceAtLeast(8f * density)

        labelPaint.textSize = 10f * resources.displayMetrics.scaledDensity

        buckets.forEachIndexed { idx, bucket ->
            val cx = (idx + 0.5f) * slotW
            val barW = (slotW * 0.48f).coerceAtMost(24f * density)
            val barH = if (bucket.value > 0) {
                (maxBarH * (bucket.value.toFloat() / maxValue.toFloat())).coerceAtLeast(6f * density)
            } else {
                2f * density
            }

            barPaint.color = if (bucket.value > 0) accent else muted
            rect.set(cx - barW * 0.5f, barAreaBottom - barH, cx + barW * 0.5f, barAreaBottom)
            canvas.drawRoundRect(rect, 4f * density, 4f * density, barPaint)

            if (bucket.value > 0) {
                labelPaint.color = labelActiveColor
                canvas.drawText(bucket.value.toString(), cx, barAreaBottom - barH - 4f * density, labelPaint)
            }

            labelPaint.color = labelColor
            canvas.drawText(bucket.label, cx, h - 4f * density, labelPaint)
        }
    }
}

/**
 * Segmented control with spring-animated sliding capsule indicator
 * (1:1 parity with `SegmentedTabs` in `next-play-hm`).
 */
class SegmentedTabsView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : FrameLayout(context, attrs, defStyleAttr) {

    data class Segment<T>(
        val key: T,
        val label: String,
    )

    private val pillIndicator = View(context)
    private val row = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }

    private var selectedIndex: Int = 0
    private var pillSpring: SpringAnimation? = null
    private var segmentKeys: List<Any?> = emptyList()

    init {
        setBackgroundResource(DesignR.drawable.bg_segmented_track)
        val pad = dp(3)
        setPadding(pad, pad, pad, pad)

        pillIndicator.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(999).toFloat()
            setColor(PlayHmThemeManager.resolveAttrColor(context, DesignR.attr.palCard))
        }
        addView(pillIndicator, LayoutParams(0, LayoutParams.MATCH_PARENT))
        addView(row, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }

    fun <T> setSegments(
        segments: List<Segment<T>>,
        selectedKey: T,
        onSelected: (T) -> Unit,
    ) {
        row.removeAllViews()
        segmentKeys = segments.map { it.key }
        selectedIndex = segments.indexOfFirst { it.key == selectedKey }.coerceAtLeast(0)
        segments.forEachIndexed { idx, seg ->
            val tv = TextView(context).apply {
                text = seg.label
                gravity = Gravity.CENTER
                textSize = 13f
                minHeight = dp(32)
                setPadding(dp(8), dp(6), dp(8), dp(6))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                setOnClickListener {
                    if (idx == selectedIndex) return@setOnClickListener
                    selectIndex(idx, animate = true)
                    onSelected(seg.key)
                }
            }
            row.addView(tv)
        }
        updateTabStyles()
        post { positionIndicator(animate = false) }
    }

    fun <T> selectKey(key: T, animate: Boolean = false) {
        val index = segmentKeys.indexOfFirst { it == key }
        if (index < 0 || index == selectedIndex) return
        selectIndex(index, animate = animate)
    }

    fun selectIndex(index: Int, animate: Boolean = true) {
        if (index < 0 || index >= row.childCount || index == selectedIndex) return
        selectedIndex = index
        updateTabStyles()
        positionIndicator(animate)
    }

    private fun updateTabStyles() {
        val activeColor = PlayHmThemeManager.resolveAttrColor(context, DesignR.attr.palAccent)
        val inactiveColor = PlayHmThemeManager.resolveAttrColor(context, DesignR.attr.palTextSecondary)
        for (i in 0 until row.childCount) {
            val tv = row.getChildAt(i) as? TextView ?: continue
            val active = i == selectedIndex
            tv.setTextColor(if (active) activeColor else inactiveColor)
            tv.paint.isFakeBoldText = active
        }
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        syncIndicatorBounds(animate = false)
    }

    private fun syncIndicatorBounds(animate: Boolean) {
        val targetView = row.getChildAt(selectedIndex) ?: return
        val segWidth = targetView.width
        val segHeight = row.height
        if (segWidth <= 0 || segHeight <= 0) return

        if (pillIndicator.width != segWidth || pillIndicator.height != segHeight) {
            val lp = pillIndicator.layoutParams as LayoutParams
            lp.width = segWidth
            lp.height = segHeight
            pillIndicator.layoutParams = lp
            pillIndicator.measure(
                MeasureSpec.makeMeasureSpec(segWidth, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(segHeight, MeasureSpec.EXACTLY),
            )
            pillIndicator.layout(
                paddingLeft,
                paddingTop,
                paddingLeft + segWidth,
                paddingTop + segHeight,
            )
        }
        val targetX = targetView.left.toFloat()
        pillSpring?.cancel()
        if (!animate) {
            pillIndicator.translationX = targetX
        } else {
            pillSpring = SpringAnimation(pillIndicator, SpringAnimation.TRANSLATION_X, targetX).apply {
                spring = SpringForce(targetX).apply {
                    stiffness = 460f
                    dampingRatio = 0.78f
                }
                start()
            }
        }
    }

    private fun positionIndicator(animate: Boolean) {
        if (row.width <= 0 || (row.getChildAt(selectedIndex)?.width ?: 0) <= 0) {
            requestLayout()
            return
        }
        syncIndicatorBounds(animate = animate)
    }
}

/**
 * Custom rounded reading progress scrollbar + floating `N%` frosted pill bubble
 * (`ScrollBarIndicator` 1:1 with `next-play-hm/src/components/wan/scroll-bar-indicator.tsx`
 * and HarmonyOS `ScrollBarIndicatorView`):
 * - Right thumb: width 5dp, 4dp from right edge, semi-transparent neutral tint, height =
 *   `clamp((view / content) * view, 36dp, view * 0.20)`
 * - Floating frosted pill on the left of thumb: 22dp height, shows `max(1, floor(progress * 100))%`,
 *   vertically centered on thumb and clamped inside viewport
 * - Appears on scroll when `progress >= 1%`, fades out in 200ms after 700ms idle
 */
class ScrollBarIndicatorView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {

    private var scrollRatio: Float = 0f
    private var viewportRatio: Float = 0.2f
    private var scrollable: Boolean = false

    private val thumbPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bubbleFillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bubbleBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }
    private val bubbleTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        isFakeBoldText = true
    }
    private val rect = RectF()
    private val idleHandler = Handler(Looper.getMainLooper())
    private val fadeOutRunnable = Runnable {
        animate()
            .alpha(0f)
            .setDuration(FADE_DURATION_MS)
            .withEndAction {
                if (alpha == 0f) isVisible = false
            }
            .start()
    }

    init {
        isClickable = false
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        alpha = 0f
        isVisible = false
    }

    fun updateScroll(offset: Int, range: Int, extent: Int) {
        val maxScroll = range - extent
        if (maxScroll <= 0 || extent <= 0) {
            scrollable = false
            idleHandler.removeCallbacks(fadeOutRunnable)
            isVisible = false
            alpha = 0f
            return
        }
        scrollable = true
        viewportRatio = (extent.toFloat() / range.toFloat()).coerceIn(0.05f, 1f)
        scrollRatio = (offset.toFloat() / maxScroll.toFloat()).coerceIn(0f, 1f)

        if (scrollRatio < 0.01f) {
            idleHandler.removeCallbacks(fadeOutRunnable)
            animate().alpha(0f).setDuration(FADE_DURATION_MS).withEndAction {
                if (alpha == 0f) isVisible = false
            }.start()
            return
        }

        if (!isVisible || alpha < 1f) {
            isVisible = true
            animate().cancel()
            animate().alpha(1f).setDuration(FADE_DURATION_MS).start()
        }
        idleHandler.removeCallbacks(fadeOutRunnable)
        idleHandler.postDelayed(fadeOutRunnable, HIDE_DELAY_MS)
        invalidate()
    }

    override fun onDetachedFromWindow() {
        idleHandler.removeCallbacks(fadeOutRunnable)
        animate().cancel()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (!scrollable) return
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val density = resources.displayMetrics.density
        val scaledDensity = resources.displayMetrics.scaledDensity
        val edgeMargin = 4f * density
        val thumbW = 5f * density
        val minThumb = 36f * density
        val maxThumb = (h * MAX_THUMB_RATIO).coerceAtLeast(minThumb)
        val thumbLen = (h * viewportRatio).coerceIn(minThumb, maxThumb)
        val thumbTop = ((h - thumbLen).coerceAtLeast(0f)) * scrollRatio
        val thumbRight = w - edgeMargin
        val thumbLeft = (thumbRight - thumbW).coerceAtLeast(0f)

        // Thumb: low-saturation translucent dark/light bar
        val isDark = PlayHmThemeManager.isDarkTheme(context)
        thumbPaint.color = if (isDark) 0x38FFFFFF else 0x2E000000
        rect.set(thumbLeft, thumbTop, thumbRight, thumbTop + thumbLen)
        canvas.drawRoundRect(rect, thumbW * 0.5f, thumbW * 0.5f, thumbPaint)

        // Frosted percentage pill bubble on the left of thumb (height 22dp, clamped in viewport)
        val percent = (scrollRatio * 100f).toInt().coerceIn(1, 100)
        val label = "$percent%"
        bubbleTextPaint.textSize = 11f * scaledDensity
        bubbleTextPaint.color = PlayHmThemeManager.resolveAttrColor(context, DesignR.attr.palTextSecondary)

        val textWidth = bubbleTextPaint.measureText(label)
        val bubblePadH = 10f * density
        val bubbleW = textWidth + bubblePadH * 2f
        val bubbleH = 22f * density
        val gap = 6f * density
        val bubbleRight = (thumbLeft - gap).coerceAtLeast(bubbleW)
        val bubbleLeft = (bubbleRight - bubbleW).coerceAtLeast(0f)
        val minCenter = bubbleH * 0.5f + 4f * density
        val maxCenter = (h - bubbleH * 0.5f - 4f * density).coerceAtLeast(minCenter)
        val bubbleCenterY = (thumbTop + thumbLen * 0.5f).coerceIn(minCenter, maxCenter)

        bubbleFillPaint.color = PlayHmThemeManager.resolveAttrColor(context, DesignR.attr.palPill)
        bubbleBorderPaint.color = PlayHmThemeManager.resolveAttrColor(context, DesignR.attr.palCardBorder)
        bubbleBorderPaint.strokeWidth = 0.75f * density

        rect.set(
            bubbleLeft,
            bubbleCenterY - bubbleH * 0.5f,
            bubbleRight,
            bubbleCenterY + bubbleH * 0.5f,
        )
        val bubbleRadius = bubbleH * 0.5f
        canvas.drawRoundRect(rect, bubbleRadius, bubbleRadius, bubbleFillPaint)
        canvas.drawRoundRect(rect, bubbleRadius, bubbleRadius, bubbleBorderPaint)

        val baseline = bubbleCenterY - (bubbleTextPaint.descent() + bubbleTextPaint.ascent()) * 0.5f
        canvas.drawText(label, (bubbleLeft + bubbleRight) * 0.5f, baseline, bubbleTextPaint)
    }

    companion object {
        private const val HIDE_DELAY_MS = 700L
        private const val FADE_DURATION_MS = 200L
        private const val MAX_THUMB_RATIO = 0.20f
    }
}

/**
 * Helper binding controller for `view_page_state.xml` (Loading / Error+Detail+Retry / Empty).
 */
class PageStateController(
    private val binding: ViewPageStateBinding,
) {
    fun showLoading() {
        val ctx = binding.root.context
        binding.tvStateLoadingText.text = ctx.getString(DesignR.string.common_loading)
        binding.layoutPageStateRoot.isVisible = true
        binding.groupStateLoading.isVisible = true
        binding.groupStateError.isVisible = false
        binding.tvStateEmpty.isVisible = false
    }

    fun showError(error: Throwable?, onRetry: () -> Unit) {
        val ctx = binding.root.context
        binding.layoutPageStateRoot.isVisible = true
        binding.groupStateLoading.isVisible = false
        binding.groupStateError.isVisible = true
        binding.tvStateEmpty.isVisible = false
        binding.btnStateRetry.text = ctx.getString(DesignR.string.common_retry)
        binding.tvStateErrorMessage.text = error.toFriendlyMessage(ctx)
        val detail = (error as? WanError)?.toString()
        binding.tvStateErrorDetail.isVisible = !detail.isNullOrBlank()
        if (!detail.isNullOrBlank()) {
            binding.tvStateErrorDetail.text = ctx.getString(DesignR.string.error_detail_label, detail)
        }
        binding.btnStateRetry.setOnClickListener { onRetry() }
    }

    fun showEmpty(message: CharSequence? = null) {
        binding.layoutPageStateRoot.isVisible = true
        binding.groupStateLoading.isVisible = false
        binding.groupStateError.isVisible = false
        binding.tvStateEmpty.isVisible = true
        binding.tvStateEmpty.text = message ?: "—"
    }

    fun hide() {
        binding.layoutPageStateRoot.isVisible = false
    }
}

object ConfirmDialogHelper {
    fun show(
        context: Context,
        title: CharSequence,
        message: CharSequence? = null,
        confirmText: CharSequence = context.getString(DesignR.string.common_confirm),
        cancelText: CharSequence = context.getString(DesignR.string.common_cancel),
        onConfirm: () -> Unit,
    ) {
        MaterialAlertDialogBuilder(context)
            .setTitle(title)
            .apply { if (!message.isNullOrBlank()) setMessage(message) }
            .setNegativeButton(cancelText, null)
            .setPositiveButton(confirmText) { _, _ -> onConfirm() }
            .show()
    }
}

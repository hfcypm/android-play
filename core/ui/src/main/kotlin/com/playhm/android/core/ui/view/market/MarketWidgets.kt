package com.playhm.android.core.ui.view.market

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import com.playhm.android.core.designsystem.R as DesignR
import com.playhm.android.core.model.market.FundFlow
import com.playhm.android.core.model.market.MarketBreadth
import com.playhm.android.core.model.market.MarketFormat
import com.playhm.android.core.model.market.SectorRow
import com.playhm.android.core.ui.ext.dp
import kotlin.math.abs
import kotlin.math.max

/**
 * 涨跌分布柱状图（沪深京模块专有）。
 *
 * 横轴 = 涨跌幅整数桶（-10..+10 / -20..+20 / -30..+30，由数据决定），
 * 纵轴 = 家数。柱子按涨跌染色；涨停/跌停两端的柱子加描边。
 */
class BreadthBarView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {

    private var breadth: MarketBreadth? = null
    private var palette: QuotePalette = QuotePalette.default()

    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = dpF(9f) }
    private val axisPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dpF(0.8f)
    }

    fun setData(value: MarketBreadth?, newPalette: QuotePalette = palette) {
        breadth = value
        palette = newPalette
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = resolveSize(dp(320), widthMeasureSpec)
        setMeasuredDimension(width, resolveSize(dp(96), heightMeasureSpec))
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val data = breadth ?: run {
            drawEmpty(canvas)
            return
        }
        val buckets = data.buckets
        if (buckets.isEmpty()) {
            drawEmpty(canvas)
            return
        }

        val labelHeight = dpF(12f)
        val chartTop = dpF(6f)
        val chartBottom = height - labelHeight - dpF(2f)
        val chartWidth = width.toFloat()
        val slot = chartWidth / buckets.size
        val maxCount = max(1, buckets.maxOf { it.count })

        // 0% 分隔线
        axisPaint.color = palette.grid
        buckets.indexOfFirst { it.pct == 0 }.takeIf { it >= 0 }?.let { zeroIndex ->
            val x = slot * (zeroIndex + 0.5f)
            canvas.drawLine(x, chartTop, x, chartBottom, axisPaint)
        }

        val barGap = (slot * 0.18f).coerceAtLeast(dpF(0.6f))
        buckets.forEachIndexed { index, bucket ->
            val ratio = bucket.count.toFloat() / maxCount
            val barHeight = ratio * (chartBottom - chartTop)
            val left = slot * index + barGap
            val right = slot * (index + 1) - barGap
            if (right <= left) return@forEachIndexed
            barPaint.color = when {
                bucket.pct > 0 -> QuoteColors.withAlpha(palette.up, 210)
                bucket.pct < 0 -> QuoteColors.withAlpha(palette.down, 210)
                else -> QuoteColors.withAlpha(palette.flat, 190)
            }
            // 从底部向上画（家数越多越高，观感与涨跌分布图一致）
            canvas.drawRect(left, chartBottom - barHeight, right, chartBottom, barPaint)
        }

        // X 轴标签：最小 / 0 / 最大
        textPaint.color = palette.textTertiary
        textPaint.textAlign = Paint.Align.LEFT
        canvas.drawText("${buckets.first().pct}%", 0f, height - dpF(2f), textPaint)
        textPaint.textAlign = Paint.Align.CENTER
        canvas.drawText("0", chartWidth / 2, height - dpF(2f), textPaint)
        textPaint.textAlign = Paint.Align.RIGHT
        canvas.drawText("+${buckets.last().pct}%", chartWidth, height - dpF(2f), textPaint)
        textPaint.textAlign = Paint.Align.LEFT
    }

    private fun drawEmpty(canvas: Canvas) {
        textPaint.color = palette.textTertiary
        textPaint.textAlign = Paint.Align.CENTER
        canvas.drawText("—", width / 2f, height / 2f, textPaint)
        textPaint.textAlign = Paint.Align.LEFT
    }

    private fun dpF(value: Float): Float = value * resources.displayMetrics.density
    private fun dp(value: Int): Int = (value * resources.displayMetrics.density + 0.5f).toInt()
}

/**
 * 资金流条（主力 / 超大单 / 大单 / 中单 / 小单 五档横向条）。
 *
 * 语义：所有条目**以 0 为中线**，净流入向右、净流出向左，长度按最大绝对值归一化。
 * 这样用户不需要读数字也能一眼看出「谁在买、谁在卖」。
 */
class FundFlowBarView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {

    private var flow: FundFlow? = null
    private var palette: QuotePalette = QuotePalette.default()

    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = dpF(10f) }
    private val centerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dpF(0.9f)
    }

    fun setData(value: FundFlow?, newPalette: QuotePalette = palette) {
        flow = value
        palette = newPalette
        requestLayout()
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = resolveSize(dp(320), widthMeasureSpec)
        setMeasuredDimension(width, resolveSize(dp(112), heightMeasureSpec))
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val data = flow ?: run {
            drawEmpty(canvas)
            return
        }
        val entries = listOf(
            context.getString(DesignR.string.market_fund_main) to data.mainYuan,
            context.getString(DesignR.string.market_fund_super_large) to data.superLargeYuan,
            context.getString(DesignR.string.market_fund_large) to data.largeYuan,
            context.getString(DesignR.string.market_fund_medium) to data.mediumYuan,
            context.getString(DesignR.string.market_fund_small) to data.smallYuan,
        )
        val labelWidth = dpF(42f)
        val valueWidth = dpF(64f)
        val trackLeft = labelWidth
        val trackRight = width - valueWidth
        val trackWidth = (trackRight - trackLeft).coerceAtLeast(1f)
        val rowHeight = height.toFloat() / entries.size
        val barHeight = (rowHeight * 0.46f).coerceAtLeast(dpF(4f))
        val maxAbs = entries.mapNotNull { it.second?.let(::abs) }.maxOrNull()?.coerceAtLeast(1.0) ?: 1.0
        val centerX = (trackLeft + trackRight) / 2f
        val halfWidth = trackWidth / 2f

        trackPaint.color = palette.neutralFill
        centerPaint.color = palette.grid

        entries.forEachIndexed { index, (label, yuan) ->
            val centerY = rowHeight * index + rowHeight / 2f
            val top = centerY - barHeight / 2f
            val bottom = centerY + barHeight / 2f

            // 轨道
            canvas.drawRoundRect(RectF(trackLeft, top, trackRight, bottom), barHeight / 2, barHeight / 2, trackPaint)

            textPaint.color = palette.textSecondary
            textPaint.textAlign = Paint.Align.LEFT
            canvas.drawText(label, 0f, centerY + dpF(3.4f), textPaint)

            if (yuan != null && yuan != 0.0) {
                val ratio = (abs(yuan) / maxAbs).toFloat()
                val length = (halfWidth * ratio).coerceAtLeast(dpF(1.5f))
                barPaint.color = if (yuan > 0) palette.up else palette.down
                if (yuan > 0) {
                    canvas.drawRoundRect(RectF(centerX, top, centerX + length, bottom), barHeight / 2, barHeight / 2, barPaint)
                } else {
                    canvas.drawRoundRect(RectF(centerX - length, top, centerX, bottom), barHeight / 2, barHeight / 2, barPaint)
                }
            }

            textPaint.color = when {
                yuan == null -> palette.textTertiary
                yuan > 0 -> palette.up
                yuan < 0 -> palette.down
                else -> palette.flat
            }
            textPaint.textAlign = Paint.Align.RIGHT
            canvas.drawText(MarketFormat.signedAmount(yuan), width.toFloat(), centerY + dpF(3.4f), textPaint)
        }
        canvas.drawLine(centerX, 0f, centerX, height.toFloat(), centerPaint)
        textPaint.textAlign = Paint.Align.LEFT
    }

    private fun drawEmpty(canvas: Canvas) {
        textPaint.color = palette.textTertiary
        textPaint.textAlign = Paint.Align.CENTER
        canvas.drawText("—", width / 2f, height / 2f, textPaint)
        textPaint.textAlign = Paint.Align.LEFT
    }

    private fun dpF(value: Float): Float = value * resources.displayMetrics.density
    private fun dp(value: Int): Int = (value * resources.displayMetrics.density + 0.5f).toInt()
}

/**
 * 板块热力图（squarified treemap，手绘实现）。
 *
 * 为什么不用第三方 tree map 库：只有这一个页面需要，手写「按面积分配矩形」约 60 行。
 * 算法：按面积从大到小贪心「切片」——每行/列填满后翻转方向，视觉上接近 squarified。
 *
 * 点击回调用 [onSectorClick]。
 */
class SectorTreemapView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {

    private var sectors: List<SectorRow> = emptyList()
    private var palette: QuotePalette = QuotePalette.default()
    private val rects = mutableListOf<Triple<RectF, SectorRow, Boolean>>()

    var onSectorClick: ((SectorRow) -> Unit)? = null

    /** 展示上限（太多矩形文字看不清）。 */
    var maxSectors: Int = 30

    private val cellPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dpF(0.8f)
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = dpF(10f)
        isFakeBoldText = true
    }

    fun setData(value: List<SectorRow>, newPalette: QuotePalette = palette) {
        sectors = value
        palette = newPalette
        computeLayout()
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = resolveSize(dp(320), widthMeasureSpec)
        setMeasuredDimension(width, resolveSize((width * 0.62f).toInt(), heightMeasureSpec))
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        computeLayout()
    }

    private fun computeLayout() {
        rects.clear()
        val items = sectors.take(maxSectors).filter { it.changePct != null }
        if (items.isEmpty() || width <= 0 || height <= 0) return

        // 面积 = 成交额（缺失时退回等分）；按绝对值降序便于排布
        val weights = items.map { (it.amountYuan ?: 0.0).coerceAtLeast(1.0) }
        val totalWeight = weights.sum()
        if (totalWeight <= 0.0) return

        var left = 0f
        var top = 0f
        var right = width.toFloat()
        var bottom = height.toFloat()
        var horizontal = true
        var remainingWeight = totalWeight

        items.forEachIndexed { index, sector ->
            val weight = weights[index]
            val fraction = (weight / remainingWeight).toFloat().coerceIn(0.02f, 1f)
            val cell: RectF
            if (horizontal) {
                val cellHeight = (bottom - top) * fraction
                cell = RectF(left, top, right, top + cellHeight)
                top += cellHeight
            } else {
                val cellWidth = (right - left) * fraction
                cell = RectF(left, top, left + cellWidth, bottom)
                left += cellWidth
            }
            rects.add(Triple(cell, sector, horizontal))
            remainingWeight -= weight
            horizontal = !horizontal
            if (remainingWeight <= 0.0) return
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (rects.isEmpty()) {
            textPaint.color = palette.textTertiary
            textPaint.textAlign = Paint.Align.CENTER
            canvas.drawText("—", width / 2f, height / 2f, textPaint)
            textPaint.textAlign = Paint.Align.LEFT
            return
        }
        borderPaint.color = palette.badgeBg
        rects.forEach { (rect, sector, _) ->
            cellPaint.color = sectorColor(sector.changePct)
            val inset = RectF(rect.left + dpF(1f), rect.top + dpF(1f), rect.right - dpF(1f), rect.bottom - dpF(1f))
            canvas.drawRect(inset, cellPaint)
            canvas.drawRect(inset, borderPaint)

            if (inset.width() > dpF(46f) && inset.height() > dpF(26f)) {
                textPaint.color = 0xF2FFFFFF.toInt()
                textPaint.textAlign = Paint.Align.CENTER
                val cx = inset.centerX()
                canvas.drawText(sector.name, cx, inset.centerY() - dpF(1f), textPaint)
                textPaint.color = 0xCCFFFFFF.toInt()
                canvas.drawText(
                    MarketFormat.pct(sector.changePct),
                    cx,
                    inset.centerY() + dpF(11f),
                    textPaint,
                )
            }
        }
        textPaint.textAlign = Paint.Align.LEFT
    }

    /**
     * 强度映射（`docs/07` §4.4 的 5 档）：
     * | 涨跌幅 | 档位 |
     * | :--- | :--- |
     * | ≥ 5% | 深色强 |
     * | 2%..5% | 中 |
     * | 0..2% | 浅 |
     * | -2%..0 | 浅 |
     * | ≤ -5% | 深色强 |
     */
    private fun sectorColor(changePct: Double?): Int {
        val value = changePct ?: 0.0
        val base = if (value >= 0) palette.up else palette.down
        val alpha = when (abs(value)) {
            in 5.0..Double.MAX_VALUE -> 235
            in 2.0..5.0 -> 190
            else -> 140
        }
        return QuoteColors.withAlpha(base, alpha)
    }

    override fun onTouchEvent(event: android.view.MotionEvent): Boolean {
        if (event.actionMasked == android.view.MotionEvent.ACTION_UP) {
            rects.firstOrNull { it.first.contains(event.x, event.y) }?.let { (_, sector, _) ->
                onSectorClick?.invoke(sector)
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    /** 测试用：当前布局出的矩形数。 */
    fun cellCount(): Int = rects.size

    private fun dpF(value: Float): Float = value * resources.displayMetrics.density
    private fun dp(value: Int): Int = (value * resources.displayMetrics.density + 0.5f).toInt()
}

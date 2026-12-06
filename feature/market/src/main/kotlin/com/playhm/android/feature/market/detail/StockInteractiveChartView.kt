package com.playhm.android.feature.market.detail

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.util.AttributeSet
import android.util.TypedValue
import android.view.MotionEvent
import android.view.View
import androidx.core.graphics.ColorUtils
import com.playhm.android.core.designsystem.R as DesignR
import com.playhm.android.core.model.StockCandleBar
import com.playhm.android.core.model.StockIntradaySeries
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

data class StockChartScrubState(
    val isActive: Boolean,
    val headline: String,
    val subline: String = "",
    val deltaSign: Int = 0, // >0 up (red), <0 down (green), 0 flat
)

/**
 * High-framerate custom Canvas financial chart supporting:
 * 1. **Intraday 1D / 5D Mode**: Smooth price polyline + gradient area fill + amber VWAP average line
 *    + dashed previous-close baseline + dual Y-axis (price & symmetric % change) + volume sub-chart.
 * 2. **QFQ Day / Week / Month K-Line Mode**: Standard A-Share red-up / green-down candlesticks
 *    (wick + body) + MA5 / MA10 / MA20 moving average curves + visible range high/low callouts + volume bars.
 * 3. **Interactive Touch Crosshair**: Press or drag horizontally to inspect exact minute/candle OHLCV.
 */
class StockInteractiveChartView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {

    private enum class RenderMode { EMPTY, INTRADAY, KLINE }

    private var mode: RenderMode = RenderMode.EMPTY
    private var intradaySeries: StockIntradaySeries? = null
    private var klineBars: List<StockCandleBar> = emptyList()
    private var scrubIndex: Int = -1
    var onScrubListener: ((StockChartScrubState) -> Unit)? = null

    private val density = resources.displayMetrics.density
    private val scaledDensity = resources.displayMetrics.scaledDensity

    private fun dp(v: Float): Float = v * density
    private fun sp(v: Float): Float = v * scaledDensity

    // Theme-resolved colors
    private val isDarkSurface: Boolean by lazy {
        val bg = resolveAttrColor(DesignR.attr.palBgMid, Color.WHITE)
        ColorUtils.calculateLuminance(bg) < 0.42
    }

    val upRedColor: Int
        get() = if (isDarkSurface) Color.parseColor("#FF5252") else Color.parseColor("#E53935")
    val downGreenColor: Int
        get() = if (isDarkSurface) Color.parseColor("#26C281") else Color.parseColor("#00A86B")
    private val vwapAmberColor: Int
        get() = if (isDarkSurface) Color.parseColor("#FFB74D") else Color.parseColor("#F59E0B")
    private val ma5Color: Int
        get() = if (isDarkSurface) Color.parseColor("#FFB74D") else Color.parseColor("#F59E0B")
    private val ma10Color: Int
        get() = if (isDarkSurface) Color.parseColor("#64B5F6") else Color.parseColor("#2563EB")
    private val ma20Color: Int
        get() = if (isDarkSurface) Color.parseColor("#CE93D8") else Color.parseColor("#9333EA")

    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(0.75f)
    }
    private val dashBaselinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1f)
        pathEffect = DashPathEffect(floatArrayOf(dp(4f), dp(3.5f)), 0f)
    }
    private val priceLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1.75f)
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
    }
    private val avgLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1.25f)
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
    }
    private val areaFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val candlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeWidth = dp(1.15f)
    }
    private val maPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1.2f)
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
    }
    private val volumePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val axisTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = sp(10f)
        typeface = Typeface.MONOSPACE
    }
    private val legendTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = sp(10.5f)
        typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
    }
    private val crosshairPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1f)
        pathEffect = DashPathEffect(floatArrayOf(dp(3f), dp(2.5f)), 0f)
    }
    private val crosshairBadgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val crosshairDotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val linePath = Path()
    private val fillPath = Path()
    private val avgPath = Path()
    private val ma5Path = Path()
    private val ma10Path = Path()
    private val ma20Path = Path()
    private val mainRect = RectF()
    private val volRect = RectF()
    private val badgeRect = RectF()

    fun submitIntraday(series: StockIntradaySeries) {
        mode = RenderMode.INTRADAY
        intradaySeries = series
        klineBars = emptyList()
        scrubIndex = -1
        cachedGradientKey = 0
        notifyDefaultHeader()
        invalidate()
    }

    fun submitKline(bars: List<StockCandleBar>) {
        mode = RenderMode.KLINE
        intradaySeries = null
        // Display most recent 66 candles cleanly on mobile/tablet viewports
        klineBars = if (bars.size > VISIBLE_KLINE_CAP) bars.takeLast(VISIBLE_KLINE_CAP) else bars
        scrubIndex = -1
        notifyDefaultHeader()
        invalidate()
    }

    fun clearChart() {
        mode = RenderMode.EMPTY
        intradaySeries = null
        klineBars = emptyList()
        scrubIndex = -1
        invalidate()
    }

    private var cachedGradientKey: Int = 0

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= dp(40f) || h <= dp(60f)) return

        val textSecondary = resolveAttrColor(DesignR.attr.palTextSecondary, Color.GRAY)
        val textTertiary = resolveAttrColor(DesignR.attr.palTextTertiary, Color.LTGRAY)
        val borderSubtle = ColorUtils.setAlphaComponent(textTertiary, if (isDarkSurface) 46 else 36)

        gridPaint.color = borderSubtle
        dashBaselinePaint.color = ColorUtils.setAlphaComponent(textSecondary, 130)
        axisTextPaint.color = textTertiary
        crosshairPaint.color = ColorUtils.setAlphaComponent(textSecondary, 190)
        crosshairBadgePaint.color = resolveAttrColor(DesignR.attr.palTextPrimary, Color.BLACK)

        val topLegendH = dp(20f)
        val xAxisLabelH = dp(18f)
        val gapH = dp(8f)
        val sidePad = dp(6f)
        val usableH = h - topLegendH - xAxisLabelH - gapH
        val mainH = usableH * 0.73f
        val volH = usableH - mainH

        mainRect.set(sidePad, topLegendH, w - sidePad, topLegendH + mainH)
        volRect.set(sidePad, mainRect.bottom + xAxisLabelH + gapH * 0.2f, w - sidePad, h - dp(2f))
        // Adjust so X-axis labels sit neatly between mainRect and volRect
        val totalPlotH = h - topLegendH - dp(4f)
        val adjustedMainH = (totalPlotH - xAxisLabelH) * 0.74f
        val adjustedVolH = (totalPlotH - xAxisLabelH) - adjustedMainH
        mainRect.set(sidePad, topLegendH, w - sidePad, topLegendH + adjustedMainH)
        volRect.set(sidePad, mainRect.bottom + xAxisLabelH, w - sidePad, mainRect.bottom + xAxisLabelH + adjustedVolH)

        drawPlotGrid(canvas)

        when (mode) {
            RenderMode.INTRADAY -> intradaySeries?.let { drawIntraday(canvas, it) }
            RenderMode.KLINE -> if (klineBars.isNotEmpty()) drawKline(canvas, klineBars)
            RenderMode.EMPTY -> Unit
        }
    }

    private fun drawPlotGrid(canvas: Canvas) {
        // Outer subtle frame + 3 horizontal subdivisions on main chart
        canvas.drawRect(mainRect, gridPaint)
        for (i in 1..3) {
            val y = mainRect.top + (mainRect.height() * i / 4f)
            canvas.drawLine(mainRect.left, y, mainRect.right, y, gridPaint)
        }
        for (i in 1..3) {
            val x = mainRect.left + (mainRect.width() * i / 4f)
            canvas.drawLine(x, mainRect.top, x, mainRect.bottom, gridPaint)
        }
        canvas.drawRect(volRect, gridPaint)
        val midVolY = volRect.centerY()
        canvas.drawLine(volRect.left, midVolY, volRect.right, midVolY, gridPaint)
    }

    private fun drawIntraday(canvas: Canvas, series: StockIntradaySeries) {
        val pts = series.points
        if (pts.isEmpty()) return

        val prevClose = series.prevClose.takeIf { it > 0.0 } ?: pts.first().price
        var maxDeviation = 0.0
        for (pt in pts) {
            maxDeviation = max(maxDeviation, abs(pt.price - prevClose))
            maxDeviation = max(maxDeviation, abs(pt.avgPrice - prevClose))
        }
        val minSpan = prevClose * 0.004 // At least ±0.40% span so flat stocks look clean
        val halfSpan = max(maxDeviation * 1.12, minSpan)
        val maxPrice = prevClose + halfSpan
        val minPrice = (prevClose - halfSpan).coerceAtLeast(0.01)
        val priceRange = (maxPrice - minPrice).coerceAtLeast(0.0001)

        val totalSlots = if (series.days == 1) max(241, pts.size) else max(pts.size, 2)
        fun xAt(index: Int): Float {
            if (totalSlots <= 1) return mainRect.left
            return mainRect.left + (index.toFloat() / (totalSlots - 1).toFloat()) * mainRect.width()
        }
        fun yForPrice(p: Double): Float {
            val ratio = ((maxPrice - p) / priceRange).toFloat().coerceIn(0f, 1f)
            return mainRect.top + ratio * mainRect.height()
        }

        // Top legend: Price & VWAP average
        val activePt = pts.getOrNull(scrubIndex) ?: pts.last()
        val lastDelta = activePt.price - prevClose
        val trendColor = when {
            lastDelta > 0.0001 -> upRedColor
            lastDelta < -0.0001 -> downGreenColor
            else -> resolveAttrColor(DesignR.attr.palTextSecondary, Color.GRAY)
        }
        legendTextPaint.color = trendColor
        val priceLegend = "价 ${fmtPrice(activePt.price)}"
        canvas.drawText(priceLegend, mainRect.left + dp(2f), mainRect.top - dp(5f), legendTextPaint)
        val w1 = legendTextPaint.measureText(priceLegend)
        legendTextPaint.color = vwapAmberColor
        canvas.drawText("均 ${fmtPrice(activePt.avgPrice)}", mainRect.left + dp(12f) + w1, mainRect.top - dp(5f), legendTextPaint)

        // Dashed prevClose baseline
        val baseY = yForPrice(prevClose)
        canvas.drawLine(mainRect.left, baseY, mainRect.right, baseY, dashBaselinePaint)

        // Build price & VWAP paths
        linePath.reset()
        fillPath.reset()
        avgPath.reset()

        pts.forEachIndexed { i, pt ->
            val x = xAt(i)
            val y = yForPrice(pt.price)
            val avgY = yForPrice(pt.avgPrice)
            if (i == 0) {
                linePath.moveTo(x, y)
                fillPath.moveTo(x, mainRect.bottom)
                fillPath.lineTo(x, y)
                avgPath.moveTo(x, avgY)
            } else {
                linePath.lineTo(x, y)
                fillPath.lineTo(x, y)
                avgPath.lineTo(x, avgY)
            }
            if (i == pts.lastIndex) {
                fillPath.lineTo(x, mainRect.bottom)
                fillPath.close()
            }
        }

        val gradKey = (mainRect.height().roundToInt() shl 4) xor trendColor
        if (cachedGradientKey != gradKey) {
            cachedGradientKey = gradKey
            areaFillPaint.shader = LinearGradient(
                0f,
                mainRect.top,
                0f,
                mainRect.bottom,
                ColorUtils.setAlphaComponent(trendColor, if (isDarkSurface) 72 else 52),
                ColorUtils.setAlphaComponent(trendColor, 4),
                Shader.TileMode.CLAMP,
            )
        }
        canvas.drawPath(fillPath, areaFillPaint)

        avgLinePaint.color = vwapAmberColor
        canvas.drawPath(avgPath, avgLinePaint)

        priceLinePaint.color = trendColor
        canvas.drawPath(linePath, priceLinePaint)

        // Left & Right Y-Axis labels (Up red at top, PrevClose middle, Down green at bottom)
        val topPct = ((maxPrice - prevClose) / prevClose) * 100.0
        val botPct = ((minPrice - prevClose) / prevClose) * 100.0
        drawYAxisPair(
            canvas = canvas,
            y = mainRect.top + dp(10f),
            leftText = fmtPrice(maxPrice),
            rightText = String.format(Locale.US, "+%.2f%%", abs(topPct)),
            color = upRedColor,
        )
        drawYAxisPair(
            canvas = canvas,
            y = baseY - dp(3f),
            leftText = fmtPrice(prevClose),
            rightText = "0.00%",
            color = resolveAttrColor(DesignR.attr.palTextTertiary, Color.GRAY),
        )
        drawYAxisPair(
            canvas = canvas,
            y = mainRect.bottom - dp(3f),
            leftText = fmtPrice(minPrice),
            rightText = String.format(Locale.US, "-%.2f%%", abs(botPct)),
            color = downGreenColor,
        )

        // X-Axis time labels between mainRect and volRect
        val xLabelY = mainRect.bottom + dp(13f)
        axisTextPaint.color = resolveAttrColor(DesignR.attr.palTextTertiary, Color.GRAY)
        if (series.days == 1) {
            axisTextPaint.textAlign = Paint.Align.LEFT
            canvas.drawText("09:30", mainRect.left, xLabelY, axisTextPaint)
            axisTextPaint.textAlign = Paint.Align.CENTER
            canvas.drawText("11:30/13:00", mainRect.centerX(), xLabelY, axisTextPaint)
            axisTextPaint.textAlign = Paint.Align.RIGHT
            canvas.drawText("15:00", mainRect.right, xLabelY, axisTextPaint)
        } else {
            axisTextPaint.textAlign = Paint.Align.LEFT
            canvas.drawText(pts.first().time.take(5), mainRect.left, xLabelY, axisTextPaint)
            axisTextPaint.textAlign = Paint.Align.CENTER
            canvas.drawText(pts[pts.size / 2].time.take(5), mainRect.centerX(), xLabelY, axisTextPaint)
            axisTextPaint.textAlign = Paint.Align.RIGHT
            canvas.drawText(pts.last().time.take(5), mainRect.right, xLabelY, axisTextPaint)
        }
        axisTextPaint.textAlign = Paint.Align.LEFT

        // Volume sub-chart
        val maxVol = (pts.maxOfOrNull { it.volumeHands } ?: 1L).coerceAtLeast(1L)
        val barStep = mainRect.width() / totalSlots.toFloat()
        val halfBar = max(dp(0.6f), barStep * 0.36f)
        pts.forEachIndexed { i, pt ->
            val prevP = if (i > 0) pts[i - 1].price else prevClose
            volumePaint.color = if (pt.price >= prevP) {
                ColorUtils.setAlphaComponent(upRedColor, 200)
            } else {
                ColorUtils.setAlphaComponent(downGreenColor, 200)
            }
            val cx = xAt(i)
            val barH = (pt.volumeHands.toFloat() / maxVol.toFloat()) * (volRect.height() - dp(4f))
            canvas.drawRect(
                cx - halfBar,
                volRect.bottom - barH.coerceAtLeast(dp(1f)),
                cx + halfBar,
                volRect.bottom,
                volumePaint,
            )
        }
        axisTextPaint.color = resolveAttrColor(DesignR.attr.palTextTertiary, Color.GRAY)
        canvas.drawText("VOL ${fmtHands(activePt.volumeHands)}", volRect.left + dp(4f), volRect.top + dp(10f), axisTextPaint)

        // Interactive Crosshair
        if (scrubIndex in pts.indices) {
            val pt = pts[scrubIndex]
            val cx = xAt(scrubIndex)
            val cy = yForPrice(pt.price)
            drawCrosshairOverlay(
                canvas = canvas,
                cx = cx,
                cy = cy,
                priceLabel = fmtPrice(pt.price),
                timeLabel = pt.time,
                dotColor = trendColor,
            )
        }
    }

    private fun drawKline(canvas: Canvas, bars: List<StockCandleBar>) {
        var maxHigh = Double.NEGATIVE_INFINITY
        var minLow = Double.POSITIVE_INFINITY
        var highIdx = 0
        var lowIdx = 0

        bars.forEachIndexed { idx, b ->
            if (b.high > maxHigh) {
                maxHigh = b.high
                highIdx = idx
            }
            if (b.low < minLow) {
                minLow = b.low
                lowIdx = idx
            }
            b.ma5?.let {
                maxHigh = max(maxHigh, it)
                minLow = min(minLow, it)
            }
            b.ma10?.let {
                maxHigh = max(maxHigh, it)
                minLow = min(minLow, it)
            }
            b.ma20?.let {
                maxHigh = max(maxHigh, it)
                minLow = min(minLow, it)
            }
        }

        val pad = ((maxHigh - minLow) * 0.08).coerceAtLeast(maxHigh * 0.005)
        val topVal = maxHigh + pad
        val botVal = (minLow - pad).coerceAtLeast(0.01)
        val range = (topVal - botVal).coerceAtLeast(0.0001)

        val count = bars.size.coerceAtLeast(1)
        val slotW = mainRect.width() / count.toFloat()
        val halfBody = (slotW * 0.36f).coerceIn(dp(1.2f), dp(6.5f))

        fun xCenter(i: Int): Float = mainRect.left + (i + 0.5f) * slotW
        fun yForVal(v: Double): Float {
            val r = ((topVal - v) / range).toFloat().coerceIn(0f, 1f)
            return mainRect.top + r * mainRect.height()
        }

        // Top MA5 / MA10 / MA20 legend
        val focusBar = bars.getOrNull(scrubIndex) ?: bars.last()
        var legendX = mainRect.left + dp(2f)
        val legendY = mainRect.top - dp(5f)
        focusBar.ma5?.let {
            val txt = "MA5:${fmtPrice(it)}"
            legendTextPaint.color = ma5Color
            canvas.drawText(txt, legendX, legendY, legendTextPaint)
            legendX += legendTextPaint.measureText(txt) + dp(10f)
        }
        focusBar.ma10?.let {
            val txt = "MA10:${fmtPrice(it)}"
            legendTextPaint.color = ma10Color
            canvas.drawText(txt, legendX, legendY, legendTextPaint)
            legendX += legendTextPaint.measureText(txt) + dp(10f)
        }
        focusBar.ma20?.let {
            val txt = "MA20:${fmtPrice(it)}"
            legendTextPaint.color = ma20Color
            canvas.drawText(txt, legendX, legendY, legendTextPaint)
        }

        // Draw candlesticks + volume bars
        val maxVol = (bars.maxOfOrNull { it.volumeHands } ?: 1L).coerceAtLeast(1L)
        ma5Path.reset()
        ma10Path.reset()
        ma20Path.reset()
        var ma5Started = false
        var ma10Started = false
        var ma20Started = false

        bars.forEachIndexed { i, bar ->
            val cx = xCenter(i)
            val isUp = bar.close >= bar.open
            val color = if (isUp) upRedColor else downGreenColor
            candlePaint.color = color

            val highY = yForVal(bar.high)
            val lowY = yForVal(bar.low)
            val openY = yForVal(bar.open)
            val closeY = yForVal(bar.close)

            // Upper & lower shadow wick
            candlePaint.style = Paint.Style.STROKE
            canvas.drawLine(cx, highY, cx, lowY, candlePaint)

            // Candle body
            val topBody = min(openY, closeY)
            val botBody = max(openY, closeY)
            candlePaint.style = Paint.Style.FILL
            if (botBody - topBody < dp(1.2f)) {
                canvas.drawRect(cx - halfBody, topBody - dp(0.6f), cx + halfBody, topBody + dp(0.6f), candlePaint)
            } else {
                canvas.drawRect(cx - halfBody, topBody, cx + halfBody, botBody, candlePaint)
            }

            // Moving average curves
            bar.ma5?.let { v ->
                val y = yForVal(v)
                if (!ma5Started) {
                    ma5Path.moveTo(cx, y)
                    ma5Started = true
                } else {
                    ma5Path.lineTo(cx, y)
                }
            }
            bar.ma10?.let { v ->
                val y = yForVal(v)
                if (!ma10Started) {
                    ma10Path.moveTo(cx, y)
                    ma10Started = true
                } else {
                    ma10Path.lineTo(cx, y)
                }
            }
            bar.ma20?.let { v ->
                val y = yForVal(v)
                if (!ma20Started) {
                    ma20Path.moveTo(cx, y)
                    ma20Started = true
                } else {
                    ma20Path.lineTo(cx, y)
                }
            }

            // Volume bar
            volumePaint.color = ColorUtils.setAlphaComponent(color, 200)
            val volH = (bar.volumeHands.toFloat() / maxVol.toFloat()) * (volRect.height() - dp(4f))
            canvas.drawRect(
                cx - halfBody,
                volRect.bottom - volH.coerceAtLeast(dp(1f)),
                cx + halfBody,
                volRect.bottom,
                volumePaint,
            )
        }

        if (ma5Started) {
            maPaint.color = ma5Color
            canvas.drawPath(ma5Path, maPaint)
        }
        if (ma10Started) {
            maPaint.color = ma10Color
            canvas.drawPath(ma10Path, maPaint)
        }
        if (ma20Started) {
            maPaint.color = ma20Color
            canvas.drawPath(ma20Path, maPaint)
        }

        // Visible high / low price callout markers
        drawExtremeCallout(canvas, xCenter(highIdx), yForVal(bars[highIdx].high), fmtPrice(bars[highIdx].high), isHigh = true)
        drawExtremeCallout(canvas, xCenter(lowIdx), yForVal(bars[lowIdx].low), fmtPrice(bars[lowIdx].low), isHigh = false)

        // Left Y-axis ticks
        val tertiary = resolveAttrColor(DesignR.attr.palTextTertiary, Color.GRAY)
        axisTextPaint.color = tertiary
        axisTextPaint.textAlign = Paint.Align.LEFT
        canvas.drawText(fmtPrice(topVal), mainRect.left + dp(3f), mainRect.top + dp(10f), axisTextPaint)
        canvas.drawText(fmtPrice((topVal + botVal) / 2.0), mainRect.left + dp(3f), mainRect.centerY() - dp(2f), axisTextPaint)
        canvas.drawText(fmtPrice(botVal), mainRect.left + dp(3f), mainRect.bottom - dp(3f), axisTextPaint)

        // X-Axis dates
        val xLabelY = mainRect.bottom + dp(13f)
        axisTextPaint.textAlign = Paint.Align.LEFT
        canvas.drawText(bars.first().date, mainRect.left, xLabelY, axisTextPaint)
        axisTextPaint.textAlign = Paint.Align.CENTER
        canvas.drawText(bars[bars.size / 2].date, mainRect.centerX(), xLabelY, axisTextPaint)
        axisTextPaint.textAlign = Paint.Align.RIGHT
        canvas.drawText(bars.last().date, mainRect.right, xLabelY, axisTextPaint)
        axisTextPaint.textAlign = Paint.Align.LEFT

        canvas.drawText("VOL ${fmtHands(focusBar.volumeHands)}", volRect.left + dp(4f), volRect.top + dp(10f), axisTextPaint)

        // Interactive Crosshair
        if (scrubIndex in bars.indices) {
            val bar = bars[scrubIndex]
            val cx = xCenter(scrubIndex)
            val cy = yForVal(bar.close)
            val dotColor = if (bar.close >= bar.open) upRedColor else downGreenColor
            drawCrosshairOverlay(
                canvas = canvas,
                cx = cx,
                cy = cy,
                priceLabel = fmtPrice(bar.close),
                timeLabel = bar.date,
                dotColor = dotColor,
            )
        }
    }

    private fun drawExtremeCallout(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        priceText: String,
        isHigh: Boolean,
    ) {
        axisTextPaint.color = resolveAttrColor(DesignR.attr.palTextSecondary, Color.DKGRAY)
        val alignRight = cx > mainRect.centerX()
        val label = if (alignRight) "$priceText →" else "← $priceText"
        axisTextPaint.textAlign = if (alignRight) Paint.Align.RIGHT else Paint.Align.LEFT
        val offsetX = if (alignRight) -dp(3f) else dp(3f)
        val offsetY = if (isHigh) dp(8f) else -dp(3f)
        canvas.drawText(
            label,
            (cx + offsetX).coerceIn(mainRect.left + dp(2f), mainRect.right - dp(2f)),
            (cy + offsetY).coerceIn(mainRect.top + dp(10f), mainRect.bottom - dp(3f)),
            axisTextPaint,
        )
        axisTextPaint.textAlign = Paint.Align.LEFT
    }

    private fun drawYAxisPair(
        canvas: Canvas,
        y: Float,
        leftText: String,
        rightText: String,
        color: Int,
    ) {
        axisTextPaint.color = color
        axisTextPaint.textAlign = Paint.Align.LEFT
        canvas.drawText(leftText, mainRect.left + dp(3f), y, axisTextPaint)
        axisTextPaint.textAlign = Paint.Align.RIGHT
        canvas.drawText(rightText, mainRect.right - dp(3f), y, axisTextPaint)
        axisTextPaint.textAlign = Paint.Align.LEFT
    }

    private fun drawCrosshairOverlay(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        priceLabel: String,
        timeLabel: String,
        dotColor: Int,
    ) {
        canvas.drawLine(cx, mainRect.top, cx, volRect.bottom, crosshairPaint)
        canvas.drawLine(mainRect.left, cy, mainRect.right, cy, crosshairPaint)

        crosshairDotPaint.color = Color.WHITE
        canvas.drawCircle(cx, cy, dp(4.5f), crosshairDotPaint)
        crosshairDotPaint.color = dotColor
        canvas.drawCircle(cx, cy, dp(3f), crosshairDotPaint)

        // Price pill on Y-axis
        val pWidth = axisTextPaint.measureText(priceLabel) + dp(10f)
        val pHeight = dp(16f)
        val pillLeft = if (cx > mainRect.centerX()) mainRect.left else (mainRect.right - pWidth)
        val pillTop = (cy - pHeight / 2f).coerceIn(mainRect.top, mainRect.bottom - pHeight)
        badgeRect.set(pillLeft, pillTop, pillLeft + pWidth, pillTop + pHeight)
        val accent = resolveAttrColor(DesignR.attr.palAccent, dotColor)
        crosshairBadgePaint.color = accent
        canvas.drawRoundRect(badgeRect, dp(4f), dp(4f), crosshairBadgePaint)
        axisTextPaint.color = Color.WHITE
        axisTextPaint.textAlign = Paint.Align.CENTER
        canvas.drawText(priceLabel, badgeRect.centerX(), badgeRect.bottom - dp(4f), axisTextPaint)

        // Time pill on X-axis
        val tWidth = axisTextPaint.measureText(timeLabel) + dp(10f)
        val tLeft = (cx - tWidth / 2f).coerceIn(mainRect.left, mainRect.right - tWidth)
        badgeRect.set(tLeft, mainRect.bottom + dp(1f), tLeft + tWidth, mainRect.bottom + dp(17f))
        canvas.drawRoundRect(badgeRect, dp(4f), dp(4f), crosshairBadgePaint)
        canvas.drawText(timeLabel, badgeRect.centerX(), badgeRect.bottom - dp(4f), axisTextPaint)
        axisTextPaint.textAlign = Paint.Align.LEFT
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        val hasData = (mode == RenderMode.INTRADAY && !intradaySeries?.points.isNullOrEmpty()) ||
            (mode == RenderMode.KLINE && klineBars.isNotEmpty())
        if (!hasData) return super.onTouchEvent(event)

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN,
            MotionEvent.ACTION_MOVE,
            -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                updateScrubFromTouch(event.x)
                return true
            }
            MotionEvent.ACTION_UP,
            MotionEvent.ACTION_CANCEL,
            -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                scrubIndex = -1
                notifyDefaultHeader()
                invalidate()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun updateScrubFromTouch(touchX: Float) {
        if (mainRect.width() <= 1f) return
        val clampedX = touchX.coerceIn(mainRect.left, mainRect.right)
        val ratio = (clampedX - mainRect.left) / mainRect.width()

        when (mode) {
            RenderMode.INTRADAY -> {
                val series = intradaySeries ?: return
                val pts = series.points
                if (pts.isEmpty()) return
                val totalSlots = if (series.days == 1) max(241, pts.size) else max(pts.size, 2)
                val idx = (ratio * (totalSlots - 1)).roundToInt().coerceIn(0, pts.lastIndex)
                if (idx != scrubIndex) {
                    scrubIndex = idx
                    val pt = pts[idx]
                    val prev = series.prevClose.takeIf { it > 0.0 } ?: pts.first().price
                    val pct = ((pt.price - prev) / prev) * 100.0
                    val signStr = if (pct >= 0) "+" else ""
                    onScrubListener?.invoke(
                        StockChartScrubState(
                            isActive = true,
                            headline = "${pt.time}   现价 ${fmtPrice(pt.price)} ($signStr${String.format(Locale.US, "%.2f%%", pct)})",
                            subline = "均价 ${fmtPrice(pt.avgPrice)} · 量 ${fmtHands(pt.volumeHands)}",
                            deltaSign = pct.compareTo(0.0),
                        ),
                    )
                    invalidate()
                }
            }
            RenderMode.KLINE -> {
                if (klineBars.isEmpty()) return
                val idx = (ratio * klineBars.size).toInt().coerceIn(0, klineBars.lastIndex)
                if (idx != scrubIndex) {
                    scrubIndex = idx
                    val b = klineBars[idx]
                    val pct = b.changePercent
                        ?: (if (b.open > 0) ((b.close - b.open) / b.open) * 100.0 else 0.0)
                    val signStr = if (pct >= 0) "+" else ""
                    onScrubListener?.invoke(
                        StockChartScrubState(
                            isActive = true,
                            headline = "${b.date}  开${fmtPrice(b.open)} 高${fmtPrice(b.high)} 低${fmtPrice(b.low)} 收${fmtPrice(b.close)}",
                            subline = "涨跌 $signStr${String.format(Locale.US, "%.2f%%", pct)} · 量 ${fmtHands(b.volumeHands)}",
                            deltaSign = (b.close - b.open).compareTo(0.0),
                        ),
                    )
                    invalidate()
                }
            }
            RenderMode.EMPTY -> Unit
        }
    }

    private fun notifyDefaultHeader() {
        onScrubListener?.invoke(
            StockChartScrubState(
                isActive = false,
                headline = context.getString(DesignR.string.stock_chart_touch_hint),
            ),
        )
    }

    private fun fmtPrice(v: Double): String =
        if (v >= 1000.0) String.format(Locale.US, "%.2f", v) else String.format(Locale.US, "%.2f", v)

    private fun fmtHands(hands: Long): String = when {
        hands >= 100_000_000L -> String.format(Locale.US, "%.2f亿手", hands / 100_000_000.0)
        hands >= 10_000L -> String.format(Locale.US, "%.2f万手", hands / 10_000.0)
        else -> "${hands}手"
    }

    private fun resolveAttrColor(attrRes: Int, fallback: Int): Int {
        val tv = TypedValue()
        return if (context.theme.resolveAttribute(attrRes, tv, true)) tv.data else fallback
    }

    companion object {
        private const val VISIBLE_KLINE_CAP = 66
    }
}

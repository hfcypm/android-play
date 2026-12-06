package com.playhm.android.core.ui.view.market

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import com.playhm.android.core.model.market.MinutePoint
import com.playhm.android.core.model.market.MinuteSeries
import com.playhm.android.core.ui.ext.dp
import kotlin.math.max
import kotlin.math.min

/**
 * 分时图（价格线 + 均价线 + 成交量柱 + 昨收基准线 + 十字光标）。
 *
 * 设计取舍：
 * - **完全自绘**，不引第三方图表库：本模块只需要「折线 + 柱 + 十字线」，引 MPAndroidChart 会多 2MB 依赖。
 * - 横向拖动只移动**十字光标**，不缩放、不滚动（评审决策 ③：缩放留二期）。
 * - 右侧固定 ±[rangePct]% 价格轴，中间是昨收虚线；上下两栏高度比 3:1。
 * - 颜色由 [QuotePalette] 注入，因此天然支持「红涨绿跌 / 绿涨红跌」切换。
 *
 * 用法：`setData(series, palette)` → `invalidate()`；触摸由本 View 自己消费。
 */
class MinuteLineView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {

    private var series: MinuteSeries? = null
    private var palette: QuotePalette = QuotePalette.default()

    /** 十字光标位置（0..points.size-1）；-1 表示未激活。 */
    private var cursorIndex: Int = -1
    private var pressed = false

    var onCursorChanged: ((MinutePoint?, Int) -> Unit)? = null

    /** 价格轴上下浮动比例（A 股指数分时通常是 ±1%，个股看涨跌幅）。 */
    var rangePct: Double = 1.0
        set(value) {
            field = value.coerceIn(0.2, 30.0)
            invalidate()
        }

    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dpF(1.6f)
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
    }
    private val avgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dpF(1.2f)
        pathEffect = android.graphics.DashPathEffect(floatArrayOf(dpF(3f), dpF(2.5f)), 0f)
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dpF(0.7f)
    }
    private val baseLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dpF(0.9f)
        pathEffect = android.graphics.DashPathEffect(floatArrayOf(dpF(4f), dpF(3f)), 0f)
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = dpF(9.5f)
    }
    private val volumePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val crosshairPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeWidth = dpF(0.8f)
    }
    private val cursorBadgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

    private val pricePath = Path()
    private val avgPath = Path()
    private val fillPath = Path()
    private val contentRect = RectF()

    fun setData(value: MinuteSeries?, newPalette: QuotePalette = palette, newRangePct: Double? = null) {
        series = value
        palette = newPalette
        newRangePct?.let { rangePct = it }
        cursorIndex = -1
        invalidate()
    }

    fun setPalette(newPalette: QuotePalette) {
        palette = newPalette
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = resolveSize(dp(320), widthMeasureSpec)
        // 宽高比 3:2（分时图天然扁），但不低于 140dp
        val desiredHeight = max(dp(140), (width * 0.62f).toInt())
        val height = resolveSize(desiredHeight, heightMeasureSpec)
        setMeasuredDimension(width, height)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val points = series?.points.orEmpty()
        val labelGutter = dpF(34f) // 右侧价格轴留白
        contentRect.set(0f, 0f, width - labelGutter, height.toFloat())
        if (contentRect.width() <= 0f || contentRect.height() <= 0f) return

        val chartBottom = contentRect.height() * 0.74f
        val volumeTop = chartBottom + dpF(6f)
        val volumeBottom = contentRect.height() - dpF(2f)

        drawGrid(canvas, chartBottom, volumeTop, volumeBottom)

        if (points.isEmpty()) {
            textPaint.color = palette.textTertiary
            textPaint.textAlign = Paint.Align.CENTER
            canvas.drawText("—", contentRect.centerX(), chartBottom * 0.5f, textPaint)
            textPaint.textAlign = Paint.Align.LEFT
            return
        }

        val (minPrice, maxPrice) = priceBounds(points)
        val span = (maxPrice - minPrice).takeIf { it > 1e-9 } ?: 1.0

        // 显式声明为函数类型：既要内部调用，也要传给 drawCrosshair。
        // （局部 fun 不能裸名当值传递，必须 ::yOf 或先赋给函数类型变量）
        val yOf: (Double) -> Float = { price ->
            (chartBottom - ((price - minPrice) / span * chartBottom).toFloat()).coerceIn(0f, chartBottom)
        }

        val xOf: (Int) -> Float = { index ->
            if (points.size <= 1) 0f else contentRect.width() * index / (points.size - 1).toFloat()
        }

        // 成交量最大柱（用于柱高归一化）
        val maxVolume = points.maxOfOrNull { it.volumeHand ?: 0L }?.coerceAtLeast(1L) ?: 1L

        // 价格线 + 面积填充
        pricePath.reset()
        fillPath.reset()
        avgPath.reset()
        var started = false
        var avgStarted = false
        points.forEachIndexed { index, point ->
            val x = xOf(index)
            val price = point.price
            if (price == null) {
                started = false
            } else {
                val y = yOf(price)
                if (!started) {
                    pricePath.moveTo(x, y)
                    fillPath.moveTo(x, chartBottom)
                    fillPath.lineTo(x, y)
                    started = true
                } else {
                    pricePath.lineTo(x, y)
                    fillPath.lineTo(x, y)
                }
            }
            val avg = point.avgPrice
            if (avg == null) {
                avgStarted = false
            } else {
                val avgY = yOf(avg)
                if (!avgStarted) {
                    avgPath.moveTo(x, avgY)
                    avgStarted = true
                } else {
                    avgPath.lineTo(x, avgY)
                }
            }
        }
        // 收口填充路径（沿底边回到起点）
        if (started) {
            val lastX = xOf(points.indexOfLast { it.price != null })
            fillPath.lineTo(lastX, chartBottom)
            fillPath.close()
        }

        fillPaint.color = palette.accentLine
        fillPaint.alpha = 26
        if (!fillPath.isEmpty) canvas.drawPath(fillPath, fillPaint)

        linePaint.color = palette.accentLine
        if (!pricePath.isEmpty) canvas.drawPath(pricePath, linePaint)

        avgPaint.color = palette.maYellow
        if (!avgPath.isEmpty) canvas.drawPath(avgPath, avgPaint)

        // 成交量柱（按涨跌染色）
        val prevClose = series?.prevClose ?: points.firstOrNull { it.price != null }?.price ?: 0.0
        val barWidth = max(dpF(1.2f), contentRect.width() / max(points.size, 1) * 0.62f)
        points.forEachIndexed { index, point ->
            val volume = point.volumeHand ?: return@forEachIndexed
            val x = xOf(index)
            val barTop = volumeBottom - (volume.toFloat() / maxVolume) * (volumeBottom - volumeTop)
            // palette.up/.down 是普通 Int，没有 copy()；用 withAlpha 做半透明填充
            val price = point.price
            volumePaint.color = when {
                price == null -> palette.textTertiary
                price >= prevClose -> QuoteColors.withAlpha(palette.up, 120)
                else -> QuoteColors.withAlpha(palette.down, 120)
            }
            canvas.drawRect(x - barWidth * 0.5f, barTop, x + barWidth * 0.5f, volumeBottom, volumePaint)
        }

        // 昨收基准线
        if (prevClose in minPrice..maxPrice) {
            baseLinePaint.color = palette.textTertiary
            val baseY = yOf(prevClose)
            canvas.drawLine(0f, baseY, contentRect.width(), baseY, baseLinePaint)
        }

        // 时间轴（09:30 / 10:30 / 11:30|13:00 / 14:00 / 15:00）
        drawTimeAxis(canvas, points, chartBottom)

        // 十字光标
        if (cursorIndex in points.indices) {
            drawCrosshair(canvas, points, cursorIndex, chartBottom, yOf, xOf)
        }
    }

    private fun priceBounds(points: List<MinutePoint>): Pair<Double, Double> {
        val prevClose = series?.prevClose
        var minValue = Double.MAX_VALUE
        var maxValue = -Double.MAX_VALUE
        points.forEach { point ->
            point.price?.let { price ->
                minValue = min(minValue, price)
                maxValue = max(maxValue, price)
            }
            point.avgPrice?.let { avg ->
                minValue = min(minValue, avg)
                maxValue = max(maxValue, avg)
            }
        }
        if (minValue > maxValue) {
            val center = prevClose ?: 0.0
            return center * (1 - rangePct / 100) to center * (1 + rangePct / 100)
        }
        // 以昨收为中心对称，保证基准线在正中间（A 股习惯）
        val base = prevClose ?: ((minValue + maxValue) / 2)
        val deviation = max(maxValue - base, base - minValue)
        val pad = max(deviation * 1.12, base * rangePct / 100)
        val lower = min(base - pad, minValue)
        val upper = max(base + pad, maxValue)
        return lower to upper
    }

    private fun drawGrid(canvas: Canvas, chartBottom: Float, volumeTop: Float, volumeBottom: Float) {
        gridPaint.color = palette.grid
        val rows = 4
        for (i in 0..rows) {
            val y = chartBottom * i / rows
            canvas.drawLine(0f, y, contentRect.width(), y, gridPaint)
        }
        // 竖线：4 等分
        for (i in 1..3) {
            val x = contentRect.width() * i / 4
            canvas.drawLine(x, 0f, x, volumeBottom, gridPaint)
        }
        canvas.drawLine(0f, volumeTop - dpF(3f), contentRect.width(), volumeTop - dpF(3f), gridPaint)
        // 右侧轴
        canvas.drawLine(contentRect.width(), 0f, contentRect.width(), volumeBottom, gridPaint)
    }

    private fun drawTimeAxis(canvas: Canvas, points: List<MinutePoint>, chartBottom: Float) {
        textPaint.color = palette.textTertiary
        textPaint.textAlign = Paint.Align.CENTER
        val labels = listOf(0 to "09:30", points.size / 2 to "11:30/13:00", (points.size - 1).coerceAtLeast(0) to "15:00")
        labels.forEach { (index, text) ->
            val x = if (points.size <= 1) 0f else contentRect.width() * index / (points.size - 1).toFloat()
            val clampedX = x.coerceIn(dpF(18f), contentRect.width() - dpF(18f))
            canvas.drawText(text, clampedX, chartBottom - dpF(3f), textPaint)
        }
        textPaint.textAlign = Paint.Align.LEFT
    }

    private fun drawCrosshair(
        canvas: Canvas,
        points: List<MinutePoint>,
        index: Int,
        chartBottom: Float,
        yOf: (Double) -> Float,
        xOf: (Int) -> Float,
    ) {
        val point = points[index]
        crosshairPaint.color = palette.crosshair
        val x = xOf(index)
        canvas.drawLine(x, 0f, x, chartBottom, crosshairPaint)
        point.price?.let { price ->
            val y = yOf(price)
            canvas.drawLine(0f, y, contentRect.width(), y, crosshairPaint)
            // 价格标签（右侧）
            val label = com.playhm.android.core.model.market.MarketFormat.price(price)
            textPaint.color = palette.textPrimary
            textPaint.textAlign = Paint.Align.LEFT
            cursorBadgePaint.color = palette.badgeBg
            val labelWidth = textPaint.measureText(label) + dpF(6f)
            val labelHeight = dpF(14f)
            canvas.drawRoundRect(
                RectF(contentRect.width() + dpF(2f), y - labelHeight / 2, contentRect.width() + dpF(2f) + labelWidth, y + labelHeight / 2),
                dpF(3f),
                dpF(3f),
                cursorBadgePaint,
            )
            canvas.drawText(label, contentRect.width() + dpF(5f), y + dpF(3.4f), textPaint)
        }
        // 时间标签（底部）
        textPaint.color = palette.textPrimary
        textPaint.textAlign = Paint.Align.CENTER
        val timeLabel = point.time
        cursorBadgePaint.color = palette.badgeBg
        val timeWidth = textPaint.measureText(timeLabel) + dpF(8f)
        canvas.drawRoundRect(
            RectF(x - timeWidth / 2, chartBottom - dpF(15f), x + timeWidth / 2, chartBottom - dpF(2f)),
            dpF(3f),
            dpF(3f),
            cursorBadgePaint,
        )
        canvas.drawText(timeLabel, x, chartBottom - dpF(5f), textPaint)
        textPaint.textAlign = Paint.Align.LEFT
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val points = series?.points.orEmpty()
        if (points.isEmpty()) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                pressed = true
                parent?.requestDisallowInterceptTouchEvent(true)
                updateCursor(event.x, points)
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                pressed = false
                parent?.requestDisallowInterceptTouchEvent(false)
                cursorIndex = -1
                onCursorChanged?.invoke(null, -1)
                invalidate()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun updateCursor(x: Float, points: List<MinutePoint>) {
        val labelGutter = dpF(34f)
        val chartWidth = (width - labelGutter).coerceAtLeast(1f)
        val ratio = (x / chartWidth).coerceIn(0f, 1f)
        val index = if (points.size <= 1) 0 else (ratio * (points.size - 1)).toInt()
        if (index != cursorIndex) {
            cursorIndex = index
            onCursorChanged?.invoke(points[index], index)
            invalidate()
        }
    }

    /** 当前光标点（测试与外部读数用）。 */
    fun currentCursorIndex(): Int = cursorIndex

    fun isCursorActive(): Boolean = pressed && cursorIndex >= 0

    private fun dpF(value: Float): Float = value * resources.displayMetrics.density

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density + 0.5f).toInt()

    /** 供外部判断「价格是否相对昨收为涨」，用于标题颜色。 */
    fun latestChangePct(): Double? {
        val prevClose = series?.prevClose ?: return null
        val last = series?.points?.lastOrNull { it.price != null }?.price ?: return null
        if (prevClose <= 0.0) return null
        return (last - prevClose) / prevClose * 100.0
    }

    /** 价格轴上下限（测试用：验证以昨收对称）。 */
    fun currentPriceBounds(): Pair<Double, Double>? =
        series?.points?.takeIf { it.isNotEmpty() }?.let { priceBounds(it) }

    /** 是否已加载数据。 */
    fun hasData(): Boolean = series?.points?.isNotEmpty() == true
}

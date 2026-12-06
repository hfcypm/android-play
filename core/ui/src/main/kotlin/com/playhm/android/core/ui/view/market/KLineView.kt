package com.playhm.android.core.ui.view.market

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import com.playhm.android.core.designsystem.R as DesignR
import com.playhm.android.core.model.market.Candle
import com.playhm.android.core.model.market.CandleSeries
import com.playhm.android.core.model.market.MarketFormat
import kotlin.math.max
import kotlin.math.min

/**
 * K 线图：蜡烛 + 均线（MA5/10/20）+ 成交量 + 十字光标。
 *
 * 一期范围（评审决策 ③）：
 * - ✅ 十字光标 + **单指横向拖动**移动光标
 * - ✅ 日/周/月 + 分钟级（数据由调用方给）
 * - ❌ 双指缩放 + 左右滚动（二期）；因此这里始终**画满全部蜡烛**，不做 viewport。
 *
 * 画布布局：主图 0..70%，量图 72%..100%，右侧留 40dp 给价格轴。
 */
class KLineView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {

    private var series: CandleSeries? = null
    private var palette: QuotePalette = QuotePalette.default()

    /** 十字光标所在蜡烛下标；-1 = 未激活。 */
    private var cursorIndex: Int = -1
    private var pressed = false

    var onCursorChanged: ((Candle?, Int) -> Unit)? = null

    /** 是否画均线（详情页图表开关）。 */
    var showMa: Boolean = true
        set(value) {
            field = value
            invalidate()
        }

    /** 是否画成交量栏。 */
    var showVolume: Boolean = true
        set(value) {
            field = value
            invalidate()
        }

    private val candlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val wickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dpF(1f)
    }
    private val ma5Paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dpF(1.3f)
    }
    private val ma10Paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dpF(1.3f)
    }
    private val ma20Paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dpF(1.3f)
    }
    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dpF(0.7f)
    }
    private val crosshairPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeWidth = dpF(0.8f)
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = dpF(9.5f) }
    private val badgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val ma5Path = Path()
    private val ma10Path = Path()
    private val ma20Path = Path()
    private val contentRect = RectF()

    private val ma5Values = ArrayList<Double?>()
    private val ma10Values = ArrayList<Double?>()
    private val ma20Values = ArrayList<Double?>()

    fun setData(value: CandleSeries?, newPalette: QuotePalette = palette) {
        series = value
        palette = newPalette
        cursorIndex = -1
        recomputeMa()
        invalidate()
    }

    fun setPalette(newPalette: QuotePalette) {
        palette = newPalette
        invalidate()
    }

    private fun recomputeMa() {
        val candles = series?.candles.orEmpty()
        ma5Values.clear()
        ma10Values.clear()
        ma20Values.clear()
        candles.forEachIndexed { index, _ ->
            ma5Values.add(movingAverage(candles, index, 5))
            ma10Values.add(movingAverage(candles, index, 10))
            ma20Values.add(movingAverage(candles, index, 20))
        }
    }

    private fun movingAverage(candles: List<Candle>, index: Int, window: Int): Double? {
        if (index + 1 < window) return null
        var sum = 0.0
        for (i in index - window + 1..index) sum += candles[i].close
        return sum / window
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = resolveSize(dp(320), widthMeasureSpec)
        val desiredHeight = max(dp(200), (width * 0.78f).toInt())
        setMeasuredDimension(width, resolveSize(desiredHeight, heightMeasureSpec))
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val candles = series?.candles.orEmpty()
        val labelGutter = dpF(40f)
        contentRect.set(0f, 0f, width - labelGutter, height.toFloat())
        if (contentRect.width() <= 0f || contentRect.height() <= 0f) return

        val mainBottom = contentRect.height() * 0.70f
        val volumeTop = mainBottom + dpF(5f)
        val volumeBottom = contentRect.height() - dpF(2f)

        gridPaint.color = palette.grid
        for (i in 0..4) {
            val y = mainBottom * i / 4
            canvas.drawLine(0f, y, contentRect.width(), y, gridPaint)
        }
        for (i in 1..3) {
            val x = contentRect.width() * i / 4
            canvas.drawLine(x, 0f, x, volumeBottom, gridPaint)
        }
        if (showVolume) {
            canvas.drawLine(0f, volumeTop - dpF(3f), contentRect.width(), volumeTop - dpF(3f), gridPaint)
        }
        canvas.drawLine(contentRect.width(), 0f, contentRect.width(), volumeBottom, gridPaint)

        if (candles.isEmpty()) {
            textPaint.color = palette.textTertiary
            textPaint.textAlign = Paint.Align.CENTER
            canvas.drawText("—", contentRect.centerX(), mainBottom * 0.5f, textPaint)
            textPaint.textAlign = Paint.Align.LEFT
            return
        }

        // 价格范围（含均线，避免均线出框）
        var minPrice = Double.MAX_VALUE
        var maxPrice = -Double.MAX_VALUE
        candles.forEach {
            minPrice = min(minPrice, it.low)
            maxPrice = max(maxPrice, it.high)
        }
        if (showMa) {
            listOf(ma5Values, ma10Values, ma20Values).forEach { values ->
                values.forEach { value ->
                    value?.let {
                        minPrice = min(minPrice, it)
                        maxPrice = max(maxPrice, it)
                    }
                }
            }
        }
        val pad = (maxPrice - minPrice).coerceAtLeast(0.01) * 0.04
        minPrice -= pad
        maxPrice += pad
        val priceSpan = (maxPrice - minPrice).coerceAtLeast(1e-9)

        val slotWidth = contentRect.width() / candles.size
        val bodyWidth = (slotWidth * 0.68f).coerceAtLeast(dpF(1.2f))

        fun yOf(price: Double): Float =
            (mainBottom - ((price - minPrice) / priceSpan * mainBottom).toFloat()).coerceIn(0f, mainBottom)

        fun xOf(index: Int): Float = slotWidth * (index + 0.5f)

        val maxVolume = candles.maxOfOrNull { it.volumeHand }?.coerceAtLeast(1L) ?: 1L

        candles.forEachIndexed { index, candle ->
            val x = xOf(index)
            val rising = candle.close >= candle.open
            val color = if (rising) palette.up else palette.down
            // 影线
            wickPaint.color = color
            canvas.drawLine(x, yOf(candle.high), x, yOf(candle.low), wickPaint)
            // 实体
            val openY = yOf(candle.open)
            val closeY = yOf(candle.close)
            val top = min(openY, closeY)
            val bottom = max(openY, closeY)
            candlePaint.color = color
            if (bottom - top < dpF(1f)) {
                canvas.drawRect(x - bodyWidth / 2, top, x + bodyWidth / 2, top + dpF(1f), candlePaint)
            } else {
                canvas.drawRect(x - bodyWidth / 2, top, x + bodyWidth / 2, bottom, candlePaint)
            }
            // 成交量
            if (showVolume) {
                val barTop = volumeBottom - (candle.volumeHand.toFloat() / maxVolume) * (volumeBottom - volumeTop)
                candlePaint.color = QuoteColors.withAlpha(color, 150)
                canvas.drawRect(x - bodyWidth / 2, barTop, x + bodyWidth / 2, volumeBottom, candlePaint)
            }
        }

        if (showMa) {
            drawMaLine(canvas, ma5Values, ::xOf, ::yOf, ma5Path, ma5Paint, MA5_COLOR)
            drawMaLine(canvas, ma10Values, ::xOf, ::yOf, ma10Path, ma10Paint, MA10_COLOR)
            drawMaLine(canvas, ma20Values, ::xOf, ::yOf, ma20Path, ma20Paint, MA20_COLOR)
            drawMaLegend(canvas, candles)
        }

        drawPriceAxis(canvas, minPrice, maxPrice, ::yOf, mainBottom)
        drawDateAxis(canvas, candles, mainBottom)

        if (cursorIndex in candles.indices) {
            drawCrosshair(canvas, candles, cursorIndex, mainBottom, volumeBottom, ::yOf, ::xOf)
        }
    }

    private inline fun drawMaLine(
        canvas: Canvas,
        values: List<Double?>,
        xOf: (Int) -> Float,
        yOf: (Double) -> Float,
        path: Path,
        paint: Paint,
        color: Int,
    ) {
        path.reset()
        var started = false
        values.forEachIndexed { index, value ->
            if (value == null) {
                started = false
                return@forEachIndexed
            }
            val x = xOf(index)
            val y = yOf(value)
            if (!started) {
                path.moveTo(x, y)
                started = true
            } else {
                path.lineTo(x, y)
            }
        }
        paint.color = color
        if (!path.isEmpty) canvas.drawPath(path, paint)
    }

    private fun drawMaLegend(canvas: Canvas, candles: List<Candle>) {
        textPaint.textAlign = Paint.Align.LEFT
        var x = dpF(4f)
        val y = dpF(11f)
        fun legend(text: String, color: Int) {
            textPaint.color = color
            canvas.drawText(text, x, y, textPaint)
            x += textPaint.measureText(text) + dpF(6f)
        }
        val lastIndex = candles.size - 1
        ma5Values.getOrNull(lastIndex)?.let { legend("MA5 ${MarketFormat.price(it)}", MA5_COLOR) }
        ma10Values.getOrNull(lastIndex)?.let { legend("MA10 ${MarketFormat.price(it)}", MA10_COLOR) }
        ma20Values.getOrNull(lastIndex)?.let { legend("MA20 ${MarketFormat.price(it)}", MA20_COLOR) }
    }

    private fun drawPriceAxis(
        canvas: Canvas,
        minPrice: Double,
        maxPrice: Double,
        yOf: (Double) -> Float,
        mainBottom: Float,
    ) {
        textPaint.color = palette.textTertiary
        textPaint.textAlign = Paint.Align.LEFT
        for (i in 0..4) {
            val price = maxPrice - (maxPrice - minPrice) * i / 4
            val y = yOf(price).coerceIn(dpF(9f), mainBottom - dpF(2f))
            canvas.drawText(MarketFormat.price(price), contentRect.width() + dpF(3f), y, textPaint)
        }
    }

    private fun drawDateAxis(canvas: Canvas, candles: List<Candle>, mainBottom: Float) {
        textPaint.color = palette.textTertiary
        textPaint.textAlign = Paint.Align.CENTER
        val indices = listOf(0, candles.size / 2, candles.size - 1).distinct()
        indices.forEach { index ->
            val label = candles[index].date.takeLast(5)
            val x = contentRect.width() * (index + 0.5f) / candles.size
            textPaint.textAlign = if (index == 0) Paint.Align.LEFT else if (index == candles.size - 1) Paint.Align.RIGHT else Paint.Align.CENTER
            canvas.drawText(label, x.coerceIn(0f, contentRect.width()), mainBottom - dpF(3f), textPaint)
        }
        textPaint.textAlign = Paint.Align.LEFT
    }

    private fun drawCrosshair(
        canvas: Canvas,
        candles: List<Candle>,
        index: Int,
        mainBottom: Float,
        volumeBottom: Float,
        yOf: (Double) -> Float,
        xOf: (Int) -> Float,
    ) {
        val candle = candles[index]
        val x = xOf(index)
        crosshairPaint.color = palette.crosshair
        canvas.drawLine(x, 0f, x, volumeBottom, crosshairPaint)
        val y = yOf(candle.close)
        canvas.drawLine(0f, y, contentRect.width(), y, crosshairPaint)

        // 右侧价格标签
        badgePaint.color = palette.badgeBg
        val priceLabel = MarketFormat.price(candle.close)
        textPaint.color = palette.forChange(candle.close - candle.open)
        textPaint.textAlign = Paint.Align.LEFT
        val priceWidth = textPaint.measureText(priceLabel) + dpF(6f)
        canvas.drawRoundRect(
            RectF(contentRect.width() + dpF(1f), y - dpF(7f), contentRect.width() + dpF(1f) + priceWidth, y + dpF(7f)),
            dpF(3f),
            dpF(3f),
            badgePaint,
        )
        canvas.drawText(priceLabel, contentRect.width() + dpF(4f), y + dpF(3.4f), textPaint)

        // 顶部信息条：日期 + 开高低收 + 涨跌幅
        val info = context.getString(
            DesignR.string.market_candle_ohlc,
            candle.date,
            MarketFormat.price(candle.open),
            MarketFormat.price(candle.high),
            MarketFormat.price(candle.low),
            MarketFormat.price(candle.close),
        )
        badgePaint.color = palette.badgeBg
        val infoWidth = textPaint.measureText(info) + dpF(10f)
        canvas.drawRoundRect(RectF(dpF(2f), dpF(2f), dpF(2f) + infoWidth, dpF(18f)), dpF(4f), dpF(4f), badgePaint)
        canvas.drawText(info, dpF(7f), dpF(13f), textPaint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val candles = series?.candles.orEmpty()
        if (candles.isEmpty()) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                pressed = true
                parent?.requestDisallowInterceptTouchEvent(true)
                updateCursor(event.x, candles)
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

    private fun updateCursor(x: Float, candles: List<Candle>) {
        val labelGutter = dpF(40f)
        val chartWidth = (width - labelGutter).coerceAtLeast(1f)
        val slot = chartWidth / candles.size
        val index = (x / slot).toInt().coerceIn(0, candles.size - 1)
        if (index != cursorIndex) {
            cursorIndex = index
            onCursorChanged?.invoke(candles[index], index)
            invalidate()
        }
    }

    /** 测试用：当前光标下标。 */
    fun currentCursorIndex(): Int = cursorIndex

    /** 十字光标是否激活（按住状态）。 */
    fun isCursorActive(): Boolean = pressed && cursorIndex >= 0

    fun hasData(): Boolean = series?.candles?.isNotEmpty() == true

    /** 测试用：读取均线（[which] = 5/10/20）。 */
    fun maValues(which: Int): List<Double?> = when (which) {
        5 -> ma5Values.toList()
        10 -> ma10Values.toList()
        else -> ma20Values.toList()
    }

    private fun dpF(value: Float): Float = value * resources.displayMetrics.density

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density + 0.5f).toInt()

    companion object {
        /** MA 配色（与涨跌配色无关，始终固定，便于跨 App 辨识）。 */
        private const val MA5_COLOR = 0xFFE9A227.toInt()
        private const val MA10_COLOR = 0xFF54A0FF.toInt()
        private const val MA20_COLOR = 0xFFB06AB3.toInt()
    }
}

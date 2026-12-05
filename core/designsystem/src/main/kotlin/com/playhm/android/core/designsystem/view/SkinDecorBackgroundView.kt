package com.playhm.android.core.designsystem.view

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.provider.Settings
import android.util.AttributeSet
import android.view.View
import android.view.animation.LinearInterpolator
import com.playhm.android.core.designsystem.R
import com.playhm.android.core.designsystem.theme.PlayHmThemeManager
import com.playhm.android.core.model.AppSkin
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * Full-screen non-interactive ambient gradient + holiday skin ornament & particle renderer
 * (1:1 parity with `next-play-hm/src/app/skins.css`, `skin-decor.tsx`, and `ornaments.tsx`).
 *
 * - Draws 180-degree 3-stop palette background (`palBgTop` -> `palBgMid` -> `palBgBottom`)
 * - Draws background scene ornaments + foreground animated particles strictly beneath UI content
 * - Non-interactive (`isClickable = false`, `importantForAccessibility = NO`)
 * - Respects system `ANIMATOR_DURATION_SCALE == 0f` (`prefers-reduced-motion` equivalent)
 */
class SkinDecorBackgroundView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {

    var skin: AppSkin = AppSkin.NONE
        set(value) {
            if (field == value) return
            field = value
            updateAnimatorState()
            invalidate()
        }

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val shapePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val reusablePath = Path()
    private val reusableRect = RectF()

    private var cachedWidth = -1
    private var cachedHeight = -1
    private var bgShader: LinearGradient? = null

    private var animTimeSec: Float = 0f
    private val ticker = ValueAnimator.ofFloat(0f, 3600f).apply {
        duration = 3_600_000L
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener { anim ->
            animTimeSec = anim.animatedValue as Float
            invalidate()
        }
    }

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        isClickable = false
        isFocusable = false
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        updateAnimatorState()
    }

    override fun onDetachedFromWindow() {
        ticker.cancel()
        super.onDetachedFromWindow()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        rebuildBackgroundShader(w, h)
    }

    private fun rebuildBackgroundShader(w: Int, h: Int) {
        if (w <= 0 || h <= 0) return
        cachedWidth = w
        cachedHeight = h
        val top = PlayHmThemeManager.resolveAttrColor(context, R.attr.palBgTop)
        val mid = PlayHmThemeManager.resolveAttrColor(context, R.attr.palBgMid)
        val bottom = PlayHmThemeManager.resolveAttrColor(context, R.attr.palBgBottom)
        bgShader = LinearGradient(
            0f,
            0f,
            0f,
            h.toFloat(),
            intArrayOf(top, mid, bottom),
            floatArrayOf(0f, 0.4f, 1f),
            Shader.TileMode.CLAMP,
        )
    }

    fun refreshThemeColors() {
        rebuildBackgroundShader(width, height)
        invalidate()
    }

    private fun isReducedMotion(): Boolean {
        val scale = runCatching {
            Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
        }.getOrDefault(1f)
        return scale == 0f
    }

    private fun updateAnimatorState() {
        if (!isAttachedToWindow || skin == AppSkin.NONE || isReducedMotion()) {
            ticker.cancel()
            animTimeSec = 0f
        } else if (!ticker.isStarted) {
            ticker.start()
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        if (bgShader == null || cachedWidth != width || cachedHeight != height) {
            rebuildBackgroundShader(width, height)
        }
        bgPaint.shader = bgShader
        canvas.drawRect(0f, 0f, w, h, bgPaint)

        if (skin == AppSkin.NONE) return
        val dark = PlayHmThemeManager.isDarkTheme(context)
        val density = resources.displayMetrics.density

        when (skin) {
            AppSkin.SPRING_FESTIVAL -> drawSpringFestival(canvas, w, h, density, dark)
            AppSkin.CHRISTMAS -> drawChristmas(canvas, w, h, density, dark)
            AppSkin.HALLOWEEN -> drawHalloween(canvas, w, h, density, dark)
            AppSkin.MID_AUTUMN -> drawMidAutumn(canvas, w, h, density, dark)
            AppSkin.QIXI -> drawQixi(canvas, w, h, density, dark)
            AppSkin.DUANWU -> drawDuanwu(canvas, w, h, density, dark)
            AppSkin.NONE -> Unit
        }
    }

    private fun drawSpringFestival(canvas: Canvas, w: Float, h: Float, dp: Float, dark: Boolean) {
        // Warm golden top glow
        shapePaint.shader = RadialGradient(
            w * 0.5f,
            0f,
            w * 0.7f,
            if (dark) 0x33F6D365 else 0x55F6D365,
            Color.TRANSPARENT,
            Shader.TileMode.CLAMP,
        )
        canvas.drawRect(0f, 0f, w, h * 0.45f, shapePaint)
        shapePaint.shader = null

        // Hanging lanterns top-left & top-right (gentle sway)
        val swayA = sin(animTimeSec * 1.4f) * 4f
        val swayB = sin(animTimeSec * 1.4f + 1.5f) * -4f
        drawLantern(canvas, w * 0.12f, 0f, 52f * dp, swayA)
        drawLantern(canvas, w * 0.88f, 0f, 44f * dp, swayB)

        // Twinkling 4-point golden sparks
        val sparkColor = if (dark) 0xFFFFE08A.toInt() else 0xFFF0C14B.toInt()
        SPARK_SEEDS.forEachIndexed { index, seed ->
            val phase = (animTimeSec / seed.duration + seed.delay) % 1f
            val alpha = ((0.25f + 0.65f * (0.5f + 0.5f * sin(phase * 2f * PI.toFloat()))) * 255).toInt()
            drawStar4(
                canvas = canvas,
                cx = w * seed.leftPct,
                cy = h * seed.topPct,
                radius = seed.sizeDp * 0.5f * dp,
                color = (sparkColor and 0x00FFFFFF) or (alpha shl 24),
            )
        }
    }

    private fun drawLantern(canvas: Canvas, anchorX: Float, anchorY: Float, widthPx: Float, angleDeg: Float) {
        canvas.save()
        canvas.translate(anchorX, anchorY)
        canvas.rotate(angleDeg)
        val bodyRx = widthPx * 0.42f
        val bodyRy = widthPx * 0.50f
        val bodyCy = widthPx * 0.85f

        strokePaint.color = 0xFFE3B341.toInt()
        strokePaint.strokeWidth = widthPx * 0.04f
        canvas.drawLine(0f, 0f, 0f, bodyCy - bodyRy, strokePaint)

        shapePaint.color = 0xFFD9202B.toInt()
        reusableRect.set(-bodyRx, bodyCy - bodyRy, bodyRx, bodyCy + bodyRy)
        canvas.drawOval(reusableRect, shapePaint)

        strokePaint.color = 0x8CF6D365.toInt()
        strokePaint.strokeWidth = widthPx * 0.025f
        reusableRect.set(-bodyRx * 0.55f, bodyCy - bodyRy, bodyRx * 0.55f, bodyCy + bodyRy)
        canvas.drawOval(reusableRect, strokePaint)

        shapePaint.color = 0xFFE3B341.toInt()
        canvas.drawRoundRect(
            -bodyRx * 0.4f,
            bodyCy - bodyRy - widthPx * 0.06f,
            bodyRx * 0.4f,
            bodyCy - bodyRy + widthPx * 0.04f,
            4f,
            4f,
            shapePaint,
        )
        canvas.drawRoundRect(
            -bodyRx * 0.4f,
            bodyCy + bodyRy - widthPx * 0.04f,
            bodyRx * 0.4f,
            bodyCy + bodyRy + widthPx * 0.06f,
            4f,
            4f,
            shapePaint,
        )
        strokePaint.color = 0xFFC8102E.toInt()
        strokePaint.strokeWidth = widthPx * 0.06f
        canvas.drawLine(0f, bodyCy + bodyRy + widthPx * 0.06f, 0f, bodyCy + bodyRy + widthPx * 0.42f, strokePaint)
        canvas.restore()
    }

    private fun drawChristmas(canvas: Canvas, w: Float, h: Float, dp: Float, dark: Boolean) {
        // String of holiday fairy lights across top
        strokePaint.color = if (dark) 0x66FFFFFF else 0x8816382A.toInt()
        strokePaint.strokeWidth = 1.5f * dp
        reusablePath.reset()
        val segments = 4
        val segW = w / segments
        reusablePath.moveTo(0f, 8f * dp)
        for (i in 0 until segments) {
            reusablePath.quadTo(
                (i + 0.5f) * segW,
                26f * dp,
                (i + 1f) * segW,
                8f * dp,
            )
        }
        canvas.drawPath(reusablePath, strokePaint)

        val bulbPalette = intArrayOf(0xFFE03131.toInt(), 0xFFF59F00.toInt(), 0xFF2F9E44.toInt(), 0xFF1971C2.toInt())
        for (idx in 0 until 12) {
            val seg = idx / 3
            val slot = idx % 3
            val bx = seg * segW + segW * floatArrayOf(0.25f, 0.5f, 0.75f)[slot]
            val by = floatArrayOf(15f, 19f, 15f)[slot] * dp
            val pulse = 0.55f + 0.45f * sin(animTimeSec * 2.5f + idx * 0.8f)
            val baseColor = bulbPalette[idx % bulbPalette.size]
            shapePaint.color = (baseColor and 0x00FFFFFF) or (((pulse * 230).toInt()) shl 24)
            canvas.drawCircle(bx, by, 4.2f * dp, shapePaint)
        }

        // Drifting snowflakes
        val flakeColor = if (dark) 0xBBFFFFFF.toInt() else 0x997FB0CC.toInt()
        SNOW_SEEDS.forEach { seed ->
            val progress = ((animTimeSec / seed.duration) - seed.delay).mod(1f)
            val x = w * seed.leftPct + sin(progress * 2f * PI.toFloat()) * seed.driftDp * dp
            val y = -20f * dp + progress * (h + 40f * dp)
            shapePaint.color = flakeColor
            canvas.drawCircle(x, y, seed.sizeDp * 0.5f * dp, shapePaint)
        }
    }

    private fun drawHalloween(canvas: Canvas, w: Float, h: Float, dp: Float, dark: Boolean) {
        // Moon top-right
        val moonX = w * 0.84f
        val moonY = h * 0.12f
        val moonR = 28f * dp
        shapePaint.shader = RadialGradient(
            moonX,
            moonY,
            moonR * 2.2f,
            0x88FFC46E.toInt(),
            Color.TRANSPARENT,
            Shader.TileMode.CLAMP,
        )
        canvas.drawCircle(moonX, moonY, moonR * 2.2f, shapePaint)
        shapePaint.shader = null
        shapePaint.color = 0xFFFFE9B0.toInt()
        canvas.drawCircle(moonX, moonY, moonR, shapePaint)

        // Corner spider web top-left
        strokePaint.color = if (dark) 0x4DDDD6FE else 0x59581C87
        strokePaint.strokeWidth = 1.2f * dp
        val webSize = 96f * dp
        for (angle in listOf(0, 23, 45, 67, 90)) {
            val rad = Math.toRadians(angle.toDouble())
            canvas.drawLine(0f, 0f, (cos(rad) * webSize).toFloat(), (sin(rad) * webSize).toFloat(), strokePaint)
        }

        // Gliding bats
        val batColor = if (dark) 0x99C4B5FD.toInt() else 0x772E1065
        BAT_SEEDS.forEach { seed ->
            val progress = ((animTimeSec / seed.duration) - seed.delay).mod(1f)
            val bx = -40f * dp + progress * (w + 80f * dp)
            val by = h * seed.topPct + sin(progress * 6f * PI.toFloat()) * 10f * dp
            shapePaint.color = batColor
            reusableRect.set(bx - 12f * dp, by - 4f * dp, bx + 12f * dp, by + 4f * dp)
            canvas.drawOval(reusableRect, shapePaint)
        }
    }

    private fun drawMidAutumn(canvas: Canvas, w: Float, h: Float, dp: Float, dark: Boolean) {
        // Full moon
        val moonX = w * 0.82f
        val moonY = h * 0.13f
        val moonR = 32f * dp
        shapePaint.shader = RadialGradient(
            moonX,
            moonY,
            moonR * 2.4f,
            0x88FAD678.toInt(),
            Color.TRANSPARENT,
            Shader.TileMode.CLAMP,
        )
        canvas.drawCircle(moonX, moonY, moonR * 2.4f, shapePaint)
        shapePaint.shader = null
        shapePaint.color = 0xFFFFF3C4.toInt()
        canvas.drawCircle(moonX, moonY, moonR, shapePaint)

        // Rising sky lanterns (Kongming lanterns)
        LANTERN_SEEDS.forEach { seed ->
            val progress = ((animTimeSec / seed.duration) - seed.delay).mod(1f)
            val x = w * seed.leftPct + sin(progress * 2f * PI.toFloat()) * seed.driftDp * dp
            val y = (h + 40f * dp) - progress * (h + 80f * dp)
            val lw = seed.sizeDp * 0.55f * dp
            val lh = seed.sizeDp * 0.75f * dp
            shapePaint.color = 0xCCF08A24.toInt()
            reusableRect.set(x - lw * 0.5f, y - lh * 0.5f, x + lw * 0.5f, y + lh * 0.5f)
            canvas.drawRoundRect(reusableRect, lw * 0.35f, lw * 0.35f, shapePaint)
            shapePaint.color = 0xAAFFE9A8.toInt()
            canvas.drawCircle(x, y + lh * 0.35f, lw * 0.25f, shapePaint)
        }
    }

    private fun drawQixi(canvas: Canvas, w: Float, h: Float, dp: Float, dark: Boolean) {
        // Starry magpie bridge arc across top
        val bridgeColor = if (dark) 0xBBFFBEE1.toInt() else 0x88C2255C.toInt()
        for (i in 0..12) {
            val t = i / 12f
            val x = w * (0.06f + 0.88f * t)
            val parabola = (2f * t - 1f) * (2f * t - 1f)
            val y = h * (0.06f + 0.07f * parabola)
            val r = (if (i % 3 == 0) 3f else 2f) * dp
            shapePaint.color = bridgeColor
            canvas.drawCircle(x, y, r, shapePaint)
        }

        // Twinkling 4-point stars
        val starColor = if (dark) 0xFFFFD6E8.toInt() else 0xFFD6336C.toInt()
        SPARK_SEEDS.forEach { seed ->
            val phase = (animTimeSec / seed.duration + seed.delay) % 1f
            val alpha = ((0.2f + 0.65f * (0.5f + 0.5f * sin(phase * 2f * PI.toFloat()))) * 255).toInt()
            drawStar4(
                canvas = canvas,
                cx = w * seed.leftPct,
                cy = h * (seed.topPct + 0.15f).coerceAtMost(0.85f),
                radius = seed.sizeDp * 0.45f * dp,
                color = (starColor and 0x00FFFFFF) or (alpha shl 24),
            )
        }
    }

    private fun drawDuanwu(canvas: Canvas, w: Float, h: Float, dp: Float, dark: Boolean) {
        val leafColor = if (dark) 0x998FD66A.toInt() else 0x885AA33A.toInt()
        // Bamboo leaves cluster in top-right
        canvas.save()
        canvas.translate(w * 0.92f, 0f)
        for (angle in listOf(38f, 20f, 4f, -14f, -32f)) {
            canvas.save()
            canvas.rotate(angle)
            shapePaint.color = if (dark) 0x666FC24A else 0x553F8A2C
            reusableRect.set(-7f * dp, 0f, 7f * dp, 72f * dp)
            canvas.drawOval(reusableRect, shapePaint)
            canvas.restore()
        }
        canvas.restore()

        // Drifting bamboo leaves
        LEAF_SEEDS.forEach { seed ->
            val progress = ((animTimeSec / seed.duration) - seed.delay).mod(1f)
            val x = w * seed.leftPct + sin(progress * 2f * PI.toFloat()) * seed.driftDp * dp
            val y = -20f * dp + progress * (h + 40f * dp)
            canvas.save()
            canvas.translate(x, y)
            canvas.rotate(progress * 180f)
            shapePaint.color = leafColor
            reusableRect.set(-seed.sizeDp * 0.5f * dp, -3f * dp, seed.sizeDp * 0.5f * dp, 3f * dp)
            canvas.drawOval(reusableRect, shapePaint)
            canvas.restore()
        }
    }

    private fun drawStar4(canvas: Canvas, cx: Float, cy: Float, radius: Float, color: Int) {
        val inner = radius * 0.22f
        reusablePath.reset()
        reusablePath.moveTo(cx, cy - radius)
        reusablePath.lineTo(cx + inner, cy - inner)
        reusablePath.lineTo(cx + radius, cy)
        reusablePath.lineTo(cx + inner, cy + inner)
        reusablePath.lineTo(cx, cy + radius)
        reusablePath.lineTo(cx - inner, cy + inner)
        reusablePath.lineTo(cx - radius, cy)
        reusablePath.lineTo(cx - inner, cy - inner)
        reusablePath.close()
        shapePaint.color = color
        canvas.drawPath(reusablePath, shapePaint)
    }

    private data class ParticleSeed(
        val leftPct: Float,
        val topPct: Float,
        val sizeDp: Float,
        val duration: Float,
        val delay: Float,
        val driftDp: Float,
    )

    companion object {
        // Deterministic particle seeds matching next-play-hm/src/components/skin/skin-decor.tsx
        private val SPARK_SEEDS = listOf(
            ParticleSeed(0.08f, 0.12f, 14f, 3.2f, 0.0f, 0f),
            ParticleSeed(0.19f, 0.28f, 11f, 2.6f, 0.4f, 0f),
            ParticleSeed(0.34f, 0.16f, 13f, 3.0f, 0.7f, 0f),
            ParticleSeed(0.52f, 0.24f, 15f, 2.8f, 0.2f, 0f),
            ParticleSeed(0.68f, 0.14f, 12f, 3.4f, 0.6f, 0f),
            ParticleSeed(0.84f, 0.30f, 14f, 2.9f, 0.1f, 0f),
            ParticleSeed(0.24f, 0.56f, 11f, 3.1f, 0.5f, 0f),
            ParticleSeed(0.76f, 0.62f, 13f, 2.7f, 0.3f, 0f),
        )

        private val SNOW_SEEDS = listOf(
            ParticleSeed(0.08f, 0f, 6f, 13f, 0.1f, 18f),
            ParticleSeed(0.18f, 0f, 8f, 16f, 0.4f, -22f),
            ParticleSeed(0.31f, 0f, 5f, 12f, 0.7f, 16f),
            ParticleSeed(0.45f, 0f, 9f, 17f, 0.2f, -24f),
            ParticleSeed(0.58f, 0f, 6f, 14f, 0.6f, 20f),
            ParticleSeed(0.71f, 0f, 8f, 15f, 0.3f, -18f),
            ParticleSeed(0.83f, 0f, 7f, 18f, 0.8f, 22f),
            ParticleSeed(0.93f, 0f, 5f, 13f, 0.5f, -15f),
        )

        private val BAT_SEEDS = listOf(
            ParticleSeed(0f, 0.15f, 24f, 22f, 0.15f, 0f),
            ParticleSeed(0f, 0.28f, 18f, 28f, 0.55f, 0f),
            ParticleSeed(0f, 0.40f, 21f, 20f, 0.35f, 0f),
        )

        private val LANTERN_SEEDS = listOf(
            ParticleSeed(0.12f, 0f, 36f, 24f, 0.1f, 20f),
            ParticleSeed(0.35f, 0f, 30f, 30f, 0.5f, -16f),
            ParticleSeed(0.60f, 0f, 40f, 26f, 0.3f, 18f),
            ParticleSeed(0.84f, 0f, 32f, 32f, 0.75f, -20f),
        )

        private val LEAF_SEEDS = listOf(
            ParticleSeed(0.10f, 0f, 22f, 12f, 0.15f, 32f),
            ParticleSeed(0.28f, 0f, 18f, 15f, 0.60f, -26f),
            ParticleSeed(0.46f, 0f, 24f, 13f, 0.35f, 28f),
            ParticleSeed(0.66f, 0f, 20f, 16f, 0.80f, -30f),
            ParticleSeed(0.86f, 0f, 22f, 14f, 0.25f, 24f),
        )
    }
}

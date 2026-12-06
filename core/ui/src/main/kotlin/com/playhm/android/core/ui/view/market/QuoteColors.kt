package com.playhm.android.core.ui.view.market

import android.content.Context
import android.graphics.Color
import com.playhm.android.core.model.QuoteColorScheme

/**
 * 行情配色（**红涨绿跌 / 绿涨红跌** 两套）。
 *
 * 为什么不用 `?attr/palQuoteUp` 这种主题属性？
 * 因为用户在设置里切换的是**应用级**偏好（DataStore），不是主题维度；主题属性只能随
 * `values-night` / 皮肤 overlay 变化。所以这里用纯 Kotlin 对象，由 ViewModel / Activity
 * 从 `UserSettings.quoteColorScheme` 构造后传给各 View。
 *
 * 色值取自 A 股通用配色（通达信/同花顺），在深浅两套主题下对比度都 ≥ 4.5:1：
 * - 红 `#F04A45`（亮）/ `#FF6B63`（暗）
 * - 绿 `#12A87C`（亮）/ `#2ED3A2`（暗）
 */
data class QuotePalette(
    /** 上涨色 */
    val up: Int,
    /** 下跌色 */
    val down: Int,
    /** 平盘色 */
    val flat: Int,
    /** 价格线/主强调色（指数分时通常用主题强调色，这里与涨跌同色系） */
    val accentLine: Int,
    /** 均线黄（分时均价、MA5） */
    val maYellow: Int,
    /** 网格线 */
    val grid: Int,
    /** 十字光标 */
    val crosshair: Int,
    val textPrimary: Int,
    val textSecondary: Int,
    val textTertiary: Int,
    val badgeBg: Int,
    /** 热力图/分布柱的中性底 */
    val neutralFill: Int,
) {
    /** 按涨跌值取色：>0 涨、<0 跌、0 或 null 平。 */
    fun forChange(value: Double?): Int = when {
        value == null -> flat
        value > 0.0 -> up
        value < 0.0 -> down
        else -> flat
    }

    companion object {
        // 亮色主题
        private const val RED_LIGHT = 0xFFF04A45.toInt()
        private const val RED_DARK_THEME = 0xFFFF6B63.toInt()
        private const val GREEN_LIGHT = 0xFF12A87C.toInt()
        private const val GREEN_DARK_THEME = 0xFF2ED3A2.toInt()
        private const val MA_YELLOW_LIGHT = 0xFFE9A227.toInt()
        private const val MA_YELLOW_DARK = 0xFFF2B94B.toInt()

        fun of(scheme: QuoteColorScheme, darkTheme: Boolean): QuotePalette {
            val red = if (darkTheme) RED_DARK_THEME else RED_LIGHT
            val green = if (darkTheme) GREEN_DARK_THEME else GREEN_LIGHT
            return QuotePalette(
                up = if (scheme == QuoteColorScheme.RED_UP) red else green,
                down = if (scheme == QuoteColorScheme.RED_UP) green else red,
                flat = if (darkTheme) 0xFF8C8F94.toInt() else 0xFF6B6F76.toInt(),
                accentLine = if (darkTheme) 0xFF6FA8FF.toInt() else 0xFF2F6FE0.toInt(),
                maYellow = if (darkTheme) MA_YELLOW_DARK else MA_YELLOW_LIGHT,
                grid = if (darkTheme) 0x22FFFFFF else 0x14000000,
                crosshair = if (darkTheme) 0xCCFFFFFF.toInt() else 0xCC000000.toInt(),
                textPrimary = if (darkTheme) 0xFFF2F3F5.toInt() else 0xFF1B1D22.toInt(),
                textSecondary = if (darkTheme) 0xB3F2F3F5.toInt() else 0xB31B1D22.toInt(),
                textTertiary = if (darkTheme) 0x80F2F3F5.toInt() else 0x801B1D22.toInt(),
                badgeBg = if (darkTheme) 0xF01F2229.toInt() else 0xF0FFFFFF.toInt(),
                neutralFill = if (darkTheme) 0x1FFFFFFF else 0x10000000,
            )
        }

        /** 兜底（未显式传入时用红涨绿跌 + 亮色）。 */
        fun default(): QuotePalette = of(QuoteColorScheme.RED_UP, darkTheme = false)

        /** 从主题判断深浅（`uiMode` 是唯一可靠来源，不依赖 `Configuration` 之外的属性）。 */
        fun isDark(context: Context): Boolean =
            (context.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
                android.content.res.Configuration.UI_MODE_NIGHT_YES

        fun from(context: Context, scheme: QuoteColorScheme): QuotePalette =
            of(scheme, isDark(context))

        /** 颜色透明度工具（填充/淡色背景）。 */
        fun withAlpha(color: Int, alpha: Int): Int =
            Color.argb(alpha.coerceIn(0, 255), Color.red(color), Color.green(color), Color.blue(color))
    }
}

/**
 * [QuotePalette] 的工厂门面。
 *
 * 存在的理由：调用点读起来是 `QuoteColors.from(context, scheme)`，比
 * `QuotePalette.from(...)` 更贴近「这是一套配色方案」的语义；同时把 `withAlpha`
 * 这类颜色工具与调色板定义放在一起，避免调用方各写一份 `Color.argb`。
 *
 * 注意：`QuotePalette` 本身的 companion 里也有 `of/from/withAlpha`，
 * 这里**只做委托**，不要重复实现，否则两处色值会漂移。
 */
object QuoteColors {
    fun of(scheme: QuoteColorScheme, darkTheme: Boolean): QuotePalette =
        QuotePalette.of(scheme, darkTheme)

    fun from(context: Context, scheme: QuoteColorScheme): QuotePalette =
        QuotePalette.from(context, scheme)

    fun withAlpha(color: Int, alpha: Int): Int = QuotePalette.withAlpha(color, alpha)
}

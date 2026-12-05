package com.playhm.android.feature.lab

import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode

/**
 * Pure Kotlin state machine for the Lab Calculator (`next-play-hm/src/app/lab/calculator/page.tsx`):
 * supports `+`, `−`, `×`, `÷`, `%`, `±`, decimal point, `AC`, and division-by-zero protection.
 */
data class CalculatorState(
    val display: String = "0",
    val accumulator: BigDecimal? = null,
    val pendingOp: Char? = null,
    val resetOnNextDigit: Boolean = false,
    val isError: Boolean = false,
) {
    fun inputDigit(digit: Char): CalculatorState {
        require(digit in '0'..'9')
        if (isError) return CalculatorState(display = digit.toString())
        if (resetOnNextDigit) {
            return copy(display = digit.toString(), resetOnNextDigit = false)
        }
        val next = if (display == "0") digit.toString() else (display + digit).take(16)
        return copy(display = next)
    }

    fun inputDot(): CalculatorState {
        if (isError) return CalculatorState(display = "0.")
        if (resetOnNextDigit) return copy(display = "0.", resetOnNextDigit = false)
        if (display.contains('.')) return this
        return copy(display = "$display.")
    }

    fun clearAll(): CalculatorState = CalculatorState()

    fun toggleSign(): CalculatorState {
        if (isError || display == "0") return this
        val next = if (display.startsWith("-")) display.drop(1) else "-$display"
        return copy(display = next)
    }

    fun percent(): CalculatorState {
        if (isError) return this
        val current = display.toBigDecimalOrNull() ?: return this
        val scaled = current.divide(BigDecimal(100), MathContext.DECIMAL64).stripTrailingZeros()
        return copy(display = formatNumber(scaled), resetOnNextDigit = true)
    }

    fun applyOperator(op: Char): CalculatorState {
        if (isError) return this
        val current = display.toBigDecimalOrNull() ?: BigDecimal.ZERO
        if (accumulator != null && pendingOp != null && !resetOnNextDigit) {
            val evaluated = evaluate(accumulator, current, pendingOp)
                ?: return CalculatorState(display = "Error", isError = true)
            return CalculatorState(
                display = formatNumber(evaluated),
                accumulator = evaluated,
                pendingOp = op,
                resetOnNextDigit = true,
            )
        }
        return copy(
            accumulator = current,
            pendingOp = op,
            resetOnNextDigit = true,
        )
    }

    fun evaluateEquals(): CalculatorState {
        if (isError || accumulator == null || pendingOp == null) return this
        val rhs = display.toBigDecimalOrNull() ?: BigDecimal.ZERO
        val evaluated = evaluate(accumulator, rhs, pendingOp)
            ?: return CalculatorState(display = "Error", isError = true)
        return CalculatorState(
            display = formatNumber(evaluated),
            accumulator = null,
            pendingOp = null,
            resetOnNextDigit = true,
        )
    }

    private fun evaluate(lhs: BigDecimal, rhs: BigDecimal, op: Char): BigDecimal? = when (op) {
        '+' -> lhs.add(rhs, MathContext.DECIMAL64)
        '-' -> lhs.subtract(rhs, MathContext.DECIMAL64)
        '*' -> lhs.multiply(rhs, MathContext.DECIMAL64)
        '/' -> if (rhs.compareTo(BigDecimal.ZERO) == 0) {
            null
        } else {
            lhs.divide(rhs, 10, RoundingMode.HALF_UP).stripTrailingZeros()
        }
        else -> rhs
    }

    companion object {
        fun formatNumber(value: BigDecimal): String {
            val clean = value.stripTrailingZeros()
            val plain = clean.toPlainString()
            return if (plain == "-0") "0" else plain
        }
    }
}

/**
 * HarmonyOS / Android multi-unit converter (`px`, `vp/dp`, `fp/sp`, `lpx`)
 * matching `next-play-hm/src/app/lab/pixel-converter/page.tsx`.
 */
object PixelUnitConverter {
    data class ConversionOutput(
        val px: Double,
        val vp: Double,
        val fp: Double,
        val lpx: Double,
    )

    fun convertFromPx(
        px: Double,
        densityScale: Double = 3.0,
        fontScale: Double = 1.0,
        screenWidthPx: Double = 1080.0,
        designWidthLpx: Double = 720.0,
    ): ConversionOutput {
        val safeDensity = densityScale.coerceAtLeast(0.1)
        val safeFont = fontScale.coerceAtLeast(0.1)
        val safeScreen = screenWidthPx.coerceAtLeast(1.0)
        val vp = px / safeDensity
        val fp = px / (safeDensity * safeFont)
        val lpx = px * (designWidthLpx / safeScreen)
        return ConversionOutput(px = px, vp = vp, fp = fp, lpx = lpx)
    }

    fun toPx(
        value: Double,
        unit: String,
        densityScale: Double = 3.0,
        fontScale: Double = 1.0,
        screenWidthPx: Double = 1080.0,
        designWidthLpx: Double = 720.0,
    ): Double = when (unit) {
        "vp" -> value * densityScale
        "fp" -> value * densityScale * fontScale
        "lpx" -> value * (screenWidthPx / designWidthLpx.coerceAtLeast(1.0))
        else -> value
    }
}

data class ProvinceData(
    val name: String,
    val cities: List<String>,
)

object LabDatasets {
    val PROVINCES: List<ProvinceData> = listOf(
        ProvinceData("北京市", listOf("东城区", "西城区", "朝阳区", "海淀区", "丰台区", "通州区", "昌平区")),
        ProvinceData("上海市", listOf("黄浦区", "徐汇区", "长宁区", "静安区", "浦东新区", "闵行区", "嘉定区")),
        ProvinceData("广东省", listOf("广州市", "深圳市", "珠海市", "佛山市", "东莞市", "中山市", "惠州市")),
        ProvinceData("浙江省", listOf("杭州市", "宁波市", "温州市", "嘉兴市", "湖州市", "绍兴市", "金华市")),
        ProvinceData("江苏省", listOf("南京市", "无锡市", "苏州市", "常州市", "南通市", "扬州市", "徐州市")),
        ProvinceData("四川省", listOf("成都市", "绵阳市", "德阳市", "宜宾市", "乐山市", "南充市")),
        ProvinceData("湖北省", listOf("武汉市", "宜昌市", "襄阳市", "荆州市", "黄石市", "十堰市")),
        ProvinceData("陕西省", listOf("西安市", "宝鸡市", "咸阳市", "渭南市", "延安市", "榆林市")),
    )

    data class PrizeSlot(
        val index: Int,
        val labelZh: String,
        val labelEn: String,
    )

    // 8 perimeter cells of the 3x3 Lucky Draw grid in clockwise order:
    // (0,0)->(0,1)->(0,2)->(1,2)->(2,2)->(2,1)->(2,0)->(1,0)
    val PRIZE_SLOTS: List<PrizeSlot> = listOf(
        PrizeSlot(0, "一等奖 Pro", "Grand Pro"),
        PrizeSlot(1, "积分 +50", "+50 Coins"),
        PrizeSlot(2, "机械键盘", "Mech Keybd"),
        PrizeSlot(3, "谢谢参与", "Try Again"),
        PrizeSlot(4, "二等奖 Watch", "Smart Watch"),
        PrizeSlot(5, "积分 +20", "+20 Coins"),
        PrizeSlot(6, "开源贴纸", "OSS Sticker"),
        PrizeSlot(7, "积分 +10", "+10 Coins"),
    )
}

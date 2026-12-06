package com.playhm.android.feature.lab

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LabEnginesTest {

    @Test
    fun `CalculatorState evaluates chained operations and guards division by zero`() {
        val result = CalculatorState()
            .inputDigit('1')
            .inputDigit('2')
            .applyOperator('+')
            .inputDigit('8')
            .applyOperator('*')
            .inputDigit('3')
            .evaluateEquals()

        assertEquals("60", result.display)

        val divZero = CalculatorState()
            .inputDigit('9')
            .applyOperator('/')
            .inputDigit('0')
            .evaluateEquals()

        assertTrue(divZero.isError)
        assertEquals("Error", divZero.display)
    }

    @Test
    fun `PixelUnitConverter converts round-trip between px vp fp and lpx`() {
        val out = PixelUnitConverter.convertFromPx(
            px = 108.0,
            densityScale = 3.0,
            fontScale = 1.0,
            screenWidthPx = 1080.0,
            designWidthLpx = 720.0,
        )
        assertEquals(36.0, out.vp, 0.001)
        assertEquals(36.0, out.fp, 0.001)
        assertEquals(72.0, out.lpx, 0.001)
        assertEquals(108.0, PixelUnitConverter.toPx(36.0, "vp", densityScale = 3.0), 0.001)
    }

    @Test
    fun `LabToolOrdering keeps the stored order and appends newly added tools`() {
        val stored = listOf("TODO", "NET_TEST", "CALCULATOR")
        val normalized = LabToolOrdering.normalize(stored, LabTool.entries)

        // 用户排好的前三项严格保持
        assertEquals(
            listOf(LabTool.TODO, LabTool.NET_TEST, LabTool.CALCULATOR),
            normalized.take(3),
        )
        // 其余工具按枚举声明顺序补齐到末尾，且不丢不重
        assertEquals(LabTool.entries.size, normalized.size)
        assertEquals(LabTool.entries.toSet(), normalized.toSet())
        assertEquals(LabTool.PIXEL_CONVERTER, normalized[3])
    }

    @Test
    fun `LabToolOrdering falls back to declaration order for empty or dirty input`() {
        assertEquals(LabTool.entries, LabToolOrdering.normalize(emptyList(), LabTool.entries))

        val dirty = listOf("UNKNOWN_TOOL", "TODO", "TODO", " ", "TODO")
        val normalized = LabToolOrdering.normalize(dirty, LabTool.entries)
        assertEquals(LabTool.entries.size, normalized.size)
        assertEquals(LabTool.TODO, normalized.first())
        // 被删除 / 改名的工具直接忽略
        assertTrue(normalized.none { it.name == "UNKNOWN_TOOL" })
    }

    @Test
    fun `LabToolOrdering encode round-trips a dragged order`() {
        val dragged = listOf(LabTool.GOALS, LabTool.TODO, LabTool.LUCKY_DRAW) +
            LabTool.entries.filterNot { it in listOf(LabTool.GOALS, LabTool.TODO, LabTool.LUCKY_DRAW) }

        val encoded = LabToolOrdering.encode(dragged)
        assertEquals(LabTool.entries.size, encoded.size)
        assertEquals(dragged, LabToolOrdering.normalize(encoded, LabTool.entries))
        assertEquals(listOf("GOALS", "TODO", "LUCKY_DRAW"), encoded.take(3))
    }
}

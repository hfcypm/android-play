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
}

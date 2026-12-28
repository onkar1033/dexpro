package com.dexpro.app

import com.dexpro.app.desktop.DesktopCalculatorEngine
import org.junit.Assert.assertEquals
import org.junit.Test

class DesktopCalculatorEngineTest {

    @Test
    fun evaluate_respectsPrecedenceAndDecimals() {
        assertEquals("14", DesktopCalculatorEngine.evaluate("2+3×4"))
        assertEquals("2.5", DesktopCalculatorEngine.evaluate("5÷2"))
        assertEquals("0.5", DesktopCalculatorEngine.evaluate("50%"))
        assertEquals("-3", DesktopCalculatorEngine.evaluate("2−5"))
    }

    @Test
    fun evaluate_handlesDivideByZeroAndEmptySafely() {
        assertEquals("Error", DesktopCalculatorEngine.evaluate("10÷0"))
        assertEquals("0", DesktopCalculatorEngine.evaluate(""))
    }
}

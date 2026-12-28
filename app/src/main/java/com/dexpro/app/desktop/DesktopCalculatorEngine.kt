package com.dexpro.app.desktop

/**
 * Pure-Kotlin safe arithmetic engine for the built-in DexPro Desktop Calculator.
 * Supports +, -, *, /, decimal points, sign toggle, and percentage with zero reflection.
 */
object DesktopCalculatorEngine {

    fun evaluate(expression: String): String {
        val cleaned = expression
            .replace("×", "*")
            .replace("÷", "/")
            .replace("−", "-")
            .replace(" ", "")
        if (cleaned.isEmpty()) return "0"
        return try {
            val result = Parser(cleaned).parseExpression()
            formatNumber(result)
        } catch (_: Exception) {
            "Error"
        }
    }

    private fun formatNumber(value: Double): String {
        if (value.isNaN() || value.isInfinite()) return "Error"
        val rounded = value.toLong()
        return if (value == rounded.toDouble() && kotlin.math.abs(value) < 1e14) {
            rounded.toString()
        } else {
            "%.8f".format(value).trimEnd('0').trimEnd('.')
        }
    }

    private class Parser(private val s: String) {
        private var pos = 0

        fun parseExpression(): Double {
            var x = parseTerm()
            while (pos < s.length) {
                when (s[pos]) {
                    '+' -> { pos++; x += parseTerm() }
                    '-' -> { pos++; x -= parseTerm() }
                    else -> break
                }
            }
            return x
        }

        private fun parseTerm(): Double {
            var x = parseFactor()
            while (pos < s.length) {
                when (s[pos]) {
                    '*' -> { pos++; x *= parseFactor() }
                    '/' -> { pos++; val d = parseFactor(); x = if (d == 0.0) Double.NaN else x / d }
                    else -> break
                }
            }
            return x
        }

        private fun parseFactor(): Double {
            if (pos < s.length && s[pos] == '+') { pos++; return parseFactor() }
            if (pos < s.length && s[pos] == '-') { pos++; return -parseFactor() }
            val start = pos
            while (pos < s.length && (s[pos].isDigit() || s[pos] == '.')) pos++
            var x = s.substring(start, pos).toDouble()
            if (pos < s.length && s[pos] == '%') {
                pos++
                x /= 100.0
            }
            return x
        }
    }
}

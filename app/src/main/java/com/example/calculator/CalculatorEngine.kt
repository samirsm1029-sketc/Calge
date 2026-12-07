package com.example.calculator

import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode

object SecretUnlockDetector {
    private const val SECRET_EXPRESSION = "2+3+4"

    fun isSecretExpression(rawExpression: String): Boolean {
        val normalized = rawExpression.trim().replace(" ", "")
        return normalized == SECRET_EXPRESSION
    }
}

sealed interface EvalResult {
    data class Success(val formatted: String, val value: BigDecimal) : EvalResult
    data object DivisionByZero : EvalResult
    data object InvalidExpression : EvalResult
}

object CalculatorEngine {
    private val mathContext = MathContext(16, RoundingMode.HALF_UP)
    private const val DIVISION_SCALE = 12

    private val displayOperators = setOf('+', '−', '×', '÷')

    fun normalizeOperators(expression: String): String {
        return expression
            .replace(" ", "")
            .replace('−', '-')
            .replace('×', '*')
            .replace('÷', '/')
    }

    fun hasBinaryOperator(expression: String): Boolean {
        val norm = normalizeOperators(expression)
        if (norm.isEmpty()) return false
        return norm.drop(1).any { it == '+' || it == '-' || it == '*' || it == '/' }
    }

    fun endsWithOperator(expression: String): Boolean {
        return expression.isNotEmpty() && expression.last() in displayOperators
    }

    fun evaluate(rawExpression: String): EvalResult {
        val expr = normalizeOperators(rawExpression)
        if (expr.isEmpty()) return EvalResult.InvalidExpression

        return try {
            val parser = ExpressionParser(expr)
            val value = parser.parseExpression()
            if (!parser.isAtEnd()) {
                return EvalResult.InvalidExpression
            }
            EvalResult.Success(formatNumber(value), value)
        } catch (_: DivisionByZeroException) {
            EvalResult.DivisionByZero
        } catch (_: InvalidSyntaxException) {
            EvalResult.InvalidExpression
        }
    }

    fun formatNumber(value: BigDecimal): String {
        val cleaned = if (value.compareTo(BigDecimal.ZERO) == 0) {
            BigDecimal.ZERO
        } else {
            value.stripTrailingZeros()
        }
        val plain = cleaned.toPlainString()
        val integerPartLength = plain.substringBefore('.').removePrefix("-").length
        return if (integerPartLength > 12) {
            cleaned.round(MathContext(10, RoundingMode.HALF_UP)).toString()
        } else {
            plain
        }
    }

    private class DivisionByZeroException : RuntimeException()
    private class InvalidSyntaxException : RuntimeException()

    private class ExpressionParser(private val input: String) {
        private var pos = 0

        fun isAtEnd(): Boolean = pos >= input.length

        fun parseExpression(): BigDecimal {
            var left = parseTerm()
            while (pos < input.length) {
                when (input[pos]) {
                    '+' -> {
                        pos++
                        left = left.add(parseTerm(), mathContext)
                    }
                    '-' -> {
                        pos++
                        left = left.subtract(parseTerm(), mathContext)
                    }
                    else -> break
                }
            }
            return left
        }

        private fun parseTerm(): BigDecimal {
            var left = parseFactor()
            while (pos < input.length) {
                when (input[pos]) {
                    '*' -> {
                        pos++
                        left = left.multiply(parseFactor(), mathContext)
                    }
                    '/' -> {
                        pos++
                        val divisor = parseFactor()
                        if (divisor.compareTo(BigDecimal.ZERO) == 0) {
                            throw DivisionByZeroException()
                        }
                        left = left.divide(divisor, DIVISION_SCALE, RoundingMode.HALF_UP)
                            .stripTrailingZeros()
                    }
                    else -> break
                }
            }
            return left
        }

        private fun parseFactor(): BigDecimal {
            if (pos >= input.length) throw InvalidSyntaxException()

            var sign = 1
            if (input[pos] == '-') {
                sign = -1
                pos++
            } else if (input[pos] == '+') {
                pos++
            }

            if (pos >= input.length) throw InvalidSyntaxException()

            val start = pos
            var hasDigit = false
            var dotCount = 0
            while (pos < input.length) {
                val ch = input[pos]
                if (ch in '0'..'9') {
                    hasDigit = true
                    pos++
                } else if (ch == '.') {
                    dotCount++
                    if (dotCount > 1) throw InvalidSyntaxException()
                    pos++
                } else {
                    break
                }
            }

            if (!hasDigit) throw InvalidSyntaxException()
            val numberStr = input.substring(start, pos)
            val parsed = try {
                BigDecimal(numberStr)
            } catch (_: NumberFormatException) {
                throw InvalidSyntaxException()
            }
            return if (sign < 0) parsed.negate() else parsed
        }
    }
}

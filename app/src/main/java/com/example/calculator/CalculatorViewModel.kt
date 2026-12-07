package com.example.calculator

import androidx.lifecycle.ViewModel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

enum class CalcOperator(val symbol: Char) {
    ADD('+'),
    SUBTRACT('−'),
    MULTIPLY('×'),
    DIVIDE('÷'),
}

enum class CalculatorErrorType {
    DIVISION_BY_ZERO,
    INVALID_EXPRESSION,
}

data class CalculatorUiState(
    val expression: String = "0",
    val previewResult: String = "",
    val errorType: CalculatorErrorType? = null,
    val justEvaluated: Boolean = false,
)

class CalculatorViewModel : ViewModel() {

    private val _uiState = MutableStateFlow(CalculatorUiState())
    val uiState: StateFlow<CalculatorUiState> = _uiState.asStateFlow()

    private val _unlockEvents = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val unlockEvents: SharedFlow<Unit> = _unlockEvents.asSharedFlow()

    fun onDigit(digit: Char) {
        if (digit !in '0'..'9') return
        _uiState.update { state ->
            val nextExpression = when {
                state.errorType != null || state.justEvaluated -> digit.toString()
                state.expression == "0" -> digit.toString()
                currentNumberSegment(state.expression) == "0" ->
                    state.expression.dropLast(1) + digit
                else -> state.expression + digit
            }
            buildUpdatedState(nextExpression, justEvaluated = false)
        }
    }

    fun onDecimal() {
        _uiState.update { state ->
            val nextExpression = when {
                state.errorType != null || state.justEvaluated -> "0."
                CalculatorEngine.endsWithOperator(state.expression) -> state.expression + "0."
                currentNumberSegment(state.expression).contains('.') -> return@update state
                else -> state.expression + "."
            }
            buildUpdatedState(nextExpression, justEvaluated = false)
        }
    }

    fun onOperator(operator: CalcOperator) {
        _uiState.update { state ->
            if (state.errorType != null) {
                return@update state
            }
            val base = when {
                state.expression.endsWith('.') -> state.expression.dropLast(1).ifEmpty { "0" }
                CalculatorEngine.endsWithOperator(state.expression) -> state.expression.dropLast(1)
                else -> state.expression
            }
            val nextExpression = base + operator.symbol
            buildUpdatedState(nextExpression, justEvaluated = false)
        }
    }

    fun onDelete() {
        _uiState.update { state ->
            if (state.errorType != null || state.justEvaluated) {
                return@update CalculatorUiState()
            }
            val trimmed = state.expression.dropLast(1)
            val nextExpression = if (trimmed.isEmpty() || trimmed == "−" || trimmed == "-") {
                "0"
            } else {
                trimmed
            }
            buildUpdatedState(nextExpression, justEvaluated = false)
        }
    }

    fun onClear() {
        _uiState.value = CalculatorUiState()
    }

    fun onEquals() {
        val currentExpression = _uiState.value.expression

        // Handle secret unlock separately from normal mathematical evaluation.
        if (SecretUnlockDetector.isSecretExpression(currentExpression)) {
            _uiState.value = CalculatorUiState()
            _unlockEvents.tryEmit(Unit)
            return
        }

        when (val result = CalculatorEngine.evaluate(currentExpression)) {
            is EvalResult.Success -> {
                _uiState.value = CalculatorUiState(
                    expression = result.formatted,
                    previewResult = "",
                    errorType = null,
                    justEvaluated = true,
                )
            }
            EvalResult.DivisionByZero -> {
                _uiState.update {
                    it.copy(
                        previewResult = "",
                        errorType = CalculatorErrorType.DIVISION_BY_ZERO,
                        justEvaluated = false,
                    )
                }
            }
            EvalResult.InvalidExpression -> {
                _uiState.update {
                    it.copy(
                        previewResult = "",
                        errorType = CalculatorErrorType.INVALID_EXPRESSION,
                        justEvaluated = false,
                    )
                }
            }
        }
    }

    private fun buildUpdatedState(
        expression: String,
        justEvaluated: Boolean,
    ): CalculatorUiState {
        val preview = if (
            CalculatorEngine.hasBinaryOperator(expression) &&
            !CalculatorEngine.endsWithOperator(expression)
        ) {
            when (val res = CalculatorEngine.evaluate(expression)) {
                is EvalResult.Success -> res.formatted
                else -> ""
            }
        } else {
            ""
        }
        return CalculatorUiState(
            expression = expression,
            previewResult = preview,
            errorType = null,
            justEvaluated = justEvaluated,
        )
    }

    private fun currentNumberSegment(expression: String): String {
        val lastOperatorIndex = expression.indexOfLast {
            it == '+' || it == '−' || it == '×' || it == '÷'
        }
        return if (lastOperatorIndex == -1) expression else expression.substring(lastOperatorIndex + 1)
    }
}

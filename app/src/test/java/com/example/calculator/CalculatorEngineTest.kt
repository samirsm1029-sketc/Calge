package com.example.calculator

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CalculatorEngineTest {

    @Test
    fun normalCalculations_respectPrecedenceAndOperators() {
        assertEquals("20", (CalculatorEngine.evaluate("12+8") as EvalResult.Success).formatted)
        assertEquals("11", (CalculatorEngine.evaluate("15−4") as EvalResult.Success).formatted)
        assertEquals("42", (CalculatorEngine.evaluate("6×7") as EvalResult.Success).formatted)
        assertEquals("21", (CalculatorEngine.evaluate("84÷4") as EvalResult.Success).formatted)
        assertEquals("14", (CalculatorEngine.evaluate("2+3×4") as EvalResult.Success).formatted)
        assertEquals("9", (CalculatorEngine.evaluate("2+3+4") as EvalResult.Success).formatted)
    }

    @Test
    fun decimalCalculations_avoidFloatingPointArtifacts() {
        assertEquals("0.3", (CalculatorEngine.evaluate("0.1+0.2") as EvalResult.Success).formatted)
        assertEquals("10", (CalculatorEngine.evaluate("2.5×4") as EvalResult.Success).formatted)
        assertEquals("3", (CalculatorEngine.evaluate("7.5÷2.5") as EvalResult.Success).formatted)
    }

    @Test
    fun divisionByZero_returnsDivisionByZero() {
        assertEquals(EvalResult.DivisionByZero, CalculatorEngine.evaluate("8÷0"))
        assertEquals(EvalResult.DivisionByZero, CalculatorEngine.evaluate("0÷0"))
        assertEquals(EvalResult.DivisionByZero, CalculatorEngine.evaluate("12+4÷0"))
    }

    @Test
    fun invalidExpressions_returnInvalidExpression() {
        assertEquals(EvalResult.InvalidExpression, CalculatorEngine.evaluate(""))
        assertEquals(EvalResult.InvalidExpression, CalculatorEngine.evaluate("5+"))
        assertEquals(EvalResult.InvalidExpression, CalculatorEngine.evaluate("5×÷2"))
        assertEquals(EvalResult.InvalidExpression, CalculatorEngine.evaluate("."))
        assertEquals(EvalResult.InvalidExpression, CalculatorEngine.evaluate("1.2.3+1"))
    }

    @Test
    fun secretUnlockDetector_matchesOnlyExactExpression() {
        assertTrue(SecretUnlockDetector.isSecretExpression("2+3+4"))

        // Similar but incorrect expressions must NOT unlock
        assertFalse(SecretUnlockDetector.isSecretExpression("2+3+5"))
        assertFalse(SecretUnlockDetector.isSecretExpression("02+3+4"))
        assertFalse(SecretUnlockDetector.isSecretExpression("2+3+4+0"))
        assertFalse(SecretUnlockDetector.isSecretExpression("2+3+4.0"))
        assertFalse(SecretUnlockDetector.isSecretExpression("1+2+3+4"))
        assertFalse(SecretUnlockDetector.isSecretExpression("2×3+4"))
        assertFalse(SecretUnlockDetector.isSecretExpression("2+7"))
        assertFalse(SecretUnlockDetector.isSecretExpression("9"))
    }

    @Test
    fun viewModel_unlocksOnSecretAndSupportsRepeatedAttempts() = runTest {
        val vm = CalculatorViewModel()
        var unlockCount = 0
        val job = launch {
            vm.unlockEvents.collect { unlockCount++ }
        }
        testScheduler.advanceUntilIdle()

        // First: enter 2+3+4 and press =
        vm.onDigit('2')
        vm.onOperator(CalcOperator.ADD)
        vm.onDigit('3')
        vm.onOperator(CalcOperator.ADD)
        vm.onDigit('4')
        assertEquals("2+3+4", vm.uiState.value.expression)
        assertEquals("9", vm.uiState.value.previewResult)

        vm.onEquals()
        testScheduler.advanceUntilIdle()
        assertEquals(1, unlockCount)
        // Calculator resets cleanly so secret does not linger
        assertEquals("0", vm.uiState.value.expression)
        assertNull(vm.uiState.value.errorType)

        // Second: similar expression 2+3+5 must evaluate normally to 10 without unlocking
        vm.onDigit('2')
        vm.onOperator(CalcOperator.ADD)
        vm.onDigit('3')
        vm.onOperator(CalcOperator.ADD)
        vm.onDigit('5')
        vm.onEquals()
        testScheduler.advanceUntilIdle()
        assertEquals(1, unlockCount)
        assertEquals("10", vm.uiState.value.expression)

        // Third: repeated unlock attempt after AC works seamlessly
        vm.onClear()
        vm.onDigit('2')
        vm.onOperator(CalcOperator.ADD)
        vm.onDigit('3')
        vm.onOperator(CalcOperator.ADD)
        vm.onDigit('4')
        vm.onEquals()
        testScheduler.advanceUntilIdle()
        assertEquals(2, unlockCount)

        job.cancel()
    }

    @Test
    fun viewModel_preventsMultipleDecimalsAndHandlesBackspace() {
        val vm = CalculatorViewModel()
        vm.onDigit('1')
        vm.onDecimal()
        vm.onDigit('2')
        vm.onDecimal() // should be ignored
        vm.onDigit('5')
        assertEquals("1.25", vm.uiState.value.expression)

        vm.onDelete()
        assertEquals("1.2", vm.uiState.value.expression)
        vm.onClear()
        assertEquals("0", vm.uiState.value.expression)
    }
}

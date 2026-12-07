package com.example

import android.content.Context
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.example.calculator.CalculatorScreen
import com.example.calculator.CalculatorViewModel
import com.example.ui.theme.CalculatorTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun appName_isCalculator() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val appName = context.getString(R.string.app_name)
        assertEquals("Calculator", appName)
    }

    @Test
    fun calculatorUi_performsNormalMathAndSecretUnlock() {
        val viewModel = CalculatorViewModel()
        var unlockedCount = 0

        composeRule.setContent {
            CalculatorTheme {
                CalculatorScreen(
                    viewModel = viewModel,
                    onUnlockTriggered = { unlockedCount++ },
                )
            }
        }

        // Verify no Messenger branding is shown on the calculator screen
        composeRule.onNodeWithText("Private Messages").assertDoesNotExist()
        composeRule.onNodeWithText("Sign in with Google").assertDoesNotExist()

        // Normal math: 7 × 8 = 56
        composeRule.onNodeWithTag("calc_btn_7").performClick()
        composeRule.onNodeWithTag("calc_btn_multiply").performClick()
        composeRule.onNodeWithTag("calc_btn_8").performClick()
        composeRule.onNodeWithTag("calc_btn_equals").performClick()
        composeRule.onNodeWithTag("calc_display_expression").assertTextEquals("56")
        assertEquals(0, unlockedCount)

        // Division by zero: ÷ 0 =
        composeRule.onNodeWithTag("calc_btn_divide").performClick()
        composeRule.onNodeWithTag("calc_btn_0").performClick()
        composeRule.onNodeWithTag("calc_btn_equals").performClick()
        composeRule.onNodeWithTag("calc_display_preview").assertTextEquals("Cannot divide by 0")
        assertEquals(0, unlockedCount)

        // Clear and test secret expression: 2+3+4 =
        composeRule.onNodeWithTag("calc_btn_ac").performClick()
        composeRule.onNodeWithTag("calc_btn_2").performClick()
        composeRule.onNodeWithTag("calc_btn_add").performClick()
        composeRule.onNodeWithTag("calc_btn_3").performClick()
        composeRule.onNodeWithTag("calc_btn_add").performClick()
        composeRule.onNodeWithTag("calc_btn_4").performClick()
        composeRule.onNodeWithTag("calc_display_expression").assertTextEquals("2+3+4")
        composeRule.onNodeWithTag("calc_btn_equals").performClick()

        composeRule.waitForIdle()
        assertEquals(1, unlockedCount)
    }
}

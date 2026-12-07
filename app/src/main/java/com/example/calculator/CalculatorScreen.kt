package com.example.calculator

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Backspace
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.ui.theme.CobaltPrimary
import com.example.ui.theme.CoolMistSurface
import com.example.ui.theme.ElevatedKeySurface
import com.example.ui.theme.ErrorRed
import com.example.ui.theme.HairlineBorder
import com.example.ui.theme.InkMuted
import com.example.ui.theme.InkPrimary
import com.example.ui.theme.InkSecondary
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.OperatorKeySurface
import com.example.ui.theme.PureWhite
import com.example.ui.theme.SoftAlabaster
import com.example.ui.theme.SubtleDivider

@Composable
fun CalculatorScreen(
    viewModel: CalculatorViewModel,
    onUnlockTriggered: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    LaunchedEffect(viewModel) {
        viewModel.unlockEvents.collect {
            onUnlockTriggered()
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(PureWhite)
            .windowInsetsPadding(WindowInsets.safeDrawing),
        contentAlignment = Alignment.Center,
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .widthIn(max = 460.dp)
                .fillMaxSize()
                .padding(horizontal = 20.dp, vertical = 16.dp),
        ) {
            val compactHeight = maxHeight < 620.dp
            val keySpacing = if (compactHeight) 10.dp else 12.dp
            val keyHeight = if (compactHeight) 58.dp else 68.dp

            Column(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.Bottom,
            ) {
                CalculatorDisplayArea(
                    uiState = uiState,
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                )

                HorizontalDivider(
                    modifier = Modifier.padding(bottom = if (compactHeight) 12.dp else 18.dp),
                    thickness = 1.dp,
                    color = SubtleDivider,
                )

                CalculatorKeypad(
                    keyHeight = keyHeight,
                    keySpacing = keySpacing,
                    onDigit = viewModel::onDigit,
                    onDecimal = viewModel::onDecimal,
                    onOperator = viewModel::onOperator,
                    onDelete = viewModel::onDelete,
                    onClear = viewModel::onClear,
                    onEquals = viewModel::onEquals,
                )
            }
        }
    }
}

@Composable
private fun CalculatorDisplayArea(
    uiState: CalculatorUiState,
    modifier: Modifier = Modifier,
) {
    val scrollState = rememberScrollState()
    LaunchedEffect(uiState.expression) {
        scrollState.animateScrollTo(scrollState.maxValue)
    }

    val primaryFontSize = when {
        uiState.expression.length <= 9 -> 54.sp
        uiState.expression.length <= 13 -> 42.sp
        else -> 34.sp
    }

    val errorText = when (uiState.errorType) {
        CalculatorErrorType.DIVISION_BY_ZERO -> stringResource(R.string.calc_error_div_zero)
        CalculatorErrorType.INVALID_EXPRESSION -> stringResource(R.string.calc_error_invalid)
        null -> null
    }

    val displayCd = stringResource(R.string.calc_display_cd)
    val expressionCd = stringResource(R.string.calc_expression_cd)

    Surface(
        modifier = modifier.padding(bottom = 12.dp),
        color = SoftAlabaster,
        shape = RoundedCornerShape(24.dp),
        border = BorderStroke(1.dp, HairlineBorder),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 24.dp, vertical = 22.dp)
                .semantics { contentDescription = displayCd },
            verticalArrangement = Arrangement.Bottom,
            horizontalAlignment = Alignment.End,
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(scrollState),
                contentAlignment = Alignment.CenterEnd,
            ) {
                Text(
                    text = uiState.expression,
                    style = MaterialTheme.typography.displayLarge.copy(
                        fontSize = primaryFontSize,
                        lineHeight = (primaryFontSize.value * 1.15f).sp,
                        fontFamily = JetBrainsMonoFontFamily,
                        fontWeight = FontWeight.Medium,
                    ),
                    color = InkPrimary,
                    maxLines = 1,
                    softWrap = false,
                    textAlign = TextAlign.End,
                    modifier = Modifier
                        .testTag("calc_display_expression")
                        .semantics { contentDescription = expressionCd },
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            val secondaryText = errorText ?: uiState.previewResult
            Text(
                text = secondaryText.ifEmpty { " " },
                style = MaterialTheme.typography.titleLarge.copy(
                    fontFamily = JetBrainsMonoFontFamily,
                    fontWeight = FontWeight.Normal,
                    fontSize = if (errorText != null) 16.sp else 24.sp,
                ),
                color = if (errorText != null) ErrorRed else InkMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.End,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("calc_display_preview"),
            )
        }
    }
}

@Composable
private fun CalculatorKeypad(
    keyHeight: Dp,
    keySpacing: Dp,
    onDigit: (Char) -> Unit,
    onDecimal: () -> Unit,
    onOperator: (CalcOperator) -> Unit,
    onDelete: () -> Unit,
    onClear: () -> Unit,
    onEquals: () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(keySpacing),
    ) {
        // Row 1: AC (2 cols), Delete (1 col), Divide (1 col)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(keySpacing),
        ) {
            CalcKeyButton(
                label = stringResource(R.string.calc_ac),
                contentDesc = stringResource(R.string.calc_ac),
                containerColor = CoolMistSurface,
                contentColor = InkSecondary,
                borderColor = HairlineBorder,
                height = keyHeight,
                onClick = onClear,
                modifier = Modifier
                    .weight(2f)
                    .testTag("calc_btn_ac"),
            )
            CalcKeyButton(
                icon = Icons.AutoMirrored.Outlined.Backspace,
                contentDesc = stringResource(R.string.calc_delete),
                containerColor = CoolMistSurface,
                contentColor = InkSecondary,
                borderColor = HairlineBorder,
                height = keyHeight,
                onClick = onDelete,
                modifier = Modifier
                    .weight(1f)
                    .testTag("calc_btn_delete"),
            )
            CalcKeyButton(
                label = "÷",
                contentDesc = stringResource(R.string.calc_divide),
                containerColor = OperatorKeySurface,
                contentColor = CobaltPrimary,
                borderColor = Color.Transparent,
                height = keyHeight,
                onClick = { onOperator(CalcOperator.DIVIDE) },
                modifier = Modifier
                    .weight(1f)
                    .testTag("calc_btn_divide"),
            )
        }

        // Row 2: 7, 8, 9, ×
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(keySpacing),
        ) {
            DigitKey('7', keyHeight, onDigit, Modifier.weight(1f))
            DigitKey('8', keyHeight, onDigit, Modifier.weight(1f))
            DigitKey('9', keyHeight, onDigit, Modifier.weight(1f))
            CalcKeyButton(
                label = "×",
                contentDesc = stringResource(R.string.calc_multiply),
                containerColor = OperatorKeySurface,
                contentColor = CobaltPrimary,
                borderColor = Color.Transparent,
                height = keyHeight,
                onClick = { onOperator(CalcOperator.MULTIPLY) },
                modifier = Modifier
                    .weight(1f)
                    .testTag("calc_btn_multiply"),
            )
        }

        // Row 3: 4, 5, 6, −
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(keySpacing),
        ) {
            DigitKey('4', keyHeight, onDigit, Modifier.weight(1f))
            DigitKey('5', keyHeight, onDigit, Modifier.weight(1f))
            DigitKey('6', keyHeight, onDigit, Modifier.weight(1f))
            CalcKeyButton(
                label = "−",
                contentDesc = stringResource(R.string.calc_subtract),
                containerColor = OperatorKeySurface,
                contentColor = CobaltPrimary,
                borderColor = Color.Transparent,
                height = keyHeight,
                onClick = { onOperator(CalcOperator.SUBTRACT) },
                modifier = Modifier
                    .weight(1f)
                    .testTag("calc_btn_subtract"),
            )
        }

        // Row 4: 1, 2, 3, +
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(keySpacing),
        ) {
            DigitKey('1', keyHeight, onDigit, Modifier.weight(1f))
            DigitKey('2', keyHeight, onDigit, Modifier.weight(1f))
            DigitKey('3', keyHeight, onDigit, Modifier.weight(1f))
            CalcKeyButton(
                label = "+",
                contentDesc = stringResource(R.string.calc_add),
                containerColor = OperatorKeySurface,
                contentColor = CobaltPrimary,
                borderColor = Color.Transparent,
                height = keyHeight,
                onClick = { onOperator(CalcOperator.ADD) },
                modifier = Modifier
                    .weight(1f)
                    .testTag("calc_btn_add"),
            )
        }

        // Row 5: 0 (2 cols), ., =
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(keySpacing),
        ) {
            DigitKey('0', keyHeight, onDigit, Modifier.weight(2f))
            CalcKeyButton(
                label = ".",
                contentDesc = stringResource(R.string.calc_decimal),
                containerColor = ElevatedKeySurface,
                contentColor = InkPrimary,
                borderColor = HairlineBorder,
                height = keyHeight,
                onClick = onDecimal,
                modifier = Modifier
                    .weight(1f)
                    .testTag("calc_btn_decimal"),
            )
            CalcKeyButton(
                label = "=",
                contentDesc = stringResource(R.string.calc_equals),
                containerColor = CobaltPrimary,
                contentColor = PureWhite,
                borderColor = Color.Transparent,
                height = keyHeight,
                onClick = onEquals,
                modifier = Modifier
                    .weight(1f)
                    .testTag("calc_btn_equals"),
            )
        }
    }
}

@Composable
private fun DigitKey(
    digit: Char,
    height: Dp,
    onDigit: (Char) -> Unit,
    modifier: Modifier = Modifier,
) {
    CalcKeyButton(
        label = digit.toString(),
        contentDesc = digit.toString(),
        containerColor = ElevatedKeySurface,
        contentColor = InkPrimary,
        borderColor = HairlineBorder,
        height = height,
        onClick = { onDigit(digit) },
        modifier = modifier.testTag("calc_btn_$digit"),
    )
}

@Composable
private fun CalcKeyButton(
    contentDesc: String,
    containerColor: Color,
    contentColor: Color,
    borderColor: Color,
    height: Dp,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    label: String? = null,
    icon: ImageVector? = null,
) {
    val haptic = LocalHapticFeedback.current
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (isPressed) 0.96f else 1f,
        animationSpec = spring(stiffness = 700f),
        label = "key_scale",
    )

    Surface(
        onClick = {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            onClick()
        },
        interactionSource = interactionSource,
        shape = RoundedCornerShape(20.dp),
        color = containerColor,
        contentColor = contentColor,
        border = if (borderColor != Color.Transparent) BorderStroke(1.dp, borderColor) else null,
        shadowElevation = if (isPressed) 0.dp else 1.dp,
        modifier = modifier
            .height(height)
            .minimumInteractiveComponentSize()
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .semantics { contentDescription = contentDesc },
    ) {
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center,
        ) {
            if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    modifier = Modifier.size(22.dp),
                )
            } else if (label != null) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.headlineMedium.copy(
                        fontFamily = JetBrainsMonoFontFamily,
                        fontWeight = FontWeight.Medium,
                        fontSize = if (label == "AC") 18.sp else 24.sp,
                    ),
                    color = contentColor,
                )
            }
        }
    }
}

package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.data.AvatarPresets
import com.example.ui.theme.CobaltContainer
import com.example.ui.theme.HairlineBorder
import com.example.ui.theme.OnCobaltContainer

data class AvatarPalette(
    val container: Color,
    val content: Color,
    val label: String,
)

private val presetPalettes = mapOf(
    "preset:cobalt" to AvatarPalette(Color(0xFFDBEAFE), Color(0xFF1E3A8A), "Cobalt"),
    "preset:emerald" to AvatarPalette(Color(0xFFD1FAE5), Color(0xFF065F46), "Emerald"),
    "preset:indigo" to AvatarPalette(Color(0xFFE0E7FF), Color(0xFF312E81), "Indigo"),
    "preset:amber" to AvatarPalette(Color(0xFFFEF3C7), Color(0xFF92400E), "Amber"),
    "preset:rose" to AvatarPalette(Color(0xFFFFE4E6), Color(0xFF9F1239), "Rose"),
    "preset:slate" to AvatarPalette(Color(0xFFE2E8F0), Color(0xFF1E293B), "Slate"),
)

fun avatarPaletteFor(photoUrl: String?): AvatarPalette {
    return presetPalettes[photoUrl] ?: AvatarPalette(
        container = CobaltContainer,
        content = OnCobaltContainer,
        label = "Default",
    )
}

fun avatarPresetTokens(): List<Pair<String, AvatarPalette>> {
    return AvatarPresets.tokens.mapNotNull { token ->
        presetPalettes[token]?.let { palette -> token to palette }
    }
}

@Composable
fun UserAvatar(
    fullName: String,
    photoUrl: String?,
    size: Dp = 44.dp,
    textStyle: TextStyle = MaterialTheme.typography.titleMedium,
    modifier: Modifier = Modifier,
) {
    val initials = remember(fullName) {
        val parts = fullName.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        when {
            parts.size >= 2 -> "${parts.first().first()}${parts.last().first()}".uppercase()
            parts.size == 1 -> parts.first().take(2).uppercase()
            else -> "U"
        }
    }
    val palette = remember(photoUrl) { avatarPaletteFor(photoUrl) }
    val isRemoteUrl = remember(photoUrl) {
        !photoUrl.isNullOrBlank() && photoUrl.startsWith("https://")
    }

    Surface(
        shape = CircleShape,
        color = palette.container,
        border = BorderStroke(1.dp, HairlineBorder),
        modifier = modifier.size(size),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clip(CircleShape)
                .background(palette.container),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = initials,
                style = textStyle,
                color = palette.content,
            )
            if (isRemoteUrl) {
                AsyncImage(
                    model = photoUrl,
                    contentDescription = fullName,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxSize()
                        .clip(CircleShape)
                        .border(0.5.dp, HairlineBorder, CircleShape),
                )
            }
        }
    }
}

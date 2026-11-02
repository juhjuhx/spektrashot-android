package com.spektrashoot.app.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.spektrashoot.app.ui.theme.DefaultMaterial3Skin

@Composable
fun SpektraShotTheme(content: @Composable () -> Unit) {
    val skin = DefaultMaterial3Skin
    MaterialTheme(
        colorScheme = darkColorScheme(
            background = skin.backgroundColor,
            surface = skin.surfaceColor,
            primary = skin.primaryColor,
            onBackground = skin.onSurfaceColor,
            onSurface = skin.onSurfaceColor,
            error = skin.errorColor
        ),
        typography = androidx.compose.material3.Typography(
            headlineMedium = TextStyle(fontSize = 24.sp, fontWeight = FontWeight.SemiBold, color = skin.onSurfaceColor),
            titleMedium = TextStyle(fontSize = 18.sp, fontWeight = FontWeight.Medium, color = skin.onSurfaceColor),
            bodyLarge = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.Normal, color = skin.onSurfaceColor),
            bodyMedium = TextStyle(fontSize = 14.sp, fontWeight = FontWeight.Normal, color = skin.secondaryTextColor),
            labelLarge = TextStyle(fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = skin.onSurfaceColor),
            labelSmall = TextStyle(fontSize = 11.sp, fontWeight = FontWeight.Medium, color = skin.secondaryTextColor)
        ),
        content = content
    )
}

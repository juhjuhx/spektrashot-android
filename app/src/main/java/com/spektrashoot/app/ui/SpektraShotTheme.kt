package com.spektrashoot.app.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

@Composable
fun SpektraShotTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            background = Color(0xFF181818),
            surface = Color(0xFF232323),
            primary = Color(0xFF00FF88)
        ),
        typography = androidx.compose.material3.Typography(
            bodyLarge = TextStyle(fontSize = 16.sp, fontWeight = FontWeight.Normal),
            labelLarge = TextStyle(fontSize = 16.sp, fontWeight = FontWeight.Medium)
        ),
        content = content
    )
}

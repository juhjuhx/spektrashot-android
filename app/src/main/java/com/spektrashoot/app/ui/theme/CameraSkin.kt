package com.spektrashoot.app.ui.theme

import androidx.compose.ui.graphics.Color

/**
 * 相機佈景主題外觀規格（G6 可擴充架構）：
 * 將視覺造型與相機控制邏輯完全解耦，未來可無縫切換如 Nikon FM2、Canon Kiss、經典旁軸等風格。
 */
interface CameraSkin {
    val id: String
    val name: String
    val backgroundColor: Color
    val surfaceColor: Color
    val surfaceHighlightColor: Color
    val primaryColor: Color
    val onSurfaceColor: Color
    val secondaryTextColor: Color
    val accentColor: Color
    val errorColor: Color
    val shutterOuterColor: Color
    val shutterInnerColor: Color
    val viewfinderCornerColor: Color
}

object DefaultMaterial3Skin : CameraSkin {
    override val id = "default_m3"
    override val name = "Material 3 Expressive"
    override val backgroundColor = Color(0xFF111315)
    override val surfaceColor = Color(0xFF202421)
    override val surfaceHighlightColor = Color(0xFF2C322E)
    override val primaryColor = Color(0xFFCBE9D0)
    override val onSurfaceColor = Color(0xFFF4F4F1)
    override val secondaryTextColor = Color(0xFFAAB6AD)
    override val accentColor = Color(0xFFC9A56D)
    override val errorColor = Color(0xFFED7777)
    override val shutterOuterColor = Color(0xFFF4F4F1)
    override val shutterInnerColor = Color(0xFFCBE9D0)
    override val viewfinderCornerColor = Color(0xFFCBE9D0)
}

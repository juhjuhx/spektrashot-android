package com.spektrashoot.app.ui.theme

import androidx.compose.ui.graphics.Color

/**
 * R8.5 CameraSkin 目錄：原創外觀，與相機／光譜引擎完全解耦。
 *
 * 每個 Skin 只定義顏色與名稱（呈現層），CameraManager、FilmRecipe、
 * FilmRoll、RenderCoordinator 全部共用同一份實例，不因換 Skin 而重建。
 * 這是「共用相機、共用資料、只換操作與呈現」的具體落地。
 */
object CameraSkinCatalog {

    /** 所有可選外觀，順序即 UI 顯示順序。 */
    val all: List<CameraSkin> = listOf(
        DefaultMaterial3Skin,
        MechanicalSlrSkin,
        RangefinderSkin,
        PolaroidSkin
    )

    fun byId(id: String): CameraSkin = all.firstOrNull { it.id == id } ?: DefaultMaterial3Skin

    fun next(current: CameraSkin): CameraSkin {
        val idx = all.indexOfFirst { it.id == current.id }
        return all[(idx + 1 + all.size) % all.size]
    }
}

/** 原創機械 SLR：軍綠／黃銅、低亮度儀表感。 */
object MechanicalSlrSkin : CameraSkin {
    override val id = "mechanical_slr"
    override val name = "機械 SLR"
    override val backgroundColor = Color(0xFF14170F)
    override val surfaceColor = Color(0xFF23281C)
    override val surfaceHighlightColor = Color(0xFF333B28)
    override val primaryColor = Color(0xFFD8C26A)
    override val onSurfaceColor = Color(0xFFF2EEDC)
    override val secondaryTextColor = Color(0xFFAEB79A)
    override val accentColor = Color(0xFFC98A3C)
    override val errorColor = Color(0xFFE07070)
    override val shutterOuterColor = Color(0xFFE8E2CC)
    override val shutterInnerColor = Color(0xFFD8C26A)
    override val viewfinderCornerColor = Color(0xFFD8C26A)
}

/** 原創旁軸：冷灰／銀藍、低對比街拍感。 */
object RangefinderSkin : CameraSkin {
    override val id = "rangefinder"
    override val name = "經典旁軸"
    override val backgroundColor = Color(0xFF101418)
    override val surfaceColor = Color(0xFF1D242C)
    override val surfaceHighlightColor = Color(0xFF2A333D)
    override val primaryColor = Color(0xFF9FC6E8)
    override val onSurfaceColor = Color(0xFFEDF2F6)
    override val secondaryTextColor = Color(0xFF9AA9B8)
    override val accentColor = Color(0xFFE0B878)
    override val errorColor = Color(0xFFE87C7C)
    override val shutterOuterColor = Color(0xFFF0F4F8)
    override val shutterInnerColor = Color(0xFF9FC6E8)
    override val viewfinderCornerColor = Color(0xFF9FC6E8)
}

/** 原創拍立得：奶油白／暖橘、明亮即影即有感。 */
object PolaroidSkin : CameraSkin {
    override val id = "polaroid"
    override val name = "Pocket CCD"
    override val backgroundColor = Color(0xFFF3EDE2)
    override val surfaceColor = Color(0xFFFBF6EC)
    override val surfaceHighlightColor = Color(0xFFE8DECB)
    override val primaryColor = Color(0xFFC25B33)
    override val onSurfaceColor = Color(0xFF2A2620)
    override val secondaryTextColor = Color(0xFF7A7367)
    override val accentColor = Color(0xFF3E7C86)
    override val errorColor = Color(0xFFB23B3B)
    override val shutterOuterColor = Color(0xFF2A2620)
    override val shutterInnerColor = Color(0xFFC25B33)
    override val viewfinderCornerColor = Color(0xFFC25B33)
}

package com.spektrashoot.app.camera

/** CameraX binding, optical readback and zoom are three different observations. */
object FinderPolicy {
    fun stops(min: Float, max: Float): List<Float> {
        if (!min.isFinite() || !max.isFinite() || min <= 0f || min >= max) return emptyList()
        return (listOf(min, 1f, 1.5f, 2f, 3f, 5f) + minOf(10f, max))
            .filter { it in min..max }.distinct().sorted()
    }

    fun describe(bound: String?, logical: Boolean?, physical: String?, ratio: Float): String = when {
        bound == null -> "尚未讀回相機"
        logical == true && physical != null -> "系統選鏡 · 活動 ID $physical（預覽）"
        logical == true -> "系統選鏡 · 實體未確認"
        logical == false && ratio > 1.001f -> "數位裁切 · ID $bound"
        logical == false -> "相機 $bound · 未公開子鏡頭"
        else -> "相機 $bound · 光學狀態未知"
    }
}

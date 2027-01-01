package com.spektrashoot.app.camera

/**
 * P0 #107 lane C：控制要求（鏡頭、補光、閃光）被拒絕或不受支援時，必須有明示原因。
 *
 * 過去 `selectLens` / `toggleTorch` / `cycleFlashMode` 在「未枚舉、無閃光燈、
 * 補光燈開著、手動曝光」等情況直接 return，使用者看到的是「按了沒反應」。
 * 本政策把「為什麼沒套用」變成可顯示、可測試的固定字串；成功的控制仍以
 * CameraX / Camera2 讀回為準（requested → confirmed 由 CameraManager 負責）。
 */
object ControlRequestPolicy {

    const val LENS_NOT_EXPOSED = "鏡頭未切換：硬體未枚舉此鏡頭"
    const val LENS_FELL_BACK = "鏡頭未切換：所選鏡頭不可直接綁定"
    const val LENS_BUSY_LATCHED = "鏡頭切換中：拍攝寫入中，稍後套用"

    const val TORCH_NO_FLASH = "補光未支援：此鏡頭沒有補光燈"
    const val TORCH_BUSY = "補光未套用：拍攝寫入中"

    const val FLASH_NO_FLASH = "閃光未支援：此鏡頭沒有閃光燈"
    const val FLASH_TORCH_ON = "閃光未切換：補光燈開啟中"
    const val FLASH_MANUAL_EXPOSURE = "閃光未切換：手動曝光模式"

    /** 鏡頭要求是否被拒（回傳原因；null = 可以送出）。busy 走延後套用，不在此列。 */
    fun lensBlockedReason(exposed: Boolean, fellBack: Boolean): String? = when {
        !exposed -> LENS_NOT_EXPOSED
        fellBack -> LENS_FELL_BACK
        else -> null
    }

    fun torchBlockedReason(hasFlash: Boolean, pendingCaptures: Int): String? = when {
        !hasFlash -> TORCH_NO_FLASH
        pendingCaptures != 0 -> TORCH_BUSY
        else -> null
    }

    fun flashBlockedReason(hasFlash: Boolean, torchOn: Boolean, manualExposure: Boolean): String? = when {
        !hasFlash -> FLASH_NO_FLASH
        torchOn -> FLASH_TORCH_ON
        manualExposure -> FLASH_MANUAL_EXPOSURE
        else -> null
    }

    /** 鏡頭切換後的回讀字串：要求 vs 實際綁定（由 Camera2CameraInfo 讀出）。 */
    fun lensReadback(requested: String?, bound: String?): String =
        "鏡頭回讀：要求=${requested ?: "預設"} 實際=${bound ?: "未知"}"
}

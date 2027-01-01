package com.spektrashoot.app.imaging

/**
 * P1-1 — EXIF Orientation 正規化到 1..8。
 *
 * 為什麼需要這個 object：方向映射原本散在 `RenderCoordinator.applyExifOrientation`
 * 的 inline `when` 裡，缺 `Orientation` 時 `getAttributeInt` 回 0（不是 1），
 * 那個 0 落到 `else` 分支被當成「不用轉」——剛好等於 NORMAL 的行為，但
 * 語意上是「未知」而不是「已正立」，任何把 0 當成 NORMAL 以外意義的呼叫端
 * 都會出錯，而且八個方向沒有任何一個能在 JVM 測試裡被釘住。
 *
 * 這個 object 只做算術，不碰 Android API，所以全部決策表都能在純 JVM 測試裡
 * 固定。真正的 bitmap 套用（Matrix / createBitmap）留在 RenderCoordinator，
 * 由 `transformOf()` 回傳的 [Transform] 決定要用哪一條矩陣。
 */
object ExifOrientationPolicy {

    /** EXIF Orientation 的合法範圍（TIFF/EXIF 規格 1..8）。 */
    const val MIN: Int = 1
    const val MAX: Int = 8

    /** 正立、不鏡像。任何無法辨識的值都收斂到這裡。 */
    const val NORMAL: Int = 1

    /**
     * 把任意輸入（含 null、0、負數、9+）收斂到 1..8。
     *
     * 缺 Orientation（`getAttributeInt` 回 0）與超出範圍的值一律視為
     * [NORMAL]，因為「沒有方向資訊」在 EXIF 語意上就是正立。
     * 不能回傳 0 讓呼叫端再自行解讀——那正是舊程式碼的坑。
     */
    fun normalize(raw: Int?): Int =
        if (raw != null && raw in MIN..MAX) raw else NORMAL

    /** 像素要套的幾何變換；與 [normalize] 後的值一一對應。 */
    enum class Transform {
        /** 1 — 不變。 */
        NONE,
        /** 2 — 水平鏡像。 */
        FLIP_HORIZONTAL,
        /** 3 — 旋轉 180°。 */
        ROTATE_180,
        /** 4 — 垂直鏡像。 */
        FLIP_VERTICAL,
        /** 5 — 轉置（沿主對角線鏡像）。 */
        TRANSPOSE,
        /** 6 — 旋轉 90°（順時針）。 */
        ROTATE_90,
        /** 7 — 反向轉置。 */
        TRANSVERSE,
        /** 8 — 旋轉 270°（順時針，等於 -90°）。 */
        ROTATE_270
    }

    fun transformOf(raw: Int?): Transform = when (normalize(raw)) {
        2 -> Transform.FLIP_HORIZONTAL
        3 -> Transform.ROTATE_180
        4 -> Transform.FLIP_VERTICAL
        5 -> Transform.TRANSPOSE
        6 -> Transform.ROTATE_90
        7 -> Transform.TRANSVERSE
        8 -> Transform.ROTATE_270
        else -> Transform.NONE
    }

    /**
     * 這個方向是不是鏡像（2、4、5、7）。
     *
     * 匯入／匯出時如果把鏡像片當成單純旋轉處理，人像會左右顛倒——
     * 這種錯誤在縮圖上幾乎看不出來，所以獨立成可測的謂詞。
     */
    fun isMirrored(raw: Int?): Boolean = when (normalize(raw)) {
        2, 4, 5, 7 -> true
        else -> false
    }

    /** 順時針旋轉角度（度）；只用於診斷與顯示，不參與套用決策。 */
    fun rotationDegrees(raw: Int?): Int = when (normalize(raw)) {
        3, 4 -> 180
        5, 6 -> 90
        7, 8 -> 270
        else -> 0
    }

    /**
     * 是否交換寬高（5..8）。
     *
     * 預覽尺寸上限、縮放比例、記憶體預算都以「轉正後」的邊長計算；
     * 沒交換的 1..4 不該被多算一次。
     */
    fun swapsAxes(raw: Int?): Boolean = normalize(raw) in 5..8

    /**
     * 人看得懂的說明，給診斷訊息與 log 用。
     * 不參與任何邏輯判斷。
     */
    fun describe(raw: Int?): String = when (normalize(raw)) {
        1 -> "正立"
        2 -> "水平鏡像"
        3 -> "旋轉 180°"
        4 -> "垂直鏡像"
        5 -> "轉置（鏡像＋旋轉 90°）"
        6 -> "旋轉 90°"
        7 -> "反向轉置（鏡像＋旋轉 270°）"
        else -> "旋轉 270°"
    }
}

package com.spektrashoot.app.library

/**
 * R9.5-C2-A / F-03 — Contact Sheet 來源與分頁的純政策（無 Android 依賴，可 JVM 測）。
 *
 * 稽核（2026-11-06 SPEKTRASHOT_R94_INDEPENDENT_FORENSIC_AUDIT §5 T-03）指出：
 * `getSheetPhotos(rollId, limit)` 用 `.take(columns * rows)` 截斷照片，
 * 讓 135 36 格 / 半格 72 格 / 120 12 格的底片卷只能輸出部分照片，
 * 且使用者在 UI 上看到的是「後半卷沒拍」而不是「被截斷」。
 *
 * 本政策把兩個決策從 Android 層抽離出來：
 *  1. [selectPhotos]：要印到接觸印相上的照片（依 frameNumber 排序、保留缺格編號）；
 *  2. [planPages]：照片數超過版面格數時的**多頁**版面切分。
 *
 * 版面只負責「排版」，資料量由**實際照片**決定 —— 這是 F-03 的核心修正。
 */
object ContactSheetSourcePolicy {

    /** 一頁的版面：欄 × 列 = 格數。 */
    data class Layout(val columns: Int, val rows: Int) {
        val slots: Int get() = columns * rows
    }

    /** 一頁的內容：每格對應的 frameNumber（null = 缺片空格）。 */
    data class Page(
        val pageIndex: Int,      // 0-based
        val pageCount: Int,
        val frameNumbers: List<Int?> // 長度 = slots；null 代表該格缺片
    ) {
        val filledCount: Int get() = frameNumbers.count { it != null }
        val missingCount: Int get() = frameNumbers.count { it == null }
    }

    /**
     * 選取要輸出到接觸印相上的照片。
     *
     * 修正 F-03：舊版在這裡 `.take(limit)` 截斷；現在**回傳全部照片**，
     * 由 [planPages] 決定分頁，不丟任何一張。
     *
     * @param photos 該卷的全部照片（Room 已依 frameNumber ASC 排序；此處再排序一次保險）
     * @param capacity 該卷容量（用來裁掉超出容量的異常 frameNumber）
     */
    fun selectPhotos(
        photos: List<PhotoEntity>,
        capacity: Int? = null
    ): List<PhotoEntity> = photos
        .filter { capacity == null || it.frameNumber in 1..capacity }
        .sortedBy { it.frameNumber }

    /**
     * 依實際照片數與版面切出多頁。
     *
     * 規則：
     *  - 照片數 ≤ 格數 → 單頁，格數 = layout.slots（多餘格子為缺片空格）；
     *  - 照片數 > 格數 → 每頁最多 layout.slots 格，依 frameNumber 由小到大填入，
     *    頁數 = ceil(照片數 / 格數)。**每頁都保留正確的 frameNumber**，
     *    缺片格以 null 表示（該格編號不存在，例如跳號或該頁尾端）。
     *
     * @param photos 已排序的照片（[selectPhotos] 的輸出）
     */
    fun planPages(photos: List<PhotoEntity>, layout: Layout): List<Page> {
        val slots = layout.slots.coerceAtLeast(1)
        val frameNumbers = photos.map { it.frameNumber }
        val pageCount = if (frameNumbers.isEmpty()) 1
        else ((frameNumbers.size + slots - 1) / slots).coerceAtLeast(1)

        return (0 until pageCount).map { pageIndex ->
            val from = pageIndex * slots
            val chunk = if (from < frameNumbers.size) {
                frameNumbers.subList(from, minOf(from + slots, frameNumbers.size))
            } else {
                emptyList()
            }
            // 補滿空格：尾端不足一頁的部分是缺片格（null）。
            val padded = chunk + List(slots - chunk.size) { null }
            Page(
                pageIndex = pageIndex,
                pageCount = pageCount,
                frameNumbers = padded
            )
        }
    }

    /**
     * 總覽：這一卷需要幾頁、共有幾張照片會被印出。
     * 舊版用 `columns * rows` 當作「會印幾張」的上限；修正後上限是實際照片數。
     */
    data class Coverage(
        val photoCount: Int,
        val pageCount: Int,
        val totalSlots: Int,
        val printedCount: Int
    ) {
        /** 所有照片是否都能被印到（沒有一張因為版面而遺失）。 */
        val allPhotosPrinted: Boolean get() = printedCount == photoCount
    }

    fun coverage(photos: List<PhotoEntity>, layout: Layout): Coverage {
        val pages = planPages(photos, layout)
        return Coverage(
            photoCount = photos.size,
            pageCount = pages.size,
            totalSlots = pages.sumOf { it.slotsCount() },
            printedCount = pages.sumOf { it.filledCount }
        )
    }

    private fun Page.slotsCount(): Int = frameNumbers.size
}

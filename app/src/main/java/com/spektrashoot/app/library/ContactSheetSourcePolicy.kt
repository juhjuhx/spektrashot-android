package com.spektrashoot.app.library

/**
 * R9.5-C2-A / F-03 — Contact Sheet 來源與分頁的純政策（無 Android 依賴，可 JVM 測）。
 *
 * 稽核（2026-11-06 SPEKTRASHOT_R94_INDEPENDENT_FORENSIC_AUDIT §5 T-03）指出：
 * `getSheetPhotos(rollId, limit)` 用 `.take(columns * rows)` 截斷照片，
 * 讓 135 36 格 / 半格 72 格 / 120 12 格的底片卷只能輸出部分照片，
 * 且使用者在 UI 上看到的是「後半卷沒拍」而不是「被截斷」。
 *
 * P1 Fix A（2026-11-07）：`planPages()` 原先以 `List<Int?>` 表示格號，
 * null 會導致真實格號資訊消失。例如照片格號 [1,3,5] 在 2×2 版面上：
 *   Page 1：frame 1, empty(2), frame 3, empty(4)
 *   Page 2：frame 5, empty(6), empty(7), empty(8)
 * 新版 `Page.slots` 為 `List<Slot>`，每個 Slot 保留 `expectedFrameNumber`
 * 與 `photo` 身份，null 僅表示「該格無照片」，格號本身不消失。
 *
 * P1 Fix C（2026-11-07）：合併 PR #21 的同卷保護 `resolve(explicitRollId, …)`，
 * 確保輸出內容全部來自同一個指定 rollId，不受 activeRollId / browsingRollId
 * 等可變 UI 狀態影響。
 *
 * 本政策把兩個決策從 Android 層抽離出來：
 *  1. [selectPhotos]：要印到接觸印相上的照片（依 frameNumber 排序、保留缺格編號）；
 *  2. [planPages]：照片數超過版面格數時的多頁版面切分，每格保留真實格號；
 *  3. [resolve]：同卷來源保護（PR #21 合併）。
 *
 * 版面只負責「排版」，資料量由實際照片決定 —— 這是 F-03 的核心修正。
 */
object ContactSheetSourcePolicy {

    /** 一頁的版面：欄 × 列 = 格數。 */
    data class Layout(val columns: Int, val rows: Int) {
        val slots: Int get() = columns * rows
    }

    /** 一格：保留真實期望格號與對應的 Photo 身份。 */
    data class Slot(
        val expectedFrameNumber: Int, // 該格在版面上的期望編號（1-based，全域連續，不因頁面重置）
        val photo: PhotoEntity?       // 該格的照片；null 表示缺片空格
    )

    /** 一頁的內容：每格一個 Slot，格號不丟失。 */
    data class Page(
        val pageIndex: Int,      // 0-based
        val pageCount: Int,
        val slots: List<Slot>    // 長度 = layout.slots
    ) {
        val filledCount: Int get() = slots.count { it.photo != null }
        val missingCount: Int get() = slots.count { it.photo == null }
    }

    /**
     * 同卷來源保護（PR #21 合併，Fix C）。
     *
     * 必須接收明確 explicitRollId；卷名、照片、Frame、輸出 Metadata
     * 全部由同一 rollId 從 Repository 讀取，不依賴 activeRollId /
     * browsingRollId / currentRoll 等可變 UI 狀態。缺明確 rollId 或卷不存在
     * 一律拒絕，不靜默退回其他卷。
     *
     * @param explicitRollId 呼叫方明確指定的卷 ID（不可為 null）
     * @param activeRollId  目前拍攝卷（可變 UI 狀態，刻意不使用）
     * @param browsingRollId 瀏覽中的卷（可變 UI 狀態，刻意不使用）
     * @param facts 各卷資訊（rollId → RollFacts）
     * @param photosByRoll 各卷照片（rollId → List<PhotoEntity>）
     */
    data class RollFacts(
        val rollId: String,
        val rollName: String,
        val filmStock: String,
        val capacity: Int
    )

    data class Source(
        val valid: Boolean,
        val rollId: String?,
        val sheetName: String?,
        val filmLabel: String?,
        val photos: List<PhotoEntity> = emptyList(),
        val reason: String? = null
    )

    fun resolve(
        explicitRollId: String?,
        activeRollId: String?,
        browsingRollId: String?,
        facts: Map<String, RollFacts>,
        photosByRoll: Map<String, List<PhotoEntity>>
    ): Source {
        val id = explicitRollId
            ?: return Source(false, null, null, null, reason = "EXPLICIT_ROLL_ID_REQUIRED")
        val roll = facts[id]
            ?: return Source(false, id, null, null, reason = "ROLL_NOT_FOUND")
        // activeRollId / browsingRollId 刻意完全不用：它們是可變 UI 狀態，
        // 不得影響輸出內容（Fix C 核心）。
        val photos = (photosByRoll[id] ?: emptyList())
            .filter { it.rollId == id }              // 同卷保證
            .filter { it.frameNumber in 1..roll.capacity }
            .sortedBy { it.frameNumber }
        return Source(
            valid = true,
            rollId = id,
            sheetName = roll.rollName,
            filmLabel = roll.filmStock,
            photos = photos
        )
    }

    /** 輸出 Metadata 與 config 必須使用同一個 resolved roll。 */
    fun metadata(source: Source): Map<String, Any?> = mapOf(
        "rollId" to source.rollId,
        "sheetName" to source.sheetName,
        "filmLabel" to source.filmLabel,
        "photoCount" to source.photos.size
    )

    /**
     * 選取要輸出到接觸印相上的照片。
     *
     * 修正 F-03：舊版在這裡 `.take(limit)` 截斷；現在回傳全部照片，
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
     * 依實際照片數與版面切出多頁，每格保留真實格號（Fix A）。
     *
     * 規則：
     *  - 照片數 ≤ 格數 → 單頁，格數 = layout.slots（多餘格子為缺片空格）；
     *  - 照片數 > 格數 → 每頁最多 layout.slots 格，依 frameNumber 由小到大填入，
     *    頁數 = ceil(照片數 / 格數)。
     *  - 每個 Slot 的 expectedFrameNumber 是該格在版面上的真實編號（1-based，
     *    從第 1 格連續編號到最後一頁最後一格），即使照片跳號也保留；
     *  - 缺片格以 photo = null 表示，expectedFrameNumber 仍保留真實編號。
     *
     * 範例：照片 [1,3,5]，2×2（每頁 4 格）
     *   Page 1: slots = [f=1 photo(1), f=2 null, f=3 photo(3), f=4 null]
     *   Page 2: slots = [f=5 photo(5), f=6 null, f=7 null, f=8 null]
     *
     * @param photos 已排序的照片（[selectPhotos] 的輸出）
     */
    /**
     * 多頁版面切分。每頁的格號為全域連續編號（1-based），
     * 頁數由「最高有效格號（max frameNumber）」決定，而非照片張數 ——
     * 這樣缺格（例如 [1,3,5]）仍能正確分頁，page 2 會包含 frame 5。
     *
     * 修復（2026-11-13 PR #31）：舊版以 `photos.size` 計算 pageCount，
     * 導致 [1,3,5]@2×2 只產出 1 頁（ceil(3/4)=1），frame 5 被截斷。
     */
    fun planPages(photos: List<PhotoEntity>, layout: Layout): List<Page> {
        val slots = layout.slots.coerceAtLeast(1)
        val photoByFrame = photos.associateBy { it.frameNumber }
        val maxFrame = photos.maxOfOrNull { it.frameNumber } ?: 0
        val effectiveSlots = maxOf(slots, maxFrame.coerceAtLeast(1))
        val pageCount = if (maxFrame == 0) 1 else ((maxFrame + slots - 1) / slots).coerceAtLeast(1)

        return (0 until pageCount).map { pageIndex ->
            val pageSlots = (0 until slots).map { slotIndex ->
                val globalSlot = pageIndex * slots + slotIndex          // 0-based 全域格位置
                val expectedFrameNumber = globalSlot + 1               // 1-based 期望格號
                val photo = photoByFrame[expectedFrameNumber]
                Slot(expectedFrameNumber = expectedFrameNumber, photo = photo)
            }
            Page(
                pageIndex = pageIndex,
                pageCount = pageCount,
                slots = pageSlots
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
        val printedCount: Int,
        val highestEffectiveFrameNumber: Int
    ) {
        /** 所有照片是否都能被印到（沒有一張因為版面而遺失）。 */
        val allPhotosPrinted: Boolean get() = printedCount == photoCount
    }

    fun coverage(photos: List<PhotoEntity>, layout: Layout): Coverage {
        val pages = planPages(photos, layout)
        return Coverage(
            photoCount = photos.size,
            pageCount = pages.size,
            totalSlots = pages.sumOf { it.slots.size },
            printedCount = pages.sumOf { it.filledCount },
            highestEffectiveFrameNumber = photos.maxOfOrNull { it.frameNumber } ?: 0
        )
    }
}

/**
 * R97-C05 — Contact Sheet 輸出檔名政策（純 Kotlin，無 Android 依賴）。
 *
 * 歷史缺陷：每頁檔名是 `sheet_${System.currentTimeMillis()}_p$pageIndex.jpg`。
 * 同一個頁面每重試一次就多一個新檔，磁碟上留下一堆無法對應頁碼的孤兒；
 * 「這頁是否已輸出」也無法由檔名判斷，只能靠資料庫，資料庫與磁碟一旦
 * 不同步就出現「狀態說已匯出、檔案其實不在」。
 *
 * 改成確定性命名後，檔名本身就是匯出真相，重試落在同一路徑。
 */
object ContactSheetOutputNaming {

    /**
     * 單頁輸出檔名（1-based 頁碼，與 ContactSheetPageResult 的 pageIndex 對齊）。
     *
     * rollId 會做安全化處理：路徑分隔符、空白與其他不適合出現在檔名的字元
     * 一律換成底線，避免檔名逃出輸出目錄。
     */
    fun pageFileName(rollId: String, pageNumber: Int): String =
        "sheet_${sanitise(rollId)}_p$pageNumber.jpg"

    /** 單頁暫存檔名（與最終檔同名加 .partial，確保不會被誤認為成品）。 */
    fun pagePartialFileName(rollId: String, pageNumber: Int): String =
        pageFileName(rollId, pageNumber) + ".partial"

    /** 把 rollId 轉成可安全放進檔名的形式。 */
    internal fun sanitise(rollId: String): String {
        val sb = StringBuilder(rollId.length)
        for (ch in rollId) {
            sb.append(
                when {
                    ch.isLetterOrDigit() || ch == '-' || ch == '_' || ch == '.' -> ch
                    else -> '_'
                }
            )
        }
        val result = sb.toString().trim('.', '_')
        return if (result.isEmpty()) "roll" else result
    }
}

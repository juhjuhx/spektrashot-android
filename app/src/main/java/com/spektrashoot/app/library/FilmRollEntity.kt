package com.spektrashoot.app.library

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Film Roll entity — R8.1 core data model.
 *
 * A roll is a virtual roll of film: frames (photos) captured under a specific
 * film stock and recipe, persisted across app restarts and cache trims.
 *
 * Lifecycle states (ADR-007):
 *   NEW           — 剛建立，尚未載入相機
 *   LOADED        — 已載入，可開始拍攝
 *   EXPOSING      — 正在拍攝中（至少一格已曝光）
 *   FULL          — 已達容量上限，自動完成
 *   FINISHED_EARLY— 使用者提前收卷，未滿
 *   AWAITING_DEVELOPMENT — 已收卷，等待批次顯影
 *   DEVELOPING    — 批次顯影中
 *   DEVELOPED     — 整卷已顯影完成
 *   ARCHIVED      — 已封存，不再修改
 *   ERROR         — 異常狀態
 */
@Entity(tableName = "film_rolls")
data class FilmRollEntity(
    @PrimaryKey val rollId: String,
    val rollName: String,
    val filmStock: String,
    val iso: Int,
    val filmFormat: String, // 35mm / half-frame / medium-format label
    val recipeId: String?,
    val createdAt: Long,
    val capacity: Int = 36, // 預設容量（格數）
    val exposedCount: Int = 0, // 已曝光格數
    val remainingCount: Int = 36, // 剩餘可拍格數
    val coverImageUri: String? = null,
    val status: String = "NEW", // NEW / LOADED / EXPOSING / FULL / FINISHED_EARLY / AWAITING_DEVELOPMENT / DEVELOPING / DEVELOPED / ARCHIVED / ERROR
    val loadedAt: Long? = null,
    val finishedAt: Long? = null,
    val developedAt: Long? = null,
    val developmentRecipeId: String? = null,
    val cameraId: String? = null, // 實際使用的相機 ID（多鏡頭支援）
    val lensId: String? = null // 實際使用的鏡頭 ID
)

/**
 * Photo entity — references original and processed assets.
 *
 * 原始照片必須持久化，不得只留在 Android cacheDir。原始檔路徑應指向
 * app 外部檔案目錄（getExternalFilesDir(PICTURES)）或 MediaStore。
 */
@Entity(
    tableName = "photos",
    foreignKeys = [ForeignKey(
        entity = FilmRollEntity::class,
        parentColumns = ["rollId"],
        childColumns = ["rollId"],
        onDelete = ForeignKey.SET_NULL
    )],
    indices = [Index("rollId"), Index("captureTimestamp")]
)
data class PhotoEntity(
    @PrimaryKey val photoId: String,
    val rollId: String?,
    val frameNumber: Int,
    val originalAssetUri: String?,
    val processedAssetUri: String?,
    val recipeSnapshotJson: String?,
    val captureTimestamp: Long,
    val renderStatus: String = "pending", // pending / rendered / failed
    val width: Int = 0,
    val height: Int = 0,
    val mimeType: String = "image/jpeg",
    val fileSize: Long = 0,
    val sha256: String?,
    val cameraId: String? = null, // 拍攝時使用的相機
    val lensId: String? = null, // 拍攝時使用的鏡頭
    val focalLengthMm: Float? = null, // 實際焦距
    val equivalentFocalLengthMm: Float? = null, // 35mm 等效焦距
    val iso: Int? = null, // 曝光 ISO
    val shutterSpeed: String? = null, // 曝光時間標籤
    /** R5/B3(ii)：同一 captureId 的 JPEG 伴生檔持久路徑（CameraX RAW+JPEG）；null = 無伴生檔。 */
    val companionJpegAssetUri: String? = null
)

/**
 * RollFrame entity — ordered frame within a roll.
 */
@Entity(
    tableName = "roll_frames",
    primaryKeys = ["rollId", "frameNumber"],
    foreignKeys = [
        ForeignKey(
            entity = FilmRollEntity::class,
            parentColumns = ["rollId"],
            childColumns = ["rollId"],
            onDelete = ForeignKey.CASCADE
        ),
        ForeignKey(
            entity = PhotoEntity::class,
            parentColumns = ["photoId"],
            childColumns = ["photoId"],
            onDelete = ForeignKey.SET_NULL
        )
    ],
    indices = [
        Index("rollId"),
        Index("photoId")
    ]
)
data class RollFrameEntity(
    val rollId: String,
    val frameNumber: Int,
    val photoId: String?,
    val originalAssetReference: String?,
    val processedAssetReference: String?,
    val recipeSnapshotJson: String?,
    val captureTimestamp: Long,
    val renderStatus: String = "pending"
)

/**
 * R9.5-C1-S2 — 配方快照（歷史參考）。
 *
 * 舊版以 `recipeId` 為唯一主鍵 + REPLACE 寫入 → 同一配方跨卷／跨幀使用時
 * 後寫的列會覆寫前一列，歷史快照失真。改為以 [snapshotId] 為主鍵
 * （由 (recipeId, rollId, capturedAt) 推導，見 [RecipeSnapshotKeyPolicy]），
 * 並提供 v2→v3 Migration 保留既有資料；寫入改 ABORT。
 */
@Entity(
    tableName = "recipe_snapshots",
    // R9.5-C1-S2：getRecipeSnapshotsByRoll 以 rollId 查詢；MIGRATION_2_3
    // 也建立同名 index，fresh install 與 migrated DB 的 schema 必須一致。
    indices = [Index("rollId")]
)
data class RecipeSnapshotEntity(
    @PrimaryKey val snapshotId: String,
    val recipeId: String,
    val rollId: String?,
    val recipeJson: String,
    val capturedAt: Long
)

/**
 * Film Roll Preset — 135 / 120 虛擬底片卷預設。
 *
 * Frame Capacity 由 Roll 定義，不應散落在多個 UI / UseCase 的硬編碼邏輯中。
 */
data class FilmRollPreset(
    val id: String,
    val name: String,
    val filmFormat: String, // "35mm" / "half-frame" / "645" / "6x6" / "6x7" / "6x9"
    val filmFormatMm: Float,
    val defaultCapacity: Int,
    val description: String? = null
)

object FilmRollPresetCatalogue {

    val all: List<FilmRollPreset> = listOf(
        // 135 (35mm)
        FilmRollPreset(
            id = "135_36",
            name = "135 (36 張)",
            filmFormat = "35mm",
            filmFormatMm = 35.0f,
            defaultCapacity = 36,
            description = "標準 135 底片卷，24×36mm，36 格"
        ),
        FilmRollPreset(
            id = "135_24",
            name = "135 Short Roll (24 張)",
            filmFormat = "35mm",
            filmFormatMm = 35.0f,
            defaultCapacity = 24,
            description = "短卷 135 底片，24×36mm，24 格"
        ),
        FilmRollPreset(
            id = "135_half_72",
            name = "135 Half Frame (72 張)",
            filmFormat = "half-frame",
            filmFormatMm = 18.0f,
            defaultCapacity = 72,
            description = "半格 135 底片，18×24mm，72 格"
        ),
        FilmRollPreset(
            id = "135_half_48",
            name = "135 Half Frame (48 張)",
            filmFormat = "half-frame",
            filmFormatMm = 18.0f,
            defaultCapacity = 48,
            description = "半格短卷 135 底片，18×24mm，48 格"
        ),
        // 120 (Medium Format)
        FilmRollPreset(
            id = "120_6x45_16",
            name = "120 6×4.5 (16 張)",
            filmFormat = "645",
            filmFormatMm = 56.0f,
            defaultCapacity = 16,
            description = "120 底片卷，6×4.5cm，16 格"
        ),
        FilmRollPreset(
            id = "120_6x45_15",
            name = "120 6×4.5 (15 張)",
            filmFormat = "645",
            filmFormatMm = 56.0f,
            defaultCapacity = 15,
            description = "120 底片卷，6×4.5cm，15 格"
        ),
        FilmRollPreset(
            id = "120_6x6_12",
            name = "120 6×6 (12 張)",
            filmFormat = "6x6",
            filmFormatMm = 56.0f,
            defaultCapacity = 12,
            description = "120 底片卷，6×6cm，12 格"
        ),
        FilmRollPreset(
            id = "120_6x7_10",
            name = "120 6×7 (10 張)",
            filmFormat = "6x7",
            filmFormatMm = 56.0f,
            defaultCapacity = 10,
            description = "120 底片卷，6×7cm，10 格"
        ),
        FilmRollPreset(
            id = "120_6x9_8",
            name = "120 6×9 (8 張)",
            filmFormat = "6x9",
            filmFormatMm = 56.0f,
            defaultCapacity = 8,
            description = "120 底片卷，6×9cm，8 格"
        ),
        // 即影（原創 square instant pack，非任何既有品牌）
        FilmRollPreset(
            id = "instant_square_8",
            name = "即影方片匣 (8 張)",
            filmFormat = "instant-square",
            filmFormatMm = 42.0f,
            defaultCapacity = 8,
            description = "原創方形即影片匣，白邊相紙，8 格；儲存成功才出一張"
        )
    )

    fun byId(id: String): FilmRollPreset? = all.find { it.id == id }

    fun byFormatAndCapacity(filmFormat: String, capacity: Int): FilmRollPreset? =
        all.find { it.filmFormat == filmFormat && it.defaultCapacity == capacity }

    /** 預設：135 → 36 張，120 → 6×6 12 張。 */
    fun defaultFor(filmFormat: String): FilmRollPreset = when (filmFormat.lowercase()) {
        "half-frame", "half_frame" -> byId("135_half_72") ?: all.first()
        "6x6" -> byId("120_6x6_12") ?: all.first()
        "6x7" -> byId("120_6x7_10") ?: all.first()
        "6x9" -> byId("120_6x9_8") ?: all.first()
        "645" -> byId("120_6x45_16") ?: all.first()
        "instant-square", "instant_square" -> byId("instant_square_8") ?: all.first()
        else -> byId("135_36") ?: all.first() // 35mm 標準 36 格
    }

    /** FilmFormatMm → label，與 UseCase.formatLabelFor 一致。 */
    fun labelForFormatMm(filmFormatMm: Float): String = when {
        filmFormatMm in 0.1f..20f -> "half-frame"
        filmFormatMm in 20.1f..40f -> "35mm"
        filmFormatMm in 40.1f..45f -> "instant-square"
        filmFormatMm in 40.1f..60f -> "6x6"
        filmFormatMm in 60.1f..65f -> "645"
        filmFormatMm > 65f -> "6x7"
        else -> "35mm"
    }
}

/** 底片卷狀態常數。 */
object FilmRollStatus {
    const val NEW = "NEW"
    const val LOADED = "LOADED"
    const val EXPOSING = "EXPOSING"
    const val FULL = "FULL"
    const val FINISHED_EARLY = "FINISHED_EARLY"
    const val AWAITING_DEVELOPMENT = "AWAITING_DEVELOPMENT"
    const val DEVELOPING = "DEVELOPING"
    const val DEVELOPED = "DEVELOPED"
    const val PARTIALLY_DEVELOPED = "PARTIALLY_DEVELOPED"
    const val ARCHIVED = "ARCHIVED"
    const val ERROR = "ERROR"

    fun isActive(status: String): Boolean =
        status == NEW || status == LOADED || status == EXPOSING

    fun isComplete(status: String): Boolean =
        status == DEVELOPED || status == ARCHIVED

    /**
     * 可拍攝狀態：NEW / LOADED / EXPOSING。
     *
     * R9-12 修正：createRoll() 建立的是 NEW，而目前沒有任何 UI 呼叫
     * loadRoll()/startExposing() 把卷推到 LOADED。DAO 的
     * `incrementExposedCount` 本來就寫了 `WHEN status='NEW' THEN 'EXPOSING'`，
     * 可見 NEW 直接曝光是原本設計意圖；過去這裡只允許 LOADED/EXPOSING，
     * 導致「建立新卷 → 拍攝 → 加入 Frame」整條路徑靜默回傳 null。
     */
    fun canExpose(status: String): Boolean =
        status == NEW || status == LOADED || status == EXPOSING

    fun canDevelop(status: String): Boolean =
        status == FULL || status == FINISHED_EARLY || status == AWAITING_DEVELOPMENT
}

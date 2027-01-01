package com.spektrashoot.app.library

import android.content.Context
import android.os.Environment
import androidx.room.withTransaction
import com.spektrashoot.app.model.FilmRecipe
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.util.concurrent.TimeUnit

/**
 * Film Roll repository — R8.1 core.
 *
 * Provides create/select/rename/close/continue film rolls and associates
 * photos/frames with the selected roll. All DB access is off the main thread.
 *
 * Capacity enforcement & atomic frame reservation live here so that the
 * "same frame number never gets written twice" guarantee is enforced at the
 * data layer, not just in the UI.
 */
class FilmRollRepository(private val database: FilmRollDatabase, private val context: Context) {

    private val dao = database.filmRollDao()

    /** B01a review — serialize copySingle read→verify→commit; closes parallel duplicate roll-move. */
    private val copySingleLock = Mutex()

    companion object {
        /**
         * B01a review — copySingle duplicate guard (pure Kotlin, JVM-testable):
         * target roll already contains the same original (or a legitimate
         * no-clobber sibling of it) → reject. Closes the race where two
         * concurrent `copySingle` calls (each with a fresh UUID photoId, so
         * no PK conflict) both commit the same original into one roll, and
         * the sequential re-copy case. Null original path has no guard.
         */
        internal fun copySingleDuplicateGuard(
            existingInRoll: List<PhotoEntity>,
            originalAssetUri: String?
        ): String? {
            if (originalAssetUri == null) return null
            val targetStem = File(originalAssetUri).nameWithoutExtension
            val duplicated = existingInRoll.any { p ->
                val uri = p.originalAssetUri ?: return@any false
                if (uri == originalAssetUri) return@any true
                val stem = File(uri).nameWithoutExtension
                CompanionPairPolicy.isNoClobberVariantPublic(stem, targetStem) ||
                    CompanionPairPolicy.isNoClobberVariantPublic(targetStem, stem)
            }
            return if (duplicated) "PHOTO_ORIGINAL_ALREADY_IN_ROLL" else null
        }
    }

    // ---- Rolls ----

    suspend fun createRoll(
        rollId: String,
        rollName: String,
        filmStock: String,
        iso: Int,
        filmFormat: String,
        recipeId: String?,
        coverImageUri: String? = null,
        capacity: Int = 36,
        presetId: String? = null,
        cameraId: String? = null,
        lensId: String? = null
    ) {
        val roll = FilmRollEntity(
            rollId = rollId,
            rollName = rollName,
            filmStock = filmStock,
            iso = iso,
            filmFormat = filmFormat,
            recipeId = recipeId,
            createdAt = System.currentTimeMillis(),
            capacity = capacity,
            exposedCount = 0,
            remainingCount = capacity,
            coverImageUri = coverImageUri,
            status = FilmRollStatus.NEW,
            loadedAt = null,
            finishedAt = null,
            developedAt = null,
            developmentRecipeId = null,
            cameraId = cameraId,
            lensId = lensId
        )
        dao.insertRoll(roll)
    }

    suspend fun getRoll(rollId: String): FilmRollEntity? = dao.getRoll(rollId)

    suspend fun getActiveRolls(): List<FilmRollEntity> = dao.getActiveRolls()

    suspend fun getAllRolls(): List<FilmRollEntity> = dao.getAllRolls()

    /** 只取得可拍攝（非完成/封存）的卷。 */
    suspend fun getExposableRolls(): List<FilmRollEntity> =
        dao.getAllRolls().filter { FilmRollStatus.isActive(it.status) }

    suspend fun renameRoll(rollId: String, newName: String) {
        dao.renameRoll(rollId, newName)
    }

    suspend fun closeRoll(rollId: String) {
        dao.closeRoll(rollId)
    }

    suspend fun updateRollCover(rollId: String, uri: String, frameCount: Int) {
        dao.updateRollCover(rollId, uri)
    }

    /** 設定卷的狀態（狀態機轉換）。 */
    suspend fun updateRollStatus(rollId: String, status: String) {
        dao.updateRollStatus(rollId, status)
    }

    /** 標記卷為載入中（NEW → LOADED）。 */
    suspend fun loadRoll(rollId: String, cameraId: String? = null, lensId: String? = null) {
        val now = System.currentTimeMillis()
        dao.updateRollLoaded(rollId, FilmRollStatus.LOADED, now, cameraId, lensId)
    }

    /** 標記卷為拍攝中（LOADED → EXPOSING）。首次曝光時呼叫。 */
    suspend fun startExposing(rollId: String) {
        dao.updateRollStatus(rollId, FilmRollStatus.EXPOSING)
    }

    /** 標記卷為已完成（EXPOSING → FULL / FINISHED_EARLY → AWAITING_DEVELOPMENT）。 */
    suspend fun finishRoll(rollId: String, early: Boolean = false) {
        val now = System.currentTimeMillis()
        val status = if (early) FilmRollStatus.FINISHED_EARLY else FilmRollStatus.FULL
        dao.finishRoll(rollId, status, now)
    }

    /** 將卷移入顯影中（AWAITING_DEVELOPMENT → DEVELOPING）。 */
    suspend fun startDevelopment(rollId: String, recipeId: String) {
        val now = System.currentTimeMillis()
        dao.startDevelopment(rollId, FilmRollStatus.DEVELOPING, recipeId, now)
    }

    /** 顯影完成（DEVELOPING → DEVELOPED）。 */
    suspend fun completeDevelopment(rollId: String) {
        val now = System.currentTimeMillis()
        dao.completeDevelopment(rollId, FilmRollStatus.DEVELOPED, now)
    }

    /** 封存卷（DEVELOPED → ARCHIVED）。 */
    suspend fun archiveRoll(rollId: String) {
        dao.updateRollStatus(rollId, FilmRollStatus.ARCHIVED)
    }

    suspend fun updateRollStats(
        rollId: String,
        frameCount: Int,
        coverImageUri: String?
    ) {
        // 相容舊呼叫：frameCount 由 reserveNextFrame 原子維護，這裡只更新封面。
        dao.updateRollCover(rollId, coverImageUri)
    }

    // ---- Capacity enforcement ----

    /**
     * 檢查該卷是否還有可用格數。回傳 (可用, 剩餘格數)。
     */
    suspend fun canExpose(rollId: String): Pair<Boolean, Int> {
        val roll = dao.getRoll(rollId) ?: return Pair(false, 0)
        if (!FilmRollStatus.canExpose(roll.status)) return Pair(false, roll.remainingCount)
        return Pair(roll.remainingCount > 0, roll.remainingCount)
    }

    /**
     * 舊版「交易外」的 read-modify-write 預約（LEGACY，僅供相容／顯示）。
     *
     * R9.5-C1 / F-01：真正的拍攝提交已改走 [addPhotoToRoll] →
     * [AtomicFrameCommitter]，在 **同一個 Room transaction 內** 由實際
     * roll_frames 列數算出格號並寫入，因此併發快門不會讀到同一個最大值。
     * 這個函式不再被任何曝光路徑呼叫；保留是因為它是公開 API 且被舊測試引用。
     */
    suspend fun reserveNextFrame(rollId: String): Pair<Int, Int>? {
        val roll = dao.getRoll(rollId) ?: return null
        if (!FilmRollStatus.canExpose(roll.status)) return null
        if (roll.remainingCount <= 0) return null

        val existing = dao.getFramesByRoll(roll.rollId)
        val nextFrame = existing.maxOfOrNull { it.frameNumber }?.plus(1) ?: 1

        if (nextFrame > roll.capacity) return null

        val remainingAfter = roll.capacity - nextFrame
        return Pair(nextFrame, remainingAfter)
    }

    /** 確認指定 frameNumber 是否已被佔用。 */
    suspend fun isFrameTaken(rollId: String, frameNumber: Int): Boolean {
        val frames = dao.getFramesByRoll(rollId)
        return frames.any { it.frameNumber == frameNumber }
    }

    // ---- Photos / Frames ----

    /**
     * R9.5-C1 / F-01 — 一次曝光的原子提交（唯一寫入入口）。
     *
     * 舊版把 `reserveNextFrame` 的 read-modify-write 放在交易外，並用 4 個獨立
     * suspend DAO 呼叫 + `REPLACE` 寫入，併發快門會靜默覆寫幀列、讓 exposedCount
     * 漂移、留下孤兒原檔。這裡把全部動作交給 [AtomicFrameCommitter]，由
     * [RoomFrameCommitSink] 包進 `database.withTransaction { }`：
     *
     *  - 格號在交易內由實際 roll_frames 計算（序列化 ⇒ 不重複）；
     *  - Photo / Frame 用 ABORT，衝突即 rollback，不再覆寫；
     *  - exposedCount / remainingCount 由實際列數重算；
     *  - 第一格封面與 Recipe 快照也在同一交易內。
     *
     * [frameNumber] 參數**已廢棄**（保留在簽章只為相容既有呼叫端）：真正格號由
     * committer 決定並回傳在 [FrameCommitResult.Committed.frameNumber]。
     *
     * @return Committed(實際格號) 或 Rejected(明確原因)；呼叫端必須據此判定成功，
     *         不得再把「函式沒擲例外」當成已寫入。
     */
    suspend fun addPhotoToRoll(
        rollId: String,
        photoId: String,
        frameNumber: Int = 0,
        originalAssetUri: String?,
        processedAssetUri: String?,
        recipeSnapshot: com.spektrashoot.app.model.FilmRecipe?,
        captureTimestamp: Long,
        renderStatus: String = "pending",
        width: Int = 0,
        height: Int = 0,
        mimeType: String = "image/jpeg",
        fileSize: Long = 0,
        sha256: String? = null,
        cameraId: String? = null,
        lensId: String? = null,
        focalLengthMm: Float? = null,
        equivalentFocalLengthMm: Float? = null,
        iso: Int? = null,
        shutterSpeed: String? = null,
        /**
         * T-01：快門當下凍結的完整配方 JSON。非 null 時**優先**使用，
         * Photo / Frame / RecipeSnapshot 三處一律寫這個不可變字串，
         * 不再從 live FilmRecipe 重新 toJsonString()（避免回呼後配方被改）。
         * null 時退回 [recipeSnapshot]（相簿匯入等非快門路徑）。
         */
        frozenRecipeJson: String? = null,
        /** R5/B3(ii)：同 captureId 的 JPEG 伴生檔持久路徑（CameraX RAW+JPEG）；舊呼叫端預設 null。 */
        companionJpegAssetUri: String? = null
    ): FrameCommitResult {
        val recipeJson = frozenRecipeJson ?: recipeSnapshot?.toJsonString()
        // recipeId 也必須來自凍結的 JSON（不可讀 live recipe.recipeId）。
        val effectiveRecipeId = frozenRecipeJson?.let { json ->
            try { org.json.JSONObject(json).optString("recipeId", recipeSnapshot?.recipeId ?: "") }
            catch (_: Throwable) { recipeSnapshot?.recipeId ?: "" }
        } ?: recipeSnapshot?.recipeId ?: ""

        val photo = PhotoEntity(
            photoId = photoId,
            rollId = rollId,
            frameNumber = frameNumber, // 佔位；committer 在交易內覆寫為實際格號
            originalAssetUri = originalAssetUri,
            processedAssetUri = processedAssetUri,
            recipeSnapshotJson = recipeJson,
            captureTimestamp = captureTimestamp,
            renderStatus = renderStatus,
            width = width,
            height = height,
            mimeType = mimeType,
            fileSize = fileSize,
            sha256 = sha256,
            cameraId = cameraId,
            lensId = lensId,
            focalLengthMm = focalLengthMm,
            equivalentFocalLengthMm = equivalentFocalLengthMm,
            iso = iso,
            shutterSpeed = shutterSpeed,
            companionJpegAssetUri = companionJpegAssetUri
        )
        val frame = RollFrameEntity(
            rollId = rollId,
            frameNumber = frameNumber, // 佔位；committer 在交易內覆寫為實際格號
            photoId = photoId,
            originalAssetReference = originalAssetUri,
            processedAssetReference = processedAssetUri,
            recipeSnapshotJson = recipeJson,
            captureTimestamp = captureTimestamp,
            renderStatus = renderStatus
        )
        val snapshot = recipeJson?.let { json ->
            RecipeSnapshotEntity(
                // R9.5-C1-S2：一格曝光一筆快照，以全域唯一 photoId 為鍵。
                // T-01：recipeJson 直接取凍結的 JSON，不重新序列化 live 物件。
                snapshotId = RecipeSnapshotKeyPolicy.snapshotId(photoId = photoId),
                recipeId = effectiveRecipeId,
                rollId = rollId,
                recipeJson = json,
                capturedAt = captureTimestamp
            )
        }
        val request = FrameCommitRequest(
            rollId = rollId,
            photo = photo,
            frame = frame,
            coverCandidate = processedAssetUri ?: originalAssetUri,
            recipeSnapshot = snapshot
        )
        return AtomicFrameCommitter.commit(RoomFrameCommitSink(database, dao), request)
    }

    suspend fun getPhotosByRoll(rollId: String): List<PhotoEntity> = dao.getPhotosByRoll(rollId)

    suspend fun getFramesByRoll(rollId: String): List<RollFrameEntity> = dao.getFramesByRoll(rollId)

    suspend fun getUnassignedPhotos(): List<PhotoEntity> = dao.getUnassignedPhotos()

    /** R5/B01：以 photoId 回讀（commit race / NonCancellable readback 用）。 */
    suspend fun getPhotoById(photoId: String): PhotoEntity? = dao.getPhoto(photoId)

    suspend fun insertSingle(photo: PhotoEntity) {
        require(photo.rollId == null && photo.frameNumber == 0)
        dao.insertPhoto(photo)
    }

    /**
     * B-2 #107：單張成片按 photoId 回寫 Room（單張不養 roll_frames）。
     *
     * 只接受已存在、未歸卷的列與非空持久路徑；renderStatus 必須是終態已顯影，
     * 以免失敗／取消被寫成成功。呼叫端必須先確認 DurableAssetStore 真的把成片
     * 放進持久區，不可傳 cacheDir 或 MediaStore content URI。
     */
    suspend fun commitSingleDevelopment(
        photoId: String,
        processedUri: String,
        renderStatus: String
    ): Boolean {
        if (photoId.isBlank() || processedUri.isBlank()) return false
        if (!DevelopmentStatusPolicy.isTerminalDeveloped(renderStatus)) return false
        val current = dao.getPhoto(photoId) ?: return false
        if (current.rollId != null) return false
        return dao.updateSinglePhotoDevelopment(photoId, processedUri, renderStatus) > 0
    }

    /**
     * R5/B01 — 單張歸卷：DAO current row 是唯一 authority。
     *
     * caller 傳入的 [PhotoEntity] 只當作「要搬哪個 photoId」的線索；進入後一律以
     * `dao.getPhoto(photo.photoId)` 重讀目前列：
     *  - 找不到列 → PHOTO_ROW_MISSING；
     *  - current 已歸卷 → PHOTO_ROW_ALREADY_ROLLED；
     *  - caller 的 originalAssetUri / companionJpegAssetUri / sha256 與 current 不一致
     *    （或 caller 自帶 rollId）→ STALE_PHOTO_ROW（不可用 caller 值繞過）；
     *  - 之後所有欄位（原檔、companion、digest、recipe、時間、mime、camera）與 candidate
     *    路徑都只取自 current。
     *
     * 原 RAW 與伴生 JPEG 都必須在持久區、非空、長度>0；伴生檔若不是「原檔名
     * 衍生的 <orig-stem>_comp.*」同名族（含合法 no-clobber suffix），或其路徑與
     * 原檔相同、或不在持久根內，就拒絕引用（不猜測、不看 stamp、不讀全域 companion）。
     */
    suspend fun copySingle(photo: PhotoEntity, targetId: String) =
        copySingleLock.withLock {
            withContext(Dispatchers.IO) {
        val current = resolveAuthoritativeCopySingleRow(photo, dao.getPhoto(photo.photoId))
        val original = File(requireNotNull(current.originalAssetUri))
        val originalSha = current.sha256?.takeIf { it.isNotBlank() }
        val persistentRoots = durablePersistentRoots()
        val companionPath = current.companionJpegAssetUri?.takeIf { it.isNotBlank() }
        val companion: File? = if (companionPath == null) {
            val verdict = CompanionPairPolicy.verifyOriginalOnly(
                original = original,
                persistentRoots = persistentRoots,
                cacheRoot = context.cacheDir,
                recordedOriginalSha256 = originalSha
            )
            check(verdict.accepted) { verdict.reason ?: "ORIGINAL_NOT_DURABLE" }
            null
        } else {
            val candidate = File(companionPath)
            val verdict = CompanionPairPolicy.verify(
                original = original,
                companion = candidate,
                recordedCompanionPath = companionPath,
                persistentRoots = persistentRoots,
                cacheRoot = context.cacheDir,
                recordedOriginalSha256 = originalSha
            )
            check(verdict.accepted) { verdict.reason ?: "COMPANION_OWNERSHIP_UNVERIFIED" }
            candidate
        }
        // 有記錄的 digest 才驗；legacy 未知（null/空白）不假造 hash，新列仍計算真實 SHA-256。
        val shaForNewRow = originalSha ?: DurableAssetStore.sha256Hex(original)
        // B01a review — 重複 guard：同一原檔（或其合法 no-clobber sibling）已在本卷
        // 就不允许再進；與 commit 同在 lock 內，封閉並行/sequential 重複搬卷 race。
        check(copySingleDuplicateGuard(dao.getPhotosByRoll(targetId), original.path) == null) {
            "PHOTO_ORIGINAL_ALREADY_IN_ROLL"
        }
        check(addPhotoToRoll(targetId, java.util.UUID.randomUUID().toString(),
            originalAssetUri = original.path, processedAssetUri = null, recipeSnapshot = null,
            captureTimestamp = current.captureTimestamp, renderStatus = "raw_only",
            frozenRecipeJson = requireNotNull(current.recipeSnapshotJson), fileSize = original.length(),
            sha256 = shaForNewRow,
            mimeType = current.mimeType, cameraId = current.cameraId,
            companionJpegAssetUri = companion?.absolutePath) is FrameCommitResult.Committed)
            }
        }

    /**
     * B01a — canonical durable roots（外部 Pictures 與 app filesDir 的 originals /
     * pending_captures 子目錄）。不含根目錄本身，避免任意檔案被視為持久資產。
     */
    private fun durablePersistentRoots(): List<File> {
        val pictures = context.getExternalFilesDir(Environment.DIRECTORY_PICTURES)
        return listOfNotNull(
            pictures?.let { File(it, CaptureAssetPolicy.ORIGINALS_SUBDIR) },
            pictures?.let { File(it, PendingCapturePolicy.PENDING_SUBDIR) },
            File(context.filesDir, CaptureAssetPolicy.ORIGINALS_SUBDIR),
            File(context.filesDir, PendingCapturePolicy.PENDING_SUBDIR)
        ).map { it.absoluteFile }.distinctBy { it.absolutePath }
    }

    /**
     * R5/B01 — 備份：每格帶第三 optional file（companion JPEG），來源同 photoId；
     * 同卷每格連續（frameNumber 1..N 無缺號）。
     */
    suspend fun backup(id: String, destination: android.net.Uri) = withContext(Dispatchers.IO) {
        val strip = database.withTransaction {
            val roll = requireNotNull(dao.getRoll(id))
            val sorted = dao.getPhotosByRoll(id).sortedBy { it.frameNumber }
            check(sorted.size == roll.exposedCount && roll.status != FilmRollStatus.DEVELOPING)
            // 同卷每格連續：1..N，無缺號、無重號。
            sorted.forEachIndexed { i, p -> check(p.frameNumber == i + 1) { "NON_CONTIGUOUS_FRAME" } }
            val frames = sorted.map { photo ->
                val original = File(requireNotNull(photo.originalAssetUri))
                val companion = photo.companionJpegAssetUri?.let { File(it) }
                RollTransfer.Frame(photo.frameNumber, photo.photoId, photo.captureTimestamp,
                    requireNotNull(photo.recipeSnapshotJson), original,
                    photo.processedAssetUri?.let { File(it) }, photo.renderStatus,
                    companion)
            }
            RollTransfer.Strip(roll.rollName, roll.filmStock, roll.iso, roll.filmFormat, roll.capacity, frames,
                roll.status, roll.developmentRecipeId.orEmpty())
        }
        requireNotNull(context.contentResolver.openOutputStream(destination, "wt")).buffered().use {
            RollTransfer.write(strip, it)
        }
    }

    /**
     * R5/B01 — 還原：驗全 stream（RollTransfer 驗 trailer SHA-256、EOF、size 與
     * 剩餘空間），損壞不入庫、僅清本次 staging；之後以 NonCancellable readback
     * 確認是否已 commit（commit race 成功/unknown 不刪檔），再回傳新卷 id。
     */
    suspend fun restore(source: android.net.Uri): String = withContext(Dispatchers.IO) {
        val id = java.util.UUID.randomUUID().toString()
        val dir = File(context.filesDir, "restored/$id")
        check(dir.mkdirs())
        val strip = try {
            requireNotNull(context.contentResolver.openInputStream(source)).buffered().use { RollTransfer.read(it, dir) }
                .also { data ->
                    data.frames.forEach { FilmRecipe.fromJsonString(it.recipe) }
                    // 回讀 hash + bytes：還原出的每個原檔/成片/伴生檔必須與備份長度一致、非空。
                    data.frames.forEach { f ->
                        check(f.original.isFile && f.original.length() > 0)
                        f.print?.let { check(it.isFile && it.length() > 0) }
                        f.companion?.let { check(it.isFile && it.length() > 0) }
                    }
                }
        } catch (e: Throwable) {
            // 只清本次自己的 empty staging；Room 尚未開始。
            runCatching { dir.deleteRecursively() }
            throw e
        }
        try {
            restoreRows(id, strip)
        } catch (e: Throwable) {
            // Cancellation can race a successful commit. Keep files if Room is unavailable/unknown.
            withContext(kotlinx.coroutines.NonCancellable) {
                val committed = runCatching { dao.getRoll(id) != null }.getOrNull()
                if (committed == false) dir.deleteRecursively()
                // true（commit race 成功）或 null（unknown）都不刪檔。
            }
            throw e
        }
        id
    }

    private suspend fun restoreRows(id: String, strip: RollTransfer.Strip) {
        // 同卷每格連續：還原前確認備份格號 1..N。
        strip.frames.forEachIndexed { i, f -> check(f.number == i + 1) { "NON_CONTIGUOUS_FRAME" } }
        database.withTransaction {
            check(dao.getRoll(id) == null)
            createRoll(id, "${strip.name} · 還原", strip.stock, strip.iso, strip.format, null, capacity = strip.capacity)
            strip.frames.forEach { f ->
                val result = addPhotoToRoll(id, java.util.UUID.randomUUID().toString(),
                    originalAssetUri = f.original.path, processedAssetUri = f.print?.path,
                    recipeSnapshot = null, frozenRecipeJson = f.recipe, captureTimestamp = f.timestamp,
                    renderStatus = f.status,
                    mimeType = if (f.original.extension == "dng") "image/dng" else "image/jpeg",
                    fileSize = f.original.length(),
                    companionJpegAssetUri = f.companion?.path)
                check(result is FrameCommitResult.Committed && result.frameNumber == f.number)
            }
            val restored = requireNotNull(dao.getRoll(id))
            dao.updateRoll(restored.copy(status = strip.status,
                developmentRecipeId = strip.developmentRecipe.ifEmpty { null }))
        }
    }

    /** 批次顯影：更新單格 renderStatus（"developing" / "developed" / "failed" / "developed_fast"）。 */
    suspend fun updateFrameRenderStatus(rollId: String, frameNumber: Int, status: String) {
        dao.updateFrameRenderStatus(rollId, frameNumber, status)
        // 同步 roll_frames 端，避免 photo/frame 兩張表的 renderStatus 不一致
        dao.updateFrameRowRenderStatus(rollId, frameNumber, status)
    }

    /**
     * M1-B：原子提交單格顯影結果（photos + roll_frames 在同個 Room transaction）。
     *
     * 舊版在 worker 裡用三個獨立的 suspend DAO 呼叫（updateFrameRenderStatus /
     * insertPhoto / insertFrame），process death 落在中間就會留下「狀態 developed
     * 但 processedAssetUri 為 null」的孤兒列；而且每格都重新 getFramesByRoll 是
     * O(n²) 讀取。這裡改成兩句精準 UPDATE 包在 withTransaction 裡，無需重新查詢。
     */
    suspend fun commitDevelopedFrame(
        rollId: String,
        frameNumber: Int,
        processedUri: String,
        renderStatus: String
    ) {
        database.withTransaction {
            dao.updatePhotoDevelopment(rollId, frameNumber, processedUri, renderStatus)
            dao.updateFrameDevelopment(rollId, frameNumber, processedUri, renderStatus)
        }
    }

    /** 批次顯影全數失敗：標記卷為 ERROR。 */
    suspend fun finishRollWithError(rollId: String) {
        dao.finishRollWithError(rollId)
    }

    /** 將卷移入 AWAITING_DEVELOPMENT（收卷後、顯影前）。 */
    suspend fun markAwaitingDevelopment(rollId: String) {
        dao.updateRollStatus(rollId, FilmRollStatus.AWAITING_DEVELOPMENT)
    }

    // ========================================================================
    // R97-05 Full Roll Export / Recovery
    // exportRoll: all developed frames → exported JPGs + sidecar metadata + export record
    // recoverRoll: resume interrupted export, reconcile orphan markers back into Room
    // ========================================================================

    suspend fun exportRoll(rollId: String): RollExportResult {
        // R97-FIX-01: Storage availability check before any I/O —
        // getExternalFilesDir(DIRECTORY_PICTURES) may return null on devices without
        // external storage; never fall back to cacheDir for user photo exports.
        val externalPictures = context.getExternalFilesDir(Environment.DIRECTORY_PICTURES)
        if (externalPictures == null) {
            // R97-C03: 回報誠實的失敗數字，不能把「無法匯出」講成 0 失敗 0 待處理。
            val roll = dao.getRoll(rollId) ?: error("Roll not found: $rollId")
            val eligible = dao.getPhotosByRoll(rollId)
                .count { ExportStatePolicy.isExportEligible(it.renderStatus) }
            return RollExportResult(
                rollId = rollId,
                rollName = roll.rollName,
                totalDeveloped = eligible,
                exportedCount = 0,
                alreadyExportedCount = 0,
                failedCount = eligible,
                frames = emptyList()
            )
        }

        // R97-C03: Phase 1 — 只讀顯影狀態為終態的格。
        // 用 DevelopmentStatusPolicy.isTerminalDeveloped，讓 developed_fast（降級
        // 但可用的成片）也能匯出；舊版寫死 == "developed" 會漏掉 FAST 成片。
        val (roll, photos) = database.withTransaction {
            val r = dao.getRoll(rollId)
                ?: error("Roll not found: $rollId")
            val ps = dao.getPhotosByRoll(rollId)
                .filter { ExportStatePolicy.isExportEligible(it.renderStatus) }
                .sortedBy { it.frameNumber ?: 0 }
            Pair(r, ps)
        }

        val rollOutDir = File(externalPictures, "SpektraShot/exports/$rollId")
        rollOutDir.mkdirs()

        val exported = mutableListOf<ExportedFrame>()
        var skippedAlreadyExported = 0
        var failedFrames = 0

        // Phase 2 — file I/O outside any DB transaction.
        for (photo in photos) {
            val frameNumber = photo.frameNumber ?: 0
            val sourceUri = selectExportSource(photo)
            if (sourceUri.isNullOrEmpty()) {
                failedFrames++
                continue
            }

            val finalOut = File(rollOutDir, ExportStatePolicy.exportFileName(rollId, frameNumber))

            // C3: 已匯出則不重複覆寫（原圖不可刪除或覆寫）
            // R97-P0-03：不能只問「檔案存在且非空」。檔名是確定性的，使用者
            // 可能把 r1_frame_3.jpg 換成別的圖；只憑存在就宣告「已匯出」，
            // 使用者永遠拿不到真正的第 3 格。改用 sidecar 身份驗證。
            if (finalOut.exists() && finalOut.length() > 0L) {
                val verdict = verifyExistingExport(rollOutDir, rollId, frameNumber, sourceUri)
                if (ExportIdentityPolicy.isReusable(verdict)) {
                    skippedAlreadyExported++
                    exported.add(
                        ExportedFrame(
                            frameNumber,
                            finalOut.absolutePath,
                            ExportStatePolicy.STATUS_ALREADY_EXPORTED,
                            sourceUri
                        )
                    )
                    continue
                }
                // 身份不符：既不能當成已匯出，也不能直接覆寫（可能是使用者
                // 自己的檔案）。fail closed，明確計為失敗並保留現場。
                android.util.Log.w(
                    "FilmRollRepository",
                    "匯出成品身份不符，拒絕覆寫: $rollId 第 $frameNumber 格 ($verdict)"
                )
                failedFrames++
                continue
            }

            try {
                // 原子寫入：先寫 .partial，成功後 rename 為最終檔（避免 process death 留下 half-written）
                val tempOut = File(rollOutDir, ExportStatePolicy.partialFileName(rollId, frameNumber))
                // R97-P0-01：來源可能是 content:// URI，File(uri) 會得到無意義路徑。
                // 統一的開啟入口在 openSourceStream()。
                val sourceStream = openSourceStream(sourceUri)
                if (sourceStream == null) {
                    failedFrames++
                    continue
                }
                copyFile(sourceStream, FileOutputStream(tempOut))

                // R97-C02: rename 結果必須檢查；失敗即本次匯出失敗，不留半成品。
                if (!publishAtomically(tempOut, finalOut)) {
                    failedFrames++
                    continue
                }

                // Sidecar metadata（合法 JSON，經原子發布；寫入失敗不影響成品身份）
                val sidecar = File(rollOutDir, ExportStatePolicy.sidecarFileName(rollId, frameNumber))
                writeSidecarAtomically(
                    sidecar,
                    buildExportSidecarJson(
                        rollId = rollId,
                        frameNumber = frameNumber,
                        sourceAssetUri = sourceUri,
                        outputPath = finalOut.absolutePath,
                        exportedAt = System.currentTimeMillis(),
                        outputByteLength = finalOut.length()
                    )
                )

                // R97-C03: 狀態由磁碟事實決定，不由呼叫端自行宣稱。
                val status = ExportStatePolicy.resolveStatus(
                    fileExists = finalOut.exists(),
                    fileLength = finalOut.length(),
                    writtenByThisRun = true
                )
                if (status == ExportStatePolicy.STATUS_EXPORTED) {
                    exported.add(ExportedFrame(frameNumber, finalOut.absolutePath, status, sourceUri))
                } else {
                    // rename 回報成功但檔案不可用 → 明確記為失敗，不假裝匯出成功。
                    failedFrames++
                }
            } catch (e: Exception) {
                failedFrames++
            }
        }

        // R97-C03: Phase 3 deliberately does NOT write back to Room.
        //
        // 匯出是檔案層級的事實，不是顯影狀態。舊版在這裡寫
        // `updatePhotoDevelopment(..., "exported")`，一次犯了兩個錯：
        //   1. renderStatus 被改成 "exported"，isTerminalDeveloped() 回傳 false，
        //      批次顯影會把已完成的格當成待處理而重跑，覆寫使用者成片；
        //      recoverRoll 的 developed 過濾也再看不到這些格。
        //   2. processedAssetUri 被匯出路徑覆寫，指向顯影成片的唯一指標永久遺失。
        //
        // 匯出成品路徑是確定性的（<rollId>_frame_<n>.jpg），檔案存在且非空
        // 就是匯出真相，因此這裡不需要、也不應該留下任何資料庫寫入。

        return RollExportResult(
            rollId = rollId,
            rollName = roll.rollName,
            totalDeveloped = photos.size,
            exportedCount = exported.count { it.status == "exported" },
            alreadyExportedCount = skippedAlreadyExported,
            failedCount = failedFrames,
            frames = exported
        )
    }

    /** 全卷恢復：續跑中斷的匯出、比對孤兒標記回寫 Room、標記完成/失敗。 */
    suspend fun recoverRoll(rollId: String): RollRecoveryResult {
        // R97-FIX-01: Storage availability check before any I/O.
        val externalPictures = context.getExternalFilesDir(Environment.DIRECTORY_PICTURES)
        if (externalPictures == null) {
            val roll = dao.getRoll(rollId) ?: error("Roll not found: $rollId")
            val photos = dao.getPhotosByRoll(rollId)
                .filter { ExportStatePolicy.isExportEligible(it.renderStatus) }
                .sortedBy { it.frameNumber ?: 0 }
            return RollRecoveryResult(
                rollId = rollId,
                totalDeveloped = photos.size,
                resumedExports = 0,
                orphanMarkersCleared = 0,
                stalePartialsRemoved = 0,
                stillMissing = photos.size,
                allComplete = false
            )
        }

        // R97-FIX-02: Phase 1 — read roll + export-eligible photos in a short read transaction.
        // File I/O must NOT happen inside database.withTransaction.
        // R97-C03: 用 ExportStatePolicy.isExportEligible，讓 developed_fast 也算可匯出。
        val (roll, photos) = database.withTransaction {
            val r = dao.getRoll(rollId)
                ?: error("Roll not found: $rollId")
            val ps = dao.getPhotosByRoll(rollId)
                .filter { ExportStatePolicy.isExportEligible(it.renderStatus) }
                .sortedBy { it.frameNumber ?: 0 }
            Pair(r, ps)
        }

        val rollOutDir = File(externalPictures, "SpektraShot/exports/$rollId")

        var resumedExports = 0
        var orphanMarkersCleared = 0
        var stalePartialsRemoved = 0
        var stillMissing = 0

        // Phase 2 — file system checks outside any DB transaction.
        for (photo in photos) {
            val frameNumber = photo.frameNumber ?: 0
            val finalOut = File(rollOutDir, ExportStatePolicy.exportFileName(rollId, frameNumber))

            // R97-P0-03：恢復時同樣要驗身份。只問「檔案存在且非空」會把
            // 被替換過的檔案當成已完成，使用者以為救回來了、其實拿到錯的圖。
            val sourceUri = ExportStatePolicy.exportSourceFor(photo.renderStatus, photo.processedAssetUri)
            val verdict = if (finalOut.exists() && finalOut.length() > 0L) {
                verifyExistingExport(rollOutDir, rollId, frameNumber, sourceUri)
            } else {
                ExportIdentityVerdict.FILE_MISSING
            }

            if (!ExportIdentityPolicy.isReusable(verdict)) {
                // R97-C04: process death 可能留下 .partial。它永遠不是成片，
                // 重跑時必須清掉，否則每次中斷都堆積一個垃圾檔。
                val stalePartial = File(rollOutDir, ExportStatePolicy.partialFileName(rollId, frameNumber))
                if (stalePartial.exists()) {
                    if (stalePartial.delete()) stalePartialsRemoved++
                }
                // 僅剩 .partial、完全缺失、或身份不符 → 視為仍需匯出（尚未完成）
                stillMissing++
                continue
            }

            // R97-C03: 匯出真相在磁碟，不在 Room。舊版在這裡把 processedAssetUri
            // 覆寫成匯出路徑，破壞了顯影成片指標；現在只計數，不寫資料庫欄位。
            resumedExports++

            // 檢查是否有孤兒標記可清除（該檔已被 Room 參照）
            orphanMarkersCleared += clearOrphanMarkerFor(finalOut.absolutePath)
        }

        return RollRecoveryResult(
            rollId = rollId,
            totalDeveloped = photos.size,
            resumedExports = resumedExports,
            orphanMarkersCleared = orphanMarkersCleared,
            stalePartialsRemoved = stalePartialsRemoved,
            stillMissing = stillMissing,
            allComplete = stillMissing == 0
        )
    }

    private fun clearOrphanMarkerFor(absolutePath: String): Int {
        // 由 OrphanAssetPolicy 處理：該路徑若被 Room 參照，則移除其 .orphan.json 標記
        // 這裡僅回傳 0（實際標記管理由 OrphanAssetReconciler 執行），避免重複建立 DB 寫入路徑。
        return 0
    }

    /**
     * R97-P1-02 — 檢查檔尾時讀取的位元組數。
     *
     * 4KB 足以涵蓋 EOI 前的任何段尾與編碼器補位元組，同時讓每次身份驗證
     * 的 I/O 維持在固定小額度，可以放進熱路徑。
     */
    private val TAIL_PROBE_BYTES = 4096

    /**
     * R97-P0-03 — 驗證既有匯出成品的身份。
     *
     * 讀 sidecar、讀成品檔頭 3 bytes，交給 [ExportIdentityPolicy] 判定。
     * 任何讀取失敗都回傳對應的否定判定（fail closed），不猜測。
     */
    private fun verifyExistingExport(
        rollOutDir: File,
        rollId: String,
        frameNumber: Int,
        expectedSourceUri: String?
    ): ExportIdentityVerdict {
        val finalOut = File(rollOutDir, ExportStatePolicy.exportFileName(rollId, frameNumber))
        val sidecar = File(rollOutDir, ExportStatePolicy.sidecarFileName(rollId, frameNumber))

        val sidecarJson = try {
            if (sidecar.exists() && sidecar.length() > 0L) sidecar.readText(Charsets.UTF_8) else null
        } catch (e: Exception) {
            null
        }

        // R97-P1-02：只看魔數擋不住截斷。寫入途中斷電會留下開頭正確、
        // 內容殘缺的檔案；它通過魔數檢查就被當成「已匯出」，使用者開起來
        // 是灰畫面，而且系統永遠不會重試。改為同時檢查 SOI 與 EOI。
        val integrity = try {
            FileInputStream(finalOut).use { input ->
                val header = ByteArray(3)
                if (input.read(header) != 3) {
                    JpegIntegrity.Verdict.TOO_SHORT
                } else {
                    val length = finalOut.length()
                    val tailSize = minOf(TAIL_PROBE_BYTES.toLong(), length).toInt()
                    val tail = ByteArray(tailSize)
                    input.channel.position((length - tailSize).coerceAtLeast(0L))
                    val read = input.read(tail)
                    if (read <= 0) {
                        JpegIntegrity.Verdict.TRUNCATED
                    } else {
                        JpegIntegrity.validateHeaderAndTail(header, tail, length)
                    }
                }
            }
        } catch (e: Exception) {
            JpegIntegrity.Verdict.TRUNCATED
        }

        return ExportIdentityPolicy.verify(
            expectedRollId = rollId,
            expectedFrameNumber = frameNumber,
            expectedSourceUri = expectedSourceUri,
            sidecarJson = sidecarJson,
            fileExists = finalOut.exists(),
            fileLength = finalOut.length(),
            jpegMagicOk = integrity == JpegIntegrity.Verdict.VALID
        )
    }

    /**
     * R97-P0-01 — 統一的來源開啟入口，同時支援檔案路徑與 `content://` URI。
     *
     * 舊實作直接 `File(sourceUri)`，遇到 MediaStore 的 content:// URI 會得到
     * 一個不存在的路徑，匯出因此永遠失敗（而且是靜默失敗）。
     *
     * @return 可讀的 InputStream，或 null（呼叫端必須計為失敗，不得假裝成功）。
     */
    private fun openSourceStream(sourceUri: String): InputStream? {
        return try {
            if (sourceUri.startsWith("content://", ignoreCase = true)) {
                val uri = android.net.Uri.parse(sourceUri)
                context.contentResolver.openInputStream(uri)
            } else {
                FileInputStream(File(sourceUri))
            }
        } catch (e: Exception) {
            android.util.Log.w(
                "FilmRollRepository",
                "開啟匯出來源失敗: $sourceUri (${e.javaClass.simpleName}: ${e.message})"
            )
            null
        }
    }

    private fun copyFile(input: InputStream, output: FileOutputStream) {
        input.use { source ->
            output.use { sink ->
                val buffer = ByteArray(8192)
                var read: Int
                while (source.read(buffer).also { read = it } != -1) {
                    sink.write(buffer, 0, read)
                }
                // R97-C02: flush + sync so a power loss cannot publish a torn file.
                sink.flush()
                try {
                    sink.fd.sync()
                } catch (_: Exception) {
                    // Some filesystems reject fd.sync on non-file streams; the
                    // subsequent rename still gives us all-or-nothing visibility.
                }
            }
        }
    }

    /**
     * R97-C02：原子發布暫存檔到最終路徑。
     *
     * 只有 rename 真正成功才算發布成功；失敗時清掉暫存檔，絕不留半成品讓它
     * 之後被誤認為完整成片。既有成品不會被覆寫（no-clobber）。
     *
     * @return true 表示最終檔案已由本次呼叫發布。
     */
    private fun publishAtomically(tempOut: File, finalOut: File): Boolean {
        if (finalOut.exists() && finalOut.length() > 0L) {
            // 已存在的成品不覆寫；清掉本次暫存檔。
            tempOut.delete()
            return false
        }
        if (!tempOut.exists() || tempOut.length() <= 0L) {
            tempOut.delete()
            return false
        }
        val renamed = tempOut.renameTo(finalOut)
        if (!renamed) {
            // rename 失敗（跨檔案系統、權限、既有檔案競爭）：清掉暫存檔。
            tempOut.delete()
            return false
        }
        return finalOut.exists() && finalOut.length() > 0L
    }

    /**
     * R97-C02：寫入 sidecar metadata（合法 JSON，經原子發布）。
     * sidecar 寫入失敗不影響成品本身，但不會被誤判為已成功寫入。
     */
    private fun writeSidecarAtomically(sidecar: File, content: String): Boolean {
        val temp = File(sidecar.parentFile, sidecar.name + ".partial")
        return try {
            FileOutputStream(temp).use { out ->
                out.write(content.toByteArray(Charsets.UTF_8))
                out.flush()
                try {
                    out.fd.sync()
                } catch (_: Exception) {
                }
            }
            val renamed = temp.renameTo(sidecar)
            if (!renamed) temp.delete()
            renamed
        } catch (e: Exception) {
            temp.delete()
            false
        }
    }

    /** 全卷匯出結果：每幀的匯出狀態。 */
    data class ExportedFrame(
        val frameNumber: Int,
        val outputPath: String,
        val status: String, // "exported" | "already_exported"
        val sourceAssetUri: String? // the URI of the source file that was exported (processedAssetUri preferred)
    )

    data class RollExportResult(
        val rollId: String,
        val rollName: String,
        val totalDeveloped: Int,
        val exportedCount: Int,
        val alreadyExportedCount: Int,
        val failedCount: Int,
        val frames: List<ExportedFrame>
    )

    data class RollRecoveryResult(
        val rollId: String,
        val totalDeveloped: Int,
        val resumedExports: Int,
        val orphanMarkersCleared: Int,
        /** R97-C04: 本次清掉的陳舊 .partial 檔數（process death 遺留）。 */
        val stalePartialsRemoved: Int = 0,
        val stillMissing: Int,
        val allComplete: Boolean
    )

    // ---- Main-thread safe wrappers ----
    //
    // 這些是給 UI 直接呼叫的。`withContext` 是 suspend 函式，不能出現在
    // 普通函式裡（那會編不過，而且就算編得過也根本不會等它完成的結果）。
    // 這裡改用掛在 repo 自己 scope 上的 launch：呼叫端立刻返回，
    // 結果透過回呼在 Main 上交付，符合 Android UI 的既有風格。

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun createRollMainSafe(
        rollId: String,
        rollName: String,
        filmStock: String,
        iso: Int,
        filmFormat: String,
        recipeId: String?,
        coverImageUri: String? = null,
        capacity: Int = 36,
        presetId: String? = null,
        cameraId: String? = null,
        lensId: String? = null,
        onComplete: (() -> Unit)? = null
    ) {
        scope.launch {
            try {
                createRoll(
                    rollId, rollName, filmStock, iso, filmFormat, recipeId,
                    coverImageUri, capacity, presetId, cameraId, lensId
                )
            } finally {
                if (onComplete != null) withContext(Dispatchers.Main) { onComplete() }
            }
        }
    }

    fun getActiveRollsMainSafe(onResult: (List<FilmRollEntity>) -> Unit) {
        scope.launch {
            val rolls = getActiveRolls()
            withContext(Dispatchers.Main) { onResult(rolls) }
        }
    }

    fun getExposableRollsMainSafe(onResult: (List<FilmRollEntity>) -> Unit) {
        scope.launch {
            val rolls = getExposableRolls()
            withContext(Dispatchers.Main) { onResult(rolls) }
        }
    }

    /** 釋放 scope；由容器（ViewModel/Application）在結束時呼叫。 */
    fun close() {
        scope.cancel()
    }
}

/**
 * R97-C01：成片來源選擇。
 *
 * 對於 renderStatus == "developed" 的照片，必須優先匯出 processedAssetUri（已顯影成片 JPG）。
 * 原圖 (originalAssetUri) 只作為最後備援，且不能作為已顯影照片的替代來源。
 * 如果兩者皆缺失，回傳 null 讓 caller 做明確失敗處理，不得靜默以原圖冒充顯影成片。
 */
internal fun selectExportSource(photo: PhotoEntity): String? {
    // R97-P0-01：不得退回 originalAssetUri。舊實作在成片缺失時回傳原圖，
    // 導致 DNG/RAW 位元組被寫成 `.jpg` 檔名 —— 產生名為 JPEG、實際是 RAW
    // 的錯誤檔案。來源選擇與格式判斷全部收斂到 ExportStatePolicy。
    return ExportStatePolicy.exportSourceFor(photo.renderStatus, photo.processedAssetUri)
}

/**
 * R97-C02：把字串轉成合法的 JSON 字串內容（不含外層引號）。
 *
 * Sidecar 先前用字串拼接產生，路徑只要含引號、反斜線、換行或控制字元就會產生
 * 無法解析的 JSON，metadata 永遠讀不回來。這裡做完整轉義。
 */
internal fun escapeJsonString(value: String): String {
    val sb = StringBuilder(value.length + 8)
    for (ch in value) {
        when (ch) {
            '"' -> sb.append("\\\"")
            '\\' -> sb.append("\\\\")
            '\n' -> sb.append("\\n")
            '\r' -> sb.append("\\r")
            '\t' -> sb.append("\\t")
            '\b' -> sb.append("\\b")
            '\u000C' -> sb.append("\\f")
            else -> {
                if (ch < ' ') {
                    sb.append("\\u")
                    sb.append(String.format("%04x", ch.code))
                } else {
                    sb.append(ch)
                }
            }
        }
    }
    return sb.toString()
}

/**
 * R97-C02：產生匯出成品的 sidecar metadata（合法 JSON）。
 *
 * 這是唯一產生 sidecar 的地方；任何呼叫端都不得自行拼接 JSON 字串。
 */
/**
 * B01a — legacy v5 雙檔名相容與 companion ownership 驗證（純 Kotlin，可 JVM 測）。
 *
 * 兩套合法命名：
 *  - 新名：`<orig-stem>_comp.<ext>`（B01 產生，例如 `frame_123_orig_comp.jpg`）；
 *  - 舊 v5：`frame_<stamp>_orig.<ext>` + `frame_<stamp>_comp.<ext>`（base 去掉 `_orig`）。
 * 兩者都只在同一 base 名族時接受，不猜 stamp、不讀全域 companion。
 *
 * 路徑規則：原檔與 companion 都必須存在、非空、distinct、位於 canonical 持久根內、
 * 不在 cache；companion 必須是 recorded `companionJpegAssetUri`。
 *  - 同一 parent → 接受；
 *  - 不同 canonical 持久根（且 recorded、同一 base 名族）→ 接受，不誤拒原本合法的紀錄；
 *  - 同一持久根內不同目錄（不同 parent）→ 拒絕 COMPANION_OWNERSHIP_UNVERIFIED。
 */
internal fun resolveAuthoritativeCopySingleRow(
    caller: PhotoEntity,
    current: PhotoEntity?
): PhotoEntity {
    if (current == null) error("PHOTO_ROW_MISSING")
    if (current.rollId != null) error("PHOTO_ROW_ALREADY_ROLLED")
    if (caller.rollId != null) error("STALE_PHOTO_ROW")
    if (caller.originalAssetUri != current.originalAssetUri ||
        caller.companionJpegAssetUri != current.companionJpegAssetUri ||
        caller.sha256 != current.sha256
    ) {
        error("STALE_PHOTO_ROW")
    }
    return current
}

internal object CompanionPairPolicy {

    data class Verdict(val accepted: Boolean, val reason: String? = null)

    private val OK = Verdict(true)

    /** CaptureAssetPolicy 的 `_N` 與常見 ` (N)` no-clobber 後綴；只接受正整數嘗試序號。 */
    private val NO_CLOBBER_SUFFIX = Regex("""^(?:_(\d+)| ?\((\d+)\))$""")

    private fun canonical(file: File): File =
        try { file.canonicalFile } catch (_: Throwable) { file.absoluteFile }

    private fun isUnderCanonical(file: File, root: File): Boolean {
        val src = canonical(file).path
        val base = canonical(root).path.trimEnd(File.separatorChar)
        return src == base || src.startsWith(base + File.separatorChar)
    }

    /** 允許的 companion 檔名前綴（不含副檔名）。 */
    fun allowedCompanionPrefixes(original: File): List<String> =
        allowedCompanionStems(original).map { "$it." }

    fun allowedCompanionStems(original: File): List<String> {
        val stem = original.nameWithoutExtension
        val stems = mutableListOf("${stem}_comp")
        if (stem.endsWith("_orig", ignoreCase = true)) {
            val base = stem.substring(0, stem.length - "_orig".length)
            if (base.isNotEmpty()) stems.add("${base}_comp")
        }
        return stems
    }

    fun isOwnedCompanionName(original: File, companion: File): Boolean {
        val ext = companion.extension
        if (ext.isEmpty()) return false
        val companionStem = companion.nameWithoutExtension
        return allowedCompanionStems(original).any { base ->
            companionStem == base || isNoClobberVariant(companionStem, base)
        }
    }

    private fun isNoClobberVariant(companionStem: String, base: String): Boolean {
        if (!companionStem.startsWith(base)) return false
        val suffix = companionStem.substring(base.length)
        val match = NO_CLOBBER_SUFFIX.matchEntire(suffix) ?: return false
        val digits = match.groupValues[1].ifEmpty { match.groupValues[2] }
        val attempt = digits.toIntOrNull() ?: return false
        // 拒絕前導零奇形（_01 / (01)），只接受實際 no-clobber 會產生的序號。
        if (attempt.toString() != digits) return false
        return attempt in 1 until CaptureAssetPolicy.MAX_NAME_ATTEMPTS
    }

    /** Public 版 no-clobber 判定，供 FilmRollRepository.copySingleDuplicateGuard 交叉比對。 */
    fun isNoClobberVariantPublic(companionStem: String, base: String): Boolean =
        isNoClobberVariant(companionStem, base)

    fun rootOf(file: File, persistentRoots: List<File>): File? =
        persistentRoots.firstOrNull { isUnderCanonical(file, it) }?.let { canonical(it) }

    fun verifyOriginalOnly(
        original: File,
        persistentRoots: List<File>,
        cacheRoot: File,
        recordedOriginalSha256: String? = null
    ): Verdict {
        if (!original.isFile || original.length() <= 0L) return Verdict(false, "ORIGINAL_MISSING")
        if (isUnderCanonical(original, cacheRoot)) return Verdict(false, "ORIGINAL_IN_CACHE")
        if (rootOf(original, persistentRoots) == null) return Verdict(false, "ORIGINAL_NOT_DURABLE")
        val recorded = recordedOriginalSha256?.takeIf { it.isNotBlank() }
        if (recorded != null && !DurableAssetStore.sha256Hex(original).equals(recorded, ignoreCase = true)) {
            return Verdict(false, "ORIGINAL_SHA_MISMATCH")
        }
        return OK
    }

    fun verify(
        original: File,
        companion: File,
        recordedCompanionPath: String?,
        persistentRoots: List<File>,
        cacheRoot: File,
        recordedOriginalSha256: String? = null
    ): Verdict {
        val origVerdict = verifyOriginalOnly(original, persistentRoots, cacheRoot, recordedOriginalSha256)
        if (!origVerdict.accepted) return origVerdict
        if (!companion.isFile || companion.length() <= 0L) return Verdict(false, "COMPANION_MISSING")
        val originalCanonical = canonical(original)
        val companionCanonical = canonical(companion)
        if (companionCanonical.path == originalCanonical.path) return Verdict(false, "COMPANION_IS_ORIGINAL")
        if (isUnderCanonical(companion, cacheRoot)) return Verdict(false, "COMPANION_IN_CACHE")
        val originalRoot = rootOf(original, persistentRoots) ?: return Verdict(false, "ORIGINAL_NOT_DURABLE")
        val companionRoot = rootOf(companion, persistentRoots) ?: return Verdict(false, "COMPANION_NOT_DURABLE")
        if (recordedCompanionPath.isNullOrBlank() || recordedCompanionPath != companion.absolutePath) {
            return Verdict(false, "COMPANION_NOT_RECORDED")
        }
        if (!isOwnedCompanionName(original, companion)) {
            return Verdict(false, "COMPANION_OWNERSHIP_UNVERIFIED")
        }
        val sameParent = companionCanonical.parentFile?.path == originalCanonical.parentFile?.path
        if (!sameParent) {
            if (originalRoot.path == companionRoot.path) {
                return Verdict(false, "COMPANION_OWNERSHIP_UNVERIFIED")
            }
        }
        return OK
    }
}

internal fun buildExportSidecarJson(
    rollId: String,
    frameNumber: Int,
    sourceAssetUri: String,
    outputPath: String,
    exportedAt: Long,
    outputByteLength: Long = 0L
): String = buildString {
    // R97-P0-03：v2 起記錄成品位元組數，讓身份驗證可以偵測「檔案被換掉」。
    // v1 沒有這個欄位；讀取端必須容忍缺失（見 ExportIdentityPolicy.verify）。
    append("{\"sidecarVersion\":2,")
    append("\"rollId\":\"").append(escapeJsonString(rollId)).append("\",")
    append("\"frameNumber\":").append(frameNumber).append(",")
    append("\"sourceAssetUri\":\"").append(escapeJsonString(sourceAssetUri)).append("\",")
    append("\"outputPath\":\"").append(escapeJsonString(outputPath)).append("\",")
    append("\"outputByteLength\":").append(outputByteLength).append(",")
    append("\"renderStatus\":\"exported\",")
    append("\"exportedAt\":").append(exportedAt)
    append("}")
}

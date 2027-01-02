package com.spektrashoot.app.ui

import android.app.Application
import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.util.Log
import androidx.annotation.VisibleForTesting
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import com.spektrashoot.app.camera.CameraManager
import com.spektrashoot.app.camera.CameraState
import com.spektrashoot.app.camera.CaptureContext
import com.spektrashoot.app.camera.CaptureQueuePolicy
import com.spektrashoot.app.imaging.ExifBitmapOrientation
import com.spektrashoot.app.model.EngineType
import com.spektrashoot.app.model.FilmPreset
import com.spektrashoot.app.model.FilmPresets
import com.spektrashoot.app.model.FilmRecipe
import com.spektrashoot.app.model.FilmStock
import com.spektrashoot.app.model.FilmStockCatalogue
import com.spektrashoot.app.model.PhotoResult
import com.spektrashoot.app.model.RecipeRepository
import com.spektrashoot.app.model.StoredFilmIdStatus
import com.spektrashoot.app.library.ActiveRollPolicy
import com.spektrashoot.app.library.BatchDevelopmentCoordinator
import com.spektrashoot.app.library.BatchProgressState
import com.spektrashoot.app.library.ContactSheetConfig
import com.spektrashoot.app.library.ContactSheetRepository
import com.spektrashoot.app.library.FilmRollDatabase
import com.spektrashoot.app.library.FilmRollEntity
import com.spektrashoot.app.library.FilmRollModePolicy
import com.spektrashoot.app.library.FilmRollRepository
import com.spektrashoot.app.library.FilmRollStatus
import com.spektrashoot.app.library.FilmRollUseCase
import com.spektrashoot.app.library.FrameDarkroomPolicy
import com.spektrashoot.app.library.SinglePhotoPersistencePolicy
import com.spektrashoot.app.library.DurableAssetStore
import com.spektrashoot.app.library.DurableSaveResult
import com.spektrashoot.app.library.PhotoEntity
import com.spektrashoot.app.diagnostics.OperationTrace
import com.spektrashoot.app.perf.PerfLog
import com.spektrashoot.app.render.FilmPresetResolver
import com.spektrashoot.app.render.GalleryImportPolicy
import com.spektrashoot.app.render.GlesFilmRenderer
import com.spektrashoot.app.render.GpuPreviewStatus
import com.spektrashoot.app.render.LiveDeliveryGate
import com.spektrashoot.app.render.LiveFilmPreview
import com.spektrashoot.app.render.LiveFilmPreviewPipeline
import com.spektrashoot.app.render.LiveFrameVerdict
import com.spektrashoot.app.render.PreviewFrameKey
import com.spektrashoot.app.render.RenderCoordinator
import com.spektrashoot.app.render.SpectralEngine
import com.spektrashoot.app.render.Vc91ReadbackPolicy
import com.spektrashoot.app.ui.state.CameraSnapshotPolicy
import com.spektrashoot.app.ui.state.CameraUiState
import com.spektrashoot.app.ui.state.ControlStatus
import com.spektrashoot.app.ui.state.DarkroomUiState
import com.spektrashoot.app.ui.state.EvState
import com.spektrashoot.app.ui.state.LensState
import com.spektrashoot.app.ui.state.ManualControlState
import com.spektrashoot.app.ui.state.ManualControlTransitions
import com.spektrashoot.app.ui.state.ExportActiveStamp
import com.spektrashoot.app.ui.state.ExportCallbackPolicy
import com.spektrashoot.app.ui.state.DarkroomPreviewTracker
import com.spektrashoot.app.ui.state.ExportSnapshot
import com.spektrashoot.app.ui.state.GalleryImportOperationGate
import com.spektrashoot.app.ui.state.PendingReprocessPolicy
import com.spektrashoot.app.ui.state.PendingReprocessTicket
import com.spektrashoot.app.ui.state.PreviewIdentity
import com.spektrashoot.app.ui.state.PreviewProvenance
import com.spektrashoot.app.ui.state.SavedExportRef
import com.spektrashoot.app.ui.state.Rendition
import com.spektrashoot.app.ui.state.ShareSelectionPolicy
import com.spektrashoot.app.ui.state.ShareSnapshot
import com.spektrashoot.app.ui.state.ShareSource
import com.spektrashoot.app.ui.state.ShareSourceType
import com.spektrashoot.app.ui.state.ZoomState
import com.spektrashoot.app.ui.filmbody.PreviewEnginePolicy
import com.spektrashoot.app.ui.state.canonicalRecipeDigest
import com.spektrashoot.app.ui.state.baseRecipeDigest
import com.spektrashoot.app.finish.MediaStorePublishCore
import com.spektrashoot.app.finish.MediaStoreSink
import com.spektrashoot.app.finish.PublishResult
import java.io.DataInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.OutputStream
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext

/**
 * R8 拍攝模式：
 *   SingleShot — 原 R7 行為：拍完立即 SPECTRAL 顯影，進入暗房。
 *   FilmRoll   — R8 新行為：只寫原始檔 + Frame 中繼資料，不顯影，快速回到相機。
 */
enum class CaptureMode { SingleShot, FilmRoll }

/** 即時取景選項：FAST ColorMatrix 或原生（不做即時套片）。 */
enum class LiveViewfinderOption { FAST_MATRIX, NATIVE_ONLY }

/** 成片選項：FAST 或 FULL；FULL 是否真的執行由 RenderCoordinator 依能力/資源決定。 */
enum class OutputRenderOption { FAST, FULL }

class SpektraShotViewModel(application: Application) : AndroidViewModel(application) {

    val ioExecutor: ExecutorService = Executors.newFixedThreadPool(4)
    private val mainHandler = Handler(Looper.getMainLooper())

    // ------------------------------------------------------------------
    // C1-LIVE-PREVIEW：同一 CameraX session 的即時底片效果
    // ------------------------------------------------------------------

    /** 有界管線（最新影格優先、單一背景執行緒、最多 1 張待處理）。 */
    @Volatile
    private var livePreviewPipeline: LiveFilmPreviewPipeline? = null

    /** onCleared() 之後為 true；分析執行緒晚到的影格直接回收，不再復活管線。 */
    @Volatile
    private var livePreviewCleared = false

    /** 目前顯示中的即時底片預覽影格（FilmBodyCameraScreen 觀察）。 */
    var livePreviewBitmap: Bitmap? by mutableStateOf(null)
        private set

    /** 最新交付的影格是否真的套用了當前底片世代；只有 true 才可顯示 FAST 即時效果。 */
    var livePreviewEffectApplied: Boolean by mutableStateOf(false)
        private set

    /** 即時預覽是否真的在跑（與 CameraManager.livePreviewActive 對齊）。 */
    var livePreviewActive: Boolean by mutableStateOf(false)
        private set

    /** 最新已交付的 Applied 影格世代鍵；NativeOnly/Failed/取消後為 null。 */
    var livePreviewFrameKey: PreviewFrameKey? by mutableStateOf(null)
        private set

    /** 最近一次已接受預覽影格的實際管線耗時（ms）。 */
    var livePreviewElapsedMs: Long by mutableStateOf(0L)
        private set

    /** 最近一次已接受預覽的 fallback/未套用原因（Applied 時為 null）。 */
    var livePreviewFallbackReason: String? by mutableStateOf(null)
        private set

    /** 即時取景選項（與成片輸出選項分離）。 */
    val liveViewfinderOption: LiveViewfinderOption
        get() = if (previewEnabled) LiveViewfinderOption.FAST_MATRIX else LiveViewfinderOption.NATIVE_ONLY

    /** 成片輸出選項（實際引擎/層級見 lastRenderEngine/lastRenderTier/route）。 */
    val outputRenderOption: OutputRenderOption
        get() = if (activeEngine == EngineType.SPECTRAL) OutputRenderOption.FULL else OutputRenderOption.FAST

    fun setLiveViewfinderOption(option: LiveViewfinderOption, cameraManager: CameraManager? = null) {
        setPreviewEnabled(option == LiveViewfinderOption.FAST_MATRIX, cameraManager)
    }

    fun setOutputRenderOption(option: OutputRenderOption) {
        val target = if (option == OutputRenderOption.FULL) EngineType.SPECTRAL else EngineType.FAST
        if (target == EngineType.SPECTRAL) {
            val resolution = FilmPresetResolver.resolveCanonical(currentRecipe.filmProfileId)
            if (!resolution.supportsFull) {
                errorMessage = "底片不支援 FULL 光譜渲染：${resolution.reason ?: currentRecipe.filmProfileId}"
                return
            }
        }
        if (activeEngine == target) return
        activeEngine = target
        currentRecipe = currentRecipe.copy(engineType = target)
        if (resultPhoto != null) reprocessCurrentPhoto()
        darkroomUiState = darkroomUiState.copy(activeEngine = target)
    }

    /** DOTS-02：GPU PREVIEW（CameraX PREVIEW-only CameraEffect）狀態。 */
    var gpuPreviewStatus: GpuPreviewStatus by mutableStateOf(GpuPreviewStatus.IDLE)
        private set

    /**
     * R11 C：取景即時預覽開關的唯一真實狀態（ViewModel 持有，UI 不另存副本）。
     * 所有 refresh / rebind / 切鏡 / 換卷都依這個值決定 GPU film 是 preset 或 identity。
     */
    var previewEnabled: Boolean by mutableStateOf(true)
        private set

    /** 即時取景要求的引擎：永遠是 FAST（FULL/SPECTRAL 只屬於成片輸出選項）。 */
    val previewRequestedEngine: EngineType
        get() = EngineType.FAST

    /**
     * R11 C：由真 callback（GPU ACTIVE 或已交付的 Applied 影格）確認的預覽效果引擎。
     * null 代表目前是 identity / 原生預覽，不因 requested engine 而假稱光譜。
     */
    var previewEffectiveEngine: EngineType? by mutableStateOf(null)
        private set

    private data class LivePreviewDelivery(
        val verdict: LiveFrameVerdict,
        val key: PreviewFrameKey,
        val elapsedMs: Long
    )

    /** 有界 UI 交付：待交付最多 1 格、排程中的主執行緒 post 最多 1 個。 */
    private val liveDeliveryGate = LiveDeliveryGate<LivePreviewDelivery>()

    /**
     * 上一幀被替換的 bitmap（主執行緒獨占）：保留到下一次交付才回收。
     * 任何時刻 UI 最多持有 2 張 bitmap，不靠計時器推測 Compose 是否畫完。
     */
    private var livePreviewRetired: Bitmap? = null

    /**
     * 目前影格所屬世代鍵：底片世代（preset/強度/引擎/拍攝卷）＋相機 bind epoch
     * ＋旋轉/畫幅幾何（共用 CropSpec）。任一變更即讓在途舊影格失效。
     */
    /** 最近一次回報的相機 bind epoch（不持有 CameraManager 參考，避免跨 Activity 洩漏）。 */
    @Volatile
    private var liveBindEpoch: Long = -1L

    /** 選中配方的身份（canonical digest）；配方變更即換 generation，舊回呼不得覆蓋。 */
    @Volatile
    private var livePreviewRecipeToken: String = ""

    private fun previewKeyFor(rotationDegrees: Int, epoch: Long): PreviewFrameKey = PreviewFrameKey(
        filmGeneration = LiveFilmPreview.filmGeneration(
            // 即時預覽一律是 FAST 矩陣；toggleEngineType 只影響最終輸出，
            // 不可讓切換 SPECTRAL/FAST 使同一底片/強度的預覽影格失效。
            currentPreset, customStrength, EngineType.FAST,
            currentRoll?.rollId ?: captureMode.name,
            currentRecipe.recipeId + ":" + livePreviewRecipeToken
        ),
        bindEpoch = epoch,
        rotationDegrees = rotationDegrees,
        cropToken = LiveFilmPreview.cropToken(cameraUiState.cropSpec, rotationDegrees)
    )

    /**
     * CameraManager 的分析影格 sink：直接在分析執行緒上 submit 到有界管線。
     * 不在這裡 post 主執行緒，主執行緒阻塞時才不會累積 bitmap。
     */
    private val livePreviewSink: (Bitmap, Int, Long) -> Unit = { frame, rotation, epoch ->
        if (livePreviewCleared || gpuPreviewStatus.isGpuActive) {
            // onCleared 之後，或 GPU PREVIEW 生效中：CPU 管線不再收幀，
            // 避免與 GPU 輸出形成雙覆蓋層。
            if (!frame.isRecycled) frame.recycle()
        } else if (!previewEnabled) {
            // R11 C：即時預覽關閉（identity）時不跑 CPU 效果管線。
            if (!frame.isRecycled) frame.recycle()
        } else {
            val key = previewKeyFor(rotation, epoch)
            ensureLivePreviewPipeline().submit(frame, rotation, currentPreset, customStrength, key)
        }
    }

    @Synchronized
    private fun ensureLivePreviewPipeline(): LiveFilmPreviewPipeline {
        livePreviewPipeline?.let { return it }
        return LiveFilmPreviewPipeline(
            maxLongEdge = LiveFilmPreview.PREVIEW_MAX_LONG_EDGE,
            onFrame = { verdict, key ->
                val delivery = LivePreviewDelivery(verdict, key, livePreviewPipeline?.lastRenderMs ?: 0L)
                val replaced = liveDeliveryGate.offer(delivery)
                if (replaced != null) recycleVerdict(replaced.verdict)
                // 只有唯一一個排程中的 post：慢 UI 時中間影格在閘門被取代回收，佇列不成長。
                if (liveDeliveryGate.markScheduled()) {
                    mainHandler.post { drainLivePreviewDelivery() }
                }
            }
        ).also { livePreviewPipeline = it }
    }

    private fun recycleVerdict(verdict: LiveFrameVerdict) {
        when (verdict) {
            is LiveFrameVerdict.Applied -> if (!verdict.bitmap.isRecycled) verdict.bitmap.recycle()
            is LiveFrameVerdict.NativeOnly -> if (!verdict.bitmap.isRecycled) verdict.bitmap.recycle()
            is LiveFrameVerdict.Failed -> Unit
        }
    }

    /** 主執行緒：單一 drain 迴圈取最新交付（慢 UI 時只會看到最後一格）。 */
    private fun drainLivePreviewDelivery() {
        while (true) {
            val delivery = liveDeliveryGate.takeLatest()
            if (delivery == null) {
                liveDeliveryGate.finishDrain()
                if (!liveDeliveryGate.hasPending() || !liveDeliveryGate.markScheduled()) break
                continue
            }
            publishLivePreviewDelivery(delivery)
        }
    }

    private fun publishLivePreviewDelivery(delivery: LivePreviewDelivery) {
        val expected = previewKeyFor(delivery.key.rotationDegrees, delivery.key.bindEpoch)
        val decision = LiveFilmPreview.deliveryDecision(
            deliveredKey = delivery.key,
            expectedKey = expected,
            currentBindEpoch = liveBindEpoch,
            cleared = livePreviewCleared,
            previewEnabled = previewEnabled
        )
        if (decision != LiveFilmPreview.DeliveryDecision.ACCEPT) {
            // 取消/停用/rebind/翻底片或換配方後的舊回呼：直接丟棄，不改任何 UI 狀態。
            recycleVerdict(delivery.verdict)
            return
        }
        val elapsedMs = delivery.elapsedMs
        when (val verdict = delivery.verdict) {
            is LiveFrameVerdict.Applied -> {
                val old = livePreviewBitmap
                livePreviewBitmap = verdict.bitmap
                livePreviewEffectApplied = true
                livePreviewFrameKey = delivery.key
                livePreviewElapsedMs = elapsedMs
                livePreviewFallbackReason = null
                syncPreviewEffectiveEngine()
                retireLivePreview(old)
            }
            // NativeOnly / Failed 不可聲稱已套用效果：撤掉舊的即時覆蓋層，
            // 讓 CameraX 原生預覽（PreviewView）呈現，標籤回到原生預覽。
            is LiveFrameVerdict.NativeOnly, is LiveFrameVerdict.Failed -> {
                recycleVerdict(verdict)
                clearLivePreviewOverlay()
                livePreviewElapsedMs = elapsedMs
                livePreviewFallbackReason = when (verdict) {
                    is LiveFrameVerdict.NativeOnly -> verdict.reason
                    is LiveFrameVerdict.Failed -> verdict.reason
                    else -> null
                }
            }
        }
    }

    /** 主執行緒：舊影格先進 retired 槽，下一次交付才回收（最多持有 2 張）。 */
    private fun retireLivePreview(old: Bitmap?) {
        val previouslyRetired = livePreviewRetired
        livePreviewRetired = old
        if (previouslyRetired != null && previouslyRetired !== old && !previouslyRetired.isRecycled) {
            previouslyRetired.recycle()
        }
    }

    private fun clearLivePreviewOverlay() {
        val old = livePreviewBitmap
        livePreviewBitmap = null
        livePreviewEffectApplied = false
        livePreviewFrameKey = null
        syncPreviewEffectiveEngine()
        retireLivePreview(old)
    }

    /** R11 C：只從真實 callback 狀態（GPU ACTIVE / Applied frame）推導有效預覽引擎。 */
    private fun syncPreviewEffectiveEngine() {
        previewEffectiveEngine = PreviewEnginePolicy.effectiveEngine(
            previewEnabled = previewEnabled,
            gpuActive = gpuPreviewStatus.isGpuActive,
            liveFrameApplied = livePreviewEffectApplied,
        )
    }

    private fun applyPreviewFilmState(cameraManager: CameraManager) {
        if (previewEnabled) {
            cameraManager.setGpuPreviewFilm(currentPreset, customStrength)
        } else {
            // 關閉即時預覽：送 identity，重新綁定／切鏡／換卷也只會維持 identity。
            cameraManager.setGpuPreviewFilm(null, 0f)
        }
    }

    /**
     * R11 C：UI 唯一入口；同步更新 VM 狀態、撤除/恢復即時影格，並立即把
     * preset 或 identity 送進 CameraManager（refresh 也會依同一狀態重套）。
     */
    fun setPreviewEnabled(enabled: Boolean, cameraManager: CameraManager? = null) {
        if (previewEnabled == enabled) {
            cameraManager?.let { applyPreviewFilmState(it) }
            syncPreviewEffectiveEngine()
            return
        }
        previewEnabled = enabled
        if (!enabled) {
            invalidateLivePreviewFrames()
        } else {
            syncPreviewEffectiveEngine()
        }
        cameraManager?.let { applyPreviewFilmState(it) }
        requestCameraSnapshotRefresh()
    }

    /** 停止/rebind/切卷：立即撤掉覆蓋層並讓所有在途舊影格失效（主執行緒呼叫）。 */
    private fun invalidateLivePreviewFrames() {
        livePreviewPipeline?.invalidate(null)
        liveDeliveryGate.clear()?.let { recycleVerdict(it.verdict) }
        livePreviewFallbackReason = null
        clearLivePreviewOverlay()
    }
    val renderCoordinator = RenderCoordinator(application)
    val recipeRepository = RecipeRepository(application)

    // R8.1 / R8.2 — 底片卷與接觸印相
    //
    // 這裡刻意不用 androidx.lifecycle.viewModelScope：
    // 本專案的 lifecycle 依賴版本未帶 viewmodel-ktx 的 extension，
    // 且自持一個 scope 讓 onCleared() 能明確取消，生命週期更直觀。
    private val rollScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val filmRollDatabase = FilmRollDatabase.getInstance(application)
    val filmRollRepository = FilmRollRepository(filmRollDatabase, application)
    val filmRollUseCase = FilmRollUseCase(application, filmRollRepository)
    val contactSheetRepository = ContactSheetRepository(application, filmRollDatabase)

    // R8.2 — 批次光譜顯影（WorkManager）
    val batchDevCoordinator = BatchDevelopmentCoordinator(application)
    val batchProgress = mutableStateOf<BatchProgressState?>(null)

    init {
        refreshRolls()
    }

    // 底片風格與配方狀態
    /** R9.9-G1：stored stock/preset 無法還原時的明確原因；不可靜默換成預設卷。 */
    var storedFilmRestoreError: String? by mutableStateOf(null)
        private set
    var currentStock: FilmStock by mutableStateOf(loadLastStock())
    private var currentRecipeState: FilmRecipe by mutableStateOf(FilmRecipe.defaultFor(currentStock))
    var currentRecipe: FilmRecipe
        get() = currentRecipeState
        set(value) {
            val nextDigest = canonicalRecipeDigest(value)
            val digestChanged = canonicalRecipeDigest(currentRecipeState) != nextDigest
            val baseChanged = baseRecipeDigest(currentRecipeState) != baseRecipeDigest(value)
            // toggleEngineType 只影響最終輸出；引擎欄位不進即時預覽世代鍵。
            val nextPreviewToken = canonicalRecipeDigest(value.copy(engineType = EngineType.FAST))
            currentRecipeState = value
            if (baseChanged) {
                // B02b review2 A-B1: 非 tone 配方變更 → 舊 native base 立即失效；
                // 重新渲染完成前，tone callback 不得以新 digest 發布舊 base。
                previewProvenance.invalidateBase()
                previewIdentity = null
                previewGeneration++
            }
            if (livePreviewRecipeToken != nextPreviewToken) {
                // 配方身份進即時預覽世代鍵：舊世代在途回呼不得覆蓋新配方影格。
                livePreviewRecipeToken = nextPreviewToken
                invalidateLivePreviewFrames()
            }
            if (digestChanged) {
                // B02 rework: 光學身份變更時，任何先前的匯出 ref 與飛行中匯出
                // 都不再代表當前畫面；明確失效，完整 gate 亦會判為不符。
                invalidateSavedExport()
                detachActiveExport()
                // P0 急修：配方（底片／畫幅／機身）變更 → 重新刷新相機快照，
                // 讓 GPU 底片矩陣（setGpuPreviewFilm）與 CropSpec（syncPreviewCrop）
                // 立即跟上，不再只靠 cameraRevision。
                requestCameraSnapshotRefresh()
            }
        }
    private var activeEngineState: EngineType by mutableStateOf(
        if (SpectralEngine.isVulkanAvailable) EngineType.SPECTRAL else EngineType.FAST
    )
    var activeEngine: EngineType
        get() = activeEngineState
        set(value) {
            activeEngineState = value
            requestCameraSnapshotRefresh()
        }

    // 相容性維持 (供舊介面與本機測試使用)
    private var currentPresetState: FilmPreset by mutableStateOf(loadLastPreset())
    var currentPreset: FilmPreset
        get() = currentPresetState
        set(value) {
            val changed = currentPresetState.id != value.id ||
                !currentPresetState.matrix.contentEquals(value.matrix) ||
                currentPresetState.strength != value.strength
            currentPresetState = value
            if (changed) invalidateLivePreviewFrames()
            requestCameraSnapshotRefresh()
        }
    private var customStrengthState: Float by mutableFloatStateOf(currentPresetState.strength)
    var customStrength: Float
        get() = customStrengthState
        set(value) {
            val changed = customStrengthState != value
            customStrengthState = value
            if (changed) invalidateLivePreviewFrames()
            requestCameraSnapshotRefresh()
        }

    /**
     * P0 急修：底片／機身／畫幅／引擎變更時遞增，作為 CameraRoute 的重新刷新鍵。
     *
     * [refreshCameraUiState] 是 GPU 底片矩陣（setGpuPreviewFilm）與 CropSpec
     * （syncPreviewCrop）唯一的同步點。過去只有 cameraRevision（相機狀態機變化）
     * 會觸發它，換底片／畫幅／機身時不會重跑，GPU 預覽與實際 capture 停在舊值。
     */
    var cameraSnapshotRequest: Int by mutableIntStateOf(0)
        private set

    private fun requestCameraSnapshotRefresh() {
        cameraSnapshotRequest++
    }

    /**
     * R5 C1a1：機身型號（rf/hf/slr/mf/ccd/instant）→ 預設片幅/焦距/輸出畫幅。
     * 由 [applyBodyDefaults] 寫入 Recipe；持久化（重進相機不丢）。
     */
    var bodyVariant: String by mutableStateOf(
        prefs().getString("body_variant", "rf") ?: "rf"
    )

    // 成片與暗房 UI 狀態
    private var resultPhotoState: PhotoResult? by mutableStateOf(null)
    var resultPhoto: PhotoResult?
        get() = resultPhotoState
        set(value) {
            val previous = resultPhotoState
            resultPhotoState = value
            // R9.9-G0：換照片/離頁會讓飛行中匯出與已完成 ref 失效；背景 ioExecutor
            // 只讀 exportStateEpoch 這個 @Volatile 原始值，不讀 Compose state。
            if (previous?.id != value?.id || previous?.sourceKey != value?.sourceKey) {
                invalidateSavedExport()
            }
        }
    // R9.8-C3-04d (V13)：手動曝光／對焦狀態與待回快門 context。
    // 放在 ViewModel 而非 CameraScreen 的 remember：拍完照進 DarkroomScreen
    // 會 dispose CameraScreen，remember 重置會把手動模式丟回 AUTO。
    var manualState: ManualControlState by mutableStateOf(ManualControlTransitions.initial())
    var latestManualCapture: CaptureContext? by mutableStateOf(null)

    /**
     * A1-CAPTURE-CONTROLS: 唯一的拍攝終態權威。
     *
     * 一次快門只會產生一個 terminal，且只在 durable 結果（或明確失敗）之後
     * 發出一次。UI 不得再用 live rollMode / feedback enum 推進機械。
     */
    /**
     * A1: 明確的結果路由意圖（single 留在 finder；卷格／匯入／回看才進暗房）。
     * 取代過去黏著的舊 capture-kind 旗標：每次寫 resultPhoto 都必須同時設定，
     * 重拍／清除時一併清空，避免單拍過一次後所有回看都被擋在暗房外。
     */
    enum class ResultRoute { Finder, Darkroom }

    var resultRoute: ResultRoute? by mutableStateOf(null)

    /**
     * DOTS-14/15/16: 最近一次成功匯出到 MediaStore 的 durable content URI 與 MIME。
     * 分享優先使用這份（相簿真正持久化的那一筆），不再把預覽 bitmap 重新編碼到 cache 檔；
     * 重拍／清除時一併清空，避免舊 URI 被當成新照片分享。
     */
    var lastSavedMediaUri: Uri? by mutableStateOf(null)
        private set
    var lastSavedMediaMimeType: String? by mutableStateOf(null)
        private set

    /**
     * R06-R99 / B02 rework：匯出來源的不可變身份。與 `lastSavedMediaUri` 並存：
     * 分享只經 identity gate（photoId + sourceKey + rendition/showOriginal +
     * RENDERED canonical recipe digest）；`lastSavedMediaUri` 保留為 DOTS-14
     * 後端欄位與其他測試引用，不再作為無條件 fallback。失敗不重用舊 URI，
     * 遲到回呼不得污染 active share 或畫面。
     */
    var lastSavedExportRef: SavedExportRef? by mutableStateOf(null)
        private set

    /** 提交與分享比對共用同一個 canonical recipe digest。 */
    val currentCanonicalRecipeDigest: String
        get() = canonicalRecipeDigest(currentRecipeState)

    /** 明確讓上一筆匯出身份與 durable URI 同生同滅。 */
    private fun invalidateSavedExport() {
        exportStateEpoch++
        lastSavedExportRef = null
        lastSavedMediaUri = null
        lastSavedMediaMimeType = null
    }

    /**
     * B02 rework：照片切換／配方改動時 detach 飛行中的匯出。舊回呼仍可把它
     * 自己的 MediaStore 產物寫完，但 ExportCallbackPolicy gate 會判為 stale，
     * 不得 clear busy、logState、onDone 或改寫任何 state。
     */
    private fun detachActiveExport() {
        // 只有真的有匯出在飛行時才清 busy；否則會誤清 preview/import 的 processing。
        if (activeExportId != 0L) {
            exportStateEpoch++
            activeExportId = 0L
            isProcessing = false
        }
    }

    /**
     * 單一身份判定：分享只認本次 published SavedExportRef；
     * live showOriginal / compareOriginal / preview 皆不得影響已完成 ref。
     */
    val currentShareRef: SavedExportRef?
        get() = lastSavedExportRef?.takeIf { ref ->
            ref.uri != null &&
                ref.matchesPublishedShare(
                    photoId = resultPhoto?.id,
                    sourceKey = resultPhoto?.sourceKey,
                    currentRecipeDigest = currentCanonicalRecipeDigest,
                ) &&
                ShareSelectionPolicy.isCurrentShareRef(
                    ref = ref,
                    photoId = resultPhoto?.id,
                    sourceKey = resultPhoto?.sourceKey,
                    showOriginal = ref.rendition == Rendition.ORIGINAL,
                    currentRecipeDigest = currentCanonicalRecipeDigest,
                )
        }

    /** B02b review2: tone provenance state machine — single source of shareable preview identity. */
    private val previewProvenance = PreviewProvenance()

    /** B02b rework: mirrored shareable preview identity for snapshot freeze/revalidation. */
    @Volatile private var previewIdentity: PreviewIdentity? = null

    /** B02b rework: showOriginal 變更世代，讓 true→false→true 迴轉也能判 stale。 */
    @Volatile private var renditionGeneration: Int = 0

    /** B02b: 按鈕瞬間在 main thread 凍結分享快照，後續非同步路徑只讀 snapshot。 */
    private val shareOpSequence = java.util.concurrent.atomic.AtomicLong(0L)
    @Volatile private var exportStateEpoch: Long = 0L

    private fun shareSourceTypeOf(source: ShareSource): ShareSourceType = when (source) {
        is ShareSource.SavedExport -> ShareSourceType.SAVED_EXPORT
        ShareSource.PreviewBitmap -> ShareSourceType.PREVIEW_BITMAP
        ShareSource.OriginalFile -> ShareSourceType.ORIGINAL_FILE
        ShareSource.None -> ShareSourceType.NONE
    }

    /**
     * R9.9-G0：按鈕瞬間只凍結本次已發布 SavedExportRef（URI/MIME/rendition/
     * photoId/exportId）。exportOriginal=false（RENDERED）與 exportOriginal=true
     * （ORIGINAL）都走同一份 published ref，不再由 live showOriginal/preview 推導。
     */
    fun freezeShareSnapshot(
        photoId: String,
        sourceKey: String,
        showOriginal: Boolean = false,
        currentRecipeDigest: String,
    ): ShareSnapshot {
        val opId = shareOpSequence.incrementAndGet()
        val ref = lastSavedExportRef?.takeIf { candidate ->
            candidate.uri != null &&
                candidate.matchesPublishedShare(photoId, sourceKey, currentRecipeDigest)
        }
        val resolved: ShareSource = when {
            ref == null -> ShareSource.None
            ref.rendition == Rendition.RENDERED -> {
                // 沿用單一 resolver 對 RENDERED 再做身份確認；不提供 preview/original fallback。
                ShareSelectionPolicy.resolveShareSource(
                    ref = ref,
                    hasUri = ref.uri != null,
                    photoId = photoId,
                    sourceKey = sourceKey,
                    showOriginal = false,
                    currentRecipeDigest = currentRecipeDigest,
                    preview = null,
                    hasOriginalFile = false,
                )
            }
            else -> ShareSource.SavedExport(ref)
        }
        val published = if (resolved is ShareSource.SavedExport) resolved else ShareSource.None
        return ShareSnapshot(
            opId = opId,
            photoId = photoId,
            sourceKey = sourceKey,
            rendition = ref?.rendition ?: Rendition.RENDERED,
            recipeDigest = currentRecipeDigest,
            previewGeneration = previewGeneration,
            sourceType = shareSourceTypeOf(published),
            savedExport = (published as? ShareSource.SavedExport)?.ref,
            renditionGeneration = renditionGeneration,
        )
    }

    /** R9.9-G0: async 分享回 main 後，在 chooser 前重驗 Snapshot 仍等於同一個 published ref。 */
    fun shareSnapshotStillValid(snapshot: ShareSnapshot): Boolean {
        if (snapshot.opId != shareOpSequence.get()) return false
        if (snapshot.sourceType != ShareSourceType.SAVED_EXPORT) return false
        val frozen = snapshot.savedExport ?: return false
        val photo = resultPhoto ?: return false
        if (snapshot.photoId != photo.id || snapshot.sourceKey != photo.sourceKey) return false
        if (frozen.photoId != photo.id || frozen.sourceKey != photo.sourceKey) return false
        if (frozen.uri == null) return false
        val current = lastSavedExportRef ?: return false
        if (current.uri == null) return false
        if (!current.matchesPublishedShare(photo.id, photo.sourceKey, currentCanonicalRecipeDigest)) {
            return false
        }
        if (current.rendition == Rendition.RENDERED) {
            val resolved = ShareSelectionPolicy.resolveShareSource(
                ref = current,
                hasUri = true,
                photoId = photo.id,
                sourceKey = photo.sourceKey,
                showOriginal = false,
                currentRecipeDigest = currentCanonicalRecipeDigest,
                preview = null,
                hasOriginalFile = false,
            )
            if (resolved !is ShareSource.SavedExport) return false
        }
        return frozen.exportId == current.exportId &&
            frozen.uri == current.uri &&
            frozen.mime == current.mime &&
            frozen.rendition == current.rendition &&
            frozen.photoId == current.photoId &&
            frozen.sourceKey == current.sourceKey
    }

    /** B02b review2: 清除 preview 與其 provenance（換照片／換配方／重拍時呼叫）。 */
    private fun clearPreview() {
        previewBitmap = null
        previewIdentity = null
        basePreviewBitmap = null
        previewProvenance.clear()
        previewGeneration++
        toneGeneration++
    }

    private fun photoOriginalFile(photoId: String): File? {
        val photo = resultPhoto
        if (photo == null || photo.id != photoId) return null
        return photo.originalFile
    }

    /** A1: terminal authority 純 reducer 狀態（FilmBodyCaptureTerminalTest 直接測它）。 */
    var terminalState: com.spektrashoot.app.ui.filmbody.CaptureTerminalReducer.State
        by mutableStateOf(com.spektrashoot.app.ui.filmbody.CaptureTerminalReducer.State())

    /** pending 的凍結 context（UI 依此判斷是否有進行中拍攝）。 */
    var pendingCapture: com.spektrashoot.app.library.CaptureContextPolicy.Context? by mutableStateOf(null)

    /** A1: 最近一次待消費的 terminal（UI 消費後清空）。 */
    var captureTerminal: CaptureTerminal? by mutableStateOf(null)

    /**
     * A1: 快門登記。已有 pending 時拒絕，不重送（回 false）。只在主執行緒呼叫。
     */
    fun registerPendingCapture(
        frozen: com.spektrashoot.app.library.CaptureContextPolicy.Context
    ): Boolean {
        val (next, accepted) = com.spektrashoot.app.ui.filmbody.CaptureTerminalReducer.register(
            terminalState, frozen.photoId
        )
        if (!accepted) return false
        terminalState = next
        pendingCapture = frozen
        return true
    }

    /**
     * A1: 唯一 terminal 出口。比對 photoId，匹配才清 pending 並發出一次 terminal；
     * 否則忽略（晚到事件不得覆蓋新的拍攝）。
     */
    fun finishCapture(
        frozen: com.spektrashoot.app.library.CaptureContextPolicy.Context,
        reason: String?,
    ) {
        val (next, emitted) = com.spektrashoot.app.ui.filmbody.CaptureTerminalReducer.finish(
            terminalState, frozen.photoId, frozen.isFilmRoll, reason
        )
        if (!emitted) return
        terminalState = next
        pendingCapture = null
        captureTerminal = CaptureTerminal(
            photoId = frozen.photoId,
            isFilmRoll = frozen.isFilmRoll,
            reason = reason,
        )
    }

    /** A1: UI 消費 terminal 一次。只有 photoId 相符才回傳 true；狀態一律經 reducer。 */
    fun consumeCaptureTerminal(photoId: String): Boolean {
        val (next, consumed) =
            com.spektrashoot.app.ui.filmbody.CaptureTerminalReducer.consume(terminalState, photoId)
        if (!consumed) return false
        terminalState = next
        captureTerminal = null
        return true
    }

    /** 一次拍攝的終態（UI 只消費一次）。 */
    data class CaptureTerminal(
        val photoId: String,
        val isFilmRoll: Boolean,
        val reason: String?,
    ) {
        companion object
    }

    /**
     * 目前暗房預覽 Bitmap。slider 變動時只更新這張圖，
     * 不寫出新的 JPEG 暫存檔。
     */
    var previewBitmap: Bitmap? by mutableStateOf(null)
    /** R9.2：Post-Print Tone 狀態（不進 Native，調整時只重算顯示域）。 */
    var postPrintTone: com.spektrashoot.app.finish.PostPrintTone by mutableStateOf(
        com.spektrashoot.app.finish.PostPrintTone()
    )
    /** 尚未套色調的 SPECTRAL 成片（快取），讓亮度 slider 不必重跑 Vulkan。 */
    private var basePreviewBitmap: Bitmap? = null
    @Volatile private var toneGeneration: Int = 0
    /** B02b: preview generation 增加於每次 previewBitmap 重算，讓 ShareSnapshot 能偵測 preview 被重算（stale）。 */
    @Volatile private var previewGeneration: Int = 0
    var isProcessing: Boolean by mutableStateOf(false)
    // R9.9-B: export is persistent and owns the shared busy flag while running.
    // A slider-driven preview completion must not clear isProcessing underneath
    // an in-flight export (that would re-enable the save button mid-export).
    //
    // R06-R99-02: identity, not a boolean. `activeExportId` is the id of the
    // export currently in flight (0 = none). Admission is refused while one is
    // active, and only the completion whose id still matches may clear the
    // shared state — so a late callback from an older export cannot re-enable
    // the UI mid-export.
    @Volatile private var activeExportId: Long = 0L
    @Volatile private var activeExportOutputFile: File? = null
    private val isExporting: Boolean
        get() = activeExportId != 0L

    /** R06-R99-02: read-only view of the export guard for the UI (retake is
     *  unavailable while an export is persistent and still reporting). */
    val exportInProgress: Boolean
        get() = isExporting

    /** R9.9-B: a preview completion may clear the shared busy flag only when
     * no persistent export is in flight. */
    private fun clearPreviewBusy() {
        if (com.spektrashoot.app.ui.state.ExportBusyStatePolicy.previewCompletionClearsBusy(isExporting)) {
            isProcessing = false
        }
    }

    /** R06-R99-02: release the busy state only if this completion still owns
     * the active export operation. A stale callback is a no-op. */
    private fun clearExportBusy(completedExportId: Long) {
        if (!com.spektrashoot.app.ui.state.ExportOperationGuard.completionClearsBusy(
                completedExportId = completedExportId,
                activeExportId = activeExportId
            )
        ) {
            return
        }
        activeExportId = 0L
        isProcessing = false
    }

    /** B02 rework: 回呼薄接線 — snapshot 仍 active 且等於當前 상태才可寫入/onDone。 */
    private fun isExportSnapshotStillActive(snapshot: ExportSnapshot): Boolean =
        ExportCallbackPolicy.isStillActive(
            snapshot = snapshot,
            activeExportId = activeExportId,
            currentPhotoId = resultPhoto?.id,
            currentSourceKey = resultPhoto?.sourceKey,
            // r2 P0：匯出身份取 snapshot 凍結的 rendition，不讀暫態顯示旗標；
            // 比較手勢/顯示狀態翻轉不得讓飛行中的成片回呼失效，也不得改存原片。
            showOriginal = snapshot.rendition == Rendition.ORIGINAL,
            currentRecipeDigest = currentCanonicalRecipeDigest,
        )

    private val captureIdSequence = java.util.concurrent.atomic.AtomicLong(0L)
    // RG-R99-01: 單調匯出序號，讓每個非同步匯出請求有穩定的 outputId。
    private val exportIdSequence = java.util.concurrent.atomic.AtomicLong(0L)
    var errorMessage: String? by mutableStateOf(null)
    init {
        storedFilmRestoreError?.let { errorMessage = it }
    }
    var vulkanWarningDialog: String? by mutableStateOf(null)
    private var showOriginalState: Boolean by mutableStateOf(false)
    var showOriginal: Boolean
        get() = showOriginalState
        set(value) {
            // R9.9-G0：legacy showOriginal 只是顯示狀態（LegacyResultScreen 也可能改寫它），
            // 不得 detach 飛行中匯出、也不得 invalidate 已完成 published ref。
            if (showOriginalState != value) {
                showOriginalState = value
                renditionGeneration++
            }
        }

    /**
     * r2 P0：暗房「按住看原圖」只用這個暫態顯示旗標，不碰 showOriginal。
     * 比較手勢被取消或頁面離去時必須復位，且它永遠不影響匯出意圖/身份。
     */
    var compareOriginal: Boolean by mutableStateOf(false)
    var recentPhotoFile: File? by mutableStateOf(loadLastCapturedPhoto())
    var showSettingsDialog: Boolean by mutableStateOf(false)

    // DOTS-13：快門回饋（觸感/音效/動態）由 ViewModel 持有並持久化，設定面板與相機畫面共用同一份狀態。
    private fun feedbackPrefs() =
        getApplication<Application>().getSharedPreferences("camera_feedback", Context.MODE_PRIVATE)
    var hapticFeedbackEnabled: Boolean by mutableStateOf(feedbackPrefs().getBoolean("haptic", true))
        private set
    var soundFeedbackEnabled: Boolean by mutableStateOf(feedbackPrefs().getBoolean("sound", true))
        private set
    var motionFeedbackEnabled: Boolean by mutableStateOf(feedbackPrefs().getBoolean("motion", true))
        private set
    fun setHapticFeedback(enabled: Boolean) {
        hapticFeedbackEnabled = enabled
        feedbackPrefs().edit().putBoolean("haptic", enabled).apply()
    }
    fun setSoundFeedback(enabled: Boolean) {
        soundFeedbackEnabled = enabled
        feedbackPrefs().edit().putBoolean("sound", enabled).apply()
    }
    fun setMotionFeedback(enabled: Boolean) {
        motionFeedbackEnabled = enabled
        feedbackPrefs().edit().putBoolean("motion", enabled).apply()
    }
    var evIndex: Int by mutableIntStateOf(0)
    var currentDarkroomTab: Int by mutableIntStateOf(0) // 0: Film, 1: Print, 2: Detail

    // R9.1 / P0-03：目前暗房若正在編輯「某一卷的某一格」，記住它的來源，
    // 讓「儲存」能把成片寫回原卷；null 代表一般單張 / 新拍攝。
    private var darkroomFrameRef: FrameDarkroomPolicy.FrameRef? = null

    // R8 Film Roll Capture Mode
    var captureMode: CaptureMode by mutableStateOf(CaptureMode.SingleShot)
    var rollExposedFrames: Int by mutableIntStateOf(0)
    var rollRemainingFrames: Int by mutableIntStateOf(0)

    // R9.1 / P0-01：模式與作用中卷的持久化還原（見 restoreCaptureMode）。

    // R6/R7: 最後一次渲染追蹤
    var lastRenderTier: RenderCoordinator.RenderTier by mutableStateOf(RenderCoordinator.RenderTier.FAST)
    // 尚未實際渲染前不得以 requested engine / Vulkan probe 冒充最終渲染引擎。
    var lastRenderEngine: EngineType by mutableStateOf(EngineType.FAST)
    var lastRenderElapsedMs: Long by mutableStateOf(0L)
    var lastRenderErrorMsg: String? by mutableStateOf(null)
    var lastRenderRoute: RenderCoordinator.RenderRoute by mutableStateOf(RenderCoordinator.RenderRoute.FAST)
    /** 最後一次渲染所要求的引擎（未渲染前 null）。 */
    var lastRenderRequestedEngine: EngineType? by mutableStateOf(null)
        private set
    /** 最後一次渲染所要求的 tier（由 requested engine 推導，不冒充 actual）。 */
    var lastRenderRequestedTier: RenderCoordinator.RenderTier? by mutableStateOf(null)
        private set
    /** 最後一次渲染的實際 fallback 原因（null = 未退回）。 */
    var lastRenderFallbackReason: String? by mutableStateOf(null)
        private set
    /** 最後一次渲染的實際 FAST 套用狀態/原因與輸出尺寸規劃。 */
    var lastRenderApplyStatus: String? by mutableStateOf(null)
        private set
    var lastRenderApplyReason: String? by mutableStateOf(null)
        private set
    var lastRenderExportSizeStatus: String? by mutableStateOf(null)
        private set
    var lastRenderExportSize: String? by mutableStateOf(null)
        private set
    val lastRenderIsFallback: Boolean
        get() = lastRenderRequestedEngine != null && lastRenderEngine != lastRenderRequestedEngine

    /** 成片 callback 的實際路線：FAST tier 只能是 FAST route。 */
    private fun renderRouteFor(tier: RenderCoordinator.RenderTier): RenderCoordinator.RenderRoute =
        if (tier == RenderCoordinator.RenderTier.FAST) RenderCoordinator.RenderRoute.FAST else RenderCoordinator.RenderRoute.FULL_FILM_RENDER

    /** 以 RenderCoordinator.stats 的真實結果更新最後一次渲染狀態（不得由 requested 推測）。 */
    private fun recordRenderOutcome(
        requestedEngine: EngineType,
        usedEngine: EngineType,
        elapsedMs: Long,
        errorMsg: String?,
        tier: RenderCoordinator.RenderTier,
        route: RenderCoordinator.RenderRoute,
        stats: RenderCoordinator.RenderStats = renderCoordinator.stats,
        isExport: Boolean = false
    ) {
        lastRenderRequestedEngine = requestedEngine
        lastRenderRequestedTier = if (requestedEngine == EngineType.SPECTRAL) {
            RenderCoordinator.RenderTier.SPECTRAL_FULL
        } else {
            RenderCoordinator.RenderTier.FAST
        }
        lastRenderTier = tier
        lastRenderEngine = usedEngine
        lastRenderElapsedMs = elapsedMs
        lastRenderErrorMsg = errorMsg
        lastRenderRoute = route
        lastRenderFallbackReason = stats.lastFallbackReason
        lastRenderApplyStatus = stats.lastApplyStatus?.name
        lastRenderApplyReason = stats.lastApplyReason
        lastRenderExportSizeStatus = if (isExport) stats.lastExportSizeStatus?.name else null
        lastRenderExportSize = if (isExport) stats.lastExportSize else null
    }

    private fun recordExportOutcome(
        recipe: FilmRecipe,
        engine: EngineType,
        elapsedMs: Long,
        err: String?,
        tier: RenderCoordinator.RenderTier,
        stats: RenderCoordinator.RenderStats
    ) = recordRenderOutcome(recipe.engineType, engine, elapsedMs, err, tier, renderRouteFor(tier), stats, isExport = true)

    // R9.7 TASK 06 — Material 3 UI Runtime Integration: observable UI state
    // R97-07: 這個 state 過去從未被賦值、也沒有讀取者（死狀態）。
    // 現在由 refreshCameraUiState() 用真實 CameraManager 值填充，
    // 且 requested / confirmed / status 三件套分離，不再用要求值冒充結果。
    var cameraUiState: CameraUiState by mutableStateOf(CameraUiState())
        private set
    var darkroomUiState: DarkroomUiState by mutableStateOf(DarkroomUiState(
        currentStock = currentStock,
        availableStocks = FilmStockCatalogue.all,
        currentTab = currentDarkroomTab,
        activeEngine = activeEngine,
        lastRenderEngine = lastRenderEngine,
        lastRenderRoute = lastRenderRoute
    ))

    // Recipe persistence
    var savedRecipes: List<RecipeRepository.SavedRecipe> by mutableStateOf(emptyList())
        private set
    var recipeDialogOpen: Boolean by mutableStateOf(false)
    var recipeToast: String? by mutableStateOf(null)

    init {
        refreshRecipes()
        // R9.1：還原上次選擇的輸出比例（舊資料沒有 → stock）。
        currentRecipe = currentRecipe.copy(
            outputAspectRatio = com.spektrashoot.app.finish.AspectRatioPolicy.fromId(
                prefs().getString("output_aspect_ratio", "stock")
            ).id
        )
        // R9.1 / P0-01：重開 App 後恢復上一次的拍攝模式與作用中卷。
        // 必須查 Room 確認卷仍可拍攝，否則誠實降回 SingleShot。
        rollScope.launch {
            val rolls = try { filmRollRepository.getAllRolls() } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                errorMessage = "無法讀取拍攝目的地，請檢查儲存空間後重開"
                return@launch
            }
            rollList = rolls
            restoreCaptureMode(rolls)
            destinationReady = true
            // R9.5-C1-S2：啟動時對帳一次（純標記、不刪除）。
            withContext(Dispatchers.IO) {
                try {
                    com.spektrashoot.app.library.OrphanAssetReconciler(
                        getApplication(), filmRollRepository
                    ).reconcile()
                } catch (_: Throwable) {
                    // 對帳失敗不影響拍攝流程，也不刪任何檔案。
                }
                try {
                    // B01a：真正的 pending/precommit recovery 掃描入口（只讀、只標記、不刪檔）。
                    val recovery = filmRollUseCase.scanPendingRecovery()
                    Log.i("SpektraShotViewModel", "Pending recovery scan: ${recovery.summary()}")
                } catch (_: Throwable) {
                    // recovery 掃描失敗不影響拍攝流程，也不刪任何檔案。
                }
            }
        }
    }

    private fun prefs() = getApplication<Application>().getSharedPreferences("spektrashoot", Context.MODE_PRIVATE)

    // DOTS-12: one-time, skippable welcome (stored in the same UI prefs file).
    fun shouldShowWelcome(): Boolean =
        PermissionOnboardingPolicy.shouldShowWelcome(
            prefs().getBoolean(PermissionOnboardingPolicy.PREFS_WELCOME_SEEN, false)
        )

    fun markWelcomeSeen() {
        prefs().edit().putBoolean(PermissionOnboardingPolicy.PREFS_WELCOME_SEEN, true).apply()
    }

    private fun loadLastStock(): FilmStock {
        val raw = prefs().getString("last_stock_id", null)
        val resolved = FilmPresetResolver.resolveStoredFilmId(raw, "kodak_portra_400")
        val canonical = resolved.canonicalId
        if (resolved.status == StoredFilmIdStatus.UNAVAILABLE || canonical == null) {
            val keptId = (canonical ?: raw ?: "unknown_film").trim().ifEmpty { "unknown_film" }
            val reason = "無法還原已儲存底片（$keptId）：${resolved.reason ?: "UNAVAILABLE"}"
            storedFilmRestoreError = reason
            return FilmStockCatalogue.unavailableFilmPlaceholder(keptId, resolved.reason)
        }
        if (resolved.status == StoredFilmIdStatus.MIGRATED) {
            saveLastStock(canonical)
        }
        val stock = FilmStockCatalogue.byId(canonical)
        if (stock == null) {
            val reason = "無法還原已儲存底片（$canonical）：NO_STOCK_METADATA"
            storedFilmRestoreError = reason
            return FilmStockCatalogue.unavailableFilmPlaceholder(canonical, "NO_STOCK_METADATA")
        }
        return stock
    }

    private fun saveLastStock(id: String) {
        prefs().edit().putString("last_stock_id", id).apply()
    }

    private fun loadLastPreset(): FilmPreset {
        val raw = prefs().getString("last_preset_id", null)
        val resolved = FilmPresetResolver.resolveStoredFilmId(raw, "kodak_portra_400")
        val canonical = resolved.canonicalId
        if (resolved.status == StoredFilmIdStatus.UNAVAILABLE || canonical == null) {
            val keptId = (canonical ?: raw ?: "unknown_film").trim().ifEmpty { "unknown_film" }
            val reason = "無法還原已儲存底片預設（$keptId）：${resolved.reason ?: "UNAVAILABLE"}"
            if (storedFilmRestoreError == null) storedFilmRestoreError = reason
            return FilmPreset(
                id = keptId,
                name = "$keptId（不可用）",
                strength = 0f,
                iso = 0
            )
        }
        if (resolved.status == StoredFilmIdStatus.MIGRATED) {
            saveLastPreset(canonical)
        }
        val preset = FilmPresets.byId(canonical)
        if (preset == null) {
            if (storedFilmRestoreError == null) {
                storedFilmRestoreError = "無法還原已儲存底片預設（$canonical）：NO_PRESET_METADATA"
            }
            return FilmPreset(id = canonical, name = "$canonical（不可用）", strength = 0f, iso = 0)
        }
        return preset
    }

    private fun saveLastPreset(id: String) {
        prefs().edit().putString("last_preset_id", id).apply()
    }

    private fun loadLastCapturedPhoto(): File? {
        val path = prefs().getString("last_photo_path", null) ?: return null
        val f = File(path)
        return if (f.exists()) f else null
    }

    private fun saveLastCapturedPhoto(path: String) {
        prefs().edit().putString("last_photo_path", path).apply()
    }

    // -----------------------------------------------------------------------
    // R9.1 / P0-01 — 拍攝模式持久化與還原
    // -----------------------------------------------------------------------

    /** 把目前的模式與作用中卷 ID 寫入 SharedPreferences，重開 App 可恢復。 */
    private fun persistCaptureMode() {
        prefs().edit()
            .putString(
                FilmRollModePolicy.PREF_CAPTURE_MODE,
                if (captureMode == CaptureMode.FilmRoll) FilmRollModePolicy.MODE_ROLL
                else FilmRollModePolicy.MODE_SINGLE
            )
            .putString(FilmRollModePolicy.PREF_ACTIVE_ROLL_ID, activeRollId ?: "")
            .apply()
    }

    /**
     * 從偏好還原模式。只有當紀錄的卷在 Room 裡仍為「可拍攝且未滿」時才回到
     * Film Roll 模式；否則一律降回 SingleShot 並記錄原因，不假裝仍在底片卷模式。
     */
    private fun restoreCaptureMode(rolls: List<FilmRollEntity>) {
        val p = prefs()
        val rawMode = p.getString(FilmRollModePolicy.PREF_CAPTURE_MODE, null)
        val rawRollId = p.getString(FilmRollModePolicy.PREF_ACTIVE_ROLL_ID, null)
            ?.takeIf { it.isNotBlank() }
        val states = rolls.map {
            ActiveRollPolicy.RollState(it.rollId, it.status, it.remainingCount)
        }
        // R9.5-C1-S2：只接受 persist 的那一卷；已滿 / 不存在 / 已封存 → null，
        // 不自動挑選另一卷（避免靜默錯卷）。
        val restoredRollId = if (rawMode == FilmRollModePolicy.MODE_ROLL) {
            ActiveRollPolicy.restoreCaptureRoll(rawRollId, states)
        } else null
        if (restoredRollId != null) {
            captureMode = CaptureMode.FilmRoll
            activeRollId = restoredRollId
            openRoll(restoredRollId)
        } else {
            captureMode = CaptureMode.SingleShot
            activeRollId = null
            if (rawMode == FilmRollModePolicy.MODE_ROLL) {
                Log.i("SpektraShotViewModel", "底片卷模式無法恢復（卷已滿/不存在/已封存），誠實降回單張")
            }
        }
    }

    /** 進入指定卷的底片卷拍攝模式（建立新卷 / 繼續拍攝都走這裡）。 */
    fun enterFilmRollMode(rollId: String) {
        // R9.5-C1-S2：建立新卷 / 繼續拍攝都是「明確設為拍攝中」動作。
        selectRollForCapture(rollId)
    }

    /**
     * F-21-03：只看**拍攝卷**（activeRollId），不優先讀取瀏覽中的 currentRoll。
     * 瀏覽 B 卷不可讓已滿的 A 卷看起來還能繼續拍。
     */
    var destinationReady by mutableStateOf(false)
        private set
    private var rollRefreshEpoch = 0L

    fun hasResumableRoll(): Boolean {
        val roll = rollList.firstOrNull { it.rollId == activeRollId } ?: return false
        return FilmRollModePolicy.canResume(roll.status, roll.remainingCount)
    }

    /** F-21-03：非同步 detail 回呼的 generation 追蹤器，防止過期結果覆蓋新卷。 */
    private val detailTracker = com.spektrashoot.app.library.CaptureBrowseStatePolicy.Tracker()

    /**
     * R9.9-B：暗房預覽的 latest-wins 開關。slider 拖動與切換照片都會讓舊的非同步
     * 回呼過期；只有 token 仍為最新且 sourceKey 相符時才寫入 UI/resultPhoto。
     */
    private val darkroomPreviewTracker = com.spektrashoot.app.ui.state.DarkroomPreviewTracker()

    /**
     * R11 C：匯入 operation generation。從匯入入口建立，涵蓋所有 IO、Room 寫入與
     * 成功／失敗／預覽回呼；retake／leave／新匯入／新拍攝／開其他照片都會使它失效。
     */
    private val galleryImportGate = GalleryImportOperationGate()

    // -----------------------------------------------------------------------
    // Recipe persistence
    // -----------------------------------------------------------------------

    fun refreshRecipes() {
        savedRecipes = runCatching { recipeRepository.list() }.getOrDefault(emptyList())
    }

    fun saveCurrentRecipe(name: String? = null) {
        val finalName = (name ?: currentRecipe.recipeName).ifBlank { currentStock.displayName }
        val saved = recipeRepository.save(currentRecipe.copy(recipeName = finalName), finalName)
        currentRecipe = currentRecipe.copy(recipeId = saved.id, recipeName = saved.name)
        refreshRecipes()
        recipeToast = "已儲存配方：${saved.name}"
    }

    fun loadRecipe(recipe: FilmRecipe) {
        val stored = FilmPresetResolver.resolveStoredFilmId(recipe.filmProfileId, recipe.filmProfileId)
        if (!stored.isAvailable) {
            errorMessage = "底片不可用：${stored.reason ?: recipe.filmProfileId}"
            return
        }
        val canonicalId = stored.canonicalId ?: recipe.filmProfileId
        val resolution = FilmPresetResolver.resolveCanonical(canonicalId)
        val fallbackToFast = recipe.engineType == EngineType.SPECTRAL && !resolution.supportsFull
        val canonicalRecipe = recipe.copy(
            filmProfileId = canonicalId,
            engineType = if (fallbackToFast) EngineType.FAST else recipe.engineType
        )
        if (fallbackToFast) {
            val reason = "FAST_ONLY_FALLBACK:$canonicalId 無 native profile，SPECTRAL 不可用，已改用 FAST（${resolution.reason ?: "FAST_ONLY"}）"
            errorMessage = reason
            recipeToast = reason
        }
        invalidateSavedExport()
        detachActiveExport()
        currentRecipe = canonicalRecipe
        FilmStockCatalogue.byId(canonicalId)?.let { stock ->
            currentStock = stock
            saveLastStock(stock.id)
            darkroomUiState = darkroomUiState.copy(currentStock = stock)
        }
        activeEngine = canonicalRecipe.engineType
        // P0 STEER：GPU 即時預覽（FAST matrix + 強度）要和載入的配方同一顆底片；
        // 之前只改 recipe，currentPreset 還是上一顆 → 首幀會先顯示舊底片。
        val loadedPreset = FilmPresetResolver.resolve(canonicalId).preset
        if (loadedPreset != null) {
            currentPreset = loadedPreset
            customStrength = loadedPreset.strength
            if (canonicalRecipe.filmStrength >= 0f) {
                customStrength = canonicalRecipe.filmStrength
            }
            saveLastPreset(loadedPreset.id)
        } else {
            customStrength = canonicalRecipe.filmStrength.coerceIn(0f, 1f)
        }
        invalidateLivePreviewFrames()
        clearPreview()
        postPrintTone = com.spektrashoot.app.finish.PostPrintTone.fromJsonString(
            canonicalRecipe.postPrintToneJson
        )
        if (resultPhoto != null) {
            // 新配方可能換底片/相紙，Native 負片失效 → 由 coordinator 重新渲染
            reprocessCurrentPhoto()
        }
        recipeToast = "已套用配方：${canonicalRecipe.recipeName}"
    }

    fun renameRecipe(id: String, newName: String) {
        recipeRepository.rename(id, newName)
        if (currentRecipe.recipeId == id) {
            currentRecipe = currentRecipe.copy(recipeName = newName)
        }
        refreshRecipes()
    }

    fun duplicateRecipe(id: String) {
        recipeRepository.duplicate(id)
        refreshRecipes()
        recipeToast = "已複製配方"
    }

    fun deleteRecipe(id: String) {
        recipeRepository.delete(id)
        refreshRecipes()
        recipeToast = "已刪除配方"
    }

    fun resetRecipeToFilmDefaults() {
        val stock = currentStock
        val defaults = FilmRecipe.defaultFor(stock)
        currentRecipe = defaults.copy(
            engineType = activeEngine,
            recipeId = currentRecipe.recipeId,
            recipeName = currentRecipe.recipeName
        )
        val preset = FilmPresets.byId(stock.id) ?: FilmPreset(
            id = stock.id,
            name = stock.displayName,
            matrix = stock.fastMatrix,
            strength = 1.0f,
            iso = stock.boxIso
        )
        currentPreset = preset
        customStrength = defaults.filmStrength
        invalidateLivePreviewFrames()
        postPrintTone = com.spektrashoot.app.finish.PostPrintTone()
        if (resultPhoto != null) reprocessCurrentPhoto()
        recipeToast = "已回復底片預設"
    }

    // -----------------------------------------------------------------------
    // Camera / film stock
    // -----------------------------------------------------------------------

    fun selectFilmStock(stock: FilmStock) {
        val selection = FilmPresetResolver.planStockSelection(
            requestedId = stock.id,
            currentRecipe = currentRecipe,
            activeEngine = activeEngine,
            currentStock = currentStock
        )
        if (!selection.accepted) {
            errorMessage = "底片不可用：${selection.reason ?: stock.id}"
            return
        }
        val canonicalStock = selection.stock ?: stock
        invalidateSavedExport()
        detachActiveExport()
        currentStock = canonicalStock
        saveLastStock(canonicalStock.id)

        val preset = selection.preset ?: FilmPreset(
            id = canonicalStock.id,
            name = canonicalStock.displayName,
            matrix = canonicalStock.fastMatrix,
            strength = canonicalStock.fastStrength,
            iso = canonicalStock.boxIso
        )
        currentRecipe = currentRecipe.copy(
            filmProfileId = selection.resolution.canonicalId,
            // P0 STEER：換底片只改底片與其預設，不覆蓋已選機身片幅（獨立覆寫保留）；
            // 只有目前片幅不在合法清單時才退回底片預設（由 planStockSelection 決定）。
            filmFormat = selection.recipe.filmFormat,
            filmFormatMm = selection.recipe.filmFormatMm,
            outputAspectRatio = selection.recipe.outputAspectRatio,
            paperProfileId = selection.recipe.paperProfileId,
            engineType = selection.recipe.engineType,
            filmStrength = selection.recipe.filmStrength
        )

        currentPreset = preset
        customStrength = preset.strength
        saveLastPreset(preset.id)
        if (activeEngine != selection.recipe.engineType) {
            activeEngine = selection.recipe.engineType
        }
        if (selection.fallbackReason != null) {
            // SPECTRAL 選 FAST_ONLY 卷：不靜默降 FAST，明示實際引擎與原因。
            errorMessage = selection.fallbackReason
            recipeToast = selection.fallbackReason
        }
        invalidateLivePreviewFrames()

        if (resultPhoto != null) {
            reprocessCurrentPhoto()
        }

        // R9.7 TASK 06 — wire CameraUiState darkroom stock
        darkroomUiState = darkroomUiState.copy(
            currentStock = canonicalStock,
            activeEngine = activeEngine
        )
    }

    fun selectPreset(preset: FilmPreset) {
        val resolution = FilmPresetResolver.resolveCanonical(preset.id)
        if (!resolution.isAvailable) {
            errorMessage = "底片不可用：${resolution.reason ?: preset.id}"
            return
        }
        val canonicalPreset = resolution.preset
        if (canonicalPreset == null) {
            errorMessage = "底片不可用：NO_PRESET_METADATA:${resolution.canonicalId}"
            return
        }
        val stock = FilmStockCatalogue.byId(resolution.canonicalId)
        if (stock != null) {
            selectFilmStock(stock)
        } else {
            // 只寫入 resolver 已驗證的 canonical preset，不再接受未驗證 ID。
            invalidateSavedExport()
            detachActiveExport()
            currentPreset = canonicalPreset
            customStrength = canonicalPreset.strength
            currentRecipe = currentRecipe.copy(
                filmProfileId = resolution.canonicalId,
                filmStrength = canonicalPreset.strength
            )
            saveLastPreset(canonicalPreset.id)
            invalidateLivePreviewFrames()
            if (resultPhoto != null) reprocessCurrentPhoto()
        }
        darkroomUiState = darkroomUiState.copy(
            currentStock = currentStock,
            activeEngine = activeEngine
        )
    }

    /**
     * R5 C1a1：選機身 → 真的把片幅/片幅焦距/輸出畫幅寫進 Recipe（body defaults）。
     *
     * 直出模式可套用；已裝卷（FilmRoll + activeRollId 存在於 rollList）時拒絕，
     * 回 false（絕不改寫卷的片幅）。使用者仍可在畫幅面板覆寫比例。
     */
    fun applyBodyDefaults(variant: String): Boolean {
        val rollLoaded = captureMode == CaptureMode.FilmRoll &&
            rollList.any { it.rollId == activeRollId }
        val plan = com.spektrashoot.app.ui.filmbody.BodyDefaultsPolicy.planSelection(variant, rollLoaded)
        if (!plan.allowed) return false
        bodyVariant = plan.defaults.variant
        prefs().edit().putString("body_variant", plan.defaults.variant).apply()
        val aspectId = com.spektrashoot.app.finish.AspectRatioPolicy.fromId(plan.defaults.outputAspectId).id
        currentRecipe = currentRecipe.copy(
            filmFormat = plan.defaults.filmFormat,
            filmFormatMm = plan.defaults.filmFormatMm,
            outputAspectRatio = aspectId
        )
        prefs().edit().putString("output_aspect_ratio", aspectId).apply()
        if (resultPhoto != null) scheduleReprocess()
        return true
    }

    fun updateStrength(strength: Float) {
        val clamped = strength.coerceIn(0f, 1f)
        customStrength = clamped
        currentRecipe = currentRecipe.copy(filmStrength = clamped)
        invalidateLivePreviewFrames()
        if (resultPhoto != null) reprocessCurrentPhoto()
    }

    fun toggleEngineType() {
        if (activeEngine == EngineType.FAST) {
            val resolution = FilmPresetResolver.resolveCanonical(currentRecipe.filmProfileId)
            if (!resolution.supportsFull) {
                errorMessage = "底片不支援 FULL 光譜渲染：${resolution.reason ?: currentRecipe.filmProfileId}"
                return
            }
            if (SpectralEngine.isVulkanAvailable) {
                activeEngine = EngineType.SPECTRAL
            } else {
                val err = SpectralEngine.initError ?: "未找到支援的 Vulkan 物理設備或 Compute Queue"
                vulkanWarningDialog = "無法啟用 SPECTRAL 模式：\n$err\n\n系統已保持 FAST (ColorMatrix) 渲染，相機預覽與拍照功能完全正常。"
                return
            }
        } else {
            activeEngine = EngineType.FAST
        }
        currentRecipe = currentRecipe.copy(engineType = activeEngine)
        if (resultPhoto != null) reprocessCurrentPhoto()
        darkroomUiState = darkroomUiState.copy(activeEngine = activeEngine)
    }

    fun cancelCurrentRender() {
        renderCoordinator.cancel()
        activeExportOutputFile?.let { cleanupExportCacheFile(it) }
        activeExportOutputFile = null
        // R9.9-B: never clear the shared busy flag while a persistent export
        // is still running — the save button must stay disabled until it ends.
        if (com.spektrashoot.app.ui.state.ExportBusyStatePolicy.previewCancelClearsBusy(isExporting)) {
            isProcessing = false
        }
        errorMessage = "渲染已取消"
    }

    /** 更新配方並觸發重新渲染（80ms debounce，拖動 slider 時只渲染最後值）。 */
    /**
     * R97-07 — 用真實 [CameraManager] 值刷新 [cameraUiState]。
     *
     * UI 由此取得「要求值 / 確認值 / 狀態」三件套：PENDING 顯示「套用中…」，
     * UNSUPPORTED 顯示明確停用說明，絕不把要求值當成已達成。
     */

    fun refreshCameraUiState(cameraManager: CameraManager) {
        liveBindEpoch = cameraManager.bindEpoch
        val catalog = cameraManager.catalog
        val bound = cameraManager.boundCameraFacts
        // R9.9-A / B03：映射本身在純函式裡，這裡只負責取 CameraManager 的值。
        // 過去這個函式宣告了卻沒有任何呼叫點，cameraUiState 因此永遠停在
        // 預設值 —— 一個「看起來接好了、其實從沒被填充」的死狀態。
        // C1：即時底片預覽 sink（CameraManager 影格 → 有界管線 → 此處顯示）。
        cameraManager.onLivePreviewFrame = if (livePreviewCleared) null else livePreviewSink
        // DOTS-02 GPU PREVIEW：狀態回報 + 當前底片同步（不改綁定）。
        cameraManager.onGpuPreviewStatus = if (livePreviewCleared) null else { status ->
            gpuPreviewStatus = status
            syncPreviewEffectiveEngine()
            if (status.isGpuActive) invalidateLivePreviewFrames()
        }
        applyPreviewFilmState(cameraManager)
        // P0 STEER：配方（機身預設／載入配方／畫幅面板）改了輸出畫幅 → CameraX 的原生
        // 串流比例與 ROI 要跟著重綁；同一 id 會 early-return，不會形成迴圈。
        cameraManager.applyAspectRatio(currentRecipe.outputAspectRatio)
        val wasLivePreviewActive = livePreviewActive
        livePreviewActive = cameraManager.livePreviewActive
        // 停止/rebind：撤掉舊覆蓋層與在途影格，不殘留上一台鏡頭的畫面。
        if (wasLivePreviewActive && !livePreviewActive) invalidateLivePreviewFrames()
        // C1：共用 CropSpec —— 預覽 viewport 與輸出裁切用同一份計算。
        // 尚未收到分析影格前用 0x0（輸出端仍以實際來源尺寸計算）。
        // P0 STEER：一次讀出同一份幾何快照；只有屬於當前 bind epoch 的確認幾何才算數，
        // 不把分開讀到的寬高（可能一新一舊）拼成 CropSpec。
        val geometry = cameraManager.currentPreviewGeometry()
        val geometryCurrent = geometry.epoch == cameraManager.bindEpoch
        val frameW = if (geometryCurrent) geometry.width else 0
        val frameH = if (geometryCurrent) geometry.height else 0
        val previewMirrored = cameraManager.currentLensFacing ==
            android.hardware.camera2.CameraCharacteristics.LENS_FACING_FRONT
        val cropSpec = if (frameW > 0 && frameH > 0) {
            com.spektrashoot.app.finish.OutputComposition.cropSpecFor(currentRecipe, frameW, frameH)
        } else {
            com.spektrashoot.app.finish.CropSpec.calculate(
                0, 0,
                com.spektrashoot.app.finish.AspectRatioPolicy.fromId(currentRecipe.outputAspectRatio)
            )
        }.copy(isMirrored = previewMirrored)
        // A02: preview ViewPort + GPU matrix consume the same CropSpec as export.
        val filmFormatPreset = com.spektrashoot.app.finish.OutputComposition.presetForRecipe(currentRecipe)
        val filmAspectW = if (filmFormatPreset == com.spektrashoot.app.finish.OutputComposition.FilmFormatPreset.STOCK) 0f else filmFormatPreset.aspectW
        val filmAspectH = if (filmFormatPreset == com.spektrashoot.app.finish.OutputComposition.FilmFormatPreset.STOCK) 0f else filmFormatPreset.aspectH
        cameraManager.syncPreviewCrop(cropSpec, filmAspectW, filmAspectH)
        val evReadback = cameraManager.currentEvUiState()
        val refreshedCameraUi = CameraSnapshotPolicy.refresh(
            previous = cameraUiState,
            zoom = cameraManager.currentZoomState(),
            exposure = evReadback,
            lens = com.spektrashoot.app.ui.state.LensState(
                requestedCameraId = bound.requestedCameraId,
                // F-06：確認鏡頭只認「實際回讀的 boundCameraId」，不是要求值。
                confirmedCameraId = bound.boundCameraId,
                availableLenses = catalog?.lenses.orEmpty().filter {
                    it.lensFacing == cameraManager.currentLensFacing && it.cameraId in cameraManager.exposedIds
                },
                isBackFacing = cameraManager.currentLensFacing ==
                    android.hardware.camera2.CameraCharacteristics.LENS_FACING_BACK,
                mainEquivalentMm = catalog?.mainBackLens?.equivalentFocalLengthMm,
                // B03：catalog 是 plain var，這兩個是它畫面真正需要的投影。
                catalogReady = catalog != null,
                mainBackLensLabel = catalog?.mainBackLens?.shortLabel()
            ),
            qualityDecision = cameraManager.qualityDecision,
            focusStatus = cameraManager.focusStatus,
            cameraState = cameraManager.currentState,
            flashMode = cameraManager.currentFlashMode,
            captureFeedback = cameraManager.captureFeedback,
            selectedAspectRatio = com.spektrashoot.app.finish.AspectRatioPolicy.fromId(
                currentRecipe.outputAspectRatio
            ),
            activePreset = currentPreset,
            captureMode = captureMode,
            currentRoll = currentRoll,
            cropSpec = cropSpec,
            livePreviewActive = cameraManager.livePreviewActive,
            previewDegradedReason = cameraManager.previewDegradedReason,
            controlNote = cameraManager.controlNote,
            previewStage = cameraManager.previewStage.name,
            previewEvidence = cameraManager.previewEvidence(),
            bindError = cameraManager.lastBindError
        )
        // A 路 vc91 欄位：有提供就照實際 readback 映射；未提供時保持安全預設
        // （confirmedMode=-1、status=IDLE、reason=null），requested 不得冒充已確認。
        val finderReady = cameraManager.canCapture
        val flashMapping = Vc91ReadbackPolicy.mapFlash(
            requestedMode = cameraManager.flashRequestedMode,
            currentFlashMode = cameraManager.currentFlashMode,
            confirmedMode = cameraManager.flashConfirmedMode,
            rawStatus = cameraManager.flashStatus,
            reason = cameraManager.flashFailureReason,
            finderReady = finderReady,
            bindEpoch = cameraManager.bindEpoch
        )
        val requestedFlash = flashMapping.requestedMode
        val confirmedFlash = flashMapping.confirmedMode
        val flashStatus = flashMapping.status
        val exifShotReason = cameraManager.flashLastShotMismatch?.let { "拍攝回讀：$it" }
        val flashReason = listOfNotNull(flashMapping.reason, exifShotReason)
            .distinct()
            .joinToString(" · ")
            .ifBlank { null }
        val previewRequestedStage = Vc91ReadbackPolicy.previewRequestedStage(
            cameraManager.previewRequestedStage.name,
            cameraUiState.previewRequestedStage
        )
        val previewCandidate = cameraManager.boundCandidateKind?.name
        val firstAppliedFrame = cameraManager.firstAppliedFrameSource?.let {
            "$it@${cameraManager.firstAppliedFrameEpoch}"
        }
        val exposureWithReason = if (refreshedCameraUi.exposure.reason == null && evReadback.reason != null) {
            refreshedCameraUi.exposure.copy(reason = evReadback.reason)
        } else {
            refreshedCameraUi.exposure
        }
        cameraUiState = refreshedCameraUi.copy(
            finder = com.spektrashoot.app.ui.state.FinderReadback(
                epoch = cameraManager.bindEpoch, ready = cameraManager.canCapture,
                facts = bound, logical = cameraManager.activeLens?.isLogicalCamera,
                physical = cameraManager.activePhysicalId, cameraX = cameraManager.exposedIds,
                camera2 = catalog?.lenses.orEmpty().joinToString { it.cameraId + it.physicalCameraIds },
                still = cameraManager.lastStill, hold = cameraManager.holdingMeter,
                flash = cameraManager.hasFlash, torch = cameraManager.isTorchOn,
                torchRequested = cameraManager.torchReadback.requestedOn,
                torchStatus = cameraManager.torchStatus,
                torchReason = cameraManager.torchReadback.reason,
                locked = cameraManager.aeLocked, lockSupported = cameraManager.supportsAeLock,
                daylight = cameraManager.daylight, daylightSupported = cameraManager.supportsDaylight,
                flashRequestedMode = requestedFlash,
                flashConfirmedMode = confirmedFlash,
                flashStatus = flashStatus,
                flashReason = flashReason,
                note = cameraManager.controlNote
            ),
            exposure = exposureWithReason,
            previewRequestedStage = previewRequestedStage,
            previewCandidate = previewCandidate,
            previewFirstAppliedFrame = firstAppliedFrame,
            previewBindAttempts = cameraManager.lastBindAttemptSummary,
            manualExposureActive = cameraManager.manualExposureActive ||
                cameraManager.previewManualPlan.applyExposure ||
                cameraManager.manualExposureAeOffActive
        )
        // B03：預覽手動計畫也是 plain var，畫面的手動面板要跟著刷新，
        // 否則改完 ISO／快門後那行「預覽會怎麼呈現」停在舊值。
        // C2：把 CameraManager 從預覽 TotalCaptureResult 讀回的手動曝光確認狀態
        // 同步到面板（CONFIRMED / FAILED / UNSUPPORTED 分開，不把 requested 當確認）。
        val exposureReadback = cameraManager.manualExposureReadback
        val requestedExposure = manualState.exposure
        val syncedExposure = com.spektrashoot.app.ui.state.ManualExposureSyncPolicy.sync(
            current = requestedExposure,
            readback = exposureReadback
        )
        manualState = manualState.copy(
            previewPlan = cameraManager.previewManualPlan,
            exposure = syncedExposure
        )
    }

    /** R9.1：切換輸出畫幅比例；寫入配方（含 Snapshot）並持久化偏好。 */
    fun setOutputAspectRatio(id: String) {
        val option = com.spektrashoot.app.finish.AspectRatioPolicy.fromId(id)
        currentRecipe = currentRecipe.copy(outputAspectRatio = option.id)
        prefs().edit().putString("output_aspect_ratio", option.id).apply()
        resultPhoto?.let { scheduleReprocess() }
    }

    fun updateRecipe(recipe: FilmRecipe) {
        val canonicalId = FilmPresetResolver.canonicalRecipeFilmId(recipe.filmProfileId)
        val resolution = FilmPresetResolver.resolveCanonical(canonicalId)
        if (!resolution.isAvailable) {
            errorMessage = "底片不可用：${resolution.reason ?: canonicalId}"
            return
        }
        val fallbackToFast = recipe.engineType == EngineType.SPECTRAL && !resolution.supportsFull
        val constrainedRecipe = recipe.copy(
            filmProfileId = resolution.canonicalId,
            engineType = if (fallbackToFast) EngineType.FAST else recipe.engineType
        )
        if (fallbackToFast) {
            val reason = "FAST_ONLY_FALLBACK:${resolution.canonicalId} 無 native profile，SPECTRAL 不可用，已改用 FAST（${resolution.reason ?: "FAST_ONLY"}）"
            errorMessage = reason
            recipeToast = reason
        }
        invalidateSavedExport()
        detachActiveExport()
        val stock = resolution.stock
        if (stock != null) {
            currentStock = stock
            saveLastStock(stock.id)
            darkroomUiState = darkroomUiState.copy(currentStock = stock)
        }
        val resolvedPreset = resolution.preset
        if (resolvedPreset != null) {
            currentPreset = resolvedPreset
            saveLastPreset(resolvedPreset.id)
        }
        customStrength = constrainedRecipe.filmStrength.coerceIn(0f, 1f)
        if (activeEngine != constrainedRecipe.engineType &&
            (constrainedRecipe.engineType == EngineType.FAST || SpectralEngine.isVulkanAvailable)
        ) {
            activeEngine = constrainedRecipe.engineType
            darkroomUiState = darkroomUiState.copy(activeEngine = activeEngine)
        }
        currentRecipe = constrainedRecipe
        if (resultPhoto != null) {
            scheduleReprocess()
        }
    }

    /**
     * R9.2：更新 Post-Print Tone。
     *
     * 關鍵：不呼叫 reprocessCurrentPhoto()，只把色調套用到快取的
     * [basePreviewBitmap]，因此拖動亮度 slider 不會重新跑 SPECTRAL/Vulkan。
     * 色調設定同步寫入 currentRecipe（Recipe 存檔與 Frame Snapshot 都會帶著它）。
     * 以 toneGeneration 合併過時請求：快速拖動時只保留最後一次的結果。
     */
    fun updatePostPrintTone(tone: com.spektrashoot.app.finish.PostPrintTone) {
        invalidateSavedExport()
        detachActiveExport()
        // B02b review2: tone 編輯立即撤銷舊 shareable；計算完成前不得分享 base 或舊 tone。
        previewProvenance.revokeShareable()
        previewIdentity = null
        postPrintTone = tone
        currentRecipe = currentRecipe.copy(postPrintToneJson = tone.toJsonString())
        applyToneToPreview()
    }

    /** Native 預覽到達時更新「未調色」基準，記錄 base provenance 後非同步套色調。 */
    private fun setNativePreview(
        bmp: Bitmap?,
        photoId: String? = resultPhoto?.id,
        sourceKey: String? = resultPhoto?.sourceKey,
        baseDigest: String? = baseRecipeDigest(currentRecipeState),
    ) {
        basePreviewBitmap = bmp
        toneGeneration++
        if (bmp != null) {
            previewProvenance.onBase(photoId, sourceKey, baseDigest, toneGeneration)
            previewIdentity = previewProvenance.shareable
            previewBitmap = bmp
            previewGeneration++
            applyToneToPreview()
        } else {
            previewProvenance.onBase(null, null, null, toneGeneration)
            previewIdentity = null
            previewBitmap = null
            previewGeneration++
        }
    }

    private fun applyToneToPreview() {
        val gen = ++toneGeneration
        val base = basePreviewBitmap
        val targetFullDigest = currentCanonicalRecipeDigest
        val targetBaseDigest = baseRecipeDigest(currentRecipeState)
        val tone = postPrintTone
        previewProvenance.onToneRequested(gen, targetFullDigest, targetBaseDigest, tone)
        // B02b review2: 計算期間 shareable 必須為 null，freeze 不得落到 base。
        previewIdentity = previewProvenance.shareable
        if (base == null) {
            previewProvenance.onToneFailure(gen)
            previewGeneration++
            return
        }
        val baseIdentity = previewProvenance.base
        if (baseIdentity == null || baseIdentity.baseRecipeDigest != targetBaseDigest) {
            // B02b review2 A-B1: 沒有與當前配方相符的 native base provenance
            // （例如非 tone 配方已變更、reprocess 尚未完成）→ 不得把舊 base 套 tone 後發布。
            previewProvenance.onToneFailure(gen)
            previewGeneration++
            return
        }
        ioExecutor.execute {
            val toned = try {
                com.spektrashoot.app.finish.PostPrintToneRenderer.apply(base, tone)
            } catch (e: Throwable) {
                Log.w("SpektraShotVM", "Post-Print Tone 套用失敗: ${e.message}")
                null
            }
            if (gen != toneGeneration) return@execute
            mainHandler.post {
                if (gen != toneGeneration) return@post
                val stillTarget = currentCanonicalRecipeDigest == targetFullDigest
                if (toned != null && stillTarget &&
                    previewProvenance.onToneSuccess(gen, baseIdentity, targetFullDigest)
                ) {
                    previewBitmap = toned
                    previewIdentity = previewProvenance.shareable
                    previewGeneration++
                } else {
                    previewProvenance.onToneFailure(gen)
                    previewIdentity = null
                    previewGeneration++
                }
            }
        }
    }

    private var pendingReprocess: Runnable? = null

    private fun scheduleReprocess() {
        pendingReprocess?.let { mainHandler.removeCallbacks(it) }
        val runnable = Runnable {
            pendingReprocess = null
            reprocessCurrentPhoto()
        }
        pendingReprocess = runnable
        mainHandler.postDelayed(runnable, PendingReprocessPolicy.DEBOUNCE_MS)
    }

    /**
     * R9.9-G0：匯出三路（成片成功/失敗、原片）結束後，只對提交時被取消的
     * debounce reprocess 補排一次；換圖/離頁/取消/配方或 preview 已更新皆丟棄。
     */
    private fun rescheduleDeferredReprocess(
        ticket: PendingReprocessTicket,
        hadPendingAtSubmit: Boolean,
    ) {
        if (!hadPendingAtSubmit) return
        val should = PendingReprocessPolicy.shouldReschedule(
            hadPendingAtSubmit = true,
            ticket = ticket,
            currentPhotoId = resultPhoto?.id,
            currentRecipeDigest = currentCanonicalRecipeDigest,
            currentPreviewGeneration = previewGeneration,
            alreadyScheduled = pendingReprocess != null,
            cancelled = false,
        )
        if (!should) return
        scheduleReprocess()
    }

    /** 成功/失敗/取消都清掉 cacheDir/exports/export_<id>.jpg（空目錄一併移除）。 */
    private fun cleanupExportCacheFile(file: File) {
        runCatching { if (file.exists()) file.delete() }
        runCatching {
            val parent = file.parentFile
            if (parent != null && parent.name == "exports" && parent.list()?.isEmpty() == true) {
                parent.delete()
            }
        }
    }

    // -----------------------------------------------------------------------
    // Capture / import
    // -----------------------------------------------------------------------

    /**
     * B-04：在 **shutter onClick 當下**（CameraX 尚未回呼前）凍結不可變
     * Capture Context。之後的 onSuccess / 儲存路徑都只能用這一份 context，
     * 不得再讀 live `captureMode` / `activeRollId` / `currentRecipe`。
     *
     * @return 凍結的 context；由 MainActivity 原封不動傳給 onSuccess 回呼。
     */
    fun beginShutterCapture(cameraManager: CameraManager): com.spektrashoot.app.library.CaptureContextPolicy.Context {
        val photoId = CaptureQueuePolicy.photoId(
            "capture", System.currentTimeMillis(), captureIdSequence.incrementAndGet()
        )
        // D1: opt-in trace mark (no-op unless PerfLog enabled) for shutter→durable timing.
        PerfLog.mark("shutter_admit", photoId)
        // T-01：在 shutter onClick 當下序列化**完整配方**為不可變 JSON 字串。
        // 之後 UI 改 currentRecipe / 色調參數 / 曲線控制點都不會影響這張曝光。
        val recipeSnapshotJson = currentRecipe.toJsonString()
        return com.spektrashoot.app.library.CaptureContextPolicy.freeze(
            mode = if (captureMode == CaptureMode.FilmRoll)
                com.spektrashoot.app.library.CaptureContextPolicy.Mode.FILM_ROLL
            else com.spektrashoot.app.library.CaptureContextPolicy.Mode.SINGLE_SHOT,
            rollId = activeRollId.takeIf { captureMode == CaptureMode.FilmRoll }, // 單拍不佔卷
            photoId = photoId,
            recipeSignature = currentRecipe.recipeId,
            recipeSnapshotJson = recipeSnapshotJson,
            cameraId = cameraManager.boundCameraFacts.boundCameraId.takeUnless {
                cameraManager.qualityDecision?.requiresDngPath == true
            },
            lensId = null, // Preview readback cannot certify the lens used by a still.
            capturedAtMs = System.currentTimeMillis()
        )
    }

    /**
     * B-04：CameraX onSuccess 進入點。**歸屬完全由 [frozen] 決定**，
     * 不再在這裡讀 captureMode / activeRollId。
     */
    fun processCapturedFile(
        rawFile: File,
        context: Context,
        cameraManager: CameraManager,
        frozen: com.spektrashoot.app.library.CaptureContextPolicy.Context
    ) {
        // R9.1 / P0-03：進入新的拍攝流程時清除「卷內格編輯」標記，
        // 避免上一格的存回目標被帶到新照片上。
        darkroomFrameRef = null
        // R11 C：新拍攝使飛行中的相簿匯入失效，晚回呼不得覆蓋新拍攝。
        galleryImportGate.invalidateAndClear(darkroomPreviewTracker)
        // R5/B3(ii)：一次性取回與本次 RAW 配對的 CameraX RAW+JPEG 伴生檔（路徑不符＝null），
        // 再交給單張／整卷持久化流程；late 或他次擷取的伴生檔不會混入。
        val companionJpeg = cameraManager.consumeRawJpegCompanion(rawFile)
        // B-04：用凍結的 mode 判斷，不用 live captureMode。
        // 按快門 FilmRoll → 切 SingleShot → onSuccess 仍走 FilmRoll（不得錯走）。
        if (frozen.isFilmRoll) {
            captureWithFilmRollMode(rawFile, context, cameraManager, frozen, companionJpeg)
            return
        }

        isProcessing = true
        rollScope.launch {
            // R5/B01：單張與整卷共用同一資料契約（原 RAW + 可選原生 JPEG 伴生檔，
            // 都在第一道閘門前持久化 + precommit journal；失敗/取消保留兩檔）。
            val outcome = try {
                filmRollUseCase.saveSingleWithOutcome(
                    source = rawFile,
                    id = frozen.photoId,
                    recipe = frozen.recipeSnapshotJson,
                    at = frozen.capturedAtMs,
                    camera = frozen.cameraId,
                    companionFile = companionJpeg,
                    captureContext = frozen
                )
            } catch (e: Throwable) {
                // saveSingleWithOutcome 自己已在失敗/取消時保留兩檔與 pending metadata；
                // 這裡只把例外（含 CancellationException）如實反映，不假造成功。
                if (e is kotlinx.coroutines.CancellationException) {
                    withContext(Dispatchers.Main) { finishCapture(frozen, "SINGLE_INSERT_CANCELLED") }
                    throw e
                }
                cameraManager.notifyCaptureFailed()
                isProcessing = false
                errorMessage = "單張未入庫，請保留原檔並檢查空間"
                PerfLog.mark("shutter_durable_failed", "SINGLE_INSERT_FAILED ${rawFile.name}")
                finishCapture(frozen, "SINGLE_INSERT_FAILED")
                return@launch
            }
            val saved = outcome.photo
            if (saved == null || outcome.failureReason != null) {
                cameraManager.notifyCaptureFailed()
                isProcessing = false
                errorMessage = "單張未入庫，請保留原檔並檢查空間"
                PerfLog.mark("shutter_durable_failed", "SINGLE_INSERT_FAILED ${rawFile.name}")
                finishCapture(frozen, "SINGLE_INSERT_FAILED")
                return@launch
            }
            if (outcome.hasPartialFailure) {
                // 預期雙檔但只有一檔 durable：明確告知 partial，不宣稱雙檔完整。
                errorMessage = "單張已保存，但伴生 JPEG 未持久化：${outcome.partialReason}"
            }
            cameraManager.notifyCaptureCommitted()
            // D1: single-shot shutter→durable elapsed (opt-in; no-op when PerfLog disabled).
            PerfLog.mark(
                "shutter_durable",
                "${System.currentTimeMillis() - frozen.capturedAtMs}ms mode=single photo=${frozen.photoId}"
            )
            finishCapture(frozen, null)
            recentPhotoFile = File(requireNotNull(saved.originalAssetUri))
            saveLastCapturedPhoto(saved.originalAssetUri)
            renderSingle(File(saved.originalAssetUri), context, cameraManager, frozen)
        }
    }

    private fun renderSingle(rawFile: File, context: Context, cameraManager: CameraManager,
                             frozen: com.spektrashoot.app.library.CaptureContextPolicy.Context) {
        PerfLog.mark("process_capture_start", rawFile.name)
        // B-04：SingleShot 也使用快門當下凍結的 photoId（不再重新抽號）。
        val photoId = frozen.photoId
        val sourceKey = PhotoResult.sourceKeyFor(photoId, rawFile)

        // T-01：SingleShot 顯影也必須用快門當下凍結的完整配方，
        // 不讀 live currentRecipe。fromJsonString 由不可變 JSON 還原獨立的 DTO。
        // 要求引擎保留在 recipe；FULL 不可用時由 RenderCoordinator 依能力誠實退回 FAST 並回報原因。
        val targetEngine = activeEngine
        val recipe = FilmRecipe.fromJsonString(frozen.recipeSnapshotJson)
            .copy(engineType = targetEngine)

        // RG-R99-02: 執行期來源/generation 驗證，避免 retake/back 後舊回呼
        //  resurrect 相機畫面或清掉新請求的 isProcessing。
        val captureToken = darkroomPreviewTracker.request(sourceKey)
        renderCoordinator.renderPreviewFromFile(rawFile, sourceKey, recipe) { previewBmp, usedEngine, elapsedMs, errorMsg, tier, route ->
            if (!darkroomPreviewTracker.accept(captureToken, sourceKey)) return@renderPreviewFromFile
            clearPreviewBusy()
            if (previewBmp != null) {
                setNativePreview(
                    previewBmp,
                    photoId = photoId,
                    sourceKey = sourceKey,
                    baseDigest = baseRecipeDigest(recipe),
                )
            } else {
                errorMessage = "原片已存，預覽失敗"
                clearPreview()
            }
            if (errorMsg != null && recipe.engineType == EngineType.SPECTRAL) errorMessage = errorMsg

            recordRenderOutcome(recipe.engineType, usedEngine, elapsedMs, errorMsg, tier, route)
            OperationTrace.mark(
                "render", "preview",
                if (previewBmp != null) "success" else "failure",
                usedEngine.name
            )

            PerfLog.recordImage(
                width = previewBmp?.width ?: 0,
                height = previewBmp?.height ?: 0,
                format = "JPEG_capture",
                preset = recipe.filmProfileId,
                renderMs = elapsedMs,
                peakMemBytes = Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory(),
                gpuError = null,
                integrityOk = previewBmp != null
            )

            // r9-B3：成片必須是原片經 renderExport 的完整輸出，不可把預覽 bitmap 當成片。
            // 預覽成功才觸發匯出；匯出成功並持久化後才讓 processedFile 指向成片。
            if (previewBmp != null) {
                finishSingleWithExport(
                    rawFile = rawFile,
                    context = context,
                    cameraManager = cameraManager,
                    photoId = photoId,
                    sourceKey = sourceKey,
                    recipe = recipe,
                    previewUsedEngine = usedEngine,
                    previewElapsedMs = elapsedMs
                )
            } else {
                errorMessage = "原片已存，成片未成功"
                cameraManager.logState(
                    CameraState.ERROR,
                    errorCode = "RENDER_OUTPUT_FAILED",
                    message = "成片輸出失敗 ($usedEngine, ${elapsedMs}ms)"
                )
                resultPhoto = PhotoResult(
                    id = photoId,
                    sourceKey = sourceKey,
                    originalUri = null,
                    originalFile = rawFile,
                    processedUri = null,
                    processedFile = null,
                    filmPresetId = recipe.filmProfileId,
                    timestampMs = System.currentTimeMillis(),
                    recipe = recipe,
                    engineUsed = usedEngine,
                    renderMs = elapsedMs
                )
                val processedFile: File? = null
                showOriginal = processedFile == null
                resultRoute = ResultRoute.Finder
                recentPhotoFile = rawFile
            }
            // B-04：用凍結的 mode / rollId 決定是否與加入哪一卷，不重讀 live 狀態。
            // The durable, unassigned Room row was committed before rendering.
        }
    }

    /**
     * r9-B3：單張成片走真正的完整匯出（原片 → RenderCoordinator.renderExport →
     * 編碼），再持久化到 durable storage；成功才讓 processedFile 指向成片。
     * 預覽 bitmap 只供取景/暗房快覽，不得當成成片。失敗或取消時保留原片，
     * processedFile 為 null、showOriginal 為 true，不偽裝成功。
     */
    private fun finishSingleWithExport(
        rawFile: File,
        context: Context,
        cameraManager: CameraManager,
        photoId: String,
        sourceKey: String,
        recipe: FilmRecipe,
        previewUsedEngine: EngineType,
        previewElapsedMs: Long
    ) {
        val exportDir = File(context.cacheDir, "exports").apply { mkdirs() }
        val exportFile = File(exportDir, "single_${photoId}.jpg")
        val exportToken = darkroomPreviewTracker.request(sourceKey)
        isProcessing = true
        renderCoordinator.renderExport(rawFile, recipe, exportFile) { success, exportEngine, exportElapsedMs, exportError, exportTier ->
            val exportStats = renderCoordinator.stats.copy()
            rollScope.launch {
                var processedFile: File? = null
                var durablePath: String? = null
                if (success && exportFile.exists() && exportFile.length() > 0L) {
                    val durable = withContext(Dispatchers.IO) {
                        try {
                            DurableAssetStore.save(
                                source = exportFile,
                                cacheRoot = context.cacheDir,
                                externalPicturesRoot = context.getExternalFilesDir(Environment.DIRECTORY_PICTURES),
                                role = GalleryImportPolicy.PROCESSED_ROLE,
                                appFilesRoot = context.filesDir
                            )
                        } catch (t: Throwable) {
                            DurableSaveResult.Failure(t.message ?: "DURABLE_SAVE_FAILED")
                        }
                    }
                    if (durable is DurableSaveResult.Success) {
                        processedFile = durable.file
                        durablePath = durable.file.absolutePath
                    } else {
                        Log.w(
                            "SpektraShotViewModel",
                            "單張成片持久化失敗: ${(durable as? DurableSaveResult.Failure)?.reason}"
                        )
                    }
                    exportFile.delete()
                } else if (exportError != null) {
                    Log.w("SpektraShotViewModel", "單張成片匯出失敗: $exportError")
                }
                withContext(Dispatchers.Main) {
                    // r9 審查殘留 A：匯出回呼必須仍是最新請求；離開／重拍／新拍攝後的過期回呼
                    // 只清掉快取檔，不得覆寫新狀態或清掉新請求的 busy。
                    if (!darkroomPreviewTracker.accept(exportToken, sourceKey)) {
                        exportFile.delete()
                        val orphan = processedFile
                        if (orphan != null && orphan.absolutePath != rawFile.absolutePath) orphan.delete()
                        return@withContext
                    }
                    // B-2 #107：先把持久成片按 photoId 寫回 Room，重啟才讀得回。
                    // 失敗、取消、過期回呼都不得提交成功狀態。
                    recordExportOutcome(recipe, exportEngine, exportElapsedMs, exportError, exportTier, exportStats)
                    val renderStatus = SinglePhotoPersistencePolicy.successRenderStatus(
                        spectralRequested = recipe.engineType == EngineType.SPECTRAL,
                        actuallySpectralFull = exportEngine == EngineType.SPECTRAL &&
                            exportTier == RenderCoordinator.RenderTier.SPECTRAL_FULL
                    )
                    val committed = if (SinglePhotoPersistencePolicy.canCommit(
                            success = processedFile != null,
                            durablePath = durablePath,
                            tokenAccepted = true
                        )
                    ) {
                        withContext(Dispatchers.IO) {
                            try {
                                filmRollRepository.commitSingleDevelopment(
                                    photoId, requireNotNull(durablePath), renderStatus
                                )
                            } catch (e: kotlinx.coroutines.CancellationException) {
                                throw e
                            } catch (e: Throwable) {
                                Log.w("SpektraShotViewModel", "單張成片 Room 回寫失敗: ${e.message}")
                                false
                            }
                        }
                    } else false
                    // 審查 #3：DB 寫入期間 retake／切換／離開暗房可能已 invalidate token。
                    // 舊回呼不得再改 UI 狀態或清掉新請求的 busy；已提交的列保留（檔案存在），
                    // 未提交的孤兒檔則清掉。
                    if (!darkroomPreviewTracker.accept(exportToken, sourceKey)) {
                        val orphan = processedFile
                        if (orphan != null && !committed &&
                            orphan.absolutePath != rawFile.absolutePath
                        ) {
                            withContext(Dispatchers.IO) { runCatching { orphan.delete() } }
                        }
                        exportFile.delete()
                        return@withContext
                    }
                    val commitRejected = processedFile != null && !committed
                    if (commitRejected) {
                        val orphan = processedFile
                        if (orphan != null && orphan.absolutePath != rawFile.absolutePath) {
                            withContext(Dispatchers.IO) { runCatching { orphan.delete() } }
                        }
                        processedFile = null
                        errorMessage = "成片已存，但未能寫回單張紀錄"
                    }
                    isProcessing = false
                    if (processedFile != null) {
                        cameraManager.logState(
                            CameraState.RENDER_SUCCEEDED,
                            message = "底片模擬渲染成功 ($exportEngine, ${exportElapsedMs}ms)"
                        )
                    } else {
                        if (!commitRejected) errorMessage = "原片已存，成片未成功"
                        cameraManager.logState(
                            CameraState.ERROR,
                            errorCode = if (commitRejected) "SINGLE_COMMIT_FAILED" else "RENDER_OUTPUT_FAILED",
                            message = if (commitRejected) "單張成片紀錄回寫失敗"
                                else "成片輸出失敗 ($exportEngine, ${exportElapsedMs}ms)"
                        )
                    }
                    resultPhoto = PhotoResult(
                        id = photoId,
                        sourceKey = sourceKey,
                        originalUri = null,
                        originalFile = rawFile,
                        processedUri = null,
                        processedFile = processedFile,
                        filmPresetId = recipe.filmProfileId,
                        timestampMs = System.currentTimeMillis(),
                        recipe = recipe,
                        engineUsed = exportEngine,
                        renderMs = exportElapsedMs
                    )
                    showOriginal = processedFile == null
                    resultRoute = ResultRoute.Finder
                    recentPhotoFile = rawFile
                }
            }
        }
    }

    /**
     * R8 Film Roll Capture Mode：不執行 SPECTRAL 顯影。
     *
     * 流程：
     *   1. 確認卷容量（剩餘格數 > 0）
     *   2. 寫入原始 JPEG/DNG 到底片卷（原始檔永久化）
     *   3. 寫入 Frame 中繼資料（配方快照、曝光參數、相機/鏡頭 ID）
     *   4. 更新卷的 exposedCount / remainingCount / status
     *   5. 回到相機，顯示快門回饋與剩餘格數
     *
     * 不等待 GPU 顯影，不進入 Darkroom，不強迫用戶逐張沖印。
     */
    private fun captureWithFilmRollMode(
        rawFile: File,
        context: Context,
        cameraManager: CameraManager,
        captureContext: com.spektrashoot.app.library.CaptureContextPolicy.Context,
        companionJpeg: File? = null
    ) {
        // T-01：配方由快門當下凍結的不可變 JSON 還原，不讀 live currentRecipe。
        // T-02：持久化與所有拒絕恢復統一交由 FilmRollUseCase（單一入口），
        // ViewModel 不再自己開第二道會漏掉持久化的閘門。
        val recipe = FilmRecipe.fromJsonString(captureContext.recipeSnapshotJson)

        rollScope.launch {
            val outcome = try {
                filmRollUseCase.captureWithoutDevelopment(
                    originalFile = rawFile,
                    recipe = recipe,
                    cameraId = captureContext.cameraId,
                    lensId = captureContext.lensId,
                    rollId = captureContext.rollId,   // 凍結的卷，不是 live activeRollId
                    photoId = captureContext.photoId,
                    frozenRecipeJson = captureContext.recipeSnapshotJson, // T-01
                    captureContext = captureContext,                      // T-02
                    companionJpeg = companionJpeg                        // R5/B3(ii)
                )
            } catch (e: Throwable) {
                // C1-D：結構化並發 — CancellationException 不得被當作普通失敗吞沒
                if (e is kotlinx.coroutines.CancellationException) {
                    throw e
                }
                Log.e("SpektraShotViewModel", "Film Roll Capture 失敗: ${e.message}", e)
                FilmRollUseCase.CaptureOutcome(null, "FRAME_COMMIT_FAILED: ${e.message}")
            }

            withContext(Dispatchers.Main) {
                isProcessing = false
                if (outcome.isSuccess) {
                    if (outcome.hasPartialFailure) {
                        // 預期雙檔但只有一檔 durable：明確 partial，不宣稱雙檔完整。
                        errorMessage = "已寫入，但伴生 JPEG 未持久化：${outcome.partialReason}"
                    }
                    // D1: roll frame shutter→durable elapsed; per-shot commit does not wait for development.
                    PerfLog.mark(
                        "shutter_durable",
                        "${System.currentTimeMillis() - captureContext.capturedAtMs}ms mode=roll frame=${outcome.frameNumber}"
                    )
                    // Reject older asynchronous refreshes until this commit's capacity is visible.
                    rollRefreshEpoch++
                    rollList = try { filmRollRepository.getAllRolls() }
                    catch (e: Exception) {
                        if (e is kotlinx.coroutines.CancellationException) throw e
                        errorMessage = "已寫入，但未能讀回餘張，請重新開卷"
                        emptyList()
                    }
                    cameraManager.notifyCaptureCommitted()
                    finishCapture(captureContext, null)
                    OperationTrace.mark("roll", "frame_commit", "success", "frame=${outcome.frameNumber}")
                    // F-21-03：拍攝卷計數只從 activeRollId 對應的 Roll 取，
                    // 不用瀏覽中的 currentRoll。
                    val captureRoll = rollList.firstOrNull { it.rollId == activeRollId }
                    if (captureRoll != null) {
                        rollExposedFrames = captureRoll.exposedCount
                        rollRemainingFrames = captureRoll.remainingCount
                    }
                    cameraManager.logState(
                        com.spektrashoot.app.camera.CameraState.CAPTURE_SUCCEEDED,
                        message = "Film Roll 第 ${outcome.frameNumber} 格已寫入（未顯影，剩餘 ${rollRemainingFrames}）"
                    )
                } else {
                    PerfLog.mark(
                        "shutter_durable_failed",
                        "ROLL ${outcome.failureReason ?: "FRAME_COMMIT_FAILED"}"
                    )
                    cameraManager.notifyCaptureFailed()
                    finishCapture(captureContext, outcome.failureReason ?: "FRAME_COMMIT_FAILED")
                    // R9.1 / P0-02：明確錯誤，不再謊報「原始照片仍已保存」。
                    // 持久化失敗時來源仍在 cache，可重試；Frame 尚未 Commit，容量未消耗。
                    OperationTrace.mark("roll", "frame_commit", "failure", outcome.failureReason ?: "UNKNOWN")
                    errorMessage = "寫入底片卷失敗：${outcome.failureReason}（原圖仍可重試，本格未計入容量）"
                    cameraManager.logState(
                        com.spektrashoot.app.camera.CameraState.ERROR,
                        message = "Durable save failed: ${outcome.failureReason}"
                    )
                }
                refreshRolls()
            }
        }
    }

    fun importPhotoFromGallery(uri: Uri, context: Context, cameraManager: CameraManager) {
        // R11 C：匯入入口先建立 operation generation 並清掉舊 darkroom token；
        // 之後所有 IO／Room／UI 回呼都必須核對同一個 operation，舊操作失效後
        // 不得再取得新 token 或改 busy／resultPhoto／resultRoute。
        val importOp = galleryImportGate.begin(darkroomPreviewTracker)
        // H2：切換到匯入照片時，上一個暗房卷格 ref 必須失效，不能存回上一張卷格。
        darkroomFrameRef = null
        isProcessing = true
        ioExecutor.execute {
            var durableFile: File? = null
            try {
                // #107 lane B：原片逐位元組保留（不重壓 JPEG、不丟 EXIF），副檔名依 MIME。
                val dir = File(context.cacheDir, GalleryImportPolicy.IMPORT_DIR).apply { mkdirs() }
                val photoId = "import_${java.util.UUID.randomUUID()}"
                val mimeType = try {
                    context.contentResolver.getType(uri)
                } catch (_: Throwable) {
                    null
                }
                val staged = File(dir, GalleryImportPolicy.originalFileName(photoId, mimeType))
                val copiedBytes = context.contentResolver.openInputStream(uri)?.use { input ->
                    FileOutputStream(staged).use { out -> input.copyTo(out) }
                } ?: 0L
                if (copiedBytes <= 0L) {
                    staged.delete()
                    mainHandler.post {
                        galleryImportGate.runIfActive(importOp) {
                            isProcessing = false
                            errorMessage = GalleryImportPolicy.MESSAGE_ORIGINAL_READ_FAILED
                        }
                    }
                    return@execute
                }
                if (!galleryImportGate.isActive(importOp)) {
                    // R11 C：複製完成前已被 retake／離開／新匯入取代，清掉自己的暫存副本。
                    staged.delete()
                    return@execute
                }
                // #107 r9 B2：原片不得只留在 cacheDir（會被系統清掉）。先寫入 stage，再交給
                // 既有的 DurableAssetStore 持久化（外部 Pictures / filesDir/originals），
                // 原始位元組與 EXIF 完整保留；持久化失敗就明示，不把 cache 檔當成已保存。
                val durableOriginal = when (val saved = DurableAssetStore.save(
                    source = staged,
                    cacheRoot = context.cacheDir,
                    externalPicturesRoot = context.getExternalFilesDir(Environment.DIRECTORY_PICTURES),
                    role = GalleryImportPolicy.DURABLE_ROLE,
                    appFilesRoot = context.filesDir,
                )) {
                    is DurableSaveResult.Success -> saved.file
                    is DurableSaveResult.Failure -> {
                        staged.delete()
                        mainHandler.post {
                            galleryImportGate.runIfActive(importOp) {
                                isProcessing = false
                                errorMessage = GalleryImportPolicy.MESSAGE_ORIGINAL_PERSIST_FAILED
                            }
                        }
                        return@execute
                    }
                }
                durableFile = durableOriginal
                if (durableOriginal.absolutePath != staged.absolutePath) staged.delete()
                val original = durableOriginal
                if (!galleryImportGate.isActive(importOp)) {
                    // 尚未寫入 Room 的持久副本是孤兒；只清自己的副本，絕不刪來源 URI。
                    discardUncommittedImportCopy(original, uri)
                    return@execute
                }

                // #107 lane B：預覽一律解成軟體 bitmap（HARDWARE 不可 compress、不可做原生
                // 像素存取，過去匯入因此失敗、沒有畫面）；ImageDecoder 套用 EXIF 方向並縮到
                // 預覽上限。原片檔案不動。
                val previewSource = renderCoordinator.decodeImportPreview(
                    original,
                    renderCoordinator.policy().previewMaxLongEdge
                )
                if (previewSource == null) {
                    // r9 B2：解碼失敗保留持久原片（不刪除、不假成功），只明示失敗。
                    mainHandler.post {
                        galleryImportGate.runIfActive(importOp) {
                            isProcessing = false
                            errorMessage = GalleryImportPolicy.MESSAGE_DECODE_FAILED
                        }
                    }
                    return@execute
                }
                val sourceKey = PhotoResult.sourceKeyFor(photoId, original)
                if (!galleryImportGate.bindSource(importOp, sourceKey)) {
                    recycleStaleImportPreview(previewSource)
                    discardUncommittedImportCopy(original, uri)
                    return@execute
                }
                renderCoordinator.putCachedSource(sourceKey, previewSource)

                val targetEngine = activeEngine
                val recipe = currentRecipe.copy(engineType = targetEngine)

                // H1：匯入照片必須有自己的單張 Room 列（raw_only），否則之後儲存到相簿時
                // commitSingleDevelopment 找不到列，MediaStore 已存卻回報失敗。
                val importRow = PhotoEntity(
                    photoId = photoId,
                    rollId = null,
                    frameNumber = 0,
                    originalAssetUri = original.absolutePath,
                    processedAssetUri = null,
                    recipeSnapshotJson = recipe.toJsonString(),
                    captureTimestamp = System.currentTimeMillis(),
                    renderStatus = SinglePhotoPersistencePolicy.RAW_ONLY_STATUS,
                    mimeType = mimeType ?: "image/jpeg",
                    fileSize = original.length(),
                    sha256 = try { DurableAssetStore.sha256Hex(original) } catch (_: Throwable) { null }
                )
                var rowInserted = false
                var importToken: DarkroomPreviewTracker.Token? = null
                var staleBeforeInsert = false
                synchronized(galleryImportGate) {
                    if (!galleryImportGate.isActive(importOp)) {
                        staleBeforeInsert = true
                    } else {
                        rowInserted = try {
                            runBlocking { filmRollRepository.insertSingle(importRow) }
                            true
                        } catch (e: Throwable) {
                            Log.w("SpektraShotViewModel", "匯入單張紀錄寫入失敗: ${e.message}")
                            false
                        }
                        if (rowInserted) {
                            currentRecipe = recipe
                            // RG-R99-02 / R11 C：Room 寫入後仍在同一 gate monitor 內綁定
                            // sourceKey 並取得 preview token，不讓失效操作重新取得有效 token。
                            importToken = galleryImportGate.bindAndRequestPreview(
                                importOp,
                                sourceKey,
                                darkroomPreviewTracker
                            )
                        }
                    }
                }
                if (staleBeforeInsert) {
                    // 未寫入 Room 的持久副本是孤兒，依既有策略清理；來源 URI 不動。
                    discardUncommittedImportCopy(original, uri)
                    return@execute
                }
                if (!rowInserted) {
                    mainHandler.post {
                        galleryImportGate.runIfActive(importOp) {
                            isProcessing = false
                            errorMessage = "匯入紀錄寫入失敗"
                        }
                    }
                    return@execute
                }
                val token = importToken ?: return@execute
                renderCoordinator.renderPreviewFromFile(original, sourceKey, recipe) { previewBmp, usedEngine, elapsedMs, errorMsg, tier, route ->
                    if (!galleryImportGate.acceptPreviewCallback(importOp, sourceKey, darkroomPreviewTracker, token)) {
                        return@renderPreviewFromFile
                    }
                    galleryImportGate.runIfActive(importOp) {
                        try {
                            clearPreviewBusy()
                            // B02b/B3: 換照片時先清除舊 preview 身分，避免 A 的 preview 被當成 B。
                            clearPreview()
                            if (previewBmp != null) {
                                setNativePreview(
                                    previewBmp,
                                    photoId = photoId,
                                    sourceKey = sourceKey,
                                    baseDigest = baseRecipeDigest(recipe),
                                )
                            }
                            if (errorMsg != null && recipe.engineType == EngineType.SPECTRAL) errorMessage = errorMsg

                            recordRenderOutcome(recipe.engineType, usedEngine, elapsedMs, errorMsg, tier, route)

                            // #107 r9 B2：previewBmp 只是暗房預覽，不再壓成 import_proc_*.jpg 冒充
                            // 成片；真正的成片只在明確儲存時由 renderExport 從持久原片完整輸出。
                            if (previewBmp == null) {
                                val reason = errorMsg ?: GalleryImportPolicy.MESSAGE_PREVIEW_RENDER_FAILED
                                errorMessage = reason
                                lastRenderErrorMsg = reason
                            }

                            resultPhoto = PhotoResult(
                                id = photoId,
                                sourceKey = sourceKey,
                                originalUri = uri,
                                originalFile = original,
                                processedUri = null,
                                processedFile = null,
                                filmPresetId = recipe.filmProfileId,
                                timestampMs = System.currentTimeMillis(),
                                recipe = recipe,
                                engineUsed = usedEngine,
                                renderMs = elapsedMs
                            )
                            showOriginal = previewBmp == null
                            resultRoute = ResultRoute.Darkroom
                            recentPhotoFile = original
                            // r9 B2：持久紀錄只在成片成功匯出後指向成片；匯入當下不寫「最後拍攝」
                            // 紀錄（否則重開後會指向已不存在的預覽檔或尚未匯出的預覽）。
                            // External images remain a preview until explicitly saved. Never infer a roll.
                        } catch (t: Throwable) {
                            // #107 lane B：失敗或取消都要結束 busy 並回報原因，不可卡在處理中。
                            clearPreviewBusy()
                            errorMessage = "匯入處理失敗：${t.message ?: t.javaClass.simpleName}"
                        }
                    }
                }
            } catch (e: Exception) {
                mainHandler.post {
                    galleryImportGate.runIfActive(importOp) {
                        isProcessing = false
                        errorMessage = "相簿匯入失敗：${e.message}"
                    }
                }
            }
        }
    }

    /** R11 C：只刪除本次匯入自行建立的未提交副本；來源 URI 指向的檔案永不刪除。 */
    private fun discardUncommittedImportCopy(file: File, sourceUri: Uri) {
        if (file.absolutePath == sourceUri.path) return
        runCatching { file.delete() }
    }

    private fun recycleStaleImportPreview(bitmap: Bitmap) {
        runCatching { if (!bitmap.isRecycled) bitmap.recycle() }
    }

    // -----------------------------------------------------------------------
    // Reprocess (darkroom parameter changes)
    // -----------------------------------------------------------------------

    /**
     * 依目前配方重新渲染預覽。
     *
     * 只更新 [previewBitmap]，不寫出新的 JPEG。若底片側參數沒變，
     * RenderCoordinator 會走 Native reprint，重用已快取的負片。
     */
    fun reprocessCurrentPhoto() {
        val photo = resultPhoto ?: return
        val originalFile = photo.originalFile ?: return
        if (activeExportId == 0L && lastSavedExportRef?.matchesPublishedShare(photo.id, photo.sourceKey, currentCanonicalRecipeDigest) != true) {
            invalidateSavedExport()
            detachActiveExport()
        }
        // R9.9-G0：飛行中匯出的 snapshot 與相符的已完成 ref 不得被 preview reprocess 拆掉。

        val targetEngine = activeEngine
        val recipe = currentRecipe.copy(engineType = targetEngine)
        currentRecipe = recipe
        isProcessing = true

        // R9.9-B：每次重新渲染都拿一枚新 token；只有它仍是最新、且來源相符時
        // 非同步回呼才能寫 UI / resultPhoto。slider 連動或切換照片會讓舊 token 過期。
        val token = darkroomPreviewTracker.request(photo.sourceKey)
        renderCoordinator.renderPreviewFromFile(originalFile, photo.sourceKey, recipe) { bmp, usedEngine, elapsedMs, errorMsg, tier, route ->
            if (!darkroomPreviewTracker.accept(token, photo.sourceKey)) {
                // 過期回呼：可能来自上一次 slider 位置或已切換的照片，丟棄。
                return@renderPreviewFromFile
            }
            clearPreviewBusy()
            if (bmp != null) {
                setNativePreview(
                    bmp,
                    photoId = photo.id,
                    sourceKey = photo.sourceKey,
                    baseDigest = baseRecipeDigest(recipe),
                )
            }
            recordRenderOutcome(recipe.engineType, usedEngine, elapsedMs, errorMsg, tier, route)

            if (errorMsg != null && recipe.engineType == EngineType.SPECTRAL) {
                errorMessage = errorMsg
            }

            resultPhoto = photo.copy(
                filmPresetId = recipe.filmProfileId,
                recipe = recipe,
                engineUsed = usedEngine,
                renderMs = elapsedMs
            )
        }
    }

    // -----------------------------------------------------------------------
    // Save to gallery
    // -----------------------------------------------------------------------

    /**
     * R8.3：把 OutputComposition 就地套用到已匯出的成片檔。
     *
     * 為什麼在檔案層做而不是在 Bitmap 管線中：
     *  - Native exportJpeg 已在 render worker 上產出檔案；
     *  - 合成只需要一次解碼→Canvas→重新編碼，不該占用 render worker 的
     *    序列化時程（它保護的是 Native result slot，見 ADR-004）；
     *  - 失敗時保留未合成的成片並記錄原因，不讓存檔整體失敗——
     *    使用者寧可拿到沒有邊框的照片，也不要「存檔失敗」。
     *
     * r2 P0：回傳 typed Boolean；解碼/合成/壓縮/驗證/原子替換任一失敗都回傳 false，
     * 呼叫端（MediaStorePublishCore）據此不發布任何 entry，絕不靜默存成未後製或原片。
     * 必須在背景執行緒呼叫（由 saveFileToMediaStore 的 transform 掛點保證）。
     */
    @VisibleForTesting
    internal fun composeFileInPlace(
        file: File,
        recipe: FilmRecipe,
        frameNumber: Int
    ): Boolean {
        // 完全沒有合成需求時不碰檔案（零成本路徑）。
        val aspectOption = com.spektrashoot.app.finish.AspectRatioPolicy.fromId(recipe.outputAspectRatio)
        val needsAspectCrop = aspectOption != com.spektrashoot.app.finish.AspectRatioPolicy.Option.STOCK &&
            com.spektrashoot.app.finish.AspectRatioPolicy.needsOutputCrop(aspectOption)
        val tone = com.spektrashoot.app.finish.PostPrintTone.fromJsonString(recipe.postPrintToneJson)
        val needsTone = !com.spektrashoot.app.finish.PostPrintTonePolicy.isNeutral(tone)
        if (!recipe.filmEdge && !recipe.dateImprint &&
            recipe.borderStyle == "none" && !recipe.frameNumberOverlay &&
            !needsAspectCrop && !needsTone &&
            com.spektrashoot.app.finish.OutputComposition.presetForRecipe(recipe) ==
                com.spektrashoot.app.finish.OutputComposition.FilmFormatPreset.STOCK
        ) {
            return true
        }
        var src: Bitmap? = null
        var toned: Bitmap? = null
        var composed: Bitmap? = null
        var replaceOk = true
        try {
            val decoded = BitmapFactory.decodeFile(file.absolutePath)
            if (decoded == null) {
                Log.e("SpektraShotVM", "合成解碼失敗，不發布未後製成片")
                mainHandler.post { errorMessage = "成片後製合成失敗（解碼失敗），未發布成片" }
                return false
            }
            src = decoded
            // R9.2：先套 Post-Print Tone（顯示域），再做邊框/日期/裁切。
            // 合併成「單次解碼 → 單次編碼」，避免二次 JPEG 品質損失。
            toned = com.spektrashoot.app.finish.PostPrintToneRenderer.apply(src, tone)
            composed = com.spektrashoot.app.finish.OutputComposition.compose(
                source = toned,
                recipe = recipe,
                captureTimeMs = System.currentTimeMillis(),
                frameNumber = frameNumber
            )
            if (composed !== null && composed !== src) {
                // 同目錄 temp + 原子寫入：先寫 temp、驗證 compress Boolean 與 JPEG 完整性，
                // 成功才替換原成片；失敗回傳 false，呼叫端不發布。
                var tempFile: File? = null
                try {
                    tempFile = File(file.parentFile, ".compose_tmp_${System.nanoTime()}.jpg")
                    val compressed = try {
                        FileOutputStream(tempFile!!).use { out ->
                            composed.compress(Bitmap.CompressFormat.JPEG, 95, out)
                        }
                    } catch (_: Throwable) {
                        false
                    }
                    if (compressed && tempFile.exists() && tempFile.length() > 0) {
                        replaceOk = atomicReplaceComposed(tempFile, file)
                        if (!replaceOk) {
                            mainHandler.post {
                                errorMessage = "成片後製合成失敗（驗證／替換失敗），未發布成片"
                            }
                        }
                    } else {
                        replaceOk = false
                        Log.e("SpektraShotVM", "合成 compress 失敗，不發布成片")
                        mainHandler.post {
                            errorMessage = "成片後製合成失敗（編碼失敗），未發布成片"
                        }
                    }
                } finally {
                    tempFile?.delete()
                }
            }
        } catch (e: Throwable) {
            replaceOk = false
            Log.e("SpektraShotVM", "輸出編排失敗（不發布成片）: ${e.message}", e)
            mainHandler.post { errorMessage = "邊框／日期合成失敗，未發布成片" }
        } finally {
            if (composed !== null && composed !== toned && composed !== src) {
                composed?.recycle()
            }
            if (toned !== null && toned !== src) {
                toned?.recycle()
            }
            src?.recycle()
        }
        return replaceOk
    }

    /**
     * 驗證已編碼的暫存 JPEG 並原子替換目標檔。
     *
     * P0 atomic-write fix：rename 失敗絕不覆寫原檔；驗證失敗刪除 temp 並保留原檔。
     * 所有路徑都清理 temp 檔（finally）。不開啟目標檔做寫入 fallback。
     *
     * @return true 若目標被替換；false 若目標保留（驗證失敗或 rename 失敗）
     */
    @VisibleForTesting
    internal fun atomicReplaceComposed(tempFile: File, targetFile: File): Boolean {
        val totalLen = tempFile.length()
        if (totalLen < 3L) {
            tempFile.delete()
            Log.e("SpektraShotVM", "合成 temp 檔過短，保留原成片：${targetFile.absolutePath}")
            return false
        }
        val header = ByteArray(3)
        val tail: ByteArray
        DataInputStream(FileInputStream(tempFile)).use { dis ->
            dis.readFully(header)
            val tailSize = (4096L.coerceAtMost(totalLen - 3)).toInt()
            if (tailSize > 0) {
                dis.skipBytes(((totalLen - tailSize).coerceAtLeast(3) - 3).toInt())
                tail = ByteArray(tailSize)
                dis.readFully(tail)
            } else {
                tail = ByteArray(0)
            }
        }
        val verdict = com.spektrashoot.app.library.JpegIntegrity.validateHeaderAndTail(header, tail, totalLen)
        if (verdict != com.spektrashoot.app.library.JpegIntegrity.Verdict.VALID) {
            tempFile.delete()
            Log.e("SpektraShotVM", "合成 JPEG 驗證失敗（$verdict），保留原成片：${targetFile.absolutePath}")
            mainHandler.post { errorMessage = "輸出編組驗證失敗，已保留原成片" }
            return false
        }
        if (!tempFile.renameTo(targetFile)) {
            // rename 失敗絕不覆寫原檔：保留原成片，log 失敗
            Log.e("SpektraShotVM", "原子 rename 失敗，保留原成片：${targetFile.absolutePath}")
            tempFile.delete()
            return false
        }
        return true
    }

    // -----------------------------------------------------------------------
    // R9.1 / P0-03 — Roll Frame → Darkroom
    // -----------------------------------------------------------------------

    /**
     * 從底片卷的某一格（PhotoEntity）開啟真正的暗房。
     *
     * 讀真實原圖 / 已有成片 / Recipe Snapshot，建出 PhotoResult；不重新跑完整
     * 光譜顯影（非破壞式續編）。回傳是否成功，讓呼叫端決定是否切換導航。
     */
    fun openFrameInDarkroom(photo: PhotoEntity): Boolean {
        // B02 rework: 換照片（包含嘗試失敗）都必須失效飛行中匯出與舊分享身份，
        // 避免 A 的晚回呼覆蓋 B 的畫面或讓舊 ref 被當成 B 分享。
        invalidateSavedExport()
        detachActiveExport()
        // R11 C：開啟其他照片時使飛行中的匯入失效，避免晚回呼切回舊匯入。
        galleryImportGate.invalidateAndClear(darkroomPreviewTracker)
        val ref = FrameDarkroomPolicy.FrameRef(
            photoId = photo.photoId,
            rollId = photo.rollId,
            frameNumber = photo.frameNumber,
            originalPath = photo.originalAssetUri,
            processedPath = photo.processedAssetUri,
            recipeSnapshotJson = photo.recipeSnapshotJson
        )
        return when (val r = FrameDarkroomPolicy.resolve(ref)) {
            is FrameDarkroomPolicy.OpenResult.Failure -> {
                OperationTrace.mark("darkroom", "open_frame", "failure", r.reason)
                errorMessage = "無法開啟相片 ${photo.photoId}：${r.reason}"
                false
            }
            is FrameDarkroomPolicy.OpenResult.Ready -> {
                OperationTrace.mark("darkroom", "open_frame", "event", "")
                val recipe = r.recipeSnapshotJson?.let { json ->
                    try {
                        FilmRecipe.fromJsonString(json)
                    } catch (e: Throwable) {
                        Log.w("SpektraShotVM", "Recipe Snapshot 無法解析，沿用目前配方: ${e.message}")
                        null
                    }
                } ?: currentRecipe
                currentRecipe = recipe
                showOriginal = false
                postPrintTone = com.spektrashoot.app.finish.PostPrintTone.fromJsonString(
                    recipe.postPrintToneJson
                )
                val frameSourceKey = PhotoResult.sourceKeyFor(photo.photoId, r.originalFile)
                setNativePreview(
                    decodePreviewForDarkroom(File(FrameDarkroomPolicy.displayPath(r))),
                    photoId = photo.photoId,
                    sourceKey = frameSourceKey,
                    baseDigest = baseRecipeDigest(recipe),
                )
                // R9.9-B：切換到不同照片時，讓任何仍在飛行中的舊照片預覽回呼過期。
                darkroomPreviewTracker.switchSource(frameSourceKey)
                resultPhoto = PhotoResult(
                    id = photo.photoId,
                    sourceKey = frameSourceKey,
                    originalFile = r.originalFile,
                    processedFile = r.processedFile,
                    filmPresetId = recipe.filmProfileId,
                    timestampMs = photo.captureTimestamp,
                    recipe = recipe
                )
                resultRoute = ResultRoute.Darkroom
                isProcessing = false
                // 只有隸屬卷 / 有格號的幀才記住存回目標。
                darkroomFrameRef = if (r.canSaveBack) ref else null
                true
            }
        }
    }

    /** 有界解碼：暗房預覽縮到 2048px 內，避免一次載入 50MP 全圖 OOM。 */
    private fun decodePreviewForDarkroom(file: File): Bitmap? = try {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        var sample = 1
        val maxDim = 2048
        while (bounds.outHeight / sample > maxDim || bounds.outWidth / sample > maxDim) {
            sample *= 2
        }
        val decoded = BitmapFactory.decodeFile(file.absolutePath, BitmapFactory.Options().apply {
            inSampleSize = sample
        })
        decoded?.let { ExifBitmapOrientation.apply(file, it) }
    } catch (e: Throwable) {
        Log.w("SpektraShotVM", "暗房預覽解碼失敗: ${e.message}")
        null
    }

    /**
     * 離開暗房 / 重拍時清除卷內格編輯標記。
     * RG-R99-02：同時讓所有在飛行中的預覽回呼過期，避免回到相機後舊回呼
     * 重新寫 resultPhoto / previewBitmap 或清掉新請求的 isProcessing。
     */
    fun clearFrameEdit() {
        darkroomFrameRef = null
        // R11 C：重拍／離開／切換來源同時使匯入 operation 與 preview token 失效。
        galleryImportGate.invalidateAndClear(darkroomPreviewTracker)
    }

    /**
     * RG-R99-02： centralized「重拍 / 離開暗房」動作。
     * 先讓在飛行中的預覽回呼過期並取消「僅預覽」任務（renderExport 直接走
     * renderExecutor、不設 currentTask，因此持久匯出不会被.cancel 影響），
     * 再清空暗房 UI 狀態。所有來源切換 generations 都集中在 tracker。
     */
    /**
     * R9.9-B / R07-R99-05: returns true when the retake was admitted, false
     * when an export is still in flight and must not be torn down. DarkroomRoute
     * must only call renderCoordinator.releaseSession() for an admitted retake,
     * otherwise a refused retake would cancel the persistent export session.
     */
    fun onRetake(): Boolean {
        // R06-R99-02: an export is persistent and still reporting into the
        // darkroom state this would tear down; refuse rather than corrupt it.
        if (!com.spektrashoot.app.ui.state.ExportOperationGuard.canRetake(isExporting)) {
            return false
        }
        clearFrameEdit()
        detachActiveExport()
        renderCoordinator.cancel()
        // RG-R99-02 follow-up: a cancelled / token-rejected preview callback
        // returns early without clearing isProcessing, so reset it here to
        // avoid a phantom "processing" state on the next darkroom entry.
        isProcessing = false
        pendingReprocess?.let { mainHandler.removeCallbacks(it) }
        pendingReprocess = null
        resultPhoto = null
        resultRoute = null
        lastSavedMediaUri = null
        lastSavedMediaMimeType = null
        lastSavedExportRef = null
        clearPreview()
        return true
    }

    /**
     * 把暗房匯出的成片「存回原卷」。
     *
     * 順序：先把 cacheDir/exports 的匯出檔經由 DurableAssetStore 持久化到外部
     * 目錄 → 成功後才以 FilmRollRepository.commitDevelopedFrame（Room
     * transaction）同步更新 photos + roll_frames。任何一步失敗都不寫 Room，
     * 絕不把暫存路徑或 MediaStore 內容 URI 當成永久成片。
     */
    private fun persistFrameSaveBack(exportFile: File, ref: FrameDarkroomPolicy.FrameRef) {
        val back = FrameDarkroomPolicy.saveBackFor(ref, exportFile)
        if (back == null) {
            cleanupExportCacheFile(exportFile)
            return
        }
        rollScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    try {
                        val app = getApplication<Application>()
                        val durable = DurableAssetStore.save(
                            source = exportFile,
                            cacheRoot = app.cacheDir,
                            externalPicturesRoot = app.getExternalFilesDir(Environment.DIRECTORY_PICTURES),
                            role = "dev",
                            appFilesRoot = app.filesDir
                        )
                        if (DurableAssetStore.canCommit(durable, app.cacheDir)) {
                            val path = (durable as DurableSaveResult.Success).file.absolutePath
                            filmRollRepository.commitDevelopedFrame(
                                back.rollId, back.frameNumber, path, back.status
                            )
                            Log.i("SpektraShotVM", "暗房成片已存回原卷：${back.rollId}#${back.frameNumber}")
                        } else {
                            Log.w(
                                "SpektraShotVM",
                                "成片已存至相簿，但持久化失敗；未寫回底片卷（不偽裝成功）"
                            )
                        }
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (e: Throwable) {
                        Log.w("SpektraShotVM", "存回原卷失敗（相簿匯出不受影響）: ${e.message}")
                    }
                }
            } finally {
                cleanupExportCacheFile(exportFile)
            }
        }
    }

    /**
     * B-2 #107：單張成片持久化 + 按 photoId 回寫 Room。
     * 只有 DurableAssetStore 成功、且在持久區（非 cache）才提交；
     * 失敗時回 false，呼叫端不得宣稱成功。
     */
    private suspend fun persistSingleSaveBack(
        exportFile: File,
        photoId: String,
        recipe: FilmRecipe,
        usedEngine: EngineType,
        tier: RenderCoordinator.RenderTier,
        originalFile: File?,
        previousProcessedFile: File?
    ): Boolean = withContext(Dispatchers.IO) {
        var newDurable: File? = null
        try {
            val app = getApplication<Application>()
            val durable = DurableAssetStore.save(
                source = exportFile,
                cacheRoot = app.cacheDir,
                externalPicturesRoot = app.getExternalFilesDir(Environment.DIRECTORY_PICTURES),
                role = GalleryImportPolicy.PROCESSED_ROLE,
                appFilesRoot = app.filesDir
            )
            if (!DurableAssetStore.canCommit(durable, app.cacheDir)) {
                Log.w("SpektraShotVM", "單張成片持久化失敗，未寫回 Room")
                return@withContext false
            }
            newDurable = (durable as DurableSaveResult.Success).file
            val path = newDurable.absolutePath
            val status = SinglePhotoPersistencePolicy.successRenderStatus(
                spectralRequested = recipe.engineType == EngineType.SPECTRAL,
                actuallySpectralFull = usedEngine == EngineType.SPECTRAL &&
                    tier == RenderCoordinator.RenderTier.SPECTRAL_FULL
            )
            val committed = filmRollRepository.commitSingleDevelopment(photoId, path, status)
            if (!committed) {
                Log.w("SpektraShotVM", "單張成片 Room 回寫失敗: $photoId")
                runCatching { newDurable?.delete() }
                return@withContext false
            }
            // M3：提交成功後才回收上一筆持久成片，避免每次儲存留下孤兒檔。
            val roots = listOfNotNull(
                app.filesDir?.absolutePath,
                app.getExternalFilesDir(Environment.DIRECTORY_PICTURES)?.absolutePath
            )
            if (SinglePhotoPersistencePolicy.shouldDeleteOldProcessed(
                    oldPath = previousProcessedFile?.absolutePath,
                    newPath = path,
                    originalPath = originalFile?.absolutePath,
                    persistentRoots = roots
                )
            ) {
                runCatching { previousProcessedFile?.delete() }
            }
            true
        } catch (e: kotlinx.coroutines.CancellationException) {
            runCatching { if (newDurable?.absolutePath != exportFile.absolutePath) newDurable?.delete() }
            throw e
        } catch (e: Throwable) {
            runCatching { if (newDurable?.absolutePath != exportFile.absolutePath) newDurable?.delete() }
            Log.w("SpektraShotVM", "單張成片存回失敗: ${e.message}")
            false
        }
    }

    /**
     * r2 P0：明確區分「匯出成片（RENDERED，凍結配方）」與「匯出原片（ORIGINAL）」。
     * 預設永遠匯出成片；只有使用者明選原片匯出（exportOriginal=true）才可走原片分支。
     * 比較手勢/暫態顯示狀態 (compareOriginal / showOriginal) 不得改變此處的匯出意圖。
     */
    fun savePhotoToGallery(
        context: Context,
        cameraManager: CameraManager,
        exportOriginal: Boolean = false,
        onDone: (Boolean) -> Unit
    ) {
        val photo = resultPhoto ?: run { onDone(false); return }
        val original = photo.originalFile ?: run { onDone(false); return }
        val recipeDigestAtSubmit = currentCanonicalRecipeDigest
        val reprocessTicket = PendingReprocessPolicy.freeze(photo.id, recipeDigestAtSubmit, previewGeneration)
        // 取消 80ms debounce；三條結尾路徑結束後由同一 ticket 補排一次。
        val hadPendingReprocessAtSubmit = pendingReprocess != null
        pendingReprocess?.let { mainHandler.removeCallbacks(it) }
        pendingReprocess = null

        // Refuse a second export while one is in flight (admission is not UI-only).
        val exportId = exportIdSequence.incrementAndGet()
        if (!com.spektrashoot.app.ui.state.ExportOperationGuard.canAdmit(activeExportId)) {
            onDone(false)
            return
        }
        activeExportId = exportId
        // DOTS-14: 新匯出開始即清空上一筆已儲存 URI，失敗時不殘留舊分享目標。
        lastSavedMediaUri = null
        lastSavedMediaMimeType = null
        lastSavedExportRef = null

        val snapshot = ExportCallbackPolicy.snapshotFor(exportId = exportId, photoId = photo.id, sourceKey = photo.sourceKey, showOriginal = exportOriginal, currentRecipeDigest = recipeDigestAtSubmit)
        // main thread 凍結 active stamp；背景只讀 volatile 原始值。
        val activeStamp = ExportCallbackPolicy.stamp(exportId, exportStateEpoch)
        val frozenActiveCheck: () -> Boolean = { activeStamp.isStillActive(activeExportId, exportStateEpoch) }

        isProcessing = true

        val frozenFrameNo = darkroomFrameRef?.takeIf { it.photoId == photo.id }?.frameNumber ?: currentRollPhotos.firstOrNull { it.photoId == photo.id }?.frameNumber ?: 0
        if (exportOriginal) {
            val ext = com.spektrashoot.app.library.RollOriginalExportPolicy.extension(photo.originalUri?.toString() ?: original.absolutePath, null)
            val mime = com.spektrashoot.app.library.RollOriginalExportPolicy.mimeType(ext)
            val displayName = com.spektrashoot.app.library.RollOriginalExportPolicy.displayName(photo.sourceKey, frozenFrameNo, ext, photo.id)
            saveFileToMediaStore(context, original, displayName, mimeType = mime, isActive = frozenActiveCheck) { success, savedUri ->
                val stillActive = isExportSnapshotStillActive(snapshot)
                clearExportBusy(exportId)
                if (stillActive) {
                    lastSavedMediaUri = if (success) savedUri else null
                    lastSavedMediaMimeType = if (success) mime else null
                    if (success) {
                        lastSavedExportRef = SavedExportRef(
                            exportId = exportId,
                            photoId = photo.id,
                            sourceKey = photo.sourceKey,
                            frozenRecipeDigest = "",
                            rendition = Rendition.ORIGINAL,
                            uri = savedUri,
                            mime = mime,
                        )
                    } else {
                        lastSavedExportRef = null
                    }
                    cameraManager.logState(
                        if (success) CameraState.SAVE_SUCCEEDED else CameraState.ERROR,
                        message = if (success) "原始照片已儲存至相簿" else "原始照片儲存失敗"
                    )
                    onDone(success)
                }
                rescheduleDeferredReprocess(reprocessTicket, hadPendingReprocessAtSubmit)
            }
            return
        }

        val exportDir = File(context.cacheDir, "exports").apply { mkdirs() }
        val exportFile = File(exportDir, "export_${exportId}.jpg")
        activeExportOutputFile = exportFile
        val request = com.spektrashoot.app.finish.ExportRequest.freeze(photo.id, photo.sourceKey, original, currentRecipe, frameRef = SinglePhotoPersistencePolicy.frameRefForPhoto(darkroomFrameRef, photo.id), frameNo = frozenFrameNo, outputFile = exportFile, outputId = exportId)
        val previousProcessedFile = photo.processedFile

        renderCoordinator.renderExport(request.originalFile, request.recipe, request.outputFile) { success, usedEngine, elapsedMs, err, tier ->
            val exportStats = renderCoordinator.stats.copy()
            if (success && request.outputFile.exists() && request.outputFile.length() > 0) {
                if (isExportSnapshotStillActive(snapshot)) {
                PerfLog.mark(
                    "export_render_done",
                    "${elapsedMs}ms engine=${usedEngine.name} tier=${tier.name} success=true"
                )
                saveFileToMediaStore(context, request.outputFile, request.displayName,
                    transform = { composeFileInPlace(request.outputFile, request.recipe, request.frameNo) },
                    isActive = frozenActiveCheck) { saved, savedUri ->
                    val stillActive = isExportSnapshotStillActive(snapshot)
                    val singlePendingCommit = stillActive && saved && request.frameRef == null
                    if (!singlePendingCommit) clearExportBusy(exportId)
                    if (stillActive) {
                        lastSavedMediaUri = if (saved) savedUri else null
                        lastSavedMediaMimeType = if (saved) "image/jpeg" else null
                        if (saved) {
                            lastSavedExportRef = SavedExportRef(
                                exportId = exportId,
                                photoId = request.photoId,
                                sourceKey = request.sourceKey,
                                frozenRecipeDigest = recipeDigestAtSubmit,
                                rendition = Rendition.RENDERED,
                                uri = savedUri,
                                mime = "image/jpeg",
                            )
                        } else {
                            lastSavedExportRef = null
                        }
                        recordExportOutcome(request.recipe, usedEngine, elapsedMs, err, tier, exportStats)
                        OperationTrace.mark("export", "save", if (saved) "success" else "failure", usedEngine.name)
                        val frameRef = request.frameRef
                        if (saved && frameRef == null) {
                            persistSingleAndReport(
                                cameraManager, request, usedEngine, elapsedMs, tier,
                                snapshot, exportId, previousProcessedFile,
                                reprocessTicket, hadPendingReprocessAtSubmit, onDone
                            )
                        } else {
                            if (saved && frameRef != null) {
                                persistFrameSaveBack(request.outputFile, frameRef)
                            } else {
                                cleanupExportCacheFile(request.outputFile)
                            }
                            activeExportOutputFile = null
                            cameraManager.logState(
                                if (saved) CameraState.SAVE_SUCCEEDED else CameraState.ERROR,
                                message = if (saved) "成片已儲存 ($usedEngine, ${elapsedMs}ms): ${request.displayName}" else "相簿寫入失敗"
                            )
                            onDone(saved)
                            rescheduleDeferredReprocess(reprocessTicket, hadPendingReprocessAtSubmit)
                        }
                    } else {
                        cleanupExportCacheFile(request.outputFile)
                        rescheduleDeferredReprocess(reprocessTicket, hadPendingReprocessAtSubmit)
                    }
                }
                } else {
                    cleanupExportCacheFile(request.outputFile)
                    activeExportOutputFile = null
                    rescheduleDeferredReprocess(reprocessTicket, hadPendingReprocessAtSubmit)
                }
            } else {
                val stillActive = isExportSnapshotStillActive(snapshot)
                clearExportBusy(exportId)
                cleanupExportCacheFile(request.outputFile)
                activeExportOutputFile = null
                if (stillActive) {
                    recordExportOutcome(request.recipe, usedEngine, elapsedMs, err, tier, exportStats)
                    errorMessage = "成片導出失敗: ${err ?: "未知原因"}"
                    onDone(false)
                }
                rescheduleDeferredReprocess(reprocessTicket, hadPendingReprocessAtSubmit)
                PerfLog.mark(
                    "export_render_done",
                    "${elapsedMs}ms engine=${usedEngine.name} tier=${tier.name} success=false"
                )
            }
        }
    }

    /**
     * 明確的原片匯出操作（與成片匯出分離；只有此入口會存原檔）。
     */
    fun exportOriginalPhotoToGallery(
        context: Context,
        cameraManager: CameraManager,
        onDone: (Boolean) -> Unit
    ) = savePhotoToGallery(context, cameraManager, exportOriginal = true, onDone = onDone)

    /**
     * 儲存照片至 MediaStore (相簿)。
     *
     * P0-A (R7-F01) 修正：
     * 1. openOutputStream() 必須非 null，否則直接判定失敗（不再偽成功）。
     * 2. 寫入完成後 flush，確保資料真正落盤。
     * 3. 僅在寫入成功後將 IS_PENDING 設為 0，發布 MediaStore 項目。
     * 4. 失敗時清理未完成的 MediaStore Entry，避免相簿殘留無效項目。
     * 5. 回傳真實的儲存結果，讓 UI 向使用者正確反饋。
     */
    /**
     * B-2 #107：單張（未歸卷）成片持久化並按 photoId 回寫 Room，
     * 重啟後才讀得回；成功寫回前不宣稱成功。
     */
    private fun persistSingleAndReport(
        cameraManager: CameraManager,
        request: com.spektrashoot.app.finish.ExportRequest,
        usedEngine: EngineType,
        elapsedMs: Long,
        tier: RenderCoordinator.RenderTier,
        snapshot: ExportSnapshot,
        exportId: Long,
        previousProcessedFile: File?,
        reprocessTicket: PendingReprocessTicket,
        hadPendingReprocessAtSubmit: Boolean,
        onDone: (Boolean) -> Unit
    ) {
        rollScope.launch {
            val persisted = persistSingleSaveBack(
                exportFile = request.outputFile,
                photoId = request.photoId,
                recipe = request.recipe,
                usedEngine = usedEngine,
                tier = tier,
                originalFile = request.originalFile,
                previousProcessedFile = previousProcessedFile
            )
            withContext(Dispatchers.Main) {
                val stillActive = isExportSnapshotStillActive(snapshot)
                cleanupExportCacheFile(request.outputFile)
                activeExportOutputFile = null
                clearExportBusy(exportId)
                rescheduleDeferredReprocess(reprocessTicket, hadPendingReprocessAtSubmit)
                if (!stillActive) return@withContext
                if (persisted) {
                    cameraManager.logState(
                        CameraState.SAVE_SUCCEEDED,
                        message = "成片已儲存 ($usedEngine, ${elapsedMs}ms): ${request.displayName}"
                    )
                    onDone(true)
                } else {
                    errorMessage = "成片已存相簿，但未寫回單張紀錄"
                    cameraManager.logState(
                        CameraState.ERROR,
                        errorCode = "SINGLE_COMMIT_FAILED",
                        message = "單張成片紀錄更新失敗"
                    )
                    onDone(false)
                }
            }
        }
    }

    /**
     * 合成後的 JPEG 僅寫入一次、不可見到截斷檔：
     * 1. 先寫同目錄的 `.tmp_<uuid>` 檔案（與目標在同一個檔案系統，後續 rename 原子）。
     * 2. JpegIntegrity 完整驗證（SOI+EOI，讀檔頭與檔尾），不通過則刪除 temp 並回報失敗，絕不發布。
     * 3. DNG 不進行 JpegIntegrity.validate，保持原始 MIME、extension 與完整位元組。
     * 4. 每條終端路徑（成功/失敗/驗證失敗）恰好呼叫一次 onDone，只釋放一次對應作業。
     */
    private fun saveFileToMediaStore(
        context: Context,
        sourceFile: File,
        displayName: String,
        transform: (() -> Boolean)? = null,
        mimeType: String = "image/jpeg",
        isActive: () -> Boolean = { true },
        onDone: (Boolean, Uri?) -> Unit
    ) {
        ioExecutor.execute {
            val isDng = mimeType.equals("image/x-adobe-dng", ignoreCase = true)
            val supportsPending = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
            val sink = ContentResolverMediaStoreSink(context.contentResolver, supportsPending)
            val result: PublishResult = try {
                // r2 P0：真正的 transform（後製合成）→ 暫存驗證 → MediaStore 寫入 → 發布
                // 都走純 JVM 可測的 MediaStorePublishCore；transform 失敗或任何階段失敗
                // 都不 insert / 不發布，並清除已建立的 entry。
                MediaStorePublishCore.publish(
                    sourceFile = sourceFile,
                    displayName = displayName,
                    mimeType = mimeType,
                    cacheDir = context.cacheDir,
                    sink = sink,
                    transform = transform,
                    isActive = isActive,
                    isDng = isDng,
                    supportsPendingPublish = supportsPending
                )
            } catch (e: Exception) {
                Log.e("SpektraShotVM", "MediaStore 發布異常: ${e.message}", e)
                PublishResult(false, "PUBLISH_EXCEPTION", null)
            }
            if (!result.success) {
                if (result.reason == "TRANSFORM_FAILED") {
                    Log.e("SpektraShotVM", "transform 失敗，不發布成片")
                    mainHandler.post {
                        if (isActive()) errorMessage = "成片後製合成失敗，未發布成片"
                    }
                } else {
                    Log.e("SpektraShotVM", "MediaStore 發布失敗: ${result.reason}")
                }
                mainHandler.post { onDone(false, null) }
                return@execute
            }
            val savedUri = result.publishedHandle as? Uri
            if (savedUri == null) {
                result.publishedHandle?.let { sink.delete(it) }
                mainHandler.post { onDone(false, null) }
                return@execute
            }
            val success = true
            mainHandler.post { onDone(success, if (success) savedUri else null) }
        }
    }


    // -----------------------------------------------------------------------
    // Lifecycle
    // -----------------------------------------------------------------------

    override fun onCleared() {
        super.onCleared()
        rollScope.cancel()
        // RG-R99 lifecycle: drop the 80 ms debounced reprocess callback before
        // shutting down renderCoordinator. Otherwise it can fire after the
        // executor is shut down and throw RejectedExecutionException on main.
        // Guard the null: removeCallbacks(null) would remove ALL handler messages.
        pendingReprocess?.let { mainHandler.removeCallbacks(it) }
        pendingReprocess = null
        activeExportOutputFile?.let { cleanupExportCacheFile(it) }
        activeExportOutputFile = null
        // C1：關閉即時預覽管線並釋放目前影格。
        livePreviewCleared = true
        livePreviewPipeline?.close()
        livePreviewPipeline = null
        liveDeliveryGate.clear()?.let { recycleVerdict(it.verdict) }
        livePreviewBitmap?.let { if (!it.isRecycled) it.recycle() }
        livePreviewBitmap = null
        livePreviewRetired?.let { if (!it.isRecycled) it.recycle() }
        livePreviewRetired = null
        livePreviewEffectApplied = false
        livePreviewActive = false
        gpuPreviewStatus = GpuPreviewStatus.IDLE
        previewEffectiveEngine = null
        galleryImportGate.invalidate()
        // R9.9-C: onCleared() fires only on final ViewModel destruction (a
        // configuration change reuses the same instance). clearCaches() alone
        // only queues session cleanup onto renderExecutor and leaves that
        // non-daemon thread alive — one leaked thread per destroyed ViewModel.
        // shutdown() cancels + clears caches + terminates the executor; the
        // cleanup task queued by clearCaches() still runs before termination.
        renderCoordinator.shutdown()
        ioExecutor.shutdownNow()
        try {
            filmRollUseCase.close()
        } catch (_: Throwable) {
        }
        try {
            batchDevCoordinator.close()
        } catch (_: Throwable) {
        }
    }

    fun renderStatsText(): String = renderCoordinator.cacheStats()

    // -----------------------------------------------------------------------
    // R8.1 — Film Roll
    // -----------------------------------------------------------------------

    /**
     * R9.5-C1-S2 / F-02：目前「設定為拍攝中」的底片卷。
     * 這個欄位**只能**由明確的使用者動作（[selectRollForCapture] /
     * [enterFilmRollMode] / restore）改變；瀏覽卷不得碰它。
     */
    var activeRollId: String? by mutableStateOf(null)

    /**
     * R9.5-C1-S2 / F-02：目前正在「瀏覽」的卷（Roll Detail / Contact Sheet）。
     * 與 [activeRollId] 分離，供 UI 顯示「查看中 / 拍攝中」差異。
     */
    var viewingRollId: String? by mutableStateOf(null)

    /** Film Roll 列表快取，供 Roll List 畫面直接讀取。 */
    var rollList: List<FilmRollEntity> by mutableStateOf(emptyList())

    /** 目前卷的照片，供 Roll Detail / Frame Gallery 顯示。 */
    var currentRollPhotos: List<PhotoEntity> by mutableStateOf(emptyList())

    /** 目前卷的中繼資料。 */
    var currentRoll: FilmRollEntity? by mutableStateOf(null)

    /** Contact Sheet 匯出狀態訊息。 */
    var contactSheetMessage: String? by mutableStateOf(null)

    // Room is authoritative even when the user is browsing a different roll.
    suspend fun lastNegative(rollId: String): PhotoEntity? = withContext(Dispatchers.IO) {
        filmRollRepository.getPhotosByRoll(rollId).maxByOrNull { it.frameNumber }
    }

    /**
     * A1: 直出（SingleShot）回看只查真正未分配的最近一張原片，
     * 不新增 DB schema、不猜測卷。
     */
    suspend fun lastSingleNegative(): PhotoEntity? = withContext(Dispatchers.IO) {
        filmRollRepository.getUnassignedPhotos().firstOrNull()
    }

    fun refreshRolls() {
        val epoch = ++rollRefreshEpoch
        filmRollUseCase.loadRolls { rolls ->
            if (epoch != rollRefreshEpoch) return@loadRolls
            rollList = rolls
            // R9.5-C1-S2 / F-02：列表刷新絕不自動挑選拍攝卷。
            // 只有 restore（明確 persist 的卷）或使用者 selectRollForCapture
            // 才能設定 activeRollId；沒有就維持 null，由 UI 明確提示選卷。
        }
    }

    /**
     * R9.1 / P0-01：建立卷時可指定真實畫幅預設（135 36 格 / 120 6×6 12 格 …），
     * 容量來自 [FilmRollPresetCatalogue]，不再寫死 36。
     */
    fun createRoll(
        name: String,
        filmStockId: String,
        presetId: String? = null,
        onDone: (String?) -> Unit = {}
    ) {
        val stock = FilmStockCatalogue.byId(filmStockId)
        val preset = FilmRollModePolicy.resolvePreset(presetId)
        filmRollUseCase.createRoll(
            name = name.ifBlank { preset.name },
            filmStock = filmStockId,
            iso = stock?.boxIso ?: 400,
            filmFormat = preset.filmFormat,
            recipeId = currentRecipe.recipeId,
            capacity = preset.defaultCapacity,
            presetId = preset.id
        ) { rollId ->
            if (rollId != null) {
                OperationTrace.mark("roll", "create", "success", preset.id)
                refreshRolls()
                enterFilmRollMode(rollId)
            }
            onDone(rollId)
        }
    }

    fun renameRoll(rollId: String, newName: String, onDone: (Boolean) -> Unit) {
        filmRollUseCase.renameRoll(rollId, newName) { ok ->
            if (ok) {
                refreshRolls()
                if (viewingRollId == rollId) openRoll(rollId)
            }
            onDone(ok)
        }
    }


    /**
     * F-21-01：產生**指定卷**的 Contact Sheet。
     *
     * 舊版用 `activeRollId` 決定 rollId、卻用 `currentRoll`（瀏覽中的卷）
     * 決定卷名/片幅 → 拍 A、瀏覽 B 時會輸出「B 名稱 + A 照片」。
     * 現在 API 接收明確 [explicitRollId]；卷名、照片、Frame、Metadata
     * 全部由同一 rollId 從 Repository 讀取，完全不碰 activeRollId / currentRoll。
     * 沒有明確 rollId 或卷不存在 → 拒絕，不靜默退回其他卷。
     */
    fun exportContactSheet(
        explicitRollId: String,
        columns: Int = 4,
        rows: Int = 6,
        onDone: (File?) -> Unit
    ) {
        contactSheetMessage = "正在合成…"
        rollScope.launch {
            // 單一資料來源：同一 rollId 的 Roll facts + Photos。
            val roll = withContext(Dispatchers.IO) {
                try { filmRollRepository.getRoll(explicitRollId) } catch (_: Throwable) { null }
            }
            if (roll == null) {
                contactSheetMessage = "找不到指定的底片卷：$explicitRollId"
                onDone(null)
                return@launch
            }
            val config = ContactSheetConfig(
                rollId = explicitRollId,
                sheetName = roll.rollName,
                columns = columns,
                rows = rows
            )
            val sheetId = try {
                contactSheetRepository.createSheet(config)
            } catch (e: Throwable) {
                contactSheetMessage = "建立接觸印相失敗：${e.message}"
                onDone(null)
                return@launch
            }
            val result: ContactSheetRepository.ContactSheetExportResult = try {
                contactSheetRepository.exportContactSheet(
                    sheetId = sheetId,
                    rollId = explicitRollId,
                    config = config,
                    sheetTitle = roll.rollName,      // 同卷
                    filmLabel = roll.filmStock        // 同卷
                ) { pct ->
                    mainHandler.post { contactSheetMessage = "正在合成… $pct%" }
                }
            } catch (e: Throwable) {
                contactSheetMessage = "合成失敗：${e.message}"
                onDone(null)
                return@launch
            }
            val file = result.pageUris.firstOrNull()?.let { uri ->
                java.io.File(uri.removePrefix("file://"))
            }
            contactSheetMessage = if (result.success && file != null) {
                "接觸印相已存到 ${file.absolutePath}（共 ${result.pageUris.size} 頁）"
            } else if (result.success) {
                "接觸印相已合成（共 ${result.pageUris.size} 頁）"
            } else {
                "合成結束但沒有產出檔案（這一卷可能還沒有照片）：${result.reason}"
            }
            onDone(file)
        }
    }

    // -----------------------------------------------------------------------
    // R8 Film Roll Lifecycle (Single Shot / Film Roll Mode)
    // -----------------------------------------------------------------------

    /**
     * 切換拍攝模式。切換時重新整理卷列表與幀資訊。
     *
     * 命名說明：`captureMode` 委託給 `mutableStateOf`，Kotlin 會自動產生
     * JVM setter `setCaptureMode(CaptureMode)`；若此函式也叫 setCaptureMode 會造成
     * platform declaration clash，故改名為 switchCaptureMode 並保留額外刷新邏輯。
     * UI 切換模式請呼叫本函式（不要直接指派 captureMode）。
     */
    fun switchCaptureMode(mode: CaptureMode) {
        captureMode = mode
        // 切換直出/整卷屬於底片世代變更：立刻撤掉舊即時影格。
        invalidateLivePreviewFrames()
        // R9.5-C1-S2 / F-02：切到 FilmRoll 且沒有明確拍攝卷時，
        // 不自動選另一卷（舊版 firstOrNull 會靜默錯卷）。
        // UI 必須讓使用者明確「設為拍攝中卷」。
        if (mode == CaptureMode.SingleShot) {
            rollExposedFrames = 0
            rollRemainingFrames = 0
        }
        refreshRolls()
        persistCaptureMode()
    }

    /** 載入卷（NEW → LOADED），並更新 UI 幀資訊。 */
    fun loadRoll(rollId: String, cameraId: String? = null, lensId: String? = null) {
        filmRollUseCase.loadRoll(rollId, cameraId, lensId) { ok ->
            if (ok) {
                refreshRolls()
                // R9.5-C1-S2：Load 是明確「載入並設為拍攝中」動作 → 走 select。
                selectRollForCapture(rollId)
            }
        }
    }

    /** 開始曝光（LOADED → EXPOSING）。 */
    fun startExposing(rollId: String) {
        filmRollUseCase.startExposing(rollId) { ok ->
            if (ok) {
                refreshRolls()
                openRoll(rollId)
            }
        }
    }

    /** 收卷（EXPOSING → FULL / FINISHED_EARLY → AWAITING_DEVELOPMENT）。
     * 收卷後 NOT 自動啟動批次顯影。使用者須在 Roll Detail 畫面手動點選 "Develop Roll"，
     * 並可於該處選擇 Development Recipe。預設不開啟 Auto Develop。
     */
    fun finishRoll(rollId: String, early: Boolean = false) {
        filmRollUseCase.finishRoll(rollId, early) { ok ->
            OperationTrace.mark("roll", "finish", if (ok) "success" else "failure", "")
            if (ok) {
                refreshRolls()
                openRoll(rollId)
                // 卷狀態已轉為 AWAITING_DEVELOPMENT；批次顯影由使用者手動觸發，
                // 不在此處自動啟動（R8.2 TASK 5）。
            }
        }
    }

    /** 手動為指定卷啟動批次顯影（收卷後可再選配方重跑）。 */
    fun startBatchDevelopment(rollId: String, recipe: FilmRecipe) {
        rollScope.launch {
            // enqueue() 內部對 ListenableFuture 呼叫 .get()（WorkManager API 無
            // 對應 suspend），rollScope 是 Dispatchers.Main.immediate → 必須搬到
            // IO，否則在某些裝置上會造成主執行緒短暫阻塞 / ANR。
            val started = withContext(Dispatchers.IO) {
                batchDevCoordinator.enqueue(rollId, recipe)
            }
            OperationTrace.mark("development", "start", if (started) "success" else "failure", "")
            if (started) {
                batchProgress.value = null
                observeBatchProgress(rollId)
            }
        }
    }

    /** 訂閱批次顯影進度（在 MainScope 自動收集）。 */
    private var progressJob: kotlinx.coroutines.Job? = null

    private fun observeBatchProgress(rollId: String) {
        if (viewingRollId != rollId) return
        progressJob?.cancel()
        progressJob = rollScope.launch {
            batchDevCoordinator.observeProgress(rollId).collect { state ->
                if (viewingRollId != rollId) return@collect
                batchProgress.value = state
                if (state.isTerminal) {
                    refreshRolls()
                    openRoll(rollId)
                }
            }
        }
    }

    /**
     * M2：進入 Roll Detail 時，若該卷已有進行中的顯影 work（例如 App 被系統
     * 回收後重建 ViewModel），重新掛上進度觀察。冪等：僅在 work 尚未結束時啟動。
     */
    fun observeBatchProgressIfRunning(rollId: String) {
        rollScope.launch {
            val active = withContext(Dispatchers.IO) {
                batchDevCoordinator.hasActiveWork(rollId)
            }
            if (active) observeBatchProgress(rollId)
        }
    }

    /** 取消正在執行的批次顯影。 */
    fun cancelBatchDevelopment(rollId: String) {
        batchDevCoordinator.cancel(rollId)
        batchProgress.value = null
    }

    /** 封存卷（DEVELOPED → ARCHIVED）。 */
    fun archiveRoll(rollId: String) {
        filmRollUseCase.archiveRoll(rollId) { ok ->
            if (ok) refreshRolls()
        }
    }

    /**
     * R9.5-C1-S2 / F-02：讀取指定卷的詳細資料（照片列表、幀計數等）。
     *
     * **純讀取**：只更新 viewingRollId 與詳情狀態，絕不改變 [activeRollId]。
     * 舊版無條件 `activeRollId = rollId`，導致「拍 A 卷時點進 B 卷看照片」
     * 返回相機後全部記到 B 卷。
     */
    fun openRoll(rollId: String) {
        if (viewingRollId != rollId) {
            progressJob?.cancel()
            batchProgress.value = null
        }
        viewingRollId = rollId
        // F-21-03：每次請求發一個 generation token；只有最新回呼可以寫入
        // Detail 狀態，避免快速 A→B 切換時舊的 A 回呼蓋掉 B 的內容。
        val token = detailTracker.requestDetail(rollId)
        filmRollUseCase.loadRollDetail(rollId) { roll, photos ->
            if (!detailTracker.acceptDetail(token, rollId)) return@loadRollDetail
            currentRoll = roll
            currentRollPhotos = photos
            // F-21-03：Detail 計數只反映瀏覽卷；拍攝卷計數另由 captureRoll 決定，
            // 這裡不再把瀏覽卷的格數寫進拍攝用的 rollExposedFrames。
            // 保留 Detail 自己的幀數供 UI 顯示（currentRollPhotos 已是唯一來源）。
        }
    }

    /**
     * R9.5-C1-S2 / F-02：明確「設為拍攝中卷」——唯一允許改 [activeRollId]
     * 的使用者動作（例如 Roll Detail 的「設為拍攝中」／「繼續拍攝」）。
     * 會 persist，確保重開 App 仍回到同一卷。
     */
    fun selectRollForCapture(rollId: String, onDone: (Boolean) -> Unit = {}) {
        // 直接讀 Room，避免 rollList 非同步刷新造成的 stale-cache 誤拒。
        rollScope.launch {
            val roll = withContext(Dispatchers.IO) {
                try { filmRollRepository.getRoll(rollId) } catch (_: Throwable) { null }
            }
            val ok = roll != null && ActiveRollPolicy.isSelectable(
                ActiveRollPolicy.RollState(roll.rollId, roll.status, roll.remainingCount)
            )
            if (ok) {
                // 切卷 = 底片世代變更：立刻撤掉舊即時影格。
                invalidateLivePreviewFrames()
                activeRollId = rollId
                viewingRollId = rollId
                captureMode = CaptureMode.FilmRoll
                persistCaptureMode()
                openRoll(rollId)
            } else {
                Log.w("SpektraShotViewModel", "選為拍攝中卷被拒絕：$rollId（不存在 / 已滿 / 不可曝光）")
            }
            withContext(Dispatchers.Main) { onDone(ok) }
        }
    }

    /** 離開卷畫面回到相機：清瀏覽態、讓在途 detail 回呼失效、保留拍攝卷（F-02/F-21-03）。 */
    fun onCloseRollScreens() {
        progressJob?.cancel()
        batchProgress.value = null
        viewingRollId = null
        detailTracker.closeDetail()
    }
}

/**
 * MediaStoreSink 的 Android 實作：insert 時設 IS_PENDING=1（Q+），寫入完成後
 * publish 才把 IS_PENDING 設回 0；任何階段失敗由 MediaStorePublishCore 呼叫 delete。
 */
private class ContentResolverMediaStoreSink(
    private val resolver: ContentResolver,
    private val supportsPendingPublish: Boolean
) : MediaStoreSink {
    override fun insert(displayName: String, mimeType: String, relativePath: String): Any? {
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, displayName)
            put(MediaStore.Images.Media.MIME_TYPE, mimeType)
            put(MediaStore.Images.Media.RELATIVE_PATH, relativePath)
            if (supportsPendingPublish) {
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
        }
        return try {
            resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
        } catch (_: Exception) {
            null
        }
    }

    override fun openOutputStream(handle: Any): OutputStream? = try {
        resolver.openOutputStream(handle as Uri)
    } catch (_: Exception) {
        null
    }

    override fun publish(handle: Any): Boolean {
        if (!supportsPendingPublish) return true
        return try {
            val publish = ContentValues().apply {
                put(MediaStore.Images.Media.IS_PENDING, 0)
            }
            resolver.update(handle as Uri, publish, null, null) > 0
        } catch (_: Exception) {
            false
        }
    }

    override fun delete(handle: Any) {
        try {
            resolver.delete(handle as Uri, null, null)
        } catch (_: Exception) {
            // 忽略清理失敗，項目已無法復原
        }
    }
}

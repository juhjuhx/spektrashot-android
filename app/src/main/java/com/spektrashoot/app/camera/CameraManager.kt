package com.spektrashoot.app.camera

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.exifinterface.media.ExifInterface
import android.util.Size
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.core.Camera
import androidx.camera.core.CameraControl
import androidx.camera.core.CameraInfo
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.FocusMeteringResult
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import com.spektrashoot.app.finish.AspectRatioPolicy
import com.spektrashoot.app.finish.CropSpec
import com.spektrashoot.app.finish.AppliedPreviewCrop
import com.spektrashoot.app.finish.PreviewCropPolicy
import com.spektrashoot.app.finish.PreviewRebindPlan
import com.spektrashoot.app.library.CaptureAssetPolicy
import com.spektrashoot.app.diagnostics.OperationTrace
import com.spektrashoot.app.model.FilmPreset
import com.spektrashoot.app.render.FilmPreviewEffect
import com.spektrashoot.app.render.GpuPreviewPolicy
import com.spektrashoot.app.render.GpuPreviewStatus
import com.spektrashoot.app.render.LivePreviewAnalysisGate
import com.spektrashoot.app.ui.state.ControlStatus
import java.io.File
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

enum class CameraState {
    INITIALIZING,
    CAMERA_PERMISSION_REQUESTED,
    CAMERA_OPENED,
    SESSION_CONFIGURED,
    PREVIEW_STREAMING,
    FRAME_RECEIVED,
    CAPTURE_STARTED,
    CAPTURE_SUCCEEDED,
    RENDER_SUCCEEDED,
    SAVE_SUCCEEDED,
    ERROR
}

data class CameraStateRecord(
    val state: CameraState,
    val timestampMs: Long = System.currentTimeMillis(),
    val cameraId: String? = null,
    val surfaceSize: String? = null,
    val errorCode: String? = null,
    val message: String? = null
)

/**
 * R9.9-A：`CameraManager` 本身就是路線層回呼槽的實作者。
 *
 * 這不是新抽象層 —— [CameraCallbackHost] 只宣告這裡本來就已經存在的四個
 * `var` 回呼、能力探測與手動請求入口。抽出來的唯一理由是讓
 * `CameraRouteController` 的註冊／還原／結果比對能在純 JVM 測試裡驗證，
 * 不必為了測「回呼有沒有裝回去」而去啟動一個 Android `Context`。
 */
class CameraManager(private val context: Context) : CameraCallbackHost {

    companion object {
        private const val TAG = "SpektraCameraManager"
    }

    val previewView: PreviewView by lazy {
        PreviewView(context).apply {
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
            scaleType = PreviewView.ScaleType.FIT_CENTER
        }
    }

    // ------------------------------------------------------------------
    // R8 多鏡頭引擎
    // ------------------------------------------------------------------

    /** 掃描產出的鏡頭目錄；null = 尚未掃描（權限尚未授予或掃描失敗）。 */
    var catalog: CameraCatalog? = null
        private set

    /** 目前綁定的鏡頭（來自查目錄或退階結果）。 */
    var activeLens: LensDescriptor? = null

    /**
     * R9.8-C3-03: 目前生效的手動擷取要求。
     *
     * 由 UI 經 [setManualCaptureRequest] 寫入，由 [captureRawDng] 讀取。
     * 只影響下一次快門，不會持續改變預覽 —— 預覽的手動值需要一個
     * 常駐的 Camera2 session，那是另一個切片，不是這裡能假裝做到的。
     */
    @Volatile
    private var manualCaptureRequest: ManualCaptureRequest = ManualCaptureRequest.NONE

    /**
     * R9.8-C3-03 (V13)：目前真正掛在 ImageCapture 上的手動請求。
     *
     * 舊的 `appliedManualOptions` 只記「鍵」，不記「這是哪一版的要求」，
     * 於是快門無法判斷手上這個 ImageCapture 是不是使用者最後要求的那個。
     * 加上 requested/applied 兩個 revision 之後，快門可以誠實地回答
     * 「現在拍會用到哪一組值」。
     */
    @Volatile
    private var boundManualState: BoundManualRequestPolicy.State =
        BoundManualRequestPolicy.State()

    /** 目前綁定的手動鍵（給 log 與診斷用）。 */
    private val appliedManualOptions: ManualJpegRequestPolicy.RequestOptions
        get() = boundManualState.options

    /**
     * R9.8-C3-04 (V13)：最近一次收斂後的自動曝光值。
     *
     * 切到手動模式時，起始值應該用這個 —— 相機在當前光線下自己算出來的
     * 答案 —— 而不是硬體下限（那是最短曝光，幾乎必然全黑）。
     */
    private val aeRecorder = AeObservationRecorder()

    /** 最近一次讀到的手動能力；null 表示尚未探測。 */
    @Volatile
    var manualCapabilities: ManualCameraCapabilities? = null
        private set

    /** 使用者要求的品質模式。 */
    var qualityMode: QualityMode = QualityMode.AUTO
    /** R9.1：輸出比例 id（AspectRatioPolicy.Option.id），由 ViewModel 呼叫設定。 */
    @Volatile var outputAspectRatioId: String = "stock"
        private set

    private val selectionPolicyFor: (CameraCatalog) -> CameraSelectionPolicy =
        { CameraSelectionPolicy(it) }
    private val qualityPolicy = CaptureQualityPolicy()

    /** 目前品質決策（供 UI 顯示降級原因）。 */
    var qualityDecision: CaptureQualityDecision? = null
        private set

    /** R9.3: real CameraX supportedOutputFormats from the last bind (null = never queried). */
    @Volatile
    var lastSupportedOutputFormats: Set<Int>? = null
        private set

    /** R5/B3(i)：最近一次 bind 決定的 CameraX RAW / RAW+JPEG 路由（null = 尚未決定）。 */
    @Volatile
    var lastRawJpegPlan: RawJpegRoutePolicy.Plan? = null
        private set

    /** R5/B3(i)：最近一次 CameraX RAW+JPEG 擷取的 JPEG 伴生檔（cache 暫存，持久化屬後續切片）。 */
    @Volatile
    var lastRawJpegCompanionFile: File? = null
        private set

    /** R5/B3(ii)：最近一次 CameraX RAW 成功對應的 RAW 檔（consumeRawJpegCompanion 配對用；null = 無）。 */
    @Volatile
    private var lastRawJpegRawFile: File? = null

    /** R5/B3(ii)：consumeRawJpegCompanion 的配對/清除鎖。 */
    private val rawJpegCompanionLock = Any()

    /** R5/B3(i)：最近一次 RAW/RAW+JPEG 擷取結果標籤（COMPLETE / RAW_ONLY / FAILED / ...）。 */
    @Volatile
    var lastRawJpegOutcome: String = ""
        private set

    /** R9.3: honest status of the last Ultra HDR resolution (APPLIED / UNSUPPORTED / QUERY_FAILED / ...). */
    @Volatile
    var outputFormatDiagnostic: String = "NOT_REQUESTED"
        private set

    /**
     * M4：最近一次 RAW 能力探測的診斷字串（供 UI / 裝置報告顯示 DEVICE_PENDING）。
     * UNPROBED / RAW_OK(...) / RAW_SENSOR_NOT_DECLARED / PROBE_ERROR: ...
     */
    @Volatile
    var rawCapabilityDiagnostic: String = "UNPROBED"
        private set

    /** R11 A：最近一次 RAW 能力探測所綁定的 camera ID（不再用 facing 去重）。 */
    private var rawProbedCameraId: String? = null

    /** R11 A：RAW/DNG zoom/crop 與 EV 控制狀態（epoch 守門、requested/confirmed 分開）。 */
    private val dngControlState = RawDngControlState()

    private var lastLifecycleOwner: LifecycleOwner? = null
    /** R06-R99-01: owner the current preview/capture session is bound to.
     *  Null means no successful bind yet (or the last bind failed), which
     *  makes the next startCamera() bind unconditionally. */
    private var boundOwner: LifecycleOwner? = null

    // ------------------------------------------------------------------
    // C1-LIVE-PREVIEW：同一 CameraX session 的即時底片效果影格流
    // ------------------------------------------------------------------

    /**
     * 綁定在同一個 bindToLifecycle 的 ImageAnalysis（KEEP_ONLY_LATEST、
     * RGBA_8888、低解析度）。它只是即時預覽的影格來源：不另開 Camera2
     * session、不持有也不複製光譜引擎。
     */
    private var liveAnalysis: ImageAnalysis? = null
    private var liveAnalysisExecutor: ExecutorService? = null

    /** 即時分析影格是否真的流入（false → UI 明示原生預覽、無即時底片效果）。 */
    @Volatile
    var livePreviewActive: Boolean = false
        private set

    /**
     * P0 急修：預覽幾何狀態（來源、尺寸、寫入時的 bind epoch）。
     *
     * 過去 previewFrameWidth/Height 只在 ImageAnalysis 的 analyzer 裡寫入；分析
     * 建不起來、綁不上或 toBitmap 丢例外時永遠是 0×0，UI 的 geometryReady 也就
     * 永遠 false（整片黑遮罩蓋住原生 Preview）。現在由公開 CameraX API
     * `preview.resolutionInfo.resolution` 於綁定成功後立即確認幾何，分析幀只是
     * 更新，且不得覆蓋同一個 bind epoch 的 BOUND_PREVIEW。
     *
     * 規則本身在純 Kotlin 的 [PreviewGeometryPolicy]（JVM 可測）；這裡只持有
     * 一個不可變快照，避免舊 callback 寫到新 session。
     */
    @Volatile
    private var previewGeometry: PreviewGeometryPolicy.Geometry = PreviewGeometryPolicy.NONE

    /** P0 STEER：序列化 previewGeometry 與 bindEpoch 的讀寫；舊 epoch 的 callback 不能寫進新 session。 */
    private val previewGeometryLock = Any()

    /** P0 STEER：分析 attempt 世代。新綁定／放下分析都 +1，在途舊 analyzer 的影格一律丟棄。 */
    @Volatile
    private var analysisAttempt: Long = 0L

    /** 即時分析幀上次轉成 Bitmap 的時間（elapsedRealtime）；節流用。 */
    @Volatile
    private var lastConvertMs: Long = -1L

    /** 已確認的像素尺寸（未旋轉的感測器方向）；0 = 尚未確認。 */
    val previewFrameWidth: Int get() = previewGeometry.width
    val previewFrameHeight: Int get() = previewGeometry.height
    val previewGeometrySource: PreviewGeometryPolicy.Source get() = previewGeometry.source
    val previewGeometryBindEpoch: Long get() = previewGeometry.epoch

    /**
     * P0 STEER：一次讀出同一份幾何快照（寬、高、來源、epoch 一起）。
     * ViewModel 只用這一份算 CropSpec，不把分開讀到的寬高拼成新舊混合的幾何。
     */
    fun currentPreviewGeometry(): PreviewGeometryPolicy.Geometry = synchronized(previewGeometryLock) {
        previewGeometry
    }

    /** 幾何已由公開 API 確認（綁定尺寸或分析幀）且屬於當前 bind epoch。 */
    val previewGeometryConfirmed: Boolean
        get() = synchronized(previewGeometryLock) { previewGeometry.confirmedAt(bindEpoch) }

    /** 寫入預覽幾何；回傳 true 表示數值真的變了。epoch 檢查與寫入在同一鎖內線性化。 */
    private fun markPreviewGeometry(
        width: Int,
        height: Int,
        source: PreviewGeometryPolicy.Source,
        epoch: Long
    ): Boolean {
        synchronized(previewGeometryLock) {
            if (epoch != bindEpoch) return false
            val before = previewGeometry
            val after = PreviewGeometryPolicy.apply(before, width, height, source, epoch, bindEpoch)
            if (after == before) return false
            previewGeometry = after
            // P0 後續（Codex P2）：幾何後到確認時清掉暫時性的「未確認」原因，
            // 但保留真正的 GPU／分析降級原因。
            if (after.confirmedAt(bindEpoch)) {
                previewDegradedReason =
                    PreviewGeometryPolicy.clearTransientReasonOnConfirmed(previewDegradedReason)
            }
            return true
        }
    }

    private fun resetPreviewGeometry() {
        synchronized(previewGeometryLock) {
            previewGeometry = PreviewGeometryPolicy.NONE
        }
    }

    /**
     * 即時底片預覽影格回呼；在分析執行緒上被呼叫。bitmap 的所有權交給
     * 回呼（必須 recycle 或交給有界的 LiveFilmPreviewPipeline）。
     */
    @Volatile
    var onLivePreviewFrame: ((Bitmap, Int, Long) -> Unit)? = null

    /**
     * DOTS-02 GPU PREVIEW：CameraX PREVIEW-only CameraEffect 的狀態回報
     * （主執行緒）。只有真的完成 GPU 幀才會回報 ACTIVE。
     */
    var onGpuPreviewStatus: ((GpuPreviewStatus) -> Unit)? = null

    @Volatile
    var gpuPreviewStatus: GpuPreviewStatus = GpuPreviewStatus.IDLE
        private set

    private var gpuPreviewEffect: FilmPreviewEffect? = null
    private var gpuEffectGeneration: Long = 0L
    private var gpuPendingRebindOwner: LifecycleOwner? = null
    private val lifecycleRebindState = AtomicBoolean(false)
    /**
     * P0 #43：一次候選嘗試實際建立並交給 CameraX binder 的 use cases。
     * PreviewBindRunner 以它為 opaque use cases，失敗／取消時呼叫 cleanupOnce()
     * 關掉這次候選的資源，絕不重用已失敗的 use cases。
     */
    private class BindCandidateUseCases(
        val candidate: PreviewBindCandidatePolicy.Candidate
    ) {
        var attempt: Long = 0L
        var preview: Preview? = null
        var imageCapture: ImageCapture? = null
        var analysis: ImageAnalysis? = null
        var executor: java.util.concurrent.ExecutorService? = null
        var effect: FilmPreviewEffect? = null
        var previewPlan: PreviewManualPolicy.Plan? = null
        var manualOptions: ManualJpegRequestPolicy.RequestOptions? = null
        var appliedRevision: Long = 0L
        var decision: CaptureQualityDecision? = null
        var rawPlan: RawJpegRoutePolicy.Plan? = null
        var cleanupAction: () -> Unit = {}
        private var cleaned = false
        fun cleanupOnce() {
            if (cleaned) return
            cleaned = true
            runCatching { cleanupAction() }
        }
    }

    /** P0 #107 r6：升層被拍攝中打斷時由閘門記下要升的層；slot 釋放後只補綁一次。 */
    private val stageEscalation = StageEscalationGate()
    private var gpuPreviewFailed = false
    /** P0 #43：升層（WITH_ANALYSIS / WITH_GPU）失敗過的層，本 epoch 不再自動重試，避免無限重綁。 */
    private var analysisEscalationFailed = false
    private var gpuEscalationFailed = false

    /** P0 #107：GPU 首幀看門狗，只在「前景・串流中」計時（ON_STOP 暫停，串流恢復重新計時）。 */
    private val gpuWatchdog: GpuFirstFrameWatchdog by lazy {
        GpuFirstFrameWatchdog(
            PreviewStagePolicy.GPU_FIRST_FRAME_TIMEOUT_MS,
            object : GpuFirstFrameWatchdog.Scheduler {
                override fun postDelayed(runnable: Runnable, delayMs: Long) { mainHandler.postDelayed(runnable, delayMs) }
                override fun removeCallbacks(runnable: Runnable) { mainHandler.removeCallbacks(runnable) }
            }
        )
    }
    private var gpuWatchdogObserver: LifecycleEventObserver? = null
    private var gpuWatchdogObserverOwner: LifecycleOwner? = null
    private var gpuPreviewPreset: FilmPreset? = null
    private var gpuPreviewStrength: Float = 1f

    /** VM 狀態刷新時同步當前底片；只更新 shader 參數，不重新綁定。 */
    fun setGpuPreviewFilm(preset: FilmPreset?, strength: Float) {
        gpuPreviewPreset = preset
        gpuPreviewStrength = strength
        gpuPreviewEffect?.setFilm(preset, strength)
    }

    // ── A02-R: single crop authority ──────────────────────────────────────
    // CropSpec.normalizedCropRect is the only crop geometry source. Preview
    // stays full-frame (no CameraX ViewPort crop, no RestrictedApi); the GPU
    // SurfaceProcessor matrix, the CPU ROI draw and the in-app mask all derive
    // from it, and export consumes the same CropSpec.

    @Volatile private var previewCropFilmAspectW: Float = 0f
    @Volatile private var previewCropFilmAspectH: Float = 0f
    @Volatile var lastPreviewCropSpec: CropSpec? = null
        private set
    /** Display rotation applied as Preview/ImageCapture targetRotation (0/90/180/270). */
    @Volatile var lastPreviewDisplayRotation: Int = 0
        private set
    /**
     * A02 — CameraX image rotation (sensor → display) in degrees. This is the
     * value CropSpec.displayNormalizedRect / glCropQuadMatrix expect. It is
     * never the display-surface rotation passed to setTargetRotation.
     */
    @Volatile var lastPreviewImageRotation: Int = 0
        private set
    /**
     * A02-R — A geometry change is waiting to be committed. 0×0 / unbound /
     * deferred-pending specs never clear this latch; only a real commit does.
     */
    @Volatile var previewCropDirty: Boolean = false
        private set
    /** A02-R — geometry last pushed to the renderer for the current [bindEpoch]. */
    @Volatile var appliedPreviewCrop: AppliedPreviewCrop? = null
        private set
    /** A rotation change still needs a Preview rebind (deferred while a capture is in flight). */
    @Volatile private var previewCropRebindPending: Boolean = false
    /** A02-R — aspect ratio requested while a capture was pending; applied once slots drain. */
    @Volatile var pendingAspectRatioId: String? = null
        private set

    /**
     * ViewModel hands the exact export CropSpec here so preview renderer and
     * render/export share one normalized ROI. Also records the film-format
     * aspect so a later rebind (applyAspectRatio / lens switch) keeps the same
     * geometry. 0×0 / unbound specs mark the latch but never consume it: the
     * first real frame (or matching bind epoch) commits the latest geometry
     * exactly once.
     */
    fun syncPreviewCrop(
        spec: CropSpec,
        filmFormatAspectW: Float = 0f,
        filmFormatAspectH: Float = 0f
    ) {
        val filmChanged = previewCropFilmAspectW != filmFormatAspectW ||
            previewCropFilmAspectH != filmFormatAspectH
        previewCropFilmAspectW = filmFormatAspectW
        previewCropFilmAspectH = filmFormatAspectH
        // Do not silently overwrite the applied rotation gate: a display
        // rotation difference goes through the same rebind/defer logic.
        val displayDegrees = currentDisplayRotationDegrees()
        if (displayDegrees != lastPreviewDisplayRotation) {
            onPreviewDisplayRotationChanged(displayDegrees)
        }
        // P0 STEER：ROI 必須是「這個 bind epoch 確認的幾何」算出來的；舊鏡頭／舊畫幅／
        // 舊解析度的 CropSpec 不能存成待 commit 的 spec，否則新 bind 會蓋上新 epoch。
        val geometry = currentPreviewGeometry()
        val geometryMatches = geometry.width <= 0 ||
            (spec.sourceWidth == geometry.width && spec.sourceHeight == geometry.height)
        if (PreviewCropPolicy.isUsablePreviewCrop(spec) && geometryMatches) {
            if (lastPreviewCropSpec != spec) previewCropDirty = true
            lastPreviewCropSpec = spec
        } else {
            // 0×0 before the first frame: keep the latch dirty, never clear it.
            if (lastPreviewCropSpec != spec) previewCropDirty = true
            if (PreviewCropPolicy.isUsablePreviewCrop(spec) && !geometryMatches) {
                lastPreviewCropSpec = null
            }
        }
        if (filmChanged) previewCropDirty = true
        commitPreviewCropIfPossible()
        maybeRunDeferredPreviewCropRebind()
    }

    /** Called by UI when the display rotation changes (0/90/180/270 degrees). */
    fun onPreviewDisplayRotationChanged(rotationDegrees: Int) {
        val normalized = ((rotationDegrees % 360) + 360) % 360
        if (normalized == lastPreviewDisplayRotation) return
        lastPreviewDisplayRotation = normalized
        previewCropDirty = true
        // Preview targetRotation / TransformationInfo are fixed at bind;
        // rebind so 0/90/180/270 all get the updated targetRotation. While a
        // capture is in flight the rebind is deferred, never dropped.
        requestPreviewCropRebind()
        maybeRunDeferredPreviewCropRebind()
    }

    /**
     * Requests a Preview rebind for a display-rotation change. Runs immediately
     * when possible; otherwise marks [previewCropRebindPending] so the deferred
     * gate runs it once in-flight captures drain.
     */
    private fun requestPreviewCropRebind() {
        val canBind = boundOwner != null && camera != null
        when (PreviewCropPolicy.planRebind(true, pendingCaptures, canBind)) {
            PreviewRebindPlan.REBIND_NOW -> {
                previewCropRebindPending = false
                val owner = lastLifecycleOwner ?: boundOwner
                if (owner != null) bindPreviewAndCapture(owner)
            }
            PreviewRebindPlan.DEFER -> previewCropRebindPending = true
            PreviewRebindPlan.NONE -> {}
        }
    }

    /** Runs a deferred geometry rebind once no capture is in flight. */
    private fun maybeRunDeferredPreviewCropRebind() {
        val canBind = boundOwner != null && camera != null
        if (!PreviewCropPolicy.shouldRunDeferredRebind(previewCropRebindPending, pendingCaptures, canBind)) return
        previewCropRebindPending = false
        val owner = lastLifecycleOwner ?: boundOwner
        if (owner != null) bindPreviewAndCapture(owner)
    }

    private fun currentDisplayRotationDegrees(): Int =
        surfaceRotationToDegrees(previewView.display?.rotation ?: android.view.Surface.ROTATION_0)

    private fun surfaceRotationToDegrees(surfaceRotation: Int): Int = when (surfaceRotation) {
        android.view.Surface.ROTATION_90 -> 90
        android.view.Surface.ROTATION_180 -> 180
        android.view.Surface.ROTATION_270 -> 270
        else -> 0
    }

    /**
     * Picks a deterministic Preview stream size BEFORE bind. CameraX Preview
     * defaults to HIGHEST_AVAILABLE_STRATEGY, so the stream resolution is not
     * stable enough to derive a pre-bind ViewPort crop rect. We query the
     * camera's SurfaceTexture output sizes, keep the native CameraX aspect
     * (4:3 or 16:9), and cap at 1920 long edge so GL preview cost stays bounded.
     */
    private fun choosePreviewSize(supported: List<Size>, nativeAspect: Int?): Size? {
        if (supported.isEmpty()) return null
        val targetRatio = if (nativeAspect == 1) 16.0 / 9.0 else 4.0 / 3.0
        val matching = supported.filter { size ->
            size.width > 0 && size.height > 0 && size.width >= size.height &&
                kotlin.math.abs(size.width.toDouble() / size.height - targetRatio) <= 0.03
        }
        val landscape = matching.ifEmpty {
            supported.filter { it.width > 0 && it.height > 0 && it.width >= it.height }
        }
        if (landscape.isEmpty()) return null
        val capped = landscape.filter { maxOf(it.width, it.height) <= 1920 }
        val pool = capped.ifEmpty { landscape }
        return pool.maxByOrNull { it.width.toLong() * it.height.toLong() }
    }

    /**
     * A02-R — the single place preview geometry reaches the renderer. Runs only
     * when the spec is usable, a camera is bound, no geometry rebind is queued
     * and no aspect-ratio change is still waiting for in-flight captures.
     */
    private fun commitPreviewCropIfPossible() {
        val spec = lastPreviewCropSpec
        val canCommit = PreviewCropPolicy.shouldCommitPreviewCrop(
            spec = spec,
            hasBoundCamera = camera != null && boundOwner != null,
            rebindPending = previewCropRebindPending,
            pendingAspectRatioId = pendingAspectRatioId
        )
        if (!canCommit || spec == null) return
        // P0 STEER：只 commit 屬於「這個 bind epoch 已確認幾何」的 ROI。
        val geometry = currentPreviewGeometry()
        if (geometry.width > 0 &&
            (spec.sourceWidth != geometry.width || spec.sourceHeight != geometry.height)
        ) return
        if (!previewCropDirty && appliedPreviewCrop?.bindEpoch == bindEpoch) return
        val mirrored = currentLensFacing == CameraSelector.LENS_FACING_FRONT
        val rotation = lastPreviewImageRotation
        gpuPreviewEffect?.setPreviewCropSpec(
            cropSpec = spec,
            rotationDegrees = rotation,
            isMirrored = mirrored
        )
        appliedPreviewCrop = AppliedPreviewCrop(
            spec = spec,
            rotationDegrees = rotation,
            isMirrored = mirrored,
            bindEpoch = bindEpoch
        )
        previewCropDirty = false
    }

    /**
     * 關閉即時預覽影格流。呼叫端：重新綁定前、綁定失敗、release()。
     * 一律 clearAnalyzer 再 shutdownNow，確保沒有影格在背景堆積。
     */
    private fun stopLivePreview() {
        val wasActive = livePreviewActive
        livePreviewActive = false
        // P0 #107：舊綁定的看門狗期限／生命週期觀察者隨著停用失效。
        gpuWatchdog.disarm()
        gpuWatchdogObserver?.let { old -> gpuWatchdogObserverOwner?.lifecycle?.removeObserver(old) }
        gpuWatchdogObserver = null
        gpuWatchdogObserverOwner = null
        stageEscalation.clear()
        gpuPendingRebindOwner = null
        lastConvertMs = -1L
        lifecycleRebindState.set(false)
        // P0 STEER：先讓在途 analyzer 世代過期，再放下分析。
        analysisAttempt++
        resetPreviewGeometry()
        liveAnalysis?.clearAnalyzer()
        liveAnalysis = null
        liveAnalysisExecutor?.shutdownNow()
        liveAnalysisExecutor = null
        if (wasActive) {
            // 標籤需立刻回落為「原生預覽」，不能等下一幀才更新。
            val epochAtStop = bindEpoch
            mainHandler.post { if (epochAtStop == bindEpoch) onStateChanged?.invoke(currentState) }
        }
    }

    /**
     * 掃描所有鏡頭能力。必須在背景執行緒呼叫（同步阻塞讀 characteristics）。
     * 由 startCamera 在首次取得權限後排進 executor。
     */
    private fun scanCapabilities() {
        val result = CameraCapabilityScanner.scan(context)
        catalog = result
        mainHandler.post {
            activeLens = boundCameraFacts.boundCameraId?.let(result::byCameraId)
            if (!result.isEmpty()) {
                logState(
                    currentState,
                    message = "鏡頭目錄就緒：${result.lenses.size} 顆" +
                        "（後置可綁 ${result.backLensOptions.size}）"
                )
            } else {
                logState(currentState, message = "鏡頭掃描無結果：${result.diagnostic}")
            }
        }
    }

    /**
     * 依 Camera ID 選擇鏡頭並重新綁定。
     *
     * 選擇由 [CameraSelectionPolicy] 決定（含退階）；綁定失敗時退回
     * 純 lensFacing selector 並記錄 fellBack，不讓預覽黑畫面。
     */
    fun selectLens(cameraId: String?) {
        val catalog = catalog ?: run {
            logState(currentState, message = "鏡頭目錄尚未就緒，選擇忽略")
            return
        }
        val result = selectionPolicyFor(catalog).select(cameraId)
        if (result == null) {
            logState(CameraState.ERROR, errorCode = "LENS_UNAVAILABLE", message = "無可綁定鏡頭")
            return
        }
        if (pendingCaptures != 0) {
            // P0 #107 C：拍攝寫入中先記下鏡頭要求，slot 釋放後再套用（不靜默丟掉）。
            if (cameraId != null) pendingLensId = cameraId
            controlNote = ControlRequestPolicy.LENS_BUSY_LATCHED
            logState(currentState, message = controlNote)
            return
        }
        val blocked = ControlRequestPolicy.lensBlockedReason(cameraId in exposedIds, result.fellBack)
        if (blocked != null) {
            controlNote = blocked
            logState(currentState, message = blocked)
            return
        }
        pendingLensId = null
        resetForLensChange()
        currentLensFacing = result.boundLens.lensFacing
        selected = result
        pendingLensSelection = result
        // Only an explicitly exposed ID may reach the selector.
        val owner = lastLifecycleOwner
        if (owner != null) {
            bindPreviewAndCapture(owner)
        }
    }

    /** R9.1：設定輸出比例並重新綁定（原生 4:3 / 16:9 需要重建 ImageCapture）。 */
    fun applyAspectRatio(id: String) {
        val option = com.spektrashoot.app.finish.AspectRatioPolicy.fromId(id)
        if (option.id == outputAspectRatioId && pendingAspectRatioId == null) return
        if (pendingCaptures != 0) {
            // A02-R: never drop the request while a capture is in flight; keep
            // the latest selection and apply it once the slots drain.
            pendingAspectRatioId = option.id
            return
        }
        pendingAspectRatioId = null
        if (option.id == outputAspectRatioId) return
        outputAspectRatioId = option.id
        previewCropRebindPending = false
        previewCropDirty = true
        val owner = lastLifecycleOwner
        if (owner != null) bindPreviewAndCapture(owner)
    }

    /** A02-R: applies the aspect ratio that was requested while captures were pending. */
    private fun tryApplyPendingAspectRatio() {
        val pending = pendingAspectRatioId ?: return
        if (pendingCaptures != 0) return
        pendingAspectRatioId = null
        if (!PreviewCropPolicy.hasPendingAspectRatio(outputAspectRatioId, pending)) return
        outputAspectRatioId = pending
        previewCropRebindPending = false
        previewCropDirty = true
        val owner = lastLifecycleOwner
        if (owner != null) bindPreviewAndCapture(owner)
    }

    /** P0 #107 C: applies the lens switch that was requested while captures were pending. */
    private fun tryApplyPendingLens() {
        val id = pendingLensId ?: return
        if (pendingCaptures != 0) return
        pendingLensId = null
        selectLens(id)
    }

    /** 套用品質模式並重新綁定（captureMode 需在 build 時指定）。 */
    fun applyQualityMode(mode: QualityMode) {
        if (pendingCaptures != 0) return
        qualityMode = mode
        val owner = lastLifecycleOwner
        if (owner != null) {
            bindPreviewAndCapture(owner)
        }
    }

    /** M4：該鏡頭在 UI 上可出示的品質模式（無 RAW 能力就不會出現 RAW）。
     *  R9.3: ULTRA_HDR is filtered against the REAL bind-time capability —
     *  never offered when the pipeline did not advertise JPEG_ULTRA_HDR. */
    fun availableQualityModes(): List<QualityMode> {
        val modes = qualityPolicy.availableModes(activeLens)
        val supported = lastSupportedOutputFormats
            ?.contains(OutputFormatPolicy.OUTPUT_FORMAT_JPEG_ULTRA_HDR) == true
        return if (supported) modes else modes.filter { it != QualityMode.ULTRA_HDR }
    }

    /** M4：循環切換品質模式，回傳切換後的模式。真實呼叫 applyQualityMode → 重新 bind。 */
    fun cycleQualityMode(): QualityMode {
        val modes = availableQualityModes()
        val idx = modes.indexOf(qualityMode).coerceAtLeast(0)
        val next = modes[(idx + 1) % modes.size]
        applyQualityMode(next)
        return next
    }

    /**
     * M4 / R11 A：探測「實際綁定／選定 camera ID」的 RAW_SENSOR 能力。
     * 純讀 CameraCharacteristics、不開相機，必須在背景執行緒呼叫。
     * 以 rawProbedCameraId 避免重複探測；不再用 facing 取同朝向第一顆。
     * 跨 rebind epoch 的舊回讀一律丟棄，不寫入新 session 狀態。
     */
    private fun probeRawCapabilities() {
        val targetId = boundCameraFacts.boundCameraId
            ?: selected?.requestedLens?.cameraId
            ?: activeLens?.cameraId
        val epoch = bindEpoch
        if (targetId == null) {
            rawCapabilityDiagnostic = "CAMERA_ID_UNRESOLVED"
            return
        }
        if (rawProbedCameraId == targetId) return
        val caps = RawCaptureCapabilities.probe(context, targetId)
        if (epoch != bindEpoch) {
            Log.i(
                TAG,
                "RAW 能力探測結果丟棄：rebind epoch 已變 ($epoch -> $bindEpoch, camera=$targetId)"
            )
            return
        }
        if (rawProbedCameraId == targetId) return
        rawProbedCameraId = targetId
        rawCapabilityDiagnostic = caps.diagnostic
        mainHandler.post {
            if (epoch != bindEpoch) return@post
            logState(
                currentState,
                message = "RAW 能力：${caps.diagnostic}" +
                    if (!caps.supportsRawSensor) "（RAW 模式將誠實退回 JPEG / DEVICE_PENDING）" else ""
            )
        }
    }

    private var pendingLensSelection: CameraSelectionPolicy.SelectionResult? = null
    /** P0 #107 C：拍攝寫入中收到的鏡頭切換要求，releaseCaptureSlot 後補套用。 */
    private var pendingLensId: String? = null
    private var selected: CameraSelectionPolicy.SelectionResult? = null
    @Volatile var bindEpoch = 0L
        private set
    var exposedIds = emptySet<String>()
        private set
    @Volatile var activePhysicalId: String? = null
        private set
    var lastStill: String? = null
        private set
    val hasFlash get() = camera?.cameraInfo?.hasFlashUnit() == true
    private var streaming = false

    /**
     * P0 急修：可選功能（GPU 底片效果／即時分析）無法加入本次綁定而降級時的原因。
     * null = 完整綁定。UI 必須明示降級，不能假裝有即時底片效果。
     */
    @Volatile
    var previewDegradedReason: String? = null
        private set

    /** P0 急修：最近一次綁定失敗的訊息（null = 沒有失敗）；UI 據此顯示錯誤與重試。 */
    @Volatile
    var lastBindError: String? = null
        private set

    /**
     * P0 #107：分層取景目前所在層（NATIVE_ONLY → WITH_ANALYSIS → WITH_GPU）。
     * 冷啟動從只有 Preview + ImageCapture 的最小路徑開始，串流起來後逐層升級。
     */
    @Volatile
    var previewStage: PreviewStagePolicy.Stage = PreviewStagePolicy.Stage.NATIVE_ONLY
        private set

    /** 上一次 bind 要求的層級；與實際回報的 boundCandidate／previewStage 分開。 */
    @Volatile
    var previewRequestedStage: PreviewStagePolicy.Stage = PreviewStagePolicy.Stage.NATIVE_ONLY
        private set

    /** 最近一次成功綁定的候選種類（null = 尚未綁定）。 */
    @Volatile
    var boundCandidateKind: PreviewBindCandidatePolicy.Kind? = null
        private set

    /** 最近一次綁定嘗試的有限候選摘要（kind:ok / kind:fail），不循環重綁。 */
    @Volatile
    var lastBindAttemptSummary: String = ""
        private set

    /** 當次 bind epoch 第一個套用成功的影格來源與 epoch；-1 = 尚無。 */
    @Volatile
    var firstAppliedFrameEpoch: Long = -1L
        private set

    @Volatile
    var firstAppliedFrameSource: String? = null
        private set

    /**
     * P0 #107 lane A 第 2 項：當次 bind epoch 是否已有「分析影格」真實像素證據。
     * 只在分析器交付當次 epoch 的影格時寫入；新綁定重置。
     */
    @Volatile
    private var analysisFirstFrameEpoch: Long = -1L

    /**
     * P0 #107 lane A 第 2 項：目前取景證據。`STREAMING` 只是串流狀態，不等於可見像素；
     * 只有分析幀或 GPU 首幀到達才算真正的首幀證據（見 [PreviewEvidencePolicy]）。
     */
    fun previewEvidence(): PreviewEvidencePolicy.Evidence {
        val epoch = bindEpoch
        return PreviewEvidencePolicy.evidence(
            streaming = streaming,
            analysisFrameSeen = analysisFirstFrameEpoch == epoch && epoch > 0L,
            gpuFrameSeen = gpuPreviewStatus == GpuPreviewStatus.ACTIVE
        )
    }

    val canCapture get() = streaming && imageCapture != null && camera != null &&
        previewView.previewStreamState.value == PreviewView.StreamState.STREAMING &&
        previewGeometryConfirmed

    fun retryPreview() {
        if (pendingCaptures != 0) return
        val owner = lastLifecycleOwner ?: return
        // P0 急修：重試要真的重新嘗試可選功能（GPU 底片預覽／分析幀），先清除上次的降級與失敗標記。
        gpuPreviewFailed = false
        analysisEscalationFailed = false
        gpuEscalationFailed = false
        if (gpuPreviewStatus == GpuPreviewStatus.FAILED) emitGpuStatus(GpuPreviewStatus.IDLE)
        previewDegradedReason = null
        lastBindError = null
        if (cameraProvider == null) startCamera(owner) else bindPreviewAndCapture(owner)
    }
    /** 實際硬體回讀（torchState LiveData），不是使用者要求的 [requestedTorchOn]。 */
    val isTorchOn
        get() = camera?.cameraInfo?.torchState?.value == androidx.camera.core.TorchState.ON ||
            confirmedTorchOn

    /** C2：使用者要求開補光（requested），與實際回讀分開。 */
    @Volatile var requestedTorchOn: Boolean = false
        private set

    /** C2：硬體回讀的補光狀態，只在 torchState observer／refresh 時更新。 */
    @Volatile var confirmedTorchOn: Boolean = false
        private set

    @Volatile var torchReadback: Camera2ControlPolicy.TorchReadback =
        Camera2ControlPolicy.TorchReadback()
        private set

    @Volatile var torchStatus: com.spektrashoot.app.ui.state.ControlStatus =
        com.spektrashoot.app.ui.state.ControlStatus.IDLE
        private set

    private var torchRequestPending = false
    private var torchFailed = false
    private var torchFailureReason: String? = null
    private var torchSerial = 0L

    private var meterRevision = 0L
    var holdingMeter = false
        private set

    fun toggleTorch() {
        val blocked = ControlRequestPolicy.torchBlockedReason(hasFlash, pendingCaptures)
        if (blocked != null) {
            controlNote = blocked
            if (!hasFlash) {
                torchSerial++
                requestedTorchOn = false
                torchRequestPending = false
                torchFailed = false
                torchFailureReason = null
                syncTorchReadback()
            }
            logState(currentState, message = blocked)
            onStateChanged?.invoke(currentState)
            return
        }
        val cam = camera ?: return
        val epoch = bindEpoch
        val target = !requestedTorchOn
        val serial = ++torchSerial
        requestedTorchOn = target
        torchRequestPending = true
        torchFailed = false
        torchFailureReason = null
        syncTorchReadback()
        applyFlashModeToCurrentUseCase("torch_request")
        controlNote = "補光請求中"
        onStateChanged?.invoke(currentState)
        try {
            val request = cam.cameraControl.enableTorch(target)
            request.addListener({
                if (!Camera2ControlPolicy.acceptCallback(epoch, bindEpoch, serial, torchSerial)) {
                    return@addListener
                }
                torchRequestPending = false
                val ok = runCatching { request.get() }.isSuccess
                if (!ok) {
                    torchFailed = true
                    torchFailureReason = Camera2ControlPolicy.TORCH_FAILED
                    requestedTorchOn = confirmedTorchOn
                    controlNote = "補光不可用"
                } else {
                    controlNote = "補光更新"
                }
                syncTorchReadback()
                applyFlashModeToCurrentUseCase("torch_future")
                logState(currentState, message = controlNote)
                onStateChanged?.invoke(currentState)
            }, ContextCompat.getMainExecutor(context))
        } catch (_: Throwable) {
            torchRequestPending = false
            torchFailed = true
            torchFailureReason = Camera2ControlPolicy.TORCH_FAILED
            requestedTorchOn = confirmedTorchOn
            controlNote = "補光不可用"
            syncTorchReadback()
            applyFlashModeToCurrentUseCase("torch_catch")
            logState(currentState, message = controlNote)
            onStateChanged?.invoke(currentState)
        }
    }

    private fun syncTorchReadback() {
        val rb = Camera2ControlPolicy.torchReadback(
            hasFlash = hasFlash,
            requestedOn = requestedTorchOn,
            confirmedOn = confirmedTorchOn,
            inFlight = torchRequestPending,
            failed = torchFailed,
            reason = torchFailureReason
        )
        torchReadback = rb
        torchStatus = rb.status
    }

    var supportsAeLock = false
        private set
    var supportsDaylight = false
        private set
    @Volatile var aeLocked: Boolean? = null
        private set
    @Volatile var daylight: Boolean? = null
        private set
    var controlNote = ""
        private set
    private var controlSerial = 0L

    @SuppressLint("UnsafeOptInUsageError")
    fun requestAutoOptions(lock: Boolean? = null, sun: Boolean? = null) {
        val cam = camera ?: return
        if (pendingCaptures != 0 || qualityDecision?.requiresDngPath == true) return
        val options = androidx.camera.camera2.interop.CaptureRequestOptions.Builder()
        if (lock != null && supportsAeLock && !previewManualPlan.applyExposure) {
            options.setCaptureRequestOption(android.hardware.camera2.CaptureRequest.CONTROL_AE_LOCK, lock)
        } else if (sun != null && supportsDaylight) {
            options.setCaptureRequestOption(android.hardware.camera2.CaptureRequest.CONTROL_AWB_MODE,
                if (sun) android.hardware.camera2.CaptureRequest.CONTROL_AWB_MODE_DAYLIGHT
                else android.hardware.camera2.CaptureRequest.CONTROL_AWB_MODE_AUTO)
        } else return
        val epoch = bindEpoch
        val serial = ++controlSerial
        val future = androidx.camera.camera2.interop.Camera2CameraControl.from(cam.cameraControl)
            .addCaptureRequestOptions(options.build())
        controlNote = "請求中"
        onStateChanged?.invoke(currentState)
        future.addListener({
            if (epoch == bindEpoch && serial == controlSerial) {
                controlNote = if (runCatching { future.get() }.isFailure) "請求未套用" else "以預覽讀回為準"
                onStateChanged?.invoke(currentState)
            }
        }, ContextCompat.getMainExecutor(context))
    }

    private fun resetForLensChange() {
        manualCaptureRequest = ManualCaptureRequest.NONE
        manualCapabilities = null
        currentFlashMode = ImageCapture.FLASH_MODE_OFF
        flashConfirmedMode = -1
        flashUseCaseMode = -1
        flashStatus = ControlStatus.IDLE
        flashFailureReason = null
        flashFeedbackEpoch = bindEpoch
        previewCropRebindPending = false
        manualExposureSerial++
        manualExposureDivergences = 0
        manualExposureActive = false
        manualExposureAeOffActive = false
        camera2ManualOptionsApplied = false
        lastReadbackAeMode = null
        lastReadbackIso = null
        lastReadbackExposureNs = null
        manualExposureReadback = Camera2ControlPolicy.ExposureReadback()
        requestedTorchOn = false
        confirmedTorchOn = false
        torchRequestPending = false
        torchFailed = false
        torchFailureReason = null
        torchSerial++
        syncTorchReadback()
        previewManualPlan = PreviewManualPolicy.plan(null)
        analysisEscalationFailed = false
        gpuEscalationFailed = false
        previewStage = PreviewStagePolicy.Stage.NATIVE_ONLY
        dngControlState.reset()
        rawProbedCameraId = null
    }

    private val executor: ExecutorService = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())

    private var cameraProvider: ProcessCameraProvider? = null
    private var camera: Camera? = null
    private var preview: Preview? = null
    private var imageCapture: ImageCapture? = null

    var currentLensFacing: Int = CameraSelector.LENS_FACING_BACK
        private set

    var currentFlashMode: Int = ImageCapture.FLASH_MODE_AUTO
        private set

    /** 使用者要求的閃燈模式（OFF/AUTO/ON）；與 torch 要求分開。 */
    val flashRequestedMode: Int get() = currentFlashMode

    /** 最近一次 use-case／拍攝結果確認的閃燈模式；-1 = 尚未確認。 */
    @Volatile
    var flashConfirmedMode: Int = -1
        private set

    @Volatile
    var flashStatus: ControlStatus = ControlStatus.IDLE
        private set

    @Volatile
    var flashFailureReason: String? = null
        private set

    /** 實際寫進 ImageCapture 的 use-case 模式（真讀回），供診斷與 UI 區分要求/確認。 */
    @Volatile
    var flashUseCaseMode: Int = -1
        private set

    @Volatile
    var flashFeedbackEpoch: Long = -1L
        private set

    /** vc91：最近一張 JPEG 的 EXIF FLASH 實拍回讀（真機欄位可能缺失，如實記 -1）。 */
    @Volatile
    var flashLastShotMode: Int = -1
        private set

    @Volatile
    var flashLastShotExif: Int = -1
        private set

    @Volatile
    var flashLastShotMismatch: String? = null
        private set

    var currentState: CameraState = CameraState.INITIALIZING
        private set

    /**
     * R9.4-B — 由「實際綁定後讀回的 Camera ID」組成的誠實顯示事實。
     * 使用者要求的鏡頭（requestedLens）與真正 bind 到的鏡頭刻意分開；
     * 讀不回 ID 時 boundCameraId=null，UI 顯示「未驗證」而非冒充成功。
     * 單一資料來源：DeviceDiagnostics 與 DiagnosticsDialog 都讀這一份。
     */
    @Volatile
    override var boundCameraFacts: BoundCameraFacts = BoundCameraFacts()
        private set

    /** 從 bindToLifecycle 回傳的 Camera 讀回 Camera2 ID；失敗誠實回 null。 */
    @SuppressLint("UnsafeOptInUsageError") // 與 buildCameraSelector() 相同的 Camera2 interop 例外
    @OptIn(androidx.camera.camera2.interop.ExperimentalCamera2Interop::class)
    private fun readBoundCameraId(bound: Camera?): String? = try {
        bound?.let { Camera2CameraInfo.from(it.cameraInfo).cameraId }?.takeIf { it.isNotBlank() }
    } catch (_: Throwable) {
        null // 讀不回來就標 UNKNOWN，不猜、不沿用舊名稱
    }

    val stateHistory = mutableListOf<CameraStateRecord>()
    override var onStateChanged: ((CameraState) -> Unit)? = null

    /**
     * R9.8-C3-04: 手動控制結果回報。
     *
     * 只有在這次快門帶了手動要求時才會呼叫。`confirmed` 為 null 表示
     * HAL 沒有回報必要欄位（Inconclusive），不是「套用失敗」—— 兩者
     * 在 UI 上必須分開顯示，否則使用者會重試一個其實已經生效的設定。
     */
    /**
     * R9.8-C3-01 (V13)：回報時同時帶回快門時凍結的 context。
     *
     * 舊的 `onManualCaptureResult` 只帶結論，於是 MainActivity 只能拿「當下」
     * 的 generation 與 requestedIso 去比對 —— 中間只要改過一次 ISO，
     * 舊結果就會被確認到新值上。帶上 context 之後，呼叫端不需要（也不該）
     * 去讀自己的當下狀態。
     */
    override var onManualCaptureReport: ((ManualCaptureReport) -> Unit)? = null

    @Deprecated("Use onManualCaptureReport; this one cannot prove which capture a result belongs to")
    override var onManualCaptureResult: ((ManualCaptureOutcome) -> Unit)? = null

    /** 目前最新一次快門的 context；沒有等待中的快門時為 null。 */
    @Volatile
    private var latestCaptureContext: CaptureContext? = null

    /**
     * 手動狀態世代。由 UI 在 bindCapabilities / invalidate 時同步過來，
     * 讓每次快門的 context 記得住「這是哪一代的設定」。
     */
    @Volatile
    var manualGeneration: Long = 0L

    private var frameReceivedEmitted = false

    // R9.2-C：以「待處理擷取數」做 backpressure，取代會默默丟掉連續點擊的 600ms debounce。
    private val captureLock = Any()
    @Volatile private var pendingCaptures: Int = 0
    private val captureSequence = AtomicLong(0L)

    /** 擷取回饋狀態（與 SPECTRAL / 檔案存檔狀態分離）；Compose 透過 callback 觀察。 */
    @Volatile var captureFeedback: CaptureQueuePolicy.Feedback = CaptureQueuePolicy.Feedback.IDLE
        private set
    override var onCaptureFeedbackChanged: ((CaptureQueuePolicy.Feedback) -> Unit)? = null

    private fun setCaptureFeedback(state: CaptureQueuePolicy.Feedback) {
        captureFeedback = state
        mainHandler.post { onCaptureFeedbackChanged?.invoke(state) }
    }

    private fun releaseCaptureSlot() {
        val remaining: Int
        synchronized(captureLock) {
            if (pendingCaptures > 0) pendingCaptures--
            remaining = pendingCaptures
        }
        if (remaining == 0) {
            // vc47: GPU error 時若快門仍在途，延後到此處再重綁（CPU fallback）。
            val deferredOwner = gpuPendingRebindOwner
            gpuPendingRebindOwner = null
            if (deferredOwner != null) {
                mainHandler.post {
                    if (boundOwner === deferredOwner && pendingCaptures == 0) {
                        bindPreviewAndCapture(deferredOwner)
                    }
                }
            }
            // A02-R: apply a latched aspect ratio / deferred rotation rebind
            // once the last in-flight capture has released its slot.
            mainHandler.post { tryApplyPendingLens() }
            mainHandler.post { tryApplyPendingStageEscalation() }
            mainHandler.post { tryApplyPendingAspectRatio() }
            mainHandler.post { maybeRunDeferredPreviewCropRebind() }
        }
    }

    /** ViewModel 在 Frame Commit / 預覽完成後呼叫，讓快門回到可再按狀態。 */
    fun notifyCaptureCommitted() = setCaptureFeedback(CaptureQueuePolicy.Feedback.COMMITTED)
    fun notifyCaptureFailed() = setCaptureFeedback(CaptureQueuePolicy.Feedback.FAILED)

    // ------------------------------------------------------------------
    // R9.1 / P1：對焦 / 連續變焦 / 曝光補償的「誠實狀態」
    // 全部由真實 CameraX 1.6.2 API 探測，不捏造倍率 / EV step。
    // ------------------------------------------------------------------
    @Volatile var focusStatus: CameraControlPolicy.FocusStatus =
        CameraControlPolicy.FocusStatus.IDLE
        private set
    @Volatile var afSupported: Boolean = false
        private set
    @Volatile var zoomMin: Float = 1.0f
        private set
    @Volatile var zoomMax: Float = 1.0f
        private set

    /**
     * C2：**硬體回讀**的變焦倍率，只由 `CameraInfo.zoomState` 或請求完成後
     * 的硬體回讀更新；requested 值另存 [requestedZoomRatio]。
     */
    @Volatile var confirmedZoomRatio: Float = 1.0f
        private set

    /** 相容舊名稱：只讀硬體確認值。 */
    val zoomRatio: Float
        get() = confirmedZoomRatio

    /** R97-07：使用者要求的變焦倍率（已夾在真實 min/max），不是確認值。 */
    @Volatile var requestedZoomRatio: Float = 1.0f
        private set

    @Volatile var zoomRequestFailed: Boolean = false
        private set

    @Volatile var evState: CameraControlPolicy.EvState? = null
        private set

    /**
     * R97-07：**硬體確認**的曝光補償 index，只由
     * `ExposureState.exposureCompensationIndex` 回寫。
     */
    @Volatile var evIndex: Int = 0
        private set

    /** R97-07：使用者要求的曝光補償 index，不是確認值。 */
    @Volatile var requestedEvIndex: Int = 0
        private set

    @Volatile var evRequestFailed: Boolean = false
        private set

    /** EV 未套用的具體原因（被 AE_MODE_OFF 阻擋、未支援、future 失敗、回讀未對上）。 */
    @Volatile var evFailureReason: String? = null
        private set
    private var evSerial = 0L

    // C2：手動曝光（ISO／曝光時間／AE_MODE_OFF）的 requested/confirmed 分開狀態。
    @Volatile var manualExposureReadback: Camera2ControlPolicy.ExposureReadback =
        Camera2ControlPolicy.ExposureReadback()
        private set

    /** 目前有效的手動曝光要求（AE 關閉），供 EV 互斥判斷。 */
    @Volatile var manualExposureActive: Boolean = false
        private set

    /** 預覽 session 真的送出了 AE_MODE_OFF 的 Camera2 選項。 */
    @Volatile var manualExposureAeOffActive: Boolean = false
        private set

    private var manualExposureSerial = 0L
    private var manualExposureDivergences = 0
    private var camera2ManualOptionsApplied = false
    private var lastReadbackAeMode: Int? = null
    private var lastReadbackIso: Int? = null
    private var lastReadbackExposureNs: Long? = null

    init {
        logState(CameraState.INITIALIZING, message = "CameraManager 初始化")
    }

    fun logState(
        state: CameraState,
        cameraId: String? = boundCameraFacts.boundCameraId,
        surfaceSize: String? = "${previewView.width}x${previewView.height}",
        errorCode: String? = null,
        message: String? = null
    ) {
        // R9.1 / DIAG-11：集中式操作事件（opt-in、有界、去識別化）。
        // errorCode 是簡碼；message 可能含路徑/裝置描述，故不寫入追蹤。
        OperationTrace.mark(
            "camera", state.name,
            if (state == CameraState.ERROR) "failure" else "event",
            errorCode ?: ""
        )
        currentState = state
        val rec = CameraStateRecord(
            state = state,
            timestampMs = System.currentTimeMillis(),
            cameraId = cameraId,
            surfaceSize = surfaceSize,
            errorCode = errorCode,
            message = message
        )
        synchronized(stateHistory) {
            stateHistory.add(rec)
            if (stateHistory.size > 100) stateHistory.removeAt(0)
        }
        mainHandler.post {
            onStateChanged?.invoke(state)
        }
        Log.i(TAG, "State -> $state | id=$cameraId | size=$surfaceSize | err=$errorCode | msg=$message")
    }

    fun startCamera(lifecycleOwner: LifecycleOwner, onReady: (() -> Unit)? = null) {
        lastLifecycleOwner = lifecycleOwner
        val hasPermission = ContextCompat.checkSelfPermission(
            context,
            android.Manifest.permission.CAMERA
        ) == android.content.pm.PackageManager.PERMISSION_GRANTED

        if (!hasPermission) {
            logState(CameraState.CAMERA_PERMISSION_REQUESTED, message = "需要相機權限")
            return
        }

        // 權限到手後掃描一次鏡頭目錄（背景執行緒；重入安全）。
        if (catalog == null) {
            executor.execute { scanCapabilities() }
        }
        // M4：同時探測 RAW 能力（純讀 characteristics，不開相機，不干擾預覽）。
        executor.execute { probeRawCapabilities() }

        val cameraProviderFuture = ProcessCameraProvider.getInstance(context)
        cameraProviderFuture.addListener({
            try {
                cameraProvider = cameraProviderFuture.get()
                logState(CameraState.CAMERA_OPENED, message = "CameraProvider 就緒")
                // R06-R99-01: startCamera is no longer a once-per-Activity call.
                // CameraRoute runs it from a LaunchedEffect inside a conditional
                // branch, so camera → darkroom → camera re-enters composition and
                // would otherwise unbindAll() a perfectly good preview (and drop
                // any pending capture). Bind only when there is a real reason:
                // no successful bind yet, a different owner (configuration
                // change), or an explicit lens/aspect/quality/recovery request.
                val mustBind = CameraInitPolicy.shouldBind(
                    providerReady = boundOwner != null,
                    boundOwnerMatches = boundOwner === lifecycleOwner,
                    hasPendingBindReason = pendingLensSelection != null
                )
                if (mustBind) {
                    bindPreviewAndCapture(lifecycleOwner)
                } else {
                    Log.i(TAG, "startCamera: 已綁定同一 owner，略過重複綁定")
                }
                onReady?.invoke()
            } catch (e: Exception) {
                logState(CameraState.ERROR, errorCode = "PROVIDER_INIT_FAIL", message = e.message)
            }
        }, ContextCompat.getMainExecutor(context))
    }

    @OptIn(androidx.camera.camera2.interop.ExperimentalCamera2Interop::class)
    // Camera2 interop (Camera2CameraInfo.from) is intentionally used for multi-lens selection.
    // androidx lint's UnsafeOptInUsageError does not honor Kotlin @OptIn inside the SAM lambda,
    // so a targeted suppression is required; the call is wrapped in try/catch with a facing
    // fallback, never leaving an empty camera list (black preview).
    @SuppressLint("UnsafeOptInUsageError")
    private fun buildCameraSelector(): Pair<CameraSelector, LensDescriptor?> {
        val catalog = catalog
        val pending = selected
        // 有掃描目錄時，用策略選出的鏡頭；綁不上（例如該 CameraX 版本
        // 不支援此 id）時 capture() 的 catch 會清掉 pending 並退 facing。
        if (catalog != null && pending != null) {
            val lens = pending.boundLens
            val selector = try {
                CameraSelector.Builder()
                    .requireLensFacing(lens.lensFacing)
                    .addCameraFilter { cameras ->
                        // 優先保留 cameraId 相符的那顆；找不到就交回全集
                        // （由後續 facing selector 決定），避免空清單造成黑畫面。
                        val match = cameras.filter { info ->
                            try {
                                Camera2CameraInfo.from(info).cameraId == lens.cameraId
                            } catch (_: Throwable) {
                                false
                            }
                        }
                        match
                    }
                    .build()
            } catch (e: IllegalArgumentException) {
                throw IllegalStateException("無法建立指定鏡頭選擇器", e)
            }
            return Pair(selector, lens)
        }
        return Pair(
            CameraSelector.Builder().requireLensFacing(currentLensFacing).build(),
            catalog?.let { c ->
                if (currentLensFacing == CameraSelector.LENS_FACING_BACK) c.mainBackLens
                else c.frontLensOptions.firstOrNull()
            }
        )
    }

    // R9.8-C3-04 (V13)：這裡用 Camera2Interop 掛 AE 觀測回呼。
    // androidx lint 的 UnsafeOptInUsageError 不認 Kotlin 的 @OptIn
    // （同 buildCameraSelector 已記錄過同樣現象），必須用 @SuppressLint。
    @android.annotation.SuppressLint("UnsafeOptInUsageError")
    private fun bindPreviewAndCapture(
        lifecycleOwner: LifecycleOwner,
        retryAfterFallback: Boolean = true,
        failedId: String? = null,
        requestedStage: PreviewStagePolicy.Stage = previewStage
    ) {
        // 拍攝中不重綁：任何快門在途都不重新協商綁定，避免打斷寫入或丟失結果。
        if (pendingCaptures > 0) return
        val provider = cameraProvider ?: return
        val epoch = ++bindEpoch
        // P0 STEER：新綁定先失效上一顆鏡頭／上一個畫幅算出的 ROI（必須緊跟 epoch）。
        lastPreviewCropSpec = null
        previewRequestedStage = requestedStage
        boundCandidateKind = null
        lastBindAttemptSummary = ""
        firstAppliedFrameEpoch = -1L
        firstAppliedFrameSource = null
        flashConfirmedMode = -1
        flashUseCaseMode = -1
        flashStatus = ControlStatus.IDLE
        flashFailureReason = null
        flashFeedbackEpoch = epoch
        gpuPendingRebindOwner = null
        stageEscalation.clear()
        previewCropRebindPending = false
        // P0 #107 看門狗：FIRST_FRAME_TIMEOUT 原因要跨越它自己觸發的重綁可見
        // （bind 開頭清 null 會把它吞成 PROCESSOR_FAILED）；retryPreview() 會先清掉。
        if (previewDegradedReason != PreviewStagePolicy.REASON_GPU_FIRST_FRAME_TIMEOUT) previewDegradedReason = null
        lastBindError = null
        // 等這次的幾何確認後由 ViewModel 重算並 syncPreviewCrop 才 commit。
        stopLivePreview()
        // 新一輪綁定先讓舊 GPU effect 失效；候選 1 會重新建立一個全新 effect。
        gpuPreviewEffect?.let { runCatching { it.close() } }
        gpuPreviewEffect = null
        gpuEffectGeneration++
        // P0 STEER：分析 attempt 世代——舊 analyzer 在途的影格一律丟棄。
        emitGpuStatus(GpuPreviewStatus.IDLE)
        streaming = false
        frameReceivedEmitted = false
        analysisFirstFrameEpoch = -1L
        val requestedId = failedId ?: selected?.requestedLens?.cameraId
        boundOwner?.let { owner ->
            camera?.cameraInfo?.zoomState?.removeObservers(owner)
            camera?.cameraInfo?.torchState?.removeObservers(owner)
            previewView.previewStreamState.removeObservers(owner)
        }
        camera = null
        preview = null
        imageCapture = null
        activeLens = null
        activePhysicalId = null
        supportsAeLock = false; supportsDaylight = false
        aeLocked = null; daylight = null; controlNote = ""
        lastStill = null
        holdingMeter = false
        focusStatus = CameraControlPolicy.FocusStatus.IDLE
        zoomMin = 1f; zoomMax = 1f; confirmedZoomRatio = 1f; requestedZoomRatio = 1f
        zoomRequestFailed = false; zoomSerial++
        evState = null; evRequestFailed = false; evFailureReason = null; evSerial++
        controlSerial++
        requestedTorchOn = false; confirmedTorchOn = false
        torchRequestPending = false; torchFailed = false; torchFailureReason = null
        torchSerial++; torchReadback = Camera2ControlPolicy.TorchReadback()
        torchStatus = com.spektrashoot.app.ui.state.ControlStatus.IDLE
        manualExposureSerial++
        manualExposureDivergences = 0
        manualExposureActive = false
        manualExposureAeOffActive = false
        camera2ManualOptionsApplied = false
        lastReadbackAeMode = null
        lastReadbackIso = null
        lastReadbackExposureNs = null
        manualExposureReadback = Camera2ControlPolicy.ExposureReadback()
        boundCameraFacts = BoundCameraFacts(requestedCameraId = requestedId)
        exposedIds = provider.availableCameraInfos.mapNotNull { info ->
            runCatching { Camera2CameraInfo.from(info).cameraId }.getOrNull()
        }.toSet()
        try {
            provider.unbindAll()

            val (cameraSelector, lens) = buildCameraSelector()

            // R9.3 slice 3: query the REAL CameraX output-format capability from
            // the CameraInfo of the selector we are about to bind (public default
            // CameraProvider.getCameraInfo). This is independent of Camera2
            // characteristics and is the only authority for Ultra HDR support.
            val advertisedFormats: Set<Int>? = try {
                ImageCapture.getImageCaptureCapabilities(provider.getCameraInfo(cameraSelector))
                    .supportedOutputFormats
            } catch (_: Throwable) { null }
            lastSupportedOutputFormats = advertisedFormats

            // R9.8-C3-04 (V13)：把每一幀預覽的 TotalCaptureResult 接進
            // AeObservationRecorder，手動模式的起始值才有真實來源。
            //
            // R9.1 / C1：CameraX 原生只支援 4:3 / 16:9；3:2 / 1:1 / stock
            // 交給共用 CropSpec 的可重現輸出裁切（不假裝原生支援）。
            val nativeAspect = com.spektrashoot.app.finish.AspectRatioPolicy.cameraXAspectRatio(
                com.spektrashoot.app.finish.AspectRatioPolicy.fromId(outputAspectRatioId)
            )
            val displayRotation = previewView.display?.rotation ?: android.view.Surface.ROTATION_0
            lastPreviewDisplayRotation = surfaceRotationToDegrees(displayRotation)
            // A02: CameraX image rotation (sensor → display target). Public
            // CameraInfo.getSensorRotationDegrees(targetRotation); the display
            // rotation above is only for setTargetRotation.
            val boundCameraInfo = runCatching { provider.getCameraInfo(cameraSelector) }.getOrNull()
            val sensorRelativeRotation = boundCameraInfo?.let { info ->
                runCatching { info.getSensorRotationDegrees(displayRotation) }.getOrNull()
            }
            lastPreviewImageRotation = PreviewCropPolicy.resolveImageRotation(
                resolutionInfoRotationDegrees = null,
                sensorRelativeRotationDegrees = sensorRelativeRotation
            )
            // A02-R: pick a deterministic, bounded (≤1920) Preview stream size.
            val supportedPreviewSizes = runCatching {
                Camera2CameraInfo.from(provider.getCameraInfo(cameraSelector))
                    .getCameraCharacteristic(
                        android.hardware.camera2.CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP
                    )
                    ?.getOutputSizes(android.graphics.SurfaceTexture::class.java)
                    ?.toList()
                    .orEmpty()
            }.getOrDefault(emptyList())
            val previewTargetSize = choosePreviewSize(supportedPreviewSizes, nativeAspect)

            // R9.8-C3-05 (V13)：預覽要不要跟著手動值走。
            // 實際掛上的 plan 會在候選成功後才寫入狀態（候選 3 標準 JPEG 不掛手動）。
            val previewPlan = PreviewManualPolicy.plan(
                ManualCapturePlanner.plan(
                    manualCapabilities,
                    manualCaptureRequest,
                    requestedFrameDurationNs = null
                )
            )

            val requestedDecision = qualityPolicy.decide(lens, qualityMode)

            // R9.3: resolve the requested Ultra HDR against the real capability.
            // The effective decision's label is the TRUTH (jpeg on downgrade),
            // never the pending request. RAW/DNG path always takes precedence.
            val ofResolution = OutputFormatPolicy.resolve(
                requested = requestedDecision.requestsUltraHdr,
                advertisedFormats = advertisedFormats,
                queryFailed = advertisedFormats == null,
                requiresDngPath = requestedDecision.requiresDngPath
            )
            outputFormatDiagnostic = ofResolution.status.name +
                (ofResolution.reason?.let { ": $it" } ?: "")
            val decision = requestedDecision.copy(
                outputFormatLabel = if (requestedDecision.requestsUltraHdr)
                    ofResolution.label else requestedDecision.outputFormatLabel,
                downgradeReason = requestedDecision.downgradeReason ?: ofResolution.reason
            )
            // R5 / B3(i)：CameraX 公開 RAW / RAW+JPEG 路由（只在能力真的廣告時設定 outputFormat）。
            val rawJpegPlan = RawJpegRoutePolicy.decide(
                mode = decision.mode,
                supportsRawSensor = lens != null && lens.supportedRawFormats.isNotEmpty(),
                advertisedFormats = advertisedFormats,
                queryFailed = advertisedFormats == null
            )
            if (ofResolution.reason != null && ofResolution.status != OutputFormatPolicy.Status.NOT_REQUESTED) {
                logState(CameraState.SESSION_CONFIGURED,
                    message = "Ultra HDR: ${ofResolution.status.name} — ${ofResolution.reason}")
            }

            // R9.8-C3-05：把目前的手動要求掛到 ImageCapture.Builder 上。
            // 這是 CameraX 唯一支援的途徑 —— ImageCapture 沒有 per-shot 的
            // CaptureRequestOptions 重載。因此手動值變更時必須重新綁定。
            val boundManualPlan = ManualCapturePlanner.plan(
                manualCapabilities,
                manualCaptureRequest,
                requestedFrameDurationNs = null
            )
            val boundManualOptions = ManualJpegRequestPolicy.options(boundManualPlan, manualCaptureRequest)
            val boundRevision = boundManualState.requestedRevision

            val wantsAnalysis = PreviewStagePolicy.includesAnalysis(requestedStage)
            val wantsEffect = PreviewStagePolicy.includesGpu(requestedStage) && !gpuPreviewFailed &&
                GpuPreviewPolicy.shouldAttach(gpuPreviewStatus)
            val candidates = PreviewBindCandidatePolicy.candidates(wantsEffect, wantsAnalysis)

            val runner = PreviewBindRunner<LifecycleOwner, CameraSelector, BindCandidateUseCases, Camera>(
                factory = object : PreviewBindAttemptFactory<BindCandidateUseCases> {
                    override fun create(
                        candidate: PreviewBindCandidatePolicy.Candidate,
                        epoch: Long,
                        attemptIndex: Int
                    ): PreviewBindAttemptUseCases<BindCandidateUseCases> {
                        val holder = BindCandidateUseCases(candidate)
                        holder.attempt = ++analysisAttempt
                        return PreviewBindAttemptUseCases(
                            candidate = candidate,
                            useCases = holder,
                            cleanup = { holder.cleanupOnce() }
                        )
                    }
                },
                binder = object : PreviewBindBinder<LifecycleOwner, CameraSelector, BindCandidateUseCases, Camera> {
                    override fun bind(
                        owner: LifecycleOwner,
                        selector: CameraSelector,
                        useCases: BindCandidateUseCases
                    ): Camera {
                        val holder = useCases
                        val candidate = holder.candidate
                        var builtPreview: Preview? = null
                        var builtImageCapture: ImageCapture? = null
                        var builtAnalysis: ImageAnalysis? = null
                        var builtExecutor: java.util.concurrent.ExecutorService? = null
                        var builtGpuEffect: FilmPreviewEffect? = null
                        val attempt = holder.attempt
                        val candidatePreviewPlan =
                            if (candidate.standardJpeg) PreviewManualPolicy.plan(null) else previewPlan
                        holder.cleanupAction = {
                            runCatching { builtAnalysis?.clearAnalyzer() }
                            runCatching { builtPreview?.setSurfaceProvider(null) }
                            builtExecutor?.shutdownNow()
                            analysisAttempt++
                            runCatching { builtGpuEffect?.close() }
                            if (builtGpuEffect != null) gpuEffectGeneration++
                        }
                        return try {
                        val previewBuilder: Preview.Builder
                        if (candidate.standardJpeg) {
                            // 候選 3：全新 Preview.Builder()，不套自訂 ResolutionSelector /
                            // filter / 比例；只保留裝置方向，讓 CameraX 自己協商 surface combination。
                            previewBuilder = Preview.Builder()
                                .setTargetRotation(displayRotation)
                        } else {
                            previewBuilder = Preview.Builder()
                                .setTargetRotation(displayRotation)
                            if (previewTargetSize != null) {
                                val aspectStrategy = if (nativeAspect == 1) {
                                    AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY
                                } else {
                                    AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY
                                }
                                previewBuilder.setResolutionSelector(
                                    ResolutionSelector.Builder()
                                        .setAspectRatioStrategy(aspectStrategy)
                                        .setResolutionStrategy(
                                            ResolutionStrategy(
                                                previewTargetSize,
                                                ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER
                                            )
                                        )
                                        .setResolutionFilter { sizes, _ ->
                                            if (sizes.contains(previewTargetSize)) listOf(previewTargetSize)
                                            else sizes
                                        }
                                        .build()
                                )
                            } else if (nativeAspect != null) {
                                previewBuilder.setTargetAspectRatio(nativeAspect)
                            }
                            try {
                                @Suppress("UNCHECKED_CAST")
                                val extender = androidx.camera.camera2.interop.Camera2Interop.Extender(previewBuilder)
                                    as androidx.camera.camera2.interop.Camera2Interop.Extender<Preview>
                                extender.setSessionCaptureCallback(aeRecorder.previewCallback({
                                    epoch == bindEpoch && attempt == analysisAttempt
                                }) { result ->
                                    val physical = if (android.os.Build.VERSION.SDK_INT >= 28)
                                        result.get(android.hardware.camera2.CaptureResult.LOGICAL_MULTI_CAMERA_ACTIVE_PHYSICAL_ID) else null
                                    val still = result.request.get(android.hardware.camera2.CaptureRequest.CONTROL_CAPTURE_INTENT) ==
                                        android.hardware.camera2.CaptureRequest.CONTROL_CAPTURE_INTENT_STILL_CAPTURE
                                    val lock = result.get(android.hardware.camera2.CaptureResult.CONTROL_AE_LOCK)
                                    val sun = result.get(android.hardware.camera2.CaptureResult.CONTROL_AWB_MODE)?.let {
                                        it == android.hardware.camera2.CaptureRequest.CONTROL_AWB_MODE_DAYLIGHT
                                    }
                                    val readbackAe = result.get(android.hardware.camera2.CaptureResult.CONTROL_AE_MODE)
                                    val readbackIso = result.get(android.hardware.camera2.CaptureResult.SENSOR_SENSITIVITY)
                                    val readbackExp = result.get(android.hardware.camera2.CaptureResult.SENSOR_EXPOSURE_TIME)
                                    val manualReadbackNeeded = Camera2ControlPolicy.shouldEvaluateManualReadback(
                                        manualExposureActive, candidatePreviewPlan.applyExposure, still
                                    )
                                    if (manualReadbackNeeded || physical != activePhysicalId || still ||
                                        lock != aeLocked || sun != daylight ||
                                        readbackAe != lastReadbackAeMode || readbackIso != lastReadbackIso ||
                                        readbackExp != lastReadbackExposureNs
                                    ) {
                                        val observation = if (still) {
                                            val crop = result.get(android.hardware.camera2.CaptureResult.SCALER_CROP_REGION)
                                            val focal = result.get(android.hardware.camera2.CaptureResult.LENS_FOCAL_LENGTH)
                                            "Still request · ID ${physical ?: "?"} · ${focal ?: "?"} mm · crop ${crop?.toShortString() ?: "?"}"
                                        } else null
                                        mainHandler.post {
                                            if (epoch == bindEpoch && attempt == analysisAttempt) {
                                                activePhysicalId = physical
                                                aeLocked = lock; daylight = sun
                                                lastReadbackAeMode = readbackAe
                                                lastReadbackIso = readbackIso
                                                lastReadbackExposureNs = readbackExp
                                                val readbackChanged = updateManualExposureReadback(
                                                    readbackAe, readbackIso, readbackExp, isStill = still
                                                )
                                                if (observation != null) lastStill = observation
                                                if (readbackChanged || observation != null) {
                                                    onStateChanged?.invoke(currentState)
                                                }
                                            }
                                        }
                                    }
                                })
                                if (candidatePreviewPlan.applyFocus) {
                                    candidatePreviewPlan.focusDiopters?.let {
                                        extender.setCaptureRequestOption(
                                            android.hardware.camera2.CaptureRequest.LENS_FOCUS_DISTANCE, it
                                        )
                                    }
                                    extender.setCaptureRequestOption(
                                        android.hardware.camera2.CaptureRequest.CONTROL_AF_MODE,
                                        ManualCapturePlanner.AF_MODE_OFF
                                    )
                                }
                                Log.i(
                                    TAG,
                                    "預覽手動: exposure=${candidatePreviewPlan.applyExposure} focus=${candidatePreviewPlan.applyFocus} " +
                                        "reason=${candidatePreviewPlan.reason ?: "none"}"
                                )
                            } catch (e: Exception) {
                                // 預覽掛不上只會讓畫面維持自動 —— 相機本身仍要能用。
                                Log.w(TAG, "無法掛上預覽手動鍵: ${e.message}")
                            }
                        }
                        builtPreview = previewBuilder.build().also {
                            it.setSurfaceProvider(previewView.surfaceProvider)
                        }

                        // C1-LIVE-PREVIEW：同一個 bindToLifecycle 掛低解析度 ImageAnalysis。
                        if (candidate.includesAnalysis && PreviewStagePolicy.includesAnalysis(requestedStage)) {
                            val analysis = try {
                                val aspectStrategy = if (nativeAspect == 1) {
                                    AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY
                                } else {
                                    AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY
                                }
                                val analysisBuilder = ImageAnalysis.Builder()
                                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                                    .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                                    .setTargetRotation(displayRotation)
                                if (candidate.standardJpeg) {
                                    // 標準候選：不要自訂 640×360/640×480 ResolutionSelector，
                                    // 讓 CameraX 用標準 surface combination 協商，避免再次掉 analysis。
                                    analysisBuilder.build()
                                } else {
                                    analysisBuilder
                                        .setResolutionSelector(
                                            ResolutionSelector.Builder()
                                                .setAspectRatioStrategy(aspectStrategy)
                                                .setResolutionStrategy(
                                                    ResolutionStrategy(
                                                        if (nativeAspect == 1) Size(640, 360) else Size(640, 480),
                                                        ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER
                                                    )
                                                )
                                                .build()
                                        )
                                        .build()
                                }
                            } catch (e: Exception) {
                                Log.w(TAG, "即時預覽 ImageAnalysis 建立失敗，降級原生預覽: ${e.message}")
                                null
                            }
                            if (analysis != null) {
                                val exec = Executors.newSingleThreadExecutor { r ->
                                    Thread(r, "spk-live-preview-frames").apply { isDaemon = true }
                                }
                                builtExecutor = exec
                                analysis.setAnalyzer(exec) { proxy ->
                                    try {
                                        val epoch = bindEpoch
                                        val attempt = analysisAttempt
                                        val gateSink = onLivePreviewFrame
                                        val nowMs = SystemClock.elapsedRealtime()
                                        val decision = LivePreviewAnalysisGate.decide(
                                            epochMatches = epoch == bindEpoch,
                                            attemptMatches = attempt == analysisAttempt,
                                            stageIncludesAnalysis = PreviewStagePolicy.includesAnalysis(requestedStage),
                                            gpuActive = gpuPreviewStatus == GpuPreviewStatus.ACTIVE,
                                            sinkPresent = onLivePreviewFrame != null,
                                            nowMs = nowMs,
                                            lastMs = lastConvertMs
                                        )
                                        if (decision != LivePreviewAnalysisGate.Decision.CONVERT) return@setAnalyzer
                                        lastConvertMs = nowMs
                                        val degrees = proxy.imageInfo.rotationDegrees
                                        val width = proxy.width
                                        val height = proxy.height
                                        val bmp = proxy.toBitmap()
                                        // 舊 bind 或已被放下／降級的那個 analyzer 的在途影格一律丟棄。
                                        if (epoch != bindEpoch || attempt != analysisAttempt) {
                                            if (!bmp.isRecycled) bmp.recycle()
                                            return@setAnalyzer
                                        }
                                        markPreviewGeometry(width, height, PreviewGeometryPolicy.Source.ANALYSIS_FRAME, epoch)
                                        // 分析幀是 CPU 即時預覽的真實像素證據；串流狀態不算。
                                        if (analysisFirstFrameEpoch != epoch) {
                                            analysisFirstFrameEpoch = epoch
                                            if (firstAppliedFrameEpoch != epoch) {
                                                firstAppliedFrameEpoch = epoch
                                                firstAppliedFrameSource = "analysis"
                                            }
                                            if (!frameReceivedEmitted) {
                                                frameReceivedEmitted = true
                                                mainHandler.post {
                                                    if (epoch == bindEpoch && attempt == analysisAttempt) {
                                                        logState(CameraState.FRAME_RECEIVED, message = "首幀影格已接收（分析影格證據）")
                                                    }
                                                }
                                            }
                                        }
                                        if (!livePreviewActive) {
                                            livePreviewActive = true
                                            mainHandler.post {
                                                if (epoch == bindEpoch && attempt == analysisAttempt) {
                                                    onStateChanged?.invoke(currentState)
                                                }
                                            }
                                        }
                                        val sink = onLivePreviewFrame ?: gateSink
                                        if (sink == null || epoch != bindEpoch || attempt != analysisAttempt) {
                                            if (!bmp.isRecycled) bmp.recycle()
                                        } else {
                                            try {
                                                sink.invoke(bmp, degrees, epoch)
                                            } catch (e: Throwable) {
                                                Log.w(TAG, "即時預覽 sink 失敗，回收影格: ${e.message}")
                                                if (!bmp.isRecycled) bmp.recycle()
                                            }
                                        }
                                    } catch (e: Throwable) {
                                        Log.w(TAG, "即時預覽影格轉換失敗: ${e.message}")
                                    } finally {
                                        proxy.close()
                                    }
                                }
                                builtAnalysis = analysis
                            }
                        }

                        val captureBuilder: ImageCapture
                        if (candidate.standardJpeg) {
                            // 標準候選：全新 ImageCapture.Builder() 的標準 JPEG；不套 RAW / Ultra HDR /
                            // 強制比例 / 手動 Camera2 interop，只保留裝置方向與使用者閃燈要求。
                            captureBuilder = ImageCapture.Builder()
                                .setTargetRotation(displayRotation)
                                .setFlashMode(currentFlashMode)
                                .build()
                        } else {
                            val builder = ImageCapture.Builder()
                                .setCaptureMode(decision.captureMode)
                                .setFlashMode(currentFlashMode)
                            val builderOutputFormat = rawJpegPlan.outputFormat ?: ofResolution.builderOutputFormat
                            builderOutputFormat?.let { builder.setOutputFormat(it) }
                            if (nativeAspect != null) {
                                builder.setTargetAspectRatio(nativeAspect)
                            }
                            if (ManualJpegRequestPolicy.requiresCamera2Interop(boundManualOptions)) {
                                applyManualOptionsToCaptureBuilder(builder, boundManualOptions)
                                Log.i(TAG, "手動鍵已掛上 ImageCapture.Builder: ${boundManualOptions.note}")
                            }
                            captureBuilder = builder.build()
                        }
                        builtImageCapture = captureBuilder

                        // DOTS-02 GPU PREVIEW：只有候選包含 effect 時才建立；
                        // 失敗候選的 effect 會立刻關閉，不影響下一個候選。
                        if (candidate.includesEffect) {
                            builtGpuEffect = createGpuPreviewEffect(lifecycleOwner, requestedStage)
                        }

                        val group = androidx.camera.core.UseCaseGroup.Builder().apply {
                            addUseCase(builtPreview)
                            addUseCase(builtImageCapture)
                            if (builtAnalysis != null) addUseCase(builtAnalysis)
                            if (builtGpuEffect != null) addEffect(builtGpuEffect)
                        }.build()


                            val bound = provider.bindToLifecycle(owner, selector, group)
                            holder.preview = builtPreview
                            holder.imageCapture = builtImageCapture
                            holder.analysis = builtAnalysis
                            holder.executor = builtExecutor
                            holder.effect = builtGpuEffect
                            holder.previewPlan = candidatePreviewPlan
                            holder.manualOptions = if (candidate.usesCurrentUseCaseConfig) {
                                boundManualOptions
                            } else {
                                ManualJpegRequestPolicy.RequestOptions()
                            }
                            holder.appliedRevision = if (candidate.usesCurrentUseCaseConfig) boundRevision else 0L
                            if (candidate.standardJpeg) {
                                // 候選 3 真的只輸出標準 JPEG：拍照路徑必須看到 jpeg 決策，
                                // 不能沿用 RAW / Ultra HDR / DNG 的要求。
                                holder.decision = CaptureQualityDecision(
                                    mode = QualityMode.AUTO,
                                    captureMode = ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY,
                                    outputFormatLabel = "jpeg",
                                    downgradeReason = PreviewBindCandidatePolicy.REASON_STANDARD_JPEG_FALLBACK
                                )
                                holder.rawPlan = RawJpegRoutePolicy.decide(
                                    mode = QualityMode.AUTO,
                                    supportsRawSensor = false,
                                    advertisedFormats = advertisedFormats,
                                    queryFailed = advertisedFormats == null
                                )
                            } else {
                                holder.decision = decision
                                holder.rawPlan = rawJpegPlan
                            }
                            bound
                        } catch (bindError: Throwable) {
                            Log.w(TAG, "綁定候選 ${candidate.kind} 失敗: ${bindError.message}", bindError)
                            throw bindError
                        }
                    }
                },
                releaseCamera = { runCatching { provider.unbindAll() } },
                unbindAll = { runCatching { provider.unbindAll() } }
            )
            val round = runner.run(lifecycleOwner, cameraSelector, epoch, candidates) { it == bindEpoch }
            if (round is PreviewBindRoundResult.Stale) {
                Log.i(TAG, "候選綁定取消：bind epoch 已變 (epoch=$epoch, active=$bindEpoch)")
                return
            }
            if (round is PreviewBindRoundResult.Exhausted) {
                throw round.lastError
            }
            val boundRound = round as PreviewBindRoundResult.Bound
            val bound = boundRound.camera
            val selectedCandidate = boundRound.candidate
            val selectedUseCases = boundRound.useCases
            val attemptCount = boundRound.attempts.size
            camera = bound
            lastBindError = null
            preview = selectedUseCases.preview
            imageCapture = selectedUseCases.imageCapture
            if (selectedUseCases.analysis != null) {
                liveAnalysis = selectedUseCases.analysis
                liveAnalysisExecutor = selectedUseCases.executor
            } else {
                selectedUseCases.executor?.shutdownNow()
                liveAnalysis = null
                liveAnalysisExecutor = null
            }
            gpuPreviewEffect = selectedUseCases.effect
            val chosenPreviewPlan = selectedUseCases.previewPlan ?: previewPlan
            val chosenManualOptions = selectedUseCases.manualOptions ?: ManualJpegRequestPolicy.RequestOptions()
            val chosenAppliedRevision = selectedUseCases.appliedRevision
            val chosenDecision = selectedUseCases.decision ?: decision
            val chosenRawJpegPlan = selectedUseCases.rawPlan ?: rawJpegPlan
            previewManualPlan = chosenPreviewPlan
            qualityDecision = chosenDecision
            lastRawJpegPlan = chosenRawJpegPlan
            refreshManualExposureState(manualCaptureRequest, chosenPreviewPlan)

            val actualStage = PreviewStagePolicy.from(
                selectedCandidate.includesAnalysis && selectedUseCases.analysis != null,
                selectedCandidate.includesEffect && selectedUseCases.effect != null
            )
            previewStage = actualStage
            // 升層失敗要記住，避免串流 observer /watchdog 無限重綁同一層。
            if (requestedStage == PreviewStagePolicy.Stage.WITH_ANALYSIS &&
                actualStage == PreviewStagePolicy.Stage.NATIVE_ONLY
            ) {
                analysisEscalationFailed = true
            }
            if (requestedStage == PreviewStagePolicy.Stage.WITH_GPU &&
                actualStage != PreviewStagePolicy.Stage.WITH_GPU
            ) {
                gpuEscalationFailed = true
            }
            if (selectedCandidate.kind == PreviewBindCandidatePolicy.Kind.STANDARD_JPEG) {
                previewDegradedReason = PreviewBindCandidatePolicy.REASON_STANDARD_JPEG_FALLBACK
            } else if (selectedUseCases.effect == null && gpuPreviewFailed && previewDegradedReason == null) {
                // GPU 效果曾在建立／綁定後才失敗（processor error / GL unavailable）→
                // 這次不掛 effect 是預期降級；原因要留下給 UI。
                previewDegradedReason = GpuPreviewPolicy.REASON_PROCESSOR_FAILED
            } else if (selectedCandidate.reason != null) {
                previewDegradedReason = selectedCandidate.reason
            }
            Log.i(
                TAG,
                "候選綁定成功: requested=$requestedStage actual=$previewStage " +
                    "candidate=${selectedCandidate.kind} attempts=$attemptCount " +
                    "degraded=${previewDegradedReason ?: "none"} " +
                    "bind=${boundRound.attempts.joinToString("|") { "${it.kind}:${if (it.succeeded) "ok" else "fail"}" }}"
            )

            // A02-R: the bound stream's own public rotation (resolutionInfo)
            // is authoritative for image rotation; the requested preview size
            // is a bounded-cost preference — a different bound size is harmless
            // because the normalized ROI is resolution-independent.
            lastPreviewDisplayRotation = surfaceRotationToDegrees(displayRotation)
            val resolutionInfo = preview?.resolutionInfo
            lastPreviewImageRotation = PreviewCropPolicy.resolveImageRotation(
                resolutionInfoRotationDegrees = resolutionInfo?.rotationDegrees,
                sensorRelativeRotationDegrees = sensorRelativeRotation
            )
            // P0 急修：幾何直接取自公開 API 的已綁定尺寸，不再等 ImageAnalysis
            // 第一幀（分析沒建成／沒綁上／toBitmap 失敗都不該讓取景窗變黑）。
            resolutionInfo?.resolution?.let { boundSize ->
                markPreviewGeometry(
                    boundSize.width,
                    boundSize.height,
                    PreviewGeometryPolicy.Source.BOUND_PREVIEW,
                    epoch
                )
            }
            previewCropDirty = true
            appliedPreviewCrop = null
            // R06-R99-01: remember which owner instance holds the binding so a
            // re-entrant startCamera() can skip the destructive rebind.
            boundOwner = lifecycleOwner
            commitPreviewCropIfPossible()
            // P0 #107：GPU effect 已掛上但沒有真的 swap 出畫面（靜默黑屏）時，
            // 由看門狗降回 WITH_ANALYSIS 並重綁，不讓預覽永远停在黑。
            gpuPreviewEffect?.let { scheduleGpuFirstFrameWatchdog(epoch, it) }
            // P0 #107：背景（ON_STOP）時暫停首幀期限；回到前景且串流恢復才重新完整計時。
            gpuWatchdogObserver?.let { old -> gpuWatchdogObserverOwner?.lifecycle?.removeObserver(old) }
            val watchdogObserver = LifecycleEventObserver { _, event ->
                if (epoch != bindEpoch) return@LifecycleEventObserver
                when (event) {
                    Lifecycle.Event.ON_STOP -> {
                        gpuWatchdog.pause()
                        liveAnalysis?.clearAnalyzer()
                        liveAnalysis = null
                        liveAnalysisExecutor?.shutdownNow()
                        liveAnalysisExecutor = null
                        gpuEffectGeneration++
                        gpuPreviewEffect?.let { it.close() }
                        gpuPreviewEffect = null
                        gpuPendingRebindOwner = null
                        lastConvertMs = -1L
                        emitGpuStatus(GpuPreviewStatus.IDLE)
                        lifecycleRebindState.set(true)
                    }
                    Lifecycle.Event.ON_START -> {
                        gpuWatchdog.resumeInForeground(epoch)
                        if (lifecycleRebindState.compareAndSet(true, false)) {
                            val owner = boundOwner
                            if (owner != null) {
                                if (epoch != bindEpoch || boundOwner !== owner) return@LifecycleEventObserver
                                bindPreviewAndCapture(owner)
                            }
                        }
                    }
                    else -> Unit
                }
            }
            lifecycleOwner.lifecycle.addObserver(watchdogObserver)
            gpuWatchdogObserver = watchdogObserver
            gpuWatchdogObserverOwner = lifecycleOwner

            val actualId = readBoundCameraId(camera)
            activeLens = actualId?.let { catalog?.byCameraId(it) }
            runCatching {
                val info = Camera2CameraInfo.from(requireNotNull(camera).cameraInfo)
                supportsAeLock = info.getCameraCharacteristic(android.hardware.camera2.CameraCharacteristics.CONTROL_AE_LOCK_AVAILABLE) == true
                val wb = info.getCameraCharacteristic(android.hardware.camera2.CameraCharacteristics.CONTROL_AWB_AVAILABLE_MODES)
                supportsDaylight = wb != null && android.hardware.camera2.CaptureRequest.CONTROL_AWB_MODE_DAYLIGHT in wb &&
                    android.hardware.camera2.CaptureRequest.CONTROL_AWB_MODE_AUTO in wb
            }
            applyFlashModeToCurrentUseCase("bind")
            camera?.cameraInfo?.torchState?.observe(lifecycleOwner) {
                if (epoch == bindEpoch) {
                    confirmedTorchOn = camera?.cameraInfo?.torchState?.value ==
                        androidx.camera.core.TorchState.ON
                    if (torchFailed) {
                        // 硬體回讀是權威：先前 future 失敗但硬體狀態已變，不能再卡 FAILED。
                        requestedTorchOn = confirmedTorchOn
                        torchFailed = false
                        torchFailureReason = null
                    }
                    syncTorchReadback()
                    applyFlashModeToCurrentUseCase("torch_readback")
                    onStateChanged?.invoke(currentState)
                }
            }
            // 換鏡頭後舊鏡頭的曝光值不代表新鏡頭；留著只會讓手動起始值
            // 來自一顆根本沒在拍的鏡頭。
            aeRecorder.reset()
            // F02: 在清除 pendingLensSelection 前快照，讓下方 BoundCameraFacts
            // 仍能讀到「要求的」鏡頭；清除後 startCamera() re-entry 不再誤判
            // 有 pending 而跑破壞性 unbindAll/rebind。
            // Selection survives manual and quality rebinds.
            pendingLensSelection = null
            // R9.8-C3-03：記錄「這一版要求真的掛上去了」，附上實際相機 id。
            // 快門之後就靠這份狀態判斷能不能拍、拍的時候用哪組鍵。
            boundManualState = BoundManualRequestPolicy.markBindCompleted(
                boundManualState,
                appliedRevision = chosenAppliedRevision,
                options = chosenManualOptions,
                cameraId = actualId
            )
            boundCandidateKind = selectedCandidate.kind
            lastBindAttemptSummary = boundRound.attempts.joinToString("|") { a ->
                "${a.kind}:${if (a.succeeded) "ok" else "fail"}"
            }
            if (selectedCandidate.standardJpeg &&
                boundManualState.requestedRevision > boundManualState.appliedRevision
            ) {
                // 標準 JPEG 候選沒有掛手動 Camera2 interop：不能讓手動要求停在
                // PENDING 一直排隊，否則快門永遠按不下去。明確標成 FAILED，
                // 讓快門照拍（相機自動曝光）並在回報裡說實話。
                boundManualState = BoundManualRequestPolicy.markBindFailed(boundManualState)
            }
            Log.i(
                TAG,
                "手動綁定完成: revision=$chosenAppliedRevision camera=${boundManualState.boundCameraId} " +
                    "note=${chosenManualOptions.note} bindStatus=${boundManualState.bindStatus}"
            )
            // R9.4-B：讀回真正綁到的 Camera ID（不是使用者按的那顆）。
            // 退階時 selectionFellBack=true，UI 就不會保留錯誤鏡頭名稱。
            // The camera ID is not a physical-lens verdict.
            boundCameraFacts = BoundCameraFacts(
                requestedCameraId = requestedId,
                requestedDisplayName = null,
                boundCameraId = actualId,
                selectionFellBack = failedId != null || (requestedId != null && actualId != requestedId),
                cameraState = currentState.name
            )
            Log.i(
                TAG,
                "候選綁定結果: kind=${selectedCandidate.kind} attempts=$attemptCount " +
                    "boundId=${actualId ?: "null"} size=${resolutionInfo?.resolution} " +
                    "degraded=${previewDegradedReason ?: "none"}"
            )
            // R11 A：DNG 控制狀態綁定到這個 rebind epoch + 實際 camera ID；
            // 換 epoch 或換 ID 會清掉舊 pending/confirmed，舊回讀被丟棄。
            dngControlState.bind(epoch, actualId, null)
            // R11 A：以實際 bound camera ID 探測 RAW 能力（非 facing 第一顆）。
            executor.execute { probeRawCapabilities() }
            refreshCameraControls()
            applyManualExposureToCamera(epoch)
            applyFlashModeToCurrentUseCase("post_bind")
            if (chosenDecision.downgradeReason != null) {
                logState(
                    CameraState.SESSION_CONFIGURED,
                    message = "品質降級：${chosenDecision.downgradeReason}"
                )
            }
            logState(
                CameraState.SESSION_CONFIGURED,
                cameraId = actualId,
                message = "預覽與捕獲會話已綁定（ID=${actualId ?: "unknown"} " +
                    "格式=${chosenDecision.outputFormatLabel}）"
            )

            // 監聽預覽畫面實時狀態
            previewView.previewStreamState.observe(lifecycleOwner) { streamState ->
                if (epoch != bindEpoch) return@observe
                streaming = streamState == PreviewView.StreamState.STREAMING
                if (!streaming) onStateChanged?.invoke(currentState)
                if (streaming) {
                    // P0 #107：串流真的恢復後，被 ON_STOP 暫停的首幀期限重新完整計時。
                    gpuWatchdog.resume(epoch, streaming = true)
                    // P0 STEER：綁定當下公開幾何可能還沒就緒；串流真的起來後再讀一次公開 API。
                    if (!previewGeometryConfirmed) {
                        preview?.resolutionInfo?.let { info ->
                            markPreviewGeometry(
                                info.resolution.width,
                                info.resolution.height,
                                PreviewGeometryPolicy.Source.BOUND_PREVIEW,
                                epoch
                            )
                            lastPreviewImageRotation = PreviewCropPolicy.resolveImageRotation(
                                info.rotationDegrees, sensorRelativeRotation
                            )
                        }
                    }
                    if (!previewGeometryConfirmed && previewDegradedReason == null) {
                        previewDegradedReason = PreviewGeometryPolicy.REASON_UNCONFIRMED
                    }
                    // A02-R: a deferred / unbound geometry commits once streaming.
                    commitPreviewCropIfPossible()
                    logState(CameraState.PREVIEW_STREAMING, message = "即時預覽影格流暢傳輸中")
                    // P0 #107 lane A 第 2 項：串流狀態 ≠ 可見像素。FRAME_RECEIVED 只在
                    // 真影格證據（分析幀或 GPU 首幀）到達時發出，不在串流狀態時假裝收到。
                    // P0 #107：現場串流起來後才升下一層（分析 → GPU）。升不上去時
                    // 候選降級會退回低層，原生 Preview 永遠可見；失敗過的層不再重試。
                    val nextStage = PreviewStagePolicy.next(previewStage)
                    val escalationBlocked = when (nextStage) {
                        PreviewStagePolicy.Stage.WITH_ANALYSIS -> analysisEscalationFailed
                        PreviewStagePolicy.Stage.WITH_GPU -> gpuEscalationFailed || gpuPreviewFailed
                        else -> true
                    }
                    if (nextStage != null && !escalationBlocked && camera != null) {
                        requestStageEscalation(epoch, nextStage, lifecycleOwner)
                    }
                }
            }
        } catch (e: Exception) {
            // No owner is bound after a failed bind; the next startCamera must
            // try again rather than skip.
            boundOwner = null
            streaming = false
            previewCropDirty = true
            appliedPreviewCrop = null
            previewCropRebindPending = false
            stopLivePreview()
            lastBindError = e.message
            logState(CameraState.ERROR, errorCode = "BIND_FAIL", message = e.message)
            // 綁定失敗 → 清掉鏡頭選擇，退回纯 facing selector。
            // 絕不讓預覽停在黑畫面（任務規格硬性要求）。
            camera = null
            preview = null
            imageCapture = null
            if (retryAfterFallback && selected != null) {
                selected = null
                resetForLensChange()
                pendingLensSelection = null
                logState(currentState, message = "鏡頭綁定失敗，退回邏輯相機")
                bindPreviewAndCapture(lifecycleOwner, retryAfterFallback = false, failedId = requestedId)
            }
        }
    }

    fun switchCamera(lifecycleOwner: LifecycleOwner) {
        if (pendingCaptures != 0) return
        val previousFacing = currentLensFacing
        val previousSelection = selected
        selected = null
        resetForLensChange()
        currentLensFacing = if (currentLensFacing == CameraSelector.LENS_FACING_BACK) {
            CameraSelector.LENS_FACING_FRONT
        } else {
            CameraSelector.LENS_FACING_BACK
        }
        // 前後切換重置鏡頭選擇（選擇是針對同向鏡頭的）
        pendingLensSelection = null
        frameReceivedEmitted = false
        bindPreviewAndCapture(lifecycleOwner)
        if (camera == null) {
            currentLensFacing = previousFacing
            selected = previousSelection
            bindPreviewAndCapture(lifecycleOwner, failedId = "facing")
        }
        // 不同朝向的 RAW 能力不同，重新探測一次。
        executor.execute { probeRawCapabilities() }
    }

    fun cycleFlashMode(): Int =
        setFlashMode(FlashModePolicy.nextCameraXValue(currentFlashMode))

    /**
     * vc91：直接指定閃燈模式（OFF / AUTO / ON），與常亮 torch 分離。
     * 目標值先經 FlashModePolicy 正規化；任何互斥或失敗都只記錄原因，
     * 不把 requested 悄悄改成其他模式。
     */
    fun setFlashMode(target: Int): Int {
        // 只接受三個合法 CameraX 值；不合法時退回既有 cycle，不靜默改成其他模式。
        val valid = target == ImageCapture.FLASH_MODE_OFF ||
            target == ImageCapture.FLASH_MODE_AUTO ||
            target == ImageCapture.FLASH_MODE_ON
        val next = if (valid) target else FlashModePolicy.nextCameraXValue(currentFlashMode)
        val manualExposure = previewManualPlan.applyExposure ||
            manualExposureActive || manualExposureAeOffActive
        val blocked = ControlRequestPolicy.flashBlockedReason(
            hasFlash = hasFlash,
            torchOn = isTorchOn || requestedTorchOn,
            manualExposure = manualExposure
        )
        if (blocked != null) {
            controlNote = blocked
            flashStatus = ControlStatus.FAILED
            flashFailureReason = blocked
            flashFeedbackEpoch = bindEpoch
            logState(currentState, message = blocked)
            onStateChanged?.invoke(currentState)
            return currentFlashMode
        }
        currentFlashMode = next
        flashStatus = ControlStatus.PENDING
        flashFailureReason = null
        flashFeedbackEpoch = bindEpoch
        applyFlashModeToCurrentUseCase("set")
        onStateChanged?.invoke(currentState)
        return currentFlashMode
    }

    /**
     * vc91：把 requested 閃燈模式套到 ImageCapture，並用 use-case 真回讀確認。
     * 無燈→UNSUPPORTED、手動 AE→FAILED(互斥)、torch 開啟→FAILED(互斥)，
     * 都只暫時把實際 use-case 設 OFF，不改掉使用者要求的 currentFlashMode；
     * 解除互斥後會再套回 requested。
     */
    private fun applyFlashModeToCurrentUseCase(trigger: String): Int {
        flashFeedbackEpoch = bindEpoch
        val manualExposure = manualExposureActive || manualExposureAeOffActive ||
            previewManualPlan.applyExposure
        val torchActive = isTorchOn || requestedTorchOn
        val blocked = ControlRequestPolicy.flashBlockedReason(
            hasFlash = hasFlash,
            torchOn = torchActive,
            manualExposure = manualExposure
        )
        val requested = currentFlashMode
        val effective = when {
            !hasFlash -> ImageCapture.FLASH_MODE_OFF
            blocked != null -> ImageCapture.FLASH_MODE_OFF
            else -> requested
        }
        val capture = imageCapture
        if (capture == null) {
            flashUseCaseMode = -1
            flashConfirmedMode = -1
            flashStatus = when {
                !hasFlash -> ControlStatus.UNSUPPORTED
                blocked != null -> ControlStatus.FAILED
                else -> ControlStatus.PENDING
            }
            flashFailureReason = when {
                !hasFlash -> ControlRequestPolicy.FLASH_NO_FLASH
                blocked != null -> blocked
                else -> "FLASH:NOT_BOUND"
            }
            return effective
        }
        return try {
            capture.flashMode = effective
            val readback = capture.flashMode
            flashUseCaseMode = readback
            when {
                !hasFlash -> {
                    flashConfirmedMode = -1
                    flashStatus = ControlStatus.UNSUPPORTED
                    flashFailureReason = ControlRequestPolicy.FLASH_NO_FLASH
                }
                blocked != null -> {
                    flashConfirmedMode = readback
                    flashStatus = ControlStatus.FAILED
                    flashFailureReason = blocked
                }
                readback == effective -> {
                    flashConfirmedMode = readback
                    flashStatus = ControlStatus.CONFIRMED
                    flashFailureReason = null
                }
                else -> {
                    flashConfirmedMode = -1
                    flashStatus = ControlStatus.FAILED
                    flashFailureReason = "FLASH:USE_CASE_READBACK_MISMATCH"
                }
            }
            Log.i(
                TAG,
                "閃燈回讀($trigger): requested=$requested effective=$effective " +
                    "readback=$readback status=$flashStatus reason=${flashFailureReason ?: "none"}"
            )
            effective
        } catch (e: Throwable) {
            flashUseCaseMode = -1
            flashConfirmedMode = -1
            flashStatus = ControlStatus.FAILED
            flashFailureReason = "FLASH:APPLY_FAILED:${e.javaClass.simpleName}"
            Log.w(TAG, "閃燈套用失敗: ${e.message}")
            effective
        }
    }

    /**
     * 查詢 CameraX RAW+JPEG 輸出能力。
     *
     * R9-20: CameraX >= 1.5.0 已把 [ImageCapture.getImageCaptureCapabilities] /
     * [ImageCapture.OUTPUT_FORMAT_RAW_JPEG] 轉為穩定公開 API，因此改用直接呼叫，
     * 移除 R8 時代的反射探測（反射在 CameraPipe 堆疊下容易靜默失效）。
     * 回傳值是能力字串，不是布林：UNSUPPORTED 與 NOT_BOUND / QUERY_FAILED
     * 必須區分，避免把「沒查到」說成「硬體不支援」。
     */
    /** R9.3: human-readable, honest list for Diagnostics JSON. */
    fun getSupportedOutputFormatsLabel(): String =
        OutputFormatPolicy.supportedFormatsLabel(lastSupportedOutputFormats)

    fun getRawJpegCapabilityStatus(): String {
        val info = camera?.cameraInfo ?: return "CAMERA_INFO_NOT_BOUND"
        return try {
            val caps = ImageCapture.getImageCaptureCapabilities(info)
            val formats: Set<Int> = caps.supportedOutputFormats
            when {
                formats.contains(ImageCapture.OUTPUT_FORMAT_RAW_JPEG) -> "SUPPORTED"
                formats.contains(ImageCapture.OUTPUT_FORMAT_RAW) -> "RAW_ONLY_SUPPORTED"
                else -> "UNSUPPORTED_ON_CURRENT_PIPELINE"
            }
        } catch (e: Throwable) {
            "QUERY_FAILED: ${e.javaClass.simpleName}"
        }
    }

    /**
     * R9.1 / P1-01（上游 A1 FocusMetering.kt）：
     * 先探測 isFocusMeteringSupported，不支援就誠實標 UNSUPPORTED；
     * 支援才 startFocusAndMetering，並收集 ListenableFuture 結果
     * （SUCCESS / FAILURE / CANCELLED），不再「呼叫完就當成功」。
     */
    fun focusAndMeter(normX: Float, normY: Float, hold: Boolean = false) {
        val cam = camera ?: return
        if (previewManualPlan.applyFocus || previewManualPlan.applyExposure) return
        val epoch = bindEpoch
        val revision = ++meterRevision
        holdingMeter = false
        try {
            val applied = appliedPreviewCrop
            val spec = applied?.spec ?: lastPreviewCropSpec
            val rotation = applied?.rotationDegrees ?: lastPreviewImageRotation
            val mirrored = applied?.isMirrored ?: (currentLensFacing == CameraSelector.LENS_FACING_FRONT)
            if (!previewGeometryConfirmed || spec == null) {
                focusStatus = CameraControlPolicy.FocusStatus.FAILURE
                logState(currentState, message = MeteringCoordinatePolicy.UNREADY_MESSAGE)
                return
            }
            val viewWidth = previewView.width
            val viewHeight = previewView.height
            val gpuActive = gpuPreviewStatus == GpuPreviewStatus.ACTIVE
            val viewPoint = MeteringCoordinatePolicy.viewNormalized(
                spec, normX, normY, rotation, mirrored, gpuActive
            )
            if (viewPoint == null || viewWidth <= 0 || viewHeight <= 0) {
                focusStatus = CameraControlPolicy.FocusStatus.FAILURE
                logState(currentState, message = MeteringCoordinatePolicy.UNREADY_MESSAGE)
                return
            }
            val point = previewView.meteringPointFactory.createPoint(
                viewPoint.x * viewWidth, viewPoint.y * viewHeight
            )
            val action = FocusMeteringAction.Builder(
                point, FocusMeteringAction.FLAG_AF or FocusMeteringAction.FLAG_AE
            ).apply {
                if (hold) disableAutoCancel() else setAutoCancelDuration(3, TimeUnit.SECONDS)
            }.build()

            val info = cam.cameraInfo
            val supported = try {
                info.isFocusMeteringSupported(action)
            } catch (e: Throwable) {
                Log.w(TAG, "AF 能力探測失敗: ${e.message}")
                false
            }
            afSupported = supported
            if (!supported) {
                focusStatus = CameraControlPolicy.FocusStatus.UNSUPPORTED
                logState(currentState, message = "本鏡頭不支援點擊對焦 / 測光")
                return
            }

            focusStatus = CameraControlPolicy.FocusStatus.RUNNING
            logState(currentState, message = "對焦中…")
            val future = cam.cameraControl.startFocusAndMetering(action)
            // Future 在主執行緒完成後讀結果；不阻塞、不假設成功。
            future.addListener({
                if (epoch != bindEpoch || revision != meterRevision) return@addListener
                val status = try {
                    if (future.isCancelled) {
                        CameraControlPolicy.FocusStatus.CANCELLED
                    } else {
                        val result: FocusMeteringResult = future.get()
                        if (result.isFocusSuccessful) CameraControlPolicy.FocusStatus.SUCCESS
                        else CameraControlPolicy.FocusStatus.FAILURE
                    }
                } catch (e: Throwable) {
                    CameraControlPolicy.FocusStatus.FAILURE
                }
                holdingMeter = hold && status == CameraControlPolicy.FocusStatus.SUCCESS
                focusStatus = status
                logState(currentState, message = "對焦結果：${CameraControlPolicy.focusLabel(status)}")
            }, ContextCompat.getMainExecutor(context))
        } catch (e: Throwable) {
            focusStatus = CameraControlPolicy.FocusStatus.FAILURE
            Log.w(TAG, "對焦失敗: ${e.message}")
        }
    }

    /**
     * R9.1 / P1-02（上游 A2 ZoomStateManager.kt）：
     * 連續 setZoomRatio，倍率夾在真實 min/max；pinch scale 也走同一路徑。
     * 0.5/1/2/3× 只是 UI 捷徑，不是硬體假設。
     */
    private var zoomSerial = 0L

    fun setZoomRatio(requested: Float) {
        val cam = camera
        if (cam == null) {
            controlNote = "變焦未套用：相機會話尚未就緒"
            logState(currentState, message = controlNote)
            return
        }
        if (pendingCaptures != 0) {
            controlNote = "變焦未套用：拍攝寫入中"
            logState(currentState, message = controlNote)
            return
        }
        val requiresDng = qualityDecision?.requiresDngPath == true
        if (requiresDng) {
            // R11 A：RAW/DNG 路徑不再阻擋 zoom；依實際 camera ID 的
            // Camera2 range 規劃並帶入下次 DNG 快門，CaptureResult 回讀才算確認。
            requestDngZoom(requested)
            return
        }
        val serial = ++zoomSerial
        val epoch = bindEpoch
        val clamped = CameraControlPolicy.clampZoom(requested, zoomMin, zoomMax)
        // R97-07：只記錄要求值；確認值等 CameraInfo.zoomState 回寫。
        requestedZoomRatio = clamped
        zoomRequestFailed = false
        try {
            val future = cam.cameraControl.setZoomRatio(clamped)
            future.addListener({
                if (!Camera2ControlPolicy.acceptCallback(epoch, bindEpoch, serial, zoomSerial)) {
                    return@addListener
                }
                if (runCatching { future.get() }.isFailure) {
                    zoomRequestFailed = true
                    requestedZoomRatio = confirmedZoomRatio
                    controlNote = "變焦未套用"
                    logState(currentState, message = controlNote)
                } else {
                    // 只接受硬體回讀；future 成功不代表倍率已達成。
                    val zs = camera?.cameraInfo?.zoomState?.value
                    if (zs != null) {
                        zoomMin = zs.minZoomRatio
                        zoomMax = zs.maxZoomRatio
                    }
                    Camera2ControlPolicy.confirmZoom(zs?.zoomRatio, zoomMin, zoomMax)?.let {
                        confirmedZoomRatio = it
                    }
                    controlNote = "以硬體回讀為準"
                }
                onStateChanged?.invoke(currentState)
            }, ContextCompat.getMainExecutor(context))
            logState(currentState, message = "要求變焦 ${CameraControlPolicy.zoomLabel(clamped)}")
        } catch (e: Throwable) {
            zoomRequestFailed = true
            requestedZoomRatio = confirmedZoomRatio
            controlNote = "變焦失敗"
            logState(currentState, message = controlNote)
            onStateChanged?.invoke(currentState)
        }
    }

    fun applyPinchZoom(scale: Float) {
        // R97-07：pinch 以「要求值」為基準累積，不以確認值，
        // 否則連續 pinch 會被尚未回寫的確認值吃掉位移。
        val next = CameraControlPolicy.pinchZoom(requestedZoomRatio, scale, zoomMin, zoomMax)
        setZoomRatio(next)
    }

    /**
     * R11 A：RAW/DNG 路徑的 zoom 要求。只使用實際 bound camera ID 的
     * Camera2 characteristics；缺能力/範圍外/無法讀取都明示未套用，
     * 不把要求值寫成 confirmed。
     */
    private fun requestDngZoom(requested: Float) {
        val cameraId = boundCameraFacts.boundCameraId
        val facts = cameraId?.let { RawCameraControlReader.read(context, it) }
        if (cameraId == null || facts == null) {
            zoomRequestFailed = true
            requestedZoomRatio = confirmedZoomRatio
            controlNote = "RAW/DNG 變焦未套用：camera facts unavailable (camera=$cameraId) / DEVICE_PENDING"
            logState(currentState, message = controlNote)
            onStateChanged?.invoke(currentState)
            return
        }
        facts.observableZoomRange?.let { range ->
            zoomMin = range.start
            zoomMax = range.endInclusive
        }
        dngControlState.bind(bindEpoch, cameraId, facts)
        val result = dngControlState.requestZoom(requested)
        if (!result.accepted) {
            zoomRequestFailed = true
            requestedZoomRatio = confirmedZoomRatio
            controlNote = "RAW/DNG 變焦未套用：${result.reason ?: RawDngControlPolicy.ZOOM_UNSUPPORTED}"
            logState(currentState, message = controlNote)
            onStateChanged?.invoke(currentState)
            return
        }
        zoomRequestFailed = false
        requestedZoomRatio = result.appliedValue ?: requested
        controlNote = "RAW/DNG 變焦已排入下次快門（待 CaptureResult 回讀" +
            (if (result.note.isNotBlank()) ": ${result.note}" else "") + "）"
        logState(currentState, message = controlNote)
        onStateChanged?.invoke(currentState)
    }

    /**
     * R9.1 / P1-03（上游 B1 CameraXExposureController.kt）：
     * EV offset（例如 +1.5）→ 相機 index（套用真實 step）→ setExposureCompensationIndex。
     */
    fun setEvOffset(offsetEv: Float) {
        // R11 A：RAW/DNG 路徑改走實際 camera ID 的 Camera2 EV range；
        // AE_MODE_OFF（手動曝光）期間仍與 EV 互斥並明示阻擋。
        if (qualityDecision?.requiresDngPath == true) {
            requestDngEv(offsetEv)
            return
        }
        val state = evState
        if (state == null) {
            evRequestFailed = true
            evFailureReason = "EV 未套用：尚未讀到曝光能力"
            controlNote = evFailureReason ?: "EV 未套用"
            logState(currentState, message = controlNote)
            onStateChanged?.invoke(currentState)
            return
        }
        if (!CameraControlPolicy.isEvUsable(state)) {
            evRequestFailed = true
            evFailureReason = "EV 未支援：裝置回報不支援曝光補償"
            controlNote = "EV 未支援：裝置回報不支援曝光補償"
            logState(currentState, message = controlNote)
            onStateChanged?.invoke(currentState)
            return
        }
        // C2：AE_MODE_OFF（手動曝光）期間 EV 互斥；切回自動清掉手動要求後才放行。
        Camera2ControlPolicy.evBlockedReason(
            manualExposureActive || manualExposureAeOffActive || previewManualPlan.applyExposure
        )?.let { blocked ->
            evRequestFailed = true
            evFailureReason = blocked
            controlNote = blocked
            logState(currentState, message = blocked)
            onStateChanged?.invoke(currentState)
            return
        }
        val idx = CameraControlPolicy.offsetToEvIndex(offsetEv, state.step, state.lower, state.upper)
        // R97-07：只記錄要求值；確認值等 ExposureState 回寫。
        requestedEvIndex = idx
        evRequestFailed = false
        evFailureReason = null
        val serial = ++evSerial
        try {
            val epoch = bindEpoch
            val future = camera?.cameraControl?.setExposureCompensationIndex(idx)
            // RG-R99: ExposureState is not a LiveData, so nobody re-reads the
            // confirmed EV index after a request. On completion, read the ACTUAL
            // exposureCompensationIndex back from hardware (never trust the
            // requested idx) and notify so the label reaches CONFIRMED/FAILED.
            future?.addListener({
                if (!Camera2ControlPolicy.acceptCallback(epoch, bindEpoch, serial, evSerial)) {
                    return@addListener
                }
                val confirmed = try {
                    future.get()
                    camera?.cameraInfo?.exposureState?.exposureCompensationIndex
                } catch (_: Throwable) { null }
                if (confirmed != null) {
                    evIndex = confirmed
                    if (confirmed == idx) {
                        evRequestFailed = false
                        evFailureReason = null
                    } else {
                        evRequestFailed = true
                        evFailureReason = "EV 回讀不一致：要求 $idx 實際 $confirmed"
                        controlNote = evFailureReason ?: "EV 未套用"
                    }
                } else {
                    evRequestFailed = true
                    evFailureReason = "EV 請求失敗或無硬體回讀"
                    controlNote = evFailureReason ?: "EV 未套用"
                }
                mainHandler.post { onStateChanged?.invoke(currentState) }
            }, ContextCompat.getMainExecutor(context))
            logState(currentState, message = "要求曝光補償 ${CameraControlPolicy.evLabel(idx, state.step)}")
        } catch (e: Throwable) {
            Log.w(TAG, "設定曝光補償失敗: ${e.message}")
            evRequestFailed = true
            evFailureReason = "EV 失敗：${e.message ?: "未知"}"
            controlNote = "EV 失敗"
            logState(currentState, message = controlNote)
            onStateChanged?.invoke(currentState)
        }
    }

    /**
     * R11 A：RAW/DNG 路徑的 EV 要求。依實際 bound camera ID 的
     * CONTROL_AE_COMPENSATION_RANGE/STEP 換算 index；手動曝光
     * （AE_MODE_OFF）期間明示阻擋，不假裝套用。
     */
    private fun requestDngEv(offsetEv: Float) {
        val manualExposure = manualCaptureRequest.wantsManualExposure ||
            manualExposureActive || manualExposureAeOffActive || previewManualPlan.applyExposure
        if (manualExposure) {
            val blocked = dngControlState.requestEv(offsetEv, manualExposureActive = true)
            val reason = blocked.reason ?: Camera2ControlPolicy.evBlockedReason(true)
            evRequestFailed = true
            evFailureReason = reason
            controlNote = "RAW/DNG EV 未套用：$reason"
            logState(currentState, message = controlNote)
            onStateChanged?.invoke(currentState)
            return
        }
        val cameraId = boundCameraFacts.boundCameraId
        val facts = cameraId?.let { RawCameraControlReader.read(context, it) }
        if (cameraId == null || facts == null) {
            evRequestFailed = true
            evFailureReason = "RAW/DNG EV 未套用：camera facts unavailable (camera=$cameraId) / DEVICE_PENDING"
            controlNote = evFailureReason ?: "RAW/DNG EV 未套用"
            logState(currentState, message = controlNote)
            onStateChanged?.invoke(currentState)
            return
        }
        dngControlState.bind(bindEpoch, cameraId, facts)
        val result = dngControlState.requestEv(offsetEv, manualExposureActive = false)
        if (!result.accepted) {
            evRequestFailed = true
            evFailureReason = result.reason ?: RawDngControlPolicy.EV_UNSUPPORTED
            controlNote = "RAW/DNG EV 未套用：${result.reason ?: RawDngControlPolicy.EV_UNSUPPORTED}"
            logState(currentState, message = controlNote)
            onStateChanged?.invoke(currentState)
            return
        }
        val plan = dngControlState.plannedEv
        evRequestFailed = false
        evFailureReason = null
        if (plan != null) {
            requestedEvIndex = plan.index
            // 顯示用 range/step 來自同一個 camera ID；confirmed 仍等 CaptureResult。
            evState = CameraControlPolicy.EvState(
                lower = plan.lower,
                upper = plan.upper,
                step = plan.step,
                supported = true
            )
        }
        controlNote = "RAW/DNG EV 已排入下次快門（待 CaptureResult 回讀）"
        logState(currentState, message = controlNote)
        onStateChanged?.invoke(currentState)
    }

    /** 綁定完成後，從真實 CameraInfo 讀取 zoom / EV 能力（不捏造）。 */
    private fun refreshCameraControls() {
        val info = camera?.cameraInfo ?: return
        try {
            val zs = info.zoomState.value
            if (zs != null) {
                zoomMin = zs.minZoomRatio
                zoomMax = zs.maxZoomRatio
                Camera2ControlPolicy.confirmZoom(zs.zoomRatio, zoomMin, zoomMax)?.let {
                    confirmedZoomRatio = it
                }
                requestedZoomRatio = zs.zoomRatio
                zoomRequestFailed = false
            }
        } catch (e: Throwable) {
            Log.w(TAG, "ZoomState 讀取失敗: ${e.message}")
        }
        try {
            val es = info.exposureState
            val range = es.exposureCompensationRange
            val rational = es.exposureCompensationStep
            evState = CameraControlPolicy.EvState(
                lower = range.lower,
                upper = range.upper,
                step = CameraControlPolicy.normalizeStep(rational.numerator, rational.denominator),
                supported = es.isExposureCompensationSupported
            )
            evIndex = es.exposureCompensationIndex
            requestedEvIndex = es.exposureCompensationIndex
            evRequestFailed = false
            evFailureReason = null
        } catch (e: Throwable) {
            evState = null
            evRequestFailed = true
            evFailureReason = "EV 能力讀取失敗：${e.message ?: "未知"}"
            Log.w(TAG, "ExposureState 讀取失敗: ${e.message}")
        }
        try {
            confirmedTorchOn = info.torchState.value == androidx.camera.core.TorchState.ON
            syncTorchReadback()
        } catch (e: Throwable) {
            Log.w(TAG, "TorchState 讀取失敗: ${e.message}")
        }
        observeConfirmedControls(info)
    }

    /**
     * R97-07 — 訂閱硬體確認值。
     *
     * 這是本次修復的核心：過去 `setZoomRatio()` / `setEvOffset()` 直接把
     * **要求值**寫進 `zoomRatio` / `evIndex`，UI 因此宣稱硬體已達成
     * 實際上未必套用的狀態。現在確認值只由 CameraX 的 LiveData 回寫：
     *  - `CameraInfo.zoomState` 在硬體真正改變倍率時更新；
     *  - `CameraInfo.exposureState` 在硬體真正套用補償時更新。
     *
     * 觀察者綁在 [lastLifecycleOwner] 上，隨相機綁定一起釋放，避免洩漏。
     */
    private fun observeConfirmedControls(info: CameraInfo) {
        val owner = lastLifecycleOwner ?: return
        val epoch = bindEpoch
        try {
            info.zoomState.observe(owner) { zs ->
                if (epoch == bindEpoch && zs != null) {
                    zoomMin = zs.minZoomRatio
                    zoomMax = zs.maxZoomRatio
                    // C2：只有在硬體回讀有效時才更新 confirmed，絕不拿 requested 補。
                    Camera2ControlPolicy.confirmZoom(zs.zoomRatio, zoomMin, zoomMax)?.let {
                        confirmedZoomRatio = it
                    }
                    // RG-R99: confirmed zoom is a plain @Volatile field, not a
                    // Compose observable. Without this notification the UI keeps
                    // showing PENDING ("套用中…") forever after a drag.
                    mainHandler.post { onStateChanged?.invoke(currentState) }
                }
            }
        } catch (e: Throwable) {
            Log.w(TAG, "ZoomState 觀察失敗: ${e.message}")
        }
        // CameraX 的 ExposureState 不是 LiveData（只有 zoomState 是），
        // 因此 EV 確認值在每次要求後與綁定時主動回讀，不訂閱。
        // 這樣仍滿足「確認值只來自硬體」：回讀的是
        // ExposureState.exposureCompensationIndex，不是我們送出的 index。
    }

    /**
     * R97-07 — 由確認值推導 UI 狀態（requested/confirmed/status 三件套）。
     *
     * 供 UI 顯示「套用中… / 已確認 / 不支援」，不再用要求值冒充結果。
     */
    fun currentZoomState(): com.spektrashoot.app.ui.state.ZoomState =
        CameraControlStatePolicy.zoomState(
            requestedRatio = requestedZoomRatio,
            confirmedRatio = confirmedZoomRatio,
            minRatio = zoomMin,
            maxRatio = zoomMax,
            failed = zoomRequestFailed
        )

    fun currentEvUiState(): com.spektrashoot.app.ui.state.EvState {
        val state = evState
        val blockedByAeOff = manualExposureActive || manualExposureAeOffActive ||
            previewManualPlan.applyExposure
        return CameraControlStatePolicy.evState(
            requestedIndex = requestedEvIndex,
            confirmedIndex = evIndex,
            step = state?.step ?: 0f,
            lowerIndex = state?.lower ?: 0,
            upperIndex = state?.upper ?: 0,
            supported = (state?.supported ?: false) && !blockedByAeOff,
            failed = evRequestFailed,
            reason = if (blockedByAeOff) Camera2ControlPolicy.EV_BLOCKED_BY_AE_OFF else evFailureReason
        )
    }

    fun getExposureCompensationRange(): android.util.Range<Int>? {
        return try {
            camera?.cameraInfo?.exposureState?.exposureCompensationRange
        } catch (_: Exception) { null }
    }

    /**
     * 觸發一次快門。
     *
     * @return 這次快門凍結的 [CaptureContext]；被佇列拒絕或相機未就緒時回 null。
     *   呼叫端要用它來追蹤「哪一次快門還在等結果」，不要自己重建。
     */
    fun takePhoto(
        onSuccess: (File) -> Unit,
        onError: (String) -> Unit
    ): CaptureContext? {
        // R9.2-C：明確的佇列 backpressure，不再以時間 debounce 默默丟事件。
        if (!canCapture) {
            onError("等待取景器串流，請稍後再拍")
            return null
        }
        val pendingBefore = synchronized(captureLock) { pendingCaptures }
        if (CaptureQueuePolicy.isBusy(captureFeedback)) {
            onError("正在寫入上一張")
            return null
        }
        val admission = CaptureQueuePolicy.admit(pendingBefore)
        if (!admission.accepted) {
            OperationTrace.mark("camera", "shutter_press", "rejected", "CAPTURE_QUEUE_FULL")
            onError("快門過於頻繁：同時最多 ${CaptureQueuePolicy.MAX_PENDING} 張正在存檔，請稍候再按")
            return null
        }
        synchronized(captureLock) { pendingCaptures = admission.pendingAfter }
        OperationTrace.mark("camera", "shutter_press", "admitted", "pending=${admission.pendingAfter}")
        setCaptureFeedback(CaptureQueuePolicy.Feedback.PRESSED)

        val capture = imageCapture
        if (capture == null) {
            releaseCaptureSlot()
            setCaptureFeedback(CaptureQueuePolicy.Feedback.FAILED)
            val msg = "相機尚未就緒"
            logState(CameraState.ERROR, errorCode = "CAPTURE_NOT_READY", message = msg)
            onError(msg)
            return null
        }

        logState(CameraState.CAPTURE_STARTED, message = "快門觸發")

        // ── R9.8-C3-01 (V13)：快門被接受時凍結本次的輸入 ──
        //
        // 凍結必須發生在「這裡」，也就是所有前置檢查都通過之後、真正分派
        // 到 JPEG／DNG 之前。早一步會在相機未就緒時留下假的等待；晚一步
        // 則可能凍結到使用者已經改過的值。
        val capturePlanForContext = ManualCapturePlanner.plan(
            manualCapabilities,
            manualCaptureRequest,
            requestedFrameDurationNs = null
        )
        val frozenContext = CaptureContext(
            captureId = CaptureContext.nextId(),
            requestGeneration = manualGeneration,
            // 用「實際綁定後讀回的 ID」，不是使用者要求的 ID。要求與實際
            // 在 R9.4-B 就已分開；拿要求當身分會讓換鏡頭後舊結果誤判成相符。
            cameraId = boundCameraFacts.boundCameraId
                ?: "",
            requestedIso = manualCaptureRequest.iso,
            requestedExposureTimeNs = manualCaptureRequest.exposureTimeNs,
            requestedFocusDiopters = manualCaptureRequest.focusDiopters,
            plannedIso = capturePlanForContext.iso,
            plannedExposureTimeNs = capturePlanForContext.exposureTimeNs,
            plannedFocusDiopters = capturePlanForContext.focusDiopters,
            route = if (qualityDecision?.requiresDngPath == true ||
                lastRawJpegPlan?.route == RawJpegRoutePolicy.Route.CAMERAX_RAW ||
                lastRawJpegPlan?.route == RawJpegRoutePolicy.Route.CAMERAX_RAW_JPEG
            ) CaptureRoute.DNG else CaptureRoute.JPEG
        )
        latestCaptureContext = frozenContext
        Log.i(
            TAG,
            "快門 #${frozenContext.captureId} 凍結: camera=${frozenContext.cameraId} " +
                "route=${frozenContext.route} gen=${frozenContext.requestGeneration} " +
                "reqIso=${frozenContext.requestedIso} planIso=${frozenContext.plannedIso} " +
                "reqNs=${frozenContext.requestedExposureTimeNs} planNs=${frozenContext.plannedExposureTimeNs}"
        )

        // M4-C：品質決策要求真 DNG 時，絕不呼叫 CameraX takePicture（那只會
        // 產 JPEG）。改走 Camera2 + DngCreator 的 RAW_SENSOR 路徑。
        val cameraxRawPlan = lastRawJpegPlan?.takeIf { RawJpegRoutePolicy.isCameraXRaw(it) }
        if (cameraxRawPlan != null) {
            captureRawViaCameraX(
                plan = cameraxRawPlan,
                onSuccess = { f ->
                    setCaptureFeedback(CaptureQueuePolicy.Feedback.SAVING)
                    releaseCaptureSlot()
                    onSuccess(f)
                },
                onError = { e ->
                    setCaptureFeedback(CaptureQueuePolicy.Feedback.FAILED)
                    releaseCaptureSlot()
                    onError(e)
                },
                captureContext = frozenContext
            )
            return frozenContext
        }
        if (qualityDecision?.requiresDngPath == true) {
            captureRawDng(
                onSuccess = { f ->
                    setCaptureFeedback(CaptureQueuePolicy.Feedback.SAVING)
                    releaseCaptureSlot()
                    onSuccess(f)
                },
                onError = { e ->
                    setCaptureFeedback(CaptureQueuePolicy.Feedback.FAILED)
                    releaseCaptureSlot()
                    onError(e)
                },
                captureContext = frozenContext
            )
            return frozenContext
        }

        val targetDir = CaptureAssetPolicy.persistentDir(context.filesDir)
        targetDir.mkdirs()
        // R9.2-C：單調序號讓同一毫秒內的連續快門也不會互相覆蓋。
        val outputFile = File(
            targetDir,
            CaptureQueuePolicy.fileName(
                "spektra_raw_${java.util.UUID.randomUUID()}", System.currentTimeMillis(),
                captureSequence.incrementAndGet(), "jpg"
            )
        )
        val outputOptions = ImageCapture.OutputFileOptions.Builder(outputFile).build()

        // R9.8-C3-05：把 planner 的結論轉成實際的 Camera2 請求鍵。
        //
        // 在此之前，手動值只進得了 RAW 路徑；預設的快門路徑是 CameraX JPEG，
        // 那裡一個手動鍵都沒套，UI 卻顯示手動 —— 那是在對使用者說謊。
        val manualPlan = ManualCapturePlanner.plan(
            manualCapabilities,
            manualCaptureRequest,
            requestedFrameDurationNs = null
        )
        // R9.8-C3-03 (V13)：用「已綁定」的鍵，不是「剛要求」的鍵。
        //
        // 舊版在這裡算 ManualJpegRequestPolicy.options(plan, manualCaptureRequest)，
        // 也就是使用者最後一次要求的值。但真正拍照的 ImageCapture 可能
        // 還綁著上一版 —— 滑杆一動、重綁還在 mainHandler 佇列裡時按快門，
        // 照片是舊值，log 與回報卻寫新值。
        val bindAdmission = BoundManualRequestPolicy.admit(
            boundManualState,
            shutterCameraId = boundCameraFacts.boundCameraId
                ?: ""
        )
        if (bindAdmission is BoundManualRequestPolicy.Admission.Queue) {
            // 綁定落後：不拍。已經佔用的 capture slot 要還回去，
            // 否則使用者看到「拍攝中」卡住卻什麼都沒發生。
            releaseCaptureSlot()
            setCaptureFeedback(CaptureQueuePolicy.Feedback.IDLE)
            val msg = "手動設定正在套用，請稍候再按快門"
            Log.i(TAG, "快門暫停: ${bindAdmission.reason}")
            onError(msg)
            return null
        }
        val boundOptions = when (bindAdmission) {
            is BoundManualRequestPolicy.Admission.Proceed -> bindAdmission.options
            is BoundManualRequestPolicy.Admission.ProceedWithStaleBind -> {
                // 重綁失敗或逾時：照拍，但回報必須說實話。
                Log.w(TAG, "手動鍵使用舊綁定: ${bindAdmission.reason}")
                bindAdmission.options
            }
            is BoundManualRequestPolicy.Admission.Queue -> appliedManualOptions
        }
        val jpegManualOptions = boundOptions
        if (jpegManualOptions.note != "manual=none") {
            Log.i(TAG, "JPEG 手動套用: ${jpegManualOptions.note} " +
                "iso=${jpegManualOptions.sensitivity} " +
                "exp=${jpegManualOptions.exposureTimeNs}ns " +
                "focus=${jpegManualOptions.focusDistanceDiopters}")
        }
        if (ManualJpegRequestPolicy.shouldReportDowngrade(manualPlan)) {
            Log.w(TAG, "手動要求被降級: ${manualPlan.downgradeReason}")
        }
        // CameraX 1.6.2 的 takePicture 沒有 CaptureRequestOptions 重載（四參數
        // 版本是兩個 OutputFileOptions）。手動鍵在 bind 時就已掛在
        // ImageCapture.Builder 上，這裡只負責記錄實際生效的是哪一組。
        val flashRequestedAtShot = currentFlashMode
        try {
            capture.takePicture(
            outputOptions,
            executor,
            object : ImageCapture.OnImageSavedCallback {
                override fun onImageSaved(outputFileResults: ImageCapture.OutputFileResults) {
                    recordJpegFlashExif(outputFile, flashRequestedAtShot)
                    mainHandler.post {
                        setCaptureFeedback(CaptureQueuePolicy.Feedback.SAVING)
                        releaseCaptureSlot()
                        onStateChanged?.invoke(currentState)
                        logState(
                            CameraState.CAPTURE_SUCCEEDED,
                            message = "拍照成功: ${outputFile.name} (${outputFile.length()} bytes)" +
                                if (jpegManualOptions.isEmpty) "" else " [${jpegManualOptions.note}]"
                        )
                        // JPEG 路徑沒有 TotalCaptureResult 可讀（CameraX 不吐），
                        // 所以誠實的結論是 requested 而不是 confirmed。
                        if (!jpegManualOptions.isEmpty) {
                            val outcome = ManualCaptureOutcome(
                                applied = true,
                                note = "manual=inconclusive(CameraX 不提供 CaptureResult)"
                            )
                            onManualCaptureReport?.invoke(
                                ManualCaptureReport(frozenContext, outcome)
                            )
                            @Suppress("DEPRECATION")
                            onManualCaptureResult?.invoke(outcome)
                        }
                        onSuccess(outputFile)
                    }
                }

                override fun onError(exception: ImageCaptureException) {
                    mainHandler.post {
                        setCaptureFeedback(CaptureQueuePolicy.Feedback.FAILED)
                        releaseCaptureSlot()
                        val errMsg = "快門拍攝失敗: ${exception.message}"
                        logState(
                            CameraState.ERROR,
                            errorCode = "CAPTURE_ERR_${exception.imageCaptureError}",
                            message = errMsg
                        )
                        onError(errMsg)
                    }
                }
            }
            )
        } catch (e: RuntimeException) {
            releaseCaptureSlot()
            notifyCaptureFailed()
            onError("未能提交拍攝，請檢查相機與儲存空間")
            return null
        }
        return frozenContext
    }

    /**
     * vc91：以拍攝結果（JPEG EXIF FLASH）核對 requested 閃燈；只記錄真實欄位，
     * 缺失或不相符時明示，不以 UI 文字假裝已觸發。
     */
    private fun recordJpegFlashExif(file: File, requestedMode: Int) {
        val tag = runCatching {
            ExifInterface(file.absolutePath).getAttributeInt(ExifInterface.TAG_FLASH, -1)
        }.getOrElse { -1 }
        val fired: Boolean? = if (tag >= 0) (tag and 0x1) != 0 else null
        val mismatch = when {
            fired == null && requestedMode == ImageCapture.FLASH_MODE_ON -> "FLASH:EXIF_MISSING"
            fired != null && requestedMode == ImageCapture.FLASH_MODE_ON && !fired -> "FLASH:EXIF_NOT_FIRED"
            fired != null && requestedMode == ImageCapture.FLASH_MODE_OFF && fired -> "FLASH:EXIF_FIRED_WHEN_OFF"
            else -> null
        }
        flashLastShotMode = requestedMode
        flashLastShotExif = tag
        flashLastShotMismatch = mismatch
        if (mismatch != null) {
            flashStatus = ControlStatus.FAILED
            flashFailureReason = mismatch
        }
        Log.i(
            TAG,
            "閃燈拍攝回讀: requested=$requestedMode exifFlash=$tag fired=$fired mismatch=${mismatch ?: "none"}"
        )
    }

    /**
     * M4-C：真正的 RAW_SENSOR → DNG 擷取路徑。
     *
     * 只有當 [CaptureQualityDecision.requiresDngPath] 為 true（使用者選了 RAW
     * 且目前鏡頭宣告 RAW 能力）時才會被 [takePhoto] 呼叫。
     *
     * 誠實不變式（R8.4）：
     *  - 能力閘門：再次讀 CameraCharacteristics，無 RAW_SENSOR 就直接失敗並
     *    標 DEVICE_PENDING，絕不把 JPEG 改副檔名冒充 DNG。
     *  - CameraX 與 Camera2 不能同時佔用同一顆相機 → 先在主執行緒 unbindAll，
     *    等完成後才在背景開 DngCaptureSession。
     *  - DNG 直接寫入 persistentDir（getExternalFilesDir(PICTURES)），不進 cacheDir，
     *    避免系統清 cache 後整卷消失（M4-A 的 P0 資料遺失）。
     *  - 無論成功失敗，一律在主執行緒重新 bindPreviewAndCapture 還原預覽，
     *    滿足「不因 RAW 造成預覽黑畫面」的硬性要求。
     *  - RawInputModule.probe 在此作為診斷（標記 pipeline stage），不是硬閘門：
     *    DngCaptureSession 已驗證 image.format == RAW_SENSOR 才寫檔；
     *    解析器的裝置端邊界不應讓快門失效。真正的「消費端邊界」在
     *    BatchDevelopmentCoordinator（避免把 DNG 當線性 RAW 送進 SpektraLab）。
     */
    /**
     * R9.8-C3-03: 設定下一次快門要用的手動值。
     *
     * 傳 [ManualCaptureRequest.NONE] 即回到全自動。這裡不驗證值 ——
     * 驗證發生在 [ManualCapturePlanner.plan]，那裡才有能力資訊。
     */
    /**
     * R9.8-C3-05：把純 Kotlin 的手動決策轉成 Camera2 請求鍵並掛到 Builder。
     *
     * 這裡是「決策」與「套用」的分界。決策在 [ManualJpegRequestPolicy]，
     * 可以在 JVM 測試裡斷言；套用只能在有 Android 執行期的地方做，所以留在
     * 這裡。這樣「手動值到底有沒有送進硬體」就只有一個地方會答錯。
     *
     * 為什麼是 Builder 而不是 per-shot：CameraX 1.6.2 的 takePicture 沒有
     * CaptureRequestOptions 重載（四參數版本是兩個 OutputFileOptions）。
     * Camera2Interop.Extender 掛上的鍵屬於 use case 設定，因此手動值變更
     * 必須重新綁定 —— 見 setManualCaptureRequest。
     */
    // androidx lint 的 UnsafeOptInUsageError 不認 Kotlin 的 @OptIn（同一專案在
    // buildCameraSelector 已記錄過同樣現象），所以這裡需要針對性 suppression。
    // 呼叫端以能力探測結果為閘門，不支援的鏡頭根本不會走到這個方法。
    @OptIn(androidx.camera.camera2.interop.ExperimentalCamera2Interop::class)
    @SuppressLint("UnsafeOptInUsageError")
    private fun applyManualOptionsToCaptureBuilder(
        builder: ImageCapture.Builder,
        options: ManualJpegRequestPolicy.RequestOptions
    ) {
        val extender = androidx.camera.camera2.interop.Camera2Interop.Extender(builder)
        options.aeMode?.let {
            extender.setCaptureRequestOption(
                android.hardware.camera2.CaptureRequest.CONTROL_AE_MODE, it
            )
        }
        options.sensitivity?.let {
            extender.setCaptureRequestOption(
                android.hardware.camera2.CaptureRequest.SENSOR_SENSITIVITY, it
            )
        }
        options.exposureTimeNs?.let {
            extender.setCaptureRequestOption(
                android.hardware.camera2.CaptureRequest.SENSOR_EXPOSURE_TIME, it
            )
        }
        options.frameDurationNs?.let {
            extender.setCaptureRequestOption(
                android.hardware.camera2.CaptureRequest.SENSOR_FRAME_DURATION, it
            )
        }
        options.afMode?.let {
            extender.setCaptureRequestOption(
                android.hardware.camera2.CaptureRequest.CONTROL_AF_MODE, it
            )
        }
        options.focusDistanceDiopters?.let {
            extender.setCaptureRequestOption(
                android.hardware.camera2.CaptureRequest.LENS_FOCUS_DISTANCE, it
            )
        }
    }

    /**
     * C2：把目前手動要求翻成 requested/confirmed/unsupported/failed 分開的狀態。
     * 每次請求變更或重綁都重置確認值，不沿用舊 session 的讀回。
     */
    private fun refreshManualExposureState(
        request: ManualCaptureRequest,
        previewPlan: PreviewManualPolicy.Plan
    ) {
        when (val decision = Camera2ControlPolicy.decideExposure(manualCapabilities, request)) {
            is Camera2ControlPolicy.ExposureCommand.Apply -> {
                manualExposureActive = true
                // 每次請求（含同值重按重試）都重新送 options、清 divergences 與
                // 舊讀回；不能因 requested 相同就跳過，否則 FAILED 會永遠 sticky。
                manualExposureSerial++
                manualExposureDivergences = 0
                lastReadbackAeMode = null
                lastReadbackIso = null
                lastReadbackExposureNs = null
                manualExposureReadback = Camera2ControlPolicy.pendingExposure(
                    iso = decision.iso,
                    exposureTimeNs = decision.exposureTimeNs,
                    reason = if (previewPlan.applyExposure) null
                    else Camera2ControlPolicy.PREVIEW_BUDGET_EXCEEDED
                )
            }
            is Camera2ControlPolicy.ExposureCommand.Clear -> {
                manualExposureActive = false
                manualExposureSerial++
                manualExposureDivergences = 0
                lastReadbackAeMode = null
                lastReadbackIso = null
                lastReadbackExposureNs = null
                manualExposureReadback = Camera2ControlPolicy.ExposureReadback()
            }
            is Camera2ControlPolicy.ExposureCommand.Unsupported -> {
                manualExposureActive = false
                manualExposureSerial++
                manualExposureDivergences = 0
                manualExposureReadback = Camera2ControlPolicy.unsupportedExposure(
                    request.iso, request.exposureTimeNs, decision.reason
                )
            }
            is Camera2ControlPolicy.ExposureCommand.Rejected -> {
                manualExposureActive = false
                manualExposureSerial++
                manualExposureDivergences = 0
                manualExposureReadback = Camera2ControlPolicy.failedExposure(
                    request.iso, request.exposureTimeNs, null, null, decision.reason
                )
            }
        }
    }

    /** 用 TotalCaptureResult 的實際硬體回讀更新手動曝光狀態。 */
    private fun updateManualExposureReadback(
        aeMode: Int?,
        iso: Int?,
        exposureTimeNs: Long?,
        isStill: Boolean
    ): Boolean {
        if (!Camera2ControlPolicy.shouldEvaluateManualReadback(
                manualExposureActive, previewManualPlan.applyExposure, isStill
            )
        ) return false
        val before = manualExposureReadback
        val result = Camera2ControlPolicy.applyExposureReadback(
            current = before,
            observedAeMode = aeMode,
            observedIso = iso,
            observedExposureTimeNs = exposureTimeNs,
            divergences = manualExposureDivergences
        )
        manualExposureDivergences = result.divergences
        manualExposureReadback = result.state
        return result.state != before
    }

    /**
     * C2：用 Camera2CameraControl.setCaptureRequestOptions 把 ISO／快門／
     * AE_MODE_OFF 真正套到目前的 CameraX session；恢復自動時 clear 手動 request。
     * 只套預覽吃得下的曝光（[PreviewManualPolicy] 的 33ms 預算），長曝光仍由
     * ImageCapture 的 manual options 處理。
     */
    @SuppressLint("UnsafeOptInUsageError")
    private fun applyManualExposureToCamera(epoch: Long) {
        val cam = camera ?: return
        val decision = Camera2ControlPolicy.decideExposure(manualCapabilities, manualCaptureRequest)
        val shouldApply = decision is Camera2ControlPolicy.ExposureCommand.Apply &&
            previewManualPlan.applyExposure
        val serial = manualExposureSerial
        try {
            val camera2Control =
                androidx.camera.camera2.interop.Camera2CameraControl.from(cam.cameraControl)
            if (shouldApply) {
                val apply = decision as Camera2ControlPolicy.ExposureCommand.Apply
                val options = androidx.camera.camera2.interop.CaptureRequestOptions.Builder()
                    .setCaptureRequestOption(
                        android.hardware.camera2.CaptureRequest.CONTROL_AE_MODE,
                        ManualCapturePlanner.AE_MODE_OFF
                    )
                    .setCaptureRequestOption(
                        android.hardware.camera2.CaptureRequest.SENSOR_SENSITIVITY,
                        apply.iso
                    )
                    .setCaptureRequestOption(
                        android.hardware.camera2.CaptureRequest.SENSOR_EXPOSURE_TIME,
                        apply.exposureTimeNs
                    )
                    .setCaptureRequestOption(
                        android.hardware.camera2.CaptureRequest.SENSOR_FRAME_DURATION,
                        apply.frameDurationNs
                    )
                    .build()
                // 保守：送request前就記下「選項可能已在 session」，失敗時不歸零，
                // 確保之後恢復自動一定會送 clearCaptureRequestOptions。
                camera2ManualOptionsApplied = true
                manualExposureAeOffActive = true
                val future = camera2Control.setCaptureRequestOptions(options)
                future.addListener({
                    if (!Camera2ControlPolicy.acceptCallback(epoch, bindEpoch, serial, manualExposureSerial)) {
                        return@addListener
                    }
                    if (runCatching { future.get() }.isFailure) {
                        camera2ManualOptionsApplied = true
                        manualExposureAeOffActive = true
                        manualExposureReadback = Camera2ControlPolicy.failRequestedExposure(
                            manualExposureReadback,
                            Camera2ControlPolicy.REQUEST_FAILED
                        )
                        controlNote = "手動曝光未套用"
                        logState(currentState, errorCode = "MANUAL_EXPOSURE_FAILED", message = controlNote)
                        onStateChanged?.invoke(currentState)
                    } else {
                        // request options 已收下不等於硬體確認；確認仍等 CaptureResult 回讀。
                        onStateChanged?.invoke(currentState)
                    }
                }, ContextCompat.getMainExecutor(context))
            } else {
                if (camera2ManualOptionsApplied) {
                    // 清除期間仍可能停在 AE_OFF，先維持 EV 互斥直到 clear 成功。
                    manualExposureAeOffActive = true
                    val future = camera2Control.clearCaptureRequestOptions()
                    future.addListener({
                        if (!Camera2ControlPolicy.acceptCallback(epoch, bindEpoch, serial, manualExposureSerial)) {
                            return@addListener
                        }
                        if (runCatching { future.get() }.isSuccess) {
                            camera2ManualOptionsApplied = false
                            manualExposureAeOffActive = false
                            controlNote = "已恢復自動曝光"
                        } else {
                            camera2ManualOptionsApplied = true
                            manualExposureAeOffActive = true
                            manualExposureReadback = Camera2ControlPolicy.clearFailedExposure(
                                manualExposureReadback
                            )
                            controlNote = "清除手動曝光選項失敗"
                            logState(currentState, errorCode = "MANUAL_CLEAR_FAILED", message = controlNote)
                        }
                        onStateChanged?.invoke(currentState)
                    }, ContextCompat.getMainExecutor(context))
                } else {
                    manualExposureAeOffActive = false
                }
            }
        } catch (e: Throwable) {
            if (shouldApply) {
                camera2ManualOptionsApplied = true
                manualExposureAeOffActive = true
                manualExposureReadback = Camera2ControlPolicy.failRequestedExposure(
                    manualExposureReadback,
                    Camera2ControlPolicy.REQUEST_FAILED
                )
                controlNote = "手動曝光失敗"
                logState(currentState, errorCode = "MANUAL_EXPOSURE_FAILED", message = controlNote)
                onStateChanged?.invoke(currentState)
            } else {
                camera2ManualOptionsApplied = true
                manualExposureAeOffActive = true
                manualExposureReadback = Camera2ControlPolicy.clearFailedExposure(
                    manualExposureReadback
                )
                controlNote = "清除手動曝光選項失敗"
                logState(currentState, errorCode = "MANUAL_CLEAR_FAILED", message = controlNote)
                onStateChanged?.invoke(currentState)
            }
        }
    }

    override fun setManualCaptureRequest(request: ManualCaptureRequest) {
        if (pendingCaptures != 0) return
        manualCaptureRequest = request
        Log.i(TAG, "手動擷取要求已設定: iso=${request.iso} exp=${request.exposureTimeNs}ns " +
            "focus=${request.focusDiopters}")
        // R11 A：手動曝光 AE_MODE_OFF 與 EV 互斥；RAW/DNG 的待套用 EV
        // 必須清掉（明示），否則快門會同時聲稱 AE_OFF 與 EV。
        if (qualityDecision?.requiresDngPath == true &&
            request.wantsManualExposure && dngControlState.plannedEv != null
        ) {
            val cleared = dngControlState.requestEv(0f, manualExposureActive = true)
            evRequestFailed = true
            evFailureReason = cleared.reason ?: RawDngControlPolicy.EV_BLOCKED_BY_AE_OFF
            controlNote = "RAW/DNG EV 互斥：$evFailureReason"
            logState(currentState, message = controlNote)
        }

        // 手動鍵只能掛在 ImageCapture.Builder 上（CameraX 1.6.2 的 takePicture
        // 沒有 CaptureRequestOptions 重載），所以要求真的變了就得重綁。
        val nextPlan = ManualCapturePlanner.plan(
            manualCapabilities, request, requestedFrameDurationNs = null
        )
        val nextOptions = ManualJpegRequestPolicy.options(nextPlan, request)
        // R9.8-C3-05 (V13)：預覽也要跟著改。若只有拍照的鍵變了但預覽
        // 沒變，使用者看到的畫面就與成片不一致。
        val nextPreviewPlan = PreviewManualPolicy.plan(nextPlan)
        previewManualPlan = nextPreviewPlan
        refreshManualExposureState(request, nextPreviewPlan)
        // C2：先讓 Camera2CameraControl 套用/清除目前 session 的手動選項；
        // 重綁完成後 bindPreviewAndCapture 會再套一次（Camera2Control 跟著新相機）。
        applyManualExposureToCamera(bindEpoch)
        applyFlashModeToCurrentUseCase("manual_request")
        // 拖滑杆時值一直在動，夾限之後卻可能完全相同 —— 那種情況重綁只是
        // 讓預覽閃一下，不需要做。
        if (nextOptions == appliedManualOptions &&
            boundManualState.bindStatus == BoundManualRequestPolicy.BindStatus.IDLE
        ) {
            return
        }
        if (qualityDecision?.requiresDngPath == true) return  // RAW 路徑自行處理

        val owner = lastLifecycleOwner ?: return

        // R9.8-C3-03 (V13)：先登記新 revision，再排重綁。順序不能顛倒 ——
        // 若先排再登記，mainHandler 可能在登記前就執行完並回寫 applied，
        // 造成 applied 停在舊值。
        boundManualState = BoundManualRequestPolicy.requestChange(boundManualState)
        val targetRevision = boundManualState.requestedRevision

        mainHandler.post {
            // 滑杆拖了 20 格時，這裡會被排 20 次；只有最後一次該真的綁。
            if (!BoundManualRequestPolicy.shouldBind(boundManualState, targetRevision)) {
                Log.i(TAG, "手動鍵重綁跳過: revision=$targetRevision 已被更新的要求取代")
                return@post
            }
            boundManualState = BoundManualRequestPolicy.markBindScheduled(boundManualState)
            try {
                bindPreviewAndCapture(owner)
                Log.i(
                    TAG,
                    "手動鍵變更 → 已重綁: ${nextOptions.note} (revision=$targetRevision) " +
                        "previewExposure=${nextPreviewPlan.applyExposure} " +
                        "previewFocus=${nextPreviewPlan.applyFocus}"
                )
            } catch (e: Exception) {
                boundManualState = BoundManualRequestPolicy.markBindFailed(boundManualState)
                Log.w(TAG, "手動鍵重綁失敗: ${e.message} (revision=$targetRevision)")
            }
        }
    }

    /**
     * R9.8-C3-04 (V13)：最近一次收斂後的自動曝光值，用來當手動模式起點。
     *
     * 回 null 表示還沒有可信的觀測 —— 呼叫端必須用
     * [ManualStartValuePolicy] 的 DEFAULT，不能自己猜一個數字。
     */
    fun lastTrustedAutoExposure(): ManualStartValuePolicy.AeObservation? = aeRecorder.trusted()

    /**
     * R9.8-C3-05 (V13)：目前預覽實際套用了哪些手動鍵。
     *
     * 與「拍照會套用什麼」是兩件事：預覽吃不下長曝光時這裡的
     * applyExposure 是 false，而快門那邊仍然是手動。UI 必須分別呈現，
     * 否則使用者會以為看到的畫面就是成片。
     */
    @Volatile
    var previewManualPlan: PreviewManualPolicy.Plan = PreviewManualPolicy.plan(null)
        private set

    /** 目前生效的手動要求（給 UI 顯示「下次快門會用什麼」）。 */
    fun currentManualCaptureRequest(): ManualCaptureRequest = manualCaptureRequest

    /**
     * R9.8-C3-03: 探測目前鏡頭的手動能力。
     *
     * 走 Camera2 `getCameraCharacteristics`，不經過 CameraX —— CameraX
     * 沒有公開手動感測器範圍的 API。結果快取在 [manualCapabilities]。
     */
    override fun probeManualCapabilities(onResult: (ManualCameraCapabilities?) -> Unit) {
        val epoch = bindEpoch
        val id = boundCameraFacts.boundCameraId ?: return onResult(null)
        executor.execute {
            val caps = try {
                val manager = context.getSystemService(Context.CAMERA_SERVICE)
                    as? android.hardware.camera2.CameraManager
                if (manager == null) {
                    null
                } else {
                    ManualCameraCapabilityReader.read(
                        id, manager.getCameraCharacteristics(id)
                    )
                }
            } catch (e: Throwable) {
                Log.w(TAG, "手動能力探測失敗: ${e.message}")
                null
            }
            mainHandler.post {
                if (epoch == bindEpoch) {
                    manualCapabilities = caps
                    onResult(caps)
                }
            }
        }
    }

    /**
     * R5/B3(ii)：取出與 [rawFile] 配對的 CameraX RAW+JPEG 伴生 JPEG（cache 暫存檔）。
     *
     * 只有當最近一次 RAW 成功（[finishRawJpeg]）的 RAW 路徑 == [rawFile] 時才回傳；
     * 取出即清除（一次性），避免 late／其他擷取的伴生檔混入下一張照片。
     */
    fun consumeRawJpegCompanion(rawFile: File): File? = synchronized(rawJpegCompanionLock) {
        val expectedRaw = lastRawJpegRawFile
        val companion = lastRawJpegCompanionFile
        if (expectedRaw != null && companion != null &&
            expectedRaw.absolutePath == rawFile.absolutePath &&
            companion.exists() && companion.length() > 0L
        ) {
            lastRawJpegRawFile = null
            lastRawJpegCompanionFile = null
            companion
        } else {
            null
        }
    }

    /**
     * R5 / B3(i)：CameraX 公開 RAW / RAW+JPEG 擷取（不 unbind 相機、不獨佔相機）。
     *
     * 依 [RawJpegRoutePolicy] 決定單 RAW 或雙輸出；雙輸出使用 CameraX 1.6.2
     * `takePicture(rawOptions, jpegOptions, executor, callback)`，callback 順序
     * 不保證，由 [RawJpegCaptureTracker] 彙整；逾時由 mainHandler 收斂，避免
     * 永久 pending。RAW 原檔一定是主交付物；JPEG 伴生檔位置記在
     * [lastRawJpegCompanionFile]（cache 暫存，持久化屬後續切片 DEVICE_PENDING）。
     */
    private fun captureRawViaCameraX(
        plan: RawJpegRoutePolicy.Plan,
        onSuccess: (File) -> Unit,
        onError: (String) -> Unit,
        captureContext: CaptureContext? = null
    ) {
        val capture = imageCapture
        if (capture == null) {
            val msg = "相機尚未就緒"
            mainHandler.post { onError(msg) }
            return
        }
        val dir = File(context.cacheDir, "camerax_raw").apply { mkdirs() }
        val seq = captureSequence.incrementAndGet()
        val stamp = System.currentTimeMillis()
        val rawFile = File(dir, "cx_raw_${stamp}_$seq.dng")
        val expectJpeg = plan.route == RawJpegRoutePolicy.Route.CAMERAX_RAW_JPEG
        val jpegFile = if (expectJpeg) File(dir, "cx_jpg_${stamp}_$seq.jpg") else null
        val tracker = RawJpegCaptureTracker(expectJpeg = expectJpeg)
        // vc47 P0 (owner 8192165154): tracker is the ONLY terminal issuer. Every
        // callback and the deadline go through handle(). RawJpegDeliveryGate only
        // dedupes delivery of an already-issued terminal; it never owns terminal
        // state (vc43 let deadline CAS an external flag before tracker.onTimeout(),
        // so neither path delivered and the capture slot leaked).
        val deliveryGate = RawJpegDeliveryGate()
        lateinit var deliver: (RawJpegCaptureTracker.Terminal) -> Unit
        val handle: (RawJpegCaptureTracker.Terminal?) -> Unit = { terminal ->
            if (deliveryGate.accept(terminal)) {
                mainHandler.post { deliver(terminal!!) }
            }
        }
        val deadline = Runnable { handle(tracker.onTimeout()) }
        deliver = { terminal ->
            mainHandler.removeCallbacks(deadline)
            finishRawJpeg(terminal, plan, rawFile, jpegFile, onSuccess, onError)
        }
        mainHandler.postDelayed(deadline, tracker.effectiveDeadlineMs)

        val rawOptions = ImageCapture.OutputFileOptions.Builder(rawFile).build()
        val callback = object : ImageCapture.OnImageSavedCallback {
            override fun onImageSaved(outputFileResults: ImageCapture.OutputFileResults) {
                val fmt = outputFileResults.imageFormat
                when (fmt) {
                    android.graphics.ImageFormat.RAW_SENSOR -> handle(tracker.onRawSaved())
                    android.graphics.ImageFormat.JPEG -> handle(tracker.onJpegSaved())
                    else -> Log.w(TAG, "RAW/JPEG callback 未知格式: $fmt")
                }
            }

            override fun onError(exception: androidx.camera.core.ImageCaptureException) {
                Log.w(TAG, "CameraX RAW/JPEG 擷取失敗: ${exception.imageCaptureError} ${exception.message}")
                handle(tracker.onFailure("CAMERAX_${plan.route}:${exception.imageCaptureError}"))
            }
        }
        try {
            if (expectJpeg && jpegFile != null) {
                val jpegOptions = ImageCapture.OutputFileOptions.Builder(jpegFile).build()
                capture.takePicture(rawOptions, jpegOptions, executor, callback)
            } else {
                capture.takePicture(rawOptions, executor, callback)
            }
            Log.i(TAG, "CameraX RAW 擷取已送出: route=${plan.route} raw=${rawFile.name} jpeg=${jpegFile?.name}")
        } catch (t: Throwable) {
            Log.w(TAG, "CameraX RAW 擷取無法啟動: ${t.message}")
            handle(tracker.onFailure("TAKE_PICTURE_THROWN:${t.javaClass.simpleName}"))
        }
    }

    private fun finishRawJpeg(
        terminal: RawJpegCaptureTracker.Terminal,
        plan: RawJpegRoutePolicy.Plan,
        rawFile: File,
        jpegFile: File?,
        onSuccess: (File) -> Unit,
        onError: (String) -> Unit
    ) {
        lastRawJpegOutcome = terminal.outcome.name + (terminal.reason?.let { ":$it" } ?: "")
        val rawOk = rawFile.exists() && rawFile.length() > 0L
        val jpegOk = jpegFile != null && jpegFile.exists() && jpegFile.length() > 0L
        when (terminal.outcome) {
            RawJpegCaptureTracker.Outcome.COMPLETE -> {
                if (!rawOk) {
                    lastRawJpegOutcome = "FAILED:RAW_FILE_MISSING"
                    lastRawJpegRawFile = null
                    logState(CameraState.ERROR, errorCode = "RAW_FILE_MISSING", message = lastRawJpegOutcome)
                    onError("RAW 擷取結果檔案缺失")
                    return
                }
                if (jpegFile != null && !jpegOk) {
                    lastRawJpegOutcome = "PARTIAL:JPEG_FILE_MISSING"
                    lastRawJpegRawFile = rawFile
                    lastRawJpegCompanionFile = null
                    logState(CameraState.CAPTURE_SUCCEEDED,
                        message = "CameraX RAW 成功但 JPEG 伴生檔缺失（部分成功）: ${rawFile.name}")
                    onSuccess(rawFile)
                    return
                }
                lastRawJpegRawFile = rawFile
                lastRawJpegCompanionFile = jpegFile?.takeIf { jpegOk }
                logState(CameraState.CAPTURE_SUCCEEDED,
                    message = "CameraX ${plan.route} 成功: ${rawFile.name} (${rawFile.length()} bytes)" +
                        (jpegFile?.let { " + ${it.name} (${it.length()} bytes)" } ?: ""))
                onSuccess(rawFile)
            }
            RawJpegCaptureTracker.Outcome.RAW_ONLY -> {
                if (!rawOk) {
                    lastRawJpegOutcome = "FAILED:RAW_FILE_MISSING"
                    lastRawJpegRawFile = null
                    onError("RAW 擷取結果檔案缺失")
                    return
                }
                lastRawJpegRawFile = rawFile
                lastRawJpegCompanionFile = null
                logState(CameraState.CAPTURE_SUCCEEDED,
                    message = "CameraX RAW 部分成功（${terminal.reason ?: "JPEG 缺失"}）: ${rawFile.name}")
                onSuccess(rawFile)
            }
            RawJpegCaptureTracker.Outcome.JPEG_ONLY -> {
                lastRawJpegRawFile = null
                lastRawJpegCompanionFile = jpegFile?.takeIf { jpegOk }
                logState(CameraState.ERROR, errorCode = "RAW_MISSING_JPEG_ONLY",
                    message = "RAW 擷取失敗，只取得 JPEG（不冒充 RAW）: ${terminal.reason ?: ""}")
                onError("RAW 擷取失敗（只取得 JPEG，未冒充 RAW）")
            }
            else -> {
                lastRawJpegRawFile = null
                if (jpegFile != null && jpegFile.exists()) jpegFile.delete()
                logState(CameraState.ERROR, errorCode = "RAW_JPEG_FAILED",
                    message = "CameraX RAW 擷取失敗: ${terminal.reason ?: "unknown"}")
                onError("RAW 擷取失敗：${terminal.reason ?: "unknown"}")
            }
        }
    }

    fun captureRawDng(
        onSuccess: (File) -> Unit,
        onError: (String) -> Unit,
        captureContext: CaptureContext? = null
    ) {
        val owner = lastLifecycleOwner
        val facing = currentLensFacing
        val preferredId = boundCameraFacts.boundCameraId
        // R11 A：凍結本張的 rebind epoch 與待套用控制；讀回只認這個 epoch。
        val captureEpoch = bindEpoch
        val controlRequest = dngControlState.currentRequest()

        executor.execute {
            // ── 0. R11 A：必須有實際 bound camera ID；不退回 facing 第一顆 ──
            val cameraId = preferredId?.takeIf { it.isNotBlank() }
            if (cameraId == null) {
                val msg = "RAW_CAMERA_ID_UNRESOLVED: 尚未取得實際綁定 camera ID（不默換鏡頭） / DEVICE_PENDING"
                Log.w(TAG, msg)
                mainHandler.post {
                    logState(CameraState.ERROR, errorCode = "RAW_CAMERA_ID_UNRESOLVED", message = msg)
                    onError(msg)
                }
                return@execute
            }

            // ── 1. 能力閘門（權威，純讀 characteristics，exact camera ID）──
            val caps = RawCaptureCapabilities.probe(context, cameraId)
            if (!caps.supportsRawSensor) {
                val msg = "RAW_SENSOR_UNSUPPORTED(camera=$cameraId): ${caps.diagnostic} / DEVICE_PENDING"
                Log.w(TAG, msg)
                mainHandler.post {
                    logState(CameraState.ERROR, errorCode = "RAW_CAPABILITY_UNSUPPORTED", message = msg)
                    onError(msg)
                }
                return@execute
            }

            // ── 2. 主執行緒 unbind CameraX，並等待完成（避免與 Camera2 搶相機）──
            val unbindLatch = java.util.concurrent.CountDownLatch(1)
            val rotationRef = java.util.concurrent.atomic.AtomicInteger(android.view.Surface.ROTATION_0)
            mainHandler.post {
                try {
                    // vc40: 拍下瞬間的裝置旋轉（主執行緒讀 View；unbind 前先取）。
                    rotationRef.set(previewView.display?.rotation ?: android.view.Surface.ROTATION_0)
                    cameraProvider?.unbindAll()
                } catch (e: Exception) {
                    Log.w(TAG, "RAW: unbindAll failed: ${e.message}")
                } finally {
                    unbindLatch.countDown()
                }
            }
            if (!unbindLatch.await(3, TimeUnit.SECONDS)) {
                Log.w(TAG, "RAW: unbindAll timed out; aborting to avoid camera conflict")
                mainHandler.post {
                    // 先讓 onError wrapper 釋放 capture slot，再還原預覽；
                    // 否則 pendingCaptures > 0 會讓 rebind 被守衛吞掉。
                    onError("RAW_UNBIND_TIMEOUT / DEVICE_PENDING")
                    if (owner != null && pendingCaptures == 0) bindPreviewAndCapture(owner)
                }
                return@execute
            }

            // ── 3. DNG 直接落在持久化目錄（不是 cacheDir）──
            val picturesRoot = context.getExternalFilesDir(Environment.DIRECTORY_PICTURES)
                ?: context.filesDir
            val outDir = CaptureAssetPolicy.persistentDir(picturesRoot)
            outDir.mkdirs()
            val outFile = File(
                outDir,
                CaptureQueuePolicy.fileName(
                    "frame_${java.util.UUID.randomUUID()}", System.currentTimeMillis(),
                    captureSequence.incrementAndGet(), "dng"
                )
            )

            // ── 4. 背景執行真正的 Camera2 + DngCreator 擷取（阻塞，最長 15s）──
            // R9.8-C3-03: 手動計畫。能力可能在探測後才變（換鏡頭），
            // 所以這裡重新讀一次而不是信任快取的 manualCapabilities。
            val request = manualCaptureRequest
            val plan = if (request.isEmpty) {
                null
            } else {
                // R11 A：一律以同一個 camera ID 重讀 live capabilities，
                // 不信任可能屬於舊鏡頭的 manualCapabilities 快取。
                val liveCaps = try {
                    val manager = context.getSystemService(Context.CAMERA_SERVICE)
                        as? android.hardware.camera2.CameraManager
                    if (manager != null) {
                        ManualCameraCapabilityReader.read(
                            cameraId, manager.getCameraCharacteristics(cameraId)
                        )
                    } else null
                } catch (_: Throwable) {
                    null
                }
                if (liveCaps == null) {
                    Log.w(TAG, "手動能力讀取失敗（camera=$cameraId）；手動要求將降級")
                }
                ManualCapturePlanner.plan(liveCaps, request).also { p ->
                    p.downgradeReason?.let { Log.w(TAG, "手動要求降級: $it") }
                }
            }

            val outcome = try {
                DngCaptureSession(context).capture(
                    outFile, facing, cameraId,
                    requestMaximumResolution = qualityDecision?.requiresMaxResolution == true,
                    maxResRawSize = qualityDecision?.maxResRawSize,
                    manualPlan = plan,
                    deviceRotation = rotationRef.get(),
                    controlRequest = controlRequest
                )
            } catch (e: Throwable) {
                DngCaptureOutcome.Failure("RAW_CAPTURE_EXCEPTION: ${e.message}")
            }

            val successOutcome = outcome as? DngCaptureOutcome.Success
            val manualNote = successOutcome?.manualControlNote ?: "manual=unknown"
            val perControl = successOutcome?.perControl

            // ── 5. 誠實驗證 + pipeline stage 診斷 ──
            //
            // R9.8-C3-05：判斷搬到 ManualCaptureResultPolicy，因為「0 byte 算不算
            // 成功」「probe 說不是 DNG 要不要丟掉」這些會影響使用者拿到什麼的
            // 規則原本混在 handler 與 log 之間，JVM 測試碰不到。
            var probeVerdict: ManualCaptureResultPolicy.RawProbeVerdict? = null
            if (outcome is DngCaptureOutcome.Success) {
                val probe = RawInputModule.probe(outcome.file)
                val stage = RawInputModule.describePipelineStage(probe)
                probeVerdict = when (probe) {
                    is RawInputModule.ProbeResult.ValidDng -> {
                        Log.i(
                            TAG,
                            "RAW DNG 通過邊界檢查: ${outcome.width}x${outcome.height} " +
                                "bitDepth=${probe.bitDepth} stage=$stage bytes=${outcome.bytes}"
                        )
                        ManualCaptureResultPolicy.RawProbeVerdict.VALID_DNG
                    }
                    is RawInputModule.ProbeResult.NotDng -> {
                        // DngCaptureSession 已保證 RAW_SENSOR 來源；此處僅記錄差異，
                        // 不因解析器對 DNG IFD 的裝置端差異而讓快門失效。
                        Log.w(TAG, "RAW DNG 邊界檢查未達 ValidDng: $probe / stage=$stage（仍交付 RAW_SENSOR 產物）")
                        ManualCaptureResultPolicy.RawProbeVerdict.NOT_DNG
                    }
                    is RawInputModule.ProbeResult.Unreadable -> {
                        Log.w(TAG, "RAW DNG 邊界檢查不可讀: $probe / stage=$stage（仍交付 RAW_SENSOR 產物）")
                        ManualCaptureResultPolicy.RawProbeVerdict.UNREADABLE
                    }
                }
            }

            val verdict = ManualCaptureResultPolicy.decide(
                ManualCaptureResultPolicy.Facts(
                    engineReportedSuccess = outcome is DngCaptureOutcome.Success,
                    fileExists = outFile.exists(),
                    fileLengthBytes = if (outFile.exists()) outFile.length() else 0L,
                    manualControlNote = manualNote,
                    engineFailureReason = (outcome as? DngCaptureOutcome.Failure)?.reason,
                    rawProbeVerdict = probeVerdict,
                    perControl = perControl
                )
            )

            // 只有策略說要刪才刪，且刪不掉要留下痕跡 —— 半成品留在相簿裡
            // 比一次可見的刪除失敗更難查。
            if (verdict.deleteOutput && !outFile.delete() && outFile.exists()) {
                Log.w(TAG, "RAW 半成品刪除失敗，殘留 ${outFile.absolutePath} (${outFile.length()} bytes)")
            }

            val deliverFile: File? = if (verdict.deliverFile) outFile else null
            val errorMessage: String? = verdict.errorMessage

            // ── 6. 一律還原預覽，然後回報結果（callback 在主執行緒）──
            mainHandler.post {
                // R11 A：先以「拍攝當時的 rebind epoch」處理控制回讀，再 rebind。
                // epoch 已變（切鏡/重綁）時直接丟棄舊回讀，不寫入新 session。
                if (captureEpoch != bindEpoch) {
                    Log.i(
                        TAG,
                        "DNG 控制回讀丟棄：rebind epoch 已變 " +
                            "(capture=$captureEpoch, active=$bindEpoch)"
                    )
                } else if (successOutcome != null) {
                    val observed = RawDngControlPolicy.Observed(
                        zoomRatio = successOutcome.observedZoomRatio,
                        cropRect = successOutcome.observedCropRect,
                        evIndex = successOutcome.observedEvIndex,
                        aeMode = successOutcome.observedAeMode
                    )
                    when (val rb = dngControlState.applyReadback(captureEpoch, observed, plan)) {
                        is RawDngControlState.ReadbackOutcome.Stale -> {
                            Log.i(
                                TAG,
                                "DNG 控制回讀丟棄：rebind epoch 已變 " +
                                    "(capture=$captureEpoch, active=$bindEpoch)"
                            )
                        }
                        is RawDngControlState.ReadbackOutcome.NothingRequested -> Unit
                        is RawDngControlState.ReadbackOutcome.Evaluated -> {
                            rb.zoomConfirmed?.let {
                                confirmedZoomRatio = it
                                requestedZoomRatio = it
                                zoomRequestFailed = false
                            }
                            rb.evConfirmedIndex?.let {
                                evIndex = it
                                requestedEvIndex = it
                                evRequestFailed = false
                            }
                            if (rb.failureReason != null) {
                                controlNote = "RAW/DNG 控制回讀失敗：${rb.failureReason}"
                                logState(currentState, errorCode = "RAW_CONTROL_READBACK_FAILED", message = controlNote)
                            } else if (rb.note.isNotBlank()) {
                                controlNote = "RAW/DNG 控制已回讀：${rb.note}"
                            }
                        }
                    }
                } else if (errorMessage != null) {
                    // 擷取失敗（含 timeout/rejected）時，待驗控制不得冒充已套用。
                    if (dngControlState.applyCaptureFailure(captureEpoch, errorMessage)) {
                        if (dngControlState.zoomStatus == com.spektrashoot.app.ui.state.ControlStatus.FAILED) {
                            zoomRequestFailed = true
                            requestedZoomRatio = confirmedZoomRatio
                        }
                        if (dngControlState.evStatus == com.spektrashoot.app.ui.state.ControlStatus.FAILED) {
                            evRequestFailed = true
                            requestedEvIndex = evIndex
                        }
                    }
                }
                // R9.8-C3-04：把 CaptureResult 的實測結論回報給 UI。
                // 沒有手動要求時不呼叫，避免把自動模式的結果誤報成手動確認。
                if (plan != null) {
                    val ctx = captureContext ?: latestCaptureContext
                    if (ctx != null) {
                        onManualCaptureReport?.invoke(
                            ManualCaptureReport(ctx, verdict.manualOutcome)
                        )
                    }
                    @Suppress("DEPRECATION")
                    onManualCaptureResult?.invoke(verdict.manualOutcome)
                }
                if (deliverFile != null) {
                    val maxResNote =
                        if (qualityDecision?.requiresMaxResolution == true)
                            ", SENSOR_PIXEL_MODE=MAXIMUM_RESOLUTION(verified)" else ""
                    logState(
                        CameraState.CAPTURE_SUCCEEDED,
                        cameraId = cameraId,
                        message = "RAW_SENSOR → DNG 成功: ${deliverFile.name} (${deliverFile.length()} bytes, " +
                            "control=${successOutcome?.controlNote ?: "controls=auto"}, " +
                            "線性 RAW ISP 為 DEVICE_PENDING$maxResNote)"
                    )
                    onSuccess(deliverFile)
                } else {
                    logState(CameraState.ERROR, errorCode = "RAW_CAPTURE_FAILED", message = errorMessage)
                    onError(errorMessage ?: "RAW_CAPTURE_FAILED / DEVICE_PENDING")
                }
                // 上面的 onSuccess/onError wrapper 會 releaseCaptureSlot()；
                // 必須在 slot 歸零後才還原預覽，否則 P0 的「拍攝中不重綁」守衛
                // 會把 RAW 拍後的必要 rebind 直接吞掉，留下黑畫面和卡住的快門。
                if (owner != null && pendingCaptures == 0) {
                    try {
                        bindPreviewAndCapture(owner)
                    } catch (e: Exception) {
                        Log.w(TAG, "RAW: preview rebind failed: ${e.message}")
                    }
                }
            }
        }
    }

    fun clearMeteringOnStop() {
        streaming = false
        meterRevision++
        holdingMeter = false
        cancelPendingControlRequests()
        focusStatus = CameraControlPolicy.FocusStatus.IDLE
        aeLocked = null
        daylight = null
        activePhysicalId = null
        controlNote = ""
        onStateChanged?.invoke(currentState)
    }

    /**
     * C2：取消在途控制回呼。epoch/serial 一改，舊 future 的 listener 就被
     * [Camera2ControlPolicy.acceptCallback] 擋掉，不能把舊結果寫進新狀態。
     */
    private fun cancelPendingControlRequests() {
        zoomSerial++
        evSerial++
        torchSerial++
        controlSerial++
        manualExposureSerial++
        zoomRequestFailed = false
        evRequestFailed = false
        if (!Camera2ControlPolicy.zoomMatches(requestedZoomRatio, confirmedZoomRatio)) {
            requestedZoomRatio = confirmedZoomRatio
        }
        if (requestedEvIndex != evIndex) {
            requestedEvIndex = evIndex
        }
        if (torchRequestPending || requestedTorchOn != confirmedTorchOn) {
            torchRequestPending = false
            requestedTorchOn = confirmedTorchOn
            torchFailed = false
            torchFailureReason = null
            syncTorchReadback()
        }
    }

    /**
     * 建立 PREVIEW-only GPU 底片效果。回傳 null 代表改用既有 CPU 路徑
     * （沒有 FAST 底片、GL 失敗過、或建立失敗）；不宣稱 GPU 即時效果。
     */
    /**
     * P0 #107：GPU effect 首幀看門狗。若 bind 了 WITH_GPU 但時限內 gpuPreviewStatus
     * 還沒變 ACTIVE（沒有任何一次成功 eglSwapBuffers），視為靜默失敗：標示原因、
     * 關掉 effect、退到 WITH_ANALYSIS 並重綁 —— 原生預覽/分析幀繼續可見。
     */
    /**
     * P0 #107 r6：串流升層（NATIVE_ONLY → WITH_ANALYSIS → WITH_GPU）只在真的可以綁
     * （pendingCaptures == 0）時才前進 previewStage；posted 的重綁執行時若剛好有
     * 快門在途，記下 pendingStageEscalation，由 releaseCaptureSlot() 在 slot
     * 釋放後只補綁一次——不會停在「層已前進但沒有真的綁」。
     */
    private fun requestStageEscalation(epoch: Long, next: PreviewStagePolicy.Stage, owner: LifecycleOwner) {
        mainHandler.post {
            if (epoch != bindEpoch || boundOwner !== owner) return@post
            if (PreviewStagePolicy.next(previewStage) != next) return@post
            val bindNow = stageEscalation.request(previewStage, pendingCaptures)
            if (bindNow != null) {
                bindPreviewAndCapture(owner, requestedStage = bindNow)
            }
        }
    }

    /** P0 #107 r6：釋放 capture slot 後補做被延後的升層重綁（只做一次）。 */
    private fun tryApplyPendingStageEscalation() {
        val owner = boundOwner ?: return
        val next = stageEscalation.onSlotReleased(previewStage, pendingCaptures) ?: return
        bindPreviewAndCapture(owner, requestedStage = next)
    }

    private fun scheduleGpuFirstFrameWatchdog(epoch: Long, effect: FilmPreviewEffect) {
        gpuWatchdog.arm(epoch) { expiredEpoch -> handleGpuFirstFrameTimeout(expiredEpoch, effect) }
    }

    private fun emitGpuStatus(
        status: GpuPreviewStatus,
        epoch: Long = bindEpoch,
        generation: Long = gpuEffectGeneration
    ) {
        fun apply() {
            if (generation != gpuEffectGeneration) return
            if (epoch != bindEpoch) return
            if (gpuPreviewStatus == status) return
            gpuPreviewStatus = status
            onGpuPreviewStatus?.invoke(status)
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            apply()
        } else {
            mainHandler.post { apply() }
        }
    }

    private fun handleGpuFirstFrameTimeout(epoch: Long, effect: FilmPreviewEffect) {
        val action = PreviewStagePolicy.watchdogAction(
            active = gpuPreviewStatus == GpuPreviewStatus.ACTIVE,
            sameEffect = gpuPreviewEffect === effect,
            sameEpoch = epoch == bindEpoch,
            pendingCaptures = pendingCaptures
        )
        if (action == PreviewStagePolicy.WatchdogAction.IGNORE) return
        gpuPreviewFailed = true
        gpuEscalationFailed = true
        previewStage = PreviewStagePolicy.afterGpuTimeout()
        previewDegradedReason = PreviewStagePolicy.REASON_GPU_FIRST_FRAME_TIMEOUT
        emitGpuStatus(GpuPreviewStatus.FAILED)
        gpuPreviewEffect?.close()
        gpuPreviewEffect = null
        val owner = boundOwner
        if (action == PreviewStagePolicy.WatchdogAction.DEFER_REBIND) {
            // 快門仍在途：關 effect 後不可停在這裡——登記 deferred rebind，
            // 由 releaseCaptureSlot() 在最後一個 capture 收尾時補重綁。
            if (owner != null) gpuPendingRebindOwner = owner
        } else if (owner != null) {
            bindPreviewAndCapture(owner)
        }
    }

    private fun createGpuPreviewEffect(
        lifecycleOwner: LifecycleOwner,
        stage: PreviewStagePolicy.Stage = previewStage
    ): FilmPreviewEffect? {
        // vc47 P0 (owner 8190437089): bump the generation on every attempt so any
        // queued ACTIVE/UNAVAILABLE/ERROR callback from a previous bind/session is
        // rejected on the main thread and cannot overwrite or close the new effect.
        val effectToken = ++gpuEffectGeneration
        // P0 #107：只有升到 WITH_GPU 這一層才掛 effect；之前只走原生預覽（＋分析幀）。
        if (!PreviewStagePolicy.includesGpu(stage)) {
            return null
        }
        if (gpuPreviewFailed || !GpuPreviewPolicy.shouldAttach(gpuPreviewStatus)) {
            if (gpuPreviewStatus != GpuPreviewStatus.UNAVAILABLE) emitGpuStatus(GpuPreviewStatus.IDLE)
            return null
        }
        val preset = gpuPreviewPreset
        val ownerRef = lifecycleOwner
        val effectEpoch = bindEpoch
        val effect = FilmPreviewEffect.create(object : FilmPreviewEffect.Listener {
            override fun onGpuPreviewActive() {
                mainHandler.post {
                    if (effectToken != gpuEffectGeneration) return@post
                    if (bindEpoch == effectEpoch && firstAppliedFrameSource != "gpu") {
                        firstAppliedFrameEpoch = effectEpoch
                        firstAppliedFrameSource = "gpu"
                        Log.i(TAG, "首幀套用: source=gpu epoch=$effectEpoch stage=$previewStage")
                    }
                    if (gpuPreviewStatus != GpuPreviewStatus.ACTIVE) {
                        emitGpuStatus(GpuPreviewStatus.ACTIVE)
                    }
                    if (!frameReceivedEmitted) {
                        frameReceivedEmitted = true
                        logState(CameraState.FRAME_RECEIVED, message = "首幀影格已接收（GPU 首幀證據）")
                    }
                }
            }

            override fun onGpuPreviewUnavailable(reason: String) {
                mainHandler.post {
                    if (effectToken != gpuEffectGeneration) return@post
                    if (gpuPreviewStatus != GpuPreviewStatus.FAILED) {
                        gpuPreviewFailed = true
                        previewDegradedReason = GpuPreviewPolicy.REASON_GL_UNAVAILABLE
                        emitGpuStatus(GpuPreviewStatus.FAILED)
                        gpuPreviewEffect?.close()
                        gpuPreviewEffect = null
                        if (boundOwner !== ownerRef) return@post
                        if (pendingCaptures > 0) {
                            gpuPendingRebindOwner = ownerRef
                        } else {
                            bindPreviewAndCapture(ownerRef)
                        }
                    }
                }
            }

            override fun onGpuPreviewError(reason: String) {
                mainHandler.post {
                    if (effectToken != gpuEffectGeneration) return@post
                    if (gpuPreviewStatus == GpuPreviewStatus.FAILED) return@post
                    gpuPreviewFailed = true
                    previewDegradedReason = GpuPreviewPolicy.REASON_PROCESSOR_FAILED
                    emitGpuStatus(GpuPreviewStatus.FAILED)
                    gpuPreviewEffect?.close()
                    gpuPreviewEffect = null
                    // 以同一 owner 重新綁定（不再帶 effect）→ CPU 即時預覽路徑。
                    // vc47: 若快門仍在途（pendingCaptures>0），延後到 slot 釋放後
                    // 再重綁，避免打斷正在寫入的 RAW/JPEG。
                    if (boundOwner !== ownerRef) return@post
                    if (pendingCaptures > 0) {
                        gpuPendingRebindOwner = ownerRef
                    } else {
                        bindPreviewAndCapture(ownerRef)
                    }
                }
            }
        })
        if (effect != null) {
            effect.setFilm(preset, gpuPreviewStrength)
            // Geometry is pushed by commitPreviewCropIfPossible() after bind so
            // appliedPreviewCrop always matches the authoritative post-bind
            // image rotation and bindEpoch.
        } else {
            gpuPreviewFailed = true
            emitGpuStatus(GpuPreviewStatus.FAILED)
        }
        return effect
    }

    fun release() {
        bindEpoch++
        stopLivePreview()
        gpuEffectGeneration++
        gpuPendingRebindOwner = null
        gpuPreviewEffect?.close()
        gpuPreviewEffect = null
        emitGpuStatus(GpuPreviewStatus.IDLE)
        try {
            cameraProvider?.unbindAll()
            camera = null
            preview = null
            imageCapture = null
            boundOwner = null
            executor.shutdown()
        } catch (_: Exception) {}
    }
}

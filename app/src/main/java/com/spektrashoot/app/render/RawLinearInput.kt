package com.spektrashoot.app.render

import android.graphics.Bitmap
import java.io.File
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest

/**
 * B1-RAW-LINEAR: 真 RAW 線性輸入。
 *
 * 原始素材由 LibRaw（0.22.3）在 native 層解碼：Bayer 圖案、黑位/白位、尺寸、溢位、
 * 方向、色域（ProPhoto RGB linear，無 CCTF）與轉換標記皆在此類中表達。
 * 上層僅持引用（native handle 或 direct buffer 的句柄），像素不進 JVM heap、
 * 不經過 BitmapFactory 8-bit 路徑，避免 50MP float RGB 約 600MB 與 raw/float
 * 同時達到峰值。
 *
 * 生命週期（#43 8179431539 acceptance）：[loadNative] 在 try/finally 內完成 handle 取得、
 * direct buffer 配置、native 拷貝與 SHA-256；native handle 是一次性消耗，拷貝完成
 * （或任何失敗）都立刻 libraw_close 釋放 image，回傳的 RawLinearInput 只擁有 caller
 * 的 direct ByteBuffer（nativeHandle = 0，不再有長命的 LibRaw 快取）。
 * 僅供現有同一 native session ingress overload 使用，保留 JNI ownership guard 與
 * 單隊列，不開立第二個相機或渲染管線。
 *
 * @param nativeHandle 保留欄位（舊版長命 LibRaw 句柄）；loadNative 現在回傳 0，
 *   native image 已在拷貝後釋放。
 * @param height 像素高（vc40 起為套用 DNG Orientation flip 後的正立高度）
 * @param stride 每行 byte 位移（LibRaw imgdata.sizes.raw_pitch）
 * @param white 白位（LibRaw colour.maximum / whitelevel）
 * @param black 黑位（LibRaw colour.black / cblack）
 * @param cfa Bayer CFA 模式（LibRaw imgdata.idata.filters）
 * @param orientation 已套用到 [directByteBuffer] 的 LibRaw flip code（0=不轉、3=180°、
 *   5=90°CCW、6=90°CW；含鏡像時 1/2/4/7），不是 EXIF 1..8。vc40：DNG Orientation
 *   在 native ingress 拷貝時以單一 transform 套用一次（nativeCopyLinearRgb），
 *   width/height 已是正立幾何（flip&4 交換），原 DNG 不改；上層不得再旋轉。
 * @param demosaicQuality 實際傳給 LibRaw 的 user_qual（Bayer 3=AHD；fuji 2=PPG）。
 * @param wbSource LibRaw 白平衡來源："as_shot" 或 "fallback_daylight"（真 fallback 記錄）。
 * @param whitePoint 輸出白點（LibRaw output_color=4 的 ProPhoto primaries 已為 D65 適應，
 *   見 [RawColorConvert.LIBRAW_PROPHOTO_FROM_SRGB]，故為 "D65"）。
 * @param cameraProfileSource 相機色彩設定來源（由 [cameraProfileSourceOf] 從 wbSource 推導：
 *   "LIBRAW_AS_SHOT_WB" / "LIBRAW_FALLBACK_DAYLIGHT_WB" / "UNKNOWN"）。
 * @param calibrationStatus 每顆鏡頭實測校正狀態；目前無設備量測校正，固定
 *   "UNSUPPORTED_UNKNOWN"（不冒充已校正）。
 * @param sourceFile 原始 DNG 檔（不變更，不覆寫）
 * @param sourceSha256 原始 DNG 的 SHA-256（與 emit_release_manifest 驗證鏈共用）
 * @param colorSpace 色域名稱（預設 "ProPhoto-RGB-linear"）
 * @param transferTag 轉換標記（預設 "linear"，即無 CCTF）
 * @param nativeHandle native 層 LibRaw 句柄（0 表示尚未綁定）
 * @param directByteBuffer native direct buffer（packed linear float RGB，已正立，
 *   width*height*3*4 bytes）
 */
/** R11 B-2：RAW FAST 匯出像素轉換結果；status/reason 明示 FULL/DEGRADED/REJECTED。 */
data class RawFastPixels(
    val width: Int,
    val height: Int,
    val sourceWidth: Int,
    val sourceHeight: Int,
    val downsampled: Boolean,
    val reason: String?,
    val status: ExportSizeStatus,
    val pixels: IntArray?
)
data class RawLinearInput(
    val width: Int,
    val height: Int,
    val stride: Int = 0,
    val white: Int = 0,
    val black: Int = 0,
    val cfa: Int = 0,
    val orientation: Int = 1,
    val demosaicQuality: Int = -1,
    val wbSource: String = "unknown",
    val whitePoint: String = "D65",
    val cameraProfileSource: String = CAMERA_PROFILE_UNKNOWN,
    val calibrationStatus: String = CALIBRATION_UNSUPPORTED_UNKNOWN,
    val sourceFile: File,
    val sourceSha256: String,
    val colorSpace: String = "ProPhoto-RGB-linear",
    val transferTag: String = "linear",
    val nativeHandle: Long = 0,
    val directByteBuffer: ByteBuffer? = null,
    /** 這個 buffer 在 process-wide 預算 ledger 中保留的位元組（sustained packed）。 */
    val reservedBytes: Long = 0L,
    /** M01：持有這份 RAW 的 process-wide 預算租約（null = 舊版手動建構的測試實例）。 */
    val lease: ReservationLease? = null
) {
    /** 像素總數。 */
    val pixelCount: Long = width.toLong() * height.toLong()

    /** 預估 float RGB buffer 大小（R+G+B，各 4 bytes）。 */
    val estimatedFloatRgbBytes: Long = pixelCount * 3L * 4L

    /** 是否為有效的 RAW Linear 幾何來源（尺寸 >0、有來源檔、SHA 非空）。 */
    fun isValid(): Boolean =
        width > 0 && height > 0 && sourceFile.exists() && sourceSha256.isNotEmpty()

    /** B1: native 已備妥 packed linear float RGB buffer（w*h*3*4 bytes）。 */
    fun hasPixelBuffer(): Boolean =
        directByteBuffer != null &&
            directByteBuffer.capacity().toLong() >= estimatedFloatRgbBytes

    /**
     * FAST（非光譜）退路用：把已解出的線性 float RGB 轉成 sRGB 編碼的 8-bit Bitmap。
     * 這不是 BitmapFactory 解 RAW 的路徑；只有 FAST 引擎需要 Bitmap 時才建立。
     * 色域：ProPhoto linear → XYZ(D50) → Bradford D65 → linear sRGB → sRGB OETF
     * （見 [RawColorConvert]）；不再把 ProPhoto 數值直接套 sRGB OETF。
     *
     * @param maxLongEdge >0 時以最近鄰取樣降到該長邊上限（preview 與 FAST 退路匯出都用有界上限；
     *   避免記憶體准入拒絕後又配置全尺寸 IntArray/Bitmap）
     */
    fun toFastFallbackBitmap(maxLongEdge: Int = 0): Bitmap? {
        return try {
            val step = if (maxLongEdge > 0) {
                val longEdge = maxOf(width, height)
                if (longEdge <= maxLongEdge) 1 else (longEdge + maxLongEdge - 1) / maxLongEdge
            } else 1
            val outW = (width + step - 1) / step
            val outH = (height + step - 1) / step
            val pixels = convertFastArgb(outW, outH, step) ?: return null
            Bitmap.createBitmap(pixels, outW, outH, Bitmap.Config.ARGB_8888)
        } catch (_: Throwable) {
            null
        }
    }

    /** R11 B-2：FAST 匯出用 RAW 像素轉換結果（實際尺寸、是否降級與原因）。 */
    fun planFastExport(
        maxPixels: Long,
        heapSample: Int = 1,
        fitsStorageBuffer: ((Int, Int) -> Boolean)? = null
    ): ExportSizePlan = ExportSizePolicy.plan(
        width = width,
        height = height,
        maxPixels = maxPixels,
        absoluteMaxPixels = ExportSizePolicy.ABSOLUTE_EXPORT_MAX_PIXELS,
        heapSample = heapSample,
        fitsStorageBuffer = fitsStorageBuffer
    )

    /**
     * R11 B-2：依匯出尺寸計畫把 linear RAW 轉為 sRGB ARGB 像素。
     * 不配置全尺寸 bitmap；計畫被拒絕或轉換失敗時 pixels=null 且狀態/原因明示。
     * 成功時回傳實際輸出寬高、是否降採樣與原因，不以預覽上限冒充 FULL。
     */
    fun toFastFallbackPixelsForExport(plan: ExportSizePlan): RawFastPixels {
        if (plan.status == ExportSizeStatus.REJECTED) {
            return RawFastPixels(
                width = 0, height = 0, sourceWidth = width, sourceHeight = height,
                downsampled = false, reason = plan.reason, status = plan.status, pixels = null
            )
        }
        val outW = plan.outputWidth
        val outH = plan.outputHeight
        if (outW <= 0 || outH <= 0 || plan.sampleFactor <= 0) {
            return RawFastPixels(
                0, 0, width, height, false, "INVALID_EXPORT_PLAN", ExportSizeStatus.REJECTED, null
            )
        }
        val pixels = convertFastArgb(outW, outH, plan.sampleFactor)
        if (pixels == null) {
            val reason = when {
                directByteBuffer == null -> "RAW_PIXEL_BUFFER_UNAVAILABLE"
                directByteBuffer.capacity().toLong() < estimatedFloatRgbBytes -> "RAW_PIXEL_BUFFER_TOO_SMALL"
                width <= 0 || height <= 0 -> "RAW_INVALID_DIMENSIONS"
                else -> "RAW_CONVERT_FAILED"
            }
            return RawFastPixels(
                0, 0, width, height, plan.downsampled, reason, ExportSizeStatus.REJECTED, null
            )
        }
        return RawFastPixels(
            width = outW,
            height = outH,
            sourceWidth = width,
            sourceHeight = height,
            downsampled = plan.downsampled,
            reason = plan.reason,
            status = plan.status,
            pixels = pixels
        )
    }

    private fun convertFastArgb(outW: Int, outH: Int, step: Int): IntArray? {
        val buf = directByteBuffer ?: return null
        if (width <= 0 || height <= 0) return null
        if (outW <= 0 || outH <= 0 || step <= 0) return null
        if (buf.capacity().toLong() < estimatedFloatRgbBytes) return null
        val total = outW.toLong() * outH.toLong()
        if (total <= 0L || total > Int.MAX_VALUE.toLong()) return null
        return try {
            val floats = buf.duplicate().order(ByteOrder.nativeOrder()).asFloatBuffer()
            val pixels = IntArray(total.toInt())
            for (oy in 0 until outH) {
                val sy = minOf(oy * step, height - 1)
                for (ox in 0 until outW) {
                    val sx = minOf(ox * step, width - 1)
                    val si = (sy * width + sx) * 3
                    pixels[oy * outW + ox] = RawColorConvert.proPhotoLinearToSrgb8(
                        floats.get(si), floats.get(si + 1), floats.get(si + 2)
                    )
                }
            }
            pixels
        } catch (_: Throwable) {
            null
        }
    }

    companion object {
        /** 計算檔案 SHA-256（十六進位，串流讀取避免整檔進 heap）。 */
        fun sha256(file: File): String {
            val digest = MessageDigest.getInstance("SHA-256")
            FileInputStream(file).use { input ->
                val chunk = ByteArray(64 * 1024)
                while (true) {
                    val n = input.read(chunk)
                    if (n <= 0) break
                    digest.update(chunk, 0, n)
                }
            }
            return digest.digest().joinToString("") { "%02x".format(it) }
        }

        /** 無實測相機/鏡頭色彩校正；輸出誠實標記。 */
        const val CALIBRATION_UNSUPPORTED_UNKNOWN = "UNSUPPORTED_UNKNOWN"
        const val CAMERA_PROFILE_AS_SHOT = "LIBRAW_AS_SHOT_WB"
        const val CAMERA_PROFILE_FALLBACK = "LIBRAW_FALLBACK_DAYLIGHT_WB"
        const val CAMERA_PROFILE_UNKNOWN = "UNKNOWN"

        /** 由 LibRaw WB 來源推導相機色彩設定來源（不新增任何未量測的校正）。 */
        fun cameraProfileSourceOf(wbSource: String): String = when (wbSource) {
            "as_shot" -> CAMERA_PROFILE_AS_SHOT
            "fallback_daylight" -> CAMERA_PROFILE_FALLBACK
            else -> CAMERA_PROFILE_UNKNOWN
        }

        /** CFA 模式名稱（偵錯用，不影響渲染）。 */
        fun cfaName(cfa: Int): String = when (cfa) {
            0 -> "RGGB"
            1 -> "GRBG"
            2 -> "GBRG"
            3 -> "BGGR"
            else -> "UNKNOWN($cfa)"
        }


        /** B1-RAW-LINEAR: native LibRaw ingress（見 spektrashot_raw_ingress.cpp）。 */
        @JvmStatic
        external fun nativeLoadRawLinear(
            path: String,
            outWidth: IntArray,
            outHeight: IntArray,
            outStride: IntArray,
            outBlack: IntArray,
            outWhite: IntArray,
            outCfa: IntArray,
            outOrientation: IntArray,
            outQual: IntArray,
            outColorSpace: Array<String?>,
            outTransferTag: Array<String?>,
            outWbSource: Array<String?>
        ): Long

        /** 將 native 已解出的 linear RGB 複製到 direct ByteBuffer（w*h*3 floats）。 */
        @JvmStatic
        external fun nativeCopyLinearRgb(handle: Long, directBuffer: ByteBuffer): Int

        @JvmStatic
        external fun nativeReleaseRawLinear(handle: Long)

        /**
         * 載入 RAW 並回填欄位；失敗回傳 null。由 RenderCoordinator 呼叫。
         *
         * M01（#43 8217600072）順序：
         * 1. 唯讀 probe 幾何（[RawAdmissionPolicy.readGeometry]，不配置像素）。
         * 2. 在呼叫昂貴 native decode **之前**，以 process-wide ledger 取得 [ReservationLease]
         *    （保留 ingress peak：native image 8 B/px + retained packed 12 B/px）。
         *    無法保留 → 立即回 null，不啟動 decode。
         * 3. probe 幾何必須與 lease 尺寸、native 實際輸出尺寸三者一致；不一致即停止。
         * 4. native 拷貝完成後以 [ReservationLease.resize] 原子縮為 sustained（12 B/px）；
         *    不會有「先釋放 peak、再重搶 sustained」被其他操作插隊的窗口。
         * 5. 任何失敗／取消／例外都在 finally 關閉 lease（rollback），native handle 也在此釋放。
         *
         * 所有權：native handle 只在這個函式內短暫存在；`nativeCopyLinearRgb` 一次性消耗
         * handle（成功或失敗都關閉 LibRaw），所以 `handle` 在成功 copy 後歸零。
         * 傳入的 [preReservedLease] 在成功時由回傳的 [RawLinearInput.lease] 接手，
         * 失敗時由本函式關閉（單一擁有權轉移，呼叫端不得再 close）。
         */
        fun loadNative(
            sourceFile: File,
            preReservedLease: ReservationLease? = null,
            expectedGeometry: RawAdmissionPolicy.Size? = null
        ): RawLinearInput? {
            val width = IntArray(1); val height = IntArray(1); val stride = IntArray(1)
            val black = IntArray(1); val white = IntArray(1); val cfa = IntArray(1)
            val orientation = IntArray(1)
            val qual = IntArray(1)
            val colorSpace = arrayOfNulls<String>(1)
            val transferTag = arrayOfNulls<String>(1)
            val wbSource = arrayOfNulls<String>(1)
            var handle = 0L
            var lease: ReservationLease? = preReservedLease
            var handedOff = false
            try {
                if (Thread.currentThread().isInterrupted) return null
                val geom = expectedGeometry ?: RawAdmissionPolicy.readGeometry(sourceFile) ?: return null
                val activeLease: ReservationLease
                if (lease == null) {
                    val plan = RawAdmissionPolicy.allocationPlan(
                        width = geom.width,
                        height = geom.height,
                        stage = "raw_ingress"
                    ) ?: return null
                    val created = MemoryBudgetController.reserve(
                        plan = plan,
                        owner = "raw_ingress",
                        generation = MemoryBudgetController.nextGeneration("raw_ingress"),
                        ceilingBytes = MemoryBudgetController.effectiveCeilingBytes()
                    ) ?: return null
                    lease = created
                    activeLease = created
                } else {
                    activeLease = lease
                }
                if (activeLease.width != geom.width || activeLease.height != geom.height) return null
                if (Thread.currentThread().isInterrupted) return null
                handle = nativeLoadRawLinear(
                    sourceFile.absolutePath, width, height, stride,
                    black, white, cfa, orientation, qual, colorSpace, transferTag, wbSource
                )
                if (handle == 0L) return null
                val w = width[0]
                val h = height[0]
                if (w <= 0 || h <= 0) return null
                // M01：probe 幾何必須與 native 實際輸出、lease 尺寸一致，否則停止。
                if (w != geom.width || h != geom.height || w != activeLease.width || h != activeLease.height) return null
                val pixelBytes = w.toLong() * h.toLong() * 3L * 4L
                if (pixelBytes <= 0L || pixelBytes > Int.MAX_VALUE.toLong()) return null
                val sustained = RawAdmissionPolicy.estimateSustainedPackedBytes(w, h)
                if (sustained <= 0L || sustained == Long.MAX_VALUE) return null
                val direct = ByteBuffer.allocateDirect(pixelBytes.toInt()).order(ByteOrder.nativeOrder())
                val copied = nativeCopyLinearRgb(handle, direct)
                // copy 是一次性消耗：無論成敗，LibRaw image 已在 native 端釋放。
                handle = 0L
                if (copied != w * h) return null
                if (Thread.currentThread().isInterrupted) return null
                // 原子 peak → sustained：單一 ledger 差值，失敗即 rollback lease。
                if (!activeLease.resize(sustained)) return null
                direct.rewind()
                val sha = sha256(sourceFile)
                handedOff = true
                return RawLinearInput(
                    width = w, height = h, stride = stride[0],
                    white = white[0], black = black[0], cfa = cfa[0],
                    orientation = orientation[0],
                    demosaicQuality = qual[0],
                    wbSource = wbSource[0] ?: "unknown",
                    whitePoint = "D65",
                    cameraProfileSource = cameraProfileSourceOf(wbSource[0] ?: "unknown"),
                    calibrationStatus = CALIBRATION_UNSUPPORTED_UNKNOWN,
                    sourceFile = sourceFile,
                    sourceSha256 = sha,
                    colorSpace = colorSpace[0] ?: "ProPhoto-RGB-linear",
                    transferTag = transferTag[0] ?: "linear",
                    nativeHandle = 0,
                    directByteBuffer = direct,
                    reservedBytes = activeLease.reservedBytes,
                    lease = activeLease
                )
            } catch (_: Throwable) {
                return null
            } finally {
                if (!handedOff) lease?.close()
                if (handle != 0L) release(handle)
            }
        }

        /** 釋放 native handle（idempotent；已消耗/重複呼叫皆為 no-op）。 */
        fun release(handle: Long) {
            if (handle != 0L) nativeReleaseRawLinear(handle)
        }

        /** 釋放 raw 擁有的 native handle 與 process-wide 預算租約（close 為 idempotent）。 */
        fun releaseAll(input: RawLinearInput?) {
            if (input == null) return
            release(input.nativeHandle)
            val lease = input.lease
            if (lease != null) {
                lease.close()
            } else if (input.reservedBytes > 0L) {
                // 相容舊版（或手動建構）沒有 lease 的實例。
                RawAdmissionPolicy.RawReservation.release(input.reservedBytes)
            }
        }

        init {
            try {
                System.loadLibrary("spektrafilm_engine")
            } catch (_: UnsatisfiedLinkError) {
                // Unit-test / host environment without native lib: nativeLoadRawLinear
                // returns 0 and callers report native RAW unavailable honestly.
            }
        }
    }
}

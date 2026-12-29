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
 * 生命週期：由 [RenderCoordinator] / [SpectralEngine] 於 cancellation/error/close 時釋放。
 * 僅供現有同一 native session ingress overload 使用，保留 JNI ownership guard 與
 * 單隊列，不開立第二個相機或渲染管線。
 *
 * @param width 像素寬（LibRaw demosaic 後 iwidth）
 * @param height 像素高（LibRaw demosaic 後 iheight）
 * @param stride 每行 byte 位移（LibRaw imgdata.sizes.raw_pitch）
 * @param white 白位（LibRaw colour.maximum / whitelevel）
 * @param black 黑位（LibRaw colour.black / cblack）
 * @param cfa Bayer CFA 模式（LibRaw imgdata.idata.filters）
 * @param orientation EXIF/DNG 方向（1..8），上層不自行旋轉，由 ingress 轉交 native
 * @param sourceFile 原始 DNG 檔（不變更，不覆寫）
 * @param sourceSha256 原始 DNG 的 SHA-256（與 emit_release_manifest 驗證鏈共用）
 * @param colorSpace 色域名稱（預設 "ProPhoto-RGB-linear"）
 * @param transferTag 轉換標記（預設 "linear"，即無 CCTF）
 * @param nativeHandle native 層 LibRaw 句柄（0 表示尚未綁定）
 * @param directByteBuffer native direct buffer（packed linear float RGB，w*h*3*4 bytes）
 */
data class RawLinearInput(
    val width: Int,
    val height: Int,
    val stride: Int = 0,
    val white: Int = 0,
    val black: Int = 0,
    val cfa: Int = 0,
    val orientation: Int = 1,
    val sourceFile: File,
    val sourceSha256: String,
    val colorSpace: String = "ProPhoto-RGB-linear",
    val transferTag: String = "linear",
    val nativeHandle: Long = 0,
    val directByteBuffer: ByteBuffer? = null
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
     * 色域以 ProPhoto 線性數值直接套 sRGB OETF（FAST 本身為近似管線）。
     */
    fun toFastFallbackBitmap(maxLongEdge: Int = 0): Bitmap? {
        val buf = directByteBuffer ?: return null
        if (width <= 0 || height <= 0) return null
        if (buf.capacity().toLong() < estimatedFloatRgbBytes) return null
        return try {
            val step = if (maxLongEdge > 0) {
                val longEdge = maxOf(width, height)
                if (longEdge <= maxLongEdge) 1 else (longEdge + maxLongEdge - 1) / maxLongEdge
            } else 1
            val outW = (width + step - 1) / step
            val outH = (height + step - 1) / step
            val floats = buf.duplicate().order(ByteOrder.nativeOrder()).asFloatBuffer()
            val pixels = IntArray(outW * outH)
            for (oy in 0 until outH) {
                val sy = minOf(oy * step, height - 1)
                for (ox in 0 until outW) {
                    val sx = minOf(ox * step, width - 1)
                    val si = (sy * width + sx) * 3
                    val r = linearToSrgb8(floats.get(si))
                    val g = linearToSrgb8(floats.get(si + 1))
                    val b = linearToSrgb8(floats.get(si + 2))
                    pixels[oy * outW + ox] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                }
            }
            Bitmap.createBitmap(pixels, outW, outH, Bitmap.Config.ARGB_8888)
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

        /** CFA 模式名稱（偵錯用，不影響渲染）。 */
        fun cfaName(cfa: Int): String = when (cfa) {
            0 -> "RGGB"
            1 -> "GRBG"
            2 -> "GBRG"
            3 -> "BGGR"
            else -> "UNKNOWN($cfa)"
        }

        private fun linearToSrgb8(v: Float): Int {
            val c = v.coerceIn(0f, 1f)
            val s = if (c <= 0.0031308f) 12.92f * c else 1.055f * Math.pow(c.toDouble(), 1.0 / 2.4).toFloat() - 0.055f
            return (s.coerceIn(0f, 1f) * 255f + 0.5f).toInt()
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
            outColorSpace: Array<String?>,
            outTransferTag: Array<String?>
        ): Long

        /** 將 native 已解出的 linear RGB 複製到 direct ByteBuffer（w*h*3 floats）。 */
        @JvmStatic
        external fun nativeCopyLinearRgb(handle: Long, directBuffer: ByteBuffer): Int

        @JvmStatic
        external fun nativeReleaseRawLinear(handle: Long)

        /** 載入 RAW 並回填欄位；失敗回傳 null。由 RenderCoordinator 呼叫。 */
        fun loadNative(sourceFile: File): RawLinearInput? {
            val width = IntArray(1); val height = IntArray(1); val stride = IntArray(1)
            val black = IntArray(1); val white = IntArray(1); val cfa = IntArray(1)
            val orientation = IntArray(1)
            val colorSpace = arrayOfNulls<String>(1)
            val transferTag = arrayOfNulls<String>(1)
            val handle = nativeLoadRawLinear(
                sourceFile.absolutePath, width, height, stride,
                black, white, cfa, orientation, colorSpace, transferTag
            )
            if (handle == 0L) return null
            val w = width[0]
            val h = height[0]
            if (w <= 0 || h <= 0) {
                release(handle)
                return null
            }
            val pixelBytes = w.toLong() * h.toLong() * 3L * 4L
            if (pixelBytes > Int.MAX_VALUE.toLong()) {
                release(handle)
                return null
            }
            val direct = ByteBuffer.allocateDirect(pixelBytes.toInt()).order(ByteOrder.nativeOrder())
            val copied = nativeCopyLinearRgb(handle, direct)
            if (copied != w * h) {
                release(handle)
                return null
            }
            direct.rewind()
            return RawLinearInput(
                width = w, height = h, stride = stride[0],
                white = white[0], black = black[0], cfa = cfa[0],
                orientation = orientation[0],
                sourceFile = sourceFile,
                sourceSha256 = sha256(sourceFile),
                colorSpace = colorSpace[0] ?: "ProPhoto-RGB-linear",
                transferTag = transferTag[0] ?: "linear",
                nativeHandle = handle,
                directByteBuffer = direct
            )
        }

        /** 釋放 native handle。 */
        fun release(handle: Long) {
            if (handle != 0L) nativeReleaseRawLinear(handle)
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

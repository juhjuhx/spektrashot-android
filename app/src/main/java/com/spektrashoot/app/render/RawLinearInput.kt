package com.spektrashoot.app.render

import java.io.File
import java.nio.ByteBuffer
import java.security.MessageDigest

/**
 * B1-RAW-LINEAR: 真 RAW 線性輸入。
 *
 * 原始素材由 LibRaw 在 native 層解碼：Bayer 圖案、黑位/白位、尺寸、溢位、
 * 方向、色域（ProPhoto RGB linear，無 CCTF）與轉換標記皆在此類中表達。
 * 上層僅持引用（native handle 或 direct buffer 的句柄），像素不進 JVM heap、
 * 不經過 BitmapFactory 8-bit 路徑，避免 50MP float RGB 約 600MB 與 raw/float
 * 同時達到峰值。
 *
 * 生命週期：由 [RenderCoordinator] / [SpectralEngine] 於 cancellation/error/close 時釋放。
 * 僅供現有同一 native session ingress overload 使用，保留 JNI ownership guard 與
 * 單隊列，不開立第二個相機或渲染管線。
 *
 * @param width 像素寬（來自 DNG TIFF IFD ImageWidth，非幽傳值）
 * @param height 像素高
 * @param stride 每行 byte 位移（LibRaw imgdata.sizes.raw_pitch）
 * @param white 白位（LibRaw colour.maximum / whitelevel）
 * @param black 黑位（LibRaw colour.black / cblack）
 * @param cfa Bayer CFA 模式索引（LibRaw imgdata.idata.cdesc / filters）
 * @param orientation EXIF/DNG 方向（1..8），上層不自行旋轉，由 ingress 轉交 native
 * @param sourceFile 原始 DNG 檔（不變更，不覆寫）
 * @param sourceSha256 原始 DNG 的 SHA-256（與 emit_release_manifest 驗證鏈共用）
 * @param colorSpace 色域名稱（預設 "ProPhoto-RGB-linear"）
 * @param transferTag 轉換標記（預設 "linear"，即無 CCTF）
 * @param nativeHandle native 層 LibRaw 句柄（0 表示尚未綁定）
 * @param directByteBuffer native direct buffer（如採用 direct buffer 分配，否則 null）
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

    /** 是否為有效的 RAW Linear 輸入（尺寸 >0 且有來源檔）。 */
    fun isValid(): Boolean = width > 0 && height > 0 && sourceFile.exists() && sourceSha256.isNotEmpty()

    companion object {
        /** 計算檔案 SHA-256（十六進位）。 */
        fun sha256(file: File): String {
            val digest = MessageDigest.getInstance("SHA-256")
            val bytes = file.readBytes()
            digest.update(bytes)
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

        /** B1-RAW-LINEAR: native LibRaw ingress（見 spektrashot_raw_ingress.cpp）。 */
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
            return RawLinearInput(
                width = width[0], height = height[0], stride = stride[0],
                white = white[0], black = black[0], cfa = cfa[0],
                orientation = orientation[0],
                sourceFile = sourceFile,
                sourceSha256 = sha256(sourceFile),
                colorSpace = colorSpace[0] ?: "ProPhoto-RGB-linear",
                transferTag = transferTag[0] ?: "linear",
                nativeHandle = handle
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
                // returns 0 and callers fall back to BitmapFactory path gracefully.
            }
        }
    }
}

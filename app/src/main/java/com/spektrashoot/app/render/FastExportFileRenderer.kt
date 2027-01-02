package com.spektrashoot.app.render

import com.spektrashoot.app.model.FilmPreset
import java.io.File

/**
 * 解碼後的匯出像素來源（含尺寸/降採樣資訊）。生產路徑由 Android Bitmap
 * 轉出；JVM 測試可注入 ImageIO 解碼，不改變正式 renderExport 的身份/預檢/
 * 原子提交流程。
 */
internal data class ExportPixelDecode(
    val width: Int,
    val height: Int,
    val pixels: IntArray?,
    val sourceWidth: Int,
    val sourceHeight: Int,
    val downsampled: Boolean,
    val reason: String?
)

/**
 * RenderCoordinator.renderExport 的 I/O 邊界：正式環境走 Android Bitmap/
 * ExifInterface/Main Looper；JVM 測試可注入 decode/encode/postProcess/validate/
 * deliver，讓測試直接執行正式的 renderExport，而不是另寫一套模擬管線。
 */
internal interface RenderExportIo {
    fun decodePixels(sourceFile: File): ExportPixelDecode
    fun encodeJpeg(pixels: IntArray, width: Int, height: Int, file: File): Boolean
    fun postProcess(sourceFile: File, outputFile: File)
    fun validate(file: File, width: Int, height: Int): String?
    fun deliver(block: () -> Unit)
}

/**
 * FAST 成片匯出的純 JVM 管線：FastFilmProcessor（真實像素矩陣）→
 * ExportAtomicWriter（暫存、結構驗證、取消、原子提交）。
 *
 * 只有 FilmApplyStatus.APPLIED 且原子提交成功才回傳 success=true；
 * IDENTITY / FAILED 不呼叫編碼器、不建立輸出檔，呼叫端不得改存原片。
 */
object FastExportFileRenderer {

    data class Result(
        val success: Boolean,
        val status: FilmApplyStatus,
        val reason: String?,
        val writeOutcome: ExportWriteOutcome? = null
    )

    fun render(
        pixels: IntArray,
        width: Int,
        height: Int,
        preset: FilmPreset?,
        customStrength: Float?,
        outputFile: File,
        cancelled: () -> Boolean = { false },
        postProcess: (File) -> Unit = {},
        validate: (File) -> String? = { f -> JpegOutputValidator.validate(f, width, height) },
        encode: (IntArray, Int, Int, File) -> Boolean
    ): Result {
        val processed = FastFilmProcessor.process(
            pixels = pixels,
            width = width,
            height = height,
            preset = preset,
            customStrength = customStrength
        )
        if (processed.status != FilmApplyStatus.APPLIED) {
            return Result(
                success = false,
                status = processed.status,
                reason = processed.reason ?: processed.status.name
            )
        }
        val outPixels = processed.pixels
            ?: return Result(false, FilmApplyStatus.FAILED, "RENDER_NULL")
        return writeProcessed(
            outPixels = outPixels,
            width = width,
            height = height,
            outputFile = outputFile,
            cancelled = cancelled,
            postProcess = postProcess,
            validate = validate,
            encode = encode
        )
    }

    /**
     * 共用編碼 + 原子寫入邊界：正式 RenderCoordinator.renderExport 與本
     * renderer 都呼叫這一個函式，確保 Bitmap.compress Boolean 回傳、尺寸、
     * EXIF 與原子提交檢查完全一致。
     */
    fun writeProcessed(
        outPixels: IntArray,
        width: Int,
        height: Int,
        outputFile: File,
        cancelled: () -> Boolean = { false },
        postProcess: (File) -> Unit = {},
        validate: (File) -> String? = { f -> JpegOutputValidator.validate(f, width, height) },
        encode: (IntArray, Int, Int, File) -> Boolean
    ): Result {
        val outcome = ExportAtomicWriter.writeAtomically(
            target = outputFile,
            cancelled = cancelled,
            expectedWidth = width,
            expectedHeight = height,
            postProcess = postProcess,
            validate = validate,
            encode = { temp -> encode(outPixels, width, height, temp) }
        )
        val ok = outcome.success && outcome.committed
        return Result(
            success = ok,
            status = if (ok) FilmApplyStatus.APPLIED else FilmApplyStatus.FAILED,
            reason = if (ok) null else (outcome.error ?: "COMMIT_FAILED"),
            writeOutcome = outcome
        )
    }
}

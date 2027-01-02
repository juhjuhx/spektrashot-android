package com.spektrashoot.app.render

import com.spektrashoot.app.model.FilmPreset
import java.io.File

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
        val outcome = ExportAtomicWriter.writeAtomically(
            target = outputFile,
            cancelled = cancelled,
            expectedWidth = width,
            expectedHeight = height,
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

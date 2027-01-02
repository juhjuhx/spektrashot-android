package com.spektrashoot.app.render

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** r10 科研助理回報的 B-1（匯出被預覽上限截斷）與 B-3（匯出 JPEG 無 EXIF）契約測試。 */
class ExportExifPolicyTest {

    private fun source(relative: String): String {
        val roots = listOf(
            File("app/src/main/java/com/spektrashoot/app/$relative"),
            File("src/main/java/com/spektrashoot/app/$relative")
        )
        return roots.first { it.isFile }.readText().replace("\r\n", "\n")
    }

    @Test
    fun exportDecodeIsNeverCappedByPreviewLongEdge() {
        val rc = source("render/RenderCoordinator.kt")
        val decodeExport = rc.substringAfter("private fun decodeForExport(").substringBefore("fun decodeImportPreview(")
        assertFalse(decodeExport.contains("policy.previewMaxLongEdge"))
        assertTrue(
            decodeExport.contains(
                "computeSafeInSampleSize(\n            bounds.outWidth, bounds.outHeight, maxOf(bounds.outWidth, bounds.outHeight)"
            )
        )
    }

    @Test
    fun renderedJpegGetsExifWhitelistWithNormalOrientation() {
        val rc = source("render/RenderCoordinator.kt")

        // 新正式路徑：FAST renderExport 透過 FastExportFileRenderer.render 的
        // postProcess 在原子提交前套 EXIF；SPECTRAL native 路徑同樣在提交前套用。
        val fastIdx = rc.indexOf("FastExportFileRenderer.render(")
        assertTrue("FAST production path must call FastExportFileRenderer.render", fastIdx >= 0)
        val fastCall = rc.substring(fastIdx, minOf(rc.length, fastIdx + 1400))
        assertTrue(
            "FAST render must attach EXIF before commit via postProcess",
            fastCall.contains("postProcess = { temp -> postProcessExport(sourceFile, temp) }")
        )
        val postProcessFn = rc.substringAfter("private fun postProcessExport(")
            .substringBefore("private fun validateExportOutput(")
        assertTrue(postProcessFn.contains("io.postProcess(sourceFile, outputFile)"))
        assertTrue(postProcessFn.contains("attachExportExif(sourceFile, outputFile)"))

        val spectralCommitIdx = rc.indexOf("ExportAtomicWriter.commitExistingTemp(")
        assertTrue("SPECTRAL full export must commit via atomic writer", spectralCommitIdx > 0)
        val spectralCall = rc.substring(
            maxOf(0, spectralCommitIdx - 700),
            minOf(rc.length, spectralCommitIdx + 700)
        )
        assertTrue(
            "SPECTRAL export must attach EXIF before commit",
            spectralCall.contains("postProcess = { f -> attachExportExif(sourceFile, f) }")
        )
        assertTrue(
            "post-commit EXIF rewrite path must be gone",
            !rc.contains("if (success) attachExportExif(sourceFile, outputFile)")
        )

        val fn = rc.substringAfter("private fun attachExportExif(").substringBefore("private fun applyExifOrientation(")
        assertTrue(fn.contains("ExifInterface(sourceFile.absolutePath)"))
        assertTrue(fn.contains("DateTimeOriginal"))
        assertTrue(fn.contains("ISOSpeedRatings"))
        assertTrue(fn.contains("FNumber"))
        assertTrue(fn.contains("Orientation") || fn.contains("TAG_ORIENTATION, \"1\""))
        assertTrue(fn.contains("TAG_ORIENTATION, \"1\""))
        assertTrue(fn.contains("saveAttributes()"))
    }
}

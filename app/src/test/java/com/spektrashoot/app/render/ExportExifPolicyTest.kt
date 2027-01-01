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
        assertTrue(rc.contains("if (success) attachExportExif(sourceFile, outputFile)"))
        val fn = rc.substringAfter("private fun attachExportExif(").substringBefore("private fun applyExifOrientation(")
        assertTrue(fn.contains("ExifInterface(sourceFile.absolutePath)"))
        assertTrue(fn.contains("DateTimeOriginal"))
        assertTrue(fn.contains("TAG_ORIENTATION, \"1\""))
        assertTrue(fn.contains("saveAttributes()"))
    }
}

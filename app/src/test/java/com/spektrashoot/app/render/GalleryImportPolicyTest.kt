package com.spektrashoot.app.render

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * P0 #107 lane B：相簿匯入不再以硬體 bitmap 失敗、原片逐位元組保留、EXIF 方向套用。
 */
class GalleryImportPolicyTest {

    private fun source(relative: String): String {
        val roots = listOf(
            File("app/src/main/java/com/spektrashoot/app/$relative"),
            File("src/main/java/com/spektrashoot/app/$relative")
        )
        return roots.first { it.isFile }.readText().replace("\r\n", "\n")
    }

    @Test
    fun originalExtensionFollowsMimeNeverBlindJpg() {
        assertEquals("png", GalleryImportPolicy.originalExtension("image/png"))
        assertEquals("webp", GalleryImportPolicy.originalExtension("image/webp"))
        assertEquals("heic", GalleryImportPolicy.originalExtension("image/heic"))
        assertEquals("heif", GalleryImportPolicy.originalExtension("image/heif"))
        assertEquals("gif", GalleryImportPolicy.originalExtension("image/gif"))
        assertEquals("jpg", GalleryImportPolicy.originalExtension("image/jpeg"))
        assertEquals("jpg", GalleryImportPolicy.originalExtension(null))
        assertEquals("jpg", GalleryImportPolicy.originalExtension("application/octet-stream"))
        assertEquals("png", GalleryImportPolicy.originalExtension("IMAGE/PNG; charset=binary"))
    }

    @Test
    fun originalFileNameUsesPhotoIdAndRealExtension() {
        assertEquals("import_orig_abc.png", GalleryImportPolicy.originalFileName("abc", "image/png"))
        assertNotEquals("import_orig_abc.jpg", GalleryImportPolicy.originalFileName("abc", "image/webp"))
    }

    @Test
    fun previewTargetNeverUpscalesAndCapsLongEdge() {
        assertEquals(GalleryImportPolicy.PreviewTarget(4000, 3000), GalleryImportPolicy.previewTarget(4000, 3000, 4000))
        val down = GalleryImportPolicy.previewTarget(4000, 3000, 2000)!!
        assertEquals(2000, down.width)
        assertEquals(1500, down.height)
        val portrait = GalleryImportPolicy.previewTarget(3000, 6000, 1500)!!
        assertEquals(750, portrait.width)
        assertEquals(1500, portrait.height)
    }

    @Test
    fun previewTargetRejectsInvalidDimensions() {
        assertNull(GalleryImportPolicy.previewTarget(0, 100, 1000))
        assertNull(GalleryImportPolicy.previewTarget(100, -1, 1000))
        assertNull(GalleryImportPolicy.previewTarget(100, 100, 0))
        // 極端長寬比：短邊至少 1px。
        val extreme = GalleryImportPolicy.previewTarget(1, 100000, 100)!!
        assertEquals(1, extreme.width)
        assertEquals(100, extreme.height)
    }

    @Test
    fun softwareAllocatorIsRequired() {
        assertTrue(GalleryImportPolicy.requireSoftwareAllocator())
    }

    @Test
    fun failureMessagesAreDistinctAndNonBlank() {
        val messages = listOf(
            GalleryImportPolicy.MESSAGE_ORIGINAL_READ_FAILED,
            GalleryImportPolicy.MESSAGE_DECODE_FAILED,
            GalleryImportPolicy.MESSAGE_PREVIEW_RENDER_FAILED,
            GalleryImportPolicy.MESSAGE_PROCESSED_WRITE_FAILED,
        )
        assertTrue(messages.all { it.isNotBlank() })
        assertEquals(messages.size, messages.toSet().size)
    }

    @Test
    fun renderCoordinatorDecodesImportPreviewWithSoftwareAllocatorAndExifRotation() {
        val rc = source("render/RenderCoordinator.kt")
        val imp = rc.substringAfter("fun decodeImportPreview(").substringBefore("private fun applyExifOrientation(")
        assertTrue(imp.contains("ImageDecoder.ALLOCATOR_SOFTWARE"))
        assertTrue(imp.contains("GalleryImportPolicy.previewTarget("))
        assertTrue(imp.contains("decoder.setTargetSize("))
        assertTrue(imp.contains("Bitmap.Config.HARDWARE"))
        // 匯入原片的 EXIF 方向要在快取未命中的重解碼與匯出時都套用。
        val exif = rc.substringAfter("private fun applyExifOrientation(").substringBefore("fun exportBudgetDescription(")
        assertTrue(exif.contains("ExifInterface.TAG_ORIENTATION"))
        assertTrue(exif.contains("ORIENTATION_ROTATE_90"))
        assertTrue(exif.contains("ORIENTATION_ROTATE_270"))
        val decodePreview = rc.substringAfter("private fun decodePreview(").substringBefore("private fun decodeForExport(")
        assertTrue(decodePreview.contains("applyExifOrientation(file, it)"))
        val decodeExport = rc.substringAfter("private fun decodeForExport(").substringBefore("private fun applyExifOrientation(")
        assertTrue(decodeExport.contains("applyExifOrientation(file, it)"))
    }

    @Test
    fun viewModelImportCopiesOriginalBytesAndNeverCompressesTheSource() {
        val vm = source("ui/SpektraShotViewModel.kt")
        val block = vm.substringAfter("fun importPhotoFromGallery(").substringBefore("// Reprocess (darkroom parameter changes)")
        // 原片逐位元組拷貝，不重壓。
        assertTrue(block.contains("input.copyTo(out)"))
        assertTrue(block.contains("GalleryImportPolicy.originalFileName(photoId, mimeType)"))
        assertFalse(block.contains("import_orig_\$photoId.jpg"))
        // 舊路徑：無 Allocator 的 ImageDecoder 與對原片重新壓 JPEG 都已移除。
        assertFalse(block.contains("ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri))"))
        assertFalse(block.contains("bitmap.compress(Bitmap.CompressFormat.JPEG, 95, out)"))
        // 預覽走軟體解碼 + 快取來源。
        assertTrue(block.contains("renderCoordinator.decodeImportPreview("))
        assertTrue(block.contains("renderCoordinator.putCachedSource(sourceKey, previewSource)"))
        // 失敗與例外都要清 busy 並回報。
        assertTrue(block.contains("isProcessing = false"))
        assertTrue(block.contains("GalleryImportPolicy.MESSAGE_DECODE_FAILED"))
        assertTrue(block.contains("isProcessing = false\n                        errorMessage = GalleryImportPolicy.MESSAGE_DECODE_FAILED") ||
            block.contains("errorMessage = GalleryImportPolicy.MESSAGE_DECODE_FAILED"))
        assertTrue(block.contains("clearPreviewBusy()"))
        // 既有契約保留。
        assertTrue(block.contains("resultRoute = ResultRoute.Darkroom"))
    }
}

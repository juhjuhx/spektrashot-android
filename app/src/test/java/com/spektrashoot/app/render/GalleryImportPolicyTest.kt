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
        assertFalse(imp.contains("decoder.setTargetSize("))
        assertTrue(imp.contains("Bitmap.Config.HARDWARE"))
        // 匯入原片的 EXIF 方向要在快取未命中的重解碼與匯出時都套用。
        val exif = rc.substringAfter("private fun applyExifOrientation(").substringBefore("fun exportBudgetDescription(")
        assertTrue(exif.contains("ExifBitmapOrientation.apply(file, bitmap)"))
        val orientationHelper = source("imaging/ExifBitmapOrientation.kt")
        assertTrue(orientationHelper.contains("ExifInterface.TAG_ORIENTATION"))
        assertTrue(orientationHelper.contains("ExifOrientationPolicy.transformOf(orientation)"))
        for (transform in listOf(
            "FLIP_HORIZONTAL", "ROTATE_180", "FLIP_VERTICAL", "TRANSPOSE",
            "ROTATE_90", "TRANSVERSE", "ROTATE_270"
        )) {
            assertTrue("missing Transform.$transform", orientationHelper.contains("Transform.$transform"))
        }
        val decodePreview = rc.substringAfter("private fun decodePreview(").substringBefore("private fun decodeForExport(")
        assertTrue(decodePreview.contains("applyExifOrientation(file, it)"))
        val decodeExport = rc.substringAfter("private fun decodeForExport(").substringBefore("fun decodeImportPreview(")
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

    @Test
    fun decodeSampleSizeIsPowerOfTwoAndOrientationIndependent() {
        // 4000x3000 → 2（解碼 2000x1500 後再精確縮到 1920）。
        assertEquals(2, GalleryImportPolicy.decodeSampleSize(4000, 3000, 1920))
        // 同一張圖以 EXIF 90 度呈現（3000x4000）時取樣倍率相同 → 比例不受方向影響。
        assertEquals(
            GalleryImportPolicy.decodeSampleSize(4000, 3000, 1920),
            GalleryImportPolicy.decodeSampleSize(3000, 4000, 1920)
        )
        assertEquals(1, GalleryImportPolicy.decodeSampleSize(800, 600, 1920))
        assertEquals(1, GalleryImportPolicy.decodeSampleSize(0, 600, 1920))
        assertEquals(1, GalleryImportPolicy.decodeSampleSize(800, 600, 0))
        val sample = GalleryImportPolicy.decodeSampleSize(8165, 6120, 1920)
        assertTrue("sampled long edge stays >= maxLongEdge", 8165 / sample >= 1920)
        assertTrue("sampled long edge stays below 2x maxLongEdge", 8165 / sample < 2 * 1920)
    }

    @Test
    fun importPreviewNeverScalesByUnrotatedBoundsAndDecodesAtSoftwareOnly() {
        val rc = source("render/RenderCoordinator.kt")
        val imp = rc.substringAfter("fun decodeImportPreview(").substringBefore("private fun applyExifOrientation(")
        // B6：未旋轉 bounds 的 setTargetSize 會把 EXIF 90/270 的圖拉壞 → 必須不存在。
        assertFalse(imp.contains("decoder.setTargetSize("))
        assertTrue(imp.contains("GalleryImportPolicy.decodeSampleSize("))
        assertTrue(imp.contains("decoder.setTargetSampleSize("))
        assertTrue(imp.contains("scaleBitmapToPreviewLimit("))
        // 方向套用後才依實際（已轉正）邊長縮放。
        assertTrue(imp.contains("GalleryImportPolicy.previewTarget(bitmap.width, bitmap.height, maxLongEdge)"))
    }

    @Test
    fun unsupportedByBitmapFactoryFormatsFallBackToImageDecoderInPreviewAndExport() {
        val rc = source("render/RenderCoordinator.kt")
        val decodePreview = rc.substringAfter("private fun decodePreview(").substringBefore("private fun decodeForExport(")
        assertTrue(decodePreview.contains("decodeWithImageDecoder(file, sample)"))
        val decodeExport = rc.substringAfter("private fun decodeForExport(").substringBefore("fun decodeImportPreview(")
        assertTrue(decodeExport.contains("decodeWithImageDecoder(file, sample)"))
        assertTrue(rc.contains("private fun decodeWithImageDecoder(file: File, sample: Int): Bitmap?"))
        assertTrue(rc.contains("decoder.setTargetSampleSize("))
        val imageDecoder = rc.substringAfter("private fun decodeWithImageDecoder(")
            .substringBefore("private fun attachExportExif(")
        assertTrue(imageDecoder.contains("ImageDecodePolicy.admit("))
        assertTrue(imageDecoder.contains("MemoryBudgetController::canAllocateBitmap"))
        assertTrue(imageDecoder.contains("ImageDecodePolicy.planFor(config)"))
        assertTrue(imageDecoder.contains("ImageDecodePolicy.Admission.Accept"))
        assertTrue(imageDecoder.contains("ImageDecodePolicy.Admission.Retry"))
        assertTrue(imageDecoder.contains("ImageDecodePolicy.Admission.GiveUp"))
        assertTrue(imageDecoder.contains("ImageDecodePolicy.reportOutOfMemory"))
        assertTrue(imageDecoder.contains("MemoryBudgetController.onOutOfMemoryError(oome)"))
        assertTrue(imageDecoder.contains("Bitmap.Config.RGB_565"))
        assertTrue(imageDecoder.contains("Bitmap.Config.RGBA_F16"))
        assertTrue(imageDecoder.contains("Bitmap.Config.HARDWARE"))
        assertFalse("all non-ARGB configs must convert", imageDecoder.contains("if (decoded.config == Bitmap.Config.HARDWARE)"))
        val vm = source("ui/SpektraShotViewModel.kt")
        val darkroom = vm.substringAfter("private fun decodePreviewForDarkroom(")
            .substringBefore("fun clearFrameEdit(")
        assertTrue(darkroom.contains("ExifBitmapOrientation.apply(file, it)"))
    }

    @Test
    fun singleShotProcessedOutputComesFromFullExportNotPreviewBitmap() {
        val vm = source("ui/SpektraShotViewModel.kt")
        val render = vm.substringAfter("private fun renderSingle(").substringBefore("private fun captureWithFilmRollMode(")
        // B3：預覽 bitmap 不可被壓成 JPEG 當成片。
        assertFalse(render.contains("rendered_photos"))
        assertFalse(render.contains("bmp.compress(Bitmap.CompressFormat.JPEG, 95, out)"))
        assertTrue(render.contains("finishSingleWithExport("))
        val export = vm.substringAfter("private fun finishSingleWithExport(")
        assertTrue(export.contains("renderCoordinator.renderExport(rawFile, recipe, exportFile)"))
        assertTrue(export.contains("GalleryImportPolicy.PROCESSED_ROLE"))
        assertTrue(export.contains("DurableAssetStore.save("))
        assertTrue(export.contains("showOriginal = processedFile == null"))
    }

    @Test
    fun boundsUnreadableHeaderStillFallsBackToImageDecoder() {
        val rc = source("render/RenderCoordinator.kt")
        val decodePreview = rc.substringAfter("private fun decodePreview(").substringBefore("private fun decodeForExport(")
        assertTrue(decodePreview.contains("return decodeWithImageDecoder(file, 1)?.let { scaleBitmapToPreviewLimit(it, maxLongEdge) }"))
        val decodeExport = rc.substringAfter("private fun decodeForExport(").substringBefore("fun decodeImportPreview(")
        assertTrue(decodeExport.contains("return decodeWithImageDecoder(file, 1)"))
        val imp = rc.substringAfter("fun decodeImportPreview(").substringBefore("private fun scaleBitmapToPreviewLimit(")
        assertTrue(imp.contains("return decodeWithImageDecoder(file, 1)?.let { software ->"))
        // 三個 decoder 都不得在 bounds 無效時直接 return null 而繞過 fallback。
        assertFalse(rc.contains("if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null"))
    }

    @Test
    fun singleExportCallbackIsGenerationGuardedAgainstStaleWrites() {
        val vm = source("ui/SpektraShotViewModel.kt")
        val export = vm.substringAfter("private fun finishSingleWithExport(")
        assertTrue(export.contains("val exportToken = darkroomPreviewTracker.request(sourceKey)"))
        assertTrue(export.contains("if (!darkroomPreviewTracker.accept(exportToken, sourceKey)) {"))
        val guard = export.substringAfter("if (!darkroomPreviewTracker.accept(exportToken, sourceKey)) {").substringBefore("}")
        assertTrue(guard.contains("exportFile.delete()"))
        assertTrue(guard.contains("return@withContext"))
    }

    @Test
    fun importOriginalMovesToDurableStorageWithRawBytesAndExif() {
        val vm = source("ui/SpektraShotViewModel.kt")
        val block = vm.substringAfter("fun importPhotoFromGallery(").substringBefore("// Reprocess (darkroom parameter changes)")
        // r9 B1：原片先 stage，再交給 DurableAssetStore 持久化，保留原始位元組與 EXIF。
        assertTrue(block.contains("DurableAssetStore.save("))
        assertTrue(block.contains("role = GalleryImportPolicy.DURABLE_ROLE"))
        assertTrue(block.contains("GalleryImportPolicy.MESSAGE_ORIGINAL_PERSIST_FAILED"))
        // r9 B4：解碼失敗不得刪除持久原片。
        assertFalse(block.contains("original.delete()"))
        val decodeFail = block.substringAfter("if (previewSource == null) {").substringBefore("val sourceKey")
        assertTrue(decodeFail.contains("GalleryImportPolicy.MESSAGE_DECODE_FAILED"))
        assertFalse(decodeFail.contains(".delete()"))
    }

    @Test
    fun importNeverTreatsPreviewBitmapAsProcessedOutputOrDurableRecord() {
        val vm = source("ui/SpektraShotViewModel.kt")
        val block = vm.substringAfter("fun importPhotoFromGallery(").substringBefore("// Reprocess (darkroom parameter changes)")
        // r9 B2：預覽 bitmap 不壓成成片、不寫持久紀錄；processedFile 為 null、顯示原片。
        assertTrue(block.contains("processedFile = null"))
        assertTrue(block.contains("showOriginal = previewBmp == null"))
        assertTrue(block.contains("recentPhotoFile = original"))
        assertFalse(block.contains("saveLastCapturedPhoto("))
        assertFalse(block.contains(".compress("))
    }
}

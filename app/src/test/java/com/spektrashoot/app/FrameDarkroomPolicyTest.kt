package com.spektrashoot.app

import com.spektrashoot.app.library.FrameDarkroomPolicy
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * R9.1 / P0-03 — Roll Frame → Darkroom 的誠實映射政策。
 *
 * 實機回報：MainActivity.RollDetailScreen.onOpenFrame 原本只是顯示
 * 「暗房接駁待 R8.5 完成」的 TODO；使用者點開一格無法進暗房，
 * 更無法把編輯後的成片存回原卷。以下測試固定「必須讀真來源、
 * 還原 Recipe Snapshot、續編、存回約束」這幾個不變式。
 */
class FrameDarkroomPolicyTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private fun file(name: String, bytes: Long = 64): String {
        val f = tmp.newFile(name)
        f.writeBytes(ByteArray(bytes.toInt()) { it.toByte() })
        return f.absolutePath
    }

    private fun frame(
        photoId: String = "photo_1",
        rollId: String? = "roll_a",
        frameNumber: Int = 3,
        original: String? = null,
        processed: String? = null,
        recipe: String? = "{\"recipeName\":\"Portra\"}"
    ) = FrameDarkroomPolicy.FrameRef(
        photoId = photoId,
        rollId = rollId,
        frameNumber = frameNumber,
        originalPath = original,
        processedPath = processed,
        recipeSnapshotJson = recipe
    )

    @Test
    fun frame_withOnlyOriginal_opensReadyAndIsNotAReopen() {
        val original = file("orig.jpg")
        val r = FrameDarkroomPolicy.resolve(frame(original = original))
        assertTrue(r is FrameDarkroomPolicy.OpenResult.Ready)
        val ready = r as FrameDarkroomPolicy.OpenResult.Ready
        assertEquals(original, ready.originalFile.absolutePath)
        assertNull(ready.processedFile)
        assertFalse(ready.reopeningEditedPhoto)
        assertTrue(ready.canSaveBack)
        assertEquals("{\"recipeName\":\"Portra\"}", ready.recipeSnapshotJson)
    }

    @Test
    fun frame_withValidProcessed_reopensThatEditedPhoto() {
        val original = file("orig.jpg")
        val processed = file("dev.jpg")
        val r = FrameDarkroomPolicy.resolve(
            frame(original = original, processed = processed)
        ) as FrameDarkroomPolicy.OpenResult.Ready
        assertEquals(processed, r.processedFile!!.absolutePath)
        assertTrue(r.reopeningEditedPhoto)
        assertEquals(processed, FrameDarkroomPolicy.displayPath(r))
    }

    @Test
    fun firstOpen_displaysTheOriginal() {
        val original = file("orig.jpg")
        val r = FrameDarkroomPolicy.resolve(frame(original = original))
                as FrameDarkroomPolicy.OpenResult.Ready
        assertEquals(original, FrameDarkroomPolicy.displayPath(r))
    }

    @Test
    fun blankPhotoId_isRejected() {
        val r = FrameDarkroomPolicy.resolve(frame(photoId = "  ", original = file("orig.jpg")))
        assertTrue(r is FrameDarkroomPolicy.OpenResult.Failure)
        assertEquals(FrameDarkroomPolicy.REASON_MISSING_ID,
            (r as FrameDarkroomPolicy.OpenResult.Failure).reason)
    }

    @Test
    fun missingOriginal_isRejected_neverOpensAFakeFrame() {
        val r = FrameDarkroomPolicy.resolve(frame(original = null))
        assertTrue(r is FrameDarkroomPolicy.OpenResult.Failure)
        assertEquals(FrameDarkroomPolicy.REASON_NO_SOURCE,
            (r as FrameDarkroomPolicy.OpenResult.Failure).reason)
    }

    @Test
    fun nonexistentOrZeroLengthOriginal_isRejected() {
        val missing = File(tmp.root, "does_not_exist.jpg").absolutePath
        assertTrue(FrameDarkroomPolicy.resolve(frame(original = missing))
            is FrameDarkroomPolicy.OpenResult.Failure)
        val empty = tmp.newFile("empty.jpg").absolutePath // 0 bytes
        assertTrue(FrameDarkroomPolicy.resolve(frame(original = empty))
            is FrameDarkroomPolicy.OpenResult.Failure)
    }

    @Test
    fun aNonexistentProcessedFile_isIgnored_notAnError() {
        val original = file("orig.jpg")
        val r = FrameDarkroomPolicy.resolve(
            frame(original = original, processed = File(tmp.root, "gone.jpg").absolutePath)
        ) as FrameDarkroomPolicy.OpenResult.Ready
        assertNull(r.processedFile)
        assertFalse(r.reopeningEditedPhoto)
    }

    @Test
    fun frameNotAssignedToRoll_canStillBeViewed_butCannotSaveBack() {
        val original = file("orig.jpg")
        val r = FrameDarkroomPolicy.resolve(
            frame(original = original, rollId = null, frameNumber = 0)
        ) as FrameDarkroomPolicy.OpenResult.Ready
        assertFalse(r.canSaveBack)
        assertNull(FrameDarkroomPolicy.saveBackFor(
            frame(original = original, rollId = null, frameNumber = 0),
            File(original)))
    }

    @Test
    fun blankRecipeSnapshot_becomesNull_butBlankRecipeJsonIsNotFabricated() {
        val original = file("orig.jpg")
        val r = FrameDarkroomPolicy.resolve(
            frame(original = original, recipe = "   ")
        ) as FrameDarkroomPolicy.OpenResult.Ready
        assertNull(r.recipeSnapshotJson)
    }

    @Test
    fun saveBack_requiresARealNonEmptyExportedFile() {
        val original = file("orig.jpg")
        val f = frame(original = original)
        assertNull(FrameDarkroomPolicy.saveBackFor(f, File(tmp.root, "phantom.jpg")))
        val empty = tmp.newFile("empty_export.jpg")
        assertNull(FrameDarkroomPolicy.saveBackFor(f, empty))
    }

    @Test
    fun saveBack_returnsExactRollFrameAndStatus_whenEverythingIsReal() {
        val original = file("orig.jpg")
        val export = File(file("export.jpg"))
        val back = FrameDarkroomPolicy.saveBackFor(frame(original = original), export)
        assertNotNull(back)
        assertEquals("roll_a", back!!.rollId)
        assertEquals(3, back.frameNumber)
        assertEquals(FrameDarkroomPolicy.SAVE_BACK_STATUS, back.status)
    }
}

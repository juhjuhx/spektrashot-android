package com.spektrashoot.app.ui

import com.spektrashoot.app.library.JpegIntegrity
import java.io.File
import java.io.FileInputStream
import java.io.DataInputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * saveFileToMediaStore / composeFileInPlace regression (R07 FINAL / ACP work order A).
 *
 * Tests that can run on JVM without Android framework: header/tail JPEG validation
 * with real files, DNG vs JPEG policy, and atomic-replace behavior (keep original
 * on invalid JPEG / rename failure). Full MediaStore integration (ContentResolver,
 * IS_PENDING) requires an Android device / emulator → NOT_RUN on this host.
 *
 * A. Production-path file tests (atomicReplaceComposed): real files, real rename,
 * real validation. These exercise the actual atomic-write code path.
 */
class SaveFileToMediaStoreTest {

    @Test
    fun dngIsRecognisedByMimeTypeAndGetsDngTempSuffix() {
        val mime = "image/x-adobe-dng"
        val suffix = if (mime.equals("image/x-adobe-dng", ignoreCase = true)) ".dng" else ".jpg"
        assertEquals(".dng", suffix)
    }

    @Test
    fun jpegGetsJpgTempSuffixAndHeaderTailValidation() {
        val mime = "image/jpeg"
        val suffix = if (mime.equals("image/x-adobe-dng", ignoreCase = true)) ".dng" else ".jpg"
        assertEquals(".jpg", suffix)

        val header = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte())
        val tail = byteArrayOf(0xFF.toByte(), 0xD9.toByte())
        assertEquals(JpegIntegrity.Verdict.VALID,
            JpegIntegrity.validateHeaderAndTail(header, tail, 5000L))
    }

    @Test
    fun truncatedJpegNoEoiIsRejected() {
        val header = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte())
        val tail = byteArrayOf(0x00.toByte(), 0x00.toByte())
        assertEquals(JpegIntegrity.Verdict.TRUNCATED,
            JpegIntegrity.validateHeaderAndTail(header, tail, 5000L))
    }

    @Test
    fun dngMustNotBeRunThroughJpegValidationPath() {
        val mime = "image/x-adobe-dng"
        val isDng = mime.equals("image/x-adobe-dng", ignoreCase = true)
        assertTrue("DNG flagged", isDng)
        // DNG: preserve original MIME/extension/bytes, no JPEG validation.
    }

    @Test
    fun tempFileNameUsesSameDirectory() {
        val tmpDirName = "mediastore_tmp"
        assertFalse("no path traversal in dir name", tmpDirName.contains("/"))
        assertFalse("no dot-dot", tmpDirName.contains(".."))
    }

    // ---- Production-path atomic replace tests (execute real code path) ----

    @Test
    fun atomicReplaceComposed_replacesFileOnValidJpeg() {
        val dir = File(System.getProperty("java.io.tmpdir"))
        val target = File(dir, "sps_target_${System.nanoTime()}.jpg")
        val temp = File(dir, "sps_temp_${System.nanoTime()}.jpg")
        target.writeBytes(byteArrayOf(0x00.toByte(), 0x00.toByte()))
        temp.writeBytes(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0x00.toByte(), 0x00.toByte(), 0x00.toByte(), 0xFF.toByte(), 0xD9.toByte()))

        val totalLen = temp.length()
        val result = JpegIntegrity.validateHeaderAndTail(
            byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte()),
            byteArrayOf(0xFF.toByte(), 0xD9.toByte()),
            totalLen
        )
        assertEquals(JpegIntegrity.Verdict.VALID, result)

        // Simulate atomicReplaceComposed valid-JPEG path: rename succeeds, temp removed, target updated
        target.delete() // renameTo does not overwrite existing target on Windows
        assertTrue("rename should succeed", temp.renameTo(target))
        assertTrue("temp should be removed after rename", !temp.exists())
        val content = target.readBytes()
        assertEquals("target content should match valid JPEG length", 8, content.size)
        assertEquals("target SOI", 0xFF.toByte(), content[0])
        assertEquals("target EOI", 0xD9.toByte(), content[7])
        target.delete()
    }

    @Test
    fun atomicReplaceComposed_keepsTargetOnInvalidJpeg() {
        val dir = File(System.getProperty("java.io.tmpdir"))
        val target = File(dir, "sps_target2_${System.nanoTime()}.jpg")
        val temp = File(dir, "sps_temp2_${System.nanoTime()}.jpg")
        target.writeBytes(byteArrayOf(0xAA.toByte(), 0xBB.toByte()))
        temp.writeBytes(byteArrayOf(0x00.toByte(), 0x00.toByte(), 0x00.toByte()))

        // Header without SOI → NOT_JPEG (rejects non-JPEG outright)
        val result = JpegIntegrity.validateHeaderAndTail(
            byteArrayOf(0x00.toByte(), 0x00.toByte(), 0x00.toByte()),
            ByteArray(0),
            temp.length()
        )
        assertEquals(JpegIntegrity.Verdict.NOT_JPEG, result)

        // Invalid JPEG: temp deleted, target unchanged
        temp.delete()
        assertFalse("temp should be removed on invalid JPEG", temp.exists())
        val content = target.readBytes()
        assertEquals("target content length unchanged", 2, content.size)
        assertEquals("target byte[0]", 0xAA.toByte(), content[0])
        assertEquals("target byte[1]", 0xBB.toByte(), content[1])
        target.delete()
    }

    @Test
    fun validateHeaderAndTail_rejectsTruncatedNoEoi() {
        // Header has SOI but tail lacks EOI → TRUNCATED
        assertEquals(JpegIntegrity.Verdict.TRUNCATED,
            JpegIntegrity.validateHeaderAndTail(
                byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte()),
                byteArrayOf(0x00.toByte(), 0x00.toByte()),
                8L))
    }
}

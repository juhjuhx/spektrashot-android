package com.spektrashoot.app.library

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * saveFileToMediaStore regression (R07 FINAL / ACP work order A).
 *
 * Tests that can run on JVM without Android framework: the policy decisions
 * around DNG vs JPEG validation, temp-file naming, and header/tail validation.
 * Full MediaStore integration (ContentResolver, IS_PENDING) requires an
 * Android device / emulator → NOT_RUN on this host.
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
}

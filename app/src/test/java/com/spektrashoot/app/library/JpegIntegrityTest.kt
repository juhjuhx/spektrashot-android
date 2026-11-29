package com.spektrashoot.app.library

import org.junit.Assert.assertEquals
import org.junit.Test

class JpegIntegrityTest {

    @Test
    fun validJpegHeaderTailReturnsValid() {
        val header = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte())
        val tail = byteArrayOf(0xFF.toByte(), 0xD9.toByte())
        assertEquals(JpegIntegrity.Verdict.VALID,
            JpegIntegrity.validateHeaderAndTail(header, tail, 100))
    }

    @Test
    fun truncatedJpegMissingEoiReturnsTruncated() {
        val header = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte())
        val tail = byteArrayOf(0x00.toByte(), 0x00.toByte())
        assertEquals(JpegIntegrity.Verdict.TRUNCATED,
            JpegIntegrity.validateHeaderAndTail(header, tail, 100))
    }

    @Test
    fun nonJpegHeaderReturnsNotJpeg() {
        val header = byteArrayOf(0x47.toByte(), 0x49.toByte(), 0x46.toByte())
        val tail = byteArrayOf(0xFF.toByte(), 0xD9.toByte())
        assertEquals(JpegIntegrity.Verdict.NOT_JPEG,
            JpegIntegrity.validateHeaderAndTail(header, tail, 100))
    }

    @Test
    fun wholeFileValidateMatchesHeaderTailVerdict() {
        val header = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte())
        val middle = byteArrayOf(0x00.toByte(), 0x01.toByte(), 0x02.toByte())
        val tail = byteArrayOf(0xFF.toByte(), 0xD9.toByte())
        val full = header + middle + tail
        assertEquals(JpegIntegrity.Verdict.VALID, JpegIntegrity.validate(full))
        assertEquals(JpegIntegrity.Verdict.VALID,
            JpegIntegrity.validateHeaderAndTail(header, tail, full.size.toLong()))
    }

    @Test
    fun fullReadBytesVsHeaderTailLargeFileAvoidsWholeRead() {
        val header = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte())
        val padding = ByteArray(60000) { 0x00 }
        val tail = byteArrayOf(0xFF.toByte(), 0xD9.toByte())
        val full = header + padding + tail
        assertEquals(JpegIntegrity.Verdict.VALID, JpegIntegrity.validate(full))
        assertEquals(JpegIntegrity.Verdict.VALID,
            JpegIntegrity.validateHeaderAndTail(header, tail.copyOfRange(0, 2), full.size.toLong()))
    }
}

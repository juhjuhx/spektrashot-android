package com.spektrashoot.app.render

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Base64
import java.util.concurrent.atomic.AtomicBoolean

/** R11 B-3 focused tests using a real JPEG fixture file and real same-directory temp handling. */
class R11ExportAtomicWriterTest {

    // Real 37x19 JPEG generated from an asymmetric RGB image.
    private val jpegBase64 =
        "/9j/4AAQSkZJRgABAQAAAQABAAD/2wBDAA0JCgsKCA0LCgsODg0PEyAVExISEyccHhcgLikxMC4pLSwzOko+MzZGNywtQFdBRkxOUlNSMj5aYVpQYEpRUk//2wBDAQ4ODhMREyYVFSZPNS01T09PT09PT09PT09PT09PT09PT09PT09PT09PT09PT09PT09PT09PT09PT09PT09PT0//wAARCAATACUDASIAAhEBAxEB/8QAGgABAQACAwAAAAAAAAAAAAAAAAMCBQEEBv/EACwQAAEDBAECBAUFAAAAAAAAAAECAwQAERIhBTFBEyJRcRRhgZHBBiMyM+H/xAAaAQACAgMAAAAAAAAAAAAAAAAAAgEDBAUG/8QAJxEAAgAEBQMFAQAAAAAAAAAAAQIAAxEhBBIiMVETQWEUMoGRsZL/2gAMAwEAAhEDEQA/AMIw42Hx6zHYXJWpFk6wTc6Iud6G+lWcVPchJZjpbYS4rHFtPmx6/wAj3Gti3X2qa3pj6I7EaIhkkFSsznbskjQA7+tczIWctCOVmmzaUq8JR7nVwgfgevzo9S7GkpaeTqP0LfsQyBdB3oF5NTvtbaISjDKmGpM4yHAnOySpw2F7AK6eur/arlxS5TTPHwE4tgHN69zcbFh9O/8AmTK2FTlpgwlu4EtpW4MQLdCANkXud2P4pHcmKEiXIkhiOTmcAE4jt5jsff5UPhtpmJb+jzwB+QzajTsTS/C+B55jrzIkxb5XM5Ms2AQj9wNA266Fr7J3SkRjjiFl6WFOqOS1hKnMidklQBuaUpxeFl6QrGncKKQJhmmjqEG9/bEJE+Wr9RymfiHEtsOqQ2lBwsPTVr/WtjwsVhU1wloE+IRv3pStuihZQyilhFs0ZcuW2oxPlHnIHBqciENqKyg+UHWKj0PsK1ERtMmApcgqdUAkBTiio2yGt0pXNySWLM1zm3+YTBqBgww3ytHr+Hhx/hP6U0pSqnJzGMuSx6YvH//Z"

    private fun fixtureBytes(): ByteArray = Base64.getDecoder().decode(jpegBase64)

    private fun tempDir(): File =
        File.createTempFile("r11_writer_", "").let { file ->
            file.delete()
            file.mkdirs()
            file
        }

    private fun writeFixture(file: File) {
        file.writeBytes(fixtureBytes())
        assertTrue(file.length() > 100L)
        assertNull(JpegOutputValidator.validate(file, 37, 19))
    }

    private fun listTemps(dir: File, targetName: String): List<File> =
        dir.listFiles()?.filter { it.name.startsWith(".$targetName.") && it.name.endsWith(".tmp") }
            ?: emptyList()

    @Test
    fun successCommitsAtomicallyAndPreservesDecodableRealJpeg() {
        val dir = tempDir()
        val fixture = File(dir, "fixture.jpg")
        writeFixture(fixture)
        val target = File(dir, "output.jpg")
        target.writeText("OLD-GOOD")

        val outcome = ExportAtomicWriter.writeAtomically(
            target = target,
            expectedWidth = 37,
            expectedHeight = 19,
            encode = { temp ->
                fixture.copyTo(temp, overwrite = true)
                true
            }
        )
        assertTrue(outcome.committed)
        assertTrue(outcome.success)
        assertEquals(fixture.length(), outcome.bytesWritten)
        assertEquals(fixture.readBytes().toList(), target.readBytes().toList())
        assertNull(JpegOutputValidator.validate(target, 37, 19))
        assertTrue(listTemps(dir, target.name).isEmpty())
        assertNull(outcome.error)
    }

    @Test
    fun partialWriteFalseOrThrowNeverTouchesExistingOutput() {
        val dir = tempDir()
        val fixture = File(dir, "fixture.jpg")
        writeFixture(fixture)
        val target = File(dir, "keep.jpg")
        val oldBytes = "EXISTING-GOOD-FILM".toByteArray()
        target.writeBytes(oldBytes)

        val falseOutcome = ExportAtomicWriter.writeAtomically(
            target = target,
            expectedWidth = 37,
            expectedHeight = 19,
            encode = { temp ->
                temp.writeBytes(fixture.readBytes().copyOf(64))
                false
            }
        )
        assertFalse(falseOutcome.committed)
        assertEquals("ENCODE_FALSE", falseOutcome.error)
        assertArrayEqualsBytes(oldBytes, target.readBytes())
        assertTrue(listTemps(dir, target.name).isEmpty())

        val throwOutcome = ExportAtomicWriter.writeAtomically(
            target = target,
            expectedWidth = 37,
            expectedHeight = 19,
            encode = { temp ->
                temp.writeBytes(fixture.readBytes().copyOf(48))
                throw IllegalStateException("encoder exploded")
            }
        )
        assertFalse(throwOutcome.committed)
        assertEquals("ENCODE_THROW:IllegalStateException", throwOutcome.error)
        assertArrayEqualsBytes(oldBytes, target.readBytes())
        assertTrue(listTemps(dir, target.name).isEmpty())
    }

    @Test
    fun corruptTruncatedAndWrongSizeValidationPreserveExistingOutput() {
        val dir = tempDir()
        val fixture = File(dir, "fixture.jpg")
        writeFixture(fixture)
        val target = File(dir, "keep.jpg")
        val oldBytes = "OLDER-FINAL.jpg".toByteArray()
        target.writeBytes(oldBytes)

        val truncated = ExportAtomicWriter.writeAtomically(
            target = target,
            expectedWidth = 37,
            expectedHeight = 19,
            encode = { temp ->
                val bytes = fixture.readBytes()
                temp.writeBytes(bytes.copyOf(bytes.size - 10))
                true
            }
        )
        assertFalse(truncated.committed)
        assertTrue(truncated.error!!.startsWith("VALIDATION_FAILED"))
        assertArrayEqualsBytes(oldBytes, target.readBytes())
        assertTrue(listTemps(dir, target.name).isEmpty())

        val wrongDims = ExportAtomicWriter.writeAtomically(
            target = target,
            expectedWidth = 36,
            expectedHeight = 19,
            encode = { temp ->
                fixture.copyTo(temp, overwrite = true)
                true
            }
        )
        assertFalse(wrongDims.committed)
        assertTrue(wrongDims.error!!.contains("JPEG_DIMENSION_MISMATCH"))
        assertArrayEqualsBytes(oldBytes, target.readBytes())
        assertTrue(listTemps(dir, target.name).isEmpty())

        val notJpeg = ExportAtomicWriter.writeAtomically(
            target = target,
            expectedWidth = 37,
            expectedHeight = 19,
            encode = { temp ->
                temp.writeText("not a jpeg at all")
                true
            }
        )
        assertFalse(notJpeg.committed)
        assertTrue(notJpeg.error!!.startsWith("VALIDATION_FAILED"))
        assertArrayEqualsBytes(oldBytes, target.readBytes())
    }

    @Test
    fun cancellationBeforeDuringAndAfterEncodeNeverCommits() {
        val dir = tempDir()
        val fixture = File(dir, "fixture.jpg")
        writeFixture(fixture)
        val target = File(dir, "keep.jpg")
        val oldBytes = "GOOD-OLD.jpg".toByteArray()
        target.writeBytes(oldBytes)

        val before = ExportAtomicWriter.writeAtomically(
            target = target,
            cancelled = { true },
            encode = { temp -> fixture.copyTo(temp, overwrite = true); true }
        )
        assertFalse(before.committed)
        assertEquals("CANCELLED", before.error)
        assertArrayEqualsBytes(oldBytes, target.readBytes())

        val atomic = AtomicBoolean(false)
        val during = ExportAtomicWriter.writeAtomically(
            target = target,
            expectedWidth = 37,
            expectedHeight = 19,
            cancelled = { atomic.get() },
            encode = { temp ->
                fixture.copyTo(temp, overwrite = true)
                atomic.set(true)
                true
            }
        )
        assertFalse(during.committed)
        assertEquals("CANCELLED", during.error)
        assertArrayEqualsBytes(oldBytes, target.readBytes())
        assertTrue(listTemps(dir, target.name).isEmpty())

        var cancelled = false
        val afterValidation = ExportAtomicWriter.writeAtomically(
            target = target,
            expectedWidth = 37,
            expectedHeight = 19,
            cancelled = { cancelled },
            validate = { f ->
                cancelled = true
                JpegOutputValidator.validate(f, 37, 19)
            },
            encode = { temp -> fixture.copyTo(temp, overwrite = true); true }
        )
        assertFalse(afterValidation.committed)
        assertEquals("CANCELLED", afterValidation.error)
        assertArrayEqualsBytes(oldBytes, target.readBytes())
        assertTrue(listTemps(dir, target.name).isEmpty())
    }

    @Test
    fun nativeTempCommitAndPostProcessFailureAreAtomic() {
        val dir = tempDir()
        val fixture = File(dir, "fixture.jpg")
        writeFixture(fixture)
        val target = File(dir, "keep.jpg")
        val oldBytes = "ORIGINAL".toByteArray()
        target.writeBytes(oldBytes)

        val failedPost = File(dir, ".keep.jpg.native.tmp").apply { fixture.copyTo(this) }
        val bad = ExportAtomicWriter.commitExistingTemp(
            target = target,
            temp = failedPost,
            expectedWidth = 37,
            expectedHeight = 19,
            postProcess = { throw IllegalStateException("exif failed") }
        )
        assertFalse(bad.committed)
        assertEquals("POST_PROCESS_THROW:IllegalStateException", bad.error)
        assertArrayEqualsBytes(oldBytes, target.readBytes())
        assertFalse(failedPost.exists())

        val temp = File(dir, ".keep.jpg.native2.tmp").apply { fixture.copyTo(this) }
        val ok = ExportAtomicWriter.commitExistingTemp(
            target = target,
            temp = temp,
            expectedWidth = 37,
            expectedHeight = 19,
            postProcess = { f -> f.appendBytes(byteArrayOf()) }
        )
        assertTrue(ok.committed)
        assertEquals(fixture.readBytes().toList(), target.readBytes().toList())
        assertFalse(temp.exists())
        assertTrue(listTemps(dir, target.name).isEmpty())
    }

    private fun assertArrayEqualsBytes(expected: ByteArray, actual: ByteArray) {
        assertEquals(expected.toList(), actual.toList())
    }
}

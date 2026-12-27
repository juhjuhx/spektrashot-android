package com.spektrashoot.app

import com.spektrashoot.app.camera.FinderPolicy
import com.spektrashoot.app.library.RollTransfer
import java.io.File
import java.util.Base64
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class FilmR2Test {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun noInventedStopsOrLensProof() {
        assertEquals(emptyList<Float>(), FinderPolicy.stops(1f, 1f))
        assertEquals(listOf(1f, 1.5f, 2f, 2.7f), FinderPolicy.stops(1f, 2.7f))
        assertEquals(listOf(.7f, 1f, 1.5f, 2f, 3f, 5f, 10f), FinderPolicy.stops(.7f, 15f))
        assertTrue(FinderPolicy.describe("0", false, null, 2f).contains("裁切"))
        assertTrue(FinderPolicy.describe("0", true, null, 2f).contains("未確認"))
        assertTrue(FinderPolicy.describe("0", true, "3", 2f).contains("ID 3"))
        assertFalse(FinderPolicy.describe(null, true, "3", 2f).contains("3"))
    }

    private fun fixture(): RollTransfer.Strip {
        val frames = (1..2).map { n ->
            val original = temporary.newFile("frame$n.jpg")
            // Two synthetic 24×32 grayscale JPEG negatives, levels 120 and 230.
            val encoded = if (n == 1)
                "/9j/4AAQSkZJRgABAQAAAQABAAD/2wBDAAgGBgcGBQgHBwcJCQgKDBQNDAsLDBkSEw8UHRofHh0aHBwgJC4nICIsIxwcKDcpLDAxNDQ0Hyc5PTgyPC4zNDL/wAALCAAgABgBAREA/8QAFQABAQAAAAAAAAAAAAAAAAAAAAT/xAAUEAEAAAAAAAAAAAAAAAAAAAAA/9oACAEBAAA/AJwAAAf/2Q=="
            else
                "/9j/4AAQSkZJRgABAQAAAQABAAD/2wBDAAgGBgcGBQgHBwcJCQgKDBQNDAsLDBkSEw8UHRofHh0aHBwgJC4nICIsIxwcKDcpLDAxNDQ0Hyc5PTgyPC4zNDL/wAALCAAgABgBAREA/8QAFQABAQAAAAAAAAAAAAAAAAAAAAf/xAAUEAEAAAAAAAAAAAAAAAAAAAAA/9oACAEBAAA/ALMAAAD/2Q=="
            original.writeBytes(Base64.getDecoder().decode(encoded))
            RollTransfer.Frame(n, "photo-$n", n.toLong(),
                """{"recipeId":"r$n","iso":${100*n},"outputAspectRatio":"${if (n==1) "4:3" else "1:1"}","postPrintToneJson":"{}"}""",
                original, if (n == 2) original.copyTo(temporary.newFolder().resolve("p.jpg")) else null,
                if (n == 2) "developed_fast" else "raw_only")
        }
        return RollTransfer.Strip("test strip", "silver", 200, "35mm", 24, frames, "ARCHIVED", "print-1")
    }

    private fun store(strip: RollTransfer.Strip): File = temporary.newFile("strip.spkroll").also { file ->
        file.outputStream().buffered().use { RollTransfer.write(strip, it) }
    }

    @Test fun restoreTwoNegativesToFreshDirectoryWithDifferentSettings() {
        val expected = fixture()
        val data = store(expected)
        val empty = temporary.newFolder("new-workspace")
        val result = data.inputStream().buffered().use { RollTransfer.read(it, empty) }
        assertEquals(expected.copy(frames = emptyList()), result.copy(frames = emptyList()))
        assertEquals(2, result.frames.size)
        assertNotEquals(result.frames[0].recipe, result.frames[1].recipe)
        expected.frames.zip(result.frames).forEach { (before, after) ->
            assertEquals(before.copy(original = after.original, print = after.print), after)
            assertEquals(empty, after.original.parentFile)
            assertArrayEquals(before.original.readBytes(), after.original.readBytes())
            assertEquals(0xff, after.original.inputStream().use { it.read() })
            assertArrayEquals(before.print?.readBytes(), after.print?.readBytes())
        }
        assertThrows(IllegalArgumentException::class.java) { data.inputStream().use { RollTransfer.read(it, empty) } }
    }

    @Test fun rejectDamageAndMissingAssets() {
        val original = fixture()
        val data = store(original).readBytes()
        data[data.lastIndex] = (data.last() + 1).toByte()
        assertThrows(IllegalArgumentException::class.java) { RollTransfer.read(data.inputStream(), temporary.newFolder()) }
        assertThrows(java.io.EOFException::class.java) { RollTransfer.read(data.copyOf(60).inputStream(), temporary.newFolder()) }
        assertTrue(original.frames.first().original.delete())
        assertThrows(IllegalArgumentException::class.java) { RollTransfer.write(original, java.io.ByteArrayOutputStream()) }
    }
}

package com.spektrashoot.app.render

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import androidx.test.platform.app.InstrumentationRegistry
import com.spektrashoot.app.finish.MediaStorePublishCore
import com.spektrashoot.app.finish.MediaStoreSink
import com.spektrashoot.app.model.EngineType
import com.spektrashoot.app.model.FilmRecipe
import com.spektrashoot.app.model.FilmStockCatalogue
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * R9.9-G0 真機/模擬器匯出回歸（androidTest，本機未執行 → DEVICE_PENDING）。
 *
 * 直接跑正式 RenderCoordinator.renderExport 的 Android Bitmap/EXIF/原子寫入
 * 路徑：HP5 近灰階、Gold 暖色偏移、發布 URI 讀回等於已驗證成片、尺寸正確、
 * 失敗不發布、原片不被修改。
 */
class ExportP0InstrumentedTest {

    private val context: Context
        get() = InstrumentationRegistry.getInstrumentation().targetContext

    private class FileSink(private val storeDir: File) : MediaStoreSink {
        data class Entry(
            val displayName: String,
            val mimeType: String,
            val relativePath: String,
            val file: File,
            var published: Boolean = false,
        )

        val entries = mutableListOf<Entry>()
        var insertCalls = 0

        override fun insert(displayName: String, mimeType: String, relativePath: String): Any? {
            insertCalls++
            val dir = File(storeDir, relativePath).apply { mkdirs() }
            val entry = Entry(displayName, mimeType, relativePath, File(dir, displayName))
            entries += entry
            return entry
        }

        override fun openOutputStream(handle: Any): OutputStream? =
            try {
                FileOutputStream((handle as Entry).file)
            } catch (_: Throwable) {
                null
            }

        override fun publish(handle: Any): Boolean {
            (handle as Entry).published = true
            return true
        }

        override fun delete(handle: Any) {
            val entry = handle as Entry
            entries.remove(entry)
            entry.file.delete()
        }
    }

    private fun syntheticBitmap(width: Int = 48, height: Int = 32): Bitmap {
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val pixels = IntArray(width * height)
        for (y in 0 until height) {
            for (x in 0 until width) {
                val fx = x.toFloat() / (width - 1).coerceAtLeast(1)
                val fy = y.toFloat() / (height - 1).coerceAtLeast(1)
                val r = (40 + 190 * fx).toInt().coerceIn(0, 255)
                val g = (30 + 170 * fy).toInt().coerceIn(0, 255)
                val b = (200 - 150 * fx).toInt().coerceIn(0, 255)
                pixels[y * width + x] = Color.argb(255, r, g, b)
            }
        }
        bmp.setPixels(pixels, 0, width, 0, 0, width, height)
        bmp.recycle()
        return createRecycledReplacement(pixels, width, height)
    }

    private fun createRecycledReplacement(pixels: IntArray, width: Int, height: Int): Bitmap {
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        bmp.setPixels(pixels, 0, width, 0, 0, width, height)
        return bmp
    }

    private fun writePng(bmp: Bitmap, file: File) {
        FileOutputStream(file).use { out ->
            assertTrue("PNG compress must succeed", bmp.compress(Bitmap.CompressFormat.PNG, 100, out))
        }
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        digest.update(file.readBytes())
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun recipeFor(stockId: String, strength: Float): FilmRecipe {
        val stock = FilmStockCatalogue.byId(stockId)
            ?: throw AssertionError("missing stock $stockId")
        return FilmRecipe.defaultFor(stock).copy(
            filmProfileId = stockId,
            filmStrength = strength,
            engineType = EngineType.FAST,
        )
    }

    private fun renderExportBlocking(
        source: File,
        recipe: FilmRecipe,
        output: File,
    ): Pair<Boolean, String?> {
        val coordinator = RenderCoordinator(context)
        val latch = CountDownLatch(1)
        var ok = false
        var err: String? = null
        coordinator.renderExport(source, recipe, output) { success, _, _, error, _ ->
            ok = success
            err = error
            latch.countDown()
        }
        assertTrue("renderExport callback timeout", latch.await(180, TimeUnit.SECONDS))
        coordinator.shutdown()
        return ok to err
    }

    @Test
    fun fastExportHp5AndGoldProduceVerifiedPublishablePixels() {
        val root = File(context.cacheDir, "g0_android_${System.nanoTime()}").apply { mkdirs() }
        try {
            val width = 48
            val height = 32
            val srcBitmap = syntheticBitmap(width, height)
            val original = File(root, "original.png")
            writePng(srcBitmap, original)
            srcBitmap.recycle()
            val originalSha = sha256(original)
            val originalDecoded = BitmapFactory.decodeFile(original.absolutePath)
            assertNotNull(originalDecoded)
            assertEquals(width, originalDecoded!!.width)
            assertEquals(height, originalDecoded.height)

            // HP5：正式 FAST 匯出 → 黑白、像素與原片不同、尺寸正確、MediaStore 發布讀回一致。
            val hp5Out = File(root, "hp5.jpg")
            val (hp5Ok, hp5Err) = renderExportBlocking(original, recipeFor("ilford_hp5_plus_400", 1f), hp5Out)
            assertTrue("HP5 export failed: $hp5Err", hp5Ok)
            assertTrue(hp5Out.isFile && hp5Out.length() > 0)
            val hp5Decoded = BitmapFactory.decodeFile(hp5Out.absolutePath)
            assertNotNull(hp5Decoded)
            assertEquals(width, hp5Decoded!!.width)
            assertEquals(height, hp5Decoded.height)
            var spreadSum = 0L
            var diffSum = 0L
            for (y in 0 until height) {
                for (x in 0 until width) {
                    val c = hp5Decoded.getPixel(x, y)
                    val r = Color.red(c); val g = Color.green(c); val b = Color.blue(c)
                    spreadSum += (maxOf(r, g, b) - minOf(r, g, b))
                    val o = originalDecoded.getPixel(x, y)
                    diffSum += kotlin.math.abs(r - Color.red(o)) +
                        kotlin.math.abs(g - Color.green(o)) +
                        kotlin.math.abs(b - Color.blue(o))
                }
            }
            val meanSpread = spreadSum.toDouble() / (width * height)
            val meanDiff = diffSum.toDouble() / (width * height * 3)
            assertTrue("HP5 must be near B&W, mean spread=$meanSpread", meanSpread < 8.0)
            assertTrue("HP5 export must differ from original, mean diff=$meanDiff", meanDiff > 1.5)

            val storeDir = File(root, "store").apply { mkdirs() }
            val cacheDir = File(root, "cache").apply { mkdirs() }
            val sink = FileSink(storeDir)
            val publish = MediaStorePublishCore.publish(
                sourceFile = hp5Out,
                displayName = "SpektraShot_hp5_${System.nanoTime()}.jpg",
                mimeType = "image/jpeg",
                cacheDir = cacheDir,
                sink = sink,
                transform = null,
                isActive = { true },
                isDng = false,
                supportsPendingPublish = true,
            )
            assertTrue("MediaStore publish failed: ${publish.reason}", publish.success)
            val entry = sink.entries.single()
            assertTrue(entry.published)
            assertTrue("published bytes equal verified export bytes",
                entry.file.readBytes().contentEquals(hp5Out.readBytes()))
            val publishedDecoded = BitmapFactory.decodeFile(entry.file.absolutePath)
            assertNotNull(publishedDecoded)
            assertEquals(width, publishedDecoded!!.width)
            assertEquals(height, publishedDecoded.height)
            assertFalse("mediastore_tmp must be cleaned", File(cacheDir, "mediastore_tmp").exists())

            // Gold：暖色/亮度偏移，且原片不被修改。
            val goldOut = File(root, "gold.jpg")
            val (goldOk, goldErr) = renderExportBlocking(original, recipeFor("kodak_gold_200", 0.85f), goldOut)
            assertTrue("Gold export failed: $goldErr", goldOk)
            val goldDecoded = BitmapFactory.decodeFile(goldOut.absolutePath)
            assertNotNull(goldDecoded)
            assertEquals(width, goldDecoded!!.width)
            assertEquals(height, goldDecoded.height)
            var origWarm = 0.0
            var goldWarm = 0.0
            for (y in 0 until height) {
                for (x in 0 until width) {
                    val oc = originalDecoded.getPixel(x, y)
                    val gc = goldDecoded.getPixel(x, y)
                    origWarm += Color.red(oc) - Color.blue(oc)
                    goldWarm += Color.red(gc) - Color.blue(gc)
                }
            }
            assertTrue(
                "Gold must alter color/luminance (origWarm=$origWarm goldWarm=$goldWarm)",
                kotlin.math.abs(goldWarm - origWarm) > width * height * 1.0
            )
            assertEquals("original file must stay unchanged", originalSha, sha256(original))

            // 缺 profile：預檢失敗、不建立輸出、不發布。
            val missingOut = File(root, "missing.jpg")
            val missingRecipe = recipeFor("kodak_gold_200", 1f).copy(
                filmProfileId = "no_such_native_profile_g0",
                engineType = EngineType.FAST,
            )
            val (missingOk, missingErr) = renderExportBlocking(original, missingRecipe, missingOut)
            assertFalse(missingOk)
            assertTrue(missingErr!!.startsWith("FILM_PRESET_UNAVAILABLE:"))
            assertFalse(missingOut.exists())
            assertTrue("no additional MediaStore inserts", sink.insertCalls == 1)
        } finally {
            root.deleteRecursively()
        }
    }
}

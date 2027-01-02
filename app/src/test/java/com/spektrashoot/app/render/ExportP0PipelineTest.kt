package com.spektrashoot.app.render

import com.spektrashoot.app.finish.MediaStorePublishCore
import com.spektrashoot.app.finish.MediaStoreSink
import com.spektrashoot.app.library.DevelopmentStatusPolicy
import com.spektrashoot.app.model.EngineType
import com.spektrashoot.app.model.FilmPreset
import com.spektrashoot.app.model.FilmRecipe
import com.spektrashoot.app.model.FilmStockCatalogue
import com.spektrashoot.app.ui.state.ExportCallbackPolicy
import com.spektrashoot.app.ui.state.canonicalRecipeDigest
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * r2 P0 匯出回歸測試（G0）。
 *
 * 合成原圖含色塊、灰階、膚色；同一個 photoId 比對：
 *  原片 PNG bytes / 暗房預覽矩陣（GlesFilmRenderer 使用的同一份
 *  FilmPreviewMatrix）/ FAST renderExport 成片檔 / MediaStore 發布後重新解碼。
 *
 * 容差定義：
 *  - 預覽矩陣用 Float 4x5，FAST 用 normalized 3x3，數學上等價；預覽以
 *    roundToInt 實作與 Android ColorMatrix 最多差 1 LSB。
 *  - 成片是 JPEG q95：解碼後與矩陣輸出的差異主要來自 JPEG 量化/色度抽樣，
 *    以 meanAbs <= 6、maxAbs <= 60 為合理容差；MediaStore 是位元組複製，解碼像素
 *    必須與已驗證成片「完全相等」（容差 0）。
 *  - 正式 FAST 路徑直接執行 RenderCoordinator.renderExport（注入 JVM ImageIO
 *    encode/decode io），不是只測 FastExportFileRenderer。
 *  - SPECTRAL_FULL 的 Vulkan 像素輸出在 JVM 無硬體，標記 DEVICE_PENDING；
 *    JVM 驗證 route/preflight/fallback 誠實性與 FAST 全鏈路。
 */
class ExportP0PipelineTest {

    private val photoId = "synthetic-photo-shared-001"

    private fun repoFile(path: String): String {
        val candidates = listOf(path, "../$path", "../../$path")
        return candidates.firstOrNull { File(it).isFile }?.let { File(it).readText() }
            ?: throw AssertionError("$path not found from ${File(".").absolutePath}")
    }

    private class FileSink(private val storeDir: File) : MediaStoreSink {
        data class Entry(
            val id: Long,
            val displayName: String,
            val mimeType: String,
            val relativePath: String,
            val file: File,
            var published: Boolean = false
        )

        private var nextId = 1L
        val entries = mutableListOf<Entry>()
        var insertCalls = 0

        override fun insert(displayName: String, mimeType: String, relativePath: String): Any? {
            insertCalls++
            val dir = File(storeDir, relativePath).apply { mkdirs() }
            val entry = Entry(
                id = nextId++,
                displayName = displayName,
                mimeType = mimeType,
                relativePath = relativePath,
                file = File(dir, displayName)
            )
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
            val entry = handle as Entry
            entry.published = true
            return true
        }

        override fun delete(handle: Any) {
            val entry = handle as Entry
            entries.remove(entry)
            entry.file.delete()
        }
    }

    private class FailingPublishSink(storeDir: File) : MediaStoreSink {
        val delegate = FileSink(storeDir)
        override fun insert(displayName: String, mimeType: String, relativePath: String): Any? =
            delegate.insert(displayName, mimeType, relativePath)

        override fun openOutputStream(handle: Any): OutputStream? =
            delegate.openOutputStream(handle)

        override fun publish(handle: Any): Boolean = false
        override fun delete(handle: Any) = delegate.delete(handle)
    }

    private fun syntheticPixels(width: Int = 32, height: Int = 24): IntArray {
        // 合成彩色色卡：三條帶（高飽和彩色 / 灰階 / 膚色）以平滑梯度變化。
        // 平滑過渡避免 4:2:0 色度抽樣在尖銳色塊邊緣造成不合理 max 差異，
        // 同時保留足夠色彩/亮度跨度讓 HP5 灰階與 Gold 暖色偏移可被實測。
        val colorBlocks = intArrayOf(
            0xFFDC281E.toInt(), // red
            0xFF28BE3C.toInt(), // green
            0xFF1E3CDC.toInt(), // blue
            0xFFE6DC28.toInt()  // yellow
        )
        val skinBlocks = intArrayOf(
            0xFFEBBEA0.toInt(), // skin light
            0xFFC89678.toInt(), // skin mid
            0xFFA06E50.toInt(), // skin tan
            0xFF78503C.toInt()  // skin shadow
        )
        fun blend(a: Int, b: Int, t: Float): Int {
            val f = t.coerceIn(0f, 1f)
            val ar = (a ushr 16) and 0xFF
            val ag = (a ushr 8) and 0xFF
            val ab = a and 0xFF
            val br = (b ushr 16) and 0xFF
            val bg = (b ushr 8) and 0xFF
            val bb = b and 0xFF
            val r = (ar + (br - ar) * f + 0.5f).toInt().coerceIn(0, 255)
            val g = (ag + (bg - ag) * f + 0.5f).toInt().coerceIn(0, 255)
            val bl = (ab + (bb - ab) * f + 0.5f).toInt().coerceIn(0, 255)
            return (0xFF shl 24) or (r shl 16) or (g shl 8) or bl
        }
        fun ramp(palette: IntArray, fx: Float): Int {
            val pos = fx * palette.size
            val idx = pos.toInt().coerceIn(0, palette.size - 1)
            val t = (pos - idx).coerceIn(0f, 1f)
            return blend(palette[idx], palette[(idx + 1) % palette.size], t)
        }
        val out = IntArray(width * height)
        for (y in 0 until height) {
            for (x in 0 until width) {
                val fx = if (width <= 1) 0f else x.toFloat() / (width - 1).toFloat()
                val band = (y * 3) / height
                out[y * width + x] = when (band) {
                    0 -> ramp(colorBlocks, fx)
                    1 -> {
                        val g = (32 + (224 - 32) * fx + 0.5f).toInt().coerceIn(0, 255)
                        (0xFF shl 24) or (g shl 16) or (g shl 8) or g
                    }
                    else -> ramp(skinBlocks, fx)
                }
            }
        }
        return out
    }


    // Android unit-test compile classpath 不暴露 java.desktop，但 JVM 執行時 JDK 有
    // ImageIO。以反射呼叫真正的 JPEG/PNG 編解碼器，確保測試解的是實際 bytes。
    private val bufferedImageClass = Class.forName("java.awt.image.BufferedImage")
    private val renderedImageClass = Class.forName("java.awt.image.RenderedImage")
    private val imageIoClass = Class.forName("javax.imageio.ImageIO")

    private fun newImage(width: Int, height: Int, argb: Boolean): Any {
        val ctor = bufferedImageClass.getConstructor(
            Int::class.javaPrimitiveType,
            Int::class.javaPrimitiveType,
            Int::class.javaPrimitiveType
        )
        // BufferedImage.TYPE_INT_ARGB = 2, TYPE_INT_RGB = 1
        return ctor.newInstance(width, height, if (argb) 2 else 1)
    }

    private fun writeImage(pixels: IntArray, width: Int, height: Int, file: File, format: String, argb: Boolean) {
        val img = newImage(width, height, argb)
        val setRgb = bufferedImageClass.getMethod(
            "setRGB",
            Int::class.javaPrimitiveType,
            Int::class.javaPrimitiveType,
            Int::class.javaPrimitiveType,
            Int::class.javaPrimitiveType,
            IntArray::class.java,
            Int::class.javaPrimitiveType,
            Int::class.javaPrimitiveType
        )
        setRgb.invoke(img, 0, 0, width, height, pixels, 0, width)
        val write = imageIoClass.getMethod(
            "write",
            renderedImageClass,
            String::class.java,
            File::class.java
        )
        val ok = write.invoke(null, img, format, file) as Boolean
        assertTrue("ImageIO.write($format) failed", ok)
    }

    private fun writePng(pixels: IntArray, width: Int, height: Int, file: File) {
        writeImage(pixels, width, height, file, "png", argb = true)
    }

    private fun encodeImageWithQuality(img: Any, file: File, quality: Float) {
        val iioImageClass = Class.forName("javax.imageio.IIOImage")
        val imageWriteParamClass = Class.forName("javax.imageio.ImageWriteParam")
        val imageWriterClass = Class.forName("javax.imageio.ImageWriter")
        val imageOutputStreamClass = Class.forName("javax.imageio.stream.ImageOutputStream")
        val metadataClass = Class.forName("javax.imageio.metadata.IIOMetadata")
        val fileImageOutputStreamClass = Class.forName("javax.imageio.stream.FileImageOutputStream")
        val writers = imageIoClass
            .getMethod("getImageWritersByFormatName", String::class.java)
            .invoke(null, "jpeg") as Iterator<*>
        val writer = writers.next() ?: throw AssertionError("no JPEG ImageWriter")
        val param = imageWriterClass.getMethod("getDefaultWriteParam").invoke(writer)
        imageWriteParamClass.getMethod("setCompressionMode", Int::class.javaPrimitiveType)
            .invoke(param, 2) // ImageWriteParam.MODE_EXPLICIT
        imageWriteParamClass.getMethod("setCompressionQuality", Float::class.javaPrimitiveType)
            .invoke(param, quality)
        val iioImage = iioImageClass.getConstructor(
            renderedImageClass, java.util.List::class.java, metadataClass
        ).newInstance(img, null, null)
        val out = fileImageOutputStreamClass.getConstructor(File::class.java).newInstance(file)
        try {
            imageWriterClass.getMethod("setOutput", Any::class.java).invoke(writer, out)
            imageWriterClass.getMethod("write", metadataClass, iioImageClass, imageWriteParamClass)
                .invoke(writer, null, iioImage, param)
        } finally {
            try {
                imageWriterClass.getMethod("dispose").invoke(writer)
            } catch (_: Throwable) {
            }
            try {
                out.javaClass.getMethod("close").invoke(out)
            } catch (_: Throwable) {
            }
        }
    }

    private fun setImageRgb(img: Any, pixels: IntArray, width: Int, height: Int) {
        val setRgb = bufferedImageClass.getMethod(
            "setRGB",
            Int::class.javaPrimitiveType,
            Int::class.javaPrimitiveType,
            Int::class.javaPrimitiveType,
            Int::class.javaPrimitiveType,
            IntArray::class.java,
            Int::class.javaPrimitiveType,
            Int::class.javaPrimitiveType
        )
        setRgb.invoke(img, 0, 0, width, height, pixels, 0, width)
    }

    private fun writeJpeg(pixels: IntArray, width: Int, height: Int, file: File, quality: Float = 0.95f) {
        val img = newImage(width, height, argb = false)
        setImageRgb(img, pixels, width, height)
        encodeImageWithQuality(img, file, quality)
    }

    private data class DecodedImage(val width: Int, val height: Int, val pixels: IntArray)

    private fun decodeImage(file: File): DecodedImage? {
        val read = imageIoClass.getMethod("read", File::class.java)
        val img = read.invoke(null, file) ?: return null
        val w = bufferedImageClass.getMethod("getWidth").invoke(img) as Int
        val h = bufferedImageClass.getMethod("getHeight").invoke(img) as Int
        val out = IntArray(w * h)
        val getRgb = bufferedImageClass.getMethod(
            "getRGB",
            Int::class.javaPrimitiveType,
            Int::class.javaPrimitiveType,
            Int::class.javaPrimitiveType,
            Int::class.javaPrimitiveType,
            IntArray::class.java,
            Int::class.javaPrimitiveType,
            Int::class.javaPrimitiveType
        )
        getRgb.invoke(img, 0, 0, w, h, out, 0, w)
        return DecodedImage(w, h, out)
    }

    private fun decodeArgb(file: File): IntArray {
        val decoded = decodeImage(file)
        assertNotNull("ImageIO must decode ${file.absolutePath}", decoded)
        return decoded!!.pixels
    }

    private fun legacyDecodeArgb(file: File): IntArray {
        val read = imageIoClass.getMethod("read", File::class.java)
        val img = read.invoke(null, file)
        assertNotNull("ImageIO must decode ${file.absolutePath}", img)
        val w = bufferedImageClass.getMethod("getWidth").invoke(img) as Int
        val h = bufferedImageClass.getMethod("getHeight").invoke(img) as Int
        val out = IntArray(w * h)
        val getRgb = bufferedImageClass.getMethod(
            "getRGB",
            Int::class.javaPrimitiveType,
            Int::class.javaPrimitiveType,
            Int::class.javaPrimitiveType,
            Int::class.javaPrimitiveType,
            IntArray::class.java,
            Int::class.javaPrimitiveType,
            Int::class.javaPrimitiveType
        )
        getRgb.invoke(img, 0, 0, w, h, out, 0, w)
        return out
    }

    private inner class JvmExportIo(
        private val onEncode: ((IntArray, Int, Int, File) -> Boolean)? = null,
        private val validateOverride: ((File, Int, Int) -> String?)? = null
    ) : RenderExportIo {
        var decodeCalls = 0
        var encodeCalls = 0
        var postProcessCalls = 0
        var validateCalls = 0
        var postProcessedFile: File? = null

        override fun decodePixels(sourceFile: File): ExportPixelDecode {
            decodeCalls++
            return try {
                val decoded = decodeImage(sourceFile)
                    ?: return ExportPixelDecode(0, 0, null, 0, 0, false, "DECODE_FAILED")
                ExportPixelDecode(
                    width = decoded.width,
                    height = decoded.height,
                    pixels = decoded.pixels,
                    sourceWidth = decoded.width,
                    sourceHeight = decoded.height,
                    downsampled = false,
                    reason = null
                )
            } catch (t: Throwable) {
                ExportPixelDecode(0, 0, null, 0, 0, false, "DECODE_EXCEPTION:${t.javaClass.simpleName}")
            }
        }

        override fun encodeJpeg(pixels: IntArray, width: Int, height: Int, file: File): Boolean {
            encodeCalls++
            onEncode?.let { return it(pixels, width, height, file) }
            return try {
                val img = newImage(width, height, argb = false)
                setImageRgb(img, pixels, width, height)
                encodeImageWithQuality(img, file, 0.95f)
                file.isFile && file.length() > 0L
            } catch (_: Throwable) {
                false
            }
        }

        override fun postProcess(sourceFile: File, outputFile: File) {
            postProcessCalls++
            postProcessedFile = outputFile
        }

        override fun validate(file: File, width: Int, height: Int): String? {
            validateCalls++
            validateOverride?.let { return it(file, width, height) }
            return JpegOutputValidator.validate(file, width, height)
        }

        override fun deliver(block: () -> Unit) {
            block()
        }
    }

    private data class ExportCallback(
        val success: Boolean,
        val engine: EngineType,
        val error: String?,
        val tier: RenderCoordinator.RenderTier,
        val elapsedMs: Long
    )

    private fun runProductionExport(
        sourceFile: File,
        recipe: FilmRecipe,
        outputFile: File,
        io: JvmExportIo
    ): Pair<ExportCallback, RenderCoordinator> {
        val coordinator = RenderCoordinator(io)
        val latch = CountDownLatch(1)
        var callback: ExportCallback? = null
        coordinator.renderExport(sourceFile, recipe, outputFile) { success, engine, elapsed, error, tier ->
            callback = ExportCallback(success, engine, error, tier, elapsed)
            latch.countDown()
        }
        val completed = latch.await(20, TimeUnit.SECONDS)
        coordinator.shutdown()
        coordinator.awaitTermination(5000)
        assertTrue("renderExport callback timeout", completed)
        return callback!! to coordinator
    }

    private fun meanAbsDiff(a: IntArray, b: IntArray): Double {
        assertEquals(a.size, b.size)
        var sum = 0L
        for (i in a.indices) {
            val pa = a[i]
            val pb = b[i]
            sum += abs(((pa ushr 16) and 0xFF) - ((pb ushr 16) and 0xFF))
            sum += abs(((pa ushr 8) and 0xFF) - ((pb ushr 8) and 0xFF))
            sum += abs((pa and 0xFF) - (pb and 0xFF))
        }
        return sum.toDouble() / (a.size * 3)
    }

    private fun maxAbsDiff(a: IntArray, b: IntArray): Int {
        assertEquals(a.size, b.size)
        var max = 0
        for (i in a.indices) {
            val pa = a[i]
            val pb = b[i]
            max = maxOf(
                max,
                abs(((pa ushr 16) and 0xFF) - ((pb ushr 16) and 0xFF)),
                abs(((pa ushr 8) and 0xFF) - ((pb ushr 8) and 0xFF)),
                abs((pa and 0xFF) - (pb and 0xFF))
            )
        }
        return max
    }

    private fun meanChannel(pixels: IntArray, shift: Int): Double =
        pixels.sumOf { ((it ushr shift) and 0xFF).toLong() }.toDouble() / pixels.size

    private fun maxChannelSpread(pixels: IntArray): Int {
        var max = 0
        for (p in pixels) {
            val r = (p ushr 16) and 0xFF
            val g = (p ushr 8) and 0xFF
            val b = p and 0xFF
            max = maxOf(max, maxOf(r, g, b) - minOf(r, g, b))
        }
        return max
    }

    private fun meanChannelSpread(pixels: IntArray): Double {
        var sum = 0L
        for (p in pixels) {
            val r = (p ushr 16) and 0xFF
            val g = (p ushr 8) and 0xFF
            val b = p and 0xFF
            sum += maxOf(r, g, b) - minOf(r, g, b)
        }
        return sum.toDouble() / pixels.size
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
            engineType = EngineType.FAST
        )
    }

    private fun runFastPipeline(
        stockId: String,
        strength: Float,
        root: File
    ) {
        val width = 32
        val height = 24
        val sourcePixels = syntheticPixels(width, height)
        val originalFile = File(root, "${photoId}_original.png")
        writePng(sourcePixels, width, height, originalFile)
        val originalSha = sha256(originalFile)
        val originalDecoded = decodeArgb(originalFile)
        assertEquals(width * height, originalDecoded.size)

        val recipe = recipeFor(stockId, strength)
        val recipeDigest = canonicalRecipeDigest(recipe)
        val preflight = FilmExportPreflight.evaluate(recipe.filmProfileId, recipe.filmStrength)
        assertTrue("preflight must allow $stockId: ${preflight.failureReason}", preflight.allowed)
        val preset = preflight.preset!!
        assertEquals(FilmApplyStatus.APPLIED, FilmMatrixMath.classify(preset.matrix, strength).status)

        // 暗房預覽（GlesFilmRenderer 使用的同一份 4x5 矩陣；Canvas 在實機執行）
        val previewMatrix = FilmPreviewMatrix.colorMatrix4x5(preset.matrix, strength)
        val previewPixels = FilmPreviewMatrix.applyColorMatrix4x5ToArgb(originalDecoded, previewMatrix)

        // 正式生產 FAST 匯出 caller：RenderCoordinator.renderExport → 共用
        // writeProcessed（FastFilmProcessor pixels + encode Boolean + 原子提交）。
        val exportFile = File(root, "${photoId}_${stockId}_export.jpg")
        val io = JvmExportIo()
        val (callback, coordinator) = runProductionExport(originalFile, recipe, exportFile, io)
        assertTrue("FAST export must succeed: ${callback.error}", callback.success)
        assertEquals(EngineType.FAST, callback.engine)
        assertEquals(RenderCoordinator.RenderTier.FAST, callback.tier)
        assertNull(callback.error)
        assertEquals(1, io.decodeCalls)
        assertEquals(1, io.encodeCalls)
        assertEquals(1, io.postProcessCalls)
        assertTrue("production validate hook must run", io.validateCalls >= 1)
        assertNotNull("postProcess must run before commit", io.postProcessedFile)
        assertEquals(exportFile.parentFile.absoluteFile, io.postProcessedFile?.parentFile?.absoluteFile)
        assertTrue(
            "postProcess must receive same-directory temp before atomic move",
            io.postProcessedFile!!.name.startsWith(".${exportFile.name}.")
        )
        assertEquals(EngineType.FAST, coordinator.stats.lastEngine)
        assertEquals(RenderCoordinator.RenderTier.FAST, coordinator.stats.lastTier)
        assertTrue(exportFile.isFile && exportFile.length() > 0)
        assertNull(
            "atomic writer must validate dimensions",
            JpegOutputValidator.validate(exportFile, width, height)
        )
        val decodedExport = decodeImage(exportFile)
        assertNotNull("export bytes must decode", decodedExport)
        assertEquals(width, decodedExport!!.width)
        assertEquals(height, decodedExport.height)
        val exportDecoded = decodedExport.pixels

        val expectedExport = FastFilmProcessor.process(
            originalDecoded, width, height, preset, strength
        )
        assertEquals(FilmApplyStatus.APPLIED, expectedExport.status)
        val expectedPixels = expectedExport.pixels!!

        // 原片沒有被匯出流程改壞
        assertEquals(originalSha, sha256(originalFile))

        // 預覽/匯出必須真的偏離原片（非中性）
        val previewDiff = meanAbsDiff(previewPixels, originalDecoded)
        val exportDiff = meanAbsDiff(exportDecoded, originalDecoded)
        assertTrue("$stockId preview must differ from original (diff=$previewDiff)", previewDiff > 1.5)
        assertTrue("$stockId export must differ from original (diff=$exportDiff)", exportDiff > 1.5)

        // 預覽矩陣與 FAST 矩陣理論一致；JPEG q95 解碼誤差在合理容差內。
        val previewVsExportMean = meanAbsDiff(previewPixels, exportDecoded)
        val previewVsExportMax = maxAbsDiff(previewPixels, exportDecoded)
        val expectedVsExportMean = meanAbsDiff(expectedPixels, exportDecoded)
        val expectedVsExportMax = maxAbsDiff(expectedPixels, exportDecoded)
        assertTrue("preview/export mean diff $previewVsExportMean", previewVsExportMean <= 6.0)
        assertTrue("preview/export max diff $previewVsExportMax", previewVsExportMax <= 60)
        assertTrue("expected/export mean diff $expectedVsExportMean", expectedVsExportMean <= 6.0)
        assertTrue("expected/export max diff $expectedVsExportMax", expectedVsExportMax <= 60)
        // 原片與成片像素必須真的不同（HP5 近灰階 / Gold 亮度色彩差）
        assertTrue(
            "$stockId exported pixels must differ from original",
            maxAbsDiff(exportDecoded, originalDecoded) > 12
        )

        // 配方特性：HP5 為黑白、Gold 為暖色偏
        if (stockId == "ilford_hp5_plus_400") {
            val spread = meanChannelSpread(exportDecoded)
            val maxSpread = maxChannelSpread(exportDecoded)
            assertTrue("HP5 export must be B&W (mean spread=$spread)", spread < 4.0)
            assertTrue("HP5 export max channel spread=$maxSpread", maxSpread <= 20)
        }
        if (stockId == "kodak_gold_200") {
            val originalWarmth = meanChannel(originalDecoded, 16) - meanChannel(originalDecoded, 0)
            val exportWarmth = meanChannel(exportDecoded, 16) - meanChannel(exportDecoded, 0)
            assertTrue(
                "Gold must warm the image (orig=$originalWarmth, export=$exportWarmth)",
                exportWarmth > originalWarmth + 2.0
            )
        }

        // MediaStore 發布：真實檔案 sink，驗證 transform 後發布與重新解碼像素
        val storeDir = File(root, "mediastore").apply { mkdirs() }
        val cacheDir = File(root, "cache").apply { mkdirs() }
        val sink = FileSink(storeDir)
        val publish = MediaStorePublishCore.publish(
            sourceFile = exportFile,
            displayName = "SpektraShot_${stockId}_${photoId}.jpg",
            mimeType = "image/jpeg",
            cacheDir = cacheDir,
            sink = sink,
            transform = null,
            isActive = { true },
            isDng = false,
            supportsPendingPublish = true
        )
        assertTrue("publish must succeed: ${publish.reason}", publish.success)
        assertEquals(1, sink.entries.size)
        val entry = sink.entries.single()
        assertTrue(entry.published)
        assertEquals("Pictures/SpektraShot", entry.relativePath)
        assertEquals("image/jpeg", entry.mimeType)
        assertTrue(entry.file.isFile)

        // 重新開啟 MediaStore entry：bytes 與已驗證成片完全相同
        assertTrue(
            "MediaStore bytes must equal verified export bytes",
            entry.file.readBytes().contentEquals(exportFile.readBytes())
        )
        val mediaStoreDecoded = decodeArgb(entry.file)
        assertTrue(
            "MediaStore decoded pixels must equal verified export pixels",
            maxAbsDiff(mediaStoreDecoded, exportDecoded) == 0
        )
        assertEquals(0.0, meanAbsDiff(mediaStoreDecoded, exportDecoded), 0.0)

        // 可追溯證據（不宣稱實機 FULL）
        println(
            "EXPORT_P0_EVIDENCE photoId=$photoId stock=$stockId recipeDigest=$recipeDigest " +
                "engine=FAST tier=FAST size=${width}x${height} colorspace=ARGB_8888/sRGB " +
                "originalSha=${originalSha.take(16)} exportSha=${sha256(exportFile).take(16)} " +
                "mediaStoreSha=${sha256(entry.file).take(16)} " +
                "previewVsOrigMean=$previewDiff exportVsOrigMean=$exportDiff " +
                "previewVsExportMean=$previewVsExportMean max=$previewVsExportMax " +
                "expectedVsExportMean=$expectedVsExportMean max=$expectedVsExportMax " +
                "mediaStoreMax=${maxAbsDiff(mediaStoreDecoded, exportDecoded)}"
        )
    }

    @Test
    fun fastHp5ExportMatchesPreviewAndMediaStoreDecodedPixels() {
        val root = File(System.getProperty("java.io.tmpdir"), "export_p0_hp5_${System.nanoTime()}").apply { mkdirs() }
        try {
            runFastPipeline("ilford_hp5_plus_400", 1.0f, root)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun fastGoldWithNonZeroStrengthMatchesPreviewAndMediaStoreDecodedPixels() {
        val root = File(System.getProperty("java.io.tmpdir"), "export_p0_gold_${System.nanoTime()}").apply { mkdirs() }
        try {
            runFastPipeline("kodak_gold_200", 0.85f, root)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun missingProfileIdentityAndFailedTransformsNeverPublishOriginal() {
        val root = File(System.getProperty("java.io.tmpdir"), "export_p0_fail_${System.nanoTime()}").apply { mkdirs() }
        try {
            val width = 32
            val height = 24
            val pixels = syntheticPixels(width, height)
            val outputFile = File(root, "out.jpg")

            // 缺 profile：預檢拒絕，FAST renderer 不編碼、不建立輸出檔
            val missing = FilmExportPreflight.evaluate("no_such_film_profile", 1.0f)
            assertFalse(missing.allowed)
            assertTrue(missing.failureReason!!.startsWith("FILM_PRESET_UNAVAILABLE:"))
            var encodeCalls = 0
            val missingRender = FastExportFileRenderer.render(
                pixels, width, height, preset = null, customStrength = 1.0f, outputFile = outputFile,
                encode = { _, _, _, _ -> encodeCalls++; true }
            )
            assertFalse(missingRender.success)
            assertEquals(FilmApplyStatus.FAILED, missingRender.status)
            assertEquals(0, encodeCalls)
            assertFalse(outputFile.exists())

            // 強度 0 / 恆等矩陣：非中性配方誤走 identity 必須拒絕
            val zero = FilmExportPreflight.evaluate("ilford_hp5_plus_400", 0.0f)
            assertFalse(zero.allowed)
            assertTrue(zero.failureReason!!.startsWith("FILM_IDENTITY:"))
            val hp5Preset = FilmPresetResolver.resolve("ilford_hp5_plus_400").preset!!
            val zeroRender = FastExportFileRenderer.render(
                pixels, width, height, preset = hp5Preset, customStrength = 0.0f, outputFile = outputFile,
                encode = { _, _, _, _ -> encodeCalls++; true }
            )
            assertFalse(zeroRender.success)
            assertEquals(FilmApplyStatus.IDENTITY, zeroRender.status)
            assertEquals(0, encodeCalls)
            assertFalse(outputFile.exists())

            val identityPreset = hp5Preset.copy(
                matrix = floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f)
            )
            val identityRender = FastExportFileRenderer.render(
                pixels, width, height, preset = identityPreset, customStrength = 1.0f, outputFile = outputFile,
                encode = { _, _, _, _ -> encodeCalls++; true }
            )
            assertFalse(identityRender.success)
            assertEquals(FilmApplyStatus.IDENTITY, identityRender.status)
            assertEquals(0, encodeCalls)

            // transform 失敗 / 例外：不得 insert / 發布任何 MediaStore entry，source 原檔不變
            val validSource = File(root, "valid_source.jpg")
            writeJpeg(pixels, width, height, validSource, 0.95f)
            val sourceBytesBefore = validSource.readBytes()
            val sinkDir = File(root, "store").apply { mkdirs() }
            val cacheDir = File(root, "cache").apply { mkdirs() }
            val sink = FileSink(sinkDir)

            val failedTransform = MediaStorePublishCore.publish(
                validSource, "fail.jpg", "image/jpeg", cacheDir, sink,
                transform = { false }, isActive = { true },
                supportsPendingPublish = true
            )
            assertFalse(failedTransform.success)
            assertEquals("TRANSFORM_FAILED", failedTransform.reason)
            assertTrue(sink.entries.isEmpty())
            assertEquals(0, sink.insertCalls)
            assertTrue(validSource.readBytes().contentEquals(sourceBytesBefore))

            val throwingTransform = MediaStorePublishCore.publish(
                validSource, "throw.jpg", "image/jpeg", cacheDir, sink,
                transform = { throw IllegalStateException("compose failed") }, isActive = { true },
                supportsPendingPublish = true
            )
            assertFalse(throwingTransform.success)
            assertEquals("TRANSFORM_FAILED", throwingTransform.reason)
            assertTrue(sink.entries.isEmpty())
            assertEquals(0, sink.insertCalls)

            // 無效輸出檔：不得發布
            val invalidSource = File(root, "not_jpeg.jpg").apply { writeText("not a jpeg") }
            val invalidPublish = MediaStorePublishCore.publish(
                invalidSource, "invalid.jpg", "image/jpeg", cacheDir, sink,
                transform = null, isActive = { true },
                supportsPendingPublish = true
            )
            assertFalse(invalidPublish.success)
            assertEquals("INVALID_OUTPUT", invalidPublish.reason)
            assertTrue(sink.entries.isEmpty())
            assertEquals(0, sink.insertCalls)

            // publish 失敗（IS_PENDING=0 update 計數 0）→ 清理 entry，不留下失敗項目
            val failingSink = FailingPublishSink(File(root, "failing_store").apply { mkdirs() })
            val publishFail = MediaStorePublishCore.publish(
                validSource, "publish_fail.jpg", "image/jpeg", cacheDir, failingSink,
                transform = null, isActive = { true },
                supportsPendingPublish = true
            )
            assertFalse(publishFail.success)
            assertEquals("PUBLISH_FAILED", publishFail.reason)
            assertTrue(failingSink.delegate.entries.isEmpty())
            assertEquals(1, failingSink.delegate.insertCalls)

            // 已失效 snapshot（INACTIVE）→ 不 insert
            val stale = MediaStorePublishCore.publish(
                validSource, "stale.jpg", "image/jpeg", cacheDir, sink,
                transform = null, isActive = { false },
                supportsPendingPublish = true
            )
            assertFalse(stale.success)
            assertEquals("INACTIVE", stale.reason)
            assertEquals(0, sink.insertCalls)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun transformComposeSuccessPublishesTransformedBytesNotStaleSource() {
        val root = File(System.getProperty("java.io.tmpdir"), "export_p0_compose_${System.nanoTime()}").apply { mkdirs() }
        try {
            val width = 32
            val height = 24
            val originalPixels = syntheticPixels(width, height)
            val composedPixels = IntArray(originalPixels.size) { 0xFF00FF00.toInt() }
            val source = File(root, "rendered.jpg")
            val composed = File(root, "composed.jpg")
            writeJpeg(originalPixels, width, height, source, 0.95f)
            writeJpeg(composedPixels, width, height, composed, 0.95f)
            val composedBytes = composed.readBytes()
            val cacheDir = File(root, "cache").apply { mkdirs() }
            val sink = FileSink(File(root, "store").apply { mkdirs() })
            // 模擬 composeFileInPlace 原地替換成片
            val publish = MediaStorePublishCore.publish(
                source, "composed.jpg", "image/jpeg", cacheDir, sink,
                transform = {
                    composed.copyTo(source, overwrite = true)
                    true
                },
                isActive = { true },
                supportsPendingPublish = true
            )
            assertTrue(publish.success)
            val entry = sink.entries.single()
            assertTrue(entry.published)
            assertTrue(entry.file.readBytes().contentEquals(composedBytes))
            val decoded = decodeArgb(entry.file)
            val expected = decodeArgb(composed)
            assertTrue("composed MediaStore pixels mismatch", maxAbsDiff(decoded, expected) == 0)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun spectralFullHardwareIsDevicePendingButRouteAndFallbackAreHonest() {
        // SPECTRAL_FULL 的 Vulkan 像素輸出需要 X200 Pro 實機 → DEVICE_PENDING。
        // JVM 覆蓋：缺 profile 預檢、SPECTRAL→FAST 降級標記、不冒充 FULL。
        val rc = repoFile("app/src/main/java/com/spektrashoot/app/render/RenderCoordinator.kt")
        val renderExportIdx = rc.indexOf("fun renderExport(")
        val spectralPreflightIdx = rc.indexOf("evaluateForEngine(")
        assertTrue("renderExport must split preflight by requested engine", spectralPreflightIdx > renderExportIdx)
        assertTrue(rc.contains("EngineType.SPECTRAL, recipe.filmProfileId, recipe.filmStrength"))
        assertTrue(rc.contains("EngineType.FAST, recipe.filmProfileId, recipe.filmStrength"))
        assertTrue(rc.contains("FastExportFileRenderer.render("))
        assertTrue(rc.contains("FILM_PRESET_UNAVAILABLE:"))
        // R11 合約：預檢不得移除既有 FAST fallback 誠實字串
        listOf(
            "FilmPresetResolver.resolve(recipe.filmProfileId)",
            "FastFilmProcessor.process(",
            "ExportAtomicWriter.writeAtomically(",
            "ExportAtomicWriter.commitExistingTemp(",
            "ORIGINAL:",
            "IDENTITY:"
        ).forEach { needle ->
            assertTrue("RenderCoordinator missing contract: $needle", rc.contains(needle))
        }

        assertEquals(
            DevelopmentStatusPolicy.FRAME_DEVELOPED_FAST,
            DevelopmentStatusPolicy.frameRenderStatus(
                success = true,
                spectralRequested = true,
                actuallySpectralFull = false
            )
        )
        assertEquals(
            DevelopmentStatusPolicy.FRAME_DEVELOPED,
            DevelopmentStatusPolicy.frameRenderStatus(
                success = true,
                spectralRequested = true,
                actuallySpectralFull = true
            )
        )
        assertEquals(
            DevelopmentStatusPolicy.FRAME_FAILED,
            DevelopmentStatusPolicy.frameRenderStatus(
                success = false,
                spectralRequested = true,
                actuallySpectralFull = false
            )
        )
    }

    @Test
    fun productionFastCallerRejectsMissingInvalidAndIdentityPreflightWithoutOutput() {
        val root = File(System.getProperty("java.io.tmpdir"), "export_p0_prod_fail_${System.nanoTime()}").apply { mkdirs() }
        try {
            val width = 32
            val height = 24
            val originalFile = File(root, "original.png")
            writePng(syntheticPixels(width, height), width, height, originalFile)
            val originalSha = sha256(originalFile)
            val outputFile = File(root, "out.jpg")

            // FAST 缺 profile：單一明確 errorMsg、不編碼、不建立輸出
            val missingFast = recipeFor("kodak_gold_200", 1f).copy(
                filmProfileId = "no_such_film_profile_xyz",
                engineType = EngineType.FAST
            )
            val io1 = JvmExportIo()
            val (cb1, _) = runProductionExport(originalFile, missingFast, outputFile, io1)
            assertFalse(cb1.success)
            assertTrue(cb1.error!!.startsWith("FILM_PRESET_UNAVAILABLE:"))
            assertFalse("errorMsg must be single clear reason: ${cb1.error}", cb1.error!!.contains(";"))
            assertEquals(0, io1.encodeCalls)
            assertFalse(outputFile.exists())

            // SPECTRAL 缺 native profile：不得退回 FAST、不得靜默輸出原圖
            val missingSpectral = recipeFor("kodak_gold_200", 1f).copy(
                filmProfileId = "no_such_native_profile_xyz",
                engineType = EngineType.SPECTRAL
            )
            val io2 = JvmExportIo()
            val (cb2, rc2) = runProductionExport(originalFile, missingSpectral, outputFile, io2)
            assertFalse(cb2.success)
            assertTrue(cb2.error!!.startsWith("NATIVE_PROFILE_UNAVAILABLE:"))
            assertFalse(cb2.error!!.contains(";"))
            assertEquals(0, io2.decodeCalls)
            assertEquals(0, io2.encodeCalls)
            assertFalse(outputFile.exists())
            assertEquals(EngineType.SPECTRAL, rc2.stats.lastEngine)

            // 零強度/中性：FAST 明確失敗，不輸出原圖
            val zeroStrength = recipeFor("kodak_gold_200", 0f).copy(engineType = EngineType.FAST)
            val io3 = JvmExportIo()
            val (cb3, _) = runProductionExport(originalFile, zeroStrength, outputFile, io3)
            assertFalse(cb3.success)
            assertEquals("FILM_IDENTITY:STRENGTH_ZERO", cb3.error)
            assertEquals(0, io3.encodeCalls)
            assertFalse(outputFile.exists())

            // 原片不變
            assertEquals(originalSha, sha256(originalFile))

            // 缺 profile 不發布任何 MediaStore entry
            val cacheDir = File(root, "cache").apply { mkdirs() }
            val sink = FileSink(File(root, "store").apply { mkdirs() })
            val publish = MediaStorePublishCore.publish(
                sourceFile = outputFile,
                displayName = "never.jpg",
                mimeType = "image/jpeg",
                cacheDir = cacheDir,
                sink = sink,
                isActive = { true },
                supportsPendingPublish = true
            )
            assertFalse(publish.success)
            assertEquals("SOURCE_MISSING", publish.reason)
            assertEquals(0, sink.insertCalls)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun productionFastCallerCancelNeverCommitsOrMutatesOriginal() {
        val root = File(System.getProperty("java.io.tmpdir"), "export_p0_cancel_${System.nanoTime()}").apply { mkdirs() }
        try {
            val width = 16
            val height = 12
            val originalFile = File(root, "original.png")
            writePng(syntheticPixels(width, height), width, height, originalFile)
            val originalSha = sha256(originalFile)
            val target = File(root, "cancel.jpg")
            val oldBytes = "OLD-COMMITTED-EXPORT".toByteArray()
            target.writeBytes(oldBytes)

            val encodeStarted = CountDownLatch(1)
            val releaseEncode = CountDownLatch(1)
            val cancelSeen = AtomicBoolean(false)
            val io = JvmExportIo(onEncode = { pixels, w, h, temp ->
                encodeStarted.countDown()
                try {
                    releaseEncode.await(5, TimeUnit.SECONDS)
                } catch (_: InterruptedException) {
                    // cancel() interrupts the render worker
                }
                try {
                    val img = newImage(w, h, argb = false)
                    setImageRgb(img, pixels, w, h)
                    encodeImageWithQuality(img, temp, 0.95f)
                } catch (_: Throwable) {
                }
                true
            })
            val coordinator = RenderCoordinator(io)
            val recipe = recipeFor("kodak_gold_200", 1f).copy(engineType = EngineType.FAST)
            var callbackInvoked = false
            coordinator.renderExport(originalFile, recipe, target) { _, _, _, _, _ ->
                callbackInvoked = true
            }
            assertTrue("encode must start", encodeStarted.await(10, TimeUnit.SECONDS))
            coordinator.cancel()
            cancelSeen.set(true)
            releaseEncode.countDown()
            coordinator.shutdown()
            assertTrue("render task must finish after cancel", coordinator.awaitTermination(5000))
            assertTrue(cancelSeen.get())
            // 取消：不提交、不覆盖既有檔、不發布、原片不變
            assertTrue(target.readBytes().contentEquals(oldBytes))
            assertEquals(originalSha, sha256(originalFile))
            assertFalse(callbackInvoked)
            assertTrue(io.validateCalls == 0)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun spectralNativeOnlyProfilePassesPreflightButJvmFallbackFailsHonestFastPreflight() {
        // JVM 無 Vulkan/native：SPECTRAL native-only profile 通過 SPECTRAL 預檢，
        // 依真實 backend route 退回 FAST，但 FAST 無此 preset → 明確失敗，不冒充成功。
        val root = File(System.getProperty("java.io.tmpdir"), "export_p0_spectral_fallback_${System.nanoTime()}").apply { mkdirs() }
        try {
            val width = 16
            val height = 12
            val originalFile = File(root, "original.png")
            writePng(syntheticPixels(width, height), width, height, originalFile)
            val outputFile = File(root, "out.jpg")
            val recipe = FilmRecipe.defaultFor(FilmStockCatalogue.byId("kodak_gold_200")!!).copy(
                filmProfileId = "kodak_portra_800",
                filmStrength = 0f,
                engineType = EngineType.SPECTRAL
            )
            val preflight = FilmExportPreflight.evaluateForEngine(
                EngineType.SPECTRAL, recipe.filmProfileId, recipe.filmStrength
            )
            assertTrue("SPECTRAL native-only profile must pass preflight", preflight.allowed)
            val io = JvmExportIo()
            val (cb, rc) = runProductionExport(originalFile, recipe, outputFile, io)
            assertFalse(cb.success)
            assertEquals(EngineType.FAST, cb.engine)
            assertEquals(RenderCoordinator.RenderTier.FAST, cb.tier)
            assertTrue(cb.error!!.startsWith("FILM_PRESET_UNAVAILABLE:"))
            assertTrue(
                "fallback reason must reach stats/UI: ${rc.stats.lastFallbackReason}",
                rc.stats.lastFallbackReason?.contains("NATIVE_ENGINE_MISSING") == true
            )
            assertEquals(0, io.encodeCalls)
            assertFalse(outputFile.exists())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun compareGestureAndExplicitOriginalExportAreSeparatedFromRenderedExport() {
        val vm = repoFile("app/src/main/java/com/spektrashoot/app/ui/SpektraShotViewModel.kt")
        val screen = repoFile("app/src/main/java/com/spektrashoot/app/ui/DarkroomScreen.kt")

        // 比較手勢只能影響顯示，不得再改寫 showOriginal（匯出意圖）
        assertFalse(
            "compare gesture must not mutate viewModel.showOriginal",
            screen.contains("viewModel.showOriginal = true")
        )
        assertTrue(screen.contains("viewModel.compareOriginal = true"))
        assertTrue(screen.contains("viewModel.compareOriginal = false"))
        assertTrue(
            "compare flag must reset when composable leaves",
            screen.contains("DisposableEffect") && screen.contains("onDispose")
        )
        // 主按鈕固定匯出成片；原片匯出是獨立明確操作
        assertTrue(screen.contains("\"匯出成片\""))
        assertTrue(screen.contains("exportOriginalPhotoToGallery"))
        assertFalse(screen.contains("if (viewModel.showOriginal) \"匯出原片\" else \"匯出成片\""))
        // 既有 DOTS14 操作路徑字串仍在
        assertTrue(screen.contains("viewModel.savePhotoToGallery(context, cameraManager)"))
        assertTrue(screen.contains("if (success)"))
        assertTrue(screen.contains("onExportSaved()"))
        assertTrue(screen.contains("\"儲存失敗\""))

        // 匯出成片走 exportOriginal=false；原片分支只由明確的 exportOriginal 決定
        val saveIdx = vm.indexOf("fun savePhotoToGallery(")
        assertTrue(saveIdx > 0)
        val saveWindow = vm.substring(saveIdx, minOf(vm.length, saveIdx + 9000))
        assertTrue(saveWindow.contains("exportOriginal: Boolean = false"))
        assertTrue(saveWindow.contains("if (exportOriginal)"))
        assertTrue(saveWindow.contains("showOriginal = exportOriginal"))
        assertFalse(
            "export must not read transient showOriginal as export intent",
            saveWindow.contains("val showOriginalAtSubmit = showOriginal")
        )
        assertTrue(vm.contains("fun exportOriginalPhotoToGallery("))

        // 晚到回呼以 snapshot 自己的 rendition 判斷，不因比較/顯示狀態翻轉而失效
        val activeIdx = vm.indexOf("private fun isExportSnapshotStillActive(")
        assertTrue(activeIdx > 0)
        val activeBody = vm.substring(activeIdx, minOf(vm.length, activeIdx + 700))
        assertTrue(
            "snapshot activity must use frozen rendition",
            activeBody.contains("showOriginal = snapshot.rendition == Rendition.ORIGINAL")
        )

        // 保存開始前取消 debounce reprocess，避免它 detachActiveExport 殺掉飛行中匯出
        assertTrue(saveWindow.contains("pendingReprocess?.let { mainHandler.removeCallbacks(it) }"))

        // 後製合成必須以 typed Boolean 傳遞失敗，MediaStore 核心不發布失敗結果
        assertTrue(vm.contains("transform: (() -> Boolean)? = null"))
        assertTrue(vm.contains("MediaStorePublishCore.publish("))
        val composeIdx = vm.indexOf("internal fun composeFileInPlace(")
        assertTrue(composeIdx > 0)
        val composeSigEnd = vm.indexOf('{', composeIdx)
        val composeSig = vm.substring(composeIdx, composeSigEnd)
        assertTrue("composeFileInPlace must return Boolean: $composeSig", composeSig.contains("): Boolean"))

        // 純策略示範：RENDERED snapshot 在顯示切到原圖時仍應被視為 active（VM 傳 frozen rendition）
        val digest = "d".repeat(64)
        val rendered = ExportCallbackPolicy.snapshotFor(
            exportId = 9L, photoId = "photo-a", sourceKey = "src-a",
            showOriginal = false, currentRecipeDigest = digest
        )
        assertTrue(
            ExportCallbackPolicy.isStillActive(
                rendered, activeExportId = 9L, currentPhotoId = "photo-a",
                currentSourceKey = "src-a",
                showOriginal = rendered.rendition == com.spektrashoot.app.ui.state.Rendition.ORIGINAL,
                currentRecipeDigest = digest
            )
        )
        // 舊行為（直接傳 live showOriginal=true）會錯誤地讓成片 snapshot 失效
        assertFalse(
            ExportCallbackPolicy.isStillActive(
                rendered, activeExportId = 9L, currentPhotoId = "photo-a",
                currentSourceKey = "src-a", showOriginal = true, currentRecipeDigest = digest
            )
        )
        // 快速切照片／改配方／取消：舊 snapshot 不得通過
        assertFalse(
            ExportCallbackPolicy.isStillActive(
                rendered, activeExportId = 9L, currentPhotoId = "photo-b",
                currentSourceKey = "src-a", showOriginal = false, currentRecipeDigest = digest
            )
        )
        assertFalse(
            ExportCallbackPolicy.isStillActive(
                rendered, activeExportId = 9L, currentPhotoId = "photo-a",
                currentSourceKey = "src-b", showOriginal = false, currentRecipeDigest = digest
            )
        )
        assertFalse(
            ExportCallbackPolicy.isStillActive(
                rendered, activeExportId = 9L, currentPhotoId = "photo-a",
                currentSourceKey = "src-a", showOriginal = false, currentRecipeDigest = "x".repeat(64)
            )
        )
        assertFalse(
            ExportCallbackPolicy.isStillActive(
                rendered, activeExportId = 10L, currentPhotoId = "photo-a",
                currentSourceKey = "src-a", showOriginal = false, currentRecipeDigest = digest
            )
        )
    }

    @Test
    fun productionFastCallerEncodeFalseNeverCommitsOrLeavesCacheOutput() {
        val root = File(System.getProperty("java.io.tmpdir"), "export_p0_encodefalse_${System.nanoTime()}").apply { mkdirs() }
        try {
            val width = 16
            val height = 12
            val originalFile = File(root, "original.png")
            writePng(syntheticPixels(width, height), width, height, originalFile)
            val originalSha = sha256(originalFile)
            val outputFile = File(root, "out.jpg")
            val io = JvmExportIo(onEncode = { _, _, _, _ -> false })
            val recipe = recipeFor("kodak_gold_200", 1f).copy(engineType = EngineType.FAST)
            val (cb, _) = runProductionExport(originalFile, recipe, outputFile, io)
            assertFalse("Bitmap/encode Boolean false must not commit", cb.success)
            assertTrue("error must mention FAST output failure: ${cb.error}", cb.error!!.contains("FAST 輸出失敗"))
            assertEquals(1, io.encodeCalls)
            assertFalse("failed encode must not leave target output", outputFile.exists())
            assertTrue("failed atomic write must leave no temp files: ${root.listFiles()?.map { it.name }}",
                root.listFiles()?.none { it.name.startsWith(".out.jpg.") || it.name.startsWith(".") } ?: true)
            assertEquals(originalSha, sha256(originalFile))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun originalPublishInvalidatedMidFlightNeverInsertsOrPublishesAndCleansTmp() {
        val root = File(System.getProperty("java.io.tmpdir"), "export_p0_orig_inactive_${System.nanoTime()}").apply { mkdirs() }
        try {
            val width = 16
            val height = 12
            val source = File(root, "original.jpg")
            writeJpeg(syntheticPixels(width, height), width, height, source, 0.95f)
            val cacheDir = File(root, "cache").apply { mkdirs() }
            val sink = FileSink(File(root, "store").apply { mkdirs() })

            // 1) 原片匯出在 insert 前被取消（例如換圖/離頁）→ 完全不 insert。
            var checks = 0
            val beforeInsertInactive = MediaStorePublishCore.publish(
                sourceFile = source,
                displayName = "orig_cancel.jpg",
                mimeType = "image/jpeg",
                cacheDir = cacheDir,
                sink = sink,
                transform = null,
                isActive = { checks++; checks <= 2 },
                supportsPendingPublish = true
            )
            assertFalse(beforeInsertInactive.success)
            assertEquals("INACTIVE", beforeInsertInactive.reason)
            assertEquals(0, sink.insertCalls)
            assertTrue(sink.entries.isEmpty())
            assertFalse("mediastore_tmp must be cleaned", File(cacheDir, "mediastore_tmp").exists())

            // 2) insert 後（寫入中）失效 → 刪除 entry、不 publish。
            var active = true
            val invalidatingSink = object : MediaStoreSink {
                override fun insert(displayName: String, mimeType: String, relativePath: String): Any? =
                    sink.insert(displayName, mimeType, relativePath)
                override fun openOutputStream(handle: Any): OutputStream? {
                    active = false
                    return sink.openOutputStream(handle)
                }
                override fun publish(handle: Any): Boolean = sink.publish(handle)
                override fun delete(handle: Any) = sink.delete(handle)
            }
            val afterInsertInactive = MediaStorePublishCore.publish(
                sourceFile = source,
                displayName = "orig_cancel_after_insert.jpg",
                mimeType = "image/jpeg",
                cacheDir = cacheDir,
                sink = invalidatingSink,
                transform = null,
                isActive = { active },
                supportsPendingPublish = true
            )
            assertFalse(afterInsertInactive.success)
            assertEquals("INACTIVE", afterInsertInactive.reason)
            assertEquals(1, sink.insertCalls)
            assertTrue("inserted entry must be deleted on mid-flight invalidation", sink.entries.isEmpty())
            assertFalse("temporary file/dir must be cleaned", File(cacheDir, "mediastore_tmp").exists())

            // 3) 成功發布後 mediastore_tmp 也已清理。
            val ok = MediaStorePublishCore.publish(
                sourceFile = source,
                displayName = "orig_ok.jpg",
                mimeType = "image/jpeg",
                cacheDir = cacheDir,
                sink = sink,
                transform = null,
                isActive = { true },
                supportsPendingPublish = true
            )
            assertTrue(ok.success)
            assertFalse(File(cacheDir, "mediastore_tmp").exists())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun g0ContractsCoverPublishedSharePendingReprocessUiAndProductionBoundary() {
        val vm = repoFile("app/src/main/java/com/spektrashoot/app/ui/SpektraShotViewModel.kt")
        val route = repoFile("app/src/main/java/com/spektrashoot/app/ui/DarkroomRoute.kt")
        val screen = repoFile("app/src/main/java/com/spektrashoot/app/ui/DarkroomScreen.kt")
        val rc = repoFile("app/src/main/java/com/spektrashoot/app/render/RenderCoordinator.kt")

        // 正式 FAST 呼叫鏈走 FastExportFileRenderer.render（共用像素+編碼+原子邊界）
        assertTrue(rc.contains("FastExportFileRenderer.render("))
        // 原片匯出也要傳 isActive（凍結 stamp），背景不讀 Compose state
        val saveIdx = vm.indexOf("fun savePhotoToGallery(")
        val saveWindow = vm.substring(saveIdx, minOf(vm.length, saveIdx + 12000))
        assertTrue(saveWindow.contains("isActive = frozenActiveCheck"))
        assertTrue(
            "both original and rendered save must pass frozen active check",
            saveWindow.split("isActive = frozenActiveCheck").size - 1 >= 2
        )
        assertTrue(vm.contains("ExportCallbackPolicy.stamp("))
        assertTrue(vm.contains("rescheduleDeferredReprocess("))
        assertTrue(
            "three export end paths must reschedule deferred reprocess",
            vm.split("rescheduleDeferredReprocess(reprocessTicket, hadPendingReprocessAtSubmit)").size - 1 >= 4
        )
        assertTrue(vm.contains("cleanupExportCacheFile("))
        // legacy showOriginal setter 不再 detach/invalidate
        val setterIdx = vm.indexOf("var showOriginal: Boolean")
        val setterEnd = vm.indexOf("var compareOriginal", setterIdx)
        val setterBody = vm.substring(setterIdx, setterEnd)
        assertFalse(setterBody.contains("invalidateSavedExport()"))
        assertFalse(setterBody.contains("detachActiveExport()"))
        // reprocessCurrentPhoto 只在 activeExportId == 0 時才 detach，不拆飛行中 export
        val reprocessIdx = vm.indexOf("fun reprocessCurrentPhoto()")
        val reprocessBody = vm.substring(reprocessIdx, reprocessIdx + 1200)
        val guardIdx = reprocessBody.indexOf("activeExportId == 0L")
        val detachIdx = reprocessBody.indexOf("detachActiveExport()")
        assertTrue("reprocess must guard against active export", guardIdx >= 0)
        assertTrue("detach only inside inactive guard", detachIdx > guardIdx)

        // 分享只用 published SavedExportRef，不用 live showOriginal/preview
        assertFalse(route.contains("viewModel.showOriginal"))
        assertFalse(route.contains("viewModel.previewBitmap"))
        assertTrue(route.contains("snapshot.savedExport"))
        assertTrue(route.contains("shareMediaUri(context,"))

        // Darkroom UI 顯示 requested/actual tier 與 fallback/error
        assertTrue(screen.contains("lastRenderRequestedTier"))
        assertTrue(screen.contains("lastRenderFallbackReason"))
        assertTrue(screen.contains("viewModel.errorMessage"))
        assertTrue(screen.contains("requested "))
        assertTrue(screen.contains("actual "))
    }
}

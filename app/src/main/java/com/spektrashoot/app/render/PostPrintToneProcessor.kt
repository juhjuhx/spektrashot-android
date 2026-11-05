package com.spektrashoot.app.render

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.exifinterface.media.ExifInterface
import com.spektrashoot.app.model.PostPrintTone
import com.spektrashoot.app.model.ToneCurve
import java.io.File
import java.io.FileOutputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * SpektraShot-owned post-print pixel transform. Applies after the spectral print and
 * never changes FilmRecipe's native film/print fingerprints. Preview uses a copy of
 * the cached render; export transforms one row at a time and atomically replaces
 * only the rendered JPEG after success.
 */
object PostPrintToneProcessor {
    private val SRGB_DECODE_LUT = FloatArray(256) { decodeSrgb(it / 255f) }
    private val SRGB_ENCODE_LUT = IntArray(4097) { encodeSrgb(it / 4096f) }

    private val preservedExifTags = listOf(
        ExifInterface.TAG_DATETIME,
        ExifInterface.TAG_DATETIME_ORIGINAL,
        ExifInterface.TAG_DATETIME_DIGITIZED,
        ExifInterface.TAG_MAKE,
        ExifInterface.TAG_MODEL,
        ExifInterface.TAG_LENS_MODEL,
        ExifInterface.TAG_FOCAL_LENGTH,
        ExifInterface.TAG_EXPOSURE_TIME,
        ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY,
        ExifInterface.TAG_WHITE_BALANCE,
        ExifInterface.TAG_FLASH
    )

    fun applyToPreview(source: Bitmap, tone: PostPrintTone): Bitmap? {
        if (tone.isNeutral) return source
        val output = try {
            source.copy(Bitmap.Config.ARGB_8888, true)
        } catch (_: OutOfMemoryError) {
            null
        } ?: return null
        if (!applyInPlace(output, tone)) {
            output.recycle()
            return null
        }
        return output
    }

    /**
     * Rewrites only the temporary rendered JPEG, atomically replacing it after
     * successful processing. The durable camera original is never passed here.
     */
    fun applyToJpegInPlace(file: File, tone: PostPrintTone): Boolean {
        if (!file.isFile || file.length() <= 0L) return false
        if (tone.isNeutral) return true
        val attributes = runCatching {
            val sourceExif = ExifInterface(file.absolutePath)
            preservedExifTags.mapNotNull { tag ->
                sourceExif.getAttribute(tag)?.let { tag to it }
            }.toMap()
        }.getOrDefault(emptyMap())
        val temp = File(file.parentFile, ".${file.nameWithoutExtension}.postprint.tmp.jpg")
        val bitmap = try {
            BitmapFactory.decodeFile(
                file.absolutePath,
                BitmapFactory.Options().apply {
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                    inMutable = true
                }
            )
        } catch (_: OutOfMemoryError) {
            null
        } ?: return false
        try {
            if (!applyInPlace(bitmap, tone) || Thread.currentThread().isInterrupted) return false
            val compressed = FileOutputStream(temp).use { output ->
                bitmap.compress(Bitmap.CompressFormat.JPEG, 98, output) && output.fd.sync().let { true }
            }
            if (!compressed || !temp.isFile || temp.length() <= 0L) return false
            if (attributes.isNotEmpty()) {
                val destinationExif = ExifInterface(temp.absolutePath)
                attributes.forEach { (tag, value) -> destinationExif.setAttribute(tag, value) }
                destinationExif.saveAttributes()
            }
            try {
                Files.move(
                    temp.toPath(),
                    file.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE
                )
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(temp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
            return file.isFile && file.length() > 0L
        } catch (_: Throwable) {
            return false
        } finally {
            bitmap.recycle()
            if (temp.exists()) temp.delete()
        }
    }

    /** Pure pixel transform, exposed for deterministic JVM tests. */
    fun transformArgb(argb: Int, tone: PostPrintTone): Int {
        if (tone.isNeutral) return argb
        return PixelTransform(tone).transform(argb)
    }

    private class PixelTransform(tone: PostPrintTone) {
        private val exposure = 2.0.pow(tone.exposureEv.coerceIn(-5f, 5f).toDouble()).toFloat()
        private val redGain = 1f + tone.temperature.coerceIn(-1f, 1f) * 0.12f +
            tone.tint.coerceIn(-1f, 1f) * 0.02f
        private val greenGain = 1f - tone.tint.coerceIn(-1f, 1f) * 0.08f
        private val blueGain = 1f - tone.temperature.coerceIn(-1f, 1f) * 0.12f +
            tone.tint.coerceIn(-1f, 1f) * 0.02f
        private val brightness = tone.brightness.coerceIn(-1f, 1f) * 0.18f
        private val contrast = 2.0.pow(tone.contrast.coerceIn(-1f, 1f).toDouble() * 2.0).toFloat()
        private val highlightAmount = tone.highlights.coerceIn(-1f, 1f)
        private val shadowAmount = tone.shadows.coerceIn(-1f, 1f)
        private val whiteAmount = tone.whites.coerceIn(-1f, 1f)
        private val blackAmount = tone.blacks.coerceIn(-1f, 1f)
        private val saturation = 1f + tone.saturation.coerceIn(-1f, 1f)
        private val vibrance = tone.vibrance.coerceIn(-1f, 1f)
        private val redCurve = PostPrintToneProcessor.curveLookup(tone.masterCurve, tone.redCurve)
        private val greenCurve = PostPrintToneProcessor.curveLookup(tone.masterCurve, tone.greenCurve)
        private val blueCurve = PostPrintToneProcessor.curveLookup(tone.masterCurve, tone.blueCurve)

        fun transform(argb: Int): Int {
            val alpha = argb ushr 24
            var red = PostPrintToneProcessor.SRGB_DECODE_LUT[argb shr 16 and 0xff] * redGain
            var green = PostPrintToneProcessor.SRGB_DECODE_LUT[argb shr 8 and 0xff] * greenGain
            var blue = PostPrintToneProcessor.SRGB_DECODE_LUT[argb and 0xff] * blueGain

            red = (red * exposure + brightness).coerceAtLeast(0f)
            green = (green * exposure + brightness).coerceAtLeast(0f)
            blue = (blue * exposure + brightness).coerceAtLeast(0f)
            red = (red - 0.18f) * contrast + 0.18f
            green = (green - 0.18f) * contrast + 0.18f
            blue = (blue - 0.18f) * contrast + 0.18f

            val luminance = (0.2126f * red + 0.7152f * green + 0.0722f * blue).coerceIn(0f, 1f)
            val highlightMask = PostPrintToneProcessor.smoothstep(0.35f, 0.95f, luminance)
            val shadowMask = 1f - PostPrintToneProcessor.smoothstep(0.05f, 0.65f, luminance)
            val whiteMask = PostPrintToneProcessor.smoothstep(0.72f, 1f, luminance)
            val blackMask = 1f - PostPrintToneProcessor.smoothstep(0f, 0.28f, luminance)
            val tonalDelta =
                -highlightAmount * 0.25f * highlightMask +
                shadowAmount * 0.25f * shadowMask +
                whiteAmount * 0.14f * whiteMask -
                blackAmount * 0.14f * blackMask
            red += tonalDelta
            green += tonalDelta
            blue += tonalDelta

            val adjustedLuminance = 0.2126f * red + 0.7152f * green + 0.0722f * blue
            val chroma = (maxOf(red, green, blue) - minOf(red, green, blue)).coerceIn(0f, 1f)
            val colorScale = saturation * (1f + vibrance * (1f - chroma)).coerceIn(0f, 2f)
            red = adjustedLuminance + (red - adjustedLuminance) * colorScale
            green = adjustedLuminance + (green - adjustedLuminance) * colorScale
            blue = adjustedLuminance + (blue - adjustedLuminance) * colorScale

            val redOut = redCurve[PostPrintToneProcessor.encodeSrgbFast(red)]
            val greenOut = greenCurve[PostPrintToneProcessor.encodeSrgbFast(green)]
            val blueOut = blueCurve[PostPrintToneProcessor.encodeSrgbFast(blue)]
            return (alpha shl 24) or (redOut shl 16) or (greenOut shl 8) or blueOut
        }
    }

    private fun curveLookup(master: ToneCurve, channel: ToneCurve): IntArray =
        IntArray(256) { index ->
            val normalized = index / 255f
            (channel.map(master.map(normalized)) * 255f).roundToInt().coerceIn(0, 255)
        }

    private fun encodeSrgbFast(value: Float): Int {
        val index = (value.coerceIn(0f, 1f) * (SRGB_ENCODE_LUT.size - 1)).roundToInt()
        return SRGB_ENCODE_LUT[index]
    }

    private fun applyInPlace(bitmap: Bitmap, tone: PostPrintTone): Boolean {
        val width = bitmap.width
        val row = IntArray(width)
        val transform = PixelTransform(tone)
        for (y in 0 until bitmap.height) {
            if (Thread.currentThread().isInterrupted) return false
            bitmap.getPixels(row, 0, width, 0, y, width, 1)
            for (x in 0 until width) row[x] = transform.transform(row[x])
            bitmap.setPixels(row, 0, width, 0, y, width, 1)
        }
        return true
    }

    private fun decodeSrgb(value: Float): Float =
        if (value <= 0.04045f) value / 12.92f
        else ((value + 0.055f) / 1.055f).pow(2.4f)

    private fun encodeSrgb(value: Float): Int {
        val linear = value.coerceIn(0f, 1f)
        val encoded = if (linear <= 0.0031308f) 12.92f * linear
        else 1.055f * linear.pow(1f / 2.4f) - 0.055f
        return (encoded * 255f).roundToInt().coerceIn(0, 255)
    }

    private fun smoothstep(edge0: Float, edge1: Float, value: Float): Float {
        val amount = ((value - edge0) / (edge1 - edge0)).coerceIn(0f, 1f)
        return amount * amount * (3f - 2f * amount)
    }
}

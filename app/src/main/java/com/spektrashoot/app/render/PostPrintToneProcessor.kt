package com.spektrashoot.app.render

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.exifinterface.media.ExifInterface
import com.spektrashoot.app.model.PostPrintTone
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
        val alpha = argb ushr 24
        val exposure = 2.0.pow(tone.exposureEv.coerceIn(-5f, 5f).toDouble()).toFloat()
        val temperature = tone.temperature.coerceIn(-1f, 1f) * 0.12f
        val tint = tone.tint.coerceIn(-1f, 1f) * 0.08f

        var r = decodeSrgb((argb shr 16 and 0xff) / 255f) * (1f + temperature + tint * 0.25f)
        var g = decodeSrgb((argb shr 8 and 0xff) / 255f) * (1f - tint)
        var b = decodeSrgb((argb and 0xff) / 255f) * (1f - temperature + tint * 0.25f)

        val brightness = tone.brightness.coerceIn(-1f, 1f) * 0.18f
        r = (r * exposure + brightness).coerceAtLeast(0f)
        g = (g * exposure + brightness).coerceAtLeast(0f)
        b = (b * exposure + brightness).coerceAtLeast(0f)

        val contrast = 2.0.pow(tone.contrast.coerceIn(-1f, 1f).toDouble() * 2.0).toFloat()
        r = (r - 0.18f) * contrast + 0.18f
        g = (g - 0.18f) * contrast + 0.18f
        b = (b - 0.18f) * contrast + 0.18f

        val luminance = (0.2126f * r + 0.7152f * g + 0.0722f * b).coerceIn(0f, 1f)
        val highlightMask = smoothstep(0.35f, 0.95f, luminance)
        val shadowMask = 1f - smoothstep(0.05f, 0.65f, luminance)
        val whiteMask = smoothstep(0.72f, 1f, luminance)
        val blackMask = 1f - smoothstep(0f, 0.28f, luminance)
        val tonalDelta =
            -tone.highlights.coerceIn(-1f, 1f) * 0.25f * highlightMask +
            tone.shadows.coerceIn(-1f, 1f) * 0.25f * shadowMask +
            tone.whites.coerceIn(-1f, 1f) * 0.14f * whiteMask -
            tone.blacks.coerceIn(-1f, 1f) * 0.14f * blackMask
        r += tonalDelta
        g += tonalDelta
        b += tonalDelta

        val adjustedLuminance = (0.2126f * r + 0.7152f * g + 0.0722f * b)
        val chroma = (maxOf(r, g, b) - minOf(r, g, b)).coerceIn(0f, 1f)
        val saturation = 1f + tone.saturation.coerceIn(-1f, 1f)
        val vibrance = (1f + tone.vibrance.coerceIn(-1f, 1f) * (1f - chroma)).coerceIn(0f, 2f)
        val colorScale = saturation * vibrance
        r = adjustedLuminance + (r - adjustedLuminance) * colorScale
        g = adjustedLuminance + (g - adjustedLuminance) * colorScale
        b = adjustedLuminance + (b - adjustedLuminance) * colorScale

        return (alpha shl 24) or
            (encodeSrgb(r).toInt() shl 16) or
            (encodeSrgb(g).toInt() shl 8) or
            encodeSrgb(b).toInt()
    }

    private fun applyInPlace(bitmap: Bitmap, tone: PostPrintTone): Boolean {
        val width = bitmap.width
        val row = IntArray(width)
        for (y in 0 until bitmap.height) {
            if (Thread.currentThread().isInterrupted) return false
            bitmap.getPixels(row, 0, width, 0, y, width, 1)
            for (x in 0 until width) row[x] = transformArgb(row[x], tone)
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

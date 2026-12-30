package com.spektrashoot.app.library

import java.io.*
import java.security.DigestInputStream
import java.security.DigestOutputStream
import java.security.MessageDigest

/** Offline, bounded, sequential negative strip. No paths from input, no in-place restores.
 * SHA-256 detects accidental damage; it does not authenticate an untrusted sender.
 *
 * R5/B01: v2 appends a per-frame companion JPEG (the native CameraX JPEG that
 * belongs to the same capture/photoId) AFTER the print bytes: boolean presence,
 * then the same length + bytes asset encoding. The whole stream (header, all
 * frames, companion bytes) is still sealed by the single trailing SHA-256.
 * v1 streams remain readable and yield `companion = null`; no format guessing.
 */
object RollTransfer {
    data class Frame(
        val number: Int,
        val id: String,
        val timestamp: Long,
        val recipe: String,
        val original: File,
        val print: File? = null,
        val status: String = "raw_only",
        /** R5/B01: same captureId's native JPEG companion (optional, after print). */
        val companion: File? = null
    )
    data class Strip(val name: String, val stock: String, val iso: Int, val format: String,
                     val capacity: Int, val frames: List<Frame>, val status: String = "EXPOSING",
                     val developmentRecipe: String = "")
    private val rollStates = setOf("NEW", "LOADED", "EXPOSING", "FULL", "FINISHED_EARLY",
        "AWAITING_DEVELOPMENT", "DEVELOPED", "PARTIALLY_DEVELOPED", "ARCHIVED", "ERROR")
    private val frameStates = setOf("pending", "raw_only", "rendered", "developed", "developed_fast", "failed", "exported")
    private fun validate(status: String, print: Boolean) {
        require(status in frameStates && (print || status !in setOf("developed", "developed_fast", "rendered")))
    }
    private const val MAGIC_V1 = "SpektraShot/negatives/1"
    private const val MAGIC_V2 = "SpektraShot/negatives/2"
    private const val MAGIC = MAGIC_V2
    private const val MAX_FILE = 256L * 1024 * 1024
    private const val MAX_STRIP = 4L * 1024 * 1024 * 1024

    fun write(strip: Strip, output: OutputStream) {
        val digest = MessageDigest.getInstance("SHA-256")
        val out = DataOutputStream(DigestOutputStream(output, digest))
        require(strip.capacity in 1..256 && strip.frames.size in 1..strip.capacity)
        out.writeUTF(MAGIC); out.writeUTF(strip.name); out.writeUTF(strip.stock)
        out.writeInt(strip.iso); out.writeUTF(strip.format); out.writeInt(strip.capacity)
        out.writeInt(strip.frames.size)
        require(strip.status in rollStates)
        out.writeUTF(strip.status); out.writeUTF(strip.developmentRecipe)
        var budget = MAX_STRIP
        fun asset(file: File) {
            val size = file.length()
            require(file.isFile && size in 1..minOf(MAX_FILE, budget)) { "缺少原片或沖印檔，或檔案過大" }
            budget -= size
            out.writeLong(size)
            check(file.inputStream().use { it.copyTo(out) } == size) { "備份時檔案已改變" }
        }
        strip.frames.forEachIndexed { i, f ->
            require(f.number == i + 1 && f.recipe.isNotBlank()) { "格號或配方不完整" }
            validate(f.status, f.print != null)
            out.writeUTF(f.id); out.writeLong(f.timestamp); out.writeUTF(f.recipe); out.writeUTF(f.status)
            out.writeBoolean(f.original.extension.equals("dng", true)); asset(f.original)
            out.writeBoolean(f.print != null); f.print?.let(::asset)
            // R5/B01 v2: companion presence + length + bytes, after the print.
            out.writeBoolean(f.companion != null); f.companion?.let(::asset)
        }
        out.flush(); output.write(digest.digest()); output.flush()
    }

    fun read(input: InputStream, empty: File): Strip {
        require(empty.isDirectory && empty.list()?.isEmpty() == true)
        val digest = MessageDigest.getInstance("SHA-256")
        val src = DataInputStream(DigestInputStream(input, digest))
        val created = mutableListOf<File>()
        try {
            val magic = src.readUTF()
            require(magic == MAGIC_V1 || magic == MAGIC_V2) { "不支援的備份版本" }
            val isV2 = magic == MAGIC_V2
            val name = src.readUTF(); val stock = src.readUTF(); val iso = src.readInt()
            val format = src.readUTF(); val capacity = src.readInt(); val count = src.readInt()
            require(capacity in 1..256 && count in 1..capacity)
            val state = src.readUTF(); val developmentRecipe = src.readUTF()
            require(state in rollStates)
            val buffer = ByteArray(65536)
            var budget = MAX_STRIP
            fun asset(localName: String): File {
                var left = src.readLong()
                require(left in 1..minOf(MAX_FILE, budget) && left + 16_777_216 < empty.usableSpace)
                budget -= left
                val file = File(empty, localName)
                check(file.createNewFile())
                created.add(file)
                file.outputStream().use { sink ->
                    while (left > 0) {
                        val n = minOf(left, buffer.size.toLong()).toInt()
                        src.readFully(buffer, 0, n); sink.write(buffer, 0, n); left -= n
                    }
                    sink.fd.sync()
                }
                return file
            }
            val frames = (1..count).map { n ->
                val id = src.readUTF(); val time = src.readLong(); val recipe = src.readUTF()
                require(recipe.isNotBlank())
                val status = src.readUTF()
                val original = asset(if (src.readBoolean()) "$n.dng" else "$n.jpg")
                val hasPrint = src.readBoolean()
                validate(status, hasPrint)
                val print = if (hasPrint) asset("$n-print.jpg") else null
                // v1 has no companion field at all; v2 carries presence + bytes.
                val companion = if (isV2 && src.readBoolean()) asset("$n-comp.jpg") else null
                Frame(n, id, time, recipe, original, print, status, companion)
            }
            val actual = digest.digest(); val expected = ByteArray(32)
            DataInputStream(input).readFully(expected)
            require(input.read() == -1 && MessageDigest.isEqual(actual, expected)) { "備份不完整或已損壞" }
            return Strip(name, stock, iso, format, capacity, frames, state, developmentRecipe)
        } catch (e: Throwable) {
            // Only ever clean files this attempt created in its own empty staging dir.
            created.forEach { runCatching { it.delete() } }
            throw e
        }
    }
}

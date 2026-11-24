package com.spektrashoot.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.security.MessageDigest

/**
 * RG21 asset provenance closure.
 *
 * V20's licensing audit marked three shipped binaries `LICENSE_PENDING` because
 * nothing in the repository explained where they came from:
 *
 *   - `app/src/main/assets/resources/io/sRGB.icc`
 *   - `app/src/main/assets/test_chart/spectral_test_chart.png`
 *   - `app/src/main/assets/test_chart/spectral_test_chart.jpg`
 *
 * They are now produced deterministically by `scripts/generate_assets.py` from
 * sRGB specification constants and plain drawing geometry. This test pins the
 * shipped bytes to that generator so the provenance claim cannot rot: if someone
 * swaps in a different file, the test fails and names the file.
 */
class AssetProvenanceTest {

    private fun assetsDir(): File =
        listOf(File("app/src/main/assets"), File("src/main/assets"))
            .firstOrNull { it.isDirectory }
            ?: error("assets dir not found from ${File(".").absolutePath}")

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(1 shl 16)
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    /** Hash of the generator's committed output, one entry per generated asset. */
    private val expected: Map<String, String> = mapOf(
        "resources/io/sRGB.icc" to "8ab7f794a1130f30303b2aa4880e076708421b76cfa020debd395df31a24454f",
        "test_chart/spectral_test_chart.png" to "cfd7bc03659cea3eef860acf2037603b80ac6e70a3d8355ce09dfaf2c38cb9fa",
        "test_chart/spectral_test_chart.jpg" to "eb846000e597e1ca6566e38b65ccdeac22c674bdc89f4487e9979c2aa401e23f"
    )

    @Test
    fun generatedAssetsMatchTheirPinnedHashes() {
        val assets = assetsDir()
        val drift = expected.mapNotNull { (rel, hash) ->
            val f = File(assets, rel)
            when {
                !f.isFile -> "$rel -> MISSING"
                sha256(f) != hash -> "$rel -> sha256=${sha256(f)} expected=$hash"
                else -> null
            }
        }
        assertTrue(
            "shipped assets must match scripts/generate_assets.py output " +
                "(run: python3 scripts/generate_assets.py).\n" + drift.joinToString("\n"),
            drift.isEmpty()
        )
    }

    @Test
    fun generatorScriptExistsAndIsReferencedByTheAssets() {
        val script = listOf(
            File("scripts/generate_assets.py"),
            File("../scripts/generate_assets.py")
        ).firstOrNull { it.isFile }
            ?: error("scripts/generate_assets.py must exist so the asset provenance is reproducible")

        val text = script.readText()
        // The generator must actually describe the three files it produces.
        assertTrue("generator must emit sRGB.icc", text.contains("sRGB.icc"))
        assertTrue("generator must emit the PNG chart", text.contains("spectral_test_chart.png"))
        assertTrue("generator must emit the JPEG chart", text.contains("spectral_test_chart.jpg"))
        // and it must cite the specification, not an unknown upstream
        assertTrue(
            "generator must document the sRGB specification basis",
            text.contains("IEC 61966-2-1")
        )
    }

    @Test
    fun srgbIccIsAValidIccProfileHeader() {
        val icc = File(assetsDir(), "resources/io/sRGB.icc")
        assertTrue("sRGB.icc must ship", icc.isFile)
        val bytes = icc.readBytes()

        assertTrue("ICC profile must be at least a header + tag table", bytes.size > 132)

        val declaredSize = ((bytes[0].toInt() and 0xFF) shl 24) or
            ((bytes[1].toInt() and 0xFF) shl 16) or
            ((bytes[2].toInt() and 0xFF) shl 8) or
            (bytes[3].toInt() and 0xFF)
        assertEquals("ICC header size field must equal the file length", bytes.size, declaredSize)

        // 'acsp' profile file signature at offset 36 (ICC.1:2010 §7.2.10)
        assertEquals("ICC file signature must be 'acsp'", "acsp", String(bytes, 36, 4, Charsets.US_ASCII))
        // 'RGB ' colour space at offset 16, 'XYZ ' PCS at 20
        assertEquals("colour space must be RGB", "RGB ", String(bytes, 16, 4, Charsets.US_ASCII))
        assertEquals("PCS must be XYZ", "XYZ ", String(bytes, 20, 4, Charsets.US_ASCII))
        // 'mntr' display class at offset 12
        assertEquals("device class must be mntr", "mntr", String(bytes, 12, 4, Charsets.US_ASCII))
    }

    @Test
    fun testChartHasTheDimensionsTheSelfTestExpects() {
        // SpectralSelfTest.loadTestChart documents "載入固定測試圖檔 (768x512)".
        val png = File(assetsDir(), "test_chart/spectral_test_chart.png")
        val bytes = png.readBytes()
        assertTrue("PNG must start with the 8-byte signature", bytes.size > 33)
        assertEquals(0x89.toByte(), bytes[0])
        assertEquals('P'.code.toByte(), bytes[1])

        // IHDR width/height are big-endian at offsets 16..23 (signature 8 + len 4 + type 4).
        val w = ((bytes[16].toInt() and 0xFF) shl 24) or ((bytes[17].toInt() and 0xFF) shl 16) or
            ((bytes[18].toInt() and 0xFF) shl 8) or (bytes[19].toInt() and 0xFF)
        val h = ((bytes[20].toInt() and 0xFF) shl 24) or ((bytes[21].toInt() and 0xFF) shl 16) or
            ((bytes[22].toInt() and 0xFF) shl 8) or (bytes[23].toInt() and 0xFF)
        assertEquals("test chart width must match SpectralSelfTest expectation", 768, w)
        assertEquals("test chart height must match SpectralSelfTest expectation", 512, h)
    }
}

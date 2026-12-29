package com.spektrashoot.app.render

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * B3(ii) 色彩契約核對（#43 8188353258）：
 *
 * LibRaw 0.22.x `convert_to_rgb()` 的 `output_color = 4` 是 `out_rgb[3] = prophoto_rgb`
 * （src/tables/colorconst.cpp），ICC 名稱 "ProPhoto D65"。owner 要求以實際 vendored
 * LibRaw 矩陣/白點核對，而不是假設 native 註解或 RawColorConvert 任一方對：
 *  - vendored colorconst.cpp 的 prophoto_rgb 數值與 [RawColorConvert.LIBRAW_PROPHOTO_FROM_SRGB] 相同；
 *  - 它與 [RawColorConvert.PROPHOTO_LINEAR_TO_SRGB_LINEAR] 互為逆矩陣（容差 1e-3）；
 *  - 因此 native 註解「ProPhoto D65」與 Kotlin 的 D50→Bradford→sRGB 鏈描述同一個矩陣，兩者一致。
 *
 * 同時驗證原生輸入契約的誠實 metadata：白點、相機色彩設定來源、校正狀態（無實測校正 →
 * UNSUPPORTED_UNKNOWN，不冒充已校正），以及 raw ingress 不做任何 CCM 二次乘算。
 */
class RawColorProfileContractTest {

    private fun readRepoFile(rel: String): String {
        val candidates = listOf("app/src/main/$rel", "../app/src/main/$rel", "../../app/src/main/$rel")
        val file = candidates.map { File(it) }.firstOrNull { it.isFile }
            ?: error("找不到原始檔 $rel (cwd=${File(".").absolutePath})")
        return file.readText()
    }

    @Test
    fun librawVendoredProPhotoMatrixMatchesConstants() {
        val colorconst = readRepoFile("cpp/third_party/libraw/src/tables/colorconst.cpp")
        // 實際 vendored source 的 prophoto_rgb（sRGB(D65) → ProPhoto）九個數值
        val expected = listOf(
            "0.529317", "0.330092", "0.140588",
            "0.098368", "0.873465", "0.028169",
            "0.016879", "0.117663", "0.865457"
        )
        expected.forEach { assertTrue("colorconst.cpp 應含 $it", colorconst.contains(it)) }
        // Kotlin 常數與 vendored source 完全相同
        val kotlin = RawColorConvert.LIBRAW_PROPHOTO_FROM_SRGB
        assertEquals(9, kotlin.size)
        expected.forEachIndexed { i, v -> assertEquals(v.toDouble(), kotlin[i], 1e-12) }
    }

    @Test
    fun rawColorConvertMatrixIsInverseOfLibRawProPhotoMatrix() {
        // LibRaw 把 linear sRGB(D65) 乘上 prophoto_rgb 得到它的 ProPhoto 輸出；
        // RawColorConvert 必須是該矩陣的逆（ProPhoto → linear sRGB）。
        val inverse = RawColorConvert.inverse(RawColorConvert.LIBRAW_PROPHOTO_FROM_SRGB)
        val combined = RawColorConvert.PROPHOTO_LINEAR_TO_SRGB_LINEAR
        for (i in 0 until 9) {
            assertEquals("matrix[$i]", inverse[i], combined[i], 1e-3)
        }
        // 兩者相乘應為單位矩陣
        val product = RawColorConvert.multiply(combined, RawColorConvert.LIBRAW_PROPHOTO_FROM_SRGB)
        for (row in 0 until 3) {
            for (col in 0 until 3) {
                val want = if (row == col) 1.0 else 0.0
                assertEquals("product[$row,$col]", want, product[row * 3 + col], 1e-3)
            }
        }
        // 白點: ProPhoto white → sRGB linear white
        val white = RawColorConvert.applyMatrix(combined, 1.0, 1.0, 1.0)
        assertEquals(1.0, white[0], 0.01)
        assertEquals(1.0, white[1], 0.01)
        assertEquals(1.0, white[2], 0.01)
    }

    @Test
    fun rawColorConvertDocumentsLibRawProPhotoD65Equivalence() {
        val kt = readRepoFile("java/com/spektrashoot/app/render/RawColorConvert.kt")
        assertTrue(kt.contains("LIBRAW_PROPHOTO_FROM_SRGB"))
        assertTrue(kt.contains("prophoto_rgb"))
        assertTrue(kt.contains("ProPhoto D65"))
        // 已不是未核對的「D50 白點」單一說法，而是說明兩者為同一矩陣
        assertTrue(kt.contains("colorconst.cpp"))
        val cpp = readRepoFile("cpp/spektrashot_raw_ingress.cpp")
        assertTrue(cpp.contains("prophoto_rgb"))
        assertTrue(cpp.contains("ProPhoto D65"))
        assertTrue(cpp.contains("output_color = 4"))
    }

    @Test
    fun rawInputCarriesColourProvenanceMetadataWithoutClaimingCalibration() {
        val tmp = File.createTempFile("raw_provenance", ".dng").apply { deleteOnExit() }
        val base = RawLinearInput(
            width = 64, height = 48,
            sourceFile = tmp, sourceSha256 = "abc"
        )
        assertEquals("D65", base.whitePoint)
        assertEquals(RawLinearInput.CALIBRATION_UNSUPPORTED_UNKNOWN, base.calibrationStatus)
        assertEquals("UNSUPPORTED_UNKNOWN", base.calibrationStatus)
        assertEquals(RawLinearInput.CAMERA_PROFILE_UNKNOWN, base.cameraProfileSource)
        assertEquals("LIBRAW_AS_SHOT_WB", RawLinearInput.cameraProfileSourceOf("as_shot"))
        assertEquals("LIBRAW_FALLBACK_DAYLIGHT_WB", RawLinearInput.cameraProfileSourceOf("fallback_daylight"))
        assertEquals("UNKNOWN", RawLinearInput.cameraProfileSourceOf("unknown"))
        assertEquals("UNKNOWN", RawLinearInput.cameraProfileSourceOf(""))
    }

    @Test
    fun loadNativeRecordsProvenanceAndNeverMultipliesCCM() {
        val src = readRepoFile("java/com/spektrashoot/app/render/RawLinearInput.kt")
        assertTrue(src.contains("cameraProfileSource = cameraProfileSourceOf(wbSource[0] ?: \"unknown\")"))
        assertTrue(src.contains("calibrationStatus = CALIBRATION_UNSUPPORTED_UNKNOWN"))
        assertTrue(src.contains("whitePoint = \"D65\""))
        val cpp = readRepoFile("cpp/spektrashot_raw_ingress.cpp")
        // RAW ingress 不得把 Camera2 COLOR_CORRECTION_TRANSFORM 之類 CCM 再乘一次
        assertFalse(cpp.contains("COLOR_CORRECTION_TRANSFORM"))
        assertFalse(cpp.contains("color_correction_transform"))
        // 單一實際 transform：LibRaw 線性 + 自家 WB 選擇，加上 vc40 的單次 flip 拷貝
        assertTrue(cpp.contains("use_camera_wb"))
        assertTrue(cpp.contains("user_flip = 0"))
    }
}

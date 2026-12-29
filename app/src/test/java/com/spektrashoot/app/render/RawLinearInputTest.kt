package com.spektrashoot.app.render

import com.spektrashoot.app.render.RawLinearInput.Companion.sha256
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.FileOutputStream

/**
 * B1-RAW-LINEAR: RawLinearInput 資料結構與輔助函式測試。
 *
 * 驗證：
 *  - 像素尺寸 / stride / 黑白位 / CFA / 方向 欄位正確
 *  - estimatedFloatRgbBytes 與 pixelCount 計算正確
 *  - isValid() 嚴格檢查（尺寸 0、來源檔不存在、SHA 空白均為無效）
 *  - sha256() 對已知內容產生確定雜湊值
 *  - cfaName() 對四種 Bayer 模式與未知值正確
 */
class RawLinearInputTest {

    private val tmpSource = File.createTempFile("rawlinear_source", ".dng").apply { deleteOnExit() }

    private val base = RawLinearInput(
        width = 4032,
        height = 3024,
        stride = 8064,
        white = 16383,
        black = 1024,
        cfa = 0,
        orientation = 1,
        sourceFile = tmpSource,
        sourceSha256 = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"
    )

    @Test
    fun fieldsAreCorrect() {
        assertEquals(4032, base.width)
        assertEquals(3024, base.height)
        assertEquals(8064, base.stride)
        assertEquals(16383, base.white)
        assertEquals(1024, base.black)
        assertEquals(0, base.cfa)
        assertEquals(1, base.orientation)
        assertEquals("ProPhoto-RGB-linear", base.colorSpace)
        assertEquals("linear", base.transferTag)
    }

    @Test
    fun pixelCountAndFloatRgbBytes() {
        assertEquals(4032L * 3024L, base.pixelCount)
        // 4032*3024 * 3 channels * 4 bytes
        assertEquals(4032L * 3024L * 3L * 4L, base.estimatedFloatRgbBytes)
    }

    @Test
    fun isValidRequiresDimensionsAndSource() {
        assertTrue(base.isValid())
        assertFalse(base.copy(width = 0).isValid())
        assertFalse(base.copy(height = 0).isValid())
        assertFalse(base.copy(sourceFile = File("/nonexistent/empty.dng")).isValid())
        assertFalse(base.copy(sourceSha256 = "").isValid())
    }

    @Test
    fun sha256IsDeterministic() {
        val f = File.createTempFile("rawlinear_sha", ".bin").apply { deleteOnExit() }
        FileOutputStream(f).use { it.write("known-content".toByteArray()) }
        val h1 = sha256(f)
        val h2 = sha256(f)
        assertEquals(h1, h2)
        assertEquals(64, h1.length) // SHA-256 hex = 64 chars
    }

    @Test
    fun cfaNameCoversAllModes() {
        assertEquals("RGGB", RawLinearInput.cfaName(0))
        assertEquals("GRBG", RawLinearInput.cfaName(1))
        assertEquals("GBRG", RawLinearInput.cfaName(2))
        assertEquals("BGGR", RawLinearInput.cfaName(3))
        assertEquals("UNKNOWN(99)", RawLinearInput.cfaName(99))
    }

    // ---------------------------------------------------------------------
    // B1 contract: native wiring must be REAL LibRaw, not a stub/no-op.
    // ---------------------------------------------------------------------

    private fun repoFile(rel: String): File {
        val candidates = listOf(rel, "../$rel", "../../$rel")
        return candidates.map { File(it) }.firstOrNull { it.isFile }
            ?: throw AssertionError("$rel not found from ${File(".").absolutePath}")
    }

    private fun repoText(rel: String): String = repoFile(rel).readText()

    @Test
    fun nativeEntryPointsAreJvmStatic() {
        val src = repoText("app/src/main/java/com/spektrashoot/app/render/RawLinearInput.kt")
        for (name in listOf("nativeLoadRawLinear", "nativeCopyLinearRgb", "nativeReleaseRawLinear")) {
            val re = Regex("@JvmStatic\\s+external\\s+fun\\s+" + name + "\\b")
            assertTrue("$name must be @JvmStatic external fun (JNI symbol without Companion)",
                re.containsMatchIn(src))
        }
    }

    @Test
    fun nativeIngressUsesRealLibRawDemosaicPipeline() {
        val cpp = repoText("app/src/main/cpp/spektrashot_raw_ingress.cpp")
        assertTrue("must call libraw_init", cpp.contains("libraw_init("))
        assertTrue("must call libraw_open_file", cpp.contains("libraw_open_file("))
        assertTrue("must call libraw_unpack", cpp.contains("libraw_unpack("))
        assertTrue("must call libraw_dcraw_process (demosaic+colour)", cpp.contains("libraw_dcraw_process("))
        assertTrue("must request ProPhoto output (output_color = 4)", cpp.contains("output_color = 4"))
        assertTrue("must request linear gamma gamm[0]", cpp.contains("gamm[0] = 1.0"))
        assertTrue("must request linear gamma gamm[1]", cpp.contains("gamm[1] = 1.0"))
        assertTrue("must use SetIntArrayRegion for JNI out arrays",
            cpp.contains("SetIntArrayRegion("))
        assertFalse("must not use GetIntArrayElements/JNI_ABORT for outputs",
            cpp.contains("GetIntArrayElements("))
        assertFalse("must not ignore JNI writes", cpp.contains("JNI_ABORT"))
        assertTrue("must export nativeCopyLinearRgb",
            cpp.contains("Java_com_spektrashoot_app_render_RawLinearInput_nativeCopyLinearRgb"))
        assertTrue("must export nativeReleaseRawLinear",
            cpp.contains("Java_com_spektrashoot_app_render_RawLinearInput_nativeReleaseRawLinear"))
        assertTrue("must guard lifecycle with a handle table", cpp.contains("g_raw_handles"))
        assertTrue("must close LibRaw on release", cpp.contains("libraw_close("))
    }

    @Test
    fun cmakeLinksVendoredLibRawAndEnablesDefine() {
        val cmake = repoText("app/src/main/cpp/CMakeLists.txt")
        assertTrue(cmake.contains("SPEKTRASHOT_HAVE_LIBRAW=1"))
        assertTrue(cmake.contains("third_party/libraw"))
        assertTrue(cmake.contains("add_library(libraw STATIC"))
        assertTrue("spektrafilm_engine must link libraw",
            Regex("target_link_libraries\\(spektrafilm_engine[\\s\\S]*?\\blibraw\\b").containsMatchIn(cmake))
        assertTrue(repoFile("app/src/main/cpp/third_party/libraw/libraw/libraw.h").isFile)
        assertTrue(repoFile("app/src/main/cpp/third_party/libraw/src/libraw_c_api.cpp").isFile)
        assertTrue(repoFile("app/src/main/cpp/third_party/libraw/LICENSE.LGPL").isFile)
        assertTrue(repoFile("app/src/main/cpp/third_party/libraw/LICENSE.CDDL").isFile)
    }

    @Test
    fun renderCoordinatorRoutesDngThroughRawLinearNotBitmapFactory() {
        val rc = repoText("app/src/main/java/com/spektrashoot/app/render/RenderCoordinator.kt")
        assertFalse("old DNG JPEG fallback must be gone",
            rc.contains("falling back to JPEG path"))
        assertTrue("must open spectral session from linear buffer",
            rc.contains("openSessionFromLinear"))
        val dngCheck = "extension.equals(\"dng\""
        val previewIdx = rc.indexOf(dngCheck)
        assertTrue("preview DNG branch must exist", previewIdx >= 0)
        assertTrue("preview DNG branch must go through rawForPreview (admission inside)",
            rc.indexOf("rawForPreview(sourceFile, sourceKey)", previewIdx) in previewIdx until previewIdx + 400)
        val exportIdx = rc.indexOf(dngCheck, previewIdx + 1)
        assertTrue("export DNG branch must exist", exportIdx > previewIdx)
        val dngWindow = rc.substring(exportIdx, minOf(rc.length, exportIdx + 4000))
        val idxAdmit = dngWindow.indexOf("RawAdmissionPolicy.decide")
        val idxLoad = dngWindow.indexOf("RawLinearInput.loadNative")
        assertTrue("export DNG branch must admit against device budget before loading RawLinearInput",
            idxAdmit >= 0 && idxLoad > idxAdmit)
        assertTrue("export DNG branch must read geometry before admission",
            dngWindow.indexOf("RawAdmissionPolicy.readGeometry") in 0 until idxAdmit)
        assertTrue("raw handle and reservation must be released via releaseAll",
            rc.contains("RawLinearInput.releaseAll("))
        assertTrue("engine must expose openSessionFromLinear",
            repoText("app/src/main/java/com/spektrashoot/app/render/SpectralEngine.kt")
                .contains("fun openSessionFromLinear(buffer: ByteBuffer, width: Int, height: Int)"))
    }

    @Test
    fun realDngFixtureIsPresentAndPlausible() {
        val f = repoFile("app/src/androidTest/assets/dng/linear_test_64x64.dng")
        val bytes = f.readBytes()
        assertTrue("fixture must be a TIFF little-endian file", bytes.size > 1024 &&
            bytes[0] == 'I'.code.toByte() && bytes[1] == 'I'.code.toByte() && bytes[2] == 42.toByte())
        // IFD tag 50706 (DNGVersion) little-endian tag id 12 C6 appears in the IFD.
        val dngVersionTag = byteArrayOf(0x12, 0xC6.toByte())
        assertTrue("fixture must carry DNGVersion tag 50706",
            (0..bytes.size - 2).any { i -> (0..1).all { k -> bytes[i + k] == dngVersionTag[k] } })
    }
}

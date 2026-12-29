package com.spektrashoot.app.render

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * #43 8179431539 (D1 RAW admission / ownership) 的 JVM 單元測試：
 *  - RawAdmissionPolicy：幾何解析（合成 TIFF，不 decode）、20 B/px 峰值估算、准入邊界、取消
 *  - RawColorConvert：ProPhoto linear → sRGB 的矩陣/白點/primaries 數值正確性
 *  - 結構契約：C++ 一次性 shared_ptr 所有權、single-use 消耗、JNI Set*Region、
 *    loadNative try/finally、RenderCoordinator 先准入再 decode、FAST 不重載全尺寸 RAW
 */
class RawLinearAdmissionTest {

    // ── RawAdmissionPolicy ─────────────────────────────────────────────

    @Test
    fun estimatePeakBytesIsTwentyBytesPerPixel() {
        assertEquals(20L, RawAdmissionPolicy.RAW_IMAGE_BYTES_PER_PIXEL + RawAdmissionPolicy.PACKED_RGB_BYTES_PER_PIXEL)
        assertEquals(12_000_000L * 20L, RawAdmissionPolicy.estimatePeakBytes(4000, 3000))
        // 50MP：1,000,000,000 bytes = 20 B/px（下界，不低估）
        assertEquals(1_000_000_000L, RawAdmissionPolicy.estimatePeakBytes(8000, 6250))
        assertEquals(0L, RawAdmissionPolicy.estimatePeakBytes(0, 3000))
        assertEquals(0L, RawAdmissionPolicy.estimatePeakBytes(4000, -1))
    }

    @Test
    fun decideRejectsCancelledFirst() {
        val d = RawAdmissionPolicy.decide(4000, 3000, ceilingBytes = Long.MAX_VALUE, cancelled = true)
        assertFalse(d.admitted)
        assertEquals(RawAdmissionPolicy.REASON_CANCELLED, d.reason)
        assertEquals(240_000_000L, d.estimatedBytes)
    }

    @Test
    fun decideRejectsBadGeometryOrZeroCeiling() {
        assertEquals(RawAdmissionPolicy.REASON_BAD_GEOMETRY, RawAdmissionPolicy.decide(0, 3000, 1_000_000L).reason)
        assertEquals(RawAdmissionPolicy.REASON_BAD_GEOMETRY, RawAdmissionPolicy.decide(4000, 0, 1_000_000L).reason)
        assertEquals(RawAdmissionPolicy.REASON_BAD_GEOMETRY, RawAdmissionPolicy.decide(4000, 3000, 0L).reason)
        assertEquals(RawAdmissionPolicy.REASON_BAD_GEOMETRY, RawAdmissionPolicy.decide(4000, 3000, -5L).reason)
    }

    @Test
    fun decideAdmitsAtExactCeilingAndRejectsOneByteBelow() {
        val est = RawAdmissionPolicy.estimatePeakBytes(4000, 3000)
        val ok = RawAdmissionPolicy.decide(4000, 3000, est)
        assertTrue(ok.admitted)
        assertNull(ok.reason)
        assertEquals(est, ok.estimatedBytes)

        val denied = RawAdmissionPolicy.decide(4000, 3000, est - 1L)
        assertFalse(denied.admitted)
        assertEquals("RAW_ADMISSION:OVER_CEILING_${est - 1L}", denied.reason)
        assertEquals(est, denied.estimatedBytes)
    }

    /** 合成小端 TIFF：II/42/IFD@8，2 entries，LONG 型別。 */
    private fun littleEndianTiff(width: Int, height: Int): ByteArray {
        val buf = ByteBuffer.allocate(8 + 2 + 24 + 4).order(ByteOrder.LITTLE_ENDIAN)
        buf.put('I'.code.toByte()).put('I'.code.toByte())
        buf.putShort(42)
        buf.putInt(8)
        buf.putShort(2)
        buf.putShort(256).putShort(4).putInt(1).putInt(width)
        buf.putShort(257).putShort(4).putInt(1).putInt(height)
        buf.putInt(0)
        return buf.array()
    }

    @Test
    fun parseGeometryReadsLittleEndianTiffTags256And257() {
        val geom = RawAdmissionPolicy.parseGeometry(littleEndianTiff(4000, 3000))
        assertEquals(RawAdmissionPolicy.Size(4000, 3000), geom)
    }

    @Test
    fun parseGeometryReadsBigEndianAndShortType() {
        val buf = ByteBuffer.allocate(8 + 2 + 24 + 4).order(ByteOrder.BIG_ENDIAN)
        buf.put('M'.code.toByte()).put('M'.code.toByte())
        buf.putShort(42)
        buf.putInt(8)
        buf.putShort(2)
        // SHORT 型別（type=3），值放 offset 8 的高 2 bytes
        buf.putShort(256).putShort(3).putInt(1).putShort(1024).putShort(0)
        buf.putShort(257).putShort(3).putInt(1).putShort(768).putShort(0)
        buf.putInt(0)
        assertEquals(RawAdmissionPolicy.Size(1024, 768), RawAdmissionPolicy.parseGeometry(buf.array()))
    }

    @Test
    fun parseGeometryRejectsMalformedInput() {
        assertNull(RawAdmissionPolicy.parseGeometry(ByteArray(0)))
        assertNull(RawAdmissionPolicy.parseGeometry(ByteArray(4)))
        // 非 TIFF magic
        val badMagic = littleEndianTiff(100, 100).also { it[0] = 'X'.code.toByte() }
        assertNull(RawAdmissionPolicy.parseGeometry(badMagic))
        // 版本非 42
        val badVersion = littleEndianTiff(100, 100).also { it[2] = 43; it[3] = 0 }
        assertNull(RawAdmissionPolicy.parseGeometry(badVersion))
        // 截斷在 IFD 內
        val truncated = littleEndianTiff(100, 100).copyOf(12)
        assertNull(RawAdmissionPolicy.parseGeometry(truncated))
        // 缺 height tag
        val onlyWidth = ByteBuffer.allocate(8 + 2 + 12 + 4).order(ByteOrder.LITTLE_ENDIAN).apply {
            put('I'.code.toByte()).put('I'.code.toByte()).putShort(42).putInt(8).putShort(1)
            putShort(256).putShort(4).putInt(1).putInt(4000)
            putInt(0)
        }.array()
        assertNull(RawAdmissionPolicy.parseGeometry(onlyWidth))
    }

    @Test
    fun readGeometryReadsFromFileAndRejectsMissingOrShort() {
        val f = File.createTempFile("raw_geom_", ".dng")
        try {
            FileOutputStream(f).use { it.write(littleEndianTiff(6000, 4000)) }
            assertEquals(RawAdmissionPolicy.Size(6000, 4000), RawAdmissionPolicy.readGeometry(f))
        } finally {
            f.delete()
        }
        assertNull(RawAdmissionPolicy.readGeometry(File(f.parentFile, "does_not_exist_${System.nanoTime()}.dng")))
        val short = File.createTempFile("raw_short_", ".dng")
        try {
            FileOutputStream(short).use { it.write(byteArrayOf(1, 2, 3)) }
            assertNull(RawAdmissionPolicy.readGeometry(short))
        } finally {
            short.delete()
        }
    }

    // ── RawColorConvert ────────────────────────────────────────────────

    @Test
    fun combinedMatrixMapsProPhotoWhiteToOneOneOne() {
        val lin = RawColorConvert.applyMatrix(RawColorConvert.PROPHOTO_LINEAR_TO_SRGB_LINEAR, 1.0, 1.0, 1.0)
        // D50 白點經 Bradford → D65 → sRGB 線性後應為 (1,1,1)
        assertEquals(1.0, lin[0], 0.01)
        assertEquals(1.0, lin[1], 0.01)
        assertEquals(1.0, lin[2], 0.01)
        assertEquals(0xFF, RawColorConvert.proPhotoLinearToSrgb8(1f, 1f, 1f) ushr 24 and 0xFF)
        assertEquals(255, RawColorConvert.linearToSrgb8(1.0))
        assertEquals(0, RawColorConvert.linearToSrgb8(0.0))
    }

    @Test
    fun blackStaysBlackAndMidGrayUsesSrgbOetf() {
        assertEquals(0xFF000000.toInt(), RawColorConvert.proPhotoLinearToSrgb8(0f, 0f, 0f))
        // 18% 灰：sRGB 編碼約 118（不是把 0.18 直接乘 255 = 46）
        val v = RawColorConvert.linearToSrgb8(0.18)
        assertTrue("linearToSrgb8(0.18)=$v 應接近 118", v in 116..120)
    }

    @Test
    fun outOfGamutValuesClampInsteadOfWrapping() {
        val px = RawColorConvert.proPhotoLinearToSrgb8(4f, -2f, 0.5f)
        val r = px ushr 16 and 0xFF
        val g = px ushr 8 and 0xFF
        val b = px and 0xFF
        assertEquals(255, r)
        assertEquals(0, g)
        assertTrue(b in 1..254)
        // 0xFFFFFFFF 這種負值不得溢位成 alpha=0
        assertEquals(0xFF, px ushr 24 and 0xFF)
    }

    @Test
    fun multiplyIsRowMajor3x3() {
        val identity = doubleArrayOf(1.0, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 1.0)
        val m = doubleArrayOf(1.0, 2.0, 3.0, 4.0, 5.0, 6.0, 7.0, 8.0, 9.0)
        val out = RawColorConvert.multiply(m, identity)
        for (i in 0 until 9) assertEquals(m[i], out[i], 1e-12)
    }

    // ── 結構契約（不依賴 native library 載入） ────────────────────────────

    private fun readRepoFile(rel: String): String {
        val candidates = listOf("app/src/main/$rel", "../app/src/main/$rel", "../../app/src/main/$rel")
        val file = candidates.map { File(it) }.firstOrNull { it.isFile }
            ?: error("找不到原始檔 $rel (cwd=${File(".").absolutePath})")
        return file.readText()
    }

    @Test
    fun nativeIngressUsesSingleUseSharedPtrOwnership() {
        val cpp = readRepoFile("cpp/spektrashot_raw_ingress.cpp")
        // shared_ptr + custom deleter（任何 early return 都會 libraw_close）
        assertTrue(cpp.contains("std::shared_ptr<libraw_data_t>"))
        assertTrue(cpp.contains("libraw_close"))
        // 一次性消耗：copy 取走 map entry，函式結束 shared_ptr 歸零即釋放
        assertTrue(cpp.contains("takeRawEntry(handle)"))
        assertTrue(cpp.contains("g_raw_handles.erase") || cpp.contains("it = g_raw_handles.find"))
        // 輸出參數用 SetIntArrayRegion（不再用 GetIntArrayElements 寫出）
        assertTrue(Regex("SetIntArrayRegion\\s*\\(").containsMatchIn(cpp))
        assertFalse("不得用 GetIntArrayElements 寫輸出（JNI 複本會遺失）", cpp.contains("GetIntArrayElements"))
        // user_flip=0 保留感測器方向；metadata 另傳
        assertTrue(cpp.contains("user_flip = 0"))
        // 取消檢查（copy 前/中）
        assertTrue(cpp.contains("jniThreadInterrupted"))
    }

    @Test
    fun loadNativeHasTryFinallyAndReleasesHandleOnEveryPath() {
        val kt = readRepoFile("java/com/spektrashoot/app/render/RawLinearInput.kt")
        assertTrue(kt.contains("@JvmStatic"))
        assertTrue(Regex("external fun nativeLoadRawLinear").containsMatchIn(kt))
        // try/finally + 失敗路徑 release；copy 成功後 handle=0（單次消耗）
        assertTrue(kt.contains("finally"))
        assertTrue(kt.contains("if (handle != 0L) release(handle)"))
        assertTrue(kt.contains("handle = 0L"))
        // 回傳物件只擁有 caller buffer，不再帶長命 LibRaw 句柄
        assertTrue(kt.contains("nativeHandle = 0"))
        // FAST 退路先進正確色域轉換
        assertTrue(kt.contains("RawColorConvert.proPhotoLinearToSrgb8"))
        assertFalse(kt.contains("cfaName(cfa) == \"RGGB\" // assume"))
    }

    @Test
    fun renderCoordinatorAdmitsBeforeDecodeAndReusesRawForFastExport() {
        val rc = readRepoFile("java/com/spektrashoot/app/render/RenderCoordinator.kt")
        val previewStart = rc.indexOf("private fun rawForPreview")
        assertTrue(previewStart >= 0)
        val previewBody = rc.substring(previewStart, minOf(rc.length, previewStart + 2500))
        val idxParse = previewBody.indexOf("RawAdmissionPolicy.readGeometry")
        val idxDecide = previewBody.indexOf("RawAdmissionPolicy.decide")
        val idxLoad = previewBody.indexOf("RawLinearInput.loadNative")
        assertTrue("preview 必須先讀幾何", idxParse in 0 until idxLoad)
        assertTrue("preview 必須先准入再 loadNative", idxDecide in 0 until idxLoad)
        // export：有一次載入保留供 FAST 重用
        assertTrue(rc.contains("rawExportRetained"))
        assertTrue(rc.contains("匯出 RAW 解碼前准入拒絕"))
        // FAST 退路是有界轉換（不重載全尺寸 IntArray），且拒絕後明確失敗
        assertTrue(rc.contains("raw.toFastFallbackBitmap(policy().previewMaxLongEdge)"))
        assertTrue(rc.contains("RAW 記憶體准入拒絕（保留原檔，不重載）"))
        // 不可再無條件自己 loadNative（FAST 區塊只能經 rawExportRetained 或准入後 lazy load）
        val fastIdx = rc.indexOf("FAST 模式或 SPECTRAL 退回路徑")
        assertTrue(fastIdx > 0)
        val fastBody = rc.substring(fastIdx)
        assertFalse("FAST 退路不得直接無條件 loadNative", fastBody.contains("val raw = RawLinearInput.loadNative"))
    }

    @Test
    fun rawToFastBitmapIsGamutCorrectNotNaiveOetfOnProPhoto() {
        val kt = readRepoFile("java/com/spektrashoot/app/render/RawLinearInput.kt")
        val doc = kt.substring(kt.indexOf("fun toFastFallbackBitmap"), kt.indexOf("companion object"))
        assertTrue(doc.contains("RawColorConvert.proPhotoLinearToSrgb8"))
        // 確認不是把 ProPhoto 數值直接套 sRGB OETF 的舊寫法
        assertFalse(doc.contains("sRgbEncode") && doc.contains("floats.get(si)"))
    }
}

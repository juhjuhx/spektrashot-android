package com.spektrashoot.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.spektralab.engine.SpektraLabEngine
import com.spektrashoot.app.render.SpectralEngine
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * R97-V9-T1 / F05-B — 跨 Session **像素替換** 驗收。
 *
 * ## 這個檔案和 NativeSessionOwnershipInstrumentedTest 的分工
 *
 * `NativeSessionOwnershipInstrumentedTest` 走的是 `SpectralSession`，那條路徑
 * 外面包了 `JniTransactionLock`。它證明的是「交易不會被插入」—— 也就是
 * F05-A：被中斷的複製。它的 RED 失敗模式是「A 在競爭下拿到 null」。
 *
 * 但 F-05 還有第二條機制：**A 拿到 B 的像素**。只要 native 的
 * process-global `spk_result g_result` 沒有歸屬檢查，就會發生：
 *
 * ```
 * A.renderBegin()   -> g_result 歸 A
 * B.renderBegin()   -> g_result 被覆寫成 B 的結果
 * A.copyArgbRange() -> A 讀到 B 的像素，而且「成功」
 * ```
 *
 * 這種情況不會回 null，不會拋例外，只是安靜地給出別人的畫面 ——
 * `JniTransactionLock` 擋得住（它會讓 A 的整段交易獨佔），
 * 但**繞過 Kotlin 鎖直接呼叫 native** 時擋不住。所以本測試刻意
 * 不使用 `SpectralSession`，而是直接用 `SpektraLabEngine.Session`，
 * 讓 native 的歸屬檢查自己接受檢驗。
 *
 * ## 判準（oracle）
 *
 * 管線帶種子噪聲，同一 Session 連續渲染**不是**逐位元決定性的
 * （見 NativeDeterminismProbeInstrumentedTest）。但**首次**渲染對相同
 * 輸入是穩定的，且不同輸入必然不同。因此：
 *
 *  - 用兩張可明確區分的輸入（紅底 / 藍底）建立 A、B。
 *  - 先各自單獨跑一次，記下 `hashA`、`hashB`，並斷言 `hashA != hashB`。
 *  - 競爭時，A 複製到的指紋必須是 `hashA` 或「被拒絕」，
 *    **永遠不得**等於 `hashB`。
 *
 * 這正是「替換」與「中斷」的差別：中斷會 null，替換會給出 `hashB`。
 *
 * ## 環境限制
 *
 * 模擬器若無 Vulkan 後端，`SpektraLabEngine.create()` 會拋例外，
 * 本測試記錄 `JNI_NATIVE_ACCEPTANCE_PENDING` 並 Assume 跳過，
 * 而不是假裝通過。
 */
@RunWith(AndroidJUnit4::class)
class NativePixelSubstitutionInstrumentedTest {

    private var engine: SpektraLabEngine? = null
    private var unavailableReason: String? = null
    private val opened = mutableListOf<SpektraLabEngine.Session>()

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        engine = try {
            SpektraLabEngine.prepare(context.applicationInfo.nativeLibraryDir)
            val resourcesDir = SpectralEngine.ensureResourcesExtracted(context)
            SpektraLabEngine.create(resourcesDir.absolutePath)
        } catch (t: Throwable) {
            unavailableReason = "SpektraLabEngine.create failed: ${t.javaClass.name}: ${t.message}"
            android.util.Log.w("NativePixelSubstitution", "JNI_NATIVE_ACCEPTANCE_PENDING — $unavailableReason")
            null
        }
    }

    @After
    fun tearDown() {
        opened.forEach { runCatching { it.close() } }
        opened.clear()
        runCatching { engine?.close() }
        engine = null
    }

    // ------------------------------------------------------------------ 輸入

    /**
     * 紅底與藍底兩張圖，色彩通道完全分離，任何有意義的渲染都會讓它們的
     * 指紋不同。灰階或相近色不安全 —— 底片模擬可能把差異壓平。
     */
    private fun solidBitmap(r: Int, g: Int, b: Int, size: Int = 64): Bitmap {
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        for (y in 0 until size) {
            for (x in 0 until size) {
                // 疊一個輕微的空間梯度，避免完全平坦的圖讓某些管線退化。
                val nudge = ((x + y) * 2 / (size * 2 - 2)) and 0x0F
                bmp.setPixel(
                    x, y,
                    Color.argb(255, (r + nudge).coerceAtMost(255), g, (b - nudge).coerceAtLeast(0))
                )
            }
        }
        return bmp
    }

    private fun toDirectRgbFloat(bitmap: Bitmap): ByteBuffer {
        val w = bitmap.width
        val h = bitmap.height
        val buffer = ByteBuffer.allocateDirect(w * h * 3 * 4).order(ByteOrder.nativeOrder())
        val floats = buffer.asFloatBuffer()
        val row = IntArray(w)
        for (y in 0 until h) {
            bitmap.getPixels(row, 0, w, 0, y, w, 1)
            for (x in 0 until w) {
                val c = row[x]
                floats.put(((c shr 16) and 0xFF) / 255.0f)
                floats.put(((c shr 8) and 0xFF) / 255.0f)
                floats.put((c and 0xFF) / 255.0f)
            }
        }
        buffer.rewind()
        return buffer
    }

    private fun openRaw(bitmap: Bitmap): SpektraLabEngine.Session? {
        val eng = engine ?: return null
        val session = runCatching {
            eng.openSession(toDirectRgbFloat(bitmap), bitmap.width, bitmap.height, 3)
        }.getOrElse { t ->
            unavailableReason = "openSession failed: ${t.javaClass.name}: ${t.message}"
            android.util.Log.w("NativePixelSubstitution", "JNI_NATIVE_ACCEPTANCE_PENDING — $unavailableReason")
            return null
        }
        opened += session
        return session
    }

    private fun requireEngine() {
        org.junit.Assume.assumeTrue(
            "JNI_NATIVE_ACCEPTANCE_PENDING — native backend unavailable: $unavailableReason",
            engine != null
        )
    }

    // --------------------------------------------------------------- 交易輔助

    /**
     * Render → Copy → End 的完整交易，回傳像素指紋。
     * 直接呼叫 native Session，不經過 `JniTransactionLock` —— 這是本測試的重點。
     */
    private fun renderCopyEndFingerprint(session: SpektraLabEngine.Session): Long {
        val dims = session.renderBegin("live")
        assertNotNull("renderBegin must return dimensions", dims)
        val w = dims!![0]
        val h = dims[1]
        assertTrue("renderBegin must report a positive size", w > 0 && h > 0)

        val fingerprint = try {
            val pixels = IntArray(w * h)
            var row = 0
            while (row < h) {
                val chunk = 256.coerceAtMost(h - row)
                val copied = session.copyArgbRange(pixels, row, chunk)
                assertEquals(
                    "copyArgbRange must return every requested pixel (row=$row chunk=$chunk)",
                    chunk * w, copied
                )
                row += chunk
            }
            fingerprintOf(pixels)
        } finally {
            session.renderEnd()
        }
        return fingerprint
    }

    private fun fingerprintOf(pixels: IntArray): Long {
        var h = 1125899906842597L
        for (px in pixels) h = 31 * h + px.toLong()
        return h
    }

    /** 只做 renderBegin + copy，不呼叫 renderEnd —— 用來保持交易開著。 */
    private fun beginAndCopy(session: SpektraLabEngine.Session): Long {
        val dims = session.renderBegin("live")
        assertNotNull("renderBegin must return dimensions", dims)
        val w = dims!![0]
        val h = dims[1]
        val pixels = IntArray(w * h)
        var row = 0
        while (row < h) {
            val chunk = 256.coerceAtMost(h - row)
            val copied = session.copyArgbRange(pixels, row, chunk)
            assertEquals("copy must return every requested pixel", chunk * w, copied)
            row += chunk
        }
        return fingerprintOf(pixels)
    }

    // ------------------------------------------------------------------ 基準

    /**
     * 建立判準本身：紅底與藍底的首次渲染必須得到不同指紋。
     *
     * 若這一條不成立，「A 拿到 B 的像素」就無法用指紋偵測，
     * 後面的斷言會變成空話。先證明 oracle 有效，再用它測缺陷。
     */
    @Test
    fun distinctInputs_produceDistinctFingerprints() {
        requireEngine()
        val a = openRaw(solidBitmap(235, 20, 20)) ?: return
        val hashA = renderCopyEndFingerprint(a)

        val b = openRaw(solidBitmap(20, 20, 235)) ?: return
        val hashB = renderCopyEndFingerprint(b)

        android.util.Log.w("NativePixelSubstitution", "distinct-input hashes: red=$hashA blue=$hashB")
        assertFalse(
            "the fingerprint oracle is only useful if two clearly different inputs render " +
                "differently; red=$hashA blue=$hashB",
            hashA == hashB
        )
    }

    /**
     * 同一輸入的兩個 Session 首次渲染必須一致 —— 這是「A 競爭前後應相同」的前提。
     */
    @Test
    fun sameInput_twoSessions_produceSameFingerprint() {
        requireEngine()
        val a = openRaw(solidBitmap(235, 20, 20)) ?: return
        val hashA = renderCopyEndFingerprint(a)
        val b = openRaw(solidBitmap(235, 20, 20)) ?: return
        val hashB = renderCopyEndFingerprint(b)
        assertEquals(
            "two sessions fed identical pixels must render identically on their first render",
            hashA, hashB
        )
    }

    // -------------------------------------------------------------- F05-B 核心

    /**
     * **F05-B 主測**：A 的 Render→Copy 交易期間，B 的 renderBegin 覆寫了
     * process-global 結果槽。A 的 copyArgbRange 必須被拒絕，或至少
     * 不得交出 B 的像素。
     *
     * 這是「替換」而非「中斷」：如果 native 沒有 `g_result_owned_by` 檢查，
     * A 會**成功**複製到 B 的畫面，指紋等於 hashB。
     */
    @Test
    fun sessionA_copyAfterCompetingRenderBegin_neverReceivesSessionBPixels() {
        requireEngine()

        // 基準：各自單獨跑一次，取得兩個參考指紋。
        val baselineA = openRaw(solidBitmap(235, 20, 20)) ?: return
        val hashA = renderCopyEndFingerprint(baselineA)

        val baselineB = openRaw(solidBitmap(20, 20, 235)) ?: return
        val hashB = renderCopyEndFingerprint(baselineB)

        assertFalse("precondition: the two inputs must render differently", hashA == hashB)

        // 競爭：A 開交易，B 在 A 複製之前插入自己的 renderBegin。
        val a = openRaw(solidBitmap(235, 20, 20)) ?: return
        val b = openRaw(solidBitmap(20, 20, 235)) ?: return

        val dimsA = a.renderBegin("live")
        assertNotNull("A's renderBegin must succeed", dimsA)
        val wa = dimsA!![0]
        val ha = dimsA[1]

        // B 的 renderBegin 會把 g_result 的所有權改成 B。
        val dimsB = b.renderBegin("live")
        assertNotNull("B's renderBegin must succeed", dimsB)

        // 現在 A 試著讀「自己的」結果。
        val pixelsA = IntArray(wa * ha)
        var observedHashA: Long? = null
        var rejected = false
        try {
            var row = 0
            while (row < ha) {
                val chunk = 256.coerceAtMost(ha - row)
                val copied = a.copyArgbRange(pixelsA, row, chunk)
                if (copied < chunk * wa) {
                    rejected = true
                    break
                }
                row += chunk
            }
            if (!rejected) observedHashA = fingerprintOf(pixelsA)
        } catch (t: Throwable) {
            rejected = true
            android.util.Log.w(
                "NativePixelSubstitution",
                "A's copy was refused (expected): ${t.javaClass.simpleName}: ${t.message}"
            )
        }

        try {
            assertTrue(
                "A must either be refused or receive its own pixels — never B's",
                rejected || observedHashA == hashA
            )
            assertFalse(
                "F-05 PIXEL SUBSTITUTION: session A copied session B's pixels " +
                    "(A got hash=$observedHashA which is B's $hashB). " +
                    "The native result slot has no ownership check.",
                observedHashA == hashB
            )
        } finally {
            runCatching { a.renderEnd() }
            runCatching { b.renderEnd() }
        }
    }

    /**
     * A 的 renderEnd 不得釋放 B 的結果槽。
     *
     * `nativeRenderEnd` 若無條件呼叫 `g_result_release()`，A 結束自己的交易時
     * 會把 B 剛渲染好的結果一起釋放掉；B 之後的 copy 就會失敗（或拿到
     * 已釋放的記憶體）。所有權檢查必須同時保護「釋放」。
     */
    @Test
    fun sessionA_renderEnd_doesNotFreeSessionBResult() {
        requireEngine()

        val baselineB = openRaw(solidBitmap(20, 20, 235)) ?: return
        val hashB = renderCopyEndFingerprint(baselineB)

        val a = openRaw(solidBitmap(235, 20, 20)) ?: return
        val b = openRaw(solidBitmap(20, 20, 235)) ?: return

        assertNotNull("A's renderBegin must succeed", a.renderBegin("live"))
        val dimsB = b.renderBegin("live")
        assertNotNull("B's renderBegin must succeed", dimsB)
        val wb = dimsB!![0]
        val hb = dimsB[1]

        // A 結束「自己的」交易 —— 它已經不擁有結果槽了。
        a.renderEnd()

        // B 的結果必須完好無損。
        val pixelsB = IntArray(wb * hb)
        var row = 0
        while (row < hb) {
            val chunk = 256.coerceAtMost(hb - row)
            val copied = b.copyArgbRange(pixelsB, row, chunk)
            assertEquals(
                "session A's renderEnd must not have freed session B's result slot " +
                    "(B copy failed at row=$row)",
                chunk * wb, copied
            )
            row += chunk
        }
        val observedB = fingerprintOf(pixelsB)
        runCatching { b.renderEnd() }

        assertEquals(
            "B's pixels must survive A's renderEnd",
            hashB, observedB
        )
    }

    /**
     * 重複交錯：多輪 Render/Copy/End，每輪都讓 B 在 A 之前插入。
     * 單輪通過可能是時序巧合，重複 8 輪才有說服力。
     */
    @Test
    fun repeatedInterleavings_neverCrossContaminate() {
        requireEngine()

        val baselineA = openRaw(solidBitmap(235, 20, 20)) ?: return
        val hashA = renderCopyEndFingerprint(baselineA)
        val baselineB = openRaw(solidBitmap(20, 20, 235)) ?: return
        val hashB = renderCopyEndFingerprint(baselineB)
        assertFalse("precondition: inputs must differ", hashA == hashB)

        var refusals = 0
        var ownPixels = 0

        repeat(8) { round ->
            val a = openRaw(solidBitmap(235, 20, 20)) ?: return
            val b = openRaw(solidBitmap(20, 20, 235)) ?: return

            val dimsA = a.renderBegin("live")
            assertNotNull("round $round: A renderBegin", dimsA)
            val wa = dimsA!![0]
            val ha = dimsA[1]

            assertNotNull("round $round: B renderBegin", b.renderBegin("live"))

            val pixels = IntArray(wa * ha)
            var copiedAll = true
            try {
                var row = 0
                while (row < ha) {
                    val chunk = 256.coerceAtMost(ha - row)
                    if (a.copyArgbRange(pixels, row, chunk) < chunk * wa) {
                        copiedAll = false
                        break
                    }
                    row += chunk
                }
            } catch (t: Throwable) {
                copiedAll = false
            }

            if (!copiedAll) {
                refusals++
            } else {
                val got = fingerprintOf(pixels)
                assertFalse(
                    "round $round: A received B's pixels (hash=$got) — global slot not owned",
                    got == hashB
                )
                if (got == hashA) ownPixels++
            }

            runCatching { a.renderEnd() }
            runCatching { b.renderEnd() }
        }

        android.util.Log.w(
            "NativePixelSubstitution",
            "8 interleaved rounds: refused=$refusals ownPixels=$ownPixels"
        )
        assertTrue(
            "every round must be either refused or correct; refusals=$refusals ownPixels=$ownPixels",
            refusals + ownPixels == 8
        )
    }

    /**
     * 競爭期間關閉 B：A 的交易不得因此崩潰或拿到垃圾。
     *
     * close 會走 `nativeCloseSession`，它會在自己的交易結束後釋放結果槽。
     * 若它無條件釋放，A 的結果也會被帶走。
     */
    @Test
    fun closingSessionBDuringContention_leavesSessionAConsistent() {
        requireEngine()

        val baselineA = openRaw(solidBitmap(235, 20, 20)) ?: return
        val hashA = renderCopyEndFingerprint(baselineA)

        val a = openRaw(solidBitmap(235, 20, 20)) ?: return
        val b = openRaw(solidBitmap(20, 20, 235)) ?: return

        val dimsA = a.renderBegin("live")
        assertNotNull("A renderBegin", dimsA)
        val wa = dimsA!![0]
        val ha = dimsA[1]

        // B 先渲染，然後被關閉。
        assertNotNull("B renderBegin", b.renderBegin("live"))
        b.close()

        // A 現在讀自己的結果：必須是拒絕或自己的像素，不得是垃圾。
        val pixels = IntArray(wa * ha)
        var copiedAll = true
        try {
            var row = 0
            while (row < ha) {
                val chunk = 256.coerceAtMost(ha - row)
                if (a.copyArgbRange(pixels, row, chunk) < chunk * wa) {
                    copiedAll = false
                    break
                }
                row += chunk
            }
        } catch (t: Throwable) {
            copiedAll = false
        }

        if (copiedAll) {
            assertEquals(
                "A's pixels after B was closed must still be A's own",
                hashA, fingerprintOf(pixels)
            )
        }
        runCatching { a.renderEnd() }
    }
}

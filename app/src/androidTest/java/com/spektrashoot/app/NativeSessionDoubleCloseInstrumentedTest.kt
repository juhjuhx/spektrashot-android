package com.spektrashoot.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.spektralab.engine.SpektraLabEngine
import com.spektrashoot.app.render.SpectralEngine
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * R97-V9-T1 / F05-B 附帶發現 — 原生 Session 重複關閉會雙重釋放。
 *
 * ## 這是怎麼找到的
 *
 * 寫 `NativePixelSubstitutionInstrumentedTest` 時，其中一個測試自己呼叫了
 * `session.close()`，`@After` 又關一次。instrumentation 不是回報斷言失敗，
 * 而是 `Process crashed`，logcat 給出：
 *
 * ```
 * Abort message: 'Scudo ERROR: invalid chunk state when deallocating address 0x...'
 * ```
 *
 * 也就是 `spk_session_release()` 對同一個指標跑了兩次。
 *
 * ## 為什麼 Kotlin 層的保護擋不住
 *
 * `SpectralSession.close()` 有 `SessionClosePolicy.closeGuarded`（R97-C06），
 * 但那是**那個類別**的紀律。`SpektraLabEngine.Session` 是公開的 Java API，
 * 它的 `close()` 只有 `if (handle != 0)`，而 `handle` 是 `final` 且永遠
 * 不會歸零 —— 所以第二次 close 一定會再打一次 JNI。
 *
 * 原生端的 `nativeCloseSession` 也只檢查 `if (!sessionHandle) return;`，
 * 沒有檢查該 handle 是否還在 `g_sessions` 註冊表裡，於是照樣呼叫
 * `spk_session_release`。這不是呼叫者的錯，是**原生邊界沒有 fail-closed**。
 *
 * ## 這幾條測試的意義
 *
 * 重複關閉不是惡意行為，是正常程式碼會發生的事：`use { }` 區塊、
 * 例外路徑、`@After` 清理、Activity 重建，都可能讓 close 跑兩次。
 * 記憶體安全缺陷不該靠呼叫者守紀律。
 */
@RunWith(AndroidJUnit4::class)
class NativeSessionDoubleCloseInstrumentedTest {

    private var engine: SpektraLabEngine? = null
    private var unavailableReason: String? = null

    private fun engineOrSkip(): SpektraLabEngine? {
        if (engine != null) return engine
        val context = ApplicationProvider.getApplicationContext<Context>()
        engine = try {
            SpektraLabEngine.prepare(context.applicationInfo.nativeLibraryDir)
            val resourcesDir = SpectralEngine.ensureResourcesExtracted(context)
            SpektraLabEngine.create(resourcesDir.absolutePath)
        } catch (t: Throwable) {
            unavailableReason = "${t.javaClass.name}: ${t.message}"
            android.util.Log.w(
                "NativeDoubleClose",
                "JNI_NATIVE_ACCEPTANCE_PENDING — $unavailableReason"
            )
            null
        }
        return engine
    }

    private fun solidBitmap(r: Int, g: Int, b: Int, size: Int = 32): Bitmap {
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        for (y in 0 until size) for (x in 0 until size) {
            bmp.setPixel(x, y, Color.argb(255, r, g, b))
        }
        return bmp
    }

    private fun directRgb(bitmap: Bitmap): ByteBuffer {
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

    private fun open(bitmap: Bitmap = solidBitmap(200, 60, 60)): SpektraLabEngine.Session? {
        val eng = engineOrSkip() ?: return null
        return runCatching { eng.openSession(directRgb(bitmap), bitmap.width, bitmap.height, 3) }
            .getOrElse { t ->
                unavailableReason = "openSession: ${t.javaClass.name}: ${t.message}"
                null
            }
    }

    /**
     * **RED**：同一個 Session 關閉兩次。
     *
     * 修復前這裡不是斷言失敗，是整個 instrumentation 程序被 SIGABRT 帶走
     * （Scudo 偵測到 invalid chunk state），因為 `spk_session_release`
     * 對同一個指標跑了兩次。
     */
    @Test
    fun closingSameSessionTwice_doesNotDoubleFree() {
        val session = open() ?: run {
            org.junit.Assume.assumeTrue("JNI_NATIVE_ACCEPTANCE_PENDING — $unavailableReason", false)
            return
        }

        session.close()
        // 第二次關閉：必須是 no-op，不得再進 native 釋放。
        session.close()

        // 能走到這裡就代表程序還活著。
        assertTrue("the process must survive a repeated close()", true)
    }

    /** 關閉三次同樣必須安全 —— 三次不是特例，只是第二次的推廣。 */
    @Test
    fun closingSameSessionThreeTimes_isStillSafe() {
        val session = open() ?: run {
            org.junit.Assume.assumeTrue("JNI_NATIVE_ACCEPTANCE_PENDING — $unavailableReason", false)
            return
        }
        session.close()
        session.close()
        session.close()
        assertTrue("three closes must be as safe as two", true)
    }

    /**
     * 關閉後對其他 Session 的操作不得被影響。
     *
     * 這條把「雙重釋放」的影響面固定下來：即使 B 被關了兩次，
     * A 仍必須能正常 render/copy/end。修復前程序根本活不到這裡。
     */
    @Test
    fun doubleClosedSession_doesNotDisturbAnotherLiveSession() {
        val eng = engineOrSkip() ?: run {
            org.junit.Assume.assumeTrue("JNI_NATIVE_ACCEPTANCE_PENDING — $unavailableReason", false)
            return
        }

        val a = open(solidBitmap(200, 60, 60))
        val b = open(solidBitmap(60, 60, 200))
        assertNotNull("both sessions must open", a)
        assertNotNull("both sessions must open", b)

        b!!.close()
        b.close()

        val dims = a!!.renderBegin("live")
        assertNotNull("A must still render after B was double-closed", dims)
        val w = dims!![0]
        val h = dims[1]
        val pixels = IntArray(w * h)
        var row = 0
        var total = 0
        while (row < h) {
            val chunk = 256.coerceAtMost(h - row)
            val copied = a.copyArgbRange(pixels, row, chunk)
            if (copied < chunk * w) break
            total += copied
            row += chunk
        }
        a.renderEnd()

        assertTrue(
            "A must have copied its whole frame, got $total of ${w * h}",
            total == w * h
        )
        a.close()
        eng.close()
        engine = null
    }
}

package com.spektrashoot.app

import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.spektrashoot.app.render.SpectralEngine
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith

/**
 * R97-V8-T2 診斷 — 渲染是否為決定性？
 *
 * 在斷言「兩個 Session 不得互相污染」之前，必須先確認
 * 「同一個 Session 連續渲染兩次是否產生相同像素」。
 * 若渲染本身帶噪聲，指紋比對就不能用來偵測跨 Session 污染，
 * 那只會得到一個假缺陷。
 */
@RunWith(AndroidJUnit4::class)
class NativeDeterminismProbeInstrumentedTest {

    private fun gradient(width: Int = 64, height: Int = 64): Bitmap {
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        for (y in 0 until height) {
            for (x in 0 until width) {
                val r = (x * 255 / (width - 1)) and 0xFF
                val g = (y * 255 / (height - 1)) and 0xFF
                bmp.setPixel(x, y, Color.argb(255, r, g, 128))
            }
        }
        return bmp
    }

    private fun fingerprint(bitmap: Bitmap): Long {
        var h = 1125899906842597L
        val row = IntArray(bitmap.width)
        for (y in 0 until bitmap.height) {
            bitmap.getPixels(row, 0, bitmap.width, 0, y, bitmap.width, 1)
            for (x in 0 until bitmap.width) h = 31 * h + row[x].toLong()
        }
        return h
    }

    /**
     * 記錄事實：同一個 Session 連續渲染**不是**逐位元決定性的。
     *
     * 這不是缺陷，是管線設計 —— 顆粒與光暈帶種子噪聲。這個測試存在
     * 是為了防止有人（包括我）再寫出「A 前後兩次渲染應該相同」的斷言：
     * 那種斷言會產生看起來很像 F-05 的假缺陷。
     *
     * 斷言的是**穩定性質**而非具體數值：多次渲染至少要有兩個不同指紋，
     * 且每次都能產生 bitmap。
     */
    @Test
    fun sameSessionRepeatedRender_isStochasticByDesign() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        val ready = SpectralEngine.initialize(ctx)
        org.junit.Assume.assumeTrue("native unavailable", ready)

        val session = SpectralEngine.openSession(gradient())
        assertNotNull("session must open", session)
        val s = session!!

        val hashes = (1..4).map {
            val bmp = s.renderLive()
            assertNotNull("every render must produce a bitmap", bmp)
            fingerprint(bmp!!)
        }
        android.util.Log.w("DeterminismProbe", "same-session hashes: $hashes")
        org.junit.Assert.assertTrue(
            "rendering carries seeded noise, so repeated renders differ; " +
                "if this ever becomes deterministic the note above must be revisited",
            hashes.distinct().size > 1
        )
        s.close()
    }

    @Test
    fun twoSessionsSameInput_produceSameFingerprint() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        val ready = SpectralEngine.initialize(ctx)
        org.junit.Assume.assumeTrue("native unavailable", ready)

        val a = SpectralEngine.openSession(gradient())
        val b = SpectralEngine.openSession(gradient())
        assertNotNull(a); assertNotNull(b)

        val ha = fingerprint(a!!.renderLive()!!)
        val hb = fingerprint(b!!.renderLive()!!)

        android.util.Log.w("DeterminismProbe", "two-session hashes: a=$ha b=$hb")
        org.junit.Assert.assertEquals(
            "identical input must render identically in different sessions",
            ha, hb
        )
        a.close(); b.close()
    }
}

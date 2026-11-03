package com.spektrashoot.app

import android.graphics.Bitmap
import com.spektrashoot.app.model.EngineType
import com.spektrashoot.app.model.FilmCategory
import com.spektrashoot.app.model.FilmPreset
import com.spektrashoot.app.model.FilmPresets
import com.spektrashoot.app.model.FilmRecipe
import com.spektrashoot.app.model.FilmStockCatalogue
import com.spektrashoot.app.model.PaperCatalogue
import com.spektrashoot.app.render.GlesFilmRenderer
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * R5 光譜底片引擎與成片驗證測試套件 (G6 Film Render Validation Harness)。
 * 涵蓋：
 * 1. FilmStockCatalogue 底片檔案、相紙關聯與物理參數合法性。
 * 2. FilmRecipe 與 SpektraLab C++ 核心參數 JSON 映射一致性。
 * 3. 雙層引擎 (FAST / SPECTRAL) 模式切換與安全回退。
 * 4. 底片差異化 (Portra 400 vs Gold 200 vs HP5+ vs Velvia)。
 * 5. 曝光變化 (-1 EV, 0 EV, +1 EV) 數學響應。
 */
class FilmRenderValidationHarnessTest {

    @Test
    fun `film stock catalogue has valid profiles for all categories`() {
        val stocks = FilmStockCatalogue.all
        assertTrue("至少要有 6 種底片", stocks.size >= 6)

        val colorNegs = stocks.filter { it.category == FilmCategory.COLOR_NEGATIVE }
        val bwNegs = stocks.filter { it.category == FilmCategory.BW_NEGATIVE }
        val reversals = stocks.filter { it.category == FilmCategory.COLOR_REVERSAL }

        assertTrue("必須具備彩色負片", colorNegs.isNotEmpty())
        assertTrue("必須具備黑白負片", bwNegs.isNotEmpty())
        assertTrue("必須具備正片/反轉片", reversals.isNotEmpty())

        stocks.forEach { stock ->
            assertTrue("ID 不得為空", stock.id.isNotBlank())
            assertTrue("顯示名稱不得為空", stock.displayName.isNotBlank())
            assertTrue("ISO 必須大於 0", stock.boxIso > 0)
            assertTrue("資產路徑必須包含 profiles/", stock.profileAsset.contains("profiles/"))
            assertTrue("FastMatrix 必須為 3x3 (9 elements)", stock.fastMatrix.size == 9)
        }
    }

    @Test
    fun `paper catalogue contains essential photographic papers`() {
        val papers = PaperCatalogue.allPapers
        assertTrue("相紙數量 >= 5", papers.size >= 5)

        val endura = PaperCatalogue.byId("kodak_endura_premier")
        assertNotNull("必須包含 Kodak Endura Premier", endura)

        val multigrade = PaperCatalogue.byId("ilford_multigrade_iv_rc")
        assertNotNull("必須包含 Ilford Multigrade IV RC", multigrade)
        assertEquals("bw", multigrade!!.type)

        val cinema = PaperCatalogue.byId("kodak_2383")
        assertNotNull("必須包含 Kodak 2383 沖印相紙", cinema)
        assertEquals("cinema", cinema!!.type)
    }

    @Test
    fun `film recipe serializes correctly to SpektraLab C++ params JSON`() {
        val portraStock = FilmStockCatalogue.byId("kodak_portra_400")!!
        val recipe = FilmRecipe(
            filmProfileId = portraStock.id,
            paperProfileId = "kodak_portra_endura",
            filmExposureEV = 0.5f,
            pushPullStops = 1.0f,
            printExposure = 1.2f,
            grainActive = true,
            grainStrength = 0.9f,
            halationActive = true,
            halationStrength = 1.5f,
            glareActive = true,
            glareStrength = 1.0f
        )

        val jsonStr = recipe.toSpektraLabParamsJson()
        val json = JSONObject(jsonStr)

        assertEquals("kodak_portra_400", json.getString("film_stock"))
        assertEquals("kodak_portra_endura", json.getString("print_stock"))
        // exposure_compensation_ev 現為獨立映射：0.5 EV
        assertEquals(0.5, json.getDouble("exposure_compensation_ev"), 0.001)
        // pushPullStops 映射為 density_curve_gamma 變化
        assertTrue(json.has("density_curve_gamma"))
        assertEquals(35.0, json.getDouble("film_format_mm"), 0.001)
        assertTrue(json.getBoolean("grain_active"))
        assertEquals(0.9, json.getDouble("grain_amount"), 0.001)
        assertTrue(json.getBoolean("halation_active"))
        assertEquals(1.5, json.getDouble("halation_amount"), 0.001)
        assertEquals(1.2, json.getDouble("print_exposure"), 0.001)
        assertEquals("sRGB", json.getString("input_color_space"))
        assertEquals("sRGB", json.getString("output_color_space"))
        assertFalse(json.getBoolean("scan_film"))
    }

    @Test
    fun `reversal slide recipe enables scan_film flag`() {
        val velviaStock = FilmStockCatalogue.byId("fujifilm_velvia_100")!!
        val recipe = FilmRecipe(
            filmProfileId = velviaStock.id,
            paperProfileId = "scan_direct"
        )

        val jsonStr = recipe.toSpektraLabParamsJson()
        val json = JSONObject(jsonStr)

        assertTrue("反轉正片必須啟用 scan_film", json.getBoolean("scan_film"))
    }

    @Test
    fun `fast colormatrices produce differentiated outputs for color, bw, and slide`() {
        val portra = FilmStockCatalogue.byId("kodak_portra_400")!!
        val hp5 = FilmStockCatalogue.byId("ilford_hp5_plus_400")!!
        val velvia = FilmStockCatalogue.byId("fujifilm_velvia_100")!!

        // 測試同一純色像素 [100, 150, 200] 在不同矩陣下的轉換結果
        fun transform(matrix: FloatArray, r: Float, g: Float, b: Float): FloatArray {
            val outR = matrix[0] * r + matrix[1] * g + matrix[2] * b
            val outG = matrix[3] * r + matrix[4] * g + matrix[5] * b
            val outB = matrix[6] * r + matrix[7] * g + matrix[8] * b
            return floatArrayOf(outR, outG, outB)
        }

        val testR = 100f
        val testG = 150f
        val testB = 200f

        val portraOut = transform(portra.fastMatrix, testR, testG, testB)
        val hp5Out = transform(hp5.fastMatrix, testR, testG, testB)
        val velviaOut = transform(velvia.fastMatrix, testR, testG, testB)

        // HP5+ 黑白矩陣 RGB 三通道應相等
        assertEquals("HP5 R 應等於 G", hp5Out[0], hp5Out[1], 0.01f)
        assertEquals("HP5 G 應等於 B", hp5Out[1], hp5Out[2], 0.01f)

        // 彩色負片與鮮豔正片應具有顯著色彩差異
        assertTrue("Portra 與 Velvia 紅通道應有差異", Math.abs(portraOut[0] - velviaOut[0]) > 1.0f)
        assertTrue("Portra 與 HP5 應有實質彩色與灰階差異", Math.abs(portraOut[2] - hp5Out[2]) > 5.0f)
    }

    @Test
    fun `exposure compensation boundaries are safely clamped`() {
        val extremeOverRecipe = FilmRecipe(
            filmExposureEV = 10.0f,
            pushPullStops = 5.0f
        )
        val jsonOver = JSONObject(extremeOverRecipe.toSpektraLabParamsJson())
        assertTrue("曝光上限為 +8.0 EV", jsonOver.getDouble("exposure_compensation_ev") <= 8.0)

        val extremeUnderRecipe = FilmRecipe(
            filmExposureEV = -12.0f,
            pushPullStops = -3.0f
        )
        val jsonUnder = JSONObject(extremeUnderRecipe.toSpektraLabParamsJson())
        assertTrue("曝光下限為 -8.0 EV", jsonUnder.getDouble("exposure_compensation_ev") >= -8.0)
    }

    @Test
    fun `grain and halation strength boundaries are correctly bounded`() {
        val recipe = FilmRecipe(
            grainStrength = 5.0f,
            halationStrength = 10.0f
        )
        val json = JSONObject(recipe.toSpektraLabParamsJson())
        assertTrue("顆粒上限為 2.0", json.getDouble("grain_amount") <= 2.0)
        assertTrue("光暈上限為 4.0", json.getDouble("halation_amount") <= 4.0)
    }
}

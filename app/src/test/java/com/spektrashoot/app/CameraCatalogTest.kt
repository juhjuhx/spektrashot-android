package com.spektrashoot.app

import com.spektrashoot.app.camera.CameraCatalog
import com.spektrashoot.app.camera.LensDescriptor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * R8 / M3 — 多鏡頭目錄的 JVM 真相表測試。
 *
 * 這些測試鎖住兩個實機最常踩的缺陷：
 *  1. mainBackLens 必須選「最接近 35mm 等效」的後置鏡，而不是排序後第一個 >=24mm。
 *  2. uiZoomStops() 必須把 0.6× / 1.0× / 2.0× 分成三個檔位，
 *     舊的 round(eq/mainEq).toInt() 會把 0.6× 與 1.0× 合併成一個。
 *  3. 只認可綁定的後置鏡；前置鏡絕不能冒充光學變焦檔位。
 */
class CameraCatalogTest {

    private fun backLens(id: String, eq: Float?, bindable: Boolean = true) = LensDescriptor(
        cameraId = id,
        isLogicalCamera = false,
        lensFacing = android.hardware.camera2.CameraCharacteristics.LENS_FACING_BACK,
        focalLengthMm = eq?.let { it / 6f },
        equivalentFocalLengthMm = eq,
        bindable = bindable
    )

    private fun frontLens(id: String, eq: Float? = 24f) = LensDescriptor(
        cameraId = id,
        isLogicalCamera = false,
        lensFacing = android.hardware.camera2.CameraCharacteristics.LENS_FACING_FRONT,
        equivalentFocalLengthMm = eq,
        bindable = true
    )

    @Test
    fun `main back lens is the one closest to 35mm equivalent`() {
        // 排序後 26mm 會先出現，但 35mm 才是最接近 35mm 的主鏡。
        val catalog = CameraCatalog(
            lenses = listOf(
                backLens("uw", 16f),
                backLens("wide", 26f),
                backLens("main", 35f),
                backLens("tele", 70f)
            ),
            diagnostic = "test"
        )
        assertEquals("main", catalog.mainBackLens?.cameraId)
    }

    @Test
    fun `zoom stops keep 0_6x 1x and 2x as distinct buttons`() {
        val catalog = CameraCatalog(
            lenses = listOf(
                backLens("uw", 16f),
                backLens("main", 26f),
                backLens("tele", 52f)
            ),
            diagnostic = "test"
        )
        val stops = catalog.uiZoomStops()
        assertEquals(3, stops.size)
        assertEquals(setOf("uw", "main", "tele"), stops.map { it.cameraId }.toSet())
    }

    @Test
    fun `front lenses never appear as optical zoom stops`() {
        val catalog = CameraCatalog(
            lenses = listOf(
                backLens("main", 26f),
                frontLens("selfie")
            ),
            diagnostic = "test"
        )
        val stops = catalog.uiZoomStops()
        assertEquals(1, stops.size)
        assertEquals("main", stops.single().cameraId)
        assertTrue(stops.none { it.cameraId == "selfie" })
    }

    @Test
    fun `no bindable back lens means no zoom stops even with front lens present`() {
        val catalog = CameraCatalog(
            lenses = listOf(
                backLens("bad", 26f, bindable = false),
                frontLens("selfie")
            ),
            diagnostic = "test"
        )
        assertTrue(catalog.uiZoomStops().isEmpty())
    }

    @Test
    fun `lenses without equivalent focal length are kept as separate stops`() {
        val catalog = CameraCatalog(
            lenses = listOf(
                backLens("known", 26f),
                backLens("unknownA", null),
                backLens("unknownB", null)
            ),
            diagnostic = "test"
        )
        val stops = catalog.uiZoomStops()
        assertEquals(3, stops.size)
        assertEquals(setOf("known", "unknownA", "unknownB"), stops.map { it.cameraId }.toSet())
    }

    @Test
    fun `mainBackLens falls back to first back option when none reach 24mm`() {
        val catalog = CameraCatalog(
            lenses = listOf(
                backLens("tiny", 18f),
                backLens("small", 20f)
            ),
            diagnostic = "test"
        )
        assertNotNull(catalog.mainBackLens)
        assertEquals("tiny", catalog.mainBackLens?.cameraId)
    }
}

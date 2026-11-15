package com.spektrashoot.app

import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager as SystemCameraManager
import android.hardware.camera2.CaptureRequest
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.spektrashoot.app.camera.ManualCameraCapabilities
import com.spektrashoot.app.camera.ManualCameraCapabilityReader
import com.spektrashoot.app.camera.ManualCapturePlanner
import com.spektrashoot.app.camera.ManualCaptureRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * R9.8-C3-03 — 手動控制對真實 Camera2 的接線。
 *
 * 這裡回答三個只有真機/模擬器才能回答的問題：
 *
 *  1. 我們複製的 AE/AF 常數與平台一致嗎？（`ManualCapturePlanner.AE_MODE_OFF`
 *     這種本地常數如果和 `CaptureRequest.CONTROL_AE_MODE_OFF` 不同步，
 *     送出去的 request 就是垃圾，而純 JVM 測試永遠不會發現。）
 *  2. 能力讀取器在真實 characteristics 上不會炸嗎？
 *  3. 手動計畫產生的值，真的能塞進一個 Camera2 `CaptureRequest` 嗎？
 *
 * 第 3 點是關鍵：`set()` 會對型別與範圍做檢查，型別放錯（例如把 Int
 * 塞進 Long 的 key）會拋 `IllegalArgumentException`。純 JVM 測試裡
 * 沒有真的 `CaptureRequest.Builder`，所以這個錯誤只能在此攔到。
 */
@RunWith(AndroidJUnit4::class)
class ManualCameraWiringInstrumentedTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    private fun cameraManager(): SystemCameraManager =
        context.getSystemService(Context.CAMERA_SERVICE) as SystemCameraManager

    /** 第一個有 RAW 的後鏡頭；沒有就 assume-skip。 */
    private fun backCameraId(): String {
        val manager = cameraManager()
        val id = manager.cameraIdList.firstOrNull { candidate ->
            try {
                manager.getCameraCharacteristics(candidate)
                    .get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK
            } catch (_: Throwable) {
                false
            }
        }
        assumeTrue("模擬器上找不到後鏡頭", id != null)
        return id!!
    }

    @Test
    fun localAeAfConstantsMatchThePlatform() {
        val mismatches = ManualCameraCapabilityReader.assertConstantsMatchPlatform()
        assertTrue(
            "本地常數與平台不同步：$mismatches —— 送出的 request 會是垃圾值",
            mismatches.isEmpty()
        )
    }

    @Test
    fun plannerConstantsMatchCaptureRequest() {
        assertEquals(
            "ManualCapturePlanner.AE_MODE_OFF 必須等於平台常數",
            CaptureRequest.CONTROL_AE_MODE_OFF,
            ManualCapturePlanner.AE_MODE_OFF
        )
        assertEquals(
            CaptureRequest.CONTROL_AE_MODE_ON,
            ManualCapturePlanner.AE_MODE_ON
        )
        assertEquals(
            CaptureRequest.CONTROL_AF_MODE_OFF,
            ManualCapturePlanner.AF_MODE_OFF
        )
        assertEquals(
            CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE,
            ManualCapturePlanner.AF_MODE_CONTINUOUS_PICTURE
        )
    }

    @Test
    fun capabilityReaderSurvivesRealCharacteristics() {
        val id = backCameraId()
        val chars = cameraManager().getCameraCharacteristics(id)
        val caps = ManualCameraCapabilityReader.read(id, chars)

        assertEquals(id, caps.cameraId)
        assertNotNull("診斷字串必須存在，否則無法在現場排查", caps.diagnostic)
        assertTrue("診斷字串應含 manualSensor=", caps.diagnostic.contains("manualSensor="))

        // 不變式：不支援 MANUAL_SENSOR 的鏡頭不得帶範圍。
        if (!caps.supportsManualSensor) {
            assertEquals(
                "不支援 MANUAL_SENSOR 卻帶了 ISO 範圍",
                null,
                caps.isoRange
            )
            assertEquals(null, caps.exposureTimeRangeNs)
        }
        // 有範圍時必須是合法區間。
        caps.isoRange?.let { assertTrue("ISO 範圍下限必須為正", it.first > 0) }
        caps.exposureTimeRangeNs?.let { assertTrue("曝光範圍下限必須為正", it.first > 0L) }
    }

    @Test
    fun manualPlanValuesCanActuallyBeAppliedToACaptureRequest() {
        val id = backCameraId()
        val manager = cameraManager()
        val chars = manager.getCameraCharacteristics(id)
        val caps = ManualCameraCapabilityReader.read(id, chars)

        // 造一個一定合法的計畫：用能力區間的中間值。
        val isoRange = caps.isoRange
        val expRange = caps.exposureTimeRangeNs
        assumeTrue(
            "此鏡頭沒有手動感測器範圍（manualSensor=${caps.supportsManualSensor}），" +
                "無法在本機驗證 request 組裝",
            isoRange != null && expRange != null && caps.canControlExposure
        )

        val iso = (isoRange!!.first + isoRange.last) / 2
        val expNs = (expRange!!.first + expRange.last) / 2
        val plan = ManualCapturePlanner.plan(
            caps, ManualCaptureRequest(iso = iso, exposureTimeNs = expNs)
        )
        assertTrue("前置條件：計畫應為手動曝光", plan.useManualExposure)

        // 真的開一個 device 來組 request —— 這是唯一能驗證 set() 不拋的方法。
        val device = openCameraBlocking(manager, id)
        assumeTrue("無法開啟相機（權限未授予或相機 busy）", device != null)

        try {
            val builder = device!!.createCaptureRequest(
                android.hardware.camera2.CameraDevice.TEMPLATE_STILL_CAPTURE
            )
            // 這幾行如果型別或範圍不對就會拋。
            builder.set(CaptureRequest.CONTROL_AE_MODE, ManualCapturePlanner.AE_MODE_OFF)
            builder.set(CaptureRequest.SENSOR_SENSITIVITY, plan.iso!!)
            builder.set(CaptureRequest.SENSOR_EXPOSURE_TIME, plan.exposureTimeNs!!)
            plan.frameDurationNs?.let {
                builder.set(
                    CaptureRequest.SENSOR_FRAME_DURATION,
                    maxOf(it, plan.exposureTimeNs!!)
                )
            }
            val request = builder.build()
            assertEquals(
                "request 應帶著我們送出的 ISO",
                plan.iso,
                request.get(CaptureRequest.SENSOR_SENSITIVITY)
            )
            assertEquals(
                CaptureRequest.CONTROL_AE_MODE_OFF,
                request.get(CaptureRequest.CONTROL_AE_MODE)
            )
        } finally {
            runCatching { device?.close() }
        }
    }

    @Test
    fun unsupportedCameraProducesNoManualPlan() {
        // 用一個明確沒有能力的假 caps，驗證 planner 不會硬送。
        val fake = ManualCameraCapabilities.unsupported("fake", "TEST_ONLY")
        val plan = ManualCapturePlanner.plan(
            fake, ManualCaptureRequest(iso = 400, exposureTimeNs = 16_666_667L)
        )
        assertFalse("沒有能力時不得送手動值", plan.useManualExposure)
        assertNotNull("必須說明為何降級", plan.downgradeReason)
    }
    /**
     * 開相機並等它真的開好。
     *
     * `openCamera` 是非同步的，而且 StateCallback 不能傳 null；用 latch
     * 等 `onOpened`，超時就回 null 讓呼叫端 assume-skip。
     */
    private fun openCameraBlocking(
        manager: SystemCameraManager,
        id: String
    ): android.hardware.camera2.CameraDevice? {
        val granted = androidx.core.content.ContextCompat.checkSelfPermission(
            context, android.Manifest.permission.CAMERA
        ) == android.content.pm.PackageManager.PERMISSION_GRANTED
        if (!granted) return null

        val latch = java.util.concurrent.CountDownLatch(1)
        val holder = java.util.concurrent.atomic.AtomicReference<
            android.hardware.camera2.CameraDevice?>(null)
        val thread = android.os.HandlerThread("manual-wiring-test").apply { start() }
        val handler = android.os.Handler(thread.looper)
        try {
            @Suppress("MissingPermission")
            manager.openCamera(
                id,
                object : android.hardware.camera2.CameraDevice.StateCallback() {
                    override fun onOpened(device: android.hardware.camera2.CameraDevice) {
                        holder.set(device)
                        latch.countDown()
                    }

                    override fun onDisconnected(device: android.hardware.camera2.CameraDevice) {
                        runCatching { device.close() }
                        latch.countDown()
                    }

                    override fun onError(
                        device: android.hardware.camera2.CameraDevice,
                        error: Int
                    ) {
                        runCatching { device.close() }
                        latch.countDown()
                    }
                },
                handler
            )
            return if (latch.await(5, java.util.concurrent.TimeUnit.SECONDS)) holder.get() else null
        } catch (_: Throwable) {
            return null
        } finally {
            thread.quitSafely()
        }
    }
}

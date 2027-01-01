package com.spektrashoot.app.camera

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.ImageFormat
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager as SystemCameraManager
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.DngCreator
import android.hardware.camera2.TotalCaptureResult
import android.media.Image
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.util.Size
import androidx.core.content.ContextCompat
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * R8.4 真正的 RAW → DNG 擷取器。
 *
 * 為什麼不用 CameraX：CameraX 1.4 的 ImageCapture 尚未提供公開的 DNG 輸出 API，
 * 只能靠反射碰運氣。DngCreator 是 Camera2 的正式 API，且必須拿到
 * 同一張影像的 [TotalCaptureResult] 才能寫出正確的黑位、白平衡與色彩矩陣。
 * 因此這裡走一次獨立的 Camera2 session，只在「使用者選了 RAW」時啟動，
 * 完全不會干擾 CameraX 的預覽與 JPEG 快門（R8.4 硬性要求）。
 *
 * 不變式：
 *  1. 絕不把 JPEG 重新包裝成 DNG。只有 ImageFormat.RAW_SENSOR 的 buffer 會被寫入。
 *  2. CaptureResult 與 Image 必須來自同一次 capture；拿不到結果就失敗，不做猜測。
 *  3. 所有 Camera2 資源（device / session / reader / thread）都在 finally 釋放。
 *  4. 此類別的 public API 是阻塞式的，必須在背景執行緒呼叫。
 */
class DngCaptureSession(private val context: Context) {

    companion object {
        private const val TAG = "SpektraDng"
        private const val TIMEOUT_SECONDS = 15L

        /**
         * R9.8-C3-03: 讀 CaptureResult 的單一欄位，失敗回 null。
         *
         * 部分 HAL 對 SENSOR_SENSITIVITY / LENS_FOCUS_DISTANCE 會拋
         * `IllegalArgumentException`（該 key 不在 availableKeys）。這是
         * 「這台相機不回報」而不是「讀取程式有 bug」，所以回 null 讓上層
         * 判定 Inconclusive，而不是讓整張照片失敗。
         */
        private fun <T> safeResultGet(result: TotalCaptureResult, key: CaptureResult.Key<T>): T? =
            try {
                result.get(key)
            } catch (_: Throwable) {
                null
            }
    }

    /**
     * 擷取一張 RAW 並寫成 DNG。
     *
     * @param outputFile 目標 .dng 檔
     * @param lensFacing 預設後鏡頭
     * @return DngCaptureOutcome，包含成功/失敗與診斷字串
     */
    @SuppressLint("MissingPermission")
    fun capture(
        outputFile: File,
        lensFacing: Int = CameraCharacteristics.LENS_FACING_BACK,
        preferredCameraId: String? = null,
        /** R9.3: request SENSOR_PIXEL_MODE_MAXIMUM_RESOLUTION (capability-gated by caller). */
        requestMaximumResolution: Boolean = false,
        maxResRawSize: String? = null,
        /**
         * R9.8-C3-03: 手動曝光/對焦計畫。null 或全自動時行為與 R9.3 完全相同。
         *
         * 計畫本身已經由 [ManualCapturePlanner] 依能力夾限/降級過，
         * 這裡只負責把值放進 request，不再做第二次判斷 ——
         * 兩處都判斷會讓「為什麼這個值被改了」無法追蹤。
         */
        manualPlan: ManualCapturePlanner.Plan? = null,
        /**
         * vc40: 拍下瞬間的裝置旋轉（`Display.getRotation()` / `Surface.ROTATION_*`）。
         * 用來算 DNG Orientation（0/90/180/270），讓 DNG 內建方向標籤正確；
         * 不改動原始 DNG 像素。未提供時視為 ROTATION_0。
         */
        deviceRotation: Int = android.view.Surface.ROTATION_0,
        /** R11 A：同一 camera ID 的 zoom/crop 與 AE compensation 要求。 */
        controlRequest: RawDngControlRequest = RawDngControlRequest()
    ): DngCaptureOutcome {
        // Camera2 openCamera() 需要 CAMERA 權限。此 public API 是阻塞式背景呼叫，
        // 無法在此要求執行期授權；明確回報失敗，避免 SecurityException 崩潰（lint MissingPermission）。
        val cameraGranted = ContextCompat.checkSelfPermission(
            context, android.Manifest.permission.CAMERA
        ) == android.content.pm.PackageManager.PERMISSION_GRANTED
        if (!cameraGranted) {
            return DngCaptureOutcome.Failure("CAMERA_PERMISSION_NOT_GRANTED")
        }
        val manager = context.getSystemService(Context.CAMERA_SERVICE) as? SystemCameraManager
            ?: return DngCaptureOutcome.Failure("NO_CAMERA_SERVICE")

        // R11 A：只使用「實際綁定／選定的同一個 camera ID」。
        // 指定鏡頭不存在或沒有 RAW_SENSOR 時明示失敗；不再退回同朝向中
        // 其他有 RAW 的鏡頭（靜默換鏡會讓 UI 鏡頭身分與檔案來源不一致）。
        val cameraId = preferredCameraId?.takeIf { it.isNotBlank() }
            ?: return DngCaptureOutcome.Failure(
                "CAMERA_ID_REQUIRED: exact bound/selected cameraId required（不默換鏡頭） / DEVICE_PENDING"
            )
        val knownIds = try {
            manager.cameraIdList.toList()
        } catch (e: Throwable) {
            return DngCaptureOutcome.Failure("ENUMERATE_FAILED: ${e.message}")
        }
        if (cameraId !in knownIds) {
            return DngCaptureOutcome.Failure(
                "CAMERA_NOT_FOUND(camera=$cameraId): 指定鏡頭不存在（不默換鏡頭） / DEVICE_PENDING"
            )
        }

        val chars: CameraCharacteristics = try {
            manager.getCameraCharacteristics(cameraId)
        } catch (e: Throwable) {
            return DngCaptureOutcome.Failure("CHARACTERISTICS_FAILED(camera=$cameraId): ${e.message}")
        }
        val actualFacing = chars.get(CameraCharacteristics.LENS_FACING)
        if (actualFacing != null && actualFacing != lensFacing) {
            Log.w(
                TAG,
                "lensFacing=$lensFacing 與 camera=$cameraId 的實際 facing=$actualFacing 不同；" +
                    "以 exact cameraId 為權威（不默換鏡頭）"
            )
        }
        // vc40 / A01: DNG Orientation 與 resolved CameraX 1.6.2 oracle 一致：
        //   back  = (sensor - surface) % 360、front = (sensor + surface) % 360
        //   （CameraInfoAdapter 以 lensFacing == 1/BACK 作為 isOppositeFacing）。
        // 前鏡 mirror 只是呈現層 transform，不改原始 DNG 像素；
        // DngCreator.setOrientation 只寫 EXIF tag 1/3/6/8（非鏡像 tag）。
        val sensorOrientation = chars.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 0
        val frontFacing = chars.get(CameraCharacteristics.LENS_FACING) ==
            CameraCharacteristics.LENS_FACING_FRONT
        val dngOrientation = DngOrientationPolicy.orientationDegrees(
            sensorOrientation = sensorOrientation,
            deviceRotationSurface = deviceRotation,
            frontFacing = frontFacing
        )
        // vc47 P0: DngCreator.setOrientation 吃 EXIF tag 1..8，不是角度。
        val dngExifOrientation = DngOrientationPolicy.exifOrientationForDegrees(dngOrientation)

        val declaredRaw = try {
            chars.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES)
                ?.contains(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_RAW) == true
        } catch (_: Throwable) {
            false
        }
        if (!declaredRaw) {
            return DngCaptureOutcome.Failure(
                "RAW_SENSOR_UNSUPPORTED_FOR_CAMERA(camera=$cameraId): " +
                    "指定鏡頭未宣告 RAW_SENSOR（不默換鏡頭） / DEVICE_PENDING"
            )
        }
        val sizes = chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
            ?.getOutputSizes(ImageFormat.RAW_SENSOR)
            ?.sortedByDescending { it.width.toLong() * it.height.toLong() }
            ?: emptyList()
        if (sizes.isEmpty()) {
            return DngCaptureOutcome.Failure(
                "RAW_SENSOR_SIZE_UNAVAILABLE(camera=$cameraId): " +
                    "指定鏡頭無 RAW_SENSOR 輸出尺寸（不默換鏡頭） / DEVICE_PENDING"
            )
        }
        // R9.3: max-res mode uses the MAXIMUM_RESOLUTION stream map's largest RAW
        // size, never a fabricated dimension. All API-31 keys are SDK-guarded so
        // lint NewApi stays clean and binned sensors never get a false label.
        val maxResCapability = try {
            chars.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES)
                ?.contains(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_ULTRA_HIGH_RESOLUTION_SENSOR) == true
        } catch (_: Throwable) { false }
        val maxResSizes: List<Size> = if (android.os.Build.VERSION.SDK_INT >= 31 && maxResCapability) {
            try {
                chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP_MAXIMUM_RESOLUTION)
                    ?.getOutputSizes(ImageFormat.RAW_SENSOR)
                    ?.sortedByDescending { it.width.toLong() * it.height.toLong() }
                    ?: emptyList()
            } catch (_: Throwable) { emptyList() }
        } else emptyList()
        val maxResSize = if (requestMaximumResolution) maxResSizes.firstOrNull() else null
        if (requestMaximumResolution) {
            Log.i(TAG, "MAX_RES request: hint=$maxResRawSize realSizes=${maxResSizes.size}")
        }
        if (requestMaximumResolution && maxResSize == null) {
            return DngCaptureOutcome.Failure("MAX_RES_RAW_SIZE_UNAVAILABLE / DEVICE_PENDING")
        }
        val size = maxResSize ?: sizes.firstOrNull()
            ?: return DngCaptureOutcome.Failure("NO_RAW_SENSOR_SIZE")

        // R11 A：以同一個 camera ID 的 facts 規劃 zoom/crop 與 EV；
        // 缺能力或 AE_MODE_OFF 與 EV 衝突時，在開相機前就明示拒絕。
        val facts = RawCameraControlReader.read(cameraId, chars)
        val controlPlan = RawDngControlPolicy.plan(facts, controlRequest, manualPlan)
        if (controlPlan.failure != null) {
            return DngCaptureOutcome.Failure("DNG_CONTROL_NOT_APPLIED: ${controlPlan.failure}")
        }
        if (controlPlan.zoom != null || controlPlan.ev != null) {
            Log.i(TAG, "DNG 控制計畫: ${controlPlan.notes.joinToString("; ")}")
        }

        val thread = HandlerThread("SpektraDngCapture").apply { start() }
        val handler = Handler(thread.looper)

        var device: CameraDevice? = null
        var session: CameraCaptureSession? = null
        var reader: ImageReader? = null

        try {
            val openLatch = CountDownLatch(1)
            val deviceRef = AtomicReference<CameraDevice?>(null)
            val openError = AtomicReference<String?>(null)

            manager.openCamera(cameraId, object : CameraDevice.StateCallback() {
                override fun onOpened(camera: CameraDevice) {
                    deviceRef.set(camera)
                    openLatch.countDown()
                }

                override fun onDisconnected(camera: CameraDevice) {
                    camera.close()
                    openError.compareAndSet(null, "DEVICE_DISCONNECTED")
                    openLatch.countDown()
                }

                override fun onError(camera: CameraDevice, error: Int) {
                    camera.close()
                    openError.compareAndSet(null, "DEVICE_ERROR_$error")
                    openLatch.countDown()
                }
            }, handler)

            if (!openLatch.await(TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                return DngCaptureOutcome.Failure("DEVICE_OPEN_TIMEOUT")
            }
            openError.get()?.let { return DngCaptureOutcome.Failure(it) }
            device = deviceRef.get() ?: return DngCaptureOutcome.Failure("DEVICE_NULL")

            val resultRef = AtomicReference<TotalCaptureResult?>(null)
            val imageRef = AtomicReference<Image?>(null)
            val captureLatch = CountDownLatch(1)

            reader = ImageReader.newInstance(size.width, size.height, ImageFormat.RAW_SENSOR, 2)
            reader.setOnImageAvailableListener({ r ->
                val img = r.acquireNextImage()
                if (img != null) imageRef.compareAndSet(null, img)
                // 結果與影像都到齊才放行，避免 DngCreator 用錯 metadata。
                if (resultRef.get() != null) captureLatch.countDown()
            }, handler)

            val sessionLatch = CountDownLatch(1)
            val sessionError = AtomicReference<String?>(null)

            device.createCaptureSession(
                listOf(reader.surface),
                object : CameraCaptureSession.StateCallback() {
                    override fun onConfigured(configured: CameraCaptureSession) {
                        session = configured
                        sessionLatch.countDown()
                    }

                    override fun onConfigureFailed(failed: CameraCaptureSession) {
                        sessionError.compareAndSet(null, "SESSION_CONFIGURE_FAILED")
                        sessionLatch.countDown()
                    }
                },
                handler
            )

            if (!sessionLatch.await(TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                return DngCaptureOutcome.Failure("SESSION_TIMEOUT")
            }
            sessionError.get()?.let { return DngCaptureOutcome.Failure(it) }
            val activeSession = session ?: return DngCaptureOutcome.Failure("SESSION_NULL")

            val request = device.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE).apply {
                addTarget(reader.surface)
                set(CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO)
                set(CaptureRequest.CONTROL_AWB_MODE, CaptureRequest.CONTROL_AWB_MODE_AUTO)
                set(CaptureRequest.CONTROL_CAPTURE_INTENT, CaptureRequest.CONTROL_CAPTURE_INTENT_STILL_CAPTURE)

                // R11 A：zoom / crop 與 AE compensation 依同一個 camera ID
                // 實際支援的 key/range 送入 request；稍後用 CaptureResult 回讀驗證。
                controlPlan.zoom?.let { zoomPlan ->
                    when (zoomPlan.backend) {
                        RawDngControlPolicy.ZoomBackend.CONTROL_ZOOM_RATIO -> {
                            if (android.os.Build.VERSION.SDK_INT >= 30) {
                                set(CaptureRequest.CONTROL_ZOOM_RATIO, zoomPlan.actualRatio)
                            }
                        }
                        RawDngControlPolicy.ZoomBackend.CROP_REGION -> {
                            zoomPlan.crop?.let { crop ->
                                set(
                                    CaptureRequest.SCALER_CROP_REGION,
                                    android.graphics.Rect(crop.left, crop.top, crop.right, crop.bottom)
                                )
                            }
                        }
                        RawDngControlPolicy.ZoomBackend.NONE -> Unit
                    }
                }
                controlPlan.ev?.let { evPlan ->
                    set(CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION, evPlan.index)
                }

                // R9.8-C3-03：手動值。只有計畫說要手動時才關掉 AE/AF，
                // 否則維持 R9.3 的自動行為。三個值必須成組出現 ——
                // AE_MODE_OFF 之下少任何一個都會讓 request 被判不合法。
                val plan = manualPlan
                if (plan != null && plan.useManualExposure &&
                    plan.iso != null && plan.exposureTimeNs != null
                ) {
                    set(CaptureRequest.CONTROL_AE_MODE, ManualCapturePlanner.AE_MODE_OFF)
                    set(CaptureRequest.SENSOR_SENSITIVITY, plan.iso)
                    set(CaptureRequest.SENSOR_EXPOSURE_TIME, plan.exposureTimeNs)
                    // 幀長必須 >= 曝光時間，否則 request 不合法。
                    plan.frameDurationNs?.let { frameNs ->
                        set(CaptureRequest.SENSOR_FRAME_DURATION, maxOf(frameNs, plan.exposureTimeNs))
                    }
                } else {
                    set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)
                }

                if (plan != null && plan.useManualFocus && plan.focusDiopters != null) {
                    set(CaptureRequest.CONTROL_AF_MODE, ManualCapturePlanner.AF_MODE_OFF)
                    set(CaptureRequest.LENS_FOCUS_DISTANCE, plan.focusDiopters)
                } else {
                    set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
                }

                // R9.3: request the pixel mode ONLY when capability + sizes were
                // verified above AND the platform is API 31+. The constant comes
                // from the real SDK, not a vendor guess.
                if (requestMaximumResolution && maxResSize != null &&
                    android.os.Build.VERSION.SDK_INT >= 31
                ) {
                    set(
                        CaptureRequest.SENSOR_PIXEL_MODE,
                        MaxResolutionCapturePolicy.SENSOR_PIXEL_MODE_MAXIMUM_RESOLUTION
                    )
                }
            }.build()

            activeSession.capture(request, object : CameraCaptureSession.CaptureCallback() {
                override fun onCaptureCompleted(
                    s: CameraCaptureSession,
                    req: CaptureRequest,
                    result: TotalCaptureResult
                ) {
                    resultRef.set(result)
                    if (imageRef.get() != null) captureLatch.countDown()
                }

                override fun onCaptureFailed(
                    s: CameraCaptureSession,
                    req: CaptureRequest,
                    failure: android.hardware.camera2.CaptureFailure
                ) {
                    captureLatch.countDown()
                }
            }, handler)

            if (!captureLatch.await(TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                return DngCaptureOutcome.Failure("CAPTURE_TIMEOUT")
            }

            val result = resultRef.get() ?: return DngCaptureOutcome.Failure("NO_CAPTURE_RESULT")
            val image = imageRef.get() ?: return DngCaptureOutcome.Failure("NO_RAW_IMAGE")

            // R9.3: the CaptureResult is the ONLY authority on the actual pixel
            // mode. If the HAL stayed in DEFAULT (binned), do NOT claim max-res.
            val resultPixelMode = if (android.os.Build.VERSION.SDK_INT >= 31) {
                try { result.get(CaptureResult.SENSOR_PIXEL_MODE) } catch (_: Throwable) { null }
            } else null
            val verification = MaxResolutionCapturePolicy.verifyCaptureResult(
                requestedMax = requestMaximumResolution,
                resultPixelMode = resultPixelMode
            )
            if (!verification.verified) {
                return DngCaptureOutcome.Failure("MAX_RES_NOT_VERIFIED: ${verification.reason}")
            }

            // 關鍵正確性檢查：影像格式必須真的是 RAW_SENSOR。
            if (image.format != ImageFormat.RAW_SENSOR) {
                return DngCaptureOutcome.Failure("NOT_RAW_FORMAT_${image.format}")
            }

            // R9.8-C3-03：手動值是否真的被硬體接受。這裡讀的是 CaptureResult
            // 的實測值，不是我們送出的請求值 —— 拿請求驗證請求等於沒驗證。
            val manualVerification = if (manualPlan != null &&
                (manualPlan.useManualExposure || manualPlan.useManualFocus)
            ) {
                val observed = ManualCaptureResultVerifier.Observed(
                    aeMode = safeResultGet(result, CaptureResult.CONTROL_AE_MODE),
                    iso = safeResultGet(result, CaptureResult.SENSOR_SENSITIVITY),
                    exposureTimeNs = safeResultGet(result, CaptureResult.SENSOR_EXPOSURE_TIME),
                    afMode = safeResultGet(result, CaptureResult.CONTROL_AF_MODE),
                    focusDiopters = safeResultGet(result, CaptureResult.LENS_FOCUS_DISTANCE)
                )
                ManualCaptureResultVerifier.verify(manualPlan, observed)
            } else null

            // R9.8-C3-02 (V13)：逐項結論。單一 Verdict 會把「曝光成功、對焦
            // 失敗」壓成一個 Diverged，UI 於是報「手動曝光失敗」—— 使用
            // 者去調 ISO，真正壞掉的對焦永遠沒被修。
            val perControl = if (manualPlan != null &&
                (manualPlan.useManualExposure || manualPlan.useManualFocus)
            ) {
                ManualControlVerdicts.evaluate(
                    manualPlan,
                    ManualCaptureResultVerifier.Observed(
                        aeMode = safeResultGet(result, CaptureResult.CONTROL_AE_MODE),
                        iso = safeResultGet(result, CaptureResult.SENSOR_SENSITIVITY),
                        exposureTimeNs = safeResultGet(result, CaptureResult.SENSOR_EXPOSURE_TIME),
                        afMode = safeResultGet(result, CaptureResult.CONTROL_AF_MODE),
                        focusDiopters = safeResultGet(result, CaptureResult.LENS_FOCUS_DISTANCE)
                    )
                )
            } else null

            // R11 A：zoom/crop 與 EV 的 CaptureResult 實測回讀。
            // 缺回報（missing）或數值不符（diverged）都明示失敗，
            // 不能把請求值當成已套用。
            val observedZoomRatio = if (android.os.Build.VERSION.SDK_INT >= 30) {
                safeResultGet(result, CaptureResult.CONTROL_ZOOM_RATIO)
            } else null
            val observedCropRect = safeResultGet(result, CaptureResult.SCALER_CROP_REGION)?.let {
                RawCropRect(it.left, it.top, it.right, it.bottom)
            }
            val observedEvIndex = safeResultGet(result, CaptureResult.CONTROL_AE_EXPOSURE_COMPENSATION)
            val observedAeMode = safeResultGet(result, CaptureResult.CONTROL_AE_MODE)
            val observedControls = RawDngControlPolicy.Observed(
                zoomRatio = observedZoomRatio,
                cropRect = observedCropRect,
                evIndex = observedEvIndex,
                aeMode = observedAeMode
            )
            val controlVerification = RawDngControlPolicy.verify(controlPlan, observedControls, manualPlan)
            if (controlVerification.failure != null) {
                return DngCaptureOutcome.Failure(
                    "DNG_CONTROL_READBACK_FAILED: ${controlVerification.failure}"
                )
            }
            val controlNote = RawDngControlPolicy.summarize(controlPlan, controlVerification)
            if (controlPlan.zoom != null || controlPlan.ev != null) {
                Log.i(TAG, "DNG 控制驗證: $controlNote")
            }

            // 明確分歧 → 失敗。使用者要手動 ISO 800 而硬體給了自動值，
            // 交出一張「看起來成功」的照片等於騙他。Inconclusive 則只記錄，
            // 因為部分 HAL 不回報 SENSOR_SENSITIVITY 但確實套用了值。
            // 只有「每一項被要求的控制都失敗」才是整張失敗。一項成功一項
            // 失敗時照片必須留下 —— 丟掉一張曝光正確的照片去換一個整齊的
            // 錯誤訊息，是把工程的方便當成使用者的損失。
            if (perControl?.isTotalFailure == true) {
                val detail = listOfNotNull(
                    perControl.exposure.takeIf { it.isFailure }?.problemMessage,
                    perControl.focus.takeIf { it.isFailure }?.problemMessage
                ).joinToString("; ")
                return DngCaptureOutcome.Failure("MANUAL_NOT_APPLIED: $detail")
            }
            val manualNote = when {
                perControl != null -> ManualControlVerdicts.summarize(perControl)
                manualVerification is ManualCaptureResultVerifier.Verdict.Confirmed -> "manual=confirmed"
                manualVerification is ManualCaptureResultVerifier.Verdict.Inconclusive ->
                    "manual=inconclusive(${manualVerification.reason})"
                manualVerification is ManualCaptureResultVerifier.Verdict.Diverged -> "manual=diverged"
                else -> "manual=auto"
            }
            Log.i(TAG, "手動控制驗證: $manualNote")

            outputFile.parentFile?.mkdirs()
            // DngCreator 只吃 (CameraCharacteristics, CaptureResult)。少了
            // CaptureResult，黑位、白平衡增益、色彩矩阵全部退回默认值，
            // 出来的 DNG 能打开但颜色与实拍不符 —— 这正是「看起来像 RAW
            // 却不是这台相机拍的 RAW」。所以结果缺失就直接失败。
            val captureResult = resultRef.get()
                ?: return DngCaptureOutcome.Failure("NO_CAPTURE_RESULT")
            try {
                FileOutputStream(outputFile).use { fos ->
                    DngCreator(chars, captureResult).use { creator ->
                        // vc47: 寫入 EXIF Orientation tag（1/3/6/8），不是角度。
                        // 少了這個，LibRaw 讀到的 metadata flip 恆為 0，橫向感測器
                        // 在直向握持時輸出會側躺。
                        creator.setOrientation(dngExifOrientation)
                        // A01: 原始感測器像素原樣寫入；orientation 只是 metadata tag，
                        // 前鏡 mirror 不在 DNG 像素上套用（presentation-only）。
                        creator.writeImage(fos, image)
                    }
                }
                if (outputFile.length() <= 0L) {
                    throw IllegalStateException("DNG_WRITE_EMPTY")
                }
            } catch (e: Throwable) {
                // 寫入失敗或被 AOSP 拒絕時不可留下 0 byte 假 RAW；刪除這次新建的輸出檔。
                runCatching { outputFile.delete() }
                throw e
            }
            Log.i(TAG, "DNG 已寫入: ${outputFile.absolutePath} (${outputFile.length()} bytes)")

            return DngCaptureOutcome.Success(
                file = outputFile,
                width = size.width,
                height = size.height,
                bytes = outputFile.length(),
                pixelModeVerified = requestMaximumResolution,
                manualControlNote = manualNote,
                perControl = perControl,
                dngOrientation = dngOrientation,
                dngExifOrientation = dngExifOrientation,
                controlNote = controlNote,
                observedZoomRatio = observedZoomRatio,
                observedCropRect = observedCropRect,
                observedEvIndex = observedEvIndex,
                observedAeMode = observedAeMode
            )
        } catch (e: Throwable) {
            Log.w(TAG, "RAW 擷取失敗", e)
            return DngCaptureOutcome.Failure("${e.javaClass.simpleName}: ${e.message}")
        } finally {
            runCatching { session?.close() }
            runCatching { device?.close() }
            runCatching { reader?.close() }
            thread.quitSafely()
        }
    }
}

sealed class DngCaptureOutcome {
    data class Success(
        val file: File,
        val width: Int,
        val height: Int,
        val bytes: Long,
        /** true only when CaptureResult confirmed SENSOR_PIXEL_MODE_MAXIMUM_RESOLUTION. */
        val pixelModeVerified: Boolean = false,
        /**
         * R9.8-C3-03: 手動控制的驗證結論。`manual=auto` 表示這次沒有手動要求；
         * `manual=confirmed` 表示 CaptureResult 的實測值與請求一致；
         * `manual=inconclusive(...)` 表示 HAL 沒回報必要欄位，值可能套用了
         * 但無法證實 —— 這種情況不得對使用者宣稱「已套用」。
         */
        val manualControlNote: String = "manual=auto",
        /**
         * R9.8-C3-02 (V13)：逐項結論，供 UI 分別更新曝光與對焦。
         * null 代表這次擷取沒有手動要求。
         */
        val perControl: ManualControlVerdicts.PerControl? = null,
        /** vc47: 套用的順時針角度（0/90/180/270）。 */
        val dngOrientation: Int = 0,
        /** vc47: 實際寫入 DNG TIFF Orientation tag 的 EXIF 值（1=NORMAL, 3=180, 6=90CW, 8=270）。 */
        val dngExifOrientation: Int = 1,
        /** R11 A：zoom/EV 控制回讀摘要；controls=auto 表示未請求。 */
        val controlNote: String = "controls=auto",
        /** R11 A：CaptureResult 實測值，供 CameraManager 同步 requested/confirmed。 */
        val observedZoomRatio: Float? = null,
        val observedCropRect: RawCropRect? = null,
        val observedEvIndex: Int? = null,
        val observedAeMode: Int? = null
    ) : DngCaptureOutcome()

    data class Failure(val reason: String) : DngCaptureOutcome()
}

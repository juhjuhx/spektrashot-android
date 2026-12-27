package com.spektrashoot.app.diagnostics

import android.app.Activity
import android.app.ActivityManager
import android.content.Context
import android.content.res.Configuration
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager as SysCameraManager
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.util.Size
import android.view.WindowInsets
import android.view.WindowManager
import com.spektrashoot.app.BuildConfig
import androidx.camera.core.CameraSelector
import com.spektrashoot.app.camera.CameraManager
import com.spektrashoot.app.camera.CameraState
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * 裝置診斷：蒐集系統、相機、DPI/視窗配置、Vulkan、記憶體、溫度資訊，
 * 全部僅在本機產生，不會自動上傳。匯出為 JSON 供分享或除錯。
 */
object DeviceDiagnostics {

    fun collect(context: Context, cameraManager: CameraManager? = null): JSONObject {
        val root = JSONObject()
        root.put("reportVersion", 2)
        root.put("generatedAtMs", System.currentTimeMillis())
        root.put("generatedAtIso", java.time.Instant.ofEpochMilli(System.currentTimeMillis()).toString())
        root.put("appPackage", context.packageName)
        root.put("appVersionCode", try { context.packageManager.getPackageInfo(context.packageName, 0).longVersionCode } catch (e: Exception) { -1 })
        root.put("appVersionName", try { context.packageManager.getPackageInfo(context.packageName, 0).versionName } catch (e: Exception) { "?" })
        // R9.4-A1: verifiable build identity (real applicationId incl .debug suffix,
        // real Git SHA from BuildConfig, or honest UNKNOWN). Additive; top-level
        // appVersionCode/appVersionName above are preserved for older consumers.
        val pkgInfo = try {
            context.packageManager.getPackageInfo(context.packageName, 0)
        } catch (e: Exception) { null }
        val buildIdentity = BuildIdentityPolicy.resolve(
            rawSha = BuildConfig.GIT_SHA,
            versionName = pkgInfo?.versionName,
            versionCode = pkgInfo?.longVersionCode ?: -1L,
            applicationId = context.packageName,
            buildType = if (BuildConfig.DEBUG) "debug" else "release"
        )
        root.put("buildIdentity", buildIdentity.toJson().apply {
            put("schemaViolations", JSONArray(buildIdentity.validate()))
        })
        root.put("note", "本報告僅在本機產生，未自動上傳。包含硬體規格、DPI/視窗配置與即時相機狀態。")

        root.put("displayAndInsets", collectDisplayAndInsets(context))
        root.put("cameraRuntimeState", collectCameraRuntimeState(cameraManager))
        root.put("system", collectSystem(context))
        root.put("soc", collectSoc())
        root.put("memory", collectMemory(context))
        root.put("storage", collectStorage(context))
        root.put("battery", collectBattery(context))
        root.put("thermal", collectThermal())
        root.put("vulkanProbe", collectVulkan(context))
        root.put("spektraLabVulkanEngine", com.spektrashoot.app.render.SpectralEngine.getDiagnostics())
        root.put("profileManifest", com.spektrashoot.app.model.ProfileManifestCatalogue.toJson(context))
        val selfTestFile = File(context.filesDir, "spectral_selftest/selftest_report.json")
        if (selfTestFile.exists()) {
            try {
                root.put("lastSelfTestReport", JSONObject(selfTestFile.readText()))
            } catch (_: Exception) {}
        }
        root.put("cameras", collectCameras(context))
        // R9-10: additive typed report (advertised vs observed). reportVersion stays 2
        // for backwards compatibility; capabilityReport is a self-validating sub-object.
        val capReport = buildCapabilityReport(context, cameraManager)
        root.put("capabilityReport", capReport.toJson().apply {
            put("schemaViolations", JSONArray(capReport.validate()))
        })
        // R9.1 / DIAG-11：opt-in 操作事件 ring（本機、有界、無 PII）。
        // 與硬體能力報告分開，讓使用者能匯出「這台裝置實際做了什麼」。
        root.put("operationTrace", OperationTrace.dumpJson())
        return root
    }

    /**
     * R9-10 Android adapter: translates the existing org.json collectors into the
     * pure-Kotlin [DeviceCapabilityReport]. No new Android hardware queries are
     * introduced — we reuse collectCameras/collectVulkan/collectCameraRuntimeState.
     */
    fun buildCapabilityReport(context: Context, cameraManager: CameraManager? = null): DeviceCapabilityReport {
        val cams = collectCameras(context)
        val lenses = (0 until cams.length()).mapNotNull { i ->
            val c = cams.optJSONObject(i) ?: return@mapNotNull null
            val id = c.optString("cameraId", "")
            if (id.isEmpty()) return@mapNotNull null
            LensCapability(
                cameraId = id,
                facing = c.optString("lensFacing", "UNKNOWN"),
                hardwareLevel = c.optString("hardwareLevel", "UNKNOWN"),
                advertisedCapabilities = c.optJSONArray("capabilities").toStringList(),
                supportsRawSensor = c.optBoolean("supportsRawSensor", false),
                rawSensorSizes = c.optJSONArray("rawSensorSizes").toStringList(),
                jpegSizes = c.optJSONArray("jpegSizes").toStringList(),
                focalLengthsMm = c.optJSONArray("focalLengthsMm")?.let { arr ->
                    (0 until arr.length()).mapNotNull { j -> runCatching { arr.getDouble(j).toFloat() }.getOrNull() }
                } ?: emptyList(),
                sensorPhysicalSizeMm = c.optString("sensorPhysicalSizeMm", null).takeUnless { it.isNullOrBlank() },
                hasAf = c.optBoolean("supportsManualFocus", false),
                hasOis = c.optJSONArray("lensStateStabilization")?.length()?.let { it > 0 } ?: false
            )
        }

        val runtime = collectCameraRuntimeState(cameraManager)
        val lastErr = runtime.opt("lastCameraError")
        val observed = ObservedBinding(
            boundCameraId = cameraManager?.activeLens?.cameraId,
            cameraState = runtime.optString("currentCameraState", "UNKNOWN"),
            lensFacing = runtime.optString("currentLensFacing", "UNKNOWN"),
            qualityMode = cameraManager?.qualityMode?.name ?: "UNKNOWN",
            outputFormatLabel = cameraManager?.qualityDecision?.outputFormatLabel ?: "UNKNOWN",
            rawCapabilityDiagnostic = cameraManager?.rawCapabilityDiagnostic ?: "UNPROBED",
            // R9-20: real call site for the stable CameraX >=1.5 capabilities API.
            cameraxRawJpegCapability = try {
                cameraManager?.getRawJpegCapabilityStatus() ?: "CAMERA_MANAGER_NOT_ATTACHED"
            } catch (e: Throwable) { "QUERY_FAILED: ${e.javaClass.simpleName}" },
            // R9.3: real output-format capability + honest Ultra HDR status.
            supportedOutputFormats = try {
                cameraManager?.getSupportedOutputFormatsLabel() ?: "CAMERA_MANAGER_NOT_ATTACHED"
            } catch (e: Throwable) { "QUERY_FAILED: ${e.javaClass.simpleName}" },
            ultraHdrStatus = cameraManager?.outputFormatDiagnostic ?: "NOT_REQUESTED",
            lastCameraError = (lastErr as? JSONObject)?.optString("message", null)?.takeIf { it.isNotBlank() }
        )

        val vk = collectVulkan(context)
        // Keep the PASS/FAIL/NOT_TESTED status strings verbatim; do NOT coerce to
        // booleans (NOT_TESTED is not the same claim as FAIL).
        val vulkan = VulkanCapability(
            nativeEngineLoaded = vk.optString("NATIVE_ENGINE_LOADED", "NOT_TESTED"),
            vulkanDeviceFound = vk.optString("VULKAN_DEVICE_FOUND", "NOT_TESTED"),
            vulkanPipelineReady = vk.optString("VULKAN_PIPELINE_READY", "NOT_TESTED"),
            spectralSessionReady = vk.optString("SPECTRAL_SESSION_READY", "NOT_TESTED")
        )

        // R9.3: translate the real CameraCharacteristics facts into the
        // platform-neutral, JVM-tested honesty model.
        val highRes = (0 until cams.length()).mapNotNull { i ->
            val c = cams.optJSONObject(i) ?: return@mapNotNull null
            val id = c.optString("cameraId", "")
            if (id.isEmpty()) return@mapNotNull null
            val rawCaps = JSONArray()
            val capInts = c.optJSONArray("capabilityInts")
            val ints = if (capInts != null) {
                (0 until capInts.length()).mapNotNull { j -> runCatching { capInts.getInt(j) }.getOrNull() }
            } else emptyList()
            ints.forEach { rawCaps.put(it) }
            HighResCapabilityPolicy.from(
                SensorFacts(
                    cameraId = id,
                    capabilityInts = ints.toIntArray(),
                    defaultRawSizes = c.optJSONArray("rawSensorSizes").toStringList(),
                    defaultJpegSizes = c.optJSONArray("jpegSizes").toStringList(),
                    maximumResolutionRawSizes = c.optJSONArray("maximumResolutionRawSizes").toStringList(),
                    maximumResolutionJpegSizes = c.optJSONArray("maximumResolutionJpegSizes").toStringList(),
                    binningFactor = c.optString("binningFactor", null).takeUnless { it.isNullOrBlank() },
                    pixelArraySizeMaximumResolution = c.optString("pixelArraySizeMaximumResolution", null).takeUnless { it.isNullOrBlank() },
                    hasMaximumResolutionStreamMap = c.optBoolean("hasMaximumResolutionStreamMap", false),
                    oemExtensionStatus = c.optString("oemExtensionStatus", "NOT_QUERIED"),
                    oemExtensionModes = c.optJSONArray("oemExtensionModes").toStringList()
                )
            )
        }

        return DeviceCapabilityReport(
            generatedAtMs = System.currentTimeMillis(),
            appPackage = context.packageName,
            appVersionName = try {
                context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "?"
            } catch (_: Exception) { "?" },
            androidSdkInt = Build.VERSION.SDK_INT,
            androidBuildFingerprintDigest = DeviceCapabilityReport.sanitizeSecret(Build.FINGERPRINT),
            lenses = lenses,
            observed = observed,
            vulkan = vulkan,
            deviceStatus = "DEVICE_PENDING", // no X200 Pro physical acceptance yet
            highResCapabilities = highRes
        )
    }

    private fun JSONArray?.toStringList(): List<String> =
        this?.let { arr -> (0 until arr.length()).mapNotNull { j -> runCatching { arr.getString(j) }.getOrNull() } }
            ?: emptyList()

    private fun collectDisplayAndInsets(context: Context): JSONObject {
        val o = JSONObject()
        try {
            val dm = context.resources.displayMetrics
            val cfg = context.resources.configuration
            o.put("displayWidthPx", dm.widthPixels)
            o.put("displayHeightPx", dm.heightPixels)
            o.put("density", dm.density)
            o.put("densityDpi", dm.densityDpi)
            o.put("scaledDensity", dm.scaledDensity)
            o.put("fontScale", cfg.fontScale)
            o.put("uiOrientation", if (cfg.orientation == Configuration.ORIENTATION_LANDSCAPE) "LANDSCAPE" else "PORTRAIT")

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val wm = context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
                val currentMetrics = wm?.currentWindowMetrics
                if (currentMetrics != null) {
                    val bounds = currentMetrics.bounds
                    o.put("windowBoundsPx", "${bounds.width()}x${bounds.height()}")
                    o.put("availableWidthDp", bounds.width() / dm.density)
                    o.put("availableHeightDp", bounds.height() / dm.density)

                    val insets = currentMetrics.windowInsets
                    val statusInsets = insets.getInsets(WindowInsets.Type.statusBars())
                    o.put("statusBarInsetPx", "top=${statusInsets.top}, bottom=${statusInsets.bottom}")
                    val navInsets = insets.getInsets(WindowInsets.Type.navigationBars())
                    o.put("navigationBarInsetPx", "bottom=${navInsets.bottom}, left=${navInsets.left}, right=${navInsets.right}")

                    val cutout = insets.displayCutout
                    if (cutout != null) {
                        o.put("displayCutoutSafeInsets", "top=${cutout.safeInsetTop}, bottom=${cutout.safeInsetBottom}, left=${cutout.safeInsetLeft}, right=${cutout.safeInsetRight}")
                        o.put("displayCutoutBoundingRects", cutout.boundingRects.joinToString("; ") { it.toString() })
                    } else {
                        o.put("displayCutout", "NONE")
                    }
                }
            }
            o.put("appWindowMode", if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && (context as? Activity)?.isInMultiWindowMode == true) "MULTI_WINDOW" else "FULLSCREEN")
        } catch (e: Exception) {
            o.put("error", e.message)
        }
        return o
    }

    private fun collectCameraRuntimeState(cameraManager: CameraManager?): JSONObject {
        val o = JSONObject()
        if (cameraManager != null) {
            // R9.4-B：實際綁定 Camera ID（讀回驗證 / 退階誠實標記）。
            val boundView = com.spektrashoot.app.camera.BoundCameraDisplay.resolve(
                cameraManager.boundCameraFacts
            )
            o.put("boundCamera", boundView.toJson())
            o.put("requestedId", cameraManager.boundCameraFacts.requestedCameraId ?: JSONObject.NULL)
            o.put("cameraXIds", JSONArray(cameraManager.exposedIds.toList()))
            o.put("activePreviewPhysicalId", cameraManager.activePhysicalId ?: JSONObject.NULL)
            o.put("lastStillRequestNotFileProof", cameraManager.lastStill ?: JSONObject.NULL)
            o.put("zoomRangeAndReadback", JSONArray(listOf(cameraManager.zoomMin, cameraManager.zoomMax, cameraManager.zoomRatio)))
            o.put("currentCameraState", cameraManager.currentState.name)
            o.put("currentLensFacing", if (cameraManager.currentLensFacing == CameraSelector.LENS_FACING_BACK) "BACK" else "FRONT")
            o.put("previewSurfaceSize", "${cameraManager.previewView.width}x${cameraManager.previewView.height}")
            val history = synchronized(cameraManager.stateHistory) { cameraManager.stateHistory.toList() }
            val arr = JSONArray()
            history.takeLast(25).forEach { rec ->
                arr.put(JSONObject().apply {
                    put("state", rec.state.name)
                    put("timestampMs", rec.timestampMs)
                    put("cameraId", rec.cameraId ?: "unknown")
                    put("surfaceSize", rec.surfaceSize ?: "unknown")
                    put("errorCode", rec.errorCode ?: "NONE")
                    put("message", rec.message ?: "")
                })
            }
            o.put("stateHistory", arr)
            val lastError = history.lastOrNull { it.state == CameraState.ERROR }
            if (lastError != null) {
                o.put("lastCameraError", JSONObject().apply {
                    put("timestampMs", lastError.timestampMs)
                    put("errorCode", lastError.errorCode)
                    put("message", lastError.message)
                })
            } else {
                o.put("lastCameraError", "NONE")
            }
        } else {
            o.put("status", "NOT_ATTACHED")
        }
        return o
    }

    private fun collectSystem(context: Context): JSONObject {
        val o = JSONObject()
        o.put("androidVersion", Build.VERSION.RELEASE)
        o.put("sdkInt", Build.VERSION.SDK_INT)
        o.put("manufacturer", Build.MANUFACTURER)
        o.put("brand", Build.BRAND)
        o.put("model", Build.MODEL)
        o.put("device", Build.DEVICE)
        o.put("product", Build.PRODUCT)
        o.put("hardware", Build.HARDWARE)
        o.put("fingerprint", Build.FINGERPRINT)
        o.put("supportedAbis", JSONArray(Build.SUPPORTED_ABIS.toList()))
        val props = JSONObject()
        listOf(
            "ro.build.version.overlay", "ro.vendor.build.version.security_patch",
            "ro.build.display.id", "ro.product.vendor.manufacturer",
            "ro.origin.version", "ro.vivo.os.name", "ro.vivo.os.version",
            "ro.build.version.full"
        ).forEach { key ->
            val v = readProp(key)
            if (v != null) props.put(key, v)
        }
        o.put("systemProperties", props)
        return o
    }

    private fun readProp(key: String): String? {
        return try {
            val p = Runtime.getRuntime().exec(arrayOf("getprop", key))
            val out = p.inputStream.bufferedReader().readText().trim()
            p.waitFor()
            if (out.isEmpty()) null else out
        } catch (e: Exception) { null }
    }

    private fun collectSoc(): JSONObject {
        val o = JSONObject()
        try {
            val cpuinfo = File("/proc/cpuinfo").readText()
            val hardware = Regex("Hardware\\s*:\\s*(.+)").find(cpuinfo)?.groupValues?.get(1)?.trim()
            val model = Regex("Model\\s*:\\s*(.+)").find(cpuinfo)?.groupValues?.get(1)?.trim()
            val soc = Regex("Qualcomm Technologies, Inc\\s+(.+)").find(cpuinfo)?.groupValues?.get(1)?.trim()
            o.put("cpuHardware", hardware)
            o.put("cpuModel", model)
            o.put("qualcommChip", soc)
            o.put("cpuCores", Runtime.getRuntime().availableProcessors())
        } catch (e: Exception) {
            o.put("error", e.message)
        }
        try {
            File("/sys/devices/soc0/family").takeIf { it.exists() }?.let { o.put("socFamily", it.readText().trim()) }
            File("/sys/devices/soc0/machine").takeIf { it.exists() }?.let { o.put("socMachine", it.readText().trim()) }
            File("/sys/devices/soc0/revision").takeIf { it.exists() }?.let { o.put("socRevision", it.readText().trim()) }
        } catch (_: Exception) {}
        try {
            val kgsl = File("/sys/class/kgsl/kgsl-3d0")
            if (kgsl.exists()) {
                o.put("gpuAdrenoModel", kgsl.resolve("gpu_model").takeIf { it.exists() }?.readText()?.trim())
                o.put("gpuAdrenoRev", kgsl.resolve("rev").takeIf { it.exists() }?.readText()?.trim())
            }
        } catch (_: Exception) {}
        return o
    }

    private fun collectMemory(context: Context): JSONObject {
        val o = JSONObject()
        try {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            val mi = ActivityManager.MemoryInfo()
            am.getMemoryInfo(mi)
            o.put("totalRamBytes", mi.totalMem)
            o.put("availRamBytes", mi.availMem)
            o.put("lowMemory", mi.lowMemory)
            o.put("thresholdBytes", mi.threshold)
            val runtime = Runtime.getRuntime()
            o.put("javaMaxHeapBytes", runtime.maxMemory())
            o.put("javaUsedBytes", runtime.totalMemory() - runtime.freeMemory())
        } catch (e: Exception) {
            o.put("error", e.message)
        }
        try {
            val meminfo = File("/proc/meminfo").readText()
            Regex("MemTotal:\\s*(\\d+)").find(meminfo)?.let { o.put("meminfoMemTotalKb", it.groupValues[1].toLong()) }
        } catch (_: Exception) {}
        return o
    }

    private fun collectStorage(context: Context): JSONObject {
        val o = JSONObject()
        try {
            val dataDir = context.filesDir.absolutePath
            val stat = StatFs(dataDir)
            o.put("dataTotalBytes", stat.totalBytes)
            o.put("dataAvailableBytes", stat.availableBytes)
            val pics = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES)
            val stat2 = StatFs(pics.absolutePath)
            o.put("picturesTotalBytes", stat2.totalBytes)
            o.put("picturesAvailableBytes", stat2.availableBytes)
        } catch (e: Exception) {
            o.put("error", e.message)
        }
        return o
    }

    private fun collectBattery(context: Context): JSONObject {
        val o = JSONObject()
        try {
            val bm = context.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
            o.put("levelPercent", bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY))
            o.put("isCharging", bm.isCharging)
            o.put("chargeCounterUa", bm.getLongProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER))
        } catch (e: Exception) {
            o.put("error", e.message)
        }
        return o
    }

    private fun collectThermal(): JSONObject {
        val o = JSONObject()
        val zones = JSONArray()
        try {
            File("/sys/class/thermal").listFiles()?.filter { it.name.startsWith("thermal_zone") }?.sortedBy { it.name }?.forEach { z ->
                val zone = JSONObject()
                zone.put("zone", z.name)
                try { zone.put("type", z.resolve("type").takeIf { it.exists() }?.readText()?.trim()) } catch (_: Exception) {}
                try { zone.put("tempMilliC", z.resolve("temp").takeIf { it.exists() }?.readText()?.trim()?.toLongOrNull()) } catch (_: Exception) {}
                zones.put(zone)
            }
        } catch (e: Exception) {
            o.put("error", e.message)
        }
        o.put("thermalZones", zones)
        return o
    }

    private fun collectVulkan(context: Context): JSONObject {
        val o = JSONObject()
        val candidates = listOf(
            "/system/lib64/libvulkan.so",
            "/system/lib/libvulkan.so",
            "/vendor/lib64/libvulkan.so",
            "/vendor/lib/libvulkan.so",
            "/system/lib64/libvulkan.so.1",
            "/vendor/lib64/libvulkan.so.1"
        )
        val found = JSONArray()
        candidates.forEach { p -> if (File(p).exists()) found.put(p) }
        o.put("vulkanDriverFilesFound", found)

        // 執行或讀取真實 JNI Native Vulkan 探測 (G1)
        val spectralDiag = com.spektrashoot.app.render.SpectralEngine.getDiagnostics()
        o.put("NATIVE_ENGINE_LOADED", spectralDiag.optString("NATIVE_ENGINE_LOADED", "NOT_TESTED"))
        o.put("VULKAN_DEVICE_FOUND", spectralDiag.optString("VULKAN_DEVICE_FOUND", "NOT_TESTED"))
        o.put("VULKAN_PIPELINE_READY", spectralDiag.optString("VULKAN_PIPELINE_READY", "NOT_TESTED"))
        o.put("SPECTRAL_SESSION_READY", spectralDiag.optString("SPECTRAL_SESSION_READY", "NOT_TESTED"))
        o.put("nativeVulkanProbe", spectralDiag.opt("vulkanProbeDetailed") ?: "NOT_PROBED")
        return o
    }

    private fun collectCameras(context: Context): JSONArray {
        val arr = JSONArray()
        try {
            val cm = context.getSystemService(Context.CAMERA_SERVICE) as SysCameraManager
            cm.cameraIdList.forEach { id ->
                val c = cm.getCameraCharacteristics(id)
                val cam = JSONObject()
                cam.put("cameraId", id)
                cam.put("lensFacing", when (c.get(CameraCharacteristics.LENS_FACING)) {
                    CameraCharacteristics.LENS_FACING_BACK -> "BACK"
                    CameraCharacteristics.LENS_FACING_FRONT -> "FRONT"
                    CameraCharacteristics.LENS_FACING_EXTERNAL -> "EXTERNAL"
                    else -> "UNKNOWN"
                })
                cam.put("hardwareLevel", when (c.get(CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL)) {
                    CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_LEGACY -> "LEGACY"
                    CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_LIMITED -> "LIMITED"
                    CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_FULL -> "FULL"
                    CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_3 -> "LEVEL_3"
                    CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_EXTERNAL -> "EXTERNAL"
                    else -> "UNKNOWN"
                })
                val caps = c.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES) ?: IntArray(0)
                val capNames = mutableListOf<String>()
                val capMap = linkedMapOf(
                    CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_BACKWARD_COMPATIBLE to "BACKWARD_COMPATIBLE",
                    CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR to "MANUAL_SENSOR",
                    CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_POST_PROCESSING to "MANUAL_POST_PROCESSING",
                    CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_RAW to "RAW",
                    CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_PRIVATE_REPROCESSING to "PRIVATE_REPROCESSING",
                    CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_READ_SENSOR_SETTINGS to "READ_SENSOR_SETTINGS",
                    CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_BURST_CAPTURE to "BURST_CAPTURE",
                    CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_YUV_REPROCESSING to "YUV_REPROCESSING",
                    CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_DEPTH_OUTPUT to "DEPTH_OUTPUT",
                    CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_CONSTRAINED_HIGH_SPEED_VIDEO to "CONSTRAINED_HIGH_SPEED_VIDEO",
                    CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_ULTRA_HIGH_RESOLUTION_SENSOR to "ULTRA_HIGH_RESOLUTION_SENSOR"
                )
                caps.forEach { cap -> capMap[cap]?.let { capNames.add(it) } }
                cam.put("capabilities", JSONArray(capNames))
                // Keep the raw integers so HighResCapabilityPolicy can decide
                // independently of our display-name map (no claimed capability).
                cam.put("capabilityInts", JSONArray().apply { caps.forEach { put(it) } })
                cam.put("supportsRawSensor", caps.contains(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_RAW))

                val map = c.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
                if (map != null) {
                    val jpegSizes = map.getOutputSizes(android.graphics.ImageFormat.JPEG).map { Size(it.width, it.height).toString() }
                    val rawSizes = try { map.getOutputSizes(android.graphics.ImageFormat.RAW_SENSOR).map { Size(it.width, it.height).toString() } } catch (_: Exception) { emptyList<String>() }
                    cam.put("jpegSizes", JSONArray(jpegSizes))
                    cam.put("rawSensorSizes", JSONArray(rawSizes))
                    cam.put("rawSensorMaxSize", rawSizes.maxByOrNull { it } ?: "none")
                }
                // R9.3: ULTRA_HIGH_RESOLUTION_SENSOR / SENSOR_PIXEL_MODE facts.
                // These CameraCharacteristics keys exist from API 31; minSdk is
                // 30, so the whole block is SDK-guarded and exception-guarded.
                var hasMaxResMap = false
                var binning: String? = null
                var pixelArrayMax: String? = null
                var maxRaw: List<String> = emptyList()
                var maxJpeg: List<String> = emptyList()
                if (Build.VERSION.SDK_INT >= 31) {
                    try {
                        binning = c.get(CameraCharacteristics.SENSOR_INFO_BINNING_FACTOR)?.let { "${it.width}x${it.height}" }
                        pixelArrayMax = c.get(CameraCharacteristics.SENSOR_INFO_PIXEL_ARRAY_SIZE_MAXIMUM_RESOLUTION)?.let { "${it.width}x${it.height}" }
                        val maxMap = c.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP_MAXIMUM_RESOLUTION)
                        if (maxMap != null) {
                            hasMaxResMap = true
                            maxJpeg = try {
                                maxMap.getOutputSizes(android.graphics.ImageFormat.JPEG)
                                    ?.map { Size(it.width, it.height).toString() } ?: emptyList()
                            } catch (_: Exception) { emptyList() }
                            maxRaw = try {
                                maxMap.getOutputSizes(android.graphics.ImageFormat.RAW_SENSOR)
                                    ?.map { Size(it.width, it.height).toString() } ?: emptyList()
                            } catch (_: Exception) { emptyList() }
                        }
                    } catch (e: Throwable) {
                        // An older HAL may throw on an unknown key; stay honest.
                        cam.put("maximumResolutionQueryError", e.javaClass.simpleName)
                    }
                }
                cam.put("hasMaximumResolutionStreamMap", hasMaxResMap)
                cam.put("maximumResolutionRawSizes", JSONArray(maxRaw))
                cam.put("maximumResolutionJpegSizes", JSONArray(maxJpeg))
                if (binning != null) cam.put("binningFactor", binning)
                if (pixelArrayMax != null) cam.put("pixelArraySizeMaximumResolution", pixelArrayMax)
                cam.put("focalLengthsMm", JSONArray((c.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS) ?: floatArrayOf()).toList()))
                cam.put("sensorPhysicalSizeMm", c.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)?.let { "${it.width}x${it.height}" })
                cam.put("maxAnalogIso", c.get(CameraCharacteristics.SENSOR_MAX_ANALOG_SENSITIVITY))
                val sensRange = c.get(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE)
                cam.put("sensorIsoRange", sensRange?.let { "${it.lower}-${it.upper}" })
                val expRange = c.get(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE)
                cam.put("exposureTimeRangeNs", expRange?.let { "${it.lower}-${it.upper}" })
                cam.put("maxFocusRegions", c.get(CameraCharacteristics.CONTROL_MAX_REGIONS_AF))
                cam.put("supportsManualFocus", (c.get(CameraCharacteristics.CONTROL_MAX_REGIONS_AF) ?: 0) > 0)
                cam.put("lensStateStabilization", c.get(CameraCharacteristics.LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION)?.let { arr -> JSONArray(arr.toList()) })
                cam.put("blackLevelPattern", c.get(CameraCharacteristics.SENSOR_BLACK_LEVEL_PATTERN)?.let { "present" })
                cam.put("colorFilterArrangement", c.get(CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT))
                try {
                    val exts = mutableListOf<String>()
                    val extModes = mutableListOf<String>()
                    var extStatus = "NOT_QUERIED"
                    if (Build.VERSION.SDK_INT >= 31) {
                        try {
                            val ec = cm.getCameraExtensionCharacteristics(id)
                            if (ec != null) {
                                extStatus = "QUERIED"
                                exts.add("supportedExtensionCount=${ec.supportedExtensions.size}")
                                ec.supportedExtensions.forEach { ext ->
                                    exts.add("EXTENSION_${ext}")
                                    extModes.add("EXTENSION_${ext}")
                                }
                            } else {
                                extStatus = "NO_EXTENSION_CHARACTERISTICS"
                            }
                        } catch (e: Exception) {
                            extStatus = "QUERY_FAILED: ${e.javaClass.simpleName}"
                            exts.add("extensionQueryError=${e.message}")
                        }
                    }
                    cam.put("extensions", JSONArray(exts))
                    // R9.3: OEM HDR/NIGHT etc. are reported verbatim, never assumed.
                    cam.put("oemExtensionStatus", extStatus)
                    cam.put("oemExtensionModes", JSONArray(extModes))
                } catch (e: Exception) {
                    cam.put("extensionsError", e.message)
                    cam.put("oemExtensionStatus", "QUERY_FAILED: ${e.javaClass.simpleName}")
                }
                arr.put(cam)
            }
        } catch (e: Exception) {
            arr.put(JSONObject().put("error", e.message))
        }
        return arr
    }

    fun exportToJsonFile(context: Context, cameraManager: CameraManager? = null): File {
        val json = collect(context, cameraManager).toString(2)
        val dir = File(context.cacheDir, "diagnostics")
        dir.mkdirs()
        val f = File(dir, "spektrashoot_diagnostics_${System.currentTimeMillis()}.json")
        f.writeText(json)
        return f
    }
}

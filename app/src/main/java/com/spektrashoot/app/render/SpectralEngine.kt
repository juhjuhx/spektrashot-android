package com.spektrashoot.app.render

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import app.spektralab.engine.SpektraLabEngine
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * SpektraLab 光譜底片 Native 引擎管理單例。
 * 負責：
 * 1. 釋放與驗證 APK 內建的 profiles / shaders / LUTs 資產。
 * 2. 初始化 Android arm64-v8a Native Vulkan Compute 核心。
 * 3. 探測 GPU 能力、Vulkan 版本、Physical device、Workgroup limits 與 Storage buffer range (G1)。
 * 4. 提供安全的 Session 開啟與生命週期管理。
 * 5. 當 Vulkan 不可用時安全標記，無縫降級至 FAST 引擎。
 */
object SpectralEngine {

    private const val TAG = "SpectralEngine"
    private const val BUNDLE_VERSION = "spektralab_r5_v1"

    private val LOCK = Any()
    private var engine: SpektraLabEngine? = null

    @Volatile
    var isInitialized: Boolean = false
        private set

    @Volatile
    var isVulkanAvailable: Boolean = false
        private set

    @Volatile
    var initError: String? = null
        private set

    // G1 狀態徽章：PASS / FAIL / NOT_TESTED
    @Volatile
    var nativeEngineLoadedStatus: String = "NOT_TESTED"
        private set

    @Volatile
    var vulkanDeviceFoundStatus: String = "NOT_TESTED"
        private set

    @Volatile
    var vulkanPipelineReadyStatus: String = "NOT_TESTED"
        private set

    @Volatile
    var spectralSessionReadyStatus: String = "NOT_TESTED"
        private set

    var vulkanProbeJson: JSONObject? = null
        private set

    var deviceProfileJson: String? = null
        private set

    var capabilitiesJson: String? = null
        private set

    var buildInfo: String? = null
        private set

    /**
     * 執行深度 Native Vulkan 探測 (G1)
     */
    fun probeVulkan(context: Context): JSONObject {
        synchronized(LOCK) {
            val appContext = context.applicationContext
            try {
                val nativeLibDir = appContext.applicationInfo.nativeLibraryDir
                SpektraLabEngine.prepare(nativeLibDir)
                nativeEngineLoadedStatus = "PASS"
            } catch (t: Throwable) {
                nativeEngineLoadedStatus = "FAIL"
                vulkanDeviceFoundStatus = "NOT_TESTED"
                vulkanPipelineReadyStatus = "NOT_TESTED"
                spectralSessionReadyStatus = "NOT_TESTED"
                val errObj = JSONObject().apply {
                    put("NATIVE_ENGINE_LOADED", "FAIL")
                    put("VULKAN_DEVICE_FOUND", "NOT_TESTED")
                    put("VULKAN_PIPELINE_READY", "NOT_TESTED")
                    put("SPECTRAL_SESSION_READY", "NOT_TESTED")
                    put("error", "Native library 載入失敗: ${t.message}")
                }
                vulkanProbeJson = errObj
                return errObj
            }

            return try {
                val resourcesDir = ensureResourcesExtracted(appContext)
                val probeStr = SpektraLabEngine.probeVulkan(resourcesDir.absolutePath)
                val obj = JSONObject(probeStr)
                vulkanProbeJson = obj

                nativeEngineLoadedStatus = obj.optString("NATIVE_ENGINE_LOADED", "PASS")
                vulkanDeviceFoundStatus = obj.optString("VULKAN_DEVICE_FOUND", "FAIL")
                vulkanPipelineReadyStatus = obj.optString("VULKAN_PIPELINE_READY", "FAIL")
                val sessionReady = obj.optString("SPECTRAL_SESSION_READY", "NOT_TESTED")
                if (engine != null && isVulkanAvailable) {
                    spectralSessionReadyStatus = "PASS"
                } else {
                    spectralSessionReadyStatus = sessionReady
                }
                obj
            } catch (t: Throwable) {
                Log.e(TAG, "Vulkan 探測執行異常: ${t.message}", t)
                val errObj = JSONObject().apply {
                    put("NATIVE_ENGINE_LOADED", nativeEngineLoadedStatus)
                    put("VULKAN_DEVICE_FOUND", "FAIL")
                    put("VULKAN_PIPELINE_READY", "FAIL")
                    put("SPECTRAL_SESSION_READY", "NOT_TESTED")
                    put("error", t.message ?: t.toString())
                }
                vulkanProbeJson = errObj
                errObj
            }
        }
    }

    fun initialize(context: Context): Boolean {
        if (isInitialized) return isVulkanAvailable

        synchronized(LOCK) {
            if (isInitialized) return isVulkanAvailable

            val appContext = context.applicationContext
            try {
                // 1. 準備 Native 函式庫路徑
                val nativeLibDir = appContext.applicationInfo.nativeLibraryDir
                SpektraLabEngine.prepare(nativeLibDir)
                nativeEngineLoadedStatus = "PASS"

                // 2. 解開資產至應用程式內部目錄
                val resourcesDir = ensureResourcesExtracted(appContext)

                // 3. 執行 Vulkan 探測記錄硬體能力
                try {
                    probeVulkan(appContext)
                } catch (pe: Throwable) {
                    Log.w(TAG, "預探測失敗: ${pe.message}")
                }

                // 4. 嘗試初始化 Vulkan 光譜引擎
                val logFile = File(appContext.cacheDir, "spektralab_vk.log")
                val inst = SpektraLabEngine.create(resourcesDir.absolutePath, logFile.absolutePath)
                engine = inst
                isVulkanAvailable = true
                spectralSessionReadyStatus = "PASS"
                buildInfo = SpektraLabEngine.buildInfo()

                try {
                    capabilitiesJson = inst.capabilities()
                    deviceProfileJson = inst.deviceProfile()
                } catch (e: Throwable) {
                    Log.w(TAG, "探測 capabilities / deviceProfile 失敗: ${e.message}")
                }

                Log.i(TAG, "SpektraLab Engine 初始化成功 (Vulkan 可用)")
            } catch (t: Throwable) {
                isVulkanAvailable = false
                spectralSessionReadyStatus = "FAIL"
                initError = t.message ?: t.toString()
                Log.e(TAG, "SpektraLab Engine 初始化失敗，退回 FAST 模式: $initError", t)
            } finally {
                isInitialized = true
            }

            return isVulkanAvailable
        }
    }

    /**
     * 從 Bitmap 建立一個新的光譜模擬 Session。
     * 將 Bitmap 像素轉換為 packed RGB float32 Direct ByteBuffer。
     */
    fun openSession(bitmap: Bitmap): SpectralSession? {
        val eng = engine ?: return null
        if (!isVulkanAvailable) return null

        val w = bitmap.width
        val h = bitmap.height
        val channels = 3

        val byteBuffer = ByteBuffer.allocateDirect(w * h * channels * 4).order(ByteOrder.nativeOrder())
        val floatBuffer = byteBuffer.asFloatBuffer()

        val pixels = IntArray(w)
        for (y in 0 until h) {
            bitmap.getPixels(pixels, 0, w, 0, y, w, 1)
            for (x in 0 until w) {
                val c = pixels[x]
                val r = ((c shr 16) and 0xFF) / 255.0f
                val g = ((c shr 8) and 0xFF) / 255.0f
                val b = (c and 0xFF) / 255.0f
                floatBuffer.put(r)
                floatBuffer.put(g)
                floatBuffer.put(b)
            }
        }
        byteBuffer.rewind()

        return try {
            val nativeSession = eng.openSession(byteBuffer, w, h, channels)
            // 8-bit bitmap ingress = sRGB encoded; encoding 固定在此，不由配方改。
            SpectralSession(nativeSession, w, h, SourceEncoding.SRGB_ENCODED)
        } catch (t: Throwable) {
            Log.e(TAG, "eng.openSession 失敗: ${t.message}", t)
            null
        }
    }

    /**
     * B1-RAW-LINEAR: 從 libraw 解出的 packed linear float RGB（ProPhoto linear，
     * w*h*3 floats）建立光譜 Session。輸入已是引擎期望的線性 ProPhoto 數值，
     * 不經 8-bit sRGB 轉換；`spk_open` 會複製像素，呼叫端可立即釋放 RAW handle。
     */
    fun openSessionFromLinear(buffer: ByteBuffer, width: Int, height: Int): SpectralSession? {
        val eng = engine ?: return null
        if (!isVulkanAvailable) return null
        val channels = 3
        val needed = width.toLong() * height.toLong() * channels * 4L
        if (width <= 0 || height <= 0 || buffer.capacity().toLong() < needed) {
            Log.e(TAG, "openSessionFromLinear: buffer too small (${buffer.capacity()} < $needed)")
            return null
        }
        return try {
            buffer.rewind()
            val nativeSession = eng.openSession(buffer, width, height, channels)
            // LibRaw packed linear float ingress = ProPhoto linear, 無 CCTF。
            SpectralSession(nativeSession, width, height, SourceEncoding.PROPHOTO_LINEAR)
        } catch (t: Throwable) {
            Log.e(TAG, "openSessionFromLinear 失敗: ${t.message}", t)
            null
        }
    }

    /**
     * R9.8-C4-01: 把用不到的裝置記憶體還回去。
     *
     * 決策由 [NativePoolTrimPolicy] 做；這裡只負責在引擎存在時執行它。
     * 回傳實際釋放的位元組數，0 是合法答案（池子本來就是空的、或後端
     * 沒有池子），呼叫端不得當成失敗。
     *
     * 不碰任何 session 或渲染狀態 —— 原生端保證不會釋放 refs > 0 的
     * 緩衝，所以渲染中呼叫也是安全的。這正是「為什麼不是等到
     * spk_engine_destroy 才清」的答案：這個 App 整個使用期間只開一次
     * 引擎，等到關閉才清等於整段時間都握著 arena。
     */
    fun trimIdleMemory(keepBytes: Long): Long {
        val eng = engine ?: return 0L
        return try {
            eng.trimPool(keepBytes)
        } catch (t: Throwable) {
            // 引擎已關閉（IllegalStateException）或其他原因都不該讓呼叫端
            // 崩掉：回收是盡力而為，不是必須成功。
            Log.w(TAG, "trimPool 失敗: ${t.message}")
            0L
        }
    }

    fun ensureResourcesExtracted(context: Context): File {
        val targetDir = File(context.filesDir, "spektralab_resources")
        val marker = File(targetDir, ".bundle_version")

        if (marker.exists() && marker.readText().trim() == BUNDLE_VERSION) {
            return targetDir
        }

        targetDir.deleteRecursively()
        targetDir.mkdirs()

        copyAssetDir(context, "resources", targetDir)
        marker.writeText(BUNDLE_VERSION)
        return targetDir
    }

    private fun copyAssetDir(context: Context, assetPath: String, targetDir: File) {
        val assets = context.assets
        val list = assets.list(assetPath) ?: return

        if (list.isEmpty()) {
            val parent = targetDir.parentFile
            if (parent != null && !parent.exists()) parent.mkdirs()

            assets.open(assetPath).use { input ->
                FileOutputStream(targetDir).use { output ->
                    input.copyTo(output)
                }
            }
        } else {
            if (!targetDir.exists()) targetDir.mkdirs()
            for (child in list) {
                val childAssetPath = if (assetPath.isEmpty()) child else "$assetPath/$child"
                val childTarget = File(targetDir, child)
                copyAssetDir(context, childAssetPath, childTarget)
            }
        }
    }

    fun getDiagnostics(): JSONObject {
        val obj = JSONObject()
        obj.put("initialized", isInitialized)
        obj.put("vulkanAvailable", isVulkanAvailable)
        obj.put("buildInfo", buildInfo ?: "N/A")
        obj.put("initError", initError ?: "None")

        // 4 個狀態指標
        obj.put("NATIVE_ENGINE_LOADED", nativeEngineLoadedStatus)
        obj.put("VULKAN_DEVICE_FOUND", vulkanDeviceFoundStatus)
        obj.put("VULKAN_PIPELINE_READY", vulkanPipelineReadyStatus)
        obj.put("SPECTRAL_SESSION_READY", spectralSessionReadyStatus)

        if (vulkanProbeJson != null) {
            obj.put("vulkanProbeDetailed", vulkanProbeJson)
        }
        if (deviceProfileJson != null) {
            try {
                obj.put("deviceProfile", JSONObject(deviceProfileJson!!))
            } catch (_: Throwable) {
                obj.put("deviceProfileRaw", deviceProfileJson)
            }
        }
        if (capabilitiesJson != null) {
            try {
                obj.put("capabilities", JSONObject(capabilitiesJson!!))
            } catch (_: Throwable) {
                obj.put("capabilitiesRaw", capabilitiesJson)
            }
        }
        return obj
    }
}

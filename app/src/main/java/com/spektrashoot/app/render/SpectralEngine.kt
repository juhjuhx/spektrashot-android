package com.spektrashoot.app.render

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import app.spektralab.engine.SpektraLabEngine
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * SpektraLab 光譜底片 Native 引擎管理單例。
 * 負責：
 * 1. 釋放與驗證 APK 內建的 profiles / shaders / LUTs 資產。
 * 2. 初始化 Android arm64-v8a Native Vulkan Compute 核心。
 * 3. 探測 GPU 能力、Vulkan 版本與 maxStorageBufferRange。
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

    var deviceProfileJson: String? = null
        private set

    var capabilitiesJson: String? = null
        private set

    var buildInfo: String? = null
        private set

    fun initialize(context: Context): Boolean {
        if (isInitialized) return isVulkanAvailable

        synchronized(LOCK) {
            if (isInitialized) return isVulkanAvailable

            val appContext = context.applicationContext
            try {
                // 1. 準備 Native 函式庫路徑
                val nativeLibDir = appContext.applicationInfo.nativeLibraryDir
                SpektraLabEngine.prepare(nativeLibDir)

                // 2. 解開資產至應用程式內部目錄
                val resourcesDir = ensureResourcesExtracted(appContext)

                // 3. 嘗試初始化 Vulkan 光譜引擎
                val logFile = File(appContext.cacheDir, "spektralab_vk.log")
                val inst = SpektraLabEngine.create(resourcesDir.absolutePath, logFile.absolutePath)
                engine = inst
                isVulkanAvailable = true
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

        // 配置 Direct ByteBuffer: w * h * 3 * 4 bytes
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

        val nativeSession = eng.openSession(byteBuffer, w, h, channels)
        return SpectralSession(nativeSession, w, h)
    }

    private fun ensureResourcesExtracted(context: Context): File {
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
            // 是檔案，直接複製
            val parent = targetDir.parentFile
            if (parent != null && !parent.exists()) parent.mkdirs()

            assets.open(assetPath).use { input ->
                FileOutputStream(targetDir).use { output ->
                    input.copyTo(output)
                }
            }
        } else {
            // 是目錄，遞迴巡查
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

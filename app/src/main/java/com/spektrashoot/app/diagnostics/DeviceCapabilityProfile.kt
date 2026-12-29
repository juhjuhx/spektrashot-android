package com.spektrashoot.app.diagnostics

import android.app.ActivityManager
import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager as AndroidCameraManager
import android.os.Build
import com.spektrashoot.app.render.SpectralEngine
import org.json.JSONObject

/**
 * 裝置能力快照：Android API/ABI、記憶體、Vulkan compute 限制、Camera2 能力。
 *
 * 目的不是列出所有硬體細節，而是讓 [RenderBackendPolicy] 能依實際能力
 * 決定預覽解碼尺寸、是否使用 SPECTRAL、以及 Full Export 的記憶體策略。
 * 不針對特定品牌或型號寫死行為。
 */
data class DeviceCapabilityProfile(
    val apiLevel: Int,
    val abi: String,
    val is64Bit: Boolean,
    val totalMemMb: Long,
    val isLowRamDevice: Boolean,
    val vulkanAvailable: Boolean,
    val vulkanDeviceName: String?,
    val vulkanApiVersion: String?,
    val maxStorageBufferRange: Long,
    val maxComputeWorkGroupInvocations: Int,
    val deviceLocalHeapBytes: Long,
    val cameraHasRaw: Boolean,
    val cameraMaxJpegPixels: Long
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("apiLevel", apiLevel)
        put("abi", abi)
        put("is64Bit", is64Bit)
        put("totalMemMb", totalMemMb)
        put("isLowRamDevice", isLowRamDevice)
        put("vulkanAvailable", vulkanAvailable)
        put("vulkanDeviceName", vulkanDeviceName ?: "N/A")
        put("vulkanApiVersion", vulkanApiVersion ?: "N/A")
        put("maxStorageBufferRange", maxStorageBufferRange)
        put("maxComputeWorkGroupInvocations", maxComputeWorkGroupInvocations)
        put("deviceLocalHeapBytes", deviceLocalHeapBytes)
        put("cameraHasRaw", cameraHasRaw)
        put("cameraMaxJpegPixels", cameraMaxJpegPixels)
    }

    companion object {
        fun collect(context: Context): DeviceCapabilityProfile {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            val memInfo = ActivityManager.MemoryInfo()
            am?.getMemoryInfo(memInfo)
            val totalMb = if (memInfo.totalMem > 0) memInfo.totalMem / (1024 * 1024) else 0L

            val abi = Build.SUPPORTED_ABIS.firstOrNull() ?: "unknown"
            val is64 = Build.SUPPORTED_64_BIT_ABIS.isNotEmpty()

            // Vulkan 能力來自既有 probe（不重複建立 instance）
            val probe = SpectralEngine.vulkanProbeJson
            val deviceName = probe?.optString("deviceName")
            val apiVersion = probe?.optString("apiVersion")
            val limits = probe?.optJSONObject("storageBufferRange")
            val maxStorage = limits?.optLong("maxStorageBufferRange", 0L) ?: 0L
            val wg = probe?.optJSONObject("computeWorkgroupLimits")
            val maxInv = wg?.optInt("maxWorkgroupInvocations", 0) ?: 0
            val heapLocal = probe?.optLong("heapDeviceLocalTotalBytes", 0L) ?: 0L

            var hasRaw = false
            var maxJpegPixels = 0L
            try {
                val cm = context.getSystemService(Context.CAMERA_SERVICE) as? AndroidCameraManager
                cm?.cameraIdList?.forEach { id ->
                    val chars = cm.getCameraCharacteristics(id)
                    if (chars.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES)
                            ?.contains(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_RAW) == true
                    ) {
                        hasRaw = true
                    }
                    val size = chars.get(CameraCharacteristics.SENSOR_INFO_PIXEL_ARRAY_SIZE)
                    if (size != null) {
                        val px = size.width.toLong() * size.height.toLong()
                        if (px > maxJpegPixels) maxJpegPixels = px
                    }
                }
            } catch (_: Throwable) {
                // 某些裝置在沒有權限時會丟例外；能力探測失敗不影響拍照
            }

            val lowRam = am?.isLowRamDevice ?: false

            return DeviceCapabilityProfile(
                apiLevel = Build.VERSION.SDK_INT,
                abi = abi,
                is64Bit = is64,
                totalMemMb = totalMb,
                isLowRamDevice = lowRam,
                vulkanAvailable = SpectralEngine.isVulkanAvailable,
                vulkanDeviceName = deviceName,
                vulkanApiVersion = apiVersion,
                maxStorageBufferRange = maxStorage,
                maxComputeWorkGroupInvocations = maxInv,
                deviceLocalHeapBytes = heapLocal,
                cameraHasRaw = hasRaw,
                cameraMaxJpegPixels = maxJpegPixels
            )
        }
    }
}

/**
 * 依 [DeviceCapabilityProfile] 決定渲染後端與尺寸策略。
 * RenderCoordinator 會實際使用 [previewMaxLongEdge] 與 [canUseSpectral]。
 */
class RenderBackendPolicy(val profile: DeviceCapabilityProfile) {

    /**
     * D1：SPECTRAL 不可用的具體原因（null = 可用）。
     * 原本只有 boolean，事後看報告只知「變 FAST」不知為何；現在原因會帶進
     * RenderCoordinator 的 stats 與 bench 樣本（`fallback=...`）。
     */
    val spectralUnavailableReason: String? = when {
        !profile.vulkanAvailable -> "VULKAN_UNAVAILABLE"
        profile.maxComputeWorkGroupInvocations in 1..63 ->
            "WORKGROUP_INVOCATIONS_LT_64(${profile.maxComputeWorkGroupInvocations})"
        else -> null
    }

    /** 是否允許 SPECTRAL：Vulkan 可用且 compute workgroup 合理。 */
    val canUseSpectral: Boolean get() = spectralUnavailableReason == null

    /**
     * 預覽解碼的長邊上限。
     *
     * 預覽不需要整張 50MP 上傳到 GPU；限制長邊可顯著降低 Vulkan buffer
     * 與 upload 成本，Full Export 仍從原始檔重新解碼，不受此限制影響。
     */
    val previewMaxLongEdge: Int = when {
        profile.isLowRamDevice -> 1280
        profile.totalMemMb in 1..3072 -> 1536
        profile.totalMemMb in 3073..6144 -> 2048
        else -> 2560
    }

    /**
     * Full Export 單張允許的最大像素數（避免低記憶體裝置 OOM）。
     * 0 表示不限制。
     */
    val exportMaxPixels: Long = when {
        profile.isLowRamDevice -> 12_000_000L
        profile.totalMemMb in 1..4096 -> 24_000_000L
        else -> 0L
    }

    /** Storage buffer 是否足以處理一個 4 通道 uint16 的預覽平面。 */
    fun fitsStorageBuffer(width: Int, height: Int, channels: Int = 4): Boolean {
        if (profile.maxStorageBufferRange <= 0) return true
        val bytes = width.toLong() * height.toLong() * channels * 2L
        return bytes <= profile.maxStorageBufferRange
    }

    fun describe(): String = buildString {
        append("backend=").append(if (canUseSpectral) "SPECTRAL" else "FAST")
        append(", previewMaxLongEdge=").append(previewMaxLongEdge)
        append(", exportMaxPixels=").append(if (exportMaxPixels == 0L) "unlimited" else exportMaxPixels.toString())
        append(", lowRam=").append(profile.isLowRamDevice)
        append(", memMb=").append(profile.totalMemMb)
        append(", vulkan=").append(profile.vulkanAvailable)
        append(", spectralFallback=").append(spectralUnavailableReason ?: "none")
        append(", gpu=").append(profile.vulkanDeviceName ?: "N/A")
    }
}

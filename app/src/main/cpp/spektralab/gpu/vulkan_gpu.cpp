// vulkan_gpu.cpp -- synchronous Vulkan compute with explicit host transfers.
//
// Compute planes remain device-local; independent reusable host buffers stage
// uploads and readbacks in bounded chunks. Every submission completes before returning, so no
// pooled or staging buffer can be reused while the device still reads it.
// Command batching and native texture export are subsequent steps.
//
// Built everywhere but Apple (Windows and Linux), and on macOS only for parity
// tests (SPEKTRALAB_VULKAN_ON_APPLE, MoltenVK). The Vulkan loader is not
// linked: volk (engine/third_party/volk) opens libvulkan.so.1 / vulkan-1.dll
// at run time, so the binary needs no SDK import library and a machine with
// no Vulkan driver gets an error message rather than a loader failure.
#if !defined(__APPLE__) || defined(SPK_VULKAN_BACKEND)
#include "gpu.hpp"
#include "file_path.hpp"

#include "volk.h"

#include <algorithm>
#include <chrono>
#include <cmath>
#include <cstdint>
#include <cstdarg>
#include <cstdio>
#include <cstdlib>
#include <map>
#include <numeric>
#include <cstring>
#include <fstream>
#include <limits>
#include <memory>
#include <mutex>
#include <string>
#include <unordered_map>
#include <vector>

namespace spk::gpu {

namespace {
// Debug channel: an app cannot read stderr, so the same diagnostics can go to a
// file named by SPK_VK_LOG instead. Dormant unless that variable is set.
FILE* spk_vk_log_file() {
    static FILE* file = nullptr;
    static bool tried = false;
    if (!tried) {
        tried = true;
        const char* path = std::getenv("SPK_VK_LOG");
        if (path && *path) file = std::fopen(path, "a");
    }
    return file;
}
void spk_vk_log(const char* fmt, ...) {
    FILE* file = spk_vk_log_file();
    if (!file) return;
    va_list ap;
    va_start(ap, fmt);
    std::vfprintf(file, fmt, ap);
    va_end(ap);
    std::fputc('\n', file);
    std::fflush(file);
}
}  // namespace

struct Buffer {
    VkBuffer handle = VK_NULL_HANDLE;
    VkDeviceMemory memory = VK_NULL_HANDLE;
    void* mapped = nullptr;
    size_t bytes = 0;
    VkDeviceSize allocation_bytes = 0;
    uint32_t memory_type = UINT32_MAX;
    VkMemoryPropertyFlags memory_flags = 0;
    int refs = 1;
    bool persistent = false;
};

namespace {

constexpr uint32_t kWorkgroup = 256;

std::string vk_error(const char* operation, VkResult result) {
    return std::string(operation) + " failed (VkResult " + std::to_string(int(result)) + ")";
}

// How a kernel may be split into row bands, audited against the shader sources
// (docs/tiling.md carries the evidence for each row):
//   pointwise  out[i] reads in[i] and nothing else -- split anywhere.
//   fir_radius vertical taps of +/- meta[2] when meta[3] == 0, none on a
//              horizontal pass (that one only walks along a row).
//   iir_column the recursive filter owns a whole line; on the vertical pass
//              that line is a column and the dependency has no bound.
//   cross_grid gathers from another grid (resample, stride, overscan); the
//              output may be banded but the source must stay bound whole.
//   global     whole-buffer reduction; never split.
enum TileRule : uint32_t {
    kTilePointwise = 0,
    kTileFirRadius = 1,
    kTileIirColumn = 2,
    kTileCrossGrid = 3,
    kTileGlobal = 4,
};
struct KernelSpec { const char* name; uint32_t bindings; uint32_t workgroup; TileRule tile; };
constexpr KernelSpec kKernels[] = {
    {"spk_math_probe", 2, 1, kTilePointwise},
    // The portable error-free product, in its own kernel so that neither probe
    // has to change the other's output layout. local_size_x = 1, as
    // spk_math_probe's is; the count is the dispatch's `n`.
    {"spk_split_probe", 2, 1, kTileGlobal},
    {"spk_take_rgb", 3, kWorkgroup, kTilePointwise},
    {"spk_matmul3", 4, kWorkgroup, kTilePointwise},
    {"spk_stride_sample", 3, kWorkgroup, kTileCrossGrid},
    {"spk_affine3", 5, kWorkgroup, kTilePointwise},
    {"spk_tc_b", 5, kWorkgroup, kTilePointwise},
    {"spk_lut2d_cubic", 5, kWorkgroup, kTilePointwise},
    {"spk_sep_fir_acc", 6, kWorkgroup, kTileFirRadius},
    {"spk_iir_df_acc", 7, kWorkgroup, kTileIirColumn},
    {"spk_lincomb3", 6, kWorkgroup, kTilePointwise},
    {"spk_log10_guarded", 4, kWorkgroup, kTilePointwise},
    {"spk_curves", 6, kWorkgroup, kTilePointwise},
    {"spk_couplers_correction", 7, kWorkgroup, kTilePointwise},
    {"spk_spectral_epilogue", 7, kWorkgroup, kTilePointwise},
    {"spk_print_exposure", 4, kWorkgroup, kTilePointwise},
    {"spk_cam16ucs_compress", 7, kWorkgroup, kTilePointwise},
    {"spk_cctf_encode_matrix", 4, kWorkgroup, kTilePointwise},
    {"spk_to_rgba16", 3, kWorkgroup, kTilePointwise},
    {"spk_view_grade", 5, kWorkgroup, kTilePointwise},
    {"spk_view_grade_di", 6, kWorkgroup, kTilePointwise},
    {"spk_view_geometry", 4, kWorkgroup, kTileCrossGrid},
    {"spk_view_pack", 4, kWorkgroup, kTilePointwise},
    {"spk_view_cam16", 8, kWorkgroup, kTilePointwise},
    {"spk_grain_layers", 8, kWorkgroup, kTilePointwise},
    {"spk_grain_layer_one", 8, kWorkgroup, kTilePointwise},
    {"spk_grain_simple", 5, kWorkgroup, kTilePointwise},
    {"spk_lognormal_field", 3, kWorkgroup, kTilePointwise},
    {"spk_rng_probe", 4, kWorkgroup, kTilePointwise},
    {"spk_mul", 4, kWorkgroup, kTilePointwise},
    {"spk_glare_add", 5, kWorkgroup, kTilePointwise},
    {"spk_reduce_max", 3, kWorkgroup, kTileGlobal},
    {"spk_boost", 4, kWorkgroup, kTilePointwise},
    {"spk_highlight_headroom", 4, kWorkgroup, kTilePointwise},
    {"spk_bw_correct", 4, kWorkgroup, kTilePointwise},
    {"spk_edr", 5, kWorkgroup, kTilePointwise},
    {"spk_cctf_decode", 3, kWorkgroup, kTilePointwise},
    {"spk_zoom_bilinear_mirror", 3, kWorkgroup, kTileCrossGrid},
    {"spk_geometry_resample_df", 4, kWorkgroup, kTileCrossGrid},
    {"spk_lut3d_trilinear", 6, kWorkgroup, kTilePointwise},
    {"spk_di_normalise", 5, kWorkgroup, kTilePointwise},
    {"spk_di_encode", 4, kWorkgroup, kTilePointwise},
    {"spk_scene_latitude", 4, kWorkgroup, kTilePointwise},
    {"spk_overscan_canvas", 4, kWorkgroup, kTileCrossGrid},
    {"spk_overscan_add_mask", 4, kWorkgroup, kTileCrossGrid},
    {"spk_overscan_film_present", 4, kWorkgroup, kTileCrossGrid},
    {"spk_overscan_light", 4, kWorkgroup, kTileCrossGrid},
    {"spk_view_pair", 6, kWorkgroup, kTilePointwise},
};

const KernelSpec* find_kernel(const char* name) {
    if (!name) return nullptr;
    for (const auto& spec : kKernels) if (std::strcmp(spec.name, name) == 0) return &spec;
    return nullptr;
}

struct ComputePipeline {
    VkDescriptorSetLayout descriptors = VK_NULL_HANDLE;
    VkPipelineLayout layout = VK_NULL_HANDLE;
    VkPipeline pipeline = VK_NULL_HANDLE;
};

class VulkanGpu final : public Gpu {
public:
    explicit VulkanGpu(std::string shader_dir) : shader_dir_(std::move(shader_dir)) {
        const char* timing = std::getenv("SPEKTRAFILM_TRANSFER_TIMINGS");
        transfer_timings_ = timing && *timing && std::strcmp(timing, "0") != 0;
    }

    ~VulkanGpu() override {
        if (device_) {
            vkDeviceWaitIdle(device_);
            destroy_buffer(&upload_staging_);
            destroy_buffer(&read_staging_);
            for (Buffer* b : buffers_) { destroy_buffer(b); delete b; }
            for (const auto& [name, p] : pipelines_) {
                (void)name;
                if (p.pipeline) vkDestroyPipeline(device_, p.pipeline, nullptr);
                if (p.layout) vkDestroyPipelineLayout(device_, p.layout, nullptr);
                if (p.descriptors) vkDestroyDescriptorSetLayout(device_, p.descriptors, nullptr);
            }
            if (command_pool_) vkDestroyCommandPool(device_, command_pool_, nullptr);
            vkDestroyDevice(device_, nullptr);
        }
        if (instance_) vkDestroyInstance(instance_, nullptr);
    }

    bool initialize(std::string& error) {
        // A diagnostic override can make chunk boundaries cheap to exercise,
        // but cannot turn staging back into an unbounded full-frame allocation.
        if (const char* cap = std::getenv("SPEKTRAFILM_VULKAN_STAGING_BYTES"); cap && *cap) {
            char* end = nullptr;
            const unsigned long long value = std::strtoull(cap, &end, 10);
            if (*cap < '0' || *cap > '9' || end == cap || *end || value < 4 ||
                value > kMaxStagingBytes || value % 4) {
                error = "SPEKTRAFILM_VULKAN_STAGING_BYTES must be a multiple of four between 4 and 67108864";
                return false;
            }
            staging_chunk_bytes_ = size_t(value);
        }
        // volkInitialize is idempotent; it only resolves the loader's entry.
        VkResult loader = volkInitialize();
        if (loader != VK_SUCCESS) {
            error = "no Vulkan loader found (libvulkan.so.1 / vulkan-1.dll); install a GPU driver "
                    "with Vulkan support, or Mesa's lavapipe for a CPU fallback";
            return false;
        }
#if defined(__APPLE__)
        // MoltenVK (macOS parity builds only, SPEKTRALAB_VULKAN_ON_APPLE):
        // it compiles MSL with fast math unless told otherwise, and fast math
        // is what RFC-014 trap 1 forbids -- the Metal engine refuses it too.
        // Set before the instance exists; a caller's explicit value wins.
        setenv("MVK_CONFIG_FAST_MATH_ENABLED", "0", 0);
#endif
        VkApplicationInfo app{};
        app.sType = VK_STRUCTURE_TYPE_APPLICATION_INFO;
        app.pApplicationName = "SpektraLab headless";
        app.apiVersion = VK_API_VERSION_1_0;
        VkInstanceCreateInfo create{};
        create.sType = VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO;
        create.pApplicationInfo = &app;
        // A portability driver (MoltenVK) is enumerated only when the instance
        // asks for it. Requested only when the loader offers the extension,
        // so Windows and Linux drivers see the same instance as before.
        std::vector<const char*> instance_extensions;
        {
            uint32_t n_ext = 0;
            if (vkEnumerateInstanceExtensionProperties(nullptr, &n_ext, nullptr) == VK_SUCCESS && n_ext) {
                std::vector<VkExtensionProperties> ext(n_ext);
                if (vkEnumerateInstanceExtensionProperties(nullptr, &n_ext, ext.data()) == VK_SUCCESS)
                    for (const auto& e : ext)
                        if (std::strcmp(e.extensionName, "VK_KHR_portability_enumeration") == 0) {
                            instance_extensions.push_back("VK_KHR_portability_enumeration");
                            create.flags |= 0x00000001;   // VK_INSTANCE_CREATE_ENUMERATE_PORTABILITY_BIT_KHR
                        }
            }
        }
        create.enabledExtensionCount = uint32_t(instance_extensions.size());
        create.ppEnabledExtensionNames = instance_extensions.empty() ? nullptr : instance_extensions.data();
        VkResult result = vkCreateInstance(&create, nullptr, &instance_);
        if (result != VK_SUCCESS) { error = vk_error("vkCreateInstance", result); return false; }
        // Instance-level loading only: every device function then goes through
        // the loader's trampolines, which dispatch on the handle. That keeps
        // two engines (two VkDevices) in one process correct, which
        // volkLoadDevice's process-global table would not.
        volkLoadInstance(instance_);

        uint32_t count = 0;
        result = vkEnumeratePhysicalDevices(instance_, &count, nullptr);
        if (result != VK_SUCCESS || count == 0) {
            error = result == VK_SUCCESS ? "no Vulkan physical device" :
                                           vk_error("vkEnumeratePhysicalDevices", result);
            return false;
        }
        std::vector<VkPhysicalDevice> devices(count);
        result = vkEnumeratePhysicalDevices(instance_, &count, devices.data());
        if (result != VK_SUCCESS) { error = vk_error("vkEnumeratePhysicalDevices", result); return false; }

        // SPEKTRAFILM_VULKAN_DEVICE=<index> pins one physical device (the
        // host's --device flag sets it); otherwise a discrete GPU wins.
        int forced = -1;
        if (const char* pick = std::getenv("SPEKTRAFILM_VULKAN_DEVICE"); pick && *pick) {
            char* end = nullptr;
            const long v = std::strtol(pick, &end, 10);
            if (end == pick || *end || v < 0 || v >= long(devices.size())) {
                error = std::string("SPEKTRAFILM_VULKAN_DEVICE=") + pick + " is not a device index (0.." +
                        std::to_string(devices.size() - 1) + ")";
                return false;
            }
            forced = int(v);
        }
        int best_score = -1;
        for (size_t index = 0; index < devices.size(); ++index) {
            if (forced >= 0 && int(index) != forced) continue;
            VkPhysicalDevice candidate = devices[index];
            uint32_t families_count = 0;
            vkGetPhysicalDeviceQueueFamilyProperties(candidate, &families_count, nullptr);
            std::vector<VkQueueFamilyProperties> families(families_count);
            vkGetPhysicalDeviceQueueFamilyProperties(candidate, &families_count, families.data());
            VkPhysicalDeviceProperties properties{};
            vkGetPhysicalDeviceProperties(candidate, &properties);
            for (uint32_t i = 0; i < families_count; ++i) {
                if (!(families[i].queueFlags & VK_QUEUE_COMPUTE_BIT) || !families[i].queueCount) continue;
                const int score = properties.deviceType == VK_PHYSICAL_DEVICE_TYPE_DISCRETE_GPU ? 2 : 1;
                if (score > best_score) {
                    best_score = score;
                    physical_ = candidate;
                    queue_family_ = i;
                    properties_ = properties;
                }
                break;
            }
        }
        if (!physical_) { error = "no Vulkan compute queue"; return false; }
        storage_range_limit_ = properties_.limits.maxStorageBufferRange;
        storage_offset_align_ = properties_.limits.minStorageBufferOffsetAlignment;
        // Diagnostic: pretend this device advertises a smaller binding range, so
        // the frame-size policy can be exercised on hardware that has a large
        // one (Adreno 825 says 2 GiB, where nothing ever hits the ceiling).
        // It can only lower the limit: a device must never be told it can do
        // more than it says, or the check stops guarding anything.
        if (const char* cap = std::getenv("SPEKTRAFILM_STORAGE_LIMIT")) {
            const unsigned long long v = std::strtoull(cap, nullptr, 10);
            if (v && v < storage_range_limit_) storage_range_limit_ = v;
        }
        if (properties_.limits.maxComputeWorkGroupInvocations < kWorkgroup ||
            properties_.limits.maxComputeWorkGroupSize[0] < kWorkgroup ||
            properties_.limits.maxPerStageDescriptorStorageBuffers < 8 ||
            properties_.limits.maxDescriptorSetStorageBuffers < 8) {
            error = "Vulkan device limits are below the current shader layout";
            return false;
        }
        vkGetPhysicalDeviceMemoryProperties(physical_, &memory_properties_);

        const float priority = 1.0f;
        VkDeviceQueueCreateInfo queue_create{};
        queue_create.sType = VK_STRUCTURE_TYPE_DEVICE_QUEUE_CREATE_INFO;
        queue_create.queueFamilyIndex = queue_family_;
        queue_create.queueCount = 1;
        queue_create.pQueuePriorities = &priority;
        VkDeviceCreateInfo device_create{};
        device_create.sType = VK_STRUCTURE_TYPE_DEVICE_CREATE_INFO;
        device_create.queueCreateInfoCount = 1;
        device_create.pQueueCreateInfos = &queue_create;
        // The Vulkan spec requires a device that exposes
        // VK_KHR_portability_subset (MoltenVK) to have it enabled.
        const char* portability_subset = "VK_KHR_portability_subset";
        {
            uint32_t n_ext = 0;
            if (vkEnumerateDeviceExtensionProperties(physical_, nullptr, &n_ext, nullptr) == VK_SUCCESS && n_ext) {
                std::vector<VkExtensionProperties> ext(n_ext);
                if (vkEnumerateDeviceExtensionProperties(physical_, nullptr, &n_ext, ext.data()) == VK_SUCCESS)
                    for (const auto& e : ext)
                        if (std::strcmp(e.extensionName, portability_subset) == 0) {
                            device_create.enabledExtensionCount = 1;
                            device_create.ppEnabledExtensionNames = &portability_subset;
                        }
            }
        }
        result = vkCreateDevice(physical_, &device_create, nullptr, &device_);
        if (result != VK_SUCCESS) { error = vk_error("vkCreateDevice", result); return false; }
        vkGetDeviceQueue(device_, queue_family_, 0, &queue_);

        VkCommandPoolCreateInfo pool_create{};
        pool_create.sType = VK_STRUCTURE_TYPE_COMMAND_POOL_CREATE_INFO;
        pool_create.queueFamilyIndex = queue_family_;
        pool_create.flags = VK_COMMAND_POOL_CREATE_RESET_COMMAND_BUFFER_BIT;
        result = vkCreateCommandPool(device_, &pool_create, nullptr, &command_pool_);
        if (result != VK_SUCCESS) { error = vk_error("vkCreateCommandPool", result); return false; }
        return true;
    }

    std::string device_name() const override { return properties_.deviceName; }
    uint64_t max_storage_buffer_range() const override { return storage_range_limit_; }

    std::string device_profile() const override {
        uint64_t device_local = 0, total = 0;
        for (uint32_t i = 0; i < memory_properties_.memoryHeapCount; ++i) {
            const VkMemoryHeap& heap = memory_properties_.memoryHeaps[i];
            total += heap.size;
            if (heap.flags & VK_MEMORY_HEAP_DEVICE_LOCAL_BIT) device_local += heap.size;
        }
        char buf[768];
        std::snprintf(buf, sizeof buf,
                      "{\"backend\":\"vulkan\",\"device\":\"%s\",\"api\":\"%u.%u.%u\","
                      "\"max_storage_buffer_range\":%llu,\"heap_device_local\":%llu,"
                      "\"heap_total\":%llu,\"max_workgroup_count\":%u,"
                      "\"max_workgroup_invocations\":%u}",
                      properties_.deviceName,
                      VK_VERSION_MAJOR(properties_.apiVersion),
                      VK_VERSION_MINOR(properties_.apiVersion),
                      VK_VERSION_PATCH(properties_.apiVersion),
                      (unsigned long long)storage_range_limit_,
                      (unsigned long long)device_local,
                      (unsigned long long)total,
                      properties_.limits.maxComputeWorkGroupCount[0],
                      properties_.limits.maxComputeWorkGroupInvocations);
        return buf;
    }

    bool check_math_mode(std::string& detail) override {
        if (!math_checked_) {
            math_checked_ = true;
            if (!probe_math_mode(math_detail_)) fused_fma_ = -1;
        }
        detail = math_detail_;
        return fused_fma_ >= 0;
    }

    bool probe_math_mode(std::string& detail) {
        // Normal, bounded inputs: binary64 represents every product exactly.
        // Keep the original lanes and add signs, exponent ranges and exact
        // products. This is a startup diagnostic, not proof for all inputs.
        constexpr size_t n = 256;
        float input[2 * n];
        for (size_t i = 0; i < n; ++i) {
            if (i < 64) {
                input[2 * i] = 0.1f + 0.37f * float(i);
                input[2 * i + 1] = input[2 * i] * 0.5f + 1.0f;
            } else {
                input[2 * i] = std::ldexp((i & 1 ? -1.0f : 1.0f) * (1.0f + float(i) / 1024.0f), int(i % 81) - 40);
                input[2 * i + 1] = std::ldexp((i & 2 ? -1.0f : 1.0f) * (1.0f + float(i * 13) / 4096.0f), int((i * 7) % 81) - 40);
            }
        }
        auto enabled = [](const char* name) {
            const char* value = std::getenv(name);
            return value && std::strcmp(value, "1") == 0;
        };
        const bool strict = enabled("SPEKTRAFILM_VULKAN_STRICT_FMA");
        const bool force_split = enabled("SPEKTRAFILM_VULKAN_FORCE_SPLIT") && !strict;
        std::string error, fallback_reason = "forced split for validation";
        if (!force_split) {
            BufferRef src = upload(input, sizeof input, error);
            BufferRef dst = alloc(n * sizeof(float), error);
            if (!src || !dst || !dispatch("spk_math_probe", {Arg::buf(src), Arg::buf(dst)}, n, error)) {
                detail = "Vulkan math probe failed: " + error;
                return false;
            }
            float got[n];
            if (!read(dst.get(), 0, got, sizeof got, error)) {
                detail = "Vulkan math probe readback failed: " + error;
                return false;
            }
            bool exact = true;
            for (size_t i = 0; i < n; ++i) {
                // Do not use host fmaf: legacy MinGW implementations can give
                // the wrong residual. No tolerance is applied to this gate.
                static_assert(std::numeric_limits<float>::digits == 24);
                static_assert(std::numeric_limits<double>::digits >= 48);
                const float a = input[2 * i], b = input[2 * i + 1];
                const float rounded = a * b;
                const float want = float(double(a) * double(b) - double(rounded));
                if (got[i] == want) continue;
                char values[112];
                std::snprintf(values, sizeof values, " (got %.9g, want %.9g)", double(got[i]), double(want));
                fallback_reason = "fma residual differs at index " + std::to_string(i) + values;
                exact = false;
                break;
            }
            if (exact) {
                fused_fma_ = 1;
                detail = "Vulkan probe passed (precise product + fused fma; full shader parity pending)";
                return true;
            }
            if (strict) {
                detail = fallback_reason + " (SPEKTRAFILM_VULKAN_STRICT_FMA=1)";
                return false;
            }
        }
        // GLSL.std.450 Fma need not give a single-rounded residual. Measure
        // the existing Dekker alternative on this device instead of relaxing
        // the acceptance tolerance or whitelisting a GPU vendor/type.
        BufferRef src = upload(input, sizeof input, error);
        BufferRef dst = alloc(2 * n * sizeof(float), error);
        if (!src || !dst || !dispatch("spk_split_probe", {Arg::buf(src), Arg::buf(dst)}, n, error)) {
            detail = fallback_reason + "; Vulkan split-product probe failed: " + error;
            return false;
        }
        float got[2 * n];
        if (!read(dst.get(), 0, got, sizeof got, error)) {
            detail = "Vulkan split-product probe readback failed: " + error;
            return false;
        }
        for (size_t i = 0; i < n; ++i) {
            const float a = input[2 * i], b = input[2 * i + 1];
            const float rounded = a * b;
            const float residual = float(double(a) * double(b) - double(rounded));
            // Check both words, not just their sum: consumers rely on a
            // rounded high word and its residual, not an arbitrary pair.
            if (got[2 * i] != rounded || got[2 * i + 1] != residual) {
                detail = fallback_reason + "; Vulkan split-product probe is not exact at index " + std::to_string(i);
                return false;
            }
        }
        fused_fma_ = 0;  // commit the choice only after validation succeeds
        detail = "Vulkan probe passed (exact Dekker split product; " + fallback_reason + "; full shader parity pending)";
        if (properties_.deviceType == VK_PHYSICAL_DEVICE_TYPE_CPU) probe_cpu_storage_range(detail);
        return true;
    }

    // lavapipe advertises maxStorageBufferRange = 128 MiB, which refuses any
    // frame above ~11 MP (a 3-channel float plane of 4284 x 2844 is 146 MB),
    // and the CPU device is the fallback for a machine with no GPU at all.
    // llvmpipe addresses an SSBO with 32-bit offsets, so on a CPU device only
    // the range is *measured* rather than trusted: a dispatch over a buffer
    // 16 MiB past the advertised limit must read and write distinct values on
    // both sides of it. Only then is the limit raised to 4 GiB - 4, and the
    // math_mode string says so. Any GPU keeps its advertised limit, and
    // SPEKTRAFILM_VULKAN_STRICT_LIMITS=1 keeps it here too.
    void probe_cpu_storage_range(std::string& detail) {
        if (const char* strict = std::getenv("SPEKTRAFILM_VULKAN_STRICT_LIMITS"); strict && *strict == '1') return;
        const VkDeviceSize advertised = properties_.limits.maxStorageBufferRange;
        if (advertised >= 0xFFFFFFF0ull) return;
        // spk_take_rgb over n RGBA pixels: it reads 16n bytes and writes 12n,
        // both past the advertised range, with one thread per pixel (n stays
        // under the 65535-workgroup dispatch limit).
        const size_t n = size_t(advertised / 12) + (size_t(1) << 20);
        if ((n + 255) / 256 > properties_.limits.maxComputeWorkGroupCount[0]) return;
        std::vector<float> input(n * 4);
        auto pattern = [](size_t i) { return float(uint32_t(i * 2654435761u) >> 8); };
        for (size_t i = 0; i < input.size(); ++i) input[i] = pattern(i);
        std::string error;
        bool ok = false;
        {
            BufferRef in = upload(input.data(), input.size() * 4, error);
            BufferRef out = alloc(n * 12, error);
            const uint32_t meta[2] = {uint32_t(n), 4u};
            if (in && out) {
                storage_range_limit_ = VkDeviceSize(n) * 16;   // this one dispatch only
                const bool ran = dispatch("spk_take_rgb", {Arg::buf(in), Arg::inline_bytes(meta, 2), Arg::buf(out)},
                                          n, error);
                storage_range_limit_ = advertised;
                std::vector<float> got(n * 3);
                if (ran && read(out.get(), 0, got.data(), n * 12, error)) {
                    ok = true;
                    for (size_t i = 0; ok && i < n; ++i)
                        for (size_t c = 0; c < 3; ++c)
                            if (got[3 * i + c] != pattern(4 * i + c)) { ok = false; break; }
                }
            }
        }
        // The probe's buffers would otherwise sit in the pool and be handed,
        // at their full size, to the next small allocation.
        trim_pool(0);
        if (!ok) return;
        storage_range_limit_ = 0xFFFFFFFCull;
        detail += "; storage buffers past the advertised " + std::to_string(advertised >> 20) +
                  " MiB maxStorageBufferRange verified by probe on this CPU device";
    }

    void begin_frame() override {
        std::lock_guard<std::mutex> lock(buffers_mutex_);
        frame_high_water_ = 0;
    }
    void end_frame() override {
        // How much device memory this frame actually held at its peak. The
        // process RSS cannot show it: device-local planes live in the graphics
        // heap, not in our address space.
        spk_vk_log("frame high-water %.1f MiB", double(frame_high_water_) / 1048576.0);
    }

    BufferRef alloc(size_t bytes, std::string& error) override { return allocate(bytes, false, error); }
    BufferRef alloc_host_visible(size_t bytes, std::string& error) override { return allocate(bytes, false, error, true); }
    BufferRef alloc_zeroed(size_t bytes, std::string& error) override {
        if (bytes % 4) { error = "Vulkan zero-fill size must be 4-byte aligned"; return {}; }
        BufferRef out = alloc(bytes, error);
        if (!out) return {};
        std::lock_guard<std::mutex> lock(dispatch_mutex_);
        const auto start = diagnostic_start();
        if (!submit_sync([&](VkCommandBuffer command) {
                device_barrier(command, VK_PIPELINE_STAGE_TRANSFER_BIT, VK_ACCESS_TRANSFER_WRITE_BIT);
                vkCmdFillBuffer(command, out.get()->handle, 0, VkDeviceSize(bytes), 0);
                transfer_written(command);
            }, "Vulkan zero fill", error)) return {};
        transfer_timing("fill", bytes, start);
        return out;
    }
    BufferRef upload(const void* data, size_t bytes, std::string& error) override {
        return upload_bytes(data, bytes, false, error);
    }
    BufferRef upload_f32(const double* data, size_t count, std::string& error) override {
        return upload_narrowed(data, count, false, error);
    }
    BufferRef upload_u32(const uint32_t* data, size_t count, std::string& error) override {
        if (count > std::numeric_limits<size_t>::max() / sizeof(uint32_t)) {
            error = "Vulkan upload count overflows byte size"; return {};
        }
        return upload(data, count * sizeof(uint32_t), error);
    }

    BufferRef alloc_persistent(size_t bytes, std::string& error) override {
        return allocate(bytes, true, error);
    }
    BufferRef upload_persistent(const void* data, size_t bytes, std::string& error) override {
        return upload_bytes(data, bytes, true, error);
    }
    BufferRef upload_persistent_f32(const double* data, size_t count, std::string& error) override {
        return upload_narrowed(data, count, true, error);
    }
    BufferRef upload_persistent_u32(const uint32_t* data, size_t count, std::string& error) override {
        if (count > std::numeric_limits<size_t>::max() / sizeof(uint32_t)) {
            error = "Vulkan upload count overflows byte size"; return {};
        }
        return upload_persistent(data, count * sizeof(uint32_t), error);
    }
    // File-backed host pages are a Metal-specific optimisation. This first
    // Vulkan path preserves ownership with ordinary persistent buffers.
    BufferRef alloc_file_backed(size_t bytes, std::string& error) override {
        return alloc_persistent(bytes, error);
    }
    BufferRef upload_file_backed(const void* data, size_t bytes, std::string& error) override {
        return upload_persistent(data, bytes, error);
    }
    BufferRef borrow(void*, size_t, std::string& error) override {
        error = "Vulkan device-buffer input is not implemented; use spk_open with host pixels";
        return {};
    }

    void retain(Buffer* b) override {
        std::lock_guard<std::mutex> lock(buffers_mutex_);
        if (b) ++b->refs;
    }
    void release(Buffer* b) override {
        if (!b) return;
        std::lock_guard<std::mutex> lock(buffers_mutex_);
        if (b->refs <= 0) { ++audit_.over_releases; return; }
        if (--b->refs == 0 && b->persistent) {
            buffers_.erase(std::remove(buffers_.begin(), buffers_.end(), b), buffers_.end());
            destroy_buffer(b);
            delete b;
        }
    }
    void* contents(Buffer* b) override { return b ? b->mapped : nullptr; }
    size_t size_bytes(Buffer* b) const override { return b ? b->bytes : 0; }

    bool copy(Buffer* dst, size_t dst_offset, Buffer* src, size_t src_offset,
              size_t bytes, std::string& error) override {
        if (!validate_copy(dst, dst_offset, src, src_offset, bytes, error)) return false;
        if (!bytes || (dst == src && dst_offset == src_offset)) return true;
        std::lock_guard<std::mutex> lock(dispatch_mutex_);
        const auto start = diagnostic_start();
        if (!submit_sync([&](VkCommandBuffer command) {
                device_barrier(command, VK_PIPELINE_STAGE_TRANSFER_BIT,
                               VK_ACCESS_TRANSFER_READ_BIT | VK_ACCESS_TRANSFER_WRITE_BIT);
                VkBufferCopy range{VkDeviceSize(src_offset), VkDeviceSize(dst_offset), VkDeviceSize(bytes)};
                vkCmdCopyBuffer(command, src->handle, dst->handle, 1, &range);
                transfer_written(command);
            }, "Vulkan device copy", error)) return false;
        transfer_timing("copy", bytes, start);
        return true;
    }

    bool read(Buffer* src, size_t src_offset, void* dst, size_t bytes,
              std::string& error) override {
        if (!validate_read(src, src_offset, dst, bytes, error)) return false;
        if (!bytes) return true;
        std::lock_guard<std::mutex> lock(dispatch_mutex_);
        const auto start = diagnostic_start();
        if (!ensure_staging(read_staging_, std::min(bytes, staging_chunk_bytes_), true, error)) return false;
        for (size_t offset = 0; offset < bytes;) {
            const size_t chunk = std::min(bytes - offset, staging_chunk_bytes_);
            if (!submit_sync([&](VkCommandBuffer command) {
                device_barrier(command, VK_PIPELINE_STAGE_TRANSFER_BIT,
                               VK_ACCESS_TRANSFER_READ_BIT | VK_ACCESS_TRANSFER_WRITE_BIT);
                VkBufferCopy range{VkDeviceSize(src_offset + offset), 0, VkDeviceSize(chunk)};
                vkCmdCopyBuffer(command, src->handle, read_staging_.handle, 1, &range);
                VkBufferMemoryBarrier barrier{};
                barrier.sType = VK_STRUCTURE_TYPE_BUFFER_MEMORY_BARRIER;
                barrier.srcAccessMask = VK_ACCESS_TRANSFER_WRITE_BIT;
                barrier.dstAccessMask = VK_ACCESS_HOST_READ_BIT;
                barrier.srcQueueFamilyIndex = VK_QUEUE_FAMILY_IGNORED;
                barrier.dstQueueFamilyIndex = VK_QUEUE_FAMILY_IGNORED;
                barrier.buffer = read_staging_.handle;
                barrier.offset = 0;
                barrier.size = VkDeviceSize(chunk);
                vkCmdPipelineBarrier(command, VK_PIPELINE_STAGE_TRANSFER_BIT,
                                     VK_PIPELINE_STAGE_HOST_BIT, 0, 0, nullptr, 1, &barrier, 0, nullptr);
            }, "Vulkan host readback", error) ||
                !mapped_range(read_staging_, chunk, false, error)) return false;
            std::memcpy(static_cast<unsigned char*>(dst) + offset, read_staging_.mapped, chunk);
            offset += chunk;
        }
        transfer_timing("read", bytes, start);
        return true;
    }

    // Auto-banding by inference was tried and removed: the pool hands a plane a
    // buffer larger than its logical size, so bytes / elements is not the
    // stride (spk_lut2d_cubic came back 12 and 4 where the shader reads 8 and
    // 12). Banding needs the stride the kernel actually uses, which only the
    // call site knows -- hence dispatch_banded and an explicit TilePlan.
    bool dispatch(const char* kernel, const std::vector<Arg>& args,
                  size_t n_threads, std::string& error) override {
        return dispatch_once(kernel, args, n_threads, error);
    }

    bool dispatch_at(const char* kernel, const std::vector<Arg>& args,
                     size_t n_threads, uint32_t origin, std::string& error) override {
        return dispatch_once(kernel, args, n_threads, error, origin);
    }

    bool dispatch_once(const char* kernel, const std::vector<Arg>& args,
                       size_t n_threads, std::string& error, uint32_t origin = 0,
                       uint32_t read_bias = 0) {
        if (n_threads == 0) return true;
        // Probe kernels must not recurse into the startup gate. A rejected
        // device stays rejected, including low-level callers that dispatch
        // without first calling check_math_mode themselves.
        if (kernel && std::strcmp(kernel, "spk_math_probe") != 0 &&
            std::strcmp(kernel, "spk_split_probe") != 0 && !check_math_mode(error)) return false;
        const KernelSpec* spec = find_kernel(kernel);
        if (!spec) { error = std::string("Vulkan kernel not ported: ") + (kernel ? kernel : "(null)"); return false; }
        if (args.size() != spec->bindings) {
            error = std::string(kernel) + ": wrong argument count";
            return false;
        }
        // One workgroup row while it fits (bit-identical to a plain 1D
        // dispatch); past maxComputeWorkGroupCount[0] -- 65535 on lavapipe and
        // Intel, the spec minimum, i.e. 16.7 M threads, less than a 24 MP
        // frame -- the groups fold into rows, and every kernel recovers the 1D
        // index with spk_global_index(). The surplus threads of the last row
        // fail the same bounds check the last partial workgroup always did.
        const size_t groups = (n_threads + spec->workgroup - 1) / spec->workgroup;
        size_t max_x = properties_.limits.maxComputeWorkGroupCount[0];
        if (const char* clamp = std::getenv("SPK_FOLD_X")) {  // diagnostic clamp
            const size_t v = size_t(std::atoi(clamp));
            if (v && v < max_x) max_x = v;
        }
        // **Chunks, not a 2D fold.** Folding the surplus groups into rows kept
        // the count legal but made this driver drop whole blocks above
        // 16,776,960 pixels -- the top few hundred rows of a 20 MP frame came
        // back holding whatever the pool last handed out. Each chunk is a plain
        // 1D dispatch and the shader adds its first element as a base.
        //
        // Two kernels cannot be chunked this way: a reduction combines across
        // the whole grid, and the probe kernel is written against the fold. They
        // keep the old path, and neither is ever dispatched over a whole frame.
        const bool chunk_safe = !kernel || (std::strcmp(kernel, "spk_reduce_max") != 0 &&
                                            std::strcmp(kernel, "spk_split_probe") != 0);
        size_t chunks = 1, groups_x = groups, groups_y = 1;
        if (chunk_safe) {
            chunks = (groups + max_x - 1) / max_x;
        } else {
            groups_x = std::min(groups, max_x);
            groups_y = (groups + groups_x - 1) / groups_x;
            if (groups_y > properties_.limits.maxComputeWorkGroupCount[1]) {
                error = "Vulkan dispatch exceeds maxComputeWorkGroupCount";
                return false;
            }
        }
        // Inline uploads submit transfers too. Resolve them before taking the
        // non-recursive queue/command-pool lock; their BufferRefs stay live
        // through completion of the dispatch below.
        std::vector<BufferRef> inline_buffers;
        std::vector<VkDescriptorBufferInfo> infos(args.size());
        for (size_t i = 0; i < args.size(); ++i) {
            Buffer* b = args[i].buffer;
            if (!b && args[i].bytes && args[i].size) {
                inline_buffers.push_back(upload(args[i].bytes, args[i].size, error));
                if (!inline_buffers.back()) return false;
                b = inline_buffers.back().get();
            }
            if (!b) { error = std::string(kernel) + ": empty argument " + std::to_string(i); return false; }
            // A window is what the descriptor actually names, so it is what the
            // limit applies to; the buffer behind it may be far larger.
            const uint64_t bind_offset = args[i].offset;
            const uint64_t bind_range = args[i].range ? args[i].range : uint64_t(b->bytes);
            if (bind_offset % 4 != 0 || bind_range == 0 ||
                bind_offset + bind_range > uint64_t(b->bytes)) {
                char detail[256];
                std::snprintf(detail, sizeof detail,
                              ": window argument %zu [%llu, %llu) is outside its %llu-byte buffer",
                              i, (unsigned long long)bind_offset,
                              (unsigned long long)(bind_offset + bind_range),
                              (unsigned long long)b->bytes);
                error = std::string(kernel) + detail;
                return false;
            }
            if (bind_range > storage_range_limit_) {
                // Say both numbers: the caller chooses the frame size, and a
                // bare "exceeds the limit" leaves them guessing whether the
                // device, the format or the pipeline is at fault.
                char detail[256];
                std::snprintf(detail, sizeof detail,
                              ": buffer argument %zu needs %.1f MiB, this device allows %.1f MiB"
                              " maxStorageBufferRange (largest frame at 12 B/px: %.1f MP)",
                              i, double(bind_range) / 1048576.0,
                              double(storage_range_limit_) / 1048576.0,
                              double(storage_range_limit_) / 12.0 / 1e6);
                error = std::string(kernel) + detail;
                return false;
            }
            infos[i] = {b->handle, VkDeviceSize(bind_offset), VkDeviceSize(bind_range)};
        }

        std::lock_guard<std::mutex> lock(dispatch_mutex_);
        ComputePipeline* pipeline = get_pipeline(*spec, error);
        if (!pipeline) return false;

        VkDescriptorPoolSize pool_size{VK_DESCRIPTOR_TYPE_STORAGE_BUFFER, spec->bindings};
        VkDescriptorPoolCreateInfo pool_create{};
        pool_create.sType = VK_STRUCTURE_TYPE_DESCRIPTOR_POOL_CREATE_INFO;
        pool_create.maxSets = 1;
        pool_create.poolSizeCount = 1;
        pool_create.pPoolSizes = &pool_size;
        VkDescriptorPool descriptor_pool = VK_NULL_HANDLE;
        VkResult result = vkCreateDescriptorPool(device_, &pool_create, nullptr, &descriptor_pool);
        if (result != VK_SUCCESS) { error = vk_error("vkCreateDescriptorPool", result); return false; }
        VkDescriptorSetAllocateInfo set_alloc{};
        set_alloc.sType = VK_STRUCTURE_TYPE_DESCRIPTOR_SET_ALLOCATE_INFO;
        set_alloc.descriptorPool = descriptor_pool;
        set_alloc.descriptorSetCount = 1;
        set_alloc.pSetLayouts = &pipeline->descriptors;
        VkDescriptorSet set = VK_NULL_HANDLE;
        result = vkAllocateDescriptorSets(device_, &set_alloc, &set);
        if (result != VK_SUCCESS) {
            error = vk_error("vkAllocateDescriptorSets", result);
            vkDestroyDescriptorPool(device_, descriptor_pool, nullptr);
            return false;
        }
        std::vector<VkWriteDescriptorSet> writes(args.size());
        for (uint32_t i = 0; i < args.size(); ++i) {
            writes[i] = {};
            writes[i].sType = VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET;
            writes[i].dstSet = set;
            writes[i].dstBinding = i;
            writes[i].descriptorCount = 1;
            writes[i].descriptorType = VK_DESCRIPTOR_TYPE_STORAGE_BUFFER;
            writes[i].pBufferInfo = &infos[i];
        }
        vkUpdateDescriptorSets(device_, uint32_t(writes.size()), writes.data(), 0, nullptr);

        const std::string op_label = std::string("Vulkan compute dispatch ") +
                                     (kernel ? kernel : "?");
        if (chunks > 1)
            spk_vk_log("dispatch-split %s threads=%zu groups=%zu chunks=%zu max_x=%zu",
                       kernel ? kernel : "?", n_threads, groups, chunks, max_x);
        // **One submit per chunk**, not one submit holding every chunk. This
        // driver applies a command buffer's push constants as submit-time state:
        // with the chunks recorded back to back, every dispatch ran with the
        // *last* chunk's base. Above 16,777,216 elements -- the first count that
        // needs a second chunk of more than one workgroup -- that silently
        // replaced the head of the frame with the tail's values.
        bool submitted = true;
        auto record = [&](VkCommandBuffer command, uint32_t first_groups, uint32_t first_element) {
            device_barrier(command, VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT,
                           VK_ACCESS_SHADER_READ_BIT | VK_ACCESS_SHADER_WRITE_BIT);
            vkCmdBindPipeline(command, VK_PIPELINE_BIND_POINT_COMPUTE, pipeline->pipeline);
            vkCmdBindDescriptorSets(command, VK_PIPELINE_BIND_POINT_COMPUTE, pipeline->layout,
                                    0, 1, &set, 0, nullptr);
            const uint32_t words[3] = {first_element, origin, read_bias};
            vkCmdPushConstants(command, pipeline->layout, VK_SHADER_STAGE_COMPUTE_BIT,
                               0, sizeof words, words);
            if (!chunk_safe) vkCmdDispatch(command, uint32_t(groups_x), uint32_t(groups_y), 1);
            else vkCmdDispatch(command, first_groups, 1, 1);
        };
        if (!chunk_safe) {
            submitted = submit_sync([&](VkCommandBuffer command) { record(command, 0u, 0u); },
                                    op_label.c_str(), error);
        } else {
            for (size_t chunk = 0; chunk < chunks && submitted; ++chunk) {
                const size_t first = chunk * max_x;
                const uint32_t this_groups = uint32_t(std::min(groups - first, max_x));
                const uint32_t base = uint32_t(first * spec->workgroup);
                submitted = submit_sync([&](VkCommandBuffer command) { record(command, this_groups, base); },
                                        op_label.c_str(), error);
            }
        }
        vkDestroyDescriptorPool(device_, descriptor_pool, nullptr);
        return submitted;
    }

    bool dispatch_banded(const char* kernel, const std::vector<Arg>& args, size_t n_threads,
                         const TilePlan& plan, std::string& error) override {
        if (plan.band_rows == 0 || plan.rows <= plan.band_rows)
            return dispatch_once(kernel, args, n_threads, error);
        if (!plan.rows || !plan.columns || size_t(plan.rows) * plan.columns != n_threads) {
            error = std::string(kernel ? kernel : "dispatch") + ": tile plan does not cover the dispatch";
            return false;
        }
        if (plan.stride.size() != args.size()) {
            error = std::string(kernel ? kernel : "dispatch") + ": tile plan needs one stride per argument";
            return false;
        }
        // Every windowed argument moves in steps of `columns * stride` bytes per
        // row. A band may only start where all of those land on the device's
        // offset alignment, so the quantum is the LCM of each argument's own
        // period. On a 5208-wide frame with a 12 B/px plane and a 256 B
        // alignment that is 8 rows: small enough that no extra texturing work
        // appears, large enough that every band start is legal.
        uint64_t quantum = 1;
        for (size_t i = 0; i < args.size(); ++i) {
            const uint32_t stride = plan.stride[i];
            if (!stride) continue;
            const uint64_t step = uint64_t(plan.columns) * stride;
            const uint64_t align = storage_offset_align_ ? uint64_t(storage_offset_align_) : 1;
            quantum = std::lcm(quantum, align / std::gcd(step, align));
            if (quantum > plan.rows) {
                error = std::string(kernel ? kernel : "dispatch") +
                        ": no legal band boundary at this stride and alignment";
                return false;
            }
        }
        uint64_t rows_per_band = plan.band_rows;
        if (rows_per_band < quantum) rows_per_band = quantum;
        rows_per_band = (rows_per_band + quantum - 1) / quantum * quantum;

        // **One band is one dispatch, and a dispatch past 2^24 elements is not
        // exact on this driver even when it is chunked** (`pipeline/tiling.hpp`
        // documents the wall and `dispatch_tiled` forces banding because of it).
        // The alignment quantum rounds the band size *up*, and at the sizes this
        // is reached for that lands just past the wall -- 3569 rows of a
        // 4700-wide plane round up to 3572, 16,779,000 elements against a
        // 16,777,216 wall -- which put every automatically banded dispatch in
        // exactly the regime the banding exists to avoid. The start of a band is
        // what alignment constrains, so the size comes down to a multiple of the
        // quantum instead.
        constexpr uint64_t kElementWall = 1ull << 24;
        const uint64_t wall_rows =
            std::max<uint64_t>(1, kElementWall / std::max<uint64_t>(1, plan.columns));
        if (rows_per_band > wall_rows) {
            rows_per_band = (wall_rows / quantum) * quantum;
            if (rows_per_band == 0) {
                error = std::string(kernel ? kernel : "dispatch") +
                        ": no band size is both offset-aligned and under the 2^24 dispatch wall";
                return false;
            }
        }

        spk_vk_log("dispatch-banded %s rows=%u columns=%u band_rows=%llu quantum=%llu",
                   kernel ? kernel : "?", plan.rows, plan.columns,
                   (unsigned long long)rows_per_band, (unsigned long long)quantum);
        uint32_t widest_halo = 0;
        for (size_t i = 0; i < plan.halo.size() && i < args.size(); ++i)
            if (plan.stride[i]) widest_halo = std::max(widest_halo, plan.halo[i]);

        for (uint64_t y0 = 0; y0 < plan.rows; y0 += rows_per_band) {
            const uint32_t rows_here = uint32_t(std::min<uint64_t>(rows_per_band, plan.rows - y0));
            std::vector<Arg> band(args);
            for (size_t i = 0; i < args.size(); ++i) {
                const uint32_t stride = plan.stride[i];
                if (!stride) continue;
                if (!args[i].buffer) {
                    error = std::string(kernel ? kernel : "dispatch") + ": banded argument " +
                            std::to_string(i) + " must be a buffer, not inline bytes";
                    return false;
                }
                const uint32_t halo = plan.halo.size() > i ? plan.halo[i] : 0u;
                const uint64_t w0 = halo ? (y0 > halo ? y0 - halo : 0u) : y0;
                const uint64_t w1 = halo ? std::min<uint64_t>(plan.rows, y0 + rows_here + halo)
                                         : y0 + rows_here;
                band[i].offset = w0 * plan.columns * stride;
                band[i].range = (w1 - w0) * plan.columns * stride;
            }
            const uint64_t window_start = widest_halo ? (y0 > widest_halo ? y0 - widest_halo : 0u) : y0;
            const uint32_t read_bias = uint32_t((y0 - window_start) * plan.columns);
            if (!dispatch_once(kernel, band, size_t(rows_here) * plan.columns, error,
                               uint32_t(y0 * plan.columns), read_bias)) return false;
        }
        return true;
    }

    bool flush(std::string&) override { return true; }  // dispatch is synchronous for this milestone
    void* texture(Buffer* buffer, uint32_t width, uint32_t height,
                  uint32_t row_stride_px, std::string& error) override {
        if (!buffer || width == 0 || height == 0 || row_stride_px < width ||
            size_t(row_stride_px) * height * 4u * sizeof(uint16_t) != buffer->bytes) {
            error = "invalid Vulkan result buffer";
            return nullptr;
        }
        // A headless result is a separate CPU-owned RGBA16 copy. It remains
        // valid after the engine and VkDevice are destroyed, just as a Metal
        // texture keeps its own result alive after the render's buffers go.
        // If the export buffer lives in host-visible memory the shader already
        // wrote the pixels where the caller reads them: retain the buffer and
        // hand back its mapping. That is the difference between one 490 MB copy
        // and two at 64 MP, and it removes the readback pass as well.
        if (buffer->mapped) {
            if (!mapped_range(*buffer, buffer->bytes, false, error)) return nullptr;
            {
                std::lock_guard<std::mutex> lock(retained_mutex_);
                retained_[untag(buffer->mapped)] = BufferRef(this, buffer);
            }
            spk_vk_log("result: mapped %.1f MiB, no readback", double(buffer->bytes) / 1048576.0);
            return buffer->mapped;
        }
        spk_vk_log("result: malloc %.1f MiB", double(buffer->bytes) / 1048576.0);
        void* pixels = std::malloc(buffer->bytes);
        spk_vk_log("result: malloc %s", pixels ? "ok" : "FAILED");
        if (!pixels) { error = "cannot allocate Vulkan result pixels"; return nullptr; }
        spk_vk_log("result: readback start");
        if (!read(buffer, 0, pixels, buffer->bytes, error)) {
            std::free(pixels);
            return nullptr;
        }
        spk_vk_log("result: readback done");
        return pixels;
    }
    void release_texture(void* pixels) override {
        {
            std::lock_guard<std::mutex> lock(retained_mutex_);
            auto it = retained_.find(untag(pixels));
            if (it != retained_.end()) { retained_.erase(it); return; }   // mapped: drop the hold
        }
        std::free(pixels);
    }
    uint32_t texture_row_alignment_px() const override { return 1; }
    uint32_t max_texture_dimension_2d() const override {
        return properties_.limits.maxImageDimension2D;
    }

    PoolStats pool_stats() const override {
        std::lock_guard<std::mutex> lock(buffers_mutex_);
        PoolStats out;
        out.audit = audit_;
        out.frame_high_water_bytes = frame_high_water_;
        for (const Buffer* b : buffers_) {
            if (b->persistent) {
                out.persistent_bytes += b->bytes;
                ++out.persistent_buffers;
            } else {
                out.total_bytes += b->bytes;
                ++out.buffers;
                if (b->refs) { out.live_bytes += b->bytes; ++out.live_buffers; }
                else { out.free_bytes += b->bytes; ++out.free_buffers; }
            }
        }
        return out;
    }
    size_t trim_pool(size_t keep_bytes) override {
        // Match transfer/dispatch lock order. Every queue submission is
        // synchronous, so owning this lock also makes staging safe to destroy.
        std::lock_guard<std::mutex> dispatch_lock(dispatch_mutex_);
        std::lock_guard<std::mutex> lock(buffers_mutex_);
        size_t total = 0, freed = 0;
        for (const Buffer* b : buffers_) if (!b->persistent) total += b->bytes;
        std::vector<Buffer*> free;
        for (Buffer* b : buffers_) if (!b->persistent && b->refs == 0) free.push_back(b);
        std::sort(free.begin(), free.end(), [](Buffer* a, Buffer* b) { return a->bytes > b->bytes; });
        for (Buffer* b : free) {
            if (total <= keep_bytes) break;
            total -= b->bytes;
            freed += b->bytes;
            buffers_.erase(std::remove(buffers_.begin(), buffers_.end(), b), buffers_.end());
            destroy_buffer(b);
            delete b;
        }
        if (keep_bytes == 0) {
            const VkDeviceSize staging_freed = upload_staging_.allocation_bytes + read_staging_.allocation_bytes;
            destroy_buffer(&upload_staging_);
            destroy_buffer(&read_staging_);
            if (transfer_timings_ && staging_freed)
                spk_vk_log( "{\"vulkan_staging_trim\":true,\"freed_bytes\":%llu,"
                    "\"upload_staging_bytes\":0,\"read_staging_bytes\":0}\n",
                    static_cast<unsigned long long>(staging_freed));
        }
        return freed;
    }
    bool take_critical_pressure() override { return false; }

private:
    using Clock = std::chrono::steady_clock;
    static constexpr size_t kMaxStagingBytes = size_t(64) * 1024 * 1024;

    Clock::time_point diagnostic_start() const {
        return transfer_timings_ ? Clock::now() : Clock::time_point{};
    }

    void transfer_timing(const char* operation, size_t bytes, Clock::time_point start) const {
        if (!transfer_timings_) return;
        const double ms = std::chrono::duration<double, std::milli>(Clock::now() - start).count();
        // Staging is owned by this backend, outside the existing compute-pool
        // ledger. Record its actual allocations separately rather than making
        // that public ledger silently double-count host and device storage.
        spk_vk_log(
            "{\"vulkan_transfer\":\"%s\",\"bytes\":%zu,\"elapsed_ms\":%.6f,"
            "\"upload_staging_bytes\":%llu,\"read_staging_bytes\":%llu}\n",
            operation, bytes, ms,
            static_cast<unsigned long long>(upload_staging_.allocation_bytes),
            static_cast<unsigned long long>(read_staging_.allocation_bytes));
    }

    // Caller holds dispatch_mutex_: one queue and command pool, and synchronous
    // completion before any staging allocation or pooled buffer can be reused.
    template <typename Record>
    bool submit_sync(Record&& record, const char* operation, std::string& error) {
        const auto submit_start = Clock::now();
        VkCommandBufferAllocateInfo allocate_info{};
        allocate_info.sType = VK_STRUCTURE_TYPE_COMMAND_BUFFER_ALLOCATE_INFO;
        allocate_info.commandPool = command_pool_;
        allocate_info.level = VK_COMMAND_BUFFER_LEVEL_PRIMARY;
        allocate_info.commandBufferCount = 1;
        VkCommandBuffer command = VK_NULL_HANDLE;
        VkResult result = vkAllocateCommandBuffers(device_, &allocate_info, &command);
        if (result == VK_SUCCESS) {
            VkCommandBufferBeginInfo begin{};
            begin.sType = VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO;
            begin.flags = VK_COMMAND_BUFFER_USAGE_ONE_TIME_SUBMIT_BIT;
            result = vkBeginCommandBuffer(command, &begin);
            if (result == VK_SUCCESS) {
                record(command);
                result = vkEndCommandBuffer(command);
            }
            if (result == VK_SUCCESS) {
                VkSubmitInfo submit{};
                submit.sType = VK_STRUCTURE_TYPE_SUBMIT_INFO;
                submit.commandBufferCount = 1;
                submit.pCommandBuffers = &command;
                result = vkQueueSubmit(queue_, 1, &submit, VK_NULL_HANDLE);
                if (result == VK_SUCCESS) result = vkQueueWaitIdle(queue_);
            }
            vkFreeCommandBuffers(device_, command_pool_, 1, &command);
        }
        spk_vk_log("submit %s %.2f ms  high=%.0f MiB", operation,
                   std::chrono::duration<double, std::milli>(Clock::now() - submit_start).count(),
                   double(frame_high_water_) / 1048576.0);
        if (result != VK_SUCCESS) { error = vk_error(operation, result); return false; }
        return true;
    }

    static void device_barrier(VkCommandBuffer command, VkPipelineStageFlags destination_stage,
                               VkAccessFlags destination_access) {
        VkMemoryBarrier barrier{};
        barrier.sType = VK_STRUCTURE_TYPE_MEMORY_BARRIER;
        barrier.srcAccessMask = VK_ACCESS_MEMORY_READ_BIT | VK_ACCESS_MEMORY_WRITE_BIT;
        barrier.dstAccessMask = destination_access;
        vkCmdPipelineBarrier(command, VK_PIPELINE_STAGE_ALL_COMMANDS_BIT, destination_stage,
                             0, 1, &barrier, 0, nullptr, 0, nullptr);
    }

    static void transfer_written(VkCommandBuffer command) {
        VkMemoryBarrier barrier{};
        barrier.sType = VK_STRUCTURE_TYPE_MEMORY_BARRIER;
        barrier.srcAccessMask = VK_ACCESS_TRANSFER_WRITE_BIT;
        barrier.dstAccessMask = VK_ACCESS_MEMORY_READ_BIT | VK_ACCESS_MEMORY_WRITE_BIT;
        vkCmdPipelineBarrier(command, VK_PIPELINE_STAGE_TRANSFER_BIT,
                             VK_PIPELINE_STAGE_ALL_COMMANDS_BIT, 0, 1, &barrier, 0, nullptr, 0, nullptr);
    }

    bool ensure_staging(Buffer& staging, size_t bytes, bool readback, std::string& error) {
        if (staging.handle && staging.bytes >= bytes) return true;
        // The preceding synchronous transfer is complete. Free the previous
        // block before growing, so growth does not temporarily double staging.
        destroy_buffer(&staging);
        Buffer replacement;
        replacement.bytes = bytes;
        if (!create_buffer(replacement, error, true, readback)) return false;
        staging = replacement;
        return true;
    }

    bool mapped_range(const Buffer& staging, size_t bytes, bool flush, std::string& error) {
        if (staging.memory_flags & VK_MEMORY_PROPERTY_HOST_COHERENT_BIT) return true;
        // The entire allocation is mapped at offset zero. Extend the range to
        // nonCoherentAtomSize, or to the allocation end (the allowed exception
        // to the size multiple). This also covers allocations shorter than one
        // atom without flushing or invalidating unmapped memory.
        const VkDeviceSize atom = properties_.limits.nonCoherentAtomSize;
        VkDeviceSize size = VkDeviceSize(bytes);
        const VkDeviceSize remainder = size % atom;
        if (remainder) size += std::min(atom - remainder, staging.allocation_bytes - size);
        VkMappedMemoryRange range{};
        range.sType = VK_STRUCTURE_TYPE_MAPPED_MEMORY_RANGE;
        range.memory = staging.memory;
        range.offset = 0;
        range.size = size;
        const VkResult result = flush ? vkFlushMappedMemoryRanges(device_, 1, &range)
                                      : vkInvalidateMappedMemoryRanges(device_, 1, &range);
        if (result != VK_SUCCESS) {
            error = vk_error(flush ? "vkFlushMappedMemoryRanges" : "vkInvalidateMappedMemoryRanges", result);
            return false;
        }
        return true;
    }

    BufferRef upload_bytes(const void* data, size_t bytes, bool persistent, std::string& error) {
        if (!data) { error = "Vulkan upload data is null"; return {}; }
        return upload_data(data, nullptr, bytes, persistent, error);
    }

    BufferRef upload_narrowed(const double* data, size_t count, bool persistent, std::string& error) {
        if (!data) { error = "Vulkan f32 upload data is null"; return {}; }
        if (count > std::numeric_limits<size_t>::max() / sizeof(float)) {
            error = "Vulkan upload count overflows byte size"; return {};
        }
        return upload_data(nullptr, data, count * sizeof(float), persistent, error);
    }

    BufferRef upload_data(const void* raw, const double* narrow, size_t bytes,
                          bool persistent, std::string& error) {
        if (bytes % 4) { error = "Vulkan upload size must be 4-byte aligned"; return {}; }
        const auto start = diagnostic_start();
        BufferRef out = allocate(bytes, persistent, error);
        if (!out) return {};
        std::lock_guard<std::mutex> lock(dispatch_mutex_);
        if (!ensure_staging(upload_staging_, std::min(bytes, staging_chunk_bytes_), false, error)) return {};
        for (size_t offset = 0; offset < bytes;) {
            const size_t chunk = std::min(bytes - offset, staging_chunk_bytes_);
            if (narrow) {
                float* dst = static_cast<float*>(upload_staging_.mapped);
                for (size_t i = 0; i < chunk / sizeof(float); ++i)
                    dst[i] = float(narrow[offset / sizeof(float) + i]);
            } else {
                std::memcpy(upload_staging_.mapped, static_cast<const unsigned char*>(raw) + offset, chunk);
            }
            if (!mapped_range(upload_staging_, chunk, true, error)) return {};
            if (!submit_sync([&](VkCommandBuffer command) {
                device_barrier(command, VK_PIPELINE_STAGE_TRANSFER_BIT, VK_ACCESS_TRANSFER_WRITE_BIT);
                VkBufferMemoryBarrier host{};
                host.sType = VK_STRUCTURE_TYPE_BUFFER_MEMORY_BARRIER;
                host.srcAccessMask = VK_ACCESS_HOST_WRITE_BIT;
                host.dstAccessMask = VK_ACCESS_TRANSFER_READ_BIT;
                host.srcQueueFamilyIndex = VK_QUEUE_FAMILY_IGNORED;
                host.dstQueueFamilyIndex = VK_QUEUE_FAMILY_IGNORED;
                host.buffer = upload_staging_.handle;
                host.offset = 0;
                host.size = VkDeviceSize(chunk);
                vkCmdPipelineBarrier(command, VK_PIPELINE_STAGE_HOST_BIT,
                                     VK_PIPELINE_STAGE_TRANSFER_BIT, 0, 0, nullptr, 1, &host, 0, nullptr);
                VkBufferCopy range{0, VkDeviceSize(offset), VkDeviceSize(chunk)};
                vkCmdCopyBuffer(command, upload_staging_.handle, out.get()->handle, 1, &range);
                transfer_written(command);
            }, "Vulkan upload", error)) return {};
            offset += chunk;
        }
        transfer_timing("upload", bytes, start);
        return out;
    }

    BufferRef allocate(size_t bytes, bool persistent, std::string& error, bool host_storage = false) {
        if (bytes == 0 || bytes > std::numeric_limits<VkDeviceSize>::max()) {
            error = "invalid Vulkan buffer size";
            return {};
        }
        std::lock_guard<std::mutex> lock(buffers_mutex_);
        if (!persistent && !host_storage) {   // a pooled device-local block cannot serve a mapped request
            Buffer* best = nullptr;
            for (Buffer* b : buffers_)
                if (!b->persistent && b->refs == 0 && b->bytes >= bytes &&
                    (!best || b->bytes < best->bytes)) best = b;
            if (best) {
                best->refs = 1;
                ++audit_.reuses;
                audit_.reuse_bytes_requested += bytes;
                audit_.reuse_bytes_taken += best->bytes;
                if (best->bytes > audit_.reuse_max_taken) {
                    audit_.reuse_max_taken = best->bytes;
                    audit_.reuse_max_taken_for_request = bytes;
                }
                update_high_water();
                return BufferRef(this, best);
            }
        }
        auto b = std::make_unique<Buffer>();
        b->bytes = bytes;
        b->persistent = persistent;
        if (!create_buffer(*b, error, false, false, host_storage)) return {};
        Buffer* raw = b.release();
        buffers_.push_back(raw);
        if (persistent) ++audit_.persistent_allocations;
        else ++audit_.allocations;
        update_high_water();
        return BufferRef(this, raw);
    }

    void update_high_water() {
        size_t live = 0;
        for (const Buffer* b : buffers_) if (!b->persistent && b->refs) live += b->bytes;
        frame_high_water_ = std::max(frame_high_water_, live);
    }

    // host_storage: storage buffer the compute shader writes and the host reads in
// place, no readback copy. Not a staging buffer -- it keeps the storage usage
// bit and only changes which memory type it lands in.
    bool create_buffer(Buffer& b, std::string& error, bool staging = false, bool readback = false,
                       bool host_storage = false) {
        VkBufferCreateInfo create{};
        create.sType = VK_STRUCTURE_TYPE_BUFFER_CREATE_INFO;
        create.size = VkDeviceSize(b.bytes);
        create.usage = staging ? (readback ? VK_BUFFER_USAGE_TRANSFER_DST_BIT : VK_BUFFER_USAGE_TRANSFER_SRC_BIT)
                               : (VK_BUFFER_USAGE_STORAGE_BUFFER_BIT | VK_BUFFER_USAGE_TRANSFER_SRC_BIT |
                                  VK_BUFFER_USAGE_TRANSFER_DST_BIT);
        create.sharingMode = VK_SHARING_MODE_EXCLUSIVE;
        VkResult result = vkCreateBuffer(device_, &create, nullptr, &b.handle);
        if (result != VK_SUCCESS) { error = vk_error("vkCreateBuffer", result); return false; }
        VkMemoryRequirements requirements{};
        vkGetBufferMemoryRequirements(device_, b.handle, &requirements);
        uint32_t memory_index = UINT32_MAX;
        int best_score = -1;
        for (uint32_t i = 0; i < memory_properties_.memoryTypeCount; ++i) {
            const auto flags = memory_properties_.memoryTypes[i].propertyFlags;
            const auto required = (staging || host_storage) ? VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT
                                                           : VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT;
            if (!(requirements.memoryTypeBits & (1u << i)) || !(flags & required)) continue;
            // Compute planes stay on the device. Staging is chosen separately:
            // CPU readback needs cached host memory, not a CPU mapping of VRAM.
            int score = 0;
            if (host_storage) {
                // Unified memory is what makes this cheap: the same pages the
                // shader writes are the ones the caller then reads.
                if (flags & VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT) score += 8;
                if (flags & VK_MEMORY_PROPERTY_HOST_COHERENT_BIT) score += 4;
            } else if (staging) {
                if (readback && (flags & VK_MEMORY_PROPERTY_HOST_CACHED_BIT)) score += 8;
                if (flags & VK_MEMORY_PROPERTY_HOST_COHERENT_BIT) score += 4;
                if (!(flags & VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT)) score += 2;
            } else if (!(flags & VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT)) {
                score += 1;
            }
            if (score > best_score) {
                memory_index = i;
                best_score = score;
            }
        }
        if (memory_index == UINT32_MAX) {
            error = staging ? "no host-visible Vulkan staging memory type" : "no device-local Vulkan compute memory type";
            destroy_buffer(&b);
            return false;
        }
        VkMemoryAllocateInfo allocate_info{};
        allocate_info.sType = VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO;
        allocate_info.allocationSize = requirements.size;
        allocate_info.memoryTypeIndex = memory_index;
        b.memory_type = memory_index;
        b.memory_flags = memory_properties_.memoryTypes[memory_index].propertyFlags;
        b.allocation_bytes = requirements.size;
        result = vkAllocateMemory(device_, &allocate_info, nullptr, &b.memory);
        if (result == VK_SUCCESS) result = vkBindBufferMemory(device_, b.handle, b.memory, 0);
        if (result == VK_SUCCESS && (staging || host_storage))
            result = vkMapMemory(device_, b.memory, 0, VK_WHOLE_SIZE, 0, &b.mapped);
        if (result != VK_SUCCESS) {
            error = vk_error("Vulkan buffer memory", result);
            destroy_buffer(&b);
            return false;
        }
        if (transfer_timings_) {
            spk_vk_log(
                "{\"vulkan_allocation\":\"%s\",\"bytes\":%zu,\"allocation_bytes\":%llu,"
                "\"memory_type\":%u,\"memory_flags\":%u,\"heap\":%u}\n",
                host_storage ? "host_storage" : (staging ? (readback ? "read_staging" : "upload_staging") : "compute"),
                b.bytes, static_cast<unsigned long long>(b.allocation_bytes), b.memory_type,
                uint32_t(b.memory_flags), memory_properties_.memoryTypes[memory_index].heapIndex);
        }
        return true;
    }

    void destroy_buffer(Buffer* b) {
        if (b->mapped) vkUnmapMemory(device_, b->memory);
        if (b->handle) vkDestroyBuffer(device_, b->handle, nullptr);
        if (b->memory) vkFreeMemory(device_, b->memory, nullptr);
        b->mapped = nullptr;
        b->handle = VK_NULL_HANDLE;
        b->memory = VK_NULL_HANDLE;
        b->allocation_bytes = 0;
        b->memory_type = UINT32_MAX;
        b->memory_flags = 0;
    }

    ComputePipeline* get_pipeline(const KernelSpec& spec, std::string& error) {
        auto found = pipelines_.find(spec.name);
        if (found != pipelines_.end()) return &found->second;
        const std::string path = shader_dir_ + "/" + spec.name + ".spv";
        std::ifstream in(file_path(path), std::ios::binary | std::ios::ate);
        if (!in) { error = "cannot open Vulkan shader " + path; return nullptr; }
        const std::streamsize size = in.tellg();
        if (size <= 0 || size % 4) { error = "invalid SPIR-V file " + path; return nullptr; }
        std::vector<uint32_t> code(size_t(size) / 4);
        in.seekg(0);
        if (!in.read(reinterpret_cast<char*>(code.data()), size)) {
            error = "cannot read Vulkan shader " + path;
            return nullptr;
        }
        VkShaderModuleCreateInfo shader_create{};
        shader_create.sType = VK_STRUCTURE_TYPE_SHADER_MODULE_CREATE_INFO;
        shader_create.codeSize = size_t(size);
        shader_create.pCode = code.data();
        VkShaderModule shader = VK_NULL_HANDLE;
        VkResult result = vkCreateShaderModule(device_, &shader_create, nullptr, &shader);
        if (result != VK_SUCCESS) { error = vk_error("vkCreateShaderModule", result); return nullptr; }

        ComputePipeline p;
        std::vector<VkDescriptorSetLayoutBinding> bindings(spec.bindings);
        for (uint32_t i = 0; i < spec.bindings; ++i) {
            bindings[i].binding = i;
            bindings[i].descriptorType = VK_DESCRIPTOR_TYPE_STORAGE_BUFFER;
            bindings[i].descriptorCount = 1;
            bindings[i].stageFlags = VK_SHADER_STAGE_COMPUTE_BIT;
        }
        VkDescriptorSetLayoutCreateInfo desc_create{};
        desc_create.sType = VK_STRUCTURE_TYPE_DESCRIPTOR_SET_LAYOUT_CREATE_INFO;
        desc_create.bindingCount = spec.bindings;
        desc_create.pBindings = bindings.data();
        result = vkCreateDescriptorSetLayout(device_, &desc_create, nullptr, &p.descriptors);
        if (result == VK_SUCCESS) {
            // One uint: the first element of the chunk this dispatch covers.
            // Every kernel that walks a plane through spk_global_index() adds
            // it, so a frame may be issued as several 1D dispatches instead of
            // one 2D fold -- the fold is what loses blocks past 16.7 M pixels.
            VkPushConstantRange push_range{};
            push_range.stageFlags = VK_SHADER_STAGE_COMPUTE_BIT;
            push_range.offset = 0;
            // {base, origin}: where this dispatch starts inside its binding
            // window, and where that window starts inside the frame. A banded
            // kernel addresses through `base` and derives noise seeds and
            // geometry from origin + base, so the two stay separable.
            push_range.size = 3 * sizeof(uint32_t);
            VkPipelineLayoutCreateInfo layout_create{};
            layout_create.sType = VK_STRUCTURE_TYPE_PIPELINE_LAYOUT_CREATE_INFO;
            layout_create.setLayoutCount = 1;
            layout_create.pSetLayouts = &p.descriptors;
            layout_create.pushConstantRangeCount = 1;
            layout_create.pPushConstantRanges = &push_range;
            result = vkCreatePipelineLayout(device_, &layout_create, nullptr, &p.layout);
        }
        if (result == VK_SUCCESS) {
            VkPipelineShaderStageCreateInfo stage{};
            stage.sType = VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO;
            stage.stage = VK_SHADER_STAGE_COMPUTE_BIT;
            stage.module = shader;
            stage.pName = "main";
            // constant_id 0: SPK_FUSED_FMA. Kernels that do not declare it
            // ignore the entry (Vulkan spec, VkSpecializationMapEntry).
            const VkBool32 fused = fused_fma_ != 0;
            const VkSpecializationMapEntry entry{0, 0, sizeof(VkBool32)};
            VkSpecializationInfo special{1, &entry, sizeof fused, &fused};
            stage.pSpecializationInfo = &special;
            VkComputePipelineCreateInfo pipeline_create{};
            pipeline_create.sType = VK_STRUCTURE_TYPE_COMPUTE_PIPELINE_CREATE_INFO;
            pipeline_create.stage = stage;
            pipeline_create.layout = p.layout;
            result = vkCreateComputePipelines(device_, VK_NULL_HANDLE, 1, &pipeline_create,
                                              nullptr, &p.pipeline);
        }
        vkDestroyShaderModule(device_, shader, nullptr);
        if (result != VK_SUCCESS) {
            error = vk_error("Vulkan compute pipeline", result);
            if (p.pipeline) vkDestroyPipeline(device_, p.pipeline, nullptr);
            if (p.layout) vkDestroyPipelineLayout(device_, p.layout, nullptr);
            if (p.descriptors) vkDestroyDescriptorSetLayout(device_, p.descriptors, nullptr);
            return nullptr;
        }
        return &pipelines_.emplace(spec.name, p).first->second;
    }

    std::string shader_dir_;
    VkInstance instance_ = VK_NULL_HANDLE;
    VkPhysicalDevice physical_ = VK_NULL_HANDLE;
    VkPhysicalDeviceProperties properties_{};
    // maxStorageBufferRange, unless probe_cpu_storage_range measured more.
    VkDeviceSize storage_range_limit_ = 0;
    // Windows must start on a multiple of this; a band boundary that is not
    // aligned here is not a legal VkDescriptorBufferInfo.
    VkDeviceSize storage_offset_align_ = 1;
    // dispatch_banded only; there is no inferred form (see dispatch()).
    // Android tags pointers in their top byte (MTE / HWASAN), and the same
    // mapping can come back with the tag set and go out with it cleared. Keys
    // are compared untagged so a release always finds its buffer -- missing it
    // means free() on a mapping, which aborts.
    static void* untag(void* p) { return reinterpret_cast<void*>(reinterpret_cast<uintptr_t>(p) & 0x00FFFFFFFFFFFFFFull); }
    std::mutex retained_mutex_;
    std::map<void*, BufferRef> retained_;
    // -1 unvalidated/rejected, 1 validated fused fma, 0 validated split.
    int fused_fma_ = -1;
    bool math_checked_ = false;
    std::string math_detail_;
    VkPhysicalDeviceMemoryProperties memory_properties_{};
    VkDevice device_ = VK_NULL_HANDLE;
    VkQueue queue_ = VK_NULL_HANDLE;
    uint32_t queue_family_ = 0;
    VkCommandPool command_pool_ = VK_NULL_HANDLE;
    std::unordered_map<std::string, ComputePipeline> pipelines_;
    mutable std::mutex buffers_mutex_;
    std::mutex dispatch_mutex_;
    Buffer upload_staging_;
    Buffer read_staging_;
    size_t staging_chunk_bytes_ = kMaxStagingBytes;
    bool transfer_timings_ = false;
    std::vector<Buffer*> buffers_;
    PoolAudit audit_;
    size_t frame_high_water_ = 0;
};

}  // namespace

Gpu* Gpu::create_vulkan(const std::string& shader_dir, std::string& error) {
    auto gpu = std::make_unique<VulkanGpu>(shader_dir);
    if (!gpu->initialize(error)) return nullptr;
    return gpu.release();
}

void Gpu::release_texture_static(void* pixels) { std::free(pixels); }

}  // namespace spk::gpu
#endif  // !__APPLE__

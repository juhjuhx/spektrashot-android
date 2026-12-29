/*
 * B1-RAW-LINEAR: LibRaw 真 RAW 線性解碼進口。
 *
 * 僅供現有同一 native session ingress overload 使用，不開立第二個相機或
 * 渲染管線。保留 JNI ownership guard 與單隊列，與 spektralab_jni.cpp 的
 * engineReserveSession / engineUnreserveSession 生命週期一致。
 *
 * 實作（LibRaw 0.22.3，LGPL-2.1/CDDL-1.0，見 third_party/libraw/LICENSE.*）：
 *   1. libraw_open_file / libraw_unpack 讀取 RAW
 *   2. libraw_dcraw_process：full demosaic、ProPhoto RGB（output_color=4）、
 *      linear gamma（gamm 1.0/1.0）、16-bit 內部輸出
 *   3. 讀取 black / white / CFA / 尺寸 / 方向等 metadata
 *   4. nativeCopyLinearRgb 將 imgdata.image (16-bit 4ch) 轉為 packed
 *      linear float RGB（ProPhoto，無 CCTF）寫入 direct ByteBuffer
 *   5. 失敗時誠實回報（handle 0 / copy -1），不降採樣、不以 JPEG/縮圖偽裝 RAW
 *
 * 若本機未連結 LibRaw，本檔編譯為存根：所有 native 函式回傳 0 / -1，讓 Kotlin
 * 上層誠實標示不可用，不偽裝 RAW。
 */

#if defined(SPEKTRASHOT_HAVE_LIBRAW)
#include <libraw/libraw.h>
#endif

#include <jni.h>
#include <atomic>
#include <cstdint>
#include <cstring>
#include <mutex>
#include <string>
#include <unordered_map>

namespace {

#if defined(SPEKTRASHOT_HAVE_LIBRAW)
struct RawEntry {
    libraw_data_t* lr = nullptr;
    int width = 0;
    int height = 0;
};

std::mutex g_raw_mutex;
std::unordered_map<jlong, RawEntry> g_raw_handles;
std::atomic<jlong> g_next_handle{1};

static void putInt(JNIEnv* env, jintArray arr, jint value) {
    if (!arr || env->GetArrayLength(arr) < 1) return;
    env->SetIntArrayRegion(arr, 0, 1, &value);
}

static void putString(JNIEnv* env, jobjectArray arr, const char* value) {
    if (!arr || env->GetArrayLength(arr) < 1) return;
    jstring s = env->NewStringUTF(value);
    if (!s) return;
    env->SetObjectArrayElement(arr, 0, s);
    env->DeleteLocalRef(s);
}
#endif

} // namespace

extern "C" {

JNIEXPORT jlong JNICALL
Java_com_spektrashoot_app_render_RawLinearInput_nativeLoadRawLinear(
    JNIEnv* env, jclass,
    jstring path,
    jintArray outWidth, jintArray outHeight, jintArray outStride,
    jintArray outBlack, jintArray outWhite, jintArray outCfa,
    jintArray outOrientation, jobjectArray outColorSpace, jobjectArray outTransferTag)
{
#if defined(SPEKTRASHOT_HAVE_LIBRAW)
    if (!path) { return 0; }
    const char* cpath = env->GetStringUTFChars(path, nullptr);
    if (!cpath) { return 0; }

    libraw_data_t* lr = libraw_init(0);
    if (!lr) {
        env->ReleaseStringUTFChars(path, cpath);
        return 0;
    }

    // 線性 ProPhoto RGB（LibRaw output_color=4 為 ProPhoto D65；1-based）。
    // gamm 1.0/1.0 = 無 CCTF；no_auto_bright 保持像素可比較；half_size=0 全解拜耳。
    // user_flip=0 保留感測器方向（orientation 由 metadata 另外回傳，上層不自行旋轉）。
    lr->params.output_color = 4;
    lr->params.gamm[0] = 1.0;
    lr->params.gamm[1] = 1.0;
    lr->params.output_bps = 16;
    lr->params.no_auto_bright = 1;
    lr->params.user_flip = 0;
    lr->params.half_size = 0;

    int ret = libraw_open_file(lr, cpath);
    env->ReleaseStringUTFChars(path, cpath);
    if (ret != LIBRAW_SUCCESS) {
        libraw_close(lr);
        return 0;
    }

    ret = libraw_unpack(lr);
    if (ret != LIBRAW_SUCCESS) {
        libraw_close(lr);
        return 0;
    }

    ret = libraw_dcraw_process(lr);
    if (ret != LIBRAW_SUCCESS || !lr->image) {
        libraw_close(lr);
        return 0;
    }

    const int width = static_cast<int>(lr->sizes.iwidth);
    const int height = static_cast<int>(lr->sizes.iheight);
    if (width <= 0 || height <= 0) {
        libraw_close(lr);
        return 0;
    }

    jlong handle = g_next_handle.fetch_add(1, std::memory_order_relaxed);
    {
        std::lock_guard<std::mutex> lk(g_raw_mutex);
        g_raw_handles.emplace(handle, RawEntry{lr, width, height});
    }

    putInt(env, outWidth, width);
    putInt(env, outHeight, height);
    putInt(env, outStride, static_cast<jint>(lr->sizes.raw_pitch));
    putInt(env, outBlack, static_cast<jint>(lr->color.black));
    putInt(env, outWhite, static_cast<jint>(lr->color.maximum));
    putInt(env, outCfa, static_cast<jint>(lr->idata.filters));
    putInt(env, outOrientation, static_cast<jint>(lr->sizes.flip));
    putString(env, outColorSpace, "ProPhoto-RGB-linear");
    putString(env, outTransferTag, "linear");

    return handle;
#else
    (void)env; (void)path; (void)outWidth; (void)outHeight; (void)outStride;
    (void)outBlack; (void)outWhite; (void)outCfa; (void)outOrientation;
    (void)outColorSpace; (void)outTransferTag;
    return 0;
#endif
}

/*
 * 將已 demosaic 的 16-bit ProPhoto linear 影像轉為 packed float RGB（w*h*3）
 * 寫入 direct ByteBuffer。回傳寫入的像素數；失敗回傳 -1。
 * 呼叫端需以 handle 對應的寬高配置 >= w*h*3*4 bytes。
 */
JNIEXPORT jint JNICALL
Java_com_spektrashoot_app_render_RawLinearInput_nativeCopyLinearRgb(
    JNIEnv* env, jclass, jlong handle, jobject directBuffer)
{
#if defined(SPEKTRASHOT_HAVE_LIBRAW)
    if (!directBuffer) { return -1; }

    RawEntry entry{};
    {
        std::lock_guard<std::mutex> lk(g_raw_mutex);
        auto it = g_raw_handles.find(handle);
        if (it == g_raw_handles.end()) { return -1; }
        entry = it->second;
    }

    void* data = env->GetDirectBufferAddress(directBuffer);
    if (!data) { return -1; }
    const jlong capacity = env->GetDirectBufferCapacity(directBuffer);
    const int w = entry.width;
    const int h = entry.height;
    const jlong needed = static_cast<jlong>(w) * static_cast<jlong>(h) * 3 * sizeof(float);
    if (capacity < needed) { return -1; }

    libraw_data_t* lr = entry.lr;
    if (!lr || !lr->image) { return -1; }

    float* dst = static_cast<float*>(data);
    const float inv = 1.0f / 65535.0f;
    const ushort (*src)[4] = lr->image;
    for (int y = 0; y < h; ++y) {
        for (int x = 0; x < w; ++x) {
            const size_t idx = static_cast<size_t>(y) * static_cast<size_t>(w) + static_cast<size_t>(x);
            const ushort* p = src[idx];
            dst[idx * 3 + 0] = static_cast<float>(p[0]) * inv;
            dst[idx * 3 + 1] = static_cast<float>(p[1]) * inv;
            dst[idx * 3 + 2] = static_cast<float>(p[2]) * inv;
        }
    }
    return static_cast<jint>(static_cast<jlong>(w) * static_cast<jlong>(h));
#else
    (void)env; (void)handle; (void)directBuffer;
    return -1;
#endif
}

JNIEXPORT void JNICALL
Java_com_spektrashoot_app_render_RawLinearInput_nativeReleaseRawLinear(
    JNIEnv*, jclass, jlong handle)
{
#if defined(SPEKTRASHOT_HAVE_LIBRAW)
    if (!handle) return;
    libraw_data_t* lr = nullptr;
    {
        std::lock_guard<std::mutex> lk(g_raw_mutex);
        auto it = g_raw_handles.find(handle);
        if (it == g_raw_handles.end()) return;
        lr = it->second.lr;
        g_raw_handles.erase(it);
    }
    if (lr) {
        libraw_close(lr);
    }
#else
    (void)handle;
#endif
}

} // extern "C"

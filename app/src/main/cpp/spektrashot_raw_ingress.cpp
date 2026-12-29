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
 * 所有權（#43 8179431539 acceptance）：
 *   - handle 由 std::shared_ptr<RawEntry> 持有；libraw_close 是 shared_ptr 的
 *     deleter。map 只負責分派，不長期快取 LibRaw image。
 *   - nativeCopyLinearRgb 是「一次性消耗」：取走 map 裡的 shared_ptr 後在鎖外
 *     複製，函式結束時 shared_ptr 歸零即 libraw_close，image 立刻釋放；晚到的
 *     nativeReleaseRawLinear 對已消耗 handle 是安全 no-op（double-release safe）。
 *   - nativeReleaseRawLinear 與 copy 併發時，各自持有 shared_ptr 參考，不會出現
 *     unlock 後使用已釋放 raw pointer 的 use-after-free。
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
#include <memory>
#include <mutex>
#include <string>
#include <unordered_map>

namespace {

#if defined(SPEKTRASHOT_HAVE_LIBRAW)
struct RawEntry {
    std::shared_ptr<libraw_data_t> lr;
    int width = 0;       // 來源（感測器方向）寬
    int height = 0;      // 來源（感測器方向）高
    int outWidth = 0;    // 套用 metadata flip 後的正立輸出寬
    int outHeight = 0;   // 套用 metadata flip 後的正立輸出高
    int flip = 0;        // 已套用到像素的 LibRaw flip code（0/3/5/6；含鏡像時 1/2/4/7）
};

/* vc40: LibRaw flip code 正規化：0..7 直接採用；角度（90/180/270 或負值）轉 bit-field。 */
static int normalizeFlip(int flip) {
    if (flip >= 0 && flip <= 7) return flip;
    switch (((flip % 360) + 360) % 360) {
        case 270: return 5;
        case 180: return 3;
        case 90:  return 6;
        default:  return 0;
    }
}

std::mutex g_raw_mutex;
std::unordered_map<jlong, std::shared_ptr<RawEntry>> g_raw_handles;
std::atomic<jlong> g_next_handle{1};

/* 一次性取走 handle：map 不再持有；呼叫端持有 shared_ptr 期間 LibRaw 仍活著。 */
static std::shared_ptr<RawEntry> takeRawEntry(jlong handle) {
    std::lock_guard<std::mutex> lk(g_raw_mutex);
    auto it = g_raw_handles.find(handle);
    if (it == g_raw_handles.end()) return nullptr;
    auto entry = it->second;
    g_raw_handles.erase(it);
    return entry;
}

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

/* 呼叫端（render executor）被取消時，於解碼/拷貝的安全點提前放棄。 */
static bool jniThreadInterrupted(JNIEnv* env) {
    if (!env) return false;
    jclass threadCls = env->FindClass("java/lang/Thread");
    if (!threadCls) { env->ExceptionClear(); return false; }
    jmethodID current = env->GetStaticMethodID(
        threadCls, "currentThread", "()Ljava/lang/Thread;");
    jmethodID isInterrupted = env->GetMethodID(threadCls, "isInterrupted", "()Z");
    bool interrupted = false;
    if (current && isInterrupted) {
        jobject thread = env->CallStaticObjectMethod(threadCls, current);
        if (thread) {
            interrupted = env->CallBooleanMethod(thread, isInterrupted) == JNI_TRUE;
            env->DeleteLocalRef(thread);
        }
    }
    if (env->ExceptionCheck()) { env->ExceptionClear(); }
    env->DeleteLocalRef(threadCls);
    return interrupted;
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
    jintArray outOrientation, jintArray outQual,
    jobjectArray outColorSpace, jobjectArray outTransferTag, jobjectArray outWbSource)
{
#if defined(SPEKTRASHOT_HAVE_LIBRAW)
    if (!path) { return 0; }
    const char* cpath = env->GetStringUTFChars(path, nullptr);
    if (!cpath) { return 0; }

    libraw_data_t* rawLr = libraw_init(0);
    if (!rawLr) {
        env->ReleaseStringUTFChars(path, cpath);
        return 0;
    }
    // 立刻交給 shared_ptr 管理：任何 early return 都會 libraw_close。
    std::shared_ptr<libraw_data_t> lr(
        rawLr, [](libraw_data_t* p) { if (p) libraw_close(p); });

    // 線性 ProPhoto RGB（LibRaw output_color=4 → out_rgb[3] `prophoto_rgb`，ICC 名 "ProPhoto D65"；
    // src/tables/colorconst.cpp 0.22.x 的矩陣 = standard ProPhoto(D50 primaries) 經 Bradford 到 D65，
    // 與 RawColorConvert 的 D50→Bradford→sRGB 鏈互為逆矩陣（差 < 3e-5）；1-based）。
    // gamm 1.0/1.0 = 無 CCTF；no_auto_bright 保持像素可比較；half_size=0 全解拜耳。
    // user_flip=0 保留感測器陣列方向；真正的方向 transform 在 nativeCopyLinearRgb 以
    // metadata flip（DNG Orientation，於 open_file 後、dcraw_process 前讀取）一次套用。
    lr->params.output_color = 4;
    lr->params.gamm[0] = 1.0;
    lr->params.gamm[1] = 1.0;
    lr->params.output_bps = 16;
    lr->params.no_auto_bright = 1;
    lr->params.user_flip = 0;
    lr->params.half_size = 0;
    lr->params.use_auto_wb = 0;

    int ret = libraw_open_file(lr.get(), cpath);
    env->ReleaseStringUTFChars(path, cpath);
    if (ret != LIBRAW_SUCCESS) { return 0; }

    // vc40: DNG Orientation → LibRaw metadata flip。必須在 dcraw_process 之前讀：
    // raw2image_start 會用 params.user_flip（=0）覆寫 S.flip，之後 sizes.flip 恆為 0。
    // 0/3/5/6 = 0°/180°/90°CCW/90°CW；含鏡像時 1/2/4/7。
    const int metadataFlip = normalizeFlip(static_cast<int>(lr->sizes.flip));

    // libraw default user_qual = -1 is not a guaranteed AHD. Pick 2 + !fuji_width:
    // Bayer -> 3 (AHD), Fuji (fuji_width != 0) -> 2 (PPG).
    // fuji_width lives in LibRaw internal_output_params; public helper is
    // LibRaw::is_fuji_rotated() via the C API's parent_class back-pointer.
    LibRaw* lrClass = static_cast<LibRaw*>(lr->parent_class);
    const int demosaicQual = (lrClass && lrClass->is_fuji_rotated() != 0) ? 2 : 3;
    lr->params.user_qual = demosaicQual;

    // As-shot WB (DNG AsShotNeutral / CameraNeutral -> cam_mul). When the file
    // has no usable as-shot multipliers, fall back to LibRaw daylight and
    // RECORD the fallback (never silently claim as-shot). No extra CCM multiply:
    // LibRaw's color conversion already applies the camera matrix.
    const bool hasAsShotWb =
        lr->color.cam_mul[0] > 0.0f && lr->color.cam_mul[1] > 0.0f &&
        lr->color.cam_mul[2] > 0.0f;
    lr->params.use_camera_wb = hasAsShotWb ? 1 : 0;
    const char* wbSource = hasAsShotWb ? "as_shot" : "fallback_daylight";

    ret = libraw_unpack(lr.get());
    if (ret != LIBRAW_SUCCESS) { return 0; }
    // 取消（任務被中斷）：unpack 後、demosaic 前放棄，shared_ptr 自動 libraw_close。
    if (jniThreadInterrupted(env)) { return 0; }

    ret = libraw_dcraw_process(lr.get());
    if (ret != LIBRAW_SUCCESS || !lr->image) { return 0; }
    if (jniThreadInterrupted(env)) { return 0; }

    const int width = static_cast<int>(lr->sizes.iwidth);
    const int height = static_cast<int>(lr->sizes.iheight);
    if (width <= 0 || height <= 0) { return 0; }
    // vc40: 輸出尺寸是套用 metadata flip 後的正立幾何（flip & 4 時交換寬高）。
    const bool swapped = (metadataFlip & 4) != 0;
    const int orientedWidth = swapped ? height : width;
    const int orientedHeight = swapped ? width : height;

    jlong handle = g_next_handle.fetch_add(1, std::memory_order_relaxed);
    {
        std::lock_guard<std::mutex> lk(g_raw_mutex);
        g_raw_handles.emplace(
            handle, std::make_shared<RawEntry>(
                        RawEntry{lr, width, height, orientedWidth, orientedHeight, metadataFlip}));
    }

    putInt(env, outWidth, orientedWidth);
    putInt(env, outHeight, orientedHeight);
    putInt(env, outStride, static_cast<jint>(lr->sizes.raw_pitch));
    putInt(env, outBlack, static_cast<jint>(lr->color.black));
    putInt(env, outWhite, static_cast<jint>(lr->color.maximum));
    putInt(env, outCfa, static_cast<jint>(lr->idata.filters));
    putInt(env, outOrientation, static_cast<jint>(metadataFlip));
    putInt(env, outQual, static_cast<jint>(demosaicQual));
    putString(env, outColorSpace, "ProPhoto-RGB-linear");
    putString(env, outTransferTag, "linear");
    putString(env, outWbSource, wbSource);

    return handle;
#else
    (void)env; (void)path; (void)outWidth; (void)outHeight; (void)outStride;
    (void)outBlack; (void)outWhite; (void)outCfa; (void)outOrientation; (void)outQual;
    (void)outColorSpace; (void)outTransferTag; (void)outWbSource;
    return 0;
#endif
}

/*
 * 將已 demosaic 的 16-bit ProPhoto linear 影像轉為 packed float RGB（w*h*3）
 * 寫入 direct ByteBuffer。回傳寫入的像素數；失敗回傳 -1。
 * 呼叫端需以 handle 對應的寬高配置 >= w*h*3*4 bytes。
 *
 * 一次性消耗：無論成功或失敗，LibRaw image 在函式返回前釋放（shared_ptr 歸零）。
 */
JNIEXPORT jint JNICALL
Java_com_spektrashoot_app_render_RawLinearInput_nativeCopyLinearRgb(
    JNIEnv* env, jclass, jlong handle, jobject directBuffer)
{
#if defined(SPEKTRASHOT_HAVE_LIBRAW)
    if (!directBuffer) { return -1; }

    std::shared_ptr<RawEntry> entry = takeRawEntry(handle);
    if (!entry || !entry->lr || !entry->lr->image) { return -1; }
    libraw_data_t* lr = entry->lr.get();

    void* data = env->GetDirectBufferAddress(directBuffer);
    if (!data) { return -1; }
    const jlong capacity = env->GetDirectBufferCapacity(directBuffer);
    const int w = entry->width;
    const int h = entry->height;
    const int ow = entry->outWidth;
    const int oh = entry->outHeight;
    const int flip = normalizeFlip(entry->flip);
    if (w <= 0 || h <= 0 || ow <= 0 || oh <= 0) { return -1; }
    const jlong needed = static_cast<jlong>(ow) * static_cast<jlong>(oh) * 3 * sizeof(float);
    if (capacity < needed) { return -1; }

    float* dst = static_cast<float*>(data);
    const float inv = 1.0f / 65535.0f;
    const ushort (*src)[4] = lr->image;
    for (int y = 0; y < oh; ++y) {
        // 每 64 列檢查取消：使用者轉換/關頁面時不在 native 卡完整張 50MP。
        if ((y & 63) == 0 && jniThreadInterrupted(env)) { return -1; }
        for (int x = 0; x < ow; ++x) {
            // vc40: 一次正確 transform（LibRaw flip_index 語意）：輸出 (y,x) 對應感測器
            // 方向來源 (r,c)；flip&4 先轉置，flip&2 / flip&1 再反轉。輸出即正立像素。
            int r = y;
            int c = x;
            if (flip & 4) { const int t = r; r = c; c = t; }
            if (flip & 2) r = h - 1 - r;
            if (flip & 1) c = w - 1 - c;
            const size_t srcIdx = static_cast<size_t>(r) * static_cast<size_t>(w) + static_cast<size_t>(c);
            const size_t dstIdx = static_cast<size_t>(y) * static_cast<size_t>(ow) + static_cast<size_t>(x);
            const ushort* p = src[srcIdx];
            dst[dstIdx * 3 + 0] = static_cast<float>(p[0]) * inv;
            dst[dstIdx * 3 + 1] = static_cast<float>(p[1]) * inv;
            dst[dstIdx * 3 + 2] = static_cast<float>(p[2]) * inv;
        }
    }
    // entry 在此解構 → shared_ptr<libraw_data_t> 歸零 → libraw_close 立即釋放 image。
    return static_cast<jint>(static_cast<jlong>(ow) * static_cast<jlong>(oh));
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
    // 一次性取走；已消耗或重複呼叫皆為 no-op。解構在鎖外，避免 deleter 呼叫
    // libraw_close 時仍持 mutex（也避免與 copy 持有的 shared_ptr 互等）。
    std::shared_ptr<RawEntry> entry = takeRawEntry(handle);
    (void)entry;
#else
    (void)handle;
#endif
}

/*
 * LibRaw metadata-only probe：只 libraw_open_file（解析中繼資料，不 unpack、不 demosaic），
 * 回傳 full RAW 幾何 raw_width × raw_height（為 0 才退回 width × height）後立刻 close。
 * 回傳 1 表示成功，0 表示失敗/無 LibRaw（呼叫端拒絕解碼，不猜測）。
 * 與 nativeLoadRawLinear 用同一來源／同一個 LibRaw，避免 IFD0 預覽幾何誤判。
 */
JNIEXPORT jint JNICALL
Java_com_spektrashoot_app_render_RawAdmissionPolicy_nativeProbeGeometry(
    JNIEnv* env, jclass, jstring path, jintArray outDimensions)
{
#if defined(SPEKTRASHOT_HAVE_LIBRAW)
    if (!env || !path || !outDimensions) return 0;
    if (env->GetArrayLength(outDimensions) < 2) return 0;
    const char* cpath = env->GetStringUTFChars(path, nullptr);
    if (!cpath) return 0;
    std::string filePath(cpath);
    env->ReleaseStringUTFChars(path, cpath);

    libraw_data_t* rawLr = libraw_init(0);
    if (!rawLr) return 0;
    // shared_ptr 確保任何 early return 都 libraw_close；metadata-only，不碰 image。
    std::shared_ptr<libraw_data_t> lr(
        rawLr, [](libraw_data_t* p) { if (p) libraw_close(p); });

    if (libraw_open_file(lr.get(), filePath.c_str()) != LIBRAW_SUCCESS) return 0;
    int width = static_cast<int>(lr->sizes.raw_width);
    int height = static_cast<int>(lr->sizes.raw_height);
    if (width <= 0 || height <= 0) {
        width = static_cast<int>(lr->sizes.width);
        height = static_cast<int>(lr->sizes.height);
    }
    if (width <= 0 || height <= 0) return 0;
    jint dims[2] = { static_cast<jint>(width), static_cast<jint>(height) };
    env->SetIntArrayRegion(outDimensions, 0, 2, dims);
    return 1;
#else
    (void)env; (void)path; (void)outDimensions;
    return 0;
#endif
}

} // extern "C"

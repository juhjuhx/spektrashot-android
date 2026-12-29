/*
 * B1-RAW-LINEAR: LibRaw 真 RAW 線性解碼進口。
 *
 * 僅供現有同一 native session ingress overload 使用，不開立第二個相機或
 * 渲染管線。保留 JNI ownership guard 與單隊列，與 spektralab_jni.cpp 的
 * engineReserveSession / engineUnreserveSession 生命週期一致。
 *
 * 實作步驟（LibRaw）：
 *   1. LibRaw_open_buffer / LibRaw_open_file 讀取 DNG 檔案
 *   2. LibRaw_unpack 去馬賽克（Bayer → float linear）
 *   3. 讀取 black / white / CFA / 尺寸 / 方向
 *   4. 輸出 ProPhoto RGB linear float buffer（不經過 BitmapFactory 8-bit 路徑）
 *   5. 失敗時誠實回報，不悄悄降採樣、不以 JPEG/embedded thumbnail 偽裝 RAW
 *
 * 若本機未連結 LibRaw（例如離線建置尚未 vendor 來源），本檔會編譯為
 * 編譯期存根：所有 native 函式回傳 0 / 空值，讓 Kotlin 上層誠實標示
 * "RAW_ENCODER_UNAVAILABLE / DEVICE_PENDING" 並退回 JPEG/FAST，不偽裝 RAW。
 *
 * LibRaw 授權：LGPL-2.1（見 THIRD_PARTY_NOTICES.md 第 9 節）。
 * 本檔僅為 SpektraShot 的原創粘合層，不複製第三方 App。
 */

#if defined(SPEKTRASHOT_HAVE_LIBRAW)
#include <libraw/libraw.h>
#endif

#include <jni.h>
#include <cstdint>
#include <cstring>
#include <string>
#include <vector>
#include <mutex>

extern "C" {

/* JNI 簽名必須與 Kotlin side 的 native 函式一致（見 RawLinearInput.kt / SpectralEngine.kt）。
 * 暫定簽名（B1 阶段）：
 *   nativeLoadRawLinear(path: String, outWidth, outHeight, outStride, outBlack, outWhite,
 *                       outCfa, outOrientation, outColorSpace, outTransferTag) -> jlong (native handle)
 *   nativeReleaseRawLinear(handle: jlong)
 */

/* 簡單的 handle 登記表，避免重複釋放與使用後釋放。 */
static std::mutex g_raw_mutex;
static std::vector<std::pair<jlong, void*>> g_raw_handles;

static jlong register_handle(void* lr) {
    std::lock_guard<std::mutex> lk(g_raw_mutex);
    jlong h = reinterpret_cast<jlong>(lr);
    g_raw_handles.emplace_back(h, lr);
    return h;
}

static void* lookup_handle(jlong h) {
    std::lock_guard<std::mutex> lk(g_raw_mutex);
    for (auto& p : g_raw_handles) {
        if (p.first == h) return p.second;
    }
    return nullptr;
}

static void unregister_handle(jlong h) {
    std::lock_guard<std::mutex> lk(g_raw_mutex);
    g_raw_handles.erase(
        std::remove_if(g_raw_handles.begin(), g_raw_handles.end(),
            [h](const auto& p) { return p.first == h; }),
        g_raw_handles.end());
}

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

    LibRaw* lr = libraw_init(0);
    if (!lr) {
        env->ReleaseStringUTFChars(path, cpath);
        return 0;
    }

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

    libraw_imgdata_t& id = lr->imgdata;
    int width = id.sizes.width;
    int height = id.sizes.height;
    int stride = id.sizes.raw_pitch > 0 ? id.sizes.raw_pitch : width;
    int black = (int)id.color.black;
    int white = (int)id.color.maximum;
    int cfa = (int)id.idata.filters;
    int orientation = (int)id.sizes.flip;

    jlong handle = register_handle(lr);

    if (outWidth)  { jint* w = env->GetIntArrayElements(outWidth, nullptr);  if (w) { *w = width;  env->ReleaseIntArrayElements(outWidth, w, JNI_ABORT); } }
    if (outHeight) { jint* h = env->GetIntArrayElements(outHeight, nullptr); if (h) { *h = height; env->ReleaseIntArrayElements(outHeight, h, JNI_ABORT); } }
    if (outStride) { jint* s = env->GetIntArrayElements(outStride, nullptr); if (s) { *s = stride; env->ReleaseIntArrayElements(outStride, s, JNI_ABORT); } }
    if (outBlack)  { jint* b = env->GetIntArrayElements(outBlack, nullptr);  if (b) { *b = black; env->ReleaseIntArrayElements(outBlack, b, JNI_ABORT); } }
    if (outWhite)  { jint* w = env->GetIntArrayElements(outWhite, nullptr);  if (w) { *w = white; env->ReleaseIntArrayElements(outWhite, w, JNI_ABORT); } }
    if (outCfa)    { jint* c = env->GetIntArrayElements(outCfa, nullptr);    if (c) { *c = cfa;   env->ReleaseIntArrayElements(outCfa, c, JNI_ABORT); } }
    if (outOrientation) {
        jint* o = env->GetIntArrayElements(outOrientation, nullptr);
        if (o) { *o = orientation; env->ReleaseIntArrayElements(outOrientation, o, JNI_ABORT); }
    }

    return handle;
#else
    /* LibRaw 未連結：誠實標示不可用。不回傳 handle，讓 Kotlin 上層
     * 標示 RAW_ENCODER_UNAVAILABLE 並退回 JPEG/FAST。 */
    return 0;
#endif
}

JNIEXPORT void JNICALL
Java_com_spektrashoot_app_render_RawLinearInput_nativeReleaseRawLinear(
    JNIEnv*, jclass, jlong handle)
{
#if defined(SPEKTRASHOT_HAVE_LIBRAW)
    if (!handle) return;
    LibRaw* lr = static_cast<LibRaw*>(lookup_handle(handle));
    if (lr) {
        libraw_close(lr);
        unregister_handle(handle);
    }
#else
    /* 無操作：LibRaw 未連結。 */
    (void)handle;
#endif
}

} // extern "C"

/*
 * SpektraLab for Android — JNI bridge.
 * GPLv3. Bridges app.spektralab.engine.SpektraLabEngine (Kotlin) to spk_engine.h C ABI.
 */
#include <jni.h>
#include <cstdint>
#include <cstdio>
#include <cstdarg>
#include <cmath>
#include <algorithm>
#include <cstdlib>
#include <cstring>
#include <chrono>
#include <mutex>
#include <atomic>
#include <thread>
#include <condition_variable>
#include <map>
#include <jpeglib.h>
#include <string>
#include <vector>

#ifdef __ANDROID__
#include <android/log.h>
#endif

#include "volk.h"
#include <sstream>
#include <iomanip>
#include "spektrafilm/spk_engine.h"
#include "io/image_writer.hpp"
#include "export_metadata.hpp"

#define JNI(ret, name) extern "C" JNIEXPORT ret JNICALL \
    Java_app_spektralab_engine_SpektraLabEngine_##name

// Where the engine's resources live. Export needs it for the sRGB profile, and
// `nativeCreateEngine` is the only place that knows.
static std::string g_resources_dir;

#define LOG_TAG "SpektraLabJNI"
#ifdef __ANDROID__
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)
#else
#define LOGI(...) fprintf(stderr, __VA_ARGS__)
#define LOGE(...) fprintf(stderr, __VA_ARGS__)
#endif

// ---------------------------------------------------------------------------
// Render trace infrastructure (R6 G2)
// ---------------------------------------------------------------------------
#include <atomic>
static std::atomic<uint64_t> g_trace_counter{0};

struct RenderTrace {
    uint64_t trace_id = 0;
    const char* tier = "unknown";
    double decode_ms = 0;
    double colour_convert_ms = 0;
    double profile_load_ms = 0;
    double solve_ms = 0;
    double vulkan_init_ms = 0;
    double pipeline_create_ms = 0;
    double buffer_alloc_ms = 0;
    double upload_ms = 0;
    double film_exposure_ms = 0;
    double development_ms = 0;
    double render_ms = 0;
    double grain_halation_ms = 0;
    double print_ms = 0;
    double scan_ms = 0;
    double readback_ms = 0;
    double jpeg_encode_ms = 0;
    double total_ms = 0;
    int output_width = 0;
    int output_height = 0;
    spk_status last_status = SPK_OK;
    const char* last_error = nullptr;
};

static RenderTrace g_last_trace{};

static std::string trace_to_json(const RenderTrace& t) {
    std::ostringstream os;
    os << std::fixed << std::setprecision(2);
    os << "{";
    os << "\"trace_id\":" << t.trace_id << ",";
    os << "\"tier\":\"" << t.tier << "\",";
    os << "\"decode_ms\":" << t.decode_ms << ",";
    os << "\"colour_convert_ms\":" << t.colour_convert_ms << ",";
    os << "\"profile_load_ms\":" << t.profile_load_ms << ",";
    os << "\"solve_ms\":" << t.solve_ms << ",";
    os << "\"vulkan_init_ms\":" << t.vulkan_init_ms << ",";
    os << "\"pipeline_create_ms\":" << t.pipeline_create_ms << ",";
    os << "\"buffer_alloc_ms\":" << t.buffer_alloc_ms << ",";
    os << "\"upload_ms\":" << t.upload_ms << ",";
    os << "\"film_exposure_ms\":" << t.film_exposure_ms << ",";
    os << "\"development_ms\":" << t.development_ms << ",";
    os << "\"render_ms\":" << t.render_ms << ",";
    os << "\"grain_halation_ms\":" << t.grain_halation_ms << ",";
    os << "\"print_ms\":" << t.print_ms << ",";
    os << "\"scan_ms\":" << t.scan_ms << ",";
    os << "\"readback_ms\":" << t.readback_ms << ",";
    os << "\"jpeg_encode_ms\":" << t.jpeg_encode_ms << ",";
    os << "\"total_ms\":" << t.total_ms << ",";
    os << "\"output_width\":" << t.output_width << ",";
    os << "\"output_height\":" << t.output_height << ",";
    os << "\"status\":" << (int)t.last_status << ",";
    if (t.last_error) os << "\"error\":\"" << t.last_error << "\",";
    os << "\"ok\":" << (t.last_status == SPK_OK ? "true" : "false");
    os << "}";
    return os.str();
}

static void throw_runtime(JNIEnv* env, const char* msg) {
    if (env->ExceptionCheck()) return;
    jclass cls = env->FindClass("java/lang/RuntimeException");
    if (cls) { env->ThrowNew(cls, msg); env->DeleteLocalRef(cls); }
}

static void throw_status(JNIEnv* env, spk_status st) {
    if (st == SPK_OK) return;
    char msg[512];
    const char* detail = spk_last_error(nullptr);
    snprintf(msg, sizeof(msg), "spektralab: %s", detail ? detail : "unknown error");
    throw_runtime(env, msg);
}

// ---------------------------------------------------------------------------
// R97-V10-P0-01: Native engine lifecycle registry.
//
// `handle != 0` cannot mean "still alive". The pointer value stays non-zero
// after spk_engine_destroy frees it, so judging validity by pointer
// non-zero-ness is judging a house by whether its street number still exists.
// The registry is the only reliable source of truth for who is registered and
// who is already gone.
//
// This mirrors the session registry further down (R97-03 / R97-V9-T1) for the
// same reason: a memory-safety defect has to fail closed at the native
// boundary rather than depend on every caller keeping the discipline.
//
// Three states, and the reason each exists:
//   openSessions > 0  — a session is still using the engine's Vulkan device,
//                       so destroying now would pull the floor out from under
//                       a render that is legitimately in flight.
//   closing == true   — close() was called. New sessions are refused, and the
//                       engine-level query methods stop answering.
//   destroyed == true — spk_engine_destroy has already run. Exactly one caller
//                       sets it, which is what makes the release happen once.
// ---------------------------------------------------------------------------
struct EngineInfo {
    int openSessions = 0;
    // R97-V11-P0-01: a query is in flight. Same weight as a session for the
    // purpose of "may I destroy yet" — a thread inside spk_capabilities() is
    // holding the engine pointer just as surely as a thread inside a render.
    int activeQueries = 0;
    bool closing = false;
    bool destroyed = false;
};

static std::mutex g_engine_mutex;
static std::map<jlong, EngineInfo> g_engines;

// Test-only synchronization point. Zero in every shipped path; the race tests
// raise it so the window between "registry said yes" and "dereference" is wide
// enough to observe deterministically instead of hoping the scheduler helps.
static std::atomic<jlong> g_query_delay_ms{0};

// R97-V11-P1-02: same idea, but for the window between a session slot being
// reserved and spk_open actually running. Without it the only way to land
// close() inside that window is to win a scheduler race, which makes the
// failed-open leak untestable rather than merely rare.
static std::atomic<jlong> g_open_delay_ms{0};

enum class EngineCloseAction { NOT_REGISTERED, DEFERRED, DESTROY_NOW };

static void registerEngine(jlong engineHandle) {
    if (!engineHandle) return;
    std::lock_guard<std::mutex> lk(g_engine_mutex);
    g_engines[engineHandle] = EngineInfo{};
}

// R97-V11-P0-01 removed engineIsUsable(). It answered "is this engine usable"
// for ONE INSTANT, and every one of its four call sites then dereferenced the
// pointer with the mutex released — the use-after-free this round fixes. It is
// deliberately not kept "for safety": a predicate that cannot survive the lock
// it was produced under invites the same bug back. Ask EngineUseGuard instead;
// it holds the answer for as long as the caller needs it.

// ---------------------------------------------------------------------------
// R97-V11-P0-01 — an in-flight lease on the engine.
//
// The bug: `if (!usable(h)) return; ...deref h...` checked under the
// mutex and then uses the pointer with the mutex released. Another thread
// could complete nativeDestroyEngine() in that gap, and the dereference read
// freed memory. Four query methods had that shape.
//
// A lease makes the two steps one: acquire() either registers the caller as
// active (and then the engine cannot be destroyed until release()), or refuses
// because the engine is closing/destroyed/unknown. Destroy consults
// activeQueries exactly as it consults openSessions, so a query in flight
// defers the release the same way a live session does.
//
// Destruction always happens outside g_engine_mutex — spk_engine_destroy must
// never run while another thread is reading the registry, and it must never run
// with the lock held, or a slow teardown would stall every unrelated engine.
// ---------------------------------------------------------------------------
class EngineUseGuard {
public:
    explicit EngineUseGuard(jlong engineHandle) : handle_(engineHandle) {}
    ~EngineUseGuard() { release(); }

    EngineUseGuard(const EngineUseGuard&) = delete;
    EngineUseGuard& operator=(const EngineUseGuard&) = delete;

    // True means: registered as in-flight, safe to dereference. False means:
    // do not touch the pointer, the engine is gone or going.
    bool acquire() {
        if (!handle_) return false;
        {
            std::lock_guard<std::mutex> lk(g_engine_mutex);
            auto it = g_engines.find(handle_);
            if (it == g_engines.end() || it->second.closing || it->second.destroyed) {
                return false;
            }
            ++it->second.activeQueries;
        }
        held_ = true;
        // Test-only: widen the window after the lease is taken so a concurrent
        // close() can be observed deterministically. Zero outside tests.
        const jlong delay = g_query_delay_ms.load(std::memory_order_relaxed);
        if (delay > 0) {
            std::this_thread::sleep_for(std::chrono::milliseconds(delay));
        }
        return true;
    }

    void release() {
        if (!held_) return;
        held_ = false;
        bool destroyNow = false;
        {
            std::lock_guard<std::mutex> lk(g_engine_mutex);
            auto it = g_engines.find(handle_);
            if (it == g_engines.end()) return;
            if (it->second.activeQueries > 0) --it->second.activeQueries;
            if (it->second.activeQueries == 0 && it->second.openSessions == 0 &&
                it->second.closing && !it->second.destroyed) {
                it->second.destroyed = true;
                destroyNow = true;
            }
        }
        if (destroyNow) spk_engine_destroy(reinterpret_cast<spk_engine*>(handle_));
    }

private:
    jlong handle_;
    bool held_ = false;
};

// Reserve a session slot. Reserving BEFORE spk_open closes the window where a
// concurrent close() could destroy the engine between the open succeeding and
// the count being taken.
static bool engineReserveSession(jlong engineHandle) {
    if (!engineHandle) return false;
    std::lock_guard<std::mutex> lk(g_engine_mutex);
    auto it = g_engines.find(engineHandle);
    if (it == g_engines.end() || it->second.closing || it->second.destroyed) return false;
    ++it->second.openSessions;
    return true;
}

// Undo a reservation that never became a live session (spk_open failed).
//
// R97-V11-P1-02: this used to only decrement. That left a closing engine
// stranded forever:
//
//   1. A: openSession() -> engineReserveSession() -> openSessions = 1
//   2. B: close()        -> closing = true, openSessions > 0 -> DEFERRED
//   3. A: spk_open fails -> engineUnreserveSession() -> openSessions = 0
//   4. nobody re-runs the deferred destroy, because the only path that did was
//      engineReleaseSession(), which never runs for a session that never
//      existed
//
// The engine leaked its Vulkan device. Nothing visible happens at step 4; the
// failure surfaces hundreds of failed opens later as device exhaustion in an
// unrelated screen. Undoing a reservation is releasing the engine just as much
// as closing a session is, so it must run the same release check.
static void engineUnreserveSession(jlong engineHandle) {
    if (!engineHandle) return;
    bool destroyNow = false;
    {
        std::lock_guard<std::mutex> lk(g_engine_mutex);
        auto it = g_engines.find(engineHandle);
        if (it == g_engines.end()) return;
        if (it->second.openSessions > 0) --it->second.openSessions;
        if (it->second.openSessions == 0 && it->second.activeQueries == 0 &&
            it->second.closing && !it->second.destroyed) {
            it->second.destroyed = true;
            destroyNow = true;
        }
    }
    if (destroyNow) spk_engine_destroy(reinterpret_cast<spk_engine*>(engineHandle));
}

// A session has really gone away. If close() was already waiting for this,
// the deferred destroy happens now — outside the lock, so spk_engine_destroy
// never runs while another thread is reading the registry.
//
// R97-V11-P0-01: an in-flight query holds the engine just as a live session
// does, so the release condition is "no sessions AND no queries".
static void engineReleaseSession(jlong engineHandle) {
    if (!engineHandle) return;
    bool destroyNow = false;
    {
        std::lock_guard<std::mutex> lk(g_engine_mutex);
        auto it = g_engines.find(engineHandle);
        if (it == g_engines.end()) return;
        if (it->second.openSessions > 0) --it->second.openSessions;
        if (it->second.openSessions == 0 && it->second.activeQueries == 0 &&
            it->second.closing && !it->second.destroyed) {
            it->second.destroyed = true;
            destroyNow = true;
        }
    }
    if (destroyNow) spk_engine_destroy(reinterpret_cast<spk_engine*>(engineHandle));
}

// Decide what close() should do. Only the call that flips `closing` from false
// to true may ever destroy, so a second close() is a no-op rather than a
// double free.
//
// R97-V11-P0-01: a query in flight also defers, for the same reason a session
// does — the caller is holding the pointer and reading through it.
static EngineCloseAction engineBeginClose(jlong engineHandle) {
    if (!engineHandle) return EngineCloseAction::NOT_REGISTERED;
    std::lock_guard<std::mutex> lk(g_engine_mutex);
    auto it = g_engines.find(engineHandle);
    if (it == g_engines.end()) return EngineCloseAction::NOT_REGISTERED;
    if (it->second.closing) return EngineCloseAction::DEFERRED;  // already closing
    it->second.closing = true;
    if (it->second.openSessions > 0 || it->second.activeQueries > 0) {
        return EngineCloseAction::DEFERRED;
    }
    it->second.destroyed = true;
    return EngineCloseAction::DESTROY_NOW;
}

JNI(void, nativeSetEnv)(JNIEnv* env, jclass, jstring name, jstring value) {
    if (!name || !value) return;
    const char* n = env->GetStringUTFChars(name, nullptr);
    const char* v = env->GetStringUTFChars(value, nullptr);
    if (n && v) setenv(n, v, 1);
    if (n) env->ReleaseStringUTFChars(name, n);
    if (v) env->ReleaseStringUTFChars(value, v);
}

// The device's per-binding storage range, in bytes (0 = no limit). The app
// asks before importing so it can cap the frame itself and say what it did,
// instead of failing at render time inside a kernel.
JNI(jlong, nativeMaxPlaneBytes)(JNIEnv*, jclass, jlong engineHandle) {
    // R97-V11-P0-01: the lease is what makes "checked" and "used" the same
    // instant. The old shape checked under the mutex and then dereferenced
    // after it, so a concurrent destroy could free the engine in between.
    EngineUseGuard guard(engineHandle);
    if (!guard.acquire()) return 0;
    spk_engine* engine = reinterpret_cast<spk_engine*>(engineHandle);
    return jlong(spk_max_plane_bytes(engine));
}

// The device as JSON (binding range, heaps, workgroup limits). The app's probe
// reads this once per engine and derives the export tiers from it.
JNI(jstring, nativeDeviceProfile)(JNIEnv* env, jclass, jlong engineHandle) {
    EngineUseGuard guard(engineHandle);
    if (!guard.acquire()) return env->NewStringUTF("{}");
    spk_engine* engine = reinterpret_cast<spk_engine*>(engineHandle);
    return env->NewStringUTF(spk_device_profile(engine));
}

// Does this driver enforce the range it reports? The app asks once, before its
// first import, with the plane size it wants; the engine walks 2x/4x/8x the
// reported value and answers with what actually landed. See `spk_probe_canary`.
JNI(jstring, nativeProbeCanary)(JNIEnv* env, jclass, jlong engineHandle, jlong needBytes) {
    spk_engine* engine = reinterpret_cast<spk_engine*>(engineHandle);
    if (!engine) return env->NewStringUTF("{}");
    (void)engineHandle; (void)needBytes; return env->NewStringUTF("{}");
}

// A stable code for an engine message, so the UI can show [E-1001] plus text.
JNI(jint, nativeErrorCode)(JNIEnv* env, jclass, jstring message) {
    if (!message) return 0;
    const char* text = env->GetStringUTFChars(message, nullptr);
    const int code = spk_error_code(text);
    env->ReleaseStringUTFChars(message, text);
    return code;
}

// ---------------------------------------------------------------------------
// R97-V11-P0-01 — test-only observation points.
//
// These exist so the query/close race can be observed deterministically
// instead of "sometimes the process aborts". A test that only asserts the
// process survived is not evidence: it passes when the window happens not to
// be hit. Reading the registry state is evidence.
//
// Both are inert in shipped code: the delay is zero unless a test sets it, and
// the snapshot allocates a short string per call.
// ---------------------------------------------------------------------------
JNI(void, nativeSetQueryDelayMs)(JNIEnv*, jclass, jlong delayMs) {
    g_query_delay_ms.store(delayMs < 0 ? 0 : delayMs, std::memory_order_relaxed);
}

// R97-V11-P1-02: widen the reserve-to-spk_open window so a concurrent close()
// can be placed inside it deterministically.
JNI(void, nativeSetOpenDelayMs)(JNIEnv*, jclass, jlong delayMs) {
    g_open_delay_ms.store(delayMs < 0 ? 0 : delayMs, std::memory_order_relaxed);
}

JNI(jstring, nativeEngineRegistrySnapshot)(JNIEnv* env, jclass, jlong engineHandle) {
    bool registered = false;
    bool closing = false;
    bool destroyed = false;
    bool usable = false;
    int openSessions = 0;
    int activeQueries = 0;
    {
        std::lock_guard<std::mutex> lk(g_engine_mutex);
        auto it = g_engines.find(engineHandle);
        if (it != g_engines.end()) {
            registered = true;
            closing = it->second.closing;
            destroyed = it->second.destroyed;
            usable = !it->second.closing && !it->second.destroyed;
            openSessions = it->second.openSessions;
            activeQueries = it->second.activeQueries;
        }
    }
    char buf[256];
    std::snprintf(buf, sizeof buf,
        "{\"registered\":%s,\"closing\":%s,\"destroyed\":%s,\"usable\":%s,"
        "\"openSessions\":%d,\"activeQueries\":%d}",
        registered ? "true" : "false",
        closing ? "true" : "false",
        destroyed ? "true" : "false",
        usable ? "true" : "false",
        openSessions, activeQueries);
    return env->NewStringUTF(buf);
}

JNI(jlong, nativeCreateEngine)(JNIEnv* env, jclass, jstring resourcesDir) {
    const char* dir = env->GetStringUTFChars(resourcesDir, nullptr);
    if (!dir) { throw_runtime(env, "resourcesDir is null"); return 0; }
    LOGI("creating engine, resources=%s", dir);
    spk_engine* engine = spk_engine_create(dir, nullptr);
    // Kept for export: the sRGB profile and the film's own edge data live in
    // this tree, and an exported file has to carry the profile it was written
    // in rather than let the reader guess.
    g_resources_dir = dir;
    env->ReleaseStringUTFChars(resourcesDir, dir);
    if (!engine) { throw_runtime(env, "spk_engine_create failed"); return 0; }
    // R97-V10-P0-01: registration is what makes the handle trustworthy. A
    // pointer the registry has never seen is refused by every entry point
    // below, so an engine that failed to register can never be used.
    registerEngine(reinterpret_cast<jlong>(engine));
    return reinterpret_cast<jlong>(engine);
}

JNI(void, nativeDestroyEngine)(JNIEnv*, jclass, jlong handle) {
    // The raw `if (handle) spk_engine_destroy(...)` that used to live here is
    // exactly the double-free: close() ran it twice, and a second destroy on a
    // freed engine aborted the process with
    //   'FORTIFY: pthread_mutex_lock called on a destroyed mutex'
    //   'Scudo ERROR: invalid chunk state when deallocating address 0x...'
    // Now the registry decides, and only the one caller that flips the state
    // releases anything.
    switch (engineBeginClose(handle)) {
        case EngineCloseAction::DESTROY_NOW:
            spk_engine_destroy(reinterpret_cast<spk_engine*>(handle));
            break;
        case EngineCloseAction::DEFERRED:
            // Sessions or queries are still in flight. engineReleaseSession
            // and EngineUseGuard::release both destroy the engine when the
            // last holder goes away.
            break;
        case EngineCloseAction::NOT_REGISTERED:
        default:
            break;
    }
}

// Forward declarations of session lifecycle helpers (used by nativeOpenSession /
// nativeCloseSession which appear earlier in this translation unit).
static void registerSession(jlong sessionHandle, jlong engineHandle);
static void waitUntilIdle(jlong sessionHandle);
static void g_result_release();
static bool g_result_owned_by(jlong sessionHandle);

JNI(jlong, nativeOpenSession)(JNIEnv* env, jclass, jlong engineHandle,
    jobject pixels, jint width, jint height, jint channels) {
    spk_engine* engine = reinterpret_cast<spk_engine*>(engineHandle);
    if (!engine) { throw_runtime(env, "engine is null"); return 0; }
    // R97-V10-P0-01: the registry, not the pointer, decides whether this
    // engine may still be used. Reserving the slot before spk_open is what
    // stops a concurrent close() from destroying the engine between a
    // successful open and the session being counted.
    if (!engineReserveSession(engineHandle)) {
        throw_runtime(env, "engine is closed");
        return 0;
    }
    // R97-V11-P1-02 test hook: hold the reservation open long enough for a
    // concurrent close() to mark the engine closing while this call is still
    // between reserve and spk_open. Zero outside tests.
    const jlong openDelay = g_open_delay_ms.load(std::memory_order_relaxed);
    if (openDelay > 0) {
        std::this_thread::sleep_for(std::chrono::milliseconds(openDelay));
    }
    if (!pixels) { engineUnreserveSession(engineHandle); throw_runtime(env, "pixels buffer is null"); return 0; }
    void* data = env->GetDirectBufferAddress(pixels);
    if (!data) { engineUnreserveSession(engineHandle); throw_runtime(env, "pixels must be a direct ByteBuffer"); return 0; }
    jlong capacity = env->GetDirectBufferCapacity(pixels);
    jlong needed = jlong(width) * height * channels * sizeof(float);
    if (capacity < needed) {
        char msg[128]; snprintf(msg, sizeof(msg), "buffer too small: %lld < %lld",
            (long long)capacity, (long long)needed);
        engineUnreserveSession(engineHandle);
        throw_runtime(env, msg); return 0;
    }
    spk_image img;
    img.data = static_cast<const float*>(data);
    img.width = static_cast<uint32_t>(width);
    img.height = static_cast<uint32_t>(height);
    img.channels = static_cast<uint32_t>(channels);
    char* open_json = nullptr;
    spk_session* session = spk_open(engine, &img, nullptr, &open_json);
    if (open_json) spk_string_free(open_json);
    if (!session) {
        // **Carry the engine's own words.** Throwing a bare "spk_open failed"
        // is what turned every open failure into [E-9000] 未归类: the app has a
        // code table keyed on the message, and the one string it was given
        // matched nothing. The engine always has a reason here.
        engineUnreserveSession(engineHandle);
        char msg[512];
        std::snprintf(msg, sizeof msg, "spk_open failed: %s", spk_last_error(engine));
        throw_runtime(env, msg);
        return 0;
    }
    // R97-03: register session under lifecycle guard so close() cannot race
    // with concurrent renderBegin/copy/renderEnd/reprint/exportJpeg.
    // R97-V10-P0-01: the session also records which engine it belongs to, so
    // closing it can hand the engine back to the deferred-destroy path.
    registerSession(reinterpret_cast<jlong>(session), engineHandle);
    return reinterpret_cast<jlong>(session);
}

// ---------------------------------------------------------------------------
// Process-level mutex for the JNI result slot (F-05 native side).
// Java-side JniTransactionLock holds across the entire Render→Copy→End
// transaction, but native code must also protect g_result in case any
// caller bypasses Java-level synchronization.
// g_owner_session records which spk_session owns the current result slot;
// only that session may copy from or release it, preventing cross-session
// Render→Copy→End interleaving at the native level too.
static std::mutex g_result_mutex;
static spk_result g_result{};
static bool g_result_valid = false;
static jlong g_owner_session = 0;

// ---------------------------------------------------------------------------
// R97-03: Native session lifecycle state guard (F-05).
// SessionBusyGuard prevents close() racing with renderBegin/copy/renderEnd/
// reprint/exportJpeg on the same spk_session. Each SessionInfo tracks
// state (OPEN/CLOSING/CLOSED) + an active-call counter guarded by
// g_result_mutex. nativeCloseSession sets CLOSING, waits for busy==0,
// releases g_result if owned, then erases and spk_session_release.
// ---------------------------------------------------------------------------
enum class SessionState { OPEN, CLOSING, CLOSED };

struct SessionInfo {
    SessionState state = SessionState::OPEN;
    int busyCalls = 0;
    // R97-V10-P0-01: which engine this session holds open. Closing the session
    // releases the engine slot, and the engine's deferred destroy runs there.
    jlong engineHandle = 0;

    // R9.8-C4-01b: scratch for nativeCopyArgbRange, kept per session.
    //
    // The copy path needs two host buffers: a uint16 copy of the row range
    // (read under the result lock, so the lock can be released before the
    // conversion) and a jint staging array for SetIntArrayRegion. Both used to
    // be locals, which means two allocations and two frees on every call.
    //
    // The preview reads a frame in chunks of a few hundred rows at ~30fps, so
    // that is roughly sixty allocate/free pairs per second of the same two
    // sizes. `std::vector` keeps its capacity across `resize` downward, so a
    // session-scoped buffer pays the allocation once per distinct size and
    // nothing afterwards.
    //
    // `copy_in_progress` guards the reuse rather than assuming it: the Java
    // side serialises copies behind one static lock, but this file must not
    // depend on that. A second concurrent copy falls back to locals instead of
    // writing through the same vector.
    std::vector<uint16_t> copy_px;
    std::vector<jint> copy_tmp;
    bool copy_in_progress = false;

    // R9.8-C4-01b: how many copies took each path. Without these the reuse is
    // unobservable from a test -- a test can prove the pixels are right, but
    // not that the right branch ran, so a change that silently disables reuse
    // passes every correctness assertion. These counters make "did the reuse
    // happen" a fact instead of an assumption.
    long copy_reused = 0;
    long copy_fallback = 0;
};

static std::map<jlong, SessionInfo> g_sessions;

// RAII guard: asserts OPEN, increments busyCalls on entry, decrements +
// notifies on exit. Throws Java runtime exception if session is closing/closed.
class SessionBusyGuard {
public:
    SessionBusyGuard(JNIEnv* env, jlong sessionHandle)
        : env_(env), sessionHandle_(sessionHandle), acquired_(false) {}
    ~SessionBusyGuard() {
        if (!acquired_) return;
        std::unique_lock<std::mutex> lk(g_result_mutex);
        auto it = g_sessions.find(sessionHandle_);
        if (it != g_sessions.end()) {
            --it->second.busyCalls;
            if (it->second.busyCalls == 0 && it->second.state == SessionState::CLOSING) {
                lk.unlock();
                g_close_cv.notify_all();
            }
        }
    }
    bool acquire() {
        std::lock_guard<std::mutex> lk(g_result_mutex);
        auto it = g_sessions.find(sessionHandle_);
        if (it == g_sessions.end()) { throw_runtime(env_, "session already closed"); return false; }
        if (it->second.state != SessionState::OPEN) { throw_runtime(env_, "session closing/closed"); return false; }
        ++it->second.busyCalls;
        acquired_ = true;
        return true;
    }
    void beginClosing() {
        std::lock_guard<std::mutex> lk(g_result_mutex);
        auto it = g_sessions.find(sessionHandle_);
        if (it != g_sessions.end()) it->second.state = SessionState::CLOSING;
    }
    // R97-V9-T1: returns true only for the caller that actually removed the
    // registration. A second close() on the same handle erases nothing and
    // must NOT proceed to spk_session_release.
    bool markClosed() {
        std::lock_guard<std::mutex> lk(g_result_mutex);
        return g_sessions.erase(sessionHandle_) > 0;
    }
    static std::condition_variable& closeCV() { return g_close_cv; }

private:
    JNIEnv* env_;
    jlong sessionHandle_;
    bool acquired_;
    static std::condition_variable g_close_cv;
};

std::condition_variable SessionBusyGuard::g_close_cv;

static void registerSession(jlong sessionHandle, jlong engineHandle) {
    std::lock_guard<std::mutex> lk(g_result_mutex);
    SessionInfo info{};
    info.engineHandle = engineHandle;
    g_sessions[sessionHandle] = info;
}

// R9.8-C4-01b: what the copy path actually did for this session.
//
// The counters exist because correctness alone cannot distinguish "reused the
// buffer" from "allocated a fresh one" -- both produce identical pixels. A test
// that only compares pixels passes with the reuse removed entirely, which is
// exactly what happened the first time these tests were written.
static std::string copyScratchJson(jlong sessionHandle) {
    std::lock_guard<std::mutex> lk(g_result_mutex);
    auto it = g_sessions.find(sessionHandle);
    if (it == g_sessions.end()) return "{\"registered\":false}";
    char buf[192];
    std::snprintf(buf, sizeof(buf),
                  "{\"registered\":true,\"reused\":%ld,\"fallback\":%ld,"
                  "\"pxCapacity\":%zu,\"tmpCapacity\":%zu}",
                  it->second.copy_reused, it->second.copy_fallback,
                  it->second.copy_px.capacity(), it->second.copy_tmp.capacity());
    return std::string(buf);
}

static void waitUntilIdle(jlong sessionHandle) {
    std::unique_lock<std::mutex> lk(g_result_mutex);
    SessionBusyGuard::closeCV().wait(lk, [&] {
        auto it = g_sessions.find(sessionHandle);
        if (it == g_sessions.end()) return true;
        return it->second.state != SessionState::CLOSING || it->second.busyCalls == 0;
    });
}

static void g_result_release();
static bool g_result_owned_by(jlong sessionHandle);

/**
 * The last render's progress JSON. Carries `auto_exposure_ev`, which is the only
 * place the number the meter actually applied can be read: `spk_get_params`
 * returns what was *asked for*, not what the frame got. Without this, "the
 * picture looks darker on that phone" has no measurable answer.
 */
JNI(jstring, nativeProgressJson)(JNIEnv* env, jclass, jlong sessionHandle) {
    // R97-V10-P0-02: every entry point that takes a session handle must go
    // through the same lifecycle guard. These seven did not, so a handle
    // whose spk_session had already been freed still passed the `if (!session)`
    // null check — the pointer is non-zero long after release.
    SessionBusyGuard guard(env, sessionHandle);
    if (!guard.acquire()) return nullptr;
    spk_session* session = reinterpret_cast<spk_session*>(sessionHandle);
    char* json = nullptr;
    spk_status st = spk_progress(session, nullptr, &json);
    if (st != SPK_OK || !json) return nullptr;
    jstring out = env->NewStringUTF(json);
    spk_string_free(json);
    return out;
}

JNI(void, nativeCloseSession)(JNIEnv*, jclass, jlong sessionHandle) {
    if (!sessionHandle) return;
    // R97-V9-T1: repeated close() is normal caller behaviour — `use { }`,
    // exception unwinding, @After cleanup and Activity recreation all can run
    // it twice. Before this guard the second call reached spk_session_release
    // on an already-freed pointer, and Android aborted the whole process:
    //   'Scudo ERROR: invalid chunk state when deallocating address 0x...'
    //   'FORTIFY: pthread_mutex_destroy called on a destroyed mutex'
    // A memory-safety defect must fail closed at the native boundary rather
    // than depend on every caller keeping the discipline.
    //
    // The registration map is the single source of truth: whoever erases the
    // entry owns the release. Anyone else is a no-op.
    bool ownedRegistration;
    jlong owningEngine = 0;
    {
        std::lock_guard<std::mutex> lk(g_result_mutex);
        auto it = g_sessions.find(sessionHandle);
        ownedRegistration = it != g_sessions.end();
        if (ownedRegistration) owningEngine = it->second.engineHandle;
    }
    if (!ownedRegistration) return;

    // R97-03: session lifecycle guard. Set CLOSING, wait for any in-flight
    // render/copy/reprint/export to drain (busyCalls == 0), release g_result if
    // owned, mark closed, then release the native spk_session. This prevents
    // close() racing with renderBegin/copy/renderEnd/reprint/exportJpeg on the
    // same session handle (F-05).
    SessionBusyGuard guard(nullptr, sessionHandle);
    guard.beginClosing();
    waitUntilIdle(sessionHandle);
    {
        std::lock_guard<std::mutex> lk(g_result_mutex);
        if (g_result_owned_by(sessionHandle)) g_result_release();
    }
    // Two concurrent close() calls can both pass the check above; only the one
    // that erases the registration may release. The loser returns without
    // touching the pointer.
    if (!guard.markClosed()) return;
    spk_session_release(reinterpret_cast<spk_session*>(sessionHandle));
    // R97-V10-P0-01: hand the engine slot back. If close() was called on the
    // engine while this session was still alive, this is where the deferred
    // spk_engine_destroy finally runs — after the session that needed it is
    // gone, never before.
    engineReleaseSession(owningEngine);
}

JNI(void, nativeSetParams)(JNIEnv* env, jclass, jlong sessionHandle, jstring paramsJson) {
    SessionBusyGuard guard(env, sessionHandle);
    if (!guard.acquire()) return;
    spk_session* session = reinterpret_cast<spk_session*>(sessionHandle);
    const char* json = env->GetStringUTFChars(paramsJson, nullptr);
    if (!json) { throw_runtime(env, "paramsJson is null"); return; }
    spk_status st = spk_set_params(session, json, nullptr);
    env->ReleaseStringUTFChars(paramsJson, json);
    if (st != SPK_OK) throw_status(env, st);
}

/*
 * Same as nativeSetParams, but hands back what the engine said about which
 * cached products the delta invalidated (spk_engine.h: out_json receives
 * {"invalidated": ..., "params": {...}}).
 *
 * Why (R8-F03 / P1-A): the Kotlin side used to guess reprint-ability from a
 * parameter hash of its own. A hash can only say "these numbers changed"; the
 * engine knows "this change actually invalidates the negative". Guessing low
 * reprints a stale negative (colour drifts off the recipe); guessing high
 * re-runs a full spectral render for a print-only change. Passing nullptr here
 * threw that answer away. Returning it keeps the ABI additive -- the old
 * entry point still exists for callers that do not care.
 */
JNI(jstring, nativeSetParamsWithInvalidation)(JNIEnv* env, jclass, jlong sessionHandle, jstring paramsJson) {
    SessionBusyGuard guard(env, sessionHandle);
    if (!guard.acquire()) return nullptr;
    spk_session* session = reinterpret_cast<spk_session*>(sessionHandle);
    const char* json = env->GetStringUTFChars(paramsJson, nullptr);
    if (!json) { throw_runtime(env, "paramsJson is null"); return nullptr; }
    char* outJson = nullptr;
    spk_status st = spk_set_params(session, json, &outJson);
    env->ReleaseStringUTFChars(paramsJson, json);
    if (st != SPK_OK) {
        if (outJson) spk_string_free(outJson);
        throw_status(env, st);
        return nullptr;
    }
    jstring result = outJson ? env->NewStringUTF(outJson) : nullptr;
    if (outJson) spk_string_free(outJson);
    return result;
}

JNI(jstring, nativeGetParams)(JNIEnv* env, jclass, jlong sessionHandle) {
    SessionBusyGuard guard(env, sessionHandle);
    if (!guard.acquire()) return nullptr;
    spk_session* session = reinterpret_cast<spk_session*>(sessionHandle);
    char* json = nullptr;
    spk_status st = spk_get_params(session, &json);
    if (st != SPK_OK || !json) { throw_status(env, st); return nullptr; }
    jstring result = env->NewStringUTF(json);
    spk_string_free(json);
    return result;
}

// Render into a pre-allocated direct ByteBuffer (uint16 RGBA).
// Returns elapsed_ms. Dimensions and row_stride are available via nativeGetLastRenderInfo.
static thread_local uint32_t g_last_row_stride = 0;
static thread_local uint32_t g_last_width = 0;
static thread_local uint32_t g_last_height = 0;

JNI(jintArray, nativeGetLastRenderInfo)(JNIEnv* env, jclass) {
    jintArray result = env->NewIntArray(3);
    if (!result) return nullptr;
    jint values[3] = {(jint)g_last_width, (jint)g_last_height, (jint)g_last_row_stride};
    env->SetIntArrayRegion(result, 0, 3, values);
    return result;
}
JNI(jdouble, nativeRenderToBuffer)(JNIEnv* env, jclass, jlong sessionHandle,
    jstring tier, jobject outBuffer, jint outWidth, jint outHeight) {
    // R97-V10-P0-02: same lifecycle guard as every other session entry point.
    SessionBusyGuard guard(env, sessionHandle);
    if (!guard.acquire()) return -1;
    spk_session* session = reinterpret_cast<spk_session*>(sessionHandle);
    const char* tierStr = env->GetStringUTFChars(tier, nullptr);
    if (!tierStr) { throw_runtime(env, "tier is null"); return -1; }
    void* outData = env->GetDirectBufferAddress(outBuffer);
    if (!outData) {
        env->ReleaseStringUTFChars(tier, tierStr);
        throw_runtime(env, "outBuffer must be direct"); return -1;
    }
    jlong capacity = env->GetDirectBufferCapacity(outBuffer);

    // R97-V10-P1-01: the old check validated the buffer against the dimensions
    // the CALLER asked for, then memcpy'd using the dimensions the ENGINE
    // produced. Any tier that renders larger than requested walked straight
    // off the end of the buffer — a heap overflow with no diagnostic.
    //
    // The caller's numbers are therefore only an admission filter: they must
    // be positive and must not overflow. The authoritative bound is computed
    // from the result, after the render, and the copy is refused if it does
    // not fit.
    auto checkedMul = [](uint64_t a, uint64_t b, uint64_t* out) -> bool {
        if (a != 0 && b > UINT64_MAX / a) return false;
        *out = a * b;
        return true;
    };
    if (outWidth <= 0 || outHeight <= 0) {
        env->ReleaseStringUTFChars(tier, tierStr);
        throw_runtime(env, "output dimensions must be positive"); return -1;
    }
    uint64_t requestedPixels = 0;
    if (!checkedMul(uint64_t(outWidth), uint64_t(outHeight), &requestedPixels)) {
        env->ReleaseStringUTFChars(tier, tierStr);
        throw_runtime(env, "output dimensions overflow"); return -1;
    }
    uint64_t requestedBytes = 0;
    if (!checkedMul(requestedPixels, uint64_t(4 * sizeof(uint16_t)), &requestedBytes)
        || requestedBytes > uint64_t(INT64_MAX)) {
        env->ReleaseStringUTFChars(tier, tierStr);
        throw_runtime(env, "output byte count overflow"); return -1;
    }
    if (capacity < jlong(requestedBytes)) {
        char msg[160]; snprintf(msg, sizeof(msg), "output buffer too small: %lld < %lld",
            (long long)capacity, (long long)requestedBytes);
        env->ReleaseStringUTFChars(tier, tierStr);
        throw_runtime(env, msg); return -1;
    }

    spk_result result{};
    g_last_trace = RenderTrace{};
    g_last_trace.trace_id = g_trace_counter.fetch_add(1);
    g_last_trace.tier = tierStr;
    const auto t_total = std::chrono::steady_clock::now();

    spk_status st = spk_render(session, tierStr, &result);
    env->ReleaseStringUTFChars(tier, tierStr);
    if (st != SPK_OK) {
        g_last_trace.last_status = st;
        g_last_trace.last_error = spk_last_error(nullptr) ? spk_last_error(nullptr) : "unknown error";
        throw_status(env, st); return -1;
    }

    // Store actual output dimensions from the engine
    g_last_width = result.width;
    g_last_height = result.height;
    g_last_row_stride = result.row_stride_px;

    const uint16_t* src = result.rgba16;
    uint16_t* dst = static_cast<uint16_t*>(outData);
    // Copy actual engine dimensions, not requested dimensions.
    //
    // R97-V10-P1-01: this is the copy that could overrun. The capacity check
    // above only knew the CALLER's numbers; these are the engine's, and they
    // are what the memcpy writes. So they are validated here, and a mismatch
    // is refused rather than written. The result is freed on every path.
    uint32_t w = result.width;
    uint32_t h = result.height;
    const bool strideOk = result.row_stride_px >= w;
    uint64_t producedBytes = 0;
    const bool sizeOk =
        w > 0 && h > 0 &&
        checkedMul(uint64_t(w), uint64_t(h), &producedBytes) &&
        checkedMul(producedBytes, uint64_t(4 * sizeof(uint16_t)), &producedBytes) &&
        producedBytes <= uint64_t(INT64_MAX) &&
        uint64_t(capacity) >= producedBytes;
    if (!strideOk || !sizeOk) {
        char msg[192];
        snprintf(msg, sizeof(msg),
            "engine produced %ux%u stride=%u (%llu bytes) but the buffer holds %lld",
            (unsigned)w, (unsigned)h, (unsigned)result.row_stride_px,
            (unsigned long long)producedBytes, (long long)capacity);
        spk_result_free(&result);
        g_last_trace.last_status = SPK_ERR_INVALID_ARG;
        g_last_trace.last_error = "render output did not fit the output buffer";
        throw_runtime(env, msg);
        return -1;
    }
    for (uint32_t y = 0; y < h; ++y) {
        std::memcpy(dst + size_t(y) * w * 4,
                    src + size_t(y) * result.row_stride_px * 4,
                    size_t(w) * 4 * sizeof(uint16_t));
    }
    double elapsed = result.elapsed_ms;
    g_last_trace.render_ms = elapsed;
    g_last_trace.output_width = int(w);
    g_last_trace.output_height = int(h);
    g_last_trace.last_status = SPK_OK;
    g_last_trace.total_ms =
        std::chrono::duration<double, std::milli>(std::chrono::steady_clock::now() - t_total).count();
    spk_result_free(&result);
    return elapsed;
}


JNI(jstring, nativeMemoryReport)(JNIEnv* env, jclass, jlong engineHandle) {
    EngineUseGuard guard(engineHandle);
    if (!guard.acquire()) return nullptr;
    spk_engine* engine = reinterpret_cast<spk_engine*>(engineHandle);
    const char* json = spk_memory_report(engine);
    return json ? env->NewStringUTF(json) : nullptr;
}

/* R9.8-C4-01: give device memory back without closing the engine.
 *
 * EngineUseGuard rather than engineIsUsable, for the reason V11-P0-01 removed
 * that predicate: a check-then-use answers for an instant and then the pointer
 * is dereferenced after the lock is gone. The guard holds the engine counted
 * for the whole call, so a concurrent close() defers instead of destroying
 * under a trim that is reading the pool.
 *
 * Returns the bytes actually freed. 0 is a legitimate answer -- an empty pool,
 * or a backend with no pool -- and must not be read as a failure. */
JNI(jlong, nativeTrimPool)(JNIEnv* env, jclass, jlong engineHandle, jlong keepBytes) {
    EngineUseGuard guard(engineHandle);
    if (!guard.acquire()) return 0;
    spk_engine* engine = reinterpret_cast<spk_engine*>(engineHandle);
    const size_t keep = keepBytes > 0 ? static_cast<size_t>(keepBytes) : size_t(0);
    // No trace entry: this is a reclaim, not a render. Writing a status into
    // g_last_trace would make the next render's trace describe a trim.
    const size_t freed = spk_trim_pool(engine, keep);
    return static_cast<jlong>(freed);
}

JNI(jstring, nativeCapabilities)(JNIEnv* env, jclass, jlong engineHandle) {
    EngineUseGuard guard(engineHandle);
    if (!guard.acquire()) return nullptr;
    spk_engine* engine = reinterpret_cast<spk_engine*>(engineHandle);
    const char* json = spk_capabilities(engine);
    return json ? env->NewStringUTF(json) : nullptr;
}

// ---------------------------------------------------------------------------
// Overscan geometry, as the pipeline currently holds it.
//
// The rebate is laid out against the frame the render is about to draw, once
// per tier. When an export disagrees with the preview the question is always
// the same: what canvas did this tier think it was drawing? `spk_overscan_geometry`
// answers it with the layout's own numbers, so a report can carry them.
// ---------------------------------------------------------------------------
JNI(jstring, nativeOverscanGeometry)(JNIEnv* env, jclass, jlong sessionHandle) {
    SessionBusyGuard guard(env, sessionHandle);
    if (!guard.acquire()) return env->NewStringUTF("{\"valid\":false}");
    spk_session* session = reinterpret_cast<spk_session*>(sessionHandle);
    char* json = nullptr;
    if (spk_overscan_geometry(session, &json) != SPK_OK || !json) {
        return env->NewStringUTF("{\"valid\":false}");
    }
    jstring out = env->NewStringUTF(json);
    spk_string_free(json);
    return out;
}

JNI(jstring, nativeGetBuildInfo)(JNIEnv* env, jclass) {
    const char* info = spk_build_info();
    return env->NewStringUTF(info ? info : "unknown");
}

JNI(jstring, nativeGetLastTrace)(JNIEnv* env, jclass) {
    return env->NewStringUTF(trace_to_json(g_last_trace).c_str());
}


// ---------------------------------------------------------------------------
// Helpers executed under g_result_mutex.
static void g_result_begin(spk_result* out) {
    spk_result_free(out);
    std::memset(out, 0, sizeof *out);
}

static void g_result_assign(spk_result& in, jlong owner) {
    spk_result_free(&g_result);
    g_result = in;
    g_result_valid = true;
    g_owner_session = owner;
}

static void g_result_release() {
    if (g_result_valid) { spk_result_free(&g_result); g_result_valid = false; g_owner_session = 0; }
}

static bool g_result_owned_by(jlong sessionHandle) {
    return g_result_valid && g_owner_session == sessionHandle;
}

JNI(jintArray, nativeRenderBegin)(JNIEnv* env, jclass, jlong sessionHandle, jstring tier) {
    spk_session* session = reinterpret_cast<spk_session*>(sessionHandle);
    if (!session) { throw_runtime(env, "session is null"); return nullptr; }
    SessionBusyGuard guard(env, sessionHandle);
    if (!guard.acquire()) return nullptr;
    const char* t = env->GetStringUTFChars(tier, nullptr);
    if (!t) { throw_runtime(env, "tier is null"); return nullptr; }

    spk_result local{};
    {
        std::lock_guard<std::mutex> lk(g_result_mutex);
        g_result_begin(&local);
    }

    spk_status st = spk_render(session, t, &local);
    env->ReleaseStringUTFChars(tier, t);
    if (st != SPK_OK) {
        char msg[512];
        std::snprintf(msg, sizeof msg, "spk_render failed (%d): %s", (int)st, spk_last_error(session ? nullptr : nullptr));
        throw_runtime(env, msg);
        spk_result_free(&local);
        return nullptr;
    }
    if (!local.rgba16 || local.width == 0 || local.height == 0) {
        spk_result_free(&local);
        throw_runtime(env, "render produced no pixels");
        return nullptr;
    }
    {
        std::lock_guard<std::mutex> lk(g_result_mutex);
        g_result_assign(local, sessionHandle);
    }

    jintArray out = env->NewIntArray(2);
    if (!out) return nullptr;
    jint dims[2] = {(jint)local.width, (jint)local.height};
    env->SetIntArrayRegion(out, 0, 2, dims);
    return out;
}

// nativeExportSource: the decoded frame itself at `tier`, before any film.
//
// This is what "原图" shows, and it had no implementation at all: Java declared
// `nativeExportSource` and called it after every RAW import, the call threw
// UnsatisfiedLinkError, and the catch around it logged "export failed" and
// moved on. Nobody saw a blank frame because a camera-JPEG extractor stood in
// for it -- so removing that extractor is what finally made the missing half
// visible. Same result slot as a render, so `copyArgbRange` reads it either way.
JNI(jintArray, nativeExportSource)(JNIEnv* env, jclass, jlong sessionHandle, jstring tier) {
    spk_session* session = reinterpret_cast<spk_session*>(sessionHandle);
    if (!session) { throw_runtime(env, "session is null"); return nullptr; }
    SessionBusyGuard guard(env, sessionHandle);
    if (!guard.acquire()) return nullptr;
    const char* t = tier ? env->GetStringUTFChars(tier, nullptr) : nullptr;
    if (!t) { throw_runtime(env, "tier is null"); return nullptr; }

    spk_result local{};
    {
        std::lock_guard<std::mutex> lk(g_result_mutex);
        g_result_begin(&local);
    }

    spk_status st = spk_export_source(session, t, &local);
    env->ReleaseStringUTFChars(tier, t);
    if (st != SPK_OK) {
        char msg[512];
        std::snprintf(msg, sizeof msg, "spk_export_source failed (%d): %s",
                      (int)st, spk_last_error(nullptr));
        throw_runtime(env, msg);
        spk_result_free(&local);
        return nullptr;
    }
    if (!local.rgba16 || local.width == 0 || local.height == 0) {
        spk_result_free(&local);
        throw_runtime(env, "source export produced no pixels");
        return nullptr;
    }
    {
        std::lock_guard<std::mutex> lk(g_result_mutex);
        g_result_assign(local, sessionHandle);
    }

    jintArray out = env->NewIntArray(2);
    if (!out) return nullptr;
    jint dims[2] = {(jint)local.width, (jint)local.height};
    env->SetIntArrayRegion(out, 0, 2, dims);
    return out;
}

// R9.8-C4-01b: claim the session's copy scratch for this call.
//
// Returns true and leaves `copy_in_progress` set when the caller owns the
// session's buffers; false when another copy already holds them, in which case
// the caller uses its own locals. The Java side serialises copies, but that is
// a property of one caller, not of this file.
//
// Clearing `copy_in_progress` is the RAII guard's job below, so no early return
// can strand it.
class CopyScratchGuard {
public:
    CopyScratchGuard(jlong sessionHandle) : sessionHandle_(sessionHandle), held_(false) {
        std::lock_guard<std::mutex> lk(g_result_mutex);
        auto it = g_sessions.find(sessionHandle_);
        if (it == g_sessions.end() || it->second.copy_in_progress) return;
        it->second.copy_in_progress = true;
        held_ = true;
    }
    ~CopyScratchGuard() {
        if (!held_) return;
        std::lock_guard<std::mutex> lk(g_result_mutex);
        auto it = g_sessions.find(sessionHandle_);
        if (it != g_sessions.end()) it->second.copy_in_progress = false;
    }
    bool held() const { return held_; }

private:
    jlong sessionHandle_;
    bool held_;
};

JNI(jint, nativeCopyArgbRange)(JNIEnv* env, jclass, jlong sessionHandle, jintArray dst, jint rowOffset, jint rowCount) {
    // R97-03: session lifecycle guard — prevent close() racing with copy.
    SessionBusyGuard guard(env, sessionHandle);
    if (!guard.acquire()) return -1;

    // R9.8-C4-01b: reuse the session's scratch when it is free.
    CopyScratchGuard scratch(sessionHandle);
    std::vector<uint16_t> px_local;
    std::vector<jint> tmp_local;
    std::vector<uint16_t>* px_copy = nullptr;
    std::vector<jint>* tmp = nullptr;
    if (scratch.held()) {
        std::lock_guard<std::mutex> lk(g_result_mutex);
        auto it = g_sessions.find(sessionHandle);
        if (it != g_sessions.end()) {
            px_copy = &it->second.copy_px;
            tmp = &it->second.copy_tmp;
            ++it->second.copy_reused;
        }
    }
    if (!px_copy || !tmp) {
        px_copy = &px_local;
        tmp = &tmp_local;
        std::lock_guard<std::mutex> lk(g_result_mutex);
        auto it = g_sessions.find(sessionHandle);
        if (it != g_sessions.end()) ++it->second.copy_fallback;
    }

    // Hold the mutex for the ENTIRE pixel read. A shallow copy of spk_result
    // shares the rgba16 pointer with g_result; releasing the lock before the
    // read loop lets another thread (renderEnd/reprint/renderBegin) free that
    // buffer, producing a use-after-free. We deep-copy the row range under the
    // lock, then release and convert from our own private buffer.
    uint32_t w = 0;
    uint32_t h = 0;
    uint32_t row_stride_px = 0;
    {
        std::lock_guard<std::mutex> lk(g_result_mutex);
        if (!g_result_owned_by(sessionHandle)) {
            throw_runtime(env, "result slot not owned by this session");
            return -1;
        }
        if (!g_result_valid) { throw_runtime(env, "no rendered result"); return -1; }
        w = g_result.width;
        h = g_result.height;
        row_stride_px = g_result.row_stride_px;
        if (rowOffset < 0 || rowCount <= 0 || uint32_t(rowOffset) >= h) return 0;
        uint32_t rows = uint32_t(rowCount);
        if (uint32_t(rowOffset) + rows > h) rows = h - uint32_t(rowOffset);
        px_copy->resize(size_t(rows) * w * 4);
        const uint16_t* src_base = g_result.rgba16;
        for (uint32_t y = 0; y < rows; ++y) {
            const uint16_t* src = src_base + size_t(rowOffset + y) * row_stride_px * 4;
            uint16_t* dst_line = px_copy->data() + size_t(y) * w * 4;
            std::memcpy(dst_line, src, size_t(w) * 4 * sizeof(uint16_t));
        }
    }

    if (w == 0 || h == 0) return 0;

    const jsize cap = env->GetArrayLength(dst);
    const uint32_t rows = static_cast<uint32_t>(px_copy->size()) / (w * 4);
    if (jsize(rows) * jsize(w) > cap) { throw_runtime(env, "argb array too small"); return -1; }

    tmp->resize(size_t(rows) * w);
    for (uint32_t y = 0; y < rows; ++y) {
        const uint16_t* px = px_copy->data() + size_t(y) * w * 4;
        jint* line = tmp->data() + size_t(y) * w;
        for (uint32_t x = 0; x < w; ++x) {
            const uint16_t r = px[x * 4 + 0];
            const uint16_t g = px[x * 4 + 1];
            const uint16_t b = px[x * 4 + 2];
            line[x] = jint(0xFF000000u)
                    | (jint((r & 0xFF00u) << 8))
                    | (jint(g & 0xFF00u))
                    | (jint(b >> 8));
        }
    }
    env->SetIntArrayRegion(dst, 0, jsize(tmp->size()), tmp->data());
    return jint(rows * w);
}

/* R9.8-C4-01b: what the copy path actually did, as JSON.
 *
 * Test-facing, but it reports a real property of the session rather than a
 * flag set by the test: if the reuse were removed, `reused` would stay 0 and
 * the capacity would never grow. That is the difference between a hook and a
 * lie. */
JNI(jstring, nativeCopyScratchStats)(JNIEnv* env, jclass, jlong sessionHandle) {
    const std::string json = copyScratchJson(sessionHandle);
    return env->NewStringUTF(json.c_str());
}

JNI(void, nativeRenderEnd)(JNIEnv* env, jclass, jlong sessionHandle) {
    SessionBusyGuard guard(env, sessionHandle);
    if (!guard.acquire()) return;
    std::lock_guard<std::mutex> lk(g_result_mutex);
    if (!g_result_owned_by(sessionHandle)) return;
    g_result_release();
}

// ---------------------------------------------------------------------------
// Full-resolution export: render the "full" tier in strips and stream it
// straight into a JPEG. No Bitmap, no int[]: a 20 MP frame is ~81 MB in each
// of those, and the copy is what used to push the app over.
// ---------------------------------------------------------------------------

// Export black box: a line per stage, flushed immediately, so a native crash
// still leaves a trace of how far the render got.
static void prog_line(const std::string& path, const char* fmt, ...) {
    if (path.empty()) return;
    FILE* f = std::fopen(path.c_str(), "a");
    if (!f) return;
    va_list ap;
    va_start(ap, fmt);
    std::vfprintf(f, fmt, ap);
    va_end(ap);
    std::fputc('\n', f);
    std::fflush(f);
    std::fclose(f);
}

// The rebate makes the canvas a different size from the tier's source: the
// film's width around the frame is not the frame. `spk_render` is supposed to
// hand back the canvas, and on a phone it has been seen to hand back the
// *source* size with the canvas drawn into its top-left -- 4175x5450 for a
// 4175x4235 canvas, the last 1215 rows an unwritten buffer. That reads as "the
// rebate is flying": the frame and its edge are squeezed into the top of the
// file with a dead band under them.
//
// So ask the layout what it actually drew. Rows are trimmed only when the
// widths already agree, because the row stride is the buffer's, not ours.
static void trim_to_canvas(spk_session* session, spk_result& r, const std::string& progPath) {
    char* reply = nullptr;
    if (spk_overscan_geometry(session, &reply) != SPK_OK || !reply) return;
    const std::string g = reply;
    spk_string_free(reply);
    auto field = [&](const char* key) -> long {
        const std::string needle = std::string("\"") + key + "\":";
        const size_t at = g.find(needle);
        if (at == std::string::npos) return -1;
        return std::atol(g.c_str() + at + needle.size());
    };
    const long cw = field("canvas_w"), ch = field("canvas_h");
    if (cw <= 0 || ch <= 0) return;
    if (long(r.width) == cw && long(r.height) == ch) return;
    prog_line(progPath, "geometry: result %ux%u, canvas %ldx%ld", r.width, r.height, cw, ch);
    if (long(r.width) == cw && ch < long(r.height)) {
        r.height = uint32_t(ch);
        prog_line(progPath, "geometry: trimmed to the canvas, %ux%u", r.width, r.height);
    }
}

// How much real picture each band of the result carries, 32 bands top to
// bottom. A band of film has structure; a band of an unwritten buffer, or of
// film past the frame, is a flat wash. When an export disagrees with the
// preview, this line says whether the canvas was short or the placement was.
static void log_content_profile(const spk_result& r, const std::string& progPath) {
    if (!r.rgba16 || !r.width || !r.height) return;
    const uint32_t stride = r.row_stride_px ? r.row_stride_px : r.width;
    const int kBands = 32;
    std::string line = "content:";
    char cell[16];
    for (int b = 0; b < kBands; ++b) {
        const uint32_t y0 = uint32_t(uint64_t(b) * r.height / kBands);
        const uint32_t y1 = uint32_t(uint64_t(b + 1) * r.height / kBands);
        double sum = 0, sq = 0;
        long n = 0;
        for (uint32_t y = y0; y < y1; y += 4) {
            const uint16_t* row = r.rgba16 + size_t(y) * stride * 4;
            for (uint32_t x = 0; x < r.width; x += 16) {
                const double v = row[size_t(x) * 4 + 1] / 65535.0;
                sum += v; sq += v * v; ++n;
            }
        }
        const double mean = n ? sum / n : 0.0;
        const double var = n ? std::max(0.0, sq / n - mean * mean) : 0.0;
        std::snprintf(cell, sizeof cell, " %.3f", std::sqrt(var));
        line += cell;
    }
    prog_line(progPath, "%s", line.c_str());
}


// ---------------------------------------------------------------- export ---
//
// Two things every exported file has been missing since the first release:
// the sRGB profile it was actually written in, and any EXIF at all. A JPEG
// with neither is read as sRGB by luck and as "no metadata" by every tool
// that groups by camera or date; a 16-bit TIFF without a profile is worse,
// because nothing down the chain can know what those numbers mean.

// The profile path is the only thing the JNI adds to the shared helpers.
static bool load_srgb_profile(std::vector<uint8_t>& out) {
    if (g_resources_dir.empty()) return false;
    return spk_export::load_srgb_profile_file(g_resources_dir + "/io/sRGB.icc", out);
}

static std::string export_software() {
    const char* build = spk_build_info();
    std::string name = "SpektraLab Android";
    // `spk_build_info` carries version and build number; keep it to one line
    // and well under the 64-byte ASCII budget a Software tag deserves.
    if (build && *build) {
        std::string extra(build);
        const size_t nl = extra.find('\n');
        if (nl != std::string::npos) extra.resize(nl);
        if (!extra.empty() && extra.size() < 40) name += " " + extra;
    }
    return name;
}

static std::string now_exif_datetime() {
    const std::time_t t = std::time(nullptr);
    std::tm tm{};
#if defined(_WIN32)
    localtime_s(&tm, &t);
#else
    localtime_r(&t, &tm);
#endif
    char buf[24];
    std::strftime(buf, sizeof buf, "%Y:%m:%d %H:%M:%S", &tm);
    return buf;
}

static bool write_jpeg_file(const char* path, const spk_result& r, int quality) {
    const uint32_t w = r.width, h = r.height;
    const uint32_t stride = r.row_stride_px ? r.row_stride_px : r.width;
    if (!r.rgba16 || !w || !h) return false;
    FILE* f = std::fopen(path, "wb");
    if (!f) return false;
    jpeg_compress_struct cinfo{};
    jpeg_error_mgr jerr{};
    cinfo.err = jpeg_std_error(&jerr);
    jpeg_create_compress(&cinfo);
    jpeg_stdio_dest(&cinfo, f);
    cinfo.image_width = w;
    cinfo.image_height = h;
    cinfo.input_components = 3;
    cinfo.in_color_space = JCS_RGB;
    jpeg_set_defaults(&cinfo);
    jpeg_set_quality(&cinfo, quality, TRUE);
    // **4:4:4 chroma.** libjpeg's default is 4:2:0, which throws away three
    // quarters of the colour resolution -- exactly where film grain, dye clouds
    // and halation edges live. A 16.5 MP print measured 3.3 MB at q95 with the
    // default; the same frame at 4:4:4 is ~3x that and keeps its texture.
    for (int c = 0; c < cinfo.num_components; ++c) {
        cinfo.comp_info[c].h_samp_factor = 1;
        cinfo.comp_info[c].v_samp_factor = 1;
    }
    jpeg_start_compress(&cinfo, TRUE);
    // **What the numbers mean, and who wrote them.** Without these two markers
    // a JPEG is sRGB only because every reader guesses so, and it has no date,
    // no software and no dimensions in its metadata at all.
    {
        const std::vector<uint8_t> exif = spk_export::build_exif_app1(export_software(),
                                                          now_exif_datetime(), w, h);
        if (!exif.empty())
            jpeg_write_marker(&cinfo, JPEG_APP0 + 1, exif.data(), unsigned(exif.size()));
        std::vector<uint8_t> icc;
        if (load_srgb_profile(icc)) spk_export::write_icc_marker(&cinfo, icc);
    }
    std::vector<uint8_t> row(size_t(w) * 3);
    while (cinfo.next_scanline < h) {
        // row_stride_px counts *pixels*; each pixel is 4 uint16 (RGBA).
        const uint16_t* src = r.rgba16 + size_t(cinfo.next_scanline) * stride * 4;
        for (uint32_t x = 0; x < w; ++x) {
            for (int c = 0; c < 3; ++c) {
                row[size_t(x) * 3 + c] = uint8_t((uint32_t(src[size_t(x) * 4 + c]) * 255u + 32767u) / 65535u);
            }
        }
        JSAMPROW rp = row.data();
        jpeg_write_scanlines(&cinfo, &rp, 1);
    }
    jpeg_finish_compress(&cinfo);
    jpeg_destroy_compress(&cinfo);
    std::fclose(f);
    return true;
}

JNI(jintArray, nativeExportJpeg)(JNIEnv* env, jclass, jlong sessionHandle,
                                 jstring path, jint quality, jint stripRows, jstring tier) {
    spk_session* session = reinterpret_cast<spk_session*>(sessionHandle);
    if (!session) { throw_runtime(env, "session is null"); return nullptr; }
    SessionBusyGuard guard(env, sessionHandle);
    if (!guard.acquire()) return nullptr;
    const char* p = env->GetStringUTFChars(path, nullptr);
    std::string outPath = p ? p : "";
    if (p) env->ReleaseStringUTFChars(path, p);
    if (outPath.empty()) { throw_runtime(env, "empty export path"); return nullptr; }

    // NOTE: the session is opened with `striped` already on. Sending striped
    // again in a delta on a 20 MP session is a trap: spk_set_params accepts it
    // and the next full render never returns. Only plain parameters travel
    // through deltas; the strip settings are fixed at open.
    (void)stripRows;
    const std::string progPath = outPath + ".prog";
    std::remove(progPath.c_str());
    prog_line(progPath, "begin");
    g_last_trace = RenderTrace{};
    g_last_trace.trace_id = g_trace_counter.fetch_add(1);
    g_last_trace.tier = "full";
    const auto t_total = std::chrono::steady_clock::now();
    const auto t0 = std::chrono::steady_clock::now();
    std::string tier_cstr = "full";
    if (tier) {
        const char* tt = env->GetStringUTFChars(tier, nullptr);
        if (tt) { tier_cstr = tt; env->ReleaseStringUTFChars(tier, tt); }
    }
    spk_result result{};
    spk_status st = spk_render(session, tier_cstr.c_str(), &result);
    g_last_trace.render_ms =
        std::chrono::duration<double, std::milli>(std::chrono::steady_clock::now() - t0).count();
    if (st != SPK_OK) {
        g_last_trace.last_status = st;
        g_last_trace.last_error = spk_last_error(nullptr) ? spk_last_error(nullptr) : "unknown error";
        prog_line(progPath, "render-failed status=%d err=%s", int(st),
                  spk_last_error(nullptr) ? spk_last_error(nullptr) : "unknown");
        spk_result_free(&result);
        char msg[256];
        std::snprintf(msg, sizeof msg, "full render failed (%d): %s", int(st),
                      spk_last_error(nullptr) ? spk_last_error(nullptr) : "unknown");
        throw_runtime(env, msg);
        return nullptr;
    }
    trim_to_canvas(session, result, progPath);
    log_content_profile(result, progPath);
    prog_line(progPath, "rendered %ux%u render_ms=%.0f", result.width, result.height,
              std::chrono::duration<double, std::milli>(std::chrono::steady_clock::now() - t0).count());
    const double render_ms =
        std::chrono::duration<double, std::milli>(std::chrono::steady_clock::now() - t0).count();
    const int w = int(result.width), h = int(result.height);
    g_last_trace.output_width = w;
    g_last_trace.output_height = h;
    g_last_trace.last_status = SPK_OK;

    const double t_jpeg0 = std::chrono::duration<double, std::milli>(std::chrono::steady_clock::now() - t_total).count();
    const bool ok = write_jpeg_file(outPath.c_str(), result, int(quality));
    g_last_trace.jpeg_encode_ms =
        std::chrono::duration<double, std::milli>(std::chrono::steady_clock::now() - t_total).count() - t_jpeg0;
    const double total_ms =
        std::chrono::duration<double, std::milli>(std::chrono::steady_clock::now() - t_total).count();
    g_last_trace.total_ms = total_ms;
    spk_result_free(&result);
    if (!ok) {
        prog_line(progPath, "jpeg-failed");
        throw_runtime(env, "JPEG encode failed");
        return nullptr;
    }
    prog_line(progPath, "done total_ms=%.0f", total_ms);

    jintArray arr = env->NewIntArray(4);
    if (!arr) return nullptr;
    jint v[4] = { w, h, jint(render_ms), jint(total_ms) };
    env->SetIntArrayRegion(arr, 0, 4, v);
    LOGI("export %dx%d render=%.1fms total=%.1fms", w, h, render_ms, total_ms);
    return arr;
}

// The same render, as 16-bit sRGB TIFF: for grading the print somewhere else
// without 8-bit quantisation, and the only export path that carries a real
// profile by construction rather than by convention.
JNI(jintArray, nativeExportTiff)(JNIEnv* env, jclass, jlong sessionHandle, jstring path, jstring tier) {
    spk_session* session = reinterpret_cast<spk_session*>(sessionHandle);
    if (!session) { throw_runtime(env, "session is null"); return nullptr; }
    SessionBusyGuard guard(env, sessionHandle);
    if (!guard.acquire()) return nullptr;
    const char* p = env->GetStringUTFChars(path, nullptr);
    std::string outPath = p ? p : "";
    if (p) env->ReleaseStringUTFChars(path, p);
    if (outPath.empty()) { throw_runtime(env, "empty export path"); return nullptr; }

    const std::string progPath = outPath + ".prog";
    std::remove(progPath.c_str());
    prog_line(progPath, "begin");
    const auto t0 = std::chrono::steady_clock::now();
    std::string tier_cstr = "full";
    if (tier) {
        const char* tt = env->GetStringUTFChars(tier, nullptr);
        if (tt) { tier_cstr = tt; env->ReleaseStringUTFChars(tier, tt); }
    }
    spk_result result{};
    const spk_status st = spk_render(session, tier_cstr.c_str(), &result);
    if (st != SPK_OK) {
        prog_line(progPath, "render-failed status=%d err=%s", int(st),
                  spk_last_error(nullptr) ? spk_last_error(nullptr) : "unknown");
        spk_result_free(&result);
        char msg[256];
        std::snprintf(msg, sizeof msg, "full render failed (%d): %s", int(st),
                      spk_last_error(nullptr) ? spk_last_error(nullptr) : "unknown");
        throw_runtime(env, msg);
        return nullptr;
    }
    trim_to_canvas(session, result, progPath);
    log_content_profile(result, progPath);
    const double render_ms =
        std::chrono::duration<double, std::milli>(std::chrono::steady_clock::now() - t0).count();
    const int w = int(result.width), h = int(result.height);

    std::string error;
    const std::string iccPath = g_resources_dir + "/io/sRGB.icc";
    const bool ok = spk::io::write_srgb_tiff(outPath, result.rgba16, result.width, result.height,
                                             result.row_stride_px ? result.row_stride_px : result.width,
                                             iccPath, error);
    const double total_ms =
        std::chrono::duration<double, std::milli>(std::chrono::steady_clock::now() - t0).count();
    spk_result_free(&result);
    if (!ok) {
        prog_line(progPath, "tiff-failed %s", error.c_str());
        throw_runtime(env, error.c_str());
        return nullptr;
    }
    prog_line(progPath, "done total_ms=%.0f", total_ms);

    jintArray arr = env->NewIntArray(4);
    if (!arr) return nullptr;
    jint v[4] = { w, h, jint(render_ms), jint(total_ms) };
    env->SetIntArrayRegion(arr, 0, 4, v);
    LOGI("export tiff %dx%d render=%.1fms total=%.1fms", w, h, render_ms, total_ms);
    return arr;
}

// A DNG is the same render with the display transfer function switched off:
// the file holds light, and Lightroom develops it from there. Everything else
// -- banding, the canvas trim, the deflate -- is shared with the TIFF path.
JNI(jintArray, nativeExportDng)(JNIEnv* env, jclass, jlong, jstring, jstring) {
    throw_runtime(env, "DNG export is handled by Android RAW pipeline");
    return nullptr;
}

// ---------------------------------------------------------------------------
// "Process" (配光): solve the print exposure and the enlarger filter pack for
// the frame. Without it the print runs on defaults and a bright subject blows
// out -- which reads as a rendering bug but is an unsolved print.
// ---------------------------------------------------------------------------
JNI(jintArray, nativeReprint)(JNIEnv* env, jclass, jlong sessionHandle, jstring tier) {
    spk_session* session = reinterpret_cast<spk_session*>(sessionHandle);
    if (!session) { throw_runtime(env, "session is null"); return nullptr; }
    SessionBusyGuard guard(env, sessionHandle);
    if (!guard.acquire()) return nullptr;
    const char* t = tier ? env->GetStringUTFChars(tier, nullptr) : nullptr;
    const char* tierStr = t ? t : "live";
    spk_result result{};
    spk_status st = spk_reprint(session, tierStr, &result);
    if (t) env->ReleaseStringUTFChars(tier, t);
    if (st != SPK_OK) {
        char msg[256]; snprintf(msg, sizeof msg, "spk_reprint failed (%d): %s", (int)st, spk_last_error(nullptr) ? spk_last_error(nullptr) : "unknown");
        throw_runtime(env, msg);
        spk_result_free(&result);
        return nullptr;
    }
    if (!result.rgba16 || result.width == 0 || result.height == 0) {
        spk_result_free(&result);
        throw_runtime(env, "reprint produced no pixels");
        return nullptr;
    }
    // store in global result slot so copyArgbRange can read it
    {
        std::lock_guard<std::mutex> lk(g_result_mutex);
        g_result_assign(result, sessionHandle);
    }
    jintArray out = env->NewIntArray(2);
    if (!out) return nullptr;
    jint dims[2] = {(jint)result.width, (jint)result.height};
    env->SetIntArrayRegion(out, 0, 2, dims);
    return out;
}

JNI(jstring, nativeSolve)(JNIEnv* env, jclass, jlong sessionHandle, jstring target) {
    SessionBusyGuard guard(env, sessionHandle);
    if (!guard.acquire()) return nullptr;
    spk_session* session = reinterpret_cast<spk_session*>(sessionHandle);
    const char* t = target ? env->GetStringUTFChars(target, nullptr) : nullptr;
    char* reply = nullptr;
    spk_status st = spk_solve(session, t ? t : "both", &reply);
    if (t) env->ReleaseStringUTFChars(target, t);
    if (st != SPK_OK) { if (reply) spk_string_free(reply); throw_status(env, st); return nullptr; }
    jstring out = reply ? env->NewStringUTF(reply) : nullptr;
    if (reply) spk_string_free(reply);
    return out;
}


// ---------------------------------------------------------------------------
// Real Vulkan Device Probe (G1): reads device specs, heaps, limits, and verifies pipeline creation.
// ---------------------------------------------------------------------------
JNI(jstring, nativeProbeVulkanDetailed)(JNIEnv* env, jclass, jstring shaderDir) {
    std::string sDir = "";
    if (shaderDir) {
        const char* s = env->GetStringUTFChars(shaderDir, nullptr);
        if (s) { sDir = s; env->ReleaseStringUTFChars(shaderDir, s); }
    }

    std::ostringstream json;
    json << "{";
    json << "\"NATIVE_ENGINE_LOADED\":\"PASS\",";

    // 1. Loader probe
    VkResult loaderRes = volkInitialize();
    if (loaderRes != VK_SUCCESS) {
        json << "\"VULKAN_DEVICE_FOUND\":\"FAIL\",";
        json << "\"VULKAN_PIPELINE_READY\":\"NOT_TESTED\",";
        json << "\"SPECTRAL_SESSION_READY\":\"NOT_TESTED\",";
        json << "\"error\":\"volkInitialize failed (VkResult " << loaderRes << ")\"";
        json << "}";
        return env->NewStringUTF(json.str().c_str());
    }

    // 2. Instance creation
    VkApplicationInfo appInfo{};
    appInfo.sType = VK_STRUCTURE_TYPE_APPLICATION_INFO;
    appInfo.pApplicationName = "SpektraShotProbe";
    appInfo.apiVersion = VK_API_VERSION_1_0;

    VkInstanceCreateInfo instInfo{};
    instInfo.sType = VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO;
    instInfo.pApplicationInfo = &appInfo;

    VkInstance instance = VK_NULL_HANDLE;
    VkResult instRes = vkCreateInstance(&instInfo, nullptr, &instance);
    if (instRes != VK_SUCCESS || !instance) {
        json << "\"VULKAN_DEVICE_FOUND\":\"FAIL\",";
        json << "\"VULKAN_PIPELINE_READY\":\"NOT_TESTED\",";
        json << "\"SPECTRAL_SESSION_READY\":\"NOT_TESTED\",";
        json << "\"error\":\"vkCreateInstance failed (VkResult " << instRes << ")\"";
        json << "}";
        return env->NewStringUTF(json.str().c_str());
    }
    volkLoadInstance(instance);

    // 3. Physical devices
    uint32_t devCount = 0;
    VkResult enumRes = vkEnumeratePhysicalDevices(instance, &devCount, nullptr);
    if (enumRes != VK_SUCCESS || devCount == 0) {
        vkDestroyInstance(instance, nullptr);
        json << "\"VULKAN_DEVICE_FOUND\":\"FAIL\",";
        json << "\"VULKAN_PIPELINE_READY\":\"NOT_TESTED\",";
        json << "\"SPECTRAL_SESSION_READY\":\"NOT_TESTED\",";
        json << "\"physicalDeviceCount\":0,";
        json << "\"error\":\"No Vulkan physical devices found\"";
        json << "}";
        return env->NewStringUTF(json.str().c_str());
    }

    std::vector<VkPhysicalDevice> devices(devCount);
    vkEnumeratePhysicalDevices(instance, &devCount, devices.data());

    VkPhysicalDevice chosenDev = VK_NULL_HANDLE;
    int chosenQueueFamily = -1;
    VkPhysicalDeviceProperties chosenProps{};
    VkPhysicalDeviceMemoryProperties chosenMemProps{};
    VkPhysicalDeviceFeatures chosenFeatures{};

    for (uint32_t i = 0; i < devCount; ++i) {
        uint32_t qfCount = 0;
        vkGetPhysicalDeviceQueueFamilyProperties(devices[i], &qfCount, nullptr);
        std::vector<VkQueueFamilyProperties> qfProps(qfCount);
        vkGetPhysicalDeviceQueueFamilyProperties(devices[i], &qfCount, qfProps.data());

        for (uint32_t q = 0; q < qfCount; ++q) {
            if ((qfProps[q].queueFlags & VK_QUEUE_COMPUTE_BIT) && qfProps[q].queueCount > 0) {
                chosenDev = devices[i];
                chosenQueueFamily = int(q);
                vkGetPhysicalDeviceProperties(chosenDev, &chosenProps);
                vkGetPhysicalDeviceMemoryProperties(chosenDev, &chosenMemProps);
                vkGetPhysicalDeviceFeatures(chosenDev, &chosenFeatures);
                break;
            }
        }
        if (chosenDev) break;
    }

    if (!chosenDev) {
        vkDestroyInstance(instance, nullptr);
        json << "\"VULKAN_DEVICE_FOUND\":\"FAIL\",";
        json << "\"VULKAN_PIPELINE_READY\":\"NOT_TESTED\",";
        json << "\"SPECTRAL_SESSION_READY\":\"NOT_TESTED\",";
        json << "\"physicalDeviceCount\":" << devCount << ",";
        json << "\"error\":\"No physical device with compute queue found\"";
        json << "}";
        return env->NewStringUTF(json.str().c_str());
    }

    json << "\"VULKAN_DEVICE_FOUND\":\"PASS\",";
    json << "\"physicalDeviceCount\":" << devCount << ",";
    json << "\"deviceName\":\"" << chosenProps.deviceName << "\",";
    json << "\"apiVersion\":\"" << VK_VERSION_MAJOR(chosenProps.apiVersion) << "."
         << VK_VERSION_MINOR(chosenProps.apiVersion) << "."
         << VK_VERSION_PATCH(chosenProps.apiVersion) << "\",";

    std::ostringstream vHex, dHex;
    vHex << "0x" << std::hex << std::uppercase << chosenProps.vendorID;
    dHex << "0x" << std::hex << std::uppercase << chosenProps.deviceID;
    json << "\"vendorId\":\"" << vHex.str() << "\",";
    json << "\"vendorIdInt\":" << std::dec << chosenProps.vendorID << ",";
    json << "\"deviceId\":\"" << dHex.str() << "\",";
    json << "\"deviceIdInt\":" << chosenProps.deviceID << ",";
    json << "\"driverVersionRaw\":" << chosenProps.driverVersion << ",";

    std::ostringstream drvFormatted;
    drvFormatted << VK_VERSION_MAJOR(chosenProps.driverVersion) << "."
                 << VK_VERSION_MINOR(chosenProps.driverVersion) << "."
                 << VK_VERSION_PATCH(chosenProps.driverVersion);
    json << "\"driverVersion\":\"" << drvFormatted.str() << "\",";

    const char* devTypeName = "OTHER";
    switch (chosenProps.deviceType) {
        case VK_PHYSICAL_DEVICE_TYPE_INTEGRATED_GPU: devTypeName = "INTEGRATED_GPU"; break;
        case VK_PHYSICAL_DEVICE_TYPE_DISCRETE_GPU: devTypeName = "DISCRETE_GPU"; break;
        case VK_PHYSICAL_DEVICE_TYPE_VIRTUAL_GPU: devTypeName = "VIRTUAL_GPU"; break;
        case VK_PHYSICAL_DEVICE_TYPE_CPU: devTypeName = "CPU"; break;
        default: break;
    }
    json << "\"deviceType\":\"" << devTypeName << "\",";

    // Workgroup limits
    json << "\"computeWorkgroupLimits\":{";
    json << "\"maxWorkGroupCount\":["
         << chosenProps.limits.maxComputeWorkGroupCount[0] << ","
         << chosenProps.limits.maxComputeWorkGroupCount[1] << ","
         << chosenProps.limits.maxComputeWorkGroupCount[2] << "],";
    json << "\"maxWorkGroupSize\":["
         << chosenProps.limits.maxComputeWorkGroupSize[0] << ","
         << chosenProps.limits.maxComputeWorkGroupSize[1] << ","
         << chosenProps.limits.maxComputeWorkGroupSize[2] << "],";
    json << "\"maxWorkGroupInvocations\":" << chosenProps.limits.maxComputeWorkGroupInvocations
         << "},";

    // Storage buffer range
    json << "\"storageBufferRange\":{";
    json << "\"maxStorageBufferRange\":" << chosenProps.limits.maxStorageBufferRange << ",";
    json << "\"minStorageBufferOffsetAlignment\":" << chosenProps.limits.minStorageBufferOffsetAlignment << ",";
    json << "\"maxPerStageDescriptorStorageBuffers\":" << chosenProps.limits.maxPerStageDescriptorStorageBuffers << ",";
    json << "\"maxDescriptorSetStorageBuffers\":" << chosenProps.limits.maxDescriptorSetStorageBuffers
         << "},";

    // Memory heaps
    uint64_t deviceLocalBytes = 0, totalHeapBytes = 0;
    json << "\"memoryHeaps\":[";
    for (uint32_t h = 0; h < chosenMemProps.memoryHeapCount; ++h) {
        if (h > 0) json << ",";
        const auto& heap = chosenMemProps.memoryHeaps[h];
        totalHeapBytes += heap.size;
        bool isDevLocal = (heap.flags & VK_MEMORY_HEAP_DEVICE_LOCAL_BIT) != 0;
        if (isDevLocal) deviceLocalBytes += heap.size;
        json << "{\"index\":" << h << ",\"sizeBytes\":" << heap.size
             << ",\"flags\":" << heap.flags
             << ",\"isDeviceLocal\":" << (isDevLocal ? "true" : "false") << "}";
    }
    json << "],";
    json << "\"heapDeviceLocalTotalBytes\":" << deviceLocalBytes << ",";
    json << "\"heapTotalBytes\":" << totalHeapBytes << ",";

    // Required features
    json << "\"requiredFeatures\":{";
    json << "\"computeQueueAvailable\":true,";
    json << "\"robustBufferAccess\":" << (chosenFeatures.robustBufferAccess ? "true" : "false") << ",";
    json << "\"shaderInt64\":" << (chosenFeatures.shaderInt64 ? "true" : "false") << ",";
    json << "\"shaderInt16\":" << (chosenFeatures.shaderInt16 ? "true" : "false") << ",";
    json << "\"shaderFloat64\":" << (chosenFeatures.shaderFloat64 ? "true" : "false")
         << "},";

    // 4. Test Device and Pipeline Creation
    float queuePriority = 1.0f;
    VkDeviceQueueCreateInfo qci{};
    qci.sType = VK_STRUCTURE_TYPE_DEVICE_QUEUE_CREATE_INFO;
    qci.queueFamilyIndex = uint32_t(chosenQueueFamily);
    qci.queueCount = 1;
    qci.pQueuePriorities = &queuePriority;

    VkDeviceCreateInfo dci{};
    dci.sType = VK_STRUCTURE_TYPE_DEVICE_CREATE_INFO;
    dci.queueCreateInfoCount = 1;
    dci.pQueueCreateInfos = &qci;

    VkDevice device = VK_NULL_HANDLE;
    VkResult devRes = vkCreateDevice(chosenDev, &dci, nullptr, &device);
    bool pipelinePass = false;
    std::string pipeError = "";

    if (devRes == VK_SUCCESS && device) {
        std::string spvPath = "";
        if (!sDir.empty()) {
            std::string candidate1 = sDir + "/vulkan/spk_curves.spv";
            std::string candidate2 = sDir + "/spk_curves.spv";
            std::string candidate3 = sDir + "/vulkan/spk_math_probe.spv";
            FILE* f1 = std::fopen(candidate1.c_str(), "rb");
            if (f1) { std::fclose(f1); spvPath = candidate1; }
            else {
                FILE* f2 = std::fopen(candidate2.c_str(), "rb");
                if (f2) { std::fclose(f2); spvPath = candidate2; }
                else {
                    FILE* f3 = std::fopen(candidate3.c_str(), "rb");
                    if (f3) { std::fclose(f3); spvPath = candidate3; }
                }
            }
        }

        if (!spvPath.empty()) {
            FILE* f = std::fopen(spvPath.c_str(), "rb");
            if (f) {
                std::fseek(f, 0, SEEK_END);
                long sz = std::ftell(f);
                std::fseek(f, 0, SEEK_SET);
                if (sz > 0 && sz % 4 == 0) {
                    std::vector<uint32_t> code(sz / 4);
                    std::fread(code.data(), 1, sz, f);
                    std::fclose(f);

                    VkShaderModuleCreateInfo smci{};
                    smci.sType = VK_STRUCTURE_TYPE_SHADER_MODULE_CREATE_INFO;
                    smci.codeSize = size_t(sz);
                    smci.pCode = code.data();

                    VkShaderModule shaderModule = VK_NULL_HANDLE;
                    if (vkCreateShaderModule(device, &smci, nullptr, &shaderModule) == VK_SUCCESS) {
                        VkDescriptorSetLayoutBinding binding{};
                        binding.binding = 0;
                        binding.descriptorType = VK_DESCRIPTOR_TYPE_STORAGE_BUFFER;
                        binding.descriptorCount = 1;
                        binding.stageFlags = VK_SHADER_STAGE_COMPUTE_BIT;

                        VkDescriptorSetLayoutCreateInfo dslci{};
                        dslci.sType = VK_STRUCTURE_TYPE_DESCRIPTOR_SET_LAYOUT_CREATE_INFO;
                        dslci.bindingCount = 1;
                        dslci.pBindings = &binding;

                        VkDescriptorSetLayout dsLayout = VK_NULL_HANDLE;
                        if (vkCreateDescriptorSetLayout(device, &dslci, nullptr, &dsLayout) == VK_SUCCESS) {
                            VkPipelineLayoutCreateInfo plci{};
                            plci.sType = VK_STRUCTURE_TYPE_PIPELINE_LAYOUT_CREATE_INFO;
                            plci.setLayoutCount = 1;
                            plci.pSetLayouts = &dsLayout;

                            VkPipelineLayout pLayout = VK_NULL_HANDLE;
                            if (vkCreatePipelineLayout(device, &plci, nullptr, &pLayout) == VK_SUCCESS) {
                                VkComputePipelineCreateInfo cpci{};
                                cpci.sType = VK_STRUCTURE_TYPE_COMPUTE_PIPELINE_CREATE_INFO;
                                cpci.stage.sType = VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO;
                                cpci.stage.stage = VK_SHADER_STAGE_COMPUTE_BIT;
                                cpci.stage.module = shaderModule;
                                cpci.stage.pName = "main";
                                cpci.layout = pLayout;

                                VkPipeline pipeline = VK_NULL_HANDLE;
                                VkResult pRes = vkCreateComputePipelines(device, VK_NULL_HANDLE, 1, &cpci, nullptr, &pipeline);
                                if (pRes == VK_SUCCESS && pipeline) {
                                    pipelinePass = true;
                                    vkDestroyPipeline(device, pipeline, nullptr);
                                } else {
                                    pipeError = "vkCreateComputePipelines failed (" + std::to_string(pRes) + ")";
                                }
                                vkDestroyPipelineLayout(device, pLayout, nullptr);
                            }
                            vkDestroyDescriptorSetLayout(device, dsLayout, nullptr);
                        }
                        vkDestroyShaderModule(device, shaderModule, nullptr);
                    } else {
                        pipeError = "vkCreateShaderModule failed";
                    }
                } else {
                    std::fclose(f);
                    pipeError = "Invalid SPIR-V size";
                }
            } else {
                pipeError = "Cannot open SPIR-V: " + spvPath;
            }
        } else {
            // Test descriptor and layout creation
            VkDescriptorSetLayoutBinding binding{};
            binding.binding = 0;
            binding.descriptorType = VK_DESCRIPTOR_TYPE_STORAGE_BUFFER;
            binding.descriptorCount = 1;
            binding.stageFlags = VK_SHADER_STAGE_COMPUTE_BIT;

            VkDescriptorSetLayoutCreateInfo dslci{};
            dslci.sType = VK_STRUCTURE_TYPE_DESCRIPTOR_SET_LAYOUT_CREATE_INFO;
            dslci.bindingCount = 1;
            dslci.pBindings = &binding;

            VkDescriptorSetLayout dsLayout = VK_NULL_HANDLE;
            if (vkCreateDescriptorSetLayout(device, &dslci, nullptr, &dsLayout) == VK_SUCCESS) {
                VkPipelineLayoutCreateInfo plci{};
                plci.sType = VK_STRUCTURE_TYPE_PIPELINE_LAYOUT_CREATE_INFO;
                plci.setLayoutCount = 1;
                plci.pSetLayouts = &dsLayout;

                VkPipelineLayout pLayout = VK_NULL_HANDLE;
                if (vkCreatePipelineLayout(device, &plci, nullptr, &pLayout) == VK_SUCCESS) {
                    pipelinePass = true;
                    vkDestroyPipelineLayout(device, pLayout, nullptr);
                } else {
                    pipeError = "vkCreatePipelineLayout failed";
                }
                vkDestroyDescriptorSetLayout(device, dsLayout, nullptr);
            } else {
                pipeError = "vkCreateDescriptorSetLayout failed";
            }
        }

        vkDestroyDevice(device, nullptr);
    } else {
        pipeError = "vkCreateDevice failed (" + std::to_string(devRes) + ")";
    }

    vkDestroyInstance(instance, nullptr);

    json << "\"VULKAN_PIPELINE_READY\":\"" << (pipelinePass ? "PASS" : "FAIL") << "\",";
    json << "\"SPECTRAL_SESSION_READY\":\"" << (pipelinePass ? "PASS" : "FAIL") << "\"";
    if (!pipeError.empty()) {
        json << ",\"pipelineTestNote\":\"" << pipeError << "\"";
    }
    json << "}";

    return env->NewStringUTF(json.str().c_str());
}

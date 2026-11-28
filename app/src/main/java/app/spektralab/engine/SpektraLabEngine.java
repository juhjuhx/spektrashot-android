package app.spektralab.engine;

import java.io.File;
import java.nio.ByteBuffer;

/**
 * Java facade over the SpektraLab C ABI (spk_engine.h).
 * Matches JNI entry points in spektralab_jni.cpp:
 * Java_app_spektralab_engine_SpektraLabEngine_*
 */
public class SpektraLabEngine implements AutoCloseable {

    private static volatile boolean nativeLoaded = false;
    private static volatile String nativeLoadError = null;
    private static volatile String nativeLibDir = null;

    public static void prepare(String libraryDir) {
        nativeLibDir = libraryDir;
        ensureLoaded();
    }

    public static synchronized boolean isNativeLoaded() {
        try {
            ensureLoaded();
            return nativeLoaded;
        } catch (Throwable t) {
            return false;
        }
    }

    public static synchronized String getLoadError() {
        return nativeLoadError;
    }

    public static synchronized void ensureLoaded() {
        if (nativeLoaded) return;
        if (nativeLoadError != null) throw new RuntimeException(nativeLoadError);

        final StringBuilder log = new StringBuilder();
        if (nativeLibDir != null && !nativeLibDir.isEmpty()) {
            File f = new File(nativeLibDir, "libspektrafilm_engine.so");
            if (f.exists()) {
                try {
                    System.load(f.getAbsolutePath());
                    nativeLoaded = true;
                    return;
                } catch (Throwable t) {
                    log.append("loadAbs=").append(t.getMessage()).append(" ");
                }
            }
        }

        try {
            System.loadLibrary("spektrafilm_engine");
            nativeLoaded = true;
            return;
        } catch (Throwable t) {
            log.append("loadLibrary=").append(t.getMessage());
        }

        nativeLoadError = "無法載入 libspektrafilm_engine.so: " + log;
        throw new RuntimeException(nativeLoadError);
    }

    private final long handle;
    // R97-V10-P0-01: `handle != 0` is not a liveness test — the pointer value
    // survives spk_engine_destroy. This flag is the Java-side half of the same
    // answer the native registry gives: close() happens once, and every method
    // after it fails closed instead of reaching into freed memory.
    private final java.util.concurrent.atomic.AtomicBoolean closed =
            new java.util.concurrent.atomic.AtomicBoolean(false);

    private SpektraLabEngine(long handle) {
        this.handle = handle;
    }

    /** True once {@link #close()} has run. */
    public boolean isClosed() {
        return closed.get();
    }

    // ------------------------------------------------------------------
    // R97-V11-P0-01 — observation points for the query/close race tests.
    //
    // Public only because the instrumentation tests live in a different
    // package. They exist to let a test watch the engine registry and widen the
    // check-to-dereference window, not to be part of the app's API. Nothing in
    // com.spektrashoot.app calls them; the `ForTesting` suffix is the contract.
    // ------------------------------------------------------------------

    public long handleForTesting() {
        return handle;
    }

    public static void setQueryDelayMsForTesting(long delayMs) {
        ensureLoaded();
        nativeSetQueryDelayMs(delayMs);
    }

    public static void setOpenDelayMsForTesting(long delayMs) {
        ensureLoaded();
        nativeSetOpenDelayMs(delayMs);
    }

    public static String engineRegistrySnapshotForTesting(long engineHandle) {
        ensureLoaded();
        return nativeEngineRegistrySnapshot(engineHandle);
    }

    private void requireOpen() {
        if (closed.get()) {
            throw new IllegalStateException("engine is closed");
        }
    }

    public static SpektraLabEngine create(String resourcesDir) {
        return create(resourcesDir, null);
    }

    public static SpektraLabEngine create(String resourcesDir, String logPath) {
        ensureLoaded();
        if (logPath != null) {
            nativeSetEnv("SPEKTRAFILM_TRANSFER_TIMINGS", "1");
            nativeSetEnv("SPK_VK_LOG", logPath);
        }
        long handle = nativeCreateEngine(resourcesDir);
        if (handle == 0) {
            throw new RuntimeException("spk_engine_create 失敗 (可能缺少 Vulkan 驅動或資源檔損毀)");
        }
        return new SpektraLabEngine(handle);
    }

    public static String buildInfo() {
        ensureLoaded();
        return nativeGetBuildInfo();
    }

    public static String probeVulkan(String shaderDir) {
        ensureLoaded();
        return nativeProbeVulkanDetailed(shaderDir);
    }

    public String capabilities() {
        requireOpen();
        return nativeCapabilities(handle);
    }

    public String memoryReport() {
        requireOpen();
        return nativeMemoryReport(handle);
    }

    /**
     * R9.8-C4-01: give device memory back without closing the engine.
     *
     * <p>Frees every pooled device buffer with no live reference, largest
     * first, until the pool holds at or below {@code keepBytes} (0 means all
     * of them). Never a buffer that is mid-render or held by a just-encoded
     * dispatch, so this is safe to call while a session is open.
     *
     * <p>Returns the bytes actually freed. <b>0 is a legitimate answer</b> --
     * an empty pool, or a backend with no pool -- and callers must not read it
     * as a failure. It is deliberately not an error code.
     *
     * <p>This is a reclaim, not an admission check. Deciding whether to spend
     * the pool walk is the caller's job; see
     * {@code com.spektrashoot.app.render.NativePoolTrimPolicy}.
     *
     * @param keepBytes how much to leave resident, 0 to release everything
     */
    public long trimPool(long keepBytes) {
        requireOpen();
        return nativeTrimPool(handle, keepBytes);
    }

    public String deviceProfile() {
        requireOpen();
        return nativeDeviceProfile(handle);
    }

    public long maxPlaneBytes() {
        requireOpen();
        return nativeMaxPlaneBytes(handle);
    }

    public Session openSession(ByteBuffer pixels, int width, int height, int channels) {
        requireOpen();
        if (!pixels.isDirect()) {
            throw new IllegalArgumentException("pixels buffer 必須為 Direct ByteBuffer");
        }
        long sessionHandle = nativeOpenSession(handle, pixels, width, height, channels);
        if (sessionHandle == 0) {
            throw new RuntimeException("nativeOpenSession 失敗");
        }
        return new Session(sessionHandle, width, height);
    }

    /**
     * R97-V10-P0-01 — 關閉是冪等的，且不會把還活著的 Session 腳下的地板抽掉。
     *
     * 舊版是 `if (handle != 0) nativeDestroyEngine(handle);`。`handle` 是
     * final 且永不歸零，所以第二次呼叫一定會再打一次 JNI，而 native 端
     * 也沒有註冊表可查，於是 `spk_engine_destroy()` 對同一個引擎跑了兩次：
     *   'FORTIFY: pthread_mutex_lock called on a destroyed mutex'
     *   'Scudo ERROR: invalid chunk state when deallocating address 0x...'
     *
     * 現在 Java 層用 AtomicBoolean 保證只有第一次進入 JNI；native 層再用
     * 引擎註冊表保證「只有把狀態從 open 翻成 closing 的那個人可以釋放」，
     * 而且如果有 Session 還開著，實際的 spk_engine_destroy 會延後到
     * 最後一個 Session 關閉時才執行。
     */
    @Override
    public void close() {
        if (!closed.compareAndSet(false, true)) return;
        if (handle != 0) {
            nativeDestroyEngine(handle);
        }
    }

    public static class Session implements AutoCloseable {
        private static final Object RENDER_LOCK = new Object();
        private final long handle;
        public final int width;
        public final int height;
        // R97-V9-T1: close() must be idempotent at the Java layer too. The
        // native side now refuses a second release, but calling into JNI on a
        // freed pointer is not something a caller should be able to do at all.
        private final java.util.concurrent.atomic.AtomicBoolean closed =
                new java.util.concurrent.atomic.AtomicBoolean(false);

        Session(long handle, int width, int height) {
            this.handle = handle;
            this.width = width;
            this.height = height;
        }

        // R97-V10-P0-02: a closed session must refuse every operation at the
        // Java boundary. The native registry would also refuse, but reaching
        // JNI with a freed pointer is not something a caller should be able to
        // do at all — and the null check inside JNI cannot see it, because the
        // pointer is non-zero long after release.
        private void requireOpen() {
            if (closed.get()) {
                throw new IllegalStateException("session is closed");
            }
        }

        /** True once {@link #close()} has run. */
        public boolean isClosed() {
            return closed.get();
        }

        public void setParams(String paramsJson) {
            requireOpen();
            nativeSetParams(handle, paramsJson);
        }

        /**
         * Like {@link #setParams} but returns the engine's invalidation reply
         * ({@code {"invalidated": ..., "params": {...}}}), or null when the
         * native side has nothing to say. Used to decide between reprint and a
         * full spectral render (R8-F03).
         */
        public String setParamsWithInvalidation(String paramsJson) {
            requireOpen();
            return nativeSetParamsWithInvalidation(handle, paramsJson);
        }

        public String getParams() {
            requireOpen();
            return nativeGetParams(handle);
        }

        public String overscanGeometry() {
            requireOpen();
            return nativeOverscanGeometry(handle);
        }

        public String progressJson() {
            synchronized (RENDER_LOCK) {
                requireOpen();
                return nativeProgressJson(handle);
            }
        }

        /**
         * 渲染指定 tier ("live", "preview", "full")。
         * 回傳實際輸出的寬與高 [width, height]。
         */
        public int[] renderBegin(String tier) {
            synchronized (RENDER_LOCK) {
                requireOpen();
                return nativeRenderBegin(handle, tier);
            }
        }

        /**
         * 將渲染結果中的部分列轉為 ARGB int 像素放入 dst。
         */
        public int copyArgbRange(int[] dst, int rowOffset, int rowCount) {
            synchronized (RENDER_LOCK) {
                requireOpen();
                return nativeCopyArgbRange(handle, dst, rowOffset, rowCount);
            }
        }

        /**
         * 取得未經底片處理的原圖輸出。
         */
        public int[] exportSource(String tier) {
            synchronized (RENDER_LOCK) {
                requireOpen();
                return nativeExportSource(handle, tier);
            }
        }

        /**
         * 執行沖印曝光與濾鏡計算 (spk_solve)。
         * target: "exposure", "filter_pack", "both"
         */
        public int[] reprint(String tier) {
            synchronized (RENDER_LOCK) {
                requireOpen();
                return nativeReprint(handle, tier);
            }
        }

        public String solve(String target) {
            synchronized (RENDER_LOCK) {
                requireOpen();
                return nativeSolve(handle, target);
            }
        }

        /**
         * 回傳上一次渲染的 Trace JSON (trace_id, stage timing, output dimensions, status)。
         */
        public String getLastTrace() {
            synchronized (RENDER_LOCK) {
                return nativeGetLastTrace();
            }
        }

        /**
         * R97-V10-P0-02 — 這裡刻意**不拋例外**，關閉後是 no-op。
         *
         * `renderEnd()` 是清理動作，而且被呼叫在 `finally` 區塊裡
         * （見 `SpectralSession.copyCurrentResultToBitmap`）。在 finally 裡
         * 拋例外會蓋掉真正的失敗原因，讓「複製失敗」變成「session 已關閉」。
         *
         * fail-closed 的意思是「不要碰到已釋放的記憶體」，不是「一定要拋」。
         * 這裡拒絕進入 JNI，所以記憶體安全成立；而清理動作保持安靜，
         * 呼叫端才看得到原本的錯誤。
         */
        /**
         * R9.8-C4-01b: 這個 session 的 copy 緩衝統計，JSON。
         *
         * 存在的理由很具體：只比較像素的測試分不出「重用」與「每次重配」，
         * 兩者產生完全相同的畫面。第一版的測試就因此全部通過，即使重用
         * 被整個拿掉。`reused` 與 `capacity` 把「有沒有真的重用」變成可
         * 觀測的事實。
         */
        public String copyScratchStats() {
            synchronized (RENDER_LOCK) {
                requireOpen();
                return nativeCopyScratchStats(handle);
            }
        }

        public void renderEnd() {
            synchronized (RENDER_LOCK) {
                if (closed.get()) return;
                nativeRenderEnd(handle);
            }
        }

        /**
         * 將 full tier 渲染結果直接以 4:4:4 高畫質串流輸出至 JPEG 檔案。
         * 回傳 [width, height, render_ms, total_ms]。
         */
        public int[] exportJpeg(String path, int quality, int stripRows, String tier) {
            synchronized (RENDER_LOCK) {
                requireOpen();
                return nativeExportJpeg(handle, path, quality, stripRows, tier);
            }
        }

        /**
         * R97-V9-T1 — 重複關閉是安全且無作用的。
         *
         * `handle` 是 final 且永遠不會歸零，所以舊版每次呼叫都會再打一次
         * `nativeCloseSession`；native 那邊也沒擋，於是同一個 spk_session
         * 被釋放兩次，Android 直接 abort 整個程序：
         *   'Scudo ERROR: invalid chunk state when deallocating address 0x...'
         *   'FORTIFY: pthread_mutex_destroy called on a destroyed mutex'
         *
         * 現在兩層都擋：這裡用 AtomicBoolean 保證只有第一次進入 JNI，
         * native 端再用註冊表保證只有真正移除註冊的那個人釋放指標。
         * 兩層都保留是刻意的 —— Java 層擋住大部分情況，native 層擋住
         * 繞過這個 API 的呼叫者。
         */
        @Override
        public void close() {
            if (!closed.compareAndSet(false, true)) return;
            if (handle != 0) {
                nativeCloseSession(handle);
            }
        }
    }

    // Native JNI functions implemented in spektralab_jni.cpp
    private static native void nativeSetEnv(String name, String value);
    // R97-V11-P0-01 test observation points.
    private static native void nativeSetQueryDelayMs(long delayMs);
    private static native void nativeSetOpenDelayMs(long delayMs);
    private static native String nativeEngineRegistrySnapshot(long engineHandle);
    private static native long nativeMaxPlaneBytes(long engineHandle);
    private static native String nativeDeviceProfile(long engineHandle);
    private static native String nativeProbeCanary(long engineHandle, long needBytes);
    private static native int nativeErrorCode(String message);
    private static native long nativeCreateEngine(String resourcesDir);
    private static native void nativeDestroyEngine(long handle);
    private static native long nativeOpenSession(long engineHandle, ByteBuffer pixels, int width, int height, int channels);
    private static native String nativeProgressJson(long sessionHandle);
    private static native void nativeCloseSession(long sessionHandle);
    private static native void nativeSetParams(long sessionHandle, String paramsJson);
    private static native String nativeSetParamsWithInvalidation(long sessionHandle, String paramsJson);
    private static native String nativeGetParams(long sessionHandle);
    private static native int[] nativeGetLastRenderInfo();
    private static native double nativeRenderToBuffer(long sessionHandle, String tier, ByteBuffer outBuffer, int outWidth, int outHeight);
    private static native String nativeMemoryReport(long engineHandle);

    private static native long nativeTrimPool(long engineHandle, long keepBytes);

    private static native String nativeCopyScratchStats(long sessionHandle);
    private static native String nativeCapabilities(long engineHandle);
    private static native String nativeOverscanGeometry(long sessionHandle);
    private static native String nativeGetBuildInfo();
    private static native String nativeGetLastTrace();
    private static native int[] nativeRenderBegin(long sessionHandle, String tier);
    private static native int[] nativeExportSource(long sessionHandle, String tier);
    private static native int nativeCopyArgbRange(long sessionHandle, int[] dst, int rowOffset, int rowCount);
    private static native void nativeRenderEnd(long sessionHandle);
    private static native int[] nativeExportJpeg(long handle, String path, int quality, int stripRows, String tier);
    private static native int[] nativeExportTiff(long handle, String path, String tier);
    private static native int[] nativeExportDng(long handle, String path, String tier);
    private static native int[] nativeReprint(long handle, String tier);
private static native String nativeSolve(long handle, String target);
    private static native String nativeProbeVulkanDetailed(String shaderDir);
}

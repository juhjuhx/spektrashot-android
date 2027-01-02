package com.spektrashoot.app.render

import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.util.Size
import android.view.Surface
import androidx.camera.core.CameraEffect
import androidx.camera.core.ProcessingException
import androidx.camera.core.SurfaceOutput
import androidx.camera.core.SurfaceProcessor
import androidx.camera.core.SurfaceRequest
import androidx.core.util.Consumer
import com.spektrashoot.app.finish.CropSpec
import com.spektrashoot.app.model.FilmPreset
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.roundToInt

/**
 * DOTS-02 GPU PREVIEW：CameraX PREVIEW-only 的 GPU 底片效果（vc41）。
 *
 * 走 CameraX 公開 API：`CameraEffect(PREVIEW, executor, surfaceProcessor, errorListener)`，
 * 由 [FilmPreviewSurfaceProcessor] 以 EGL/GLES 在 GPU 上把當前底片矩陣套到
 * CameraX 的預覽 surface，再畫到 PreviewView 的輸出 surface。
 * 不是 CPU ColorMatrix；只有真的完成 eglSwapBuffers 才回報 ACTIVE。
 */
class FilmPreviewEffect private constructor(
    private val processor: FilmPreviewSurfaceProcessor,
    executor: Executor,
    errorListener: Consumer<Throwable>,
    private val glThread: HandlerThread
) : CameraEffect(CameraEffect.PREVIEW, executor, processor, errorListener), AutoCloseable {

    private val closed = AtomicBoolean(false)

    fun setFilm(preset: FilmPreset?, strength: Float) {
        if (closed.get()) return
        processor.setFilm(preset, strength)
    }

    /**
     * A02-R — 把同一份 CropSpec 交給 GPU processor（旋轉 / 前鏡 mirror / 裁切）。
     * Preview 永遠不經 CameraX ViewPort 裁切，GPU matrix 是預覽裁切的唯一套用點。
     */
    fun setPreviewCropSpec(
        cropSpec: CropSpec,
        rotationDegrees: Int,
        isMirrored: Boolean
    ) {
        if (closed.get()) return
        processor.setPreviewCropSpec(cropSpec, rotationDegrees, isMirrored)
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        processor.release()
        glThread.quitSafely()
    }

    /** GPU 預覽生命週期回報；實作端負責切回主執行緒。 */
    interface Listener {
        fun onGpuPreviewActive()
        fun onGpuPreviewUnavailable(reason: String)
        fun onGpuPreviewError(reason: String)
    }

    companion object {
        private const val TAG = "FilmPreviewEffect"

        /**
         * 建立效果；建立失敗回 null（呼叫端降級既有 CPU 路徑，不崩潰）。
         * EGL 初始化延後到 GL 執行緒的 onInputSurface/onOutputSurface。
         */
        @JvmStatic
        fun create(listener: Listener): FilmPreviewEffect? {
            var thread: HandlerThread? = null
            return try {
                thread = HandlerThread("spk-gpu-preview-gl")
                thread.start()
                val handler = Handler(thread.looper)
                val executor = Executor { r -> handler.post(r) }
                val processor = FilmPreviewSurfaceProcessor(executor, handler, listener)
                val errorListener = Consumer<Throwable> { t ->
                    processor.reportFailure(t?.message ?: GpuPreviewPolicy.REASON_PROCESSOR_FAILED)
                }
                FilmPreviewEffect(processor, executor, errorListener, thread)
            } catch (t: Throwable) {
                Log.w(TAG, "GPU preview effect create failed: ${t.message}")
                thread?.quitSafely()
                listener.onGpuPreviewUnavailable(GpuPreviewPolicy.REASON_GL_UNAVAILABLE)
                null
            }
        }
    }
}

/**
 * CameraX SurfaceProcessor：GL 執行緒上跑 EGL surface + 外部 OES 紋理 +
 * 底片矩陣 shader。輸出用 CameraX 的 `updateTransformMatrix`（含 rotation / crop）。
 */
internal class FilmPreviewSurfaceProcessor(
    private val glExecutor: Executor,
    private val glHandler: Handler,
    private val listener: FilmPreviewEffect.Listener
) : SurfaceProcessor, SurfaceTexture.OnFrameAvailableListener {

    private val tag = "FilmPreviewSurfaceProcessor"

    @Volatile private var filmPreset: FilmPreset? = null
    @Volatile private var filmStrength: Float = 0f

    private val released = AtomicBoolean(false)
    private val reportedActive = AtomicBoolean(false)
    private val reportedFailure = AtomicBoolean(false)

    private var eglDisplay: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var eglConfig: EGLConfig? = null
    private var eglContext: EGLContext = EGL14.EGL_NO_CONTEXT
    private var eglPbuffer: EGLSurface = EGL14.EGL_NO_SURFACE

    private var program = 0
    private var positionLoc = -1
    private var texCoordLoc = -1
    private var texMatrixLoc = -1
    private var samplerLoc = -1
    private var filmMatrixLoc = -1
    private var strengthLoc = -1

    private var textureId = 0
    private var inputSurfaceTexture: SurfaceTexture? = null
    private var inputSurface: Surface? = null
    private var currentRequest: SurfaceRequest? = null

    private var surfaceOutput: SurfaceOutput? = null
    private var outputEglSurface: EGLSurface = EGL14.EGL_NO_SURFACE
    private var outputSize: Size = Size(0, 0)

    private val texMatrix = FloatArray(16)
    private val updatedMatrix = FloatArray(16)
    private val composedMatrix = FloatArray(16)

    private data class PreviewCropState(
        val cropSpec: CropSpec?,
        val rotationDegrees: Int,
        val mirrored: Boolean
    )

    // A02 — one immutable snapshot per frame: all crop inputs are read together
    // so geometry (image rotation, mirror) can never mix between concurrent
    // setPreviewCropSpec calls.
    @Volatile private var previewCropState = PreviewCropState(
        cropSpec = null,
        rotationDegrees = 0,
        mirrored = false
    )

    fun setFilm(preset: FilmPreset?, strength: Float) {
        filmPreset = preset
        filmStrength = GpuPreviewPolicy.clampStrength(strength)
    }

    fun setPreviewCropSpec(
        cropSpec: CropSpec,
        rotationDegrees: Int,
        isMirrored: Boolean
    ) {
        previewCropState = PreviewCropState(
            cropSpec = cropSpec,
            rotationDegrees = rotationDegrees,
            mirrored = isMirrored
        )
    }

    // ---- SurfaceProcessor ----

    @Throws(ProcessingException::class)
    override fun onInputSurface(request: SurfaceRequest) {
        if (released.get()) throw ProcessingException()
        try {
            ensureEgl()
            releaseInput()
            val tex = createExternalTexture()
            val st = SurfaceTexture(tex)
            st.setDefaultBufferSize(request.resolution.width, request.resolution.height)
            val surface = Surface(st)
            currentRequest = request
            textureId = tex
            inputSurfaceTexture = st
            inputSurface = surface
            val releasedOnce = AtomicBoolean(false)
            request.provideSurface(surface, glExecutor) { _ ->
                // CameraX 說 surface 可安全釋放：停止收幀並單次釋放。
                if (releasedOnce.compareAndSet(false, true)) {
                    st.setOnFrameAvailableListener(null)
                    if (inputSurfaceTexture === st) {
                        inputSurfaceTexture = null
                        inputSurface = null
                        currentRequest = null
                    }
                    runCatching { st.release() }
                    runCatching { surface.release() }
                }
            }
            st.setOnFrameAvailableListener(this, glHandler)
        } catch (e: ProcessingException) {
            throw e
        } catch (t: Throwable) {
            failInput(t)
            throw ProcessingException()
        }
    }

    @Throws(ProcessingException::class)
    override fun onOutputSurface(output: SurfaceOutput) {
        if (released.get()) throw ProcessingException()
        try {
            ensureEgl()
            releaseOutput()
            val surface = output.getSurface(glExecutor) { event ->
                if (event.eventCode == SurfaceOutput.Event.EVENT_REQUEST_CLOSE) {
                    closeOutputSurface(output)
                }
            }
            val eglSurface = EGL14.eglCreateWindowSurface(
                eglDisplay, eglConfig, surface, intArrayOf(EGL14.EGL_NONE), 0
            )
            if (eglSurface == null || eglSurface == EGL14.EGL_NO_SURFACE) {
                throw IllegalStateException("eglCreateWindowSurface failed")
            }
            outputEglSurface = eglSurface
            surfaceOutput = output
            outputSize = output.size
        } catch (t: Throwable) {
            reportFailure()
            releaseOutput()
            throw ProcessingException()
        }
    }

    override fun onFrameAvailable(surfaceTexture: SurfaceTexture) {
        if (released.get()) return
        if (surfaceTexture !== inputSurfaceTexture) return
        val output = surfaceOutput ?: return
        val eglSurface = outputEglSurface
        if (eglSurface == EGL14.EGL_NO_SURFACE) return
        try {
            ensureEgl()
            if (!EGL14.eglMakeCurrent(eglDisplay, eglSurface, eglSurface, eglContext)) {
                throw IllegalStateException("eglMakeCurrent failed")
            }
            surfaceTexture.updateTexImage()
            surfaceTexture.getTransformMatrix(texMatrix)
            output.updateTransformMatrix(updatedMatrix, texMatrix)

            // A02-R — 消費 CropSpec pure helper 導出的 matrix。
            // Preview 永遠是全幅，裁切/方向一律由 GPU matrix 套用（唯一套用點）。
            val cropState = previewCropState
            val activeCropSpec = cropState.cropSpec
            val outW = outputSize.width.coerceAtLeast(1)
            val outH = outputSize.height.coerceAtLeast(1)
            var vpW = outW
            var vpH = outH
            val finalMatrix = if (activeCropSpec != null) {
                // A02-R：輸出 surface 維持全幅（r_s），ROI（r_c）以等比 letterbox
                // 畫在置中的 viewport 內；PreviewView FILL_CENTER 於 ROI 比例取景框
                // 會精準裁掉黑邊（不再靠 ViewPort 或拉伸）。
                val rect = activeCropSpec.displayNormalizedRect(
                    cropState.rotationDegrees,
                    cropState.mirrored
                )
                val w = rect.width.coerceIn(0.0001f, 1f)
                val h = rect.height.coerceIn(0.0001f, 1f)
                if (w >= h) {
                    vpW = outW
                    vpH = (outH * h / w).roundToInt().coerceIn(1, outH)
                } else {
                    vpH = outH
                    vpW = (outW * w / h).roundToInt().coerceIn(1, outW)
                }
                val helper = activeCropSpec.glCropQuadMatrix(
                    cropState.rotationDegrees,
                    cropState.mirrored,
                    includeCrop = true
                )
                multiplyColumnMajor(updatedMatrix, helper, composedMatrix)
                composedMatrix
            } else {
                updatedMatrix
            }

            GLES20.glViewport((outW - vpW) / 2, (outH - vpH) / 2, vpW, vpH)
            GLES20.glDisable(GLES20.GL_BLEND)
            GLES20.glClearColor(0f, 0f, 0f, 1f)
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)

            GLES20.glUseProgram(program)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, textureId)
            GLES20.glUniform1i(samplerLoc, 0)
            GLES20.glUniformMatrix4fv(texMatrixLoc, 1, false, finalMatrix, 0)

            val preset = filmPreset
            if (preset != null && filmStrength > 0.001f) {
                val (cols, s) = GpuPreviewPolicy.blendInputs(preset, filmStrength)
                GLES20.glUniformMatrix3fv(filmMatrixLoc, 1, false, cols, 0)
                GLES20.glUniform1f(strengthLoc, s)
            } else {
                // 無底片：identity 矩陣 + 強度 0 → 原樣通過（不假裝有效果）。
                GLES20.glUniformMatrix3fv(filmMatrixLoc, 1, false, IDENTITY3, 0)
                GLES20.glUniform1f(strengthLoc, 0f)
            }

            GLES20.glEnableVertexAttribArray(positionLoc)
            GLES20.glVertexAttribPointer(positionLoc, 2, GLES20.GL_FLOAT, false, 0, POSITION_BUF)
            GLES20.glEnableVertexAttribArray(texCoordLoc)
            GLES20.glVertexAttribPointer(texCoordLoc, 2, GLES20.GL_FLOAT, false, 0, TEX_BUF)
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
            GLES20.glDisableVertexAttribArray(positionLoc)
            GLES20.glDisableVertexAttribArray(texCoordLoc)

            if (!EGL14.eglSwapBuffers(eglDisplay, eglSurface)) {
                throw IllegalStateException(
                    "eglSwapBuffers failed: 0x" + Integer.toHexString(EGL14.eglGetError())
                )
            }
            if (reportedActive.compareAndSet(false, true)) {
                listener.onGpuPreviewActive()
            }
        } catch (t: Throwable) {
            failInput(t)
        }
    }

    fun release() {
        if (!released.compareAndSet(false, true)) return
        runCatching {
            glExecutor.execute {
                val req = currentRequest
                currentRequest = null
                runCatching { req?.invalidate() }
                releaseInput()
                releaseOutput()
                releaseGl()
                destroyEgl()
            }
        }
    }

    // ---- internals (GL thread only) ----

    /** Column-major 4x4 matrix multiplication: out = lhs * rhs. */
    private fun multiplyColumnMajor(lhs: FloatArray, rhs: FloatArray, out: FloatArray) {
        for (c in 0..3) {
            for (r in 0..3) {
                var sum = 0f
                for (k in 0..3) sum += lhs[k * 4 + r] * rhs[c * 4 + k]
                out[c * 4 + r] = sum
            }
        }
    }

    private fun ensureEgl() {
        if (eglContext != EGL14.EGL_NO_CONTEXT) return
        val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        if (display == EGL14.EGL_NO_DISPLAY) throw IllegalStateException("no EGL display")
        val version = IntArray(2)
        if (!EGL14.eglInitialize(display, version, 0, version, 1)) {
            throw IllegalStateException("eglInitialize failed")
        }
        var context: EGLContext = EGL14.EGL_NO_CONTEXT
        var pbuffer: EGLSurface = EGL14.EGL_NO_SURFACE
        try {
            val attributes = intArrayOf(
                EGL14.EGL_RED_SIZE, 8,
                EGL14.EGL_GREEN_SIZE, 8,
                EGL14.EGL_BLUE_SIZE, 8,
                EGL14.EGL_ALPHA_SIZE, 8,
                EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT or EGL14.EGL_PBUFFER_BIT,
                EGL14.EGL_NONE
            )
            val configs = arrayOfNulls<EGLConfig>(1)
            val numConfigs = IntArray(1)
            if (!EGL14.eglChooseConfig(display, attributes, 0, configs, 0, 1, numConfigs, 0) || numConfigs[0] <= 0) {
                throw IllegalStateException("no EGL config")
            }
            val config = configs[0] ?: throw IllegalStateException("null EGL config")
            context = EGL14.eglCreateContext(
                display, config, EGL14.EGL_NO_CONTEXT,
                intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0
            )
            if (context == EGL14.EGL_NO_CONTEXT) throw IllegalStateException("eglCreateContext failed")
            pbuffer = EGL14.eglCreatePbufferSurface(
                display, config,
                intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE), 0
            )
            if (pbuffer == EGL14.EGL_NO_SURFACE) throw IllegalStateException("pbuffer failed")
            if (!EGL14.eglMakeCurrent(display, pbuffer, pbuffer, context)) {
                throw IllegalStateException("eglMakeCurrent(pbuffer) failed")
            }
            eglDisplay = display
            eglConfig = config
            eglContext = context
            eglPbuffer = pbuffer
            createProgram()
        } catch (t: Throwable) {
            if (pbuffer != EGL14.EGL_NO_SURFACE) runCatching { EGL14.eglDestroySurface(display, pbuffer) }
            if (context != EGL14.EGL_NO_CONTEXT) runCatching { EGL14.eglDestroyContext(display, context) }
            runCatching { EGL14.eglTerminate(display) }
            eglDisplay = EGL14.EGL_NO_DISPLAY
            eglConfig = null
            eglContext = EGL14.EGL_NO_CONTEXT
            eglPbuffer = EGL14.EGL_NO_SURFACE
            throw t
        }
    }

    private fun createProgram() {
        val vs = compileShader(GLES20.GL_VERTEX_SHADER, VERTEX_SHADER)
        val fs = compileShader(GLES20.GL_FRAGMENT_SHADER, FRAGMENT_SHADER)
        val p = GLES20.glCreateProgram()
        GLES20.glAttachShader(p, vs)
        GLES20.glAttachShader(p, fs)
        GLES20.glLinkProgram(p)
        val status = IntArray(1)
        GLES20.glGetProgramiv(p, GLES20.GL_LINK_STATUS, status, 0)
        if (status[0] == 0) {
            val log = GLES20.glGetProgramInfoLog(p)
            GLES20.glDeleteProgram(p)
            throw IllegalStateException("program link failed: $log")
        }
        GLES20.glDeleteShader(vs)
        GLES20.glDeleteShader(fs)
        program = p
        positionLoc = GLES20.glGetAttribLocation(p, "aPosition")
        texCoordLoc = GLES20.glGetAttribLocation(p, "aTexCoord")
        texMatrixLoc = GLES20.glGetUniformLocation(p, "uTexMatrix")
        samplerLoc = GLES20.glGetUniformLocation(p, "sTexture")
        filmMatrixLoc = GLES20.glGetUniformLocation(p, "uFilmMatrix")
        strengthLoc = GLES20.glGetUniformLocation(p, "uStrength")
    }

    private fun compileShader(type: Int, source: String): Int {
        val shader = GLES20.glCreateShader(type)
        GLES20.glShaderSource(shader, source)
        GLES20.glCompileShader(shader)
        val status = IntArray(1)
        GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, status, 0)
        if (status[0] == 0) {
            val log = GLES20.glGetShaderInfoLog(shader)
            GLES20.glDeleteShader(shader)
            throw IllegalStateException("shader compile failed: $log")
        }
        return shader
    }

    private fun createExternalTexture(): Int {
        val tex = IntArray(1)
        GLES20.glGenTextures(1, tex, 0)
        val id = tex[0]
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, id)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        return id
    }

    private fun releaseInput() {
        val req = currentRequest
        currentRequest = null
        runCatching { req?.invalidate() }
        val st = inputSurfaceTexture
        inputSurfaceTexture = null
        inputSurface = null
        if (st != null) {
            runCatching { st.setOnFrameAvailableListener(null) }
            // Surface 實際釋放交由 provideSurface callback（CameraX 契約，單次）。
            runCatching { st.release() }
        }
        if (textureId != 0) {
            val id = textureId
            textureId = 0
            runCatching { GLES20.glDeleteTextures(1, intArrayOf(id), 0) }
        }
    }

    private fun releaseOutput() {
        val out = surfaceOutput
        val eglSurface = outputEglSurface
        outputEglSurface = EGL14.EGL_NO_SURFACE
        surfaceOutput = null
        if (eglSurface != EGL14.EGL_NO_SURFACE) {
            runCatching { EGL14.eglDestroySurface(eglDisplay, eglSurface) }
        }
        if (out != null) runCatching { out.close() }
    }

    private fun closeOutputSurface(output: SurfaceOutput) {
        if (surfaceOutput === output) {
            releaseOutput()
        } else {
            runCatching { output.close() }
        }
    }

    private fun releaseGl() {
        if (program != 0) {
            runCatching { GLES20.glDeleteProgram(program) }
            program = 0
        }
    }

    private fun destroyEgl() {
        if (eglDisplay != EGL14.EGL_NO_DISPLAY) {
            runCatching {
                EGL14.eglMakeCurrent(
                    eglDisplay, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT
                )
            }
            if (eglPbuffer != EGL14.EGL_NO_SURFACE) {
                runCatching { EGL14.eglDestroySurface(eglDisplay, eglPbuffer) }
            }
            if (eglContext != EGL14.EGL_NO_CONTEXT) {
                runCatching { EGL14.eglDestroyContext(eglDisplay, eglContext) }
            }
            runCatching { EGL14.eglTerminate(eglDisplay) }
        }
        eglDisplay = EGL14.EGL_NO_DISPLAY
        eglContext = EGL14.EGL_NO_CONTEXT
        eglPbuffer = EGL14.EGL_NO_SURFACE
        eglConfig = null
    }

    fun reportFailure(reason: String = GpuPreviewPolicy.REASON_PROCESSOR_FAILED) {
        if (reportedFailure.compareAndSet(false, true)) {
            if (reason != GpuPreviewPolicy.REASON_PROCESSOR_FAILED) {
                Log.w(tag, "GPU preview failure: $reason")
            }
            listener.onGpuPreviewError(GpuPreviewPolicy.REASON_PROCESSOR_FAILED)
        }
    }

    private fun failInput(t: Throwable) {
        Log.w(tag, "GPU preview frame failed: ${t.message}")
        reportFailure()
        releaseInput()
    }

    companion object {
        private const val VERTEX_SHADER = """
            uniform mat4 uTexMatrix;
            attribute vec4 aPosition;
            attribute vec4 aTexCoord;
            varying vec2 vTexCoord;
            void main() {
                gl_Position = aPosition;
                vTexCoord = (uTexMatrix * aTexCoord).xy;
            }
        """

        private const val FRAGMENT_SHADER = """
            #extension GL_OES_EGL_image_external : require
            precision mediump float;
            uniform samplerExternalOES sTexture;
            uniform mat3 uFilmMatrix;
            uniform float uStrength;
            varying vec2 vTexCoord;
            void main() {
                vec4 src = texture2D(sTexture, vTexCoord);
                vec3 graded = uFilmMatrix * src.rgb;
                gl_FragColor = vec4(mix(src.rgb, graded, uStrength), src.a);
            }
        """

        private val IDENTITY3 = floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f)

        private val POSITION_BUF: FloatBuffer = ByteBuffer
            .allocateDirect(4 * 2 * 4)
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer()
            .apply {
                put(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f))
                position(0)
            }

        private val TEX_BUF: FloatBuffer = ByteBuffer
            .allocateDirect(4 * 2 * 4)
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer()
            .apply {
                put(floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f, 1f, 1f))
                position(0)
            }
    }
}

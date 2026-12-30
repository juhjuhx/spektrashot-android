package com.spektrashoot.app.finish

import kotlin.math.roundToInt

/**
 * Versioned immutable crop contract across CameraX, Viewfinder Preview,
 * RAW capture, Gallery Import, and Output Export.
 *
 * Implements SPK-P1-005: Single crop authority.
 */
data class CropSpec(
    val version: Int = 1,
    val sourceWidth: Int,
    val sourceHeight: Int,
    val targetOption: AspectRatioPolicy.Option,
    val exifOrientation: Int = 1,
    val sensorRotation: Int = 0,
    val isMirrored: Boolean = false,
    val cropRect: AspectRatioPolicy.CropRect,
    val normalizedCropRect: NormalizedRect
) {
    /**
     * Normalized coordinates in [0.0..1.0] for viewfinder overlay projection.
     */
    data class NormalizedRect(
        val left: Float,
        val top: Float,
        val width: Float,
        val height: Float
    ) {
        val right: Float get() = left + width
        val bottom: Float get() = top + height
    }

    val requiresCrop: Boolean
        get() = cropRect.width < sourceWidth || cropRect.height < sourceHeight

    /**
     * C1-LIVE-PREVIEW — 把 normalizedCropRect 投影到「目前顯示方向」的座標系。
     *
     * normalizedCropRect 一直是以感測器輸出的未旋轉座標（寬 > 高）表示；
     * 直握時 PreviewView 與 ViewfinderOverlay 都看到旋轉 90° 後的畫面，
     * 因此裁切矩形必須跟著同一個座標變換：
     *   (left, top, w, h) → (1 - top - h, left, h, w)。
     * 取景器 overlay、即時底片預覽與最後輸出共用這個投影，不各自重算。
     */
    fun displayNormalizedRect(portrait: Boolean): NormalizedRect =
        if (!portrait) normalizedCropRect else displayNormalizedRect(90, false)

    /**
     * A02 — 把 normalizedCropRect 投影到任意顯示方向（0/90/180/270 順時針）
     * 與前鏡水平 mirror 的座標系。純函數，幾何完全由 normalizedCropRect 推導。
     *
     * 正向顯示變換：先順時針旋轉 rotationDegrees，再在顯示層水平翻轉
     * （x → 1 - x，僅預覽顯示，不動 disk output）。
     */
    fun displayNormalizedRect(
        rotationDegrees: Int,
        isMirrored: Boolean
    ): NormalizedRect {
        val rot = normalizeRotation(rotationDegrees)
        val l = normalizedCropRect.left.coerceIn(0f, 1f)
        val t = normalizedCropRect.top.coerceIn(0f, 1f)
        val r = normalizedCropRect.right.coerceIn(0f, 1f)
        val b = normalizedCropRect.bottom.coerceIn(0f, 1f)
        fun mapX(x: Float, y: Float): Float {
            val rx = when (rot) {
                90 -> 1f - y
                180 -> 1f - x
                270 -> y
                else -> x
            }
            return if (isMirrored) 1f - rx else rx
        }
        fun mapY(x: Float, y: Float): Float = when (rot) {
            90 -> x
            180 -> 1f - y
            270 -> 1f - x
            else -> y
        }
        val xs = floatArrayOf(mapX(l, t), mapX(r, t), mapX(l, b), mapX(r, b))
        val ys = floatArrayOf(mapY(l, t), mapY(r, t), mapY(l, b), mapY(r, b))
        val minX = xs.min().coerceIn(0f, 1f)
        val maxX = xs.max().coerceIn(0f, 1f)
        val minY = ys.min().coerceIn(0f, 1f)
        val maxY = ys.max().coerceIn(0f, 1f)
        return NormalizedRect(
            left = minX,
            top = minY,
            width = (maxX - minX).coerceIn(0f, 1f),
            height = (maxY - minY).coerceIn(0f, 1f)
        )
    }

    /**
     * A02 — CameraX Preview ViewPort 的 sensor/stream-space 正規化裁切矩形。
     * 必須與 normalizedCropRect 完全相同（單一權威，不另寫幾何）。
     */
    fun viewPortNormalizedRect(): NormalizedRect = normalizedCropRect

    /**
     * A02 — 預覽 ViewPort 比例（source-space 像素 rect 約分後）。
     * 提供給 CameraX ViewPort / 診斷用，純 Kotlin 無 Android 依賴。
     */
    fun viewPortAspectRatio(): Pair<Int, Int> {
        val w = cropRect.width
        val h = cropRect.height
        if (w <= 0 || h <= 0) return 1 to 1
        var a = w
        var b = h
        while (b != 0) {
            val t = a % b
            a = b
            b = t
        }
        return (w / a) to (h / a)
    }

    /**
     * A02 — 把 normalizedCropRect 映射到指定 preview stream 解析度（像素 rect）。
     * 結果由 normalizedCropRect 直接縮放，供 Preview.setViewPortCropRect 使用；
     * ImageCapture 永不使用此 rect，原始 JPEG/DNG 保持 full-sensor。
     */
    fun viewPortRect(streamWidth: Int, streamHeight: Int): AspectRatioPolicy.CropRect {
        if (streamWidth <= 0 || streamHeight <= 0) {
            return AspectRatioPolicy.CropRect(0, 0, 0, 0)
        }
        val n = viewPortNormalizedRect()
        val l = (n.left * streamWidth).roundToInt().coerceIn(0, streamWidth)
        val t = (n.top * streamHeight).roundToInt().coerceIn(0, streamHeight)
        val r = (n.right * streamWidth).roundToInt().coerceIn(0, streamWidth)
        val b = (n.bottom * streamHeight).roundToInt().coerceIn(0, streamHeight)
        return AspectRatioPolicy.CropRect(
            left = minOf(l, r),
            top = minOf(t, b),
            width = (r - l).coerceAtLeast(0),
            height = (b - t).coerceAtLeast(0)
        )
    }

    /**
     * A02 — SurfaceProcessor 用 4x4 column-major texture matrix（sensor 正規化座標）。
     *
     * 輸入：已裁切且轉正/鏡像後之顯示畫面正規化座標 (x, y)（原點左上，0..1）。
     * 輸出：感測器原始 full-frame 正規化座標 (u, v)（原點左上，0..1）。
     * 幾何順序與 displayNormalizedRect 完全互逆：先 unmirror，再逆向旋轉，
     * 所以與 CPU overlay、CameraX ViewPort、export 使用同一份 normalizedCropRect。
     */
    fun textureMatrix(
        rotationDegrees: Int,
        isMirrored: Boolean = false
    ): FloatArray {
        val rect = displayNormalizedRect(rotationDegrees, isMirrored)
        val rot = normalizeRotation(rotationDegrees)
        fun map(x: Float, y: Float): FloatArray {
            val dx = rect.left + x * rect.width
            val dy = rect.top + y * rect.height
            val unMirroredX = if (isMirrored) 1f - dx else dx
            val sensorX: Float
            val sensorY: Float
            when (rot) {
                90 -> {
                    sensorX = dy
                    sensorY = 1f - unMirroredX
                }
                180 -> {
                    sensorX = 1f - unMirroredX
                    sensorY = 1f - dy
                }
                270 -> {
                    sensorX = 1f - dy
                    sensorY = unMirroredX
                }
                else -> {
                    sensorX = unMirroredX
                    sensorY = dy
                }
            }
            return floatArrayOf(sensorX, sensorY)
        }
        val p0 = map(0f, 0f)
        val px = map(1f, 0f)
        val py = map(0f, 1f)
        val a = px[0] - p0[0]
        val b = py[0] - p0[0]
        val tx = p0[0]
        val c = px[1] - p0[1]
        val d = py[1] - p0[1]
        val ty = p0[1]
        return floatArrayOf(
            a, c, 0f, 0f,
            b, d, 0f, 0f,
            0f, 0f, 1f, 0f,
            tx, ty, 0f, 1f
        )
    }

    /**
     * A02 — GPU preview composition matrix：在 CameraX 已套用旋轉/mirror 的
     * GL 輸出 quad（原點左下）座標系中，選取 displayNormalizedRect 對應的子矩形。
     *
     * 與 CameraX 的 updatedMatrix 相乘（updatedMatrix * glCropQuadMatrix）即可
     * 得到最終 uniform matrix；此矩陣本身不做第二次裁切（no double-crop）。
     */
    fun glCropQuadMatrix(
        rotationDegrees: Int,
        isMirrored: Boolean = false,
        includeCrop: Boolean = true
    ): FloatArray {
        if (!includeCrop) {
            // Preview ViewPort 已套用同一份 CropSpec 裁切（SurfaceEdge cropRect
            // 會傳到 PreviewView）；GPU 不可再裁一次，只保留 CameraX updatedMatrix。
            return floatArrayOf(
                1f, 0f, 0f, 0f,
                0f, 1f, 0f, 0f,
                0f, 0f, 1f, 0f,
                0f, 0f, 0f, 1f
            )
        }
        val rect = displayNormalizedRect(rotationDegrees, isMirrored)
        val x0 = rect.left
        val glY0 = 1f - rect.bottom
        val w = rect.width
        val h = rect.height
        return floatArrayOf(
            w, 0f, 0f, 0f,
            0f, h, 0f, 0f,
            0f, 0f, 1f, 0f,
            x0, glY0, 0f, 1f
        )
    }

    private fun normalizeRotation(rotationDegrees: Int): Int {
        val r = ((rotationDegrees % 360) + 360) % 360
        return (r / 90) * 90
    }

    companion object {
        /**
         * Pure function: calculates the authoritative crop specification for any source
         * image dimensions and target aspect ratio.
         */
        fun calculate(
            sourceWidth: Int,
            sourceHeight: Int,
            targetOption: AspectRatioPolicy.Option,
            exifOrientation: Int = 1,
            sensorRotation: Int = 0,
            isMirrored: Boolean = false,
            filmFormatAspectW: Float = 0f,
            filmFormatAspectH: Float = 0f
        ): CropSpec {
            if (sourceWidth <= 0 || sourceHeight <= 0) {
                val zeroRect = AspectRatioPolicy.CropRect(0, 0, 0, 0)
                val zeroNorm = NormalizedRect(0f, 0f, 0f, 0f)
                return CropSpec(
                    sourceWidth = 0,
                    sourceHeight = 0,
                    targetOption = targetOption,
                    cropRect = zeroRect,
                    normalizedCropRect = zeroNorm
                )
            }

            // R97-08 — 單一裁切權威（SPK-P1-005）。
            //
            // 這裡**不得**再寫一份幾何。過去本檔自己重寫了一份中心裁切，
            // 且 epsilon 用 0.001f，而 AspectRatioPolicy.centerCrop() 用
            // 0.0001f。於是 4001×4000 的來源在目標 1:1 時：
            //   CropSpec 認為「比例已相同、不需裁切」→ 取景器遮罩顯示無裁切
            //   AspectRatioPolicy 認為需裁切 → 匯出 JPEG 實際被裁成 4000×4000
            // 取景器導引與成片因此不一致。現在一律委派，兩者不可能再分岐。
            //
            // C1-LIVE-PREVIEW：管線與 [OutputComposition.compose] 一樣，先底片片幅
            // （filmFormatAspect，物理構圖）再輸出比例（targetOption，最終決定），
            // 兩步都委派 AspectRatioPolicy 的唯一幾何，因此取景器 overlay、
            // 即時預覽視窗與最後 JPEG 是同一份裁切。/ 同一份 cropRect。
            var rect = AspectRatioPolicy.CropRect(0, 0, sourceWidth, sourceHeight)
            if (filmFormatAspectW > 0f && filmFormatAspectH > 0f) {
                val format = AspectRatioPolicy.centerCropForAspect(
                    sourceWidth, sourceHeight, filmFormatAspectW, filmFormatAspectH
                )
                if (format.width > 0 && format.height > 0 &&
                    (format.width != sourceWidth || format.height != sourceHeight)
                ) {
                    rect = format
                }
            }
            val inner = AspectRatioPolicy.centerCrop(rect.width, rect.height, targetOption)
            if (inner.width > 0 && inner.height > 0 &&
                (inner.width != rect.width || inner.height != rect.height || inner.left != 0 || inner.top != 0)
            ) {
                rect = AspectRatioPolicy.CropRect(
                    left = rect.left + inner.left,
                    top = rect.top + inner.top,
                    width = inner.width,
                    height = inner.height
                )
            }
            val cropRect = rect

            val normRect = NormalizedRect(
                left = cropRect.left.toFloat() / sourceWidth.toFloat(),
                top = cropRect.top.toFloat() / sourceHeight.toFloat(),
                width = cropRect.width.toFloat() / sourceWidth.toFloat(),
                height = cropRect.height.toFloat() / sourceHeight.toFloat()
            )

            return CropSpec(
                sourceWidth = sourceWidth,
                sourceHeight = sourceHeight,
                targetOption = targetOption,
                exifOrientation = exifOrientation,
                sensorRotation = sensorRotation,
                isMirrored = isMirrored,
                cropRect = cropRect,
                normalizedCropRect = normRect
            )
        }
    }
}

/** A02 — what the Preview bind verification should do next (pure decision). */
enum class PreviewCropAction { KEEP, RETRY_WITH_BOUND_SIZE, FALLBACK_CROP_FREE }

/** A02 — when a geometry change needs a Preview rebind. */
enum class PreviewRebindPlan { NONE, REBIND_NOW, DEFER }

/**
 * A02 — pure pixel-rotation / rebind / ViewPort-crop policy shared by the
 * CameraManager wiring and JVM tests. No Android framework dependency.
 *
 * CameraX semantics: `CameraInfo.getSensorRotationDegrees(targetRotation)`
 * (and `ResolutionInfo.getRotationDegrees()`) return the **image rotation**
 * (sensor → display target rotation), which is what CropSpec's display/GL
 * projection helpers expect. The display-surface rotation passed to
 * `setTargetRotation(ROTATION_*)` is a different value and must never be
 * fed to those helpers as image rotation.
 */
object PreviewCropPolicy {
    /** Normalizes any degree value to 0/90/180/270. */
    fun normalizeRotationDegrees(degrees: Int): Int {
        val r = ((degrees % 360) + 360) % 360
        return (r / 90) * 90
    }

    /**
     * Image rotation in degrees from the absolute sensor orientation and the
     * display target rotation (both clockwise). Back camera sensor 90 with an
     * upright display (0) yields 90; front camera sensor 270 yields 270.
     */
    fun imageRotationDegrees(sensorOrientationDegrees: Int, targetRotationDegrees: Int): Int =
        normalizeRotationDegrees(sensorOrientationDegrees - targetRotationDegrees)

    /**
     * Prefers the bound stream's own rotation from public
     * `Preview.resolutionInfo?.rotationDegrees`; falls back to the public
     * `CameraInfo.getSensorRotationDegrees(targetRotation)` value before bind.
     */
    fun resolveImageRotation(
        resolutionInfoRotationDegrees: Int?,
        sensorRelativeRotationDegrees: Int?
    ): Int = resolutionInfoRotationDegrees?.let { normalizeRotationDegrees(it) }
        ?: sensorRelativeRotationDegrees?.let { normalizeRotationDegrees(it) }
        ?: 0

    /**
     * Decides the bind verification action for a Preview that may carry a
     * ViewPort crop rect baked before bind.
     *
     * While `bakedCrop` is true the GPU must never apply its own crop, so an
     * unknown bound resolution stays on the safe baked assumption (`KEEP`) and
     * a mismatch is retried once with the bound size; a second mismatch falls
     * back to a crop-free Preview where the GPU owns the crop.
     */
    fun decideAfterBind(
        bakedCrop: Boolean,
        requestedWidth: Int,
        requestedHeight: Int,
        boundWidth: Int?,
        boundHeight: Int?,
        retryUsed: Boolean
    ): PreviewCropAction {
        if (!bakedCrop) return PreviewCropAction.KEEP
        if (requestedWidth <= 0 || requestedHeight <= 0) return PreviewCropAction.KEEP
        if (boundWidth == null || boundHeight == null) return PreviewCropAction.KEEP
        if (boundWidth == requestedWidth && boundHeight == requestedHeight) {
            return PreviewCropAction.KEEP
        }
        return if (!retryUsed) {
            PreviewCropAction.RETRY_WITH_BOUND_SIZE
        } else {
            PreviewCropAction.FALLBACK_CROP_FREE
        }
    }

    /**
     * GPU applies the CropSpec crop only when the attached Preview has NO
     * crop rect baked into its surface stream.
     */
    fun gpuShouldApplyCrop(bakedCrop: Boolean): Boolean = !bakedCrop

    /**
     * Plans a Preview rebind for a film-format / rotation change. While
     * captures are still in flight the rebind is deferred instead of dropped.
     */
    fun planRebind(
        needsRebind: Boolean,
        pendingCaptures: Int,
        canBind: Boolean
    ): PreviewRebindPlan = when {
        !needsRebind -> PreviewRebindPlan.NONE
        pendingCaptures > 0 -> PreviewRebindPlan.DEFER
        canBind -> PreviewRebindPlan.REBIND_NOW
        else -> PreviewRebindPlan.NONE
    }

    /** True when a previously deferred rebind may run now. */
    fun shouldRunDeferredRebind(
        pending: Boolean,
        pendingCaptures: Int,
        canBind: Boolean
    ): Boolean = pending && pendingCaptures == 0 && canBind
}

package com.spektrashoot.app.imaging

import android.graphics.Bitmap
import android.graphics.Matrix
import android.media.ExifInterface
import android.util.Log
import java.io.File

/**
 * P1-1 — 把 EXIF Orientation 正規化政策套到 Android bitmap 的唯一介面。
 *
 * 方向判斷全部委派給 [ExifOrientationPolicy]，這裡只負責建立 Matrix 與
 * 配置新 bitmap；RenderCoordinator 與 ViewModel 共用同一條路徑，避免兩邊
 * 各自維護一份會漂移的 `when`。
 */
object ExifBitmapOrientation {
    private const val TAG = "ExifBitmapOrientation"

    fun apply(file: File, bitmap: Bitmap): Bitmap {
        val orientation = try {
            ExifInterface(file.absolutePath).getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL
            )
        } catch (t: Throwable) {
            ExifInterface.ORIENTATION_NORMAL
        }
        val matrix = Matrix()
        when (ExifOrientationPolicy.transformOf(orientation)) {
            ExifOrientationPolicy.Transform.NONE -> return bitmap
            ExifOrientationPolicy.Transform.FLIP_HORIZONTAL -> matrix.setScale(-1f, 1f)
            ExifOrientationPolicy.Transform.ROTATE_180 -> matrix.setRotate(180f)
            ExifOrientationPolicy.Transform.FLIP_VERTICAL -> {
                matrix.setRotate(180f)
                matrix.postScale(-1f, 1f)
            }
            ExifOrientationPolicy.Transform.TRANSPOSE -> {
                matrix.setRotate(90f)
                matrix.postScale(-1f, 1f)
            }
            ExifOrientationPolicy.Transform.ROTATE_90 -> matrix.setRotate(90f)
            ExifOrientationPolicy.Transform.TRANSVERSE -> {
                matrix.setRotate(-90f)
                matrix.postScale(-1f, 1f)
            }
            ExifOrientationPolicy.Transform.ROTATE_270 -> matrix.setRotate(-90f)
        }
        return try {
            val rotated = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
            if (rotated !== bitmap) bitmap.recycle()
            rotated
        } catch (t: Throwable) {
            Log.w(TAG, "applyExifOrientation 失敗: ${t.message}")
            bitmap
        }
    }
}

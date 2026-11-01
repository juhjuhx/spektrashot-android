package com.spektrashoot.app.camera

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import java.io.File

/**
 * vivo OEM 相機模式：僅透過公開 API（系統相機 Intent / MediaStore hand-off）。
 * 不宣稱任何私有 RAW、內部 ISP buffer 或隱藏 HAL 存取；不繞過任何系統保護。
 * 拍攝結果由系統相機 app 以 JPEG/HEIC 寫入我們提供的暫存檔，再回傳 Uri。
 */
object OemCamera {

    /**
     * 建立一個暫存輸出檔並回傳 (file, uri, intent)。
     * 呼叫端需用 ActivityResultContracts.TakePicture() 啟動。
     */
    fun createCaptureIntent(context: Context): Triple<File, Uri, Intent> {
        val dir = File(context.cacheDir, "oem_capture")
        dir.mkdirs()
        val file = File(dir, "oem_${System.currentTimeMillis()}.jpg")
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val intent = Intent(MediaStore.ACTION_IMAGE_CAPTURE).apply {
            putExtra(MediaStore.EXTRA_OUTPUT, uri)
            addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        }
        return Triple(file, uri, intent)
    }

    /**
     * 以唯讀方式取得系統相簿目錄（供匯入 OEM 結果時參考）。
     */
    fun defaultPicturesDir(): File = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES)
}

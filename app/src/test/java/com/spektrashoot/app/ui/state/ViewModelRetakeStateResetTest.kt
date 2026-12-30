package com.spektrashoot.app.ui.state

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * RG-R99-02 follow-up — retake must fully reset transient darkroom state.
 *
 * `reprocessCurrentPhoto()` sets `isProcessing = true`. If the user taps retake
 * before that preview callback lands, `onRetake()` cancels the task and the
 * token tracker rejects the late callback (it returns early without clearing
 * `isProcessing`). Without resetting `isProcessing` in `onRetake()` itself, the
 * flag stays stuck `true` — so the next darkroom entry shows a phantom
 * "processing" spinner and disables the export action (`DarkroomScreen` gates
 * both on `viewModel.isProcessing`). `cancelCurrentRender()` already resets the
 * flag after cancel; `onRetake()` must be consistent.
 *
 * Source-level contract test: instantiating SpektraShotViewModel in a plain JVM
 * test needs Android Looper/Handler, so this asserts the method body directly —
 * the same established pattern as ViewModelRenderCoordinatorLifecycleTest.
 */
class ViewModelRetakeStateResetTest {

    private val viewModelSource: String by lazy {
        val candidates = listOf(
            "app/src/main/java/com/spektrashoot/app/ui/SpektraShotViewModel.kt",
            "../app/src/main/java/com/spektrashoot/app/ui/SpektraShotViewModel.kt"
        )
        candidates.firstOrNull { File(it).isFile }?.let { File(it).readText() }
            ?: throw AssertionError("SpektraShotViewModel.kt source not found from ${File(".").absolutePath}")
    }

    private fun functionBody(signature: String): String {
        val start = viewModelSource.indexOf(signature)
        assertTrue("$signature not found in SpektraShotViewModel", start >= 0)
        val open = viewModelSource.indexOf('{', start)
        assertTrue("$signature body open brace not found", open >= 0)
        var depth = 0
        var end = open
        for (i in open until viewModelSource.length) {
            when (viewModelSource[i]) {
                '{' -> depth++
                '}' -> {
                    depth--
                    if (depth == 0) { end = i; break }
                }
            }
        }
        return viewModelSource.substring(open, end)
    }

    @Test
    fun onRetakeResetsProcessingFlag() {
        val body = functionBody("fun onRetake()")
        assertTrue(
            "onRetake() must reset isProcessing = false: a cancelled/rejected " +
                "preview callback returns early without clearing the flag, so a " +
                "retake before the callback lands would leave the next darkroom " +
                "entry stuck in a phantom processing state.",
            body.contains("isProcessing = false")
        )
    }

    @Test
    fun onRetakeKeepsExistingStateCleanup() {
        // B02b review2: onRetake() 現在把 preview 清理委派給 clearPreview()。
        // 契約分兩層驗證：onRetake 必須呼叫 clearPreview()（且保留其他清理），
        // clearPreview() 本身必須真的清掉 preview 與 provenance 並推進世代。
        val body = functionBody("fun onRetake()")
        assertTrue("clearFrameEdit() must remain", body.contains("clearFrameEdit()"))
        assertTrue("renderCoordinator.cancel() must remain", body.contains("renderCoordinator.cancel()"))
        assertTrue("resultPhoto must still be cleared", body.contains("resultPhoto = null"))
        assertTrue("onRetake() must delegate preview cleanup to clearPreview()", body.contains("clearPreview()"))

        val clearBody = functionBody("private fun clearPreview()")
        assertTrue("previewBitmap must be cleared by clearPreview()", clearBody.contains("previewBitmap = null"))
        assertTrue("previewIdentity must be cleared by clearPreview()", clearBody.contains("previewIdentity = null"))
        assertTrue("basePreviewBitmap must be cleared by clearPreview()", clearBody.contains("basePreviewBitmap = null"))
        assertTrue("preview provenance must be cleared by clearPreview()", clearBody.contains("previewProvenance.clear()"))
        assertTrue("previewGeneration must advance in clearPreview()", clearBody.contains("previewGeneration++"))
        assertTrue("toneGeneration must advance in clearPreview()", clearBody.contains("toneGeneration++"))
    }
}

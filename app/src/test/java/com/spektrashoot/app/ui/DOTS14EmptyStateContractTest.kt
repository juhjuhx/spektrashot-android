package com.spektrashoot.app.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * DOTS-14 (owner #43 comment 8188353258): error states with a next step, no blank screens,
 * and minimum 48dp touch targets for newly checked controls.
 */
class DOTS14EmptyStateContractTest {

    private fun repoFile(path: String): String {
        val candidates = listOf(path, "../$path", "../../$path")
        return candidates.firstOrNull { File(it).isFile }?.let { File(it).readText() }
            ?: throw AssertionError("$path not found from ${File(".").absolutePath}")
    }

    private val darkroom by lazy {
        repoFile("app/src/main/java/com/spektrashoot/app/ui/DarkroomScreen.kt")
    }
    private val mainActivity by lazy {
        repoFile("app/src/main/java/com/spektrashoot/app/ui/MainActivity.kt")
    }

    @Test
    fun darkroomNullResultShowsEmptyStateWithNextStepInsteadOfBlankScreen() {
        assertFalse(
            "blank-return on missing resultPhoto must be replaced",
            darkroom.contains("viewModel.resultPhoto ?: return")
        )
        assertTrue(darkroom.contains("DarkroomEmptyState(skin = skin, onBack = onRetake)"))
        assertTrue(darkroom.contains("private fun DarkroomEmptyState(skin: CameraSkin, onBack: () -> Unit)"))
        assertTrue(darkroom.contains("\"沒有可檢視的照片\""))
        assertTrue(darkroom.contains("\"返回取景\""))
        assertTrue(darkroom.contains("onClick = onBack"))
        assertTrue(darkroom.contains("尚未完成處理"))
        assertTrue(darkroom.contains("從相簿匯入"))
    }

    @Test
    fun darkroomEmptyStateBackButtonMeets48dpTouchTarget() {
        val idx = darkroom.indexOf("private fun DarkroomEmptyState(")
        assertTrue(idx > 0)
        val body = darkroom.substring(idx)
        assertTrue(body.contains("heightIn(min = 48.dp)"))
    }

    @Test
    fun errorBannerCloseButtonMeets48dpTouchTarget() {
        val idx = mainActivity.indexOf("onClick = { viewModel.errorMessage = null }")
        assertTrue(idx > 0)
        val after = mainActivity.substring(idx, minOf(mainActivity.length, idx + 200))
        assertTrue("error banner close button must use a 48dp touch target:\n$after", after.contains("size(48.dp)"))
        assertFalse(after.contains("size(24.dp)"))
    }
}

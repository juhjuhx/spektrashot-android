package com.spektrashoot.app.ui.state

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * R9.9-B — source contract that the ViewModel actually uses ExportBusyStatePolicy
 * and tracks the persistent export. Constructing SpektraShotViewModel needs an
 * Android Looper, so this asserts the wiring textually (same established
 * pattern as the other ViewModel lifecycle contract tests).
 */
class ExportBusyViewModelWiringTest {

    private val vmSource: String by lazy {
        val candidates = listOf(
            "app/src/main/java/com/spektrashoot/app/ui/SpektraShotViewModel.kt",
            "../app/src/main/java/com/spektrashoot/app/ui/SpektraShotViewModel.kt"
        )
        candidates.firstOrNull { File(it).isFile }?.let { File(it).readText() }
            ?: throw AssertionError("SpektraShotViewModel.kt not found")
    }

    @Test
    fun viewModelTracksExportingState() {
        assertTrue(
            "ViewModel must have an isExporting guard so a slider-driven " +
                "preview completion cannot clear the shared busy flag mid-export",
            vmSource.contains("isExporting")
        )
    }

    @Test
    fun viewModelUsesBusyPolicyForPreviewCompletion() {
        assertTrue(
            "reprocess/preview completion must route through " +
                "ExportBusyStatePolicy.previewCompletionClearsBusy",
            vmSource.contains("ExportBusyStatePolicy.previewCompletionClearsBusy")
        )
    }

    @Test
    fun viewModelUsesBusyPolicyForCancel() {
        assertTrue(
            "explicit cancel must route through " +
                "ExportBusyStatePolicy.previewCancelClearsBusy",
            vmSource.contains("ExportBusyStatePolicy.previewCancelClearsBusy")
        )
    }

    @Test
    fun exportCompletionClearsBothFlags() {
        val occurrences = Regex("isExporting = false").findAll(vmSource).count()
        assertTrue(
            "the export path must clear isExporting on every completion branch " +
                "(original save, media-store save, and failure)",
            occurrences >= 3
        )
    }
}

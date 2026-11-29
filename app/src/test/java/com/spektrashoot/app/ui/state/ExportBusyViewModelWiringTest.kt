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
    fun everyExportCompletionRoutesThroughTheGuard() {
        // R06-R99-02 replaced the plain `isExporting = false` writes with a
        // single identity-checked release: a completion may only clear the busy
        // state when it still owns the active export operation.
        // Plain substring counting keeps this readable (no regex escaping).
        val occurrences = vmSource.split("clearExportBusy(exportId)").size - 1
        assertTrue(
            "every export completion branch (original save, media-store save, " +
                "and failure) must release through clearExportBusy(exportId); found $occurrences",
            occurrences >= 3
        )
        assertTrue(
            "clearExportBusy must consult ExportOperationGuard.completionClearsBusy",
            vmSource.contains("ExportOperationGuard.completionClearsBusy")
        )
        assertTrue(
            "export admission must be refused while another export is in flight",
            vmSource.contains("ExportOperationGuard.canAdmit")
        )
        assertTrue(
            "retake must be refused while an export is in flight",
            vmSource.contains("ExportOperationGuard.canRetake")
        )
    }
}

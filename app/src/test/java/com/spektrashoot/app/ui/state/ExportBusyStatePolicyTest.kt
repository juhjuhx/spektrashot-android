package com.spektrashoot.app.ui.state

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * R9.9-B — the darkroom busy indicator is shared between two independent
 * operations: preview reprocess (fast, cancellable, slider-driven) and the
 * persistent export (runs on renderExecutor, not cancelled by a slider).
 *
 * A preview completion must NOT clear the shared busy flag while an export is
 * still in flight; otherwise the export button re-enables and the spinner
 * disappears mid-export, letting the user start a duplicate export. The export
 * is persistent and its own completion clears the flag.
 */
class ExportBusyStatePolicyTest {

    @Test
    fun previewCompletionClearsBusyWhenNoExportInFlight() {
        assertTrue(
            "with no export running, a finished preview clears the shared busy flag",
            ExportBusyStatePolicy.previewCompletionClearsBusy(isExporting = false)
        )
    }

    @Test
    fun previewCompletionKeepsBusyWhileExportInFlight() {
        assertFalse(
            "a slider-driven preview finishing during an export must not clear " +
                "the busy flag — export is persistent and must keep the button " +
                "disabled and the spinner visible until it completes",
            ExportBusyStatePolicy.previewCompletionClearsBusy(isExporting = true)
        )
    }

    @Test
    fun previewCancelKeepsBusyWhileExportInFlight() {
        assertFalse(
            "explicitly cancelling a preview during an export must likewise not " +
                "clear the busy flag",
            ExportBusyStatePolicy.previewCancelClearsBusy(isExporting = true)
        )
    }

    @Test
    fun previewCancelClearsBusyWhenNoExport() {
        assertTrue(ExportBusyStatePolicy.previewCancelClearsBusy(isExporting = false))
    }
}

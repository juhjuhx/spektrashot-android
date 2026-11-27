package com.spektrashoot.app.ui.state

/**
 * R9.9-B — decides whether a preview-side event may clear the shared darkroom
 * busy flag ([SpektraShotViewModel.isProcessing]).
 *
 * Preview reprocess is fast, cancellable and slider-driven; export is
 * persistent and runs directly on the render executor (a slider change cannot
 * cancel it). Because both write the same Compose-observable flag, a preview
 * completing during an export would otherwise re-enable the export button and
 * hide the spinner mid-export — allowing a duplicate export. The export path
 * owns the flag while it is running.
 */
object ExportBusyStatePolicy {
    fun previewCompletionClearsBusy(isExporting: Boolean): Boolean = !isExporting
    fun previewCancelClearsBusy(isExporting: Boolean): Boolean = !isExporting
}

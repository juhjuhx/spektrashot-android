package com.spektrashoot.app.ui.state

/**
 * R06-R99-02 — admission and completion identity for the persistent export.
 *
 * R9.9-B stopped a *preview* completion from clearing the shared busy flag
 * during an export. Two gaps remained:
 *
 *  1. **Admission** — nothing stopped a second `savePhotoToGallery` from
 *     entering while the first was still in flight. The retake path resets
 *     `isProcessing`, and the save button re-enables as soon as any preview
 *     completion lands, so a second export could race the first on the single
 *     `renderExecutor` and on the same MediaStore target.
 *  2. **Late completion** — a completion callback belonging to an *older*
 *     export could clear `isExporting` / `isProcessing` for the export that is
 *     actually running, re-enabling the UI mid-export and admitting a third.
 *
 * Identity is a monotonic id, not a boolean: booleans cannot tell "the export
 * that finished" from "the export that is running".
 */
object ExportOperationGuard {

    /**
     * @param activeExportId id of the export currently in flight; `0` means none.
     * @return true when a new export may start.
     */
    fun canAdmit(activeExportId: Long): Boolean = activeExportId == 0L

    /**
     * @param completedExportId id carried by the callback that just fired.
     * @param activeExportId id currently in flight; `0` means none.
     * @return true when this completion owns the shared busy state and may
     *   clear it.
     */
    fun completionClearsBusy(completedExportId: Long, activeExportId: Long): Boolean =
        activeExportId != 0L && completedExportId == activeExportId

    /**
     * Retake tears down the darkroom state an in-flight export still reports
     * into, so it is unavailable while an export runs.
     */
    fun canRetake(isExporting: Boolean): Boolean = !isExporting
}

package com.spektrashoot.app.ui.state

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * R06-R99-02 — export *operation identity*.
 *
 * R9.9-B made the export own the shared busy flag while it runs. Two gaps
 * remained:
 *
 *  1. **Admission** — nothing stopped a second `savePhotoToGallery` from
 *     entering while the first was still in flight (the retake path clears
 *     `isProcessing`, and the button re-enables the moment any preview
 *     completion lands).
 *  2. **Late completion** — a completion callback from an *older* export could
 *     clear `isExporting` / `isProcessing` belonging to the *newer* one,
 *     re-enabling the UI mid-export and allowing a third.
 *
 * The fix is a monotonic operation id: admission is refused while one is
 * active, and only the completion whose id still matches the active one may
 * clear the shared state.
 */
class ExportOperationGuardTest {

    @Test
    fun firstExportIsAdmitted() {
        assertTrue(
            "with no export in flight, an export must be admitted",
            ExportOperationGuard.canAdmit(activeExportId = 0L)
        )
    }

    @Test
    fun secondExportIsRefusedWhileFirstIsInFlight() {
        assertFalse(
            "a second export must not enter while one is running — it would " +
                "race the same render executor and the same MediaStore target",
            ExportOperationGuard.canAdmit(activeExportId = 7L)
        )
    }

    @Test
    fun matchingCompletionClearsBusy() {
        assertTrue(
            "the completion of the export that is still the active operation " +
                "must clear the busy flag",
            ExportOperationGuard.completionClearsBusy(
                completedExportId = 7L,
                activeExportId = 7L
            )
        )
    }

    @Test
    fun staleCompletionDoesNotClearBusy() {
        assertFalse(
            "a late callback from an older export must not clear the state of " +
                "the export that is actually running",
            ExportOperationGuard.completionClearsBusy(
                completedExportId = 6L,
                activeExportId = 7L
            )
        )
    }

    @Test
    fun completionAfterReleaseClearsNothing() {
        assertFalse(
            "once the active operation has been released, a late callback must " +
                "not resurrect or clear anything",
            ExportOperationGuard.completionClearsBusy(
                completedExportId = 7L,
                activeExportId = 0L
            )
        )
    }

    @Test
    fun retakeIsBlockedWhileAnExportRuns() {
        assertFalse(
            "retake tears down the darkroom state the in-flight export is " +
                "still reporting into; it must be unavailable during an export",
            ExportOperationGuard.canRetake(isExporting = true)
        )
        assertTrue(
            "with no export running, retake stays available",
            ExportOperationGuard.canRetake(isExporting = false)
        )
    }
}

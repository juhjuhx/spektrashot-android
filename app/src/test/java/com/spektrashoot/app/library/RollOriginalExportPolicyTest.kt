package com.spektrashoot.app.library

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class RollOriginalExportPolicyTest {

    @Test
    fun `DNG keeps the DNG extension and MediaStore MIME type`() {
        assertEquals("dng", RollOriginalExportPolicy.extension("content://media/item/42", "image/dng"))
        assertEquals("image/x-adobe-dng", RollOriginalExportPolicy.mimeType("dng"))
        assertEquals(
            "SpektraShot_roll_1_F012_orig_export-1.dng",
            RollOriginalExportPolicy.displayName("roll/1", 12, "dng", "export-1")
        )
    }

    @Test
    fun `JPEG original is exported as JPEG regardless of stored URI`() {
        assertEquals("jpg", RollOriginalExportPolicy.extension("/private/source/frame.jpg", "image/jpeg"))
        assertEquals("image/jpeg", RollOriginalExportPolicy.mimeType("jpg"))
        assertFalse(RollOriginalExportPolicy.displayName("roll/1", 1, "jpg", "x").contains("/"))
    }
}

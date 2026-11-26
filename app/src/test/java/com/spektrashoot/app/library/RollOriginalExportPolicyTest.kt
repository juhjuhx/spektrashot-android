package com.spektrashoot.app.library

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Issue #35 — port of the PR #12 roll-original export naming/MIME policy.
 *
 * Defect it fixes in the current candidate: savePhotoToGallery()'s "save
 * original" path always writes a `.jpg` / image/jpeg MediaStore entry, even
 * when the source is a DNG. It also leaks private path segments into the
 * display name. The policy derives extension from the real asset/MIME and
 * sanitizes the display name.
 */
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

    @Test
    fun `jpeg extension is normalized to jpg`() {
        assertEquals("jpg", RollOriginalExportPolicy.extension("content://x/frame.jpeg", "image/jpeg"))
    }

    @Test
    fun `display name sanitizes unsafe roll id and suffix characters`() {
        val name = RollOriginalExportPolicy.displayName("roll/../evil", -3, "JPG", "bad/suffix")
        assertFalse("no path traversal", name.contains("/"))
        assertFalse("no dot-dot", name.contains(".."))
        assertTrue("frame number coerced to 000", name.contains("_F000_"))
        assertTrue("extension normalized lowercase", name.endsWith(".jpg"))
    }
}

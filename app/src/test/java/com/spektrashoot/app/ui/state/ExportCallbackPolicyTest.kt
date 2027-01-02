package com.spektrashoot.app.ui.state

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * B02 rework — 匯出回呼 gate 的 JVM 真值表測試（非 grep）。
 *
 * active + snapshot 相符才可寫入/onDone；superseded exportId、photo 改、
 * sourceKey 改、recipe digest 漂移、showOriginal 改 → 一律 stale，不得改寫狀態。
 */
class ExportCallbackPolicyTest {

    private val snapshot = ExportCallbackPolicy.snapshotFor(
        exportId = 7L,
        photoId = "photo-A",
        sourceKey = "src-A",
        showOriginal = false,
        currentRecipeDigest = "digest-r1",
    )

    private fun active(
        snapshot: ExportSnapshot? = this.snapshot,
        activeExportId: Long = 7L,
        currentPhotoId: String? = "photo-A",
        currentSourceKey: String? = "src-A",
        showOriginal: Boolean = false,
        currentRecipeDigest: String = "digest-r1",
    ) = ExportCallbackPolicy.isStillActive(
        snapshot = snapshot,
        activeExportId = activeExportId,
        currentPhotoId = currentPhotoId,
        currentSourceKey = currentSourceKey,
        showOriginal = showOriginal,
        currentRecipeDigest = currentRecipeDigest,
    )

    @Test
    fun snapshotForFreezesIdentityAtSubmit() {
        assertEquals(7L, snapshot.exportId)
        assertEquals("photo-A", snapshot.photoId)
        assertEquals("src-A", snapshot.sourceKey)
        assertEquals(Rendition.RENDERED, snapshot.rendition)
        assertEquals("digest-r1", snapshot.recipeDigest)

        val originalSnapshot = ExportCallbackPolicy.snapshotFor(
            exportId = 8L, photoId = "photo-A", sourceKey = "src-A",
            showOriginal = true, currentRecipeDigest = "anything",
        )
        assertEquals(Rendition.ORIGINAL, originalSnapshot.rendition)
    }

    @Test
    fun activeAndMatchingSnapshotIsStillActiveForRenderedAndOriginal() {
        assertTrue("active + 全部相符 → 可寫入/onDone", active())
        val originalSnapshot = ExportCallbackPolicy.snapshotFor(
            exportId = 8L, photoId = "photo-A", sourceKey = "src-A",
            showOriginal = true, currentRecipeDigest = "digest-r1",
        )
        assertTrue(
            "ORIGINAL active + showOriginal=true + digest 相符 → 可寫入",
            active(
                snapshot = originalSnapshot,
                activeExportId = 8L,
                showOriginal = true,
                currentRecipeDigest = "digest-r1",
            )
        )
    }

    @Test
    fun nullSnapshotIsNeverActive() {
        assertFalse(active(snapshot = null))
    }

    @Test
    fun supersededExportIdIsStale() {
        assertFalse("另一筆 export 已成為 active → stale", active(activeExportId = 8L))
        assertFalse("activeExportId 已 detach 為 0 → stale", active(activeExportId = 0L))
    }

    @Test
    fun photoSwitchMakesLateCallbackStale() {
        assertFalse("已切換到照片 B → A 的晚回呼 stale", active(currentPhotoId = "photo-B"))
        assertFalse("resultPhoto 已清空 → stale", active(currentPhotoId = null))
    }

    @Test
    fun sourceKeyChangeMakesLateCallbackStale() {
        assertFalse("同 photoId 但 sourceKey 改變 → stale", active(currentSourceKey = "src-other"))
        assertFalse("sourceKey 為 null → stale", active(currentSourceKey = null))
    }

    @Test
    fun recipeDigestDriftMakesLateCallbackStale() {
        assertFalse("recipe r1→r2 漂移 → stale", active(currentRecipeDigest = "digest-r2"))
        val originalSnapshot = ExportCallbackPolicy.snapshotFor(
            exportId = 8L, photoId = "photo-A", sourceKey = "src-A",
            showOriginal = true, currentRecipeDigest = "digest-r1",
        )
        assertFalse(
            "ORIGINAL 快照在 recipe digest 漂移後也 stale（顯示狀態已變更）",
            active(
                snapshot = originalSnapshot,
                activeExportId = 8L,
                showOriginal = true,
                currentRecipeDigest = "digest-r2",
            )
        )
    }

    @Test
    fun showOriginalChangeMakesLateCallbackStale() {
        assertFalse(
            "RENDERED 快照遇到 showOriginal=true → stale",
            active(showOriginal = true)
        )
        val originalSnapshot = ExportCallbackPolicy.snapshotFor(
            exportId = 8L, photoId = "photo-A", sourceKey = "src-A",
            showOriginal = true, currentRecipeDigest = "digest-r1",
        )
        assertFalse(
            "ORIGINAL 快照遇到 showOriginal=false → stale",
            active(
                snapshot = originalSnapshot,
                activeExportId = 8L,
                showOriginal = false,
                currentRecipeDigest = "digest-r1",
            )
        )
    }

    @Test
    fun originalSnapshotDigestMatchesOnlyExactFrozenDigest() {
        val originalSnapshot = ExportCallbackPolicy.snapshotFor(
            exportId = 8L, photoId = "photo-A", sourceKey = "src-A",
            showOriginal = true, currentRecipeDigest = "digest-r1",
        )
        assertTrue(
            active(
                snapshot = originalSnapshot,
                activeExportId = 8L,
                showOriginal = true,
                currentRecipeDigest = "digest-r1",
            )
        )
        assertFalse(
            "即使 ORIGINAL，快照 recipe digest 與當前不符也 stale",
            active(
                snapshot = originalSnapshot,
                activeExportId = 8L,
                showOriginal = true,
                currentRecipeDigest = "digest-r2",
            )
        )
    }

    @Test
    fun frozenActiveStampOnlyReadsPrimitiveValuesForIoExecutor() {
        val stamp = ExportCallbackPolicy.stamp(exportId = 12L, stateEpoch = 3L)
        assertTrue(stamp.isStillActive(activeExportId = 12L, currentStateEpoch = 3L))
        assertFalse("新匯出取代舊 exportId → stale", stamp.isStillActive(13L, 3L))
        assertFalse("active 已清 → stale", stamp.isStillActive(0L, 3L))
        assertFalse("換圖/改配方/取消遞增 epoch → stale", stamp.isStillActive(12L, 4L))
        assertFalse("exportId=0 的 stamp 不得 active", ExportCallbackPolicy.stamp(0L, 3L).isStillActive(0L, 3L))
    }
}

package com.spektrashoot.app

import com.spektrashoot.app.library.ContactSheetSourcePolicy
import com.spektrashoot.app.library.PhotoEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * F-21-01 — Contact Sheet 來源卷一致性。
 *
 * 缺陷：`exportContactSheet()` 用 `activeRollId` 決定 rollId，卻用 `currentRoll`
 * （Detail 畫面瀏覽中的卷）決定卷名/片幅 → 拍 A、瀏覽 B 時會輸出
 * 「B 名稱 + A 照片」。且沒有 activeRollId 就完全不能輸出 B。
 *
 * 修復：API 接收明確 rollId；卷名、照片、Frame、Metadata 全部由同一 rollId
 * 從 Repository 讀取，不依賴 activeRollId / currentRoll 這類可變 UI 狀態。
 */
class ContactSheetRollOwnershipTest {

    private fun photo(id: String, rollId: String, frame: Int) = PhotoEntity(
        photoId = id, rollId = rollId, frameNumber = frame,
        originalAssetUri = "orig/$id.jpg", processedAssetUri = null,
        recipeSnapshotJson = null, captureTimestamp = 1L,
        renderStatus = "raw_only", sha256 = null
    )

    private val rollA = ContactSheetSourcePolicy.RollFacts("A", "Roll A", "kodak_portra_400", 36)
    private val rollB = ContactSheetSourcePolicy.RollFacts("B", "Roll B", "ilford_hp5", 72)
    private val facts = mapOf("A" to rollA, "B" to rollB)
    private val photosByRoll = mapOf(
        "A" to listOf(photo("a1", "A", 1), photo("a2", "A", 2)),
        "B" to listOf(photo("b1", "B", 1), photo("b2", "B", 2), photo("b3", "B", 3))
    )

    @Test
    fun `shooting A while browsing B and exporting B outputs only B data`() {
        // activeRollId = A（拍攝中），currentRoll = B（瀏覽中），明確要求輸出 B。
        val src = ContactSheetSourcePolicy.resolve(
            explicitRollId = "B",
            activeRollId = "A",
            browsingRollId = "B",
            facts = facts,
            photosByRoll = photosByRoll
        )
        assertTrue(src.valid)
        assertEquals("B", src.rollId)
        assertEquals("Roll B", src.sheetName)
        assertEquals("ilford_hp5", src.filmLabel)
        assertEquals(listOf("b1", "b2", "b3"), src.photos.map { it.photoId })
        assertTrue("no A photo may leak into B's sheet", src.photos.none { it.rollId == "A" })
    }

    @Test
    fun `B exports even when there is no activeRollId`() {
        val src = ContactSheetSourcePolicy.resolve(
            explicitRollId = "B", activeRollId = null, browsingRollId = "B",
            facts = facts, photosByRoll = photosByRoll
        )
        assertTrue("explicit rollId must not depend on activeRollId", src.valid)
        assertEquals("Roll B", src.sheetName)
        assertEquals(3, src.photos.size)
    }

    @Test
    fun `A photos never appear under B metadata`() {
        val src = ContactSheetSourcePolicy.resolve("B", "A", null, facts, photosByRoll)
        assertEquals("Roll B", src.sheetName)
        assertTrue(src.photos.all { it.rollId == "B" })
        assertFalse(src.photos.any { it.rollId == "A" })
    }

    @Test
    fun `every photo belongs to the resolved roll and frame stays in range`() {
        val src = ContactSheetSourcePolicy.resolve("A", "B", "B", facts, photosByRoll)
        assertTrue(src.photos.all { it.rollId == "A" && it.frameNumber in 1..36 })
    }

    @Test
    fun `unknown explicit rollId is rejected instead of falling back to activeRollId`() {
        val src = ContactSheetSourcePolicy.resolve("NO_SUCH", "A", "B", facts, photosByRoll)
        assertFalse("must not silently fall back to another roll", src.valid)
        assertEquals("ROLL_NOT_FOUND", src.reason)
        assertTrue(src.photos.isEmpty())
    }

    @Test
    fun `missing explicit rollId is rejected (no implicit activeRollId fallback)`() {
        val src = ContactSheetSourcePolicy.resolve(null, "A", "B", facts, photosByRoll)
        assertFalse(src.valid)
        assertEquals("EXPLICIT_ROLL_ID_REQUIRED", src.reason)
    }

    @Test
    fun `config and export metadata use the same resolved roll`() {
        val src = ContactSheetSourcePolicy.resolve("B", "A", "B", facts, photosByRoll)
        val meta = ContactSheetSourcePolicy.metadata(src)
        assertEquals("B", meta["rollId"])
        assertEquals("Roll B", meta["sheetName"])
        assertEquals("ilford_hp5", meta["filmLabel"])
        assertEquals(src.photos.size, meta["photoCount"])
    }
}

package com.spektrashoot.app.library

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * B-2 #107 — 單張成片重啟讀回契約。
 *
 * 純政策測試覆蓋：重啟讀回、兩張照片互不覆蓋、重試、失敗／取消不寫假成功。
 * 結構契約測試確認 production 真的用 photoId 的 Room UPDATE、先持久化再提交、
 * 且 savePhotoToGallery（frameRef == null）與 finishSingleWithExport 都走同一條。
 */
class SinglePhotoPersistencePolicyTest {

    private fun initialRows(): Map<String, SinglePhotoPersistencePolicy.Row> = mapOf(
        "photo-a" to SinglePhotoPersistencePolicy.Row(
            photoId = "photo-a",
            rollId = null,
            originalAssetUri = "/durable/a_orig.dng",
            processedAssetUri = null,
            renderStatus = SinglePhotoPersistencePolicy.RAW_ONLY_STATUS
        ),
        "photo-b" to SinglePhotoPersistencePolicy.Row(
            photoId = "photo-b",
            rollId = null,
            originalAssetUri = "/durable/b_orig.dng",
            processedAssetUri = null,
            renderStatus = SinglePhotoPersistencePolicy.RAW_ONLY_STATUS
        )
    )

    @Test
    fun commitThenRestartReadBackReturnsDurableProcessedFileAndKeepsOriginal() {
        val path = "/durable/proc/a_proc.jpg"
        val committed = SinglePhotoPersistencePolicy.commit(
            initialRows(), "photo-a", path,
            SinglePhotoPersistencePolicy.successRenderStatus(
                spectralRequested = true, actuallySpectralFull = true
            )
        )
        assertNotNull(committed)
        // 模擬重啟：只從（新的）列集合讀回，不依賴任何記憶體 resultPhoto。
        val readBack = SinglePhotoPersistencePolicy.readBack(committed!!["photo-a"])
        assertNotNull(readBack)
        assertEquals(path, readBack!!.processedAssetUri)
        assertEquals(DevelopmentStatusPolicy.FRAME_DEVELOPED, readBack.renderStatus)
        assertEquals("/durable/a_orig.dng", readBack.originalAssetUri)
        assertNull(SinglePhotoPersistencePolicy.readBack(committed["photo-b"]))
    }

    @Test
    fun twoPhotosDoNotOverwriteEachOther() {
        var rows = initialRows()
        rows = SinglePhotoPersistencePolicy.commit(
            rows, "photo-a", "/durable/proc/a_proc.jpg", DevelopmentStatusPolicy.FRAME_DEVELOPED
        )!!
        rows = SinglePhotoPersistencePolicy.commit(
            rows, "photo-b", "/durable/proc/b_proc.jpg", DevelopmentStatusPolicy.FRAME_DEVELOPED_FAST
        )!!
        assertEquals("/durable/proc/a_proc.jpg", rows.getValue("photo-a").processedAssetUri)
        assertEquals("/durable/proc/b_proc.jpg", rows.getValue("photo-b").processedAssetUri)
        assertEquals(DevelopmentStatusPolicy.FRAME_DEVELOPED, rows.getValue("photo-a").renderStatus)
        assertEquals(DevelopmentStatusPolicy.FRAME_DEVELOPED_FAST, rows.getValue("photo-b").renderStatus)
        assertEquals("/durable/a_orig.dng", rows.getValue("photo-a").originalAssetUri)
        assertEquals("/durable/b_orig.dng", rows.getValue("photo-b").originalAssetUri)
        assertEquals(2, rows.size)
    }

    @Test
    fun retryAfterFailureOnlyCommitsTerminalSuccess() {
        val rows = initialRows()
        // 失敗：不可提交（canCommit=false，且 "failed" 非終態）。
        assertFalse(SinglePhotoPersistencePolicy.canCommit(false, "/durable/x.jpg", true))
        assertNull(
            SinglePhotoPersistencePolicy.commit(
                rows, "photo-a", "/durable/proc/x.jpg", DevelopmentStatusPolicy.FRAME_FAILED
            )
        )
        assertNull(
            SinglePhotoPersistencePolicy.commit(
                rows, "photo-a", "/durable/proc/x.jpg",
                SinglePhotoPersistencePolicy.RAW_ONLY_STATUS
            )
        )
        // 重試成功：同一 photoId 可再次提交，更新成片路徑，不影響另一張。
        val retried = SinglePhotoPersistencePolicy.commit(
            rows, "photo-a", "/durable/proc/a_retry.jpg", DevelopmentStatusPolicy.FRAME_DEVELOPED
        )!!
        assertEquals("/durable/proc/a_retry.jpg", retried.getValue("photo-a").processedAssetUri)
        assertNull(retried.getValue("photo-b").processedAssetUri)
        // 再次重拍／重編：覆蓋同一 photoId 的成片指標，原圖仍保留。
        val rewritten = SinglePhotoPersistencePolicy.commit(
            retried, "photo-a", "/durable/proc/a_edit2.jpg", DevelopmentStatusPolicy.FRAME_DEVELOPED_FAST
        )!!
        assertEquals("/durable/proc/a_edit2.jpg", rewritten.getValue("photo-a").processedAssetUri)
        assertEquals("/durable/a_orig.dng", rewritten.getValue("photo-a").originalAssetUri)
    }

    @Test
    fun failureCancelAndStaleCallbacksNeverWriteFakeSuccess() {
        assertFalse(SinglePhotoPersistencePolicy.canCommit(false, "/durable/x.jpg", true))
        assertFalse(SinglePhotoPersistencePolicy.canCommit(true, "/durable/x.jpg", false))
        assertFalse(SinglePhotoPersistencePolicy.canCommit(true, "", true))
        assertFalse(SinglePhotoPersistencePolicy.canCommit(true, null, true))

        val rows = initialRows()
        // 取消／過期回呼直接跳過提交；未知 id 與已歸卷列也不可被單張路徑寫入。
        assertNull(SinglePhotoPersistencePolicy.commit(rows, "missing", "/durable/x.jpg", DevelopmentStatusPolicy.FRAME_DEVELOPED))
        val rolled = rows + ("photo-r" to SinglePhotoPersistencePolicy.Row(
            photoId = "photo-r", rollId = "roll-1", originalAssetUri = "/durable/r.dng",
            processedAssetUri = null, renderStatus = "pending", frameNumber = 1
        ))
        assertNull(SinglePhotoPersistencePolicy.commit(rolled, "photo-r", "/durable/x.jpg", DevelopmentStatusPolicy.FRAME_DEVELOPED))
        // FAST 降級誠實標示 developed_fast，不冒充完整光譜。
        assertEquals(
            DevelopmentStatusPolicy.FRAME_DEVELOPED_FAST,
            SinglePhotoPersistencePolicy.successRenderStatus(
                spectralRequested = true, actuallySpectralFull = false
            )
        )
        assertEquals(
            DevelopmentStatusPolicy.FRAME_DEVELOPED,
            SinglePhotoPersistencePolicy.successRenderStatus(
                spectralRequested = false, actuallySpectralFull = false
            )
        )
    }

    private fun repoFile(path: String): String {
        val candidates = listOf(path, "../$path", "../../$path")
        return candidates.firstOrNull { File(it).isFile }?.let { File(it).readText() }
            ?: throw AssertionError("$path not found from ${File(".").absolutePath}")
    }

    @Test
    fun productionUsesPhotoIdQueryAndGatedCommit() {
        val dao = repoFile("app/src/main/java/com/spektrashoot/app/library/FilmRollDao.kt")
        assertTrue(dao.contains("suspend fun updateSinglePhotoDevelopment"))
        assertTrue(dao.contains("WHERE photoId = :photoId"))
        assertTrue(dao.contains("SET renderStatus = :status, processedAssetUri = :processedUri"))

        val repo = repoFile("app/src/main/java/com/spektrashoot/app/library/FilmRollRepository.kt")
        assertTrue(repo.contains("suspend fun commitSingleDevelopment("))
        assertTrue(repo.contains("DevelopmentStatusPolicy.isTerminalDeveloped(renderStatus)"))
        assertTrue(repo.contains("current.rollId != null"))
        assertTrue(repo.contains("dao.updateSinglePhotoDevelopment(photoId, processedUri, renderStatus) > 0"))

        val vm = repoFile("app/src/main/java/com/spektrashoot/app/ui/SpektraShotViewModel.kt")
        val finishStart = vm.indexOf("private fun finishSingleWithExport(")
        val finishEnd = vm.indexOf("private fun captureWithFilmRollMode(")
        assertTrue(finishStart > 0 && finishEnd > finishStart)
        val finish = vm.substring(finishStart, finishEnd)
        assertTrue(finish.contains("SinglePhotoPersistencePolicy.canCommit("))
        assertTrue(finish.contains("filmRollRepository.commitSingleDevelopment("))
        // 過期回呼必須在提交 Room 前被擋掉，且不再用記憶體當成功依據。
        val acceptIdx = finish.indexOf("darkroomPreviewTracker.accept(exportToken, sourceKey)")
        val commitIdx = finish.indexOf("filmRollRepository.commitSingleDevelopment(")
        assertTrue(acceptIdx in 1 until commitIdx)

        // savePhotoToGallery（frameRef == null）走同一條持久化 + photoId 回寫。
        val helperStart = vm.indexOf("private suspend fun persistSingleSaveBack(")
        val helperEnd = vm.indexOf("fun savePhotoToGallery(")
        assertTrue(helperStart > 0 && helperEnd > helperStart)
        val helper = vm.substring(helperStart, helperEnd)
        assertTrue(helper.contains("DurableAssetStore.save("))
        assertTrue(helper.contains("DurableAssetStore.canCommit(durable, app.cacheDir)"))
        assertTrue(helper.contains("appFilesRoot = app.filesDir"))
        assertTrue(helper.contains("filmRollRepository.commitSingleDevelopment(photoId, path, status)"))
        assertTrue(vm.contains("if (saved && frameRef == null)"))
        assertTrue(vm.contains("val persisted = persistSingleSaveBack("))

        // 暗房卷格存回補上漏傳的 appFilesRoot。
        val frameStart = vm.indexOf("private fun persistFrameSaveBack(")
        val frame = vm.substring(frameStart, helperStart)
        assertTrue(frame.contains("appFilesRoot = app.filesDir"))
        assertTrue(frame.contains("filmRollRepository.commitDevelopedFrame("))
    }
}

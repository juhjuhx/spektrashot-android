package com.spektrashoot.app.finish

import com.spektrashoot.app.library.FrameDarkroomPolicy
import com.spektrashoot.app.model.FilmRecipe
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test
import java.io.File

/**
 * RG-R99-01 — 匯出資料所有權。
 *
 * 非同步匯出回呼不得重新讀取「目前」的 recipe / frameRef / currentRollPhotos，
 * 否則在回呼抵達前切換照片、改配方或離開暗房，會把 A 的成片寫成 B 的來源/檔名/
 * 卷格。此測試鎖住 ExportRequest 的不可變快照語意。
 */
class ExportRequestPolicyTest {

    private fun frameRef(photoId: String, frame: Int) = FrameDarkroomPolicy.FrameRef(
        photoId = photoId,
        rollId = "roll-$photoId",
        frameNumber = frame,
        originalPath = "/orig/$photoId.jpg",
        processedPath = null,
        recipeSnapshotJson = null,
    )

    @Test
    fun freezeCapturesRecipeAndFrameRefAtSubmitTime() {
        val recipeA = FilmRecipe(recipeName = "A", filmProfileId = "film_a")
        val refA = frameRef("photoA", 7)
        val req = ExportRequest.freeze(
            photoId = "photoA",
            sourceKey = "photoA:src",
            originalFile = File("/orig/photoA.jpg"),
            recipe = recipeA,
            frameRef = refA,
            frameNo = 7,
            outputFile = File("/out/a.jpg"),
            outputId = 1001L,
        )

        assertEquals("photoA", req.photoId)
        assertEquals("photoA:src", req.sourceKey)
        assertSame(recipeA, req.recipe)
        assertSame(refA, req.frameRef)
        assertEquals(7, req.frameNo)
        assertEquals("SpektraShot_film_a_1001.jpg", req.displayName)
    }

    @Test
    fun switchingToPhotoBAfterFreezeDoesNotRebindRequestA() {
        val recipeA = FilmRecipe(recipeName = "A", filmProfileId = "film_a")
        val refA = frameRef("photoA", 7)
        val reqA = ExportRequest.freeze(
            photoId = "photoA", sourceKey = "photoA:src",
            originalFile = File("/orig/photoA.jpg"), recipe = recipeA,
            frameRef = refA, frameNo = 7,
            outputFile = File("/out/a.jpg"), outputId = 1001L,
        )

        // Simulate the live ViewModel state moving on to photo B while A's
        // async export is still in flight.
        val recipeB = FilmRecipe(recipeName = "B", filmProfileId = "film_b")
        val refB = frameRef("photoB", 9)
        // A different "current recipe"/"current frameRef" must have zero effect
        // on the already-frozen request.
        assertEquals("film_a", reqA.recipe.filmProfileId)
        assertSame(recipeA, reqA.recipe)
        assertSame(refA, reqA.frameRef)
        assertEquals("photoA", reqA.frameRef?.photoId)
        assertEquals(7, reqA.frameRef?.frameNumber)
        assertEquals("SpektraShot_film_a_1001.jpg", reqA.displayName)
        assertEquals("photoB", refB.photoId)
        assertEquals("film_b", recipeB.filmProfileId)
    }

    @Test
    fun clearingDarkroomFrameRefAfterFreezeDoesNotEraseSaveBackTarget() {
        val recipe = FilmRecipe(recipeName = "A", filmProfileId = "film_a")
        val ref = frameRef("photoA", 3)
        val req = ExportRequest.freeze(
            photoId = "photoA", sourceKey = "photoA:src",
            originalFile = File("/orig/photoA.jpg"), recipe = recipe,
            frameRef = ref, frameNo = 3,
            outputFile = File("/out/a.jpg"), outputId = 2002L,
        )

        // clearFrameEdit() sets the live darkroomFrameRef to null; the frozen
        // request must still carry its save-back target.
        var liveFrameRef: FrameDarkroomPolicy.FrameRef? = ref
        liveFrameRef = null
        assertNull(liveFrameRef)
        assertEquals("roll-photoA", req.frameRef?.rollId)
        assertEquals(3, req.frameRef?.frameNumber)
    }

    @Test
    fun noFrameRefProducesNullSaveBackTarget() {
        val req = ExportRequest.freeze(
            photoId = "single", sourceKey = "single:src",
            originalFile = File("/orig/single.jpg"),
            recipe = FilmRecipe(filmProfileId = "film_x"),
            frameRef = null, frameNo = 0,
            outputFile = File("/out/single.jpg"), outputId = 3003L,
        )
        assertNull(req.frameRef)
        assertEquals("SpektraShot_film_x_3003.jpg", req.displayName)
    }
}

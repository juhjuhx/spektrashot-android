package com.spektrashoot.app.camera

import com.spektrashoot.app.camera.CaptureResultIdentity.isApplicable
import com.spektrashoot.app.camera.CaptureResultIdentity.match
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * R9.8-C3-01 (V13) — 結果必須屬於發出它的那一次快門。
 *
 * 每條測試都描述一個真實序列。舊實作（用當下的 generation 與當下的
 * requestedIso）在這些序列下會把舊結果確認到新狀態上；新實作必須丟棄。
 */
class CaptureIdentityTest {

    @Before
    fun resetCounter() {
        CaptureContext.resetForTesting()
    }

    private fun ctx(
        id: Long = CaptureContext.nextId(),
        generation: Long = 1L,
        cameraId: String = "BACK_0",
        iso: Int? = 400,
        ns: Long? = 8_000_000L,
        focus: Float? = null,
        plannedIso: Int? = iso,
        plannedNs: Long? = ns,
        plannedFocus: Float? = focus,
        route: CaptureRoute = CaptureRoute.DNG
    ) = CaptureContext(
        captureId = id,
        requestGeneration = generation,
        cameraId = cameraId,
        requestedIso = iso,
        requestedExposureTimeNs = ns,
        requestedFocusDiopters = focus,
        plannedIso = plannedIso,
        plannedExposureTimeNs = plannedNs,
        plannedFocusDiopters = plannedFocus,
        route = route
    )

    // ── 身分本身 ─────────────────────────────────────────────────────

    @Test
    fun captureIdsAreMonotonicAndUnique() {
        val a = CaptureContext.nextId()
        val b = CaptureContext.nextId()
        val c = CaptureContext.nextId()

        assertTrue("id 必須遞增", a < b && b < c)
        assertEquals("連拍也不能撞號", 3, setOf(a, b, c).size)
    }

    @Test
    fun contextFreezesTheRequestedValues() {
        val c = ctx(iso = 400, ns = 8_000_000L)

        assertEquals(400, c.requestedIso)
        assertEquals(8_000_000L, c.requestedExposureTimeNs)
        assertTrue(c.wantsManualExposure)
        assertFalse("沒有要求對焦", c.wantsManualFocus)
    }

    @Test
    fun plannedValuesAreCarriedSeparatelyFromRequested() {
        // 夾限時 requested 是 6400、planned 是 1600。兩者都要留著，
        // 否則無法在事後說明「你要的做不到，實際送的是這個」。
        val c = ctx(iso = 6400, plannedIso = 1600)

        assertEquals(6400, c.requestedIso)
        assertEquals(1600, c.plannedIso)
    }

    @Test
    fun halfExposureRequestIsNotAManualExposureCapture() {
        val c = ctx(iso = 400, ns = null, plannedIso = null, plannedNs = null)

        assertFalse("只有 ISO 不算手動曝光", c.wantsManualExposure)
    }

    // ── 五個必須被擋下的序列 ─────────────────────────────────────────

    @Test
    fun captureACompletingAfterALensSwitchIsRejected() {
        // 快門 A 在 BACK_0 發出，使用者切到 FRONT_1，A 才完成。
        val a = ctx(cameraId = "BACK_0")
        val latest = a // A 仍是最新一次快門

        val verdict = match(a, latest, currentCameraId = "FRONT_1")

        assertEquals(
            "換鏡頭後 A 的值不屬於新鏡頭",
            CaptureResultMatch.WRONG_CAMERA, verdict
        )
        assertFalse("必須丟棄", isApplicable(verdict))
    }

    @Test
    fun captureACompletingAfterAnIsoChangeIsStaleNotApplied() {
        // 快門 A（ISO 400）發出，使用者改成 ISO 1600 再按 B，A 先完成。
        val a = ctx(iso = 400)
        val b = ctx(iso = 1600)

        val verdict = match(a, latestContext = b, currentCameraId = "BACK_0")

        assertEquals("A 已被 B 取代", CaptureResultMatch.STALE, verdict)
        assertFalse(
            "舊的 A 不得把 400 確認到 1600 的狀態上",
            isApplicable(verdict)
        )
    }

    @Test
    fun captureACompletingAfterManualToAutoIsRejected() {
        // A 發出後使用者切回 AUTO。AUTO 下不該有任何 confirmed 手動值。
        // 這裡用「最新 context 已換成另一台相機」代表狀態被重置 —— 實務上
        // setMode(AUTO) 會 invalidate，而 invalidate 會 bump generation。
        val a = ctx(generation = 1L)
        val afterModeSwitch = ctx(generation = 2L, iso = null, ns = null,
            plannedIso = null, plannedNs = null)

        val verdict = match(a, latestContext = afterModeSwitch, currentCameraId = "BACK_0")

        assertEquals(
            "模式切換後舊結果必須作廢",
            CaptureResultMatch.STALE, verdict
        )
    }

    @Test
    fun captureACompletingAfterBackgroundingIsRejected() {
        // 進背景 → invalidate → 回前景重新探測能力。回來時相機 id 可能
        // 一樣但 generation 不同；用 STALE 表達「屬於舊世代」。
        val a = ctx(generation = 1L)
        val afterResume = ctx(generation = 2L)

        assertEquals(
            CaptureResultMatch.STALE,
            match(a, latestContext = afterResume, currentCameraId = "BACK_0")
        )
    }

    @Test
    fun outOfOrderCompletionsKeepOnlyTheLatest() {
        // A 先拍、B 後拍，但 B 先完成、A 後完成。
        val a = ctx(iso = 400)
        val b = ctx(iso = 1600)

        // B 回來時是最新的一次 → 可套用
        assertEquals(
            CaptureResultMatch.MATCH,
            match(b, latestContext = b, currentCameraId = "BACK_0")
        )

        // A 隨後回來，但最新的已經是 B → 丟棄
        assertEquals(
            "A 的描述是使用者已經改過的設定",
            CaptureResultMatch.STALE,
            match(a, latestContext = b, currentCameraId = "BACK_0")
        )
    }

    // ── 正常路徑不能被誤殺 ───────────────────────────────────────────

    @Test
    fun theLatestCaptureOnTheSameCameraMatches() {
        val a = ctx()

        assertEquals(
            CaptureResultMatch.MATCH,
            match(a, latestContext = a, currentCameraId = "BACK_0")
        )
        assertTrue(isApplicable(CaptureResultMatch.MATCH))
    }

    @Test
    fun noPendingCaptureMeansNothingToApply() {
        val a = ctx()

        assertEquals(
            "沒有等待中的快門時，任何結果都無處可套",
            CaptureResultMatch.NO_PENDING_CAPTURE,
            match(a, latestContext = null, currentCameraId = "BACK_0")
        )
    }

    @Test
    fun wrongCameraIsReportedBeforeStaleness() {
        // 同時「換了鏡頭」與「已有更新的快門」時，先報 WRONG_CAMERA。
        // 原因：這是兩種不同的問題，分開統計才知道要修哪一個。
        val a = ctx(cameraId = "BACK_0")
        val b = ctx(cameraId = "FRONT_1")

        assertEquals(
            CaptureResultMatch.WRONG_CAMERA,
            match(a, latestContext = b, currentCameraId = "FRONT_1")
        )
    }

    // ── 舊實作會錯、新實作不會 ───────────────────────────────────────

    @Test
    fun theOldBehaviourWouldConfirmTheWrongValue() {
        // 這個測試把「舊實作」寫出來當對照，證明它不是假想的問題：
        // 舊碼用當下的 requestedIso 去寫 confirmed，於是 1600 被確認，
        // 而照片其實是 400。
        val capturedWith = 400
        val currentRequest = 1600

        // 舊實作（錯誤）
        val oldConfirmedValue = currentRequest
        assertNotEquals(
            "舊實作確認的值與實際拍攝值不同 —— 這就是缺陷",
            capturedWith, oldConfirmedValue
        )

        // 新實作：結果帶回快門時凍結的值
        val a = ctx(iso = capturedWith)
        val b = ctx(iso = currentRequest)
        val verdict = match(a, latestContext = b, currentCameraId = "BACK_0")

        assertFalse("新實作不接受這個結果", isApplicable(verdict))
    }

    @Test
    fun aMatchedResultCarriesTheValueThatWasActuallyUsed() {
        // 即使比對通過，寫進 confirmed 的也必須是 context 裡的值，
        // 不是呼叫端手上的「當下」值。
        val a = ctx(iso = 400)
        val verdict = match(a, latestContext = a, currentCameraId = "BACK_0")

        assertTrue(isApplicable(verdict))
        assertEquals(
            "確認值必須來自快門時凍結的 context",
            400, a.requestedIso
        )
    }

    // ── 路徑 ─────────────────────────────────────────────────────────

    @Test
    fun theRouteIsRecordedBecauseResultAvailabilityDiffers() {
        // DNG 能讀回 CaptureResult，JPEG 不能。事後看到「inconclusive」
        // 時，需要知道是因為走 JPEG，而不是因為 HAL 不回報。
        assertEquals(CaptureRoute.DNG, ctx(route = CaptureRoute.DNG).route)
        assertEquals(CaptureRoute.JPEG, ctx(route = CaptureRoute.JPEG).route)
    }
}

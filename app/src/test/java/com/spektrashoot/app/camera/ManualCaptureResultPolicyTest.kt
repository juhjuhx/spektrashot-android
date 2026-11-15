package com.spektrashoot.app.camera

import com.spektrashoot.app.camera.ManualCaptureResultPolicy.RawProbeVerdict
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * R9.8-C3-05 — RAW/DNG 快門失敗與恢復。
 *
 * 這組測試守的是三件在真機上會直接傷到使用者的事：
 *
 *  1. 失敗後不得留下半成品檔（0 byte 或截斷的 DNG 會出現在相簿裡）。
 *  2. 失敗後不得宣稱手動值已套用。
 *  3. 失敗原因必須可顯示，不能是空字串。
 *
 * 以及一件容易被「善意」破壞的事：
 *
 *  4. `RawInputModule.probe` 說「不是 DNG」**不代表檔案壞了**。DNG IFD 在
 *     各廠 HAL 上有差異，probe 只讀第一段 IFD；一張能開的 RAW_SENSOR 產物
 *     可能 probe 不過。把 probe 的否定當成失敗會丟掉使用者的照片。
 */
class ManualCaptureResultPolicyTest {

    private fun successFacts(
        fileExists: Boolean = true,
        length: Long = 25_000_000L,
        note: String = "manual=confirmed",
        probe: RawProbeVerdict? = RawProbeVerdict.VALID_DNG
    ) = ManualCaptureResultPolicy.Facts(
        engineReportedSuccess = true,
        fileExists = fileExists,
        fileLengthBytes = length,
        manualControlNote = note,
        rawProbeVerdict = probe
    )

    private fun failureFacts(
        reason: String? = "CAPTURE_FAILED",
        fileExists: Boolean = false,
        length: Long = 0L,
        note: String = "manual=unknown"
    ) = ManualCaptureResultPolicy.Facts(
        engineReportedSuccess = false,
        fileExists = fileExists,
        fileLengthBytes = length,
        manualControlNote = note,
        engineFailureReason = reason
    )

    // ── 失敗：不交付、要刪檔、不宣稱已套用 ────────────────────────────

    @Test
    fun engineFailureDeliversNothing() {
        val v = ManualCaptureResultPolicy.decide(failureFacts())

        assertFalse("引擎失敗時不得交付檔案", v.deliverFile)
        assertNotNull("必須有可顯示的錯誤", v.errorMessage)
        assertNull("失敗時沒有成功訊息", v.userMessage)
    }

    @Test
    fun engineFailureNeverClaimsTheManualValuesApplied() {
        val v = ManualCaptureResultPolicy.decide(failureFacts(note = "manual=confirmed"))

        assertFalse(
            "即使 note 字串說 confirmed，檔案沒寫成就是沒套用",
            v.manualOutcome.applied
        )
        assertFalse(v.manualOutcome.isConfirmed)
        assertFalse(
            "沒有檔案就不可能是 inconclusive",
            v.manualOutcome.isInconclusive
        )
        assertNotNull(v.manualOutcome.failureReason)
    }

    @Test
    fun failureReasonIsNeverBlank() {
        val v = ManualCaptureResultPolicy.decide(failureFacts(reason = "   "))

        assertNotNull(v.errorMessage)
        assertTrue(
            "空白原因必須被替換成可辨識的字串，實際=${v.errorMessage}",
            v.errorMessage!!.isNotBlank()
        )
        assertFalse(
            "不得留下只有前綴的空訊息",
            v.errorMessage!!.endsWith(":  / $DEVICE_PENDING")
        )
    }

    @Test
    fun missingOutputFileIsNamedAsSuch() {
        val v = ManualCaptureResultPolicy.decide(
            ManualCaptureResultPolicy.Facts(
                engineReportedSuccess = true, // 引擎說成功…
                fileExists = false, // …但檔案不在
                fileLengthBytes = 0L,
                manualControlNote = "manual=confirmed"
            )
        )

        assertFalse("引擎說成功不算數，檔案才是證據", v.deliverFile)
        assertTrue(
            "原因必須指出檔案不見了，實際=${v.errorMessage}",
            v.errorMessage!!.contains("OUTPUT_FILE_MISSING")
        )
    }

    @Test
    fun zeroByteOutputIsAFailureNotASuccess() {
        val v = ManualCaptureResultPolicy.decide(
            ManualCaptureResultPolicy.Facts(
                engineReportedSuccess = true,
                fileExists = true,
                fileLengthBytes = 0L,
                manualControlNote = "manual=confirmed"
            )
        )

        assertFalse("0 byte 的 DNG 不是照片", v.deliverFile)
        assertTrue(
            "原因必須指出檔案是空的，實際=${v.errorMessage}",
            v.errorMessage!!.contains("OUTPUT_FILE_EMPTY")
        )
    }

    @Test
    fun deleteIsRequestedOnlyWhenTheFileActuallyExists() {
        // 檔案不存在時要求刪除，呼叫端會拿到 delete() == false 並誤報
        // 第二個錯誤「刪除失敗」，把真正的原因淹掉。
        val missing = ManualCaptureResultPolicy.decide(failureFacts(fileExists = false))
        assertFalse("檔案不在就不必刪", missing.deleteOutput)

        val present = ManualCaptureResultPolicy.decide(
            failureFacts(fileExists = true, length = 4096L)
        )
        assertTrue("半成品必須刪掉", present.deleteOutput)
    }

    @Test
    fun failureMessageCarriesTheDevicePendingMarker() {
        val v = ManualCaptureResultPolicy.decide(failureFacts())

        assertTrue(
            "必須提醒這條路徑尚未在真機驗證，實際=${v.errorMessage}",
            v.errorMessage!!.contains(ManualCaptureResultPolicy.DEVICE_PENDING_SUFFIX)
        )
    }

    // ── 成功：交付，且 probe 的否定不得否決交付 ────────────────────────

    @Test
    fun validDngIsDeliveredAndNotDeleted() {
        val v = ManualCaptureResultPolicy.decide(successFacts())

        assertTrue(v.deliverFile)
        assertFalse("成功不得刪檔", v.deleteOutput)
        assertTrue("confirmed note 應被保留", v.manualOutcome.isConfirmed)
    }

    @Test
    fun probeRejectionDoesNotDiscardARealDng() {
        // DNG IFD 各廠不同，probe 只讀第一段。probe 說不是 DNG 不代表
        // 檔案不能用；丟掉它等於刪掉使用者的照片。
        for (verdict in listOf(RawProbeVerdict.NOT_DNG, RawProbeVerdict.UNREADABLE)) {
            val v = ManualCaptureResultPolicy.decide(successFacts(probe = verdict))
            assertTrue("probe=$verdict 時仍必須交付", v.deliverFile)
            assertFalse("probe=$verdict 時不得刪檔", v.deleteOutput)
            assertNull("probe 差異不是錯誤", v.errorMessage)
        }
    }

    @Test
    fun probeSkippedStillDelivers() {
        val v = ManualCaptureResultPolicy.decide(successFacts(probe = null))

        assertTrue(v.deliverFile)
        assertTrue(
            "訊息應說明 probe 未執行，實際=${v.userMessage}",
            v.userMessage!!.contains("probe=skipped")
        )
    }

    @Test
    fun inconclusiveManualNoteSurvivesASuccessfulCapture() {
        // 拍成了，但 HAL 沒回報手動欄位。這是合法組合，不得被壓成
        // confirmed 也不得被壓成失敗。
        val v = ManualCaptureResultPolicy.decide(
            successFacts(note = "manual=inconclusive(HAL 不回報)")
        )

        assertTrue(v.deliverFile)
        assertFalse("不得宣稱確認", v.manualOutcome.isConfirmed)
        assertTrue("應標記為 inconclusive", v.manualOutcome.isInconclusive)
    }

    @Test
    fun autoNoteIsNeitherConfirmedNorInconclusive() {
        val v = ManualCaptureResultPolicy.decide(successFacts(note = "manual=auto"))

        assertTrue(v.deliverFile)
        assertFalse(v.manualOutcome.isConfirmed)
        assertFalse(v.manualOutcome.isInconclusive)
    }

    // ── 恢復：失敗後可以再拍一次，狀態不得被卡死 ──────────────────────

    @Test
    fun aFailureFollowedByASuccessRecoversCleanly() {
        val failed = ManualCaptureResultPolicy.decide(failureFacts())
        assertFalse(failed.deliverFile)

        // 第二次成功：不得因為前一次的失敗而殘留錯誤訊息。
        val recovered = ManualCaptureResultPolicy.decide(successFacts())
        assertTrue(recovered.deliverFile)
        assertNull("恢復後不得帶著上一次的錯誤", recovered.errorMessage)
        assertNull(
            "恢復後手動結論不得帶著上一次的失敗原因",
            recovered.manualOutcome.failureReason
        )
        assertTrue(recovered.manualOutcome.isConfirmed)
    }

    @Test
    fun repeatedFailuresProduceTheSameVerdict() {
        // 重試不該讓訊息累積或改變；使用者看到的原因必須穩定。
        val a = ManualCaptureResultPolicy.decide(failureFacts())
        val b = ManualCaptureResultPolicy.decide(failureFacts())

        assertEquals(a.errorMessage, b.errorMessage)
        assertEquals(a.manualOutcome.failureReason, b.manualOutcome.failureReason)
        assertEquals(a.deleteOutput, b.deleteOutput)
    }

    private companion object {
        const val DEVICE_PENDING = ManualCaptureResultPolicy.DEVICE_PENDING_SUFFIX
    }
}

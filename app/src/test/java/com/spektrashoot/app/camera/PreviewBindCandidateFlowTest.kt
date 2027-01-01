package com.spektrashoot.app.camera

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicLong

/**
 * P0 #43（Android 16 實機 CameraX BIND_FAIL）的候選綁定驗收測試。
 *
 * 使用可注入的 factory / binder 與「實際建立的 use case 物件」（不是字串），
 * 驗證：
 *  1. 正常失敗 → 每次都重建 use cases → 標準 JPEG 候選成功。
 *  2. 全部候選失敗時有限退出（3 次），不進入 watchdog 循環。
 *  3. GPU 升層失敗後仍保留可拍的 Preview + ImageCapture。
 *  4. 切鏡／取消（bind epoch 變更）會丟棄晚到的舊綁定並清理資源。
 */
class PreviewBindCandidateFlowTest {

    private data class FakePreview(
        val id: Int,
        val usesCustomResolutionFilter: Boolean,
        val usesForcedSizeOrAspect: Boolean
    )

    private data class FakeImageCapture(
        val id: Int,
        val standardJpeg: Boolean,
        val usesRawOrUltraHdr: Boolean,
        val usesManualCamera2Interop: Boolean
    )

    private data class FakeAnalysis(val id: Int)
    private data class FakeEffect(val id: Int)
    private data class FakeCamera(val id: Int, val useCases: FakeUseCases)

    private data class FakeUseCases(
        val attemptIndex: Int,
        val candidate: PreviewBindCandidatePolicy.Candidate,
        val preview: FakePreview,
        val imageCapture: FakeImageCapture,
        val analysis: FakeAnalysis?,
        val effect: FakeEffect?
    )

    private class FakeFactory : PreviewBindAttemptFactory<FakeUseCases> {
        var nextId = 0
        val created = ArrayList<FakeUseCases>()
        val cleaned = ArrayList<FakeUseCases>()
        var onEpochChanged: (() -> Unit)? = null

        override fun create(
            candidate: PreviewBindCandidatePolicy.Candidate,
            epoch: Long,
            attemptIndex: Int
        ): PreviewBindAttemptUseCases<FakeUseCases> {
            onEpochChanged?.invoke()
            val id = ++nextId
            val useCases = FakeUseCases(
                attemptIndex = attemptIndex,
                candidate = candidate,
                preview = FakePreview(
                    id = id,
                    usesCustomResolutionFilter = candidate.usesCustomResolutionFilter,
                    usesForcedSizeOrAspect = candidate.usesForcedSizeOrAspect
                ),
                imageCapture = FakeImageCapture(
                    id = id,
                    standardJpeg = candidate.standardJpeg,
                    usesRawOrUltraHdr = candidate.usesRawOrUltraHdr,
                    usesManualCamera2Interop = candidate.usesManualCamera2Interop
                ),
                analysis = if (candidate.includesAnalysis) FakeAnalysis(id) else null,
                effect = if (candidate.includesEffect) FakeEffect(id) else null
            )
            created.add(useCases)
            return PreviewBindAttemptUseCases(candidate, useCases) { cleaned.add(useCases) }
        }
    }

    private class FakeBinder(
        val failingKinds: Set<PreviewBindCandidatePolicy.Kind> = emptySet(),
        val failAll: Boolean = false,
        val onBind: ((Int, FakeUseCases) -> Unit)? = null
    ) : PreviewBindBinder<String, String, FakeUseCases, FakeCamera> {
        val boundUseCases = ArrayList<FakeUseCases>()
        var bindCalls = 0
        var released = 0
        var unbindCalls = 0

        override fun bind(owner: String, selector: String, useCases: FakeUseCases): FakeCamera {
            bindCalls++
            boundUseCases.add(useCases)
            onBind?.invoke(bindCalls, useCases)
            if (failAll || useCases.candidate.kind in failingKinds) {
                throw IllegalArgumentException("No supported surface combination for ${useCases.candidate.kind}")
            }
            return FakeCamera(useCases.preview.id, useCases)
        }
    }

    private fun run(
        hasEffect: Boolean = true,
        hasAnalysis: Boolean = true,
        binder: FakeBinder,
        factory: FakeFactory = FakeFactory(),
        epoch: Long = 1L,
        isCurrentEpoch: (Long) -> Boolean = { true }
    ): Pair<PreviewBindRoundResult<FakeUseCases, FakeCamera>, FakeFactory> {
        val runner = PreviewBindRunner(
            factory = factory,
            binder = binder,
            releaseCamera = { binder.released++ },
            unbindAll = { binder.unbindCalls++ }
        )
        val result = runner.run(
            owner = "owner",
            selector = "camera-0",
            epoch = epoch,
            candidates = PreviewBindCandidatePolicy.candidates(hasEffect, hasAnalysis),
            isCurrentEpoch = isCurrentEpoch
        )
        return result to factory
    }

    @Test
    fun candidatePolicyIsFiniteAndStandardJpegStripsAllCustomConfig() {
        val all = PreviewBindCandidatePolicy.candidates(hasEffect = true, hasAnalysis = true)
        assertEquals(3, all.size)
        assertEquals(
            listOf(
                PreviewBindCandidatePolicy.Kind.CURRENT_CONFIG,
                PreviewBindCandidatePolicy.Kind.NO_OPTIONAL,
                PreviewBindCandidatePolicy.Kind.STANDARD_JPEG
            ),
            all.map { it.kind }
        )
        assertTrue(all[0].includesEffect && all[0].includesAnalysis)
        assertNull(all[0].reason)
        assertFalse(all[1].includesEffect || all[1].includesAnalysis)
        assertEquals(PreviewBindCandidatePolicy.REASON_OPTIONAL_FEATURES_DROPPED, all[1].reason)
        val standard = all[2]
        assertTrue(standard.standardJpeg)
        assertEquals(PreviewBindCandidatePolicy.REASON_STANDARD_JPEG_FALLBACK, standard.reason)
        assertFalse(standard.includesEffect || standard.includesAnalysis)
        assertFalse(standard.usesCurrentUseCaseConfig)
        assertFalse(standard.usesCustomResolutionFilter)
        assertFalse(standard.usesForcedSizeOrAspect)
        assertFalse(standard.usesRawOrUltraHdr)
        assertFalse(standard.usesManualCamera2Interop)

        // NATIVE_ONLY（沒有可選功能）仍有三個有限候選；候選 2 沒有可歸因的降級原因。
        val native = PreviewBindCandidatePolicy.candidates(hasEffect = false, hasAnalysis = false)
        assertEquals(3, native.size)
        assertNull(native[1].reason)
        assertEquals(PreviewBindCandidatePolicy.REASON_STANDARD_JPEG_FALLBACK, native[2].reason)
    }

    @Test
    fun normalFailureRebuildsFreshUseCasesAndStandardJpegSucceeds() {
        val binder = FakeBinder(
            failingKinds = setOf(
                PreviewBindCandidatePolicy.Kind.CURRENT_CONFIG,
                PreviewBindCandidatePolicy.Kind.NO_OPTIONAL
            )
        )
        val (result, factory) = run(binder = binder)

        assertTrue(result is PreviewBindRoundResult.Bound)
        val bound = result as PreviewBindRoundResult.Bound
        assertEquals(PreviewBindCandidatePolicy.Kind.STANDARD_JPEG, bound.candidate.kind)
        assertEquals(3, bound.attempts.size)
        assertEquals(3, factory.created.size)
        assertEquals(3, binder.boundUseCases.size)

        // 每次重試都是全新物件，絕不重用已失敗的 use cases。
        val previews = factory.created.map { it.preview }
        val captures = factory.created.map { it.imageCapture }
        assertEquals(3, previews.map { it.id }.toSet().size)
        assertEquals(3, captures.map { it.id }.toSet().size)
        assertNotSame(previews[0], previews[1])
        assertNotSame(captures[0], captures[1])
        assertNotSame(previews[1], previews[2])
        assertNotSame(captures[1], captures[2])

        // binder 收到的是 factory 實際建立的那三個物件（不是字串/描述）。
        assertEquals(factory.created, binder.boundUseCases)

        // 前兩個失敗的候選都有清理；成功候選不清理。
        assertEquals(listOf(factory.created[0], factory.created[1]), factory.cleaned)
        assertEquals(2, binder.unbindCalls)

        // 標準 JPEG 候選真的沒有自訂 filter、強制尺寸、RAW/Ultra HDR、手動 interop、分析、GPU。
        val success = bound.useCases
        assertTrue(success.candidate.standardJpeg)
        assertFalse(success.preview.usesCustomResolutionFilter)
        assertFalse(success.preview.usesForcedSizeOrAspect)
        assertTrue(success.imageCapture.standardJpeg)
        assertFalse(success.imageCapture.usesRawOrUltraHdr)
        assertFalse(success.imageCapture.usesManualCamera2Interop)
        assertNull(success.analysis)
        assertNull(success.effect)

        // 必要組合 Preview + ImageCapture 都在。
        assertNotNullUseCases(success)
    }

    @Test
    fun allCandidatesFailExitsFiniteAndReturnsRetryableError() {
        val binder = FakeBinder(failAll = true)
        val runs = 100
        // 同一輪最多 3 次；即使重複呼叫，每次也都有限退出，不會背景循環。
        repeat(runs) {
            val binderLocal = FakeBinder(failAll = true)
            val (result, factory) = run(binder = binderLocal)
            assertTrue(result is PreviewBindRoundResult.Exhausted)
            val exhausted = result as PreviewBindRoundResult.Exhausted
            assertEquals(3, exhausted.attempts.size)
            assertEquals(3, exhausted.errors.size)
            assertEquals(3, factory.created.size)
            assertEquals(3, binderLocal.bindCalls)
            assertEquals(3, factory.cleaned.size)
            assertEquals(3, binderLocal.unbindCalls)
            assertTrue(exhausted.lastError.message!!.contains("No supported surface combination"))
            assertEquals(
                listOf(
                    PreviewBindCandidatePolicy.Kind.CURRENT_CONFIG,
                    PreviewBindCandidatePolicy.Kind.NO_OPTIONAL,
                    PreviewBindCandidatePolicy.Kind.STANDARD_JPEG
                ),
                exhausted.attempts.map { it.kind }
            )
        }
        assertEquals(0, binder.bindCalls)
    }

    @Test
    fun gpuEscalationFailureStillLeavesShootablePreviewAndImageCapture() {
        val binder = FakeBinder(
            failingKinds = setOf(PreviewBindCandidatePolicy.Kind.CURRENT_CONFIG)
        )
        val (result, factory) = run(hasEffect = true, hasAnalysis = true, binder = binder)

        assertTrue(result is PreviewBindRoundResult.Bound)
        val bound = result as PreviewBindRoundResult.Bound
        assertEquals(PreviewBindCandidatePolicy.Kind.NO_OPTIONAL, bound.candidate.kind)
        assertEquals(2, bound.attempts.size)
        assertEquals(2, factory.created.size)
        // 不再嘗試第三個候選（既已可拍）。
        assertEquals(2, binder.bindCalls)
        assertEquals(1, factory.cleaned.size)

        // GPU 升層失敗後保留的組合：Preview + ImageCapture 可拍，沒有 GPU/分析。
        assertNotNullUseCases(bound.useCases)
        assertNull(bound.useCases.effect)
        assertNull(bound.useCases.analysis)
        assertTrue(bound.useCases.candidate.usesCurrentUseCaseConfig)
        assertFalse(bound.useCases.candidate.standardJpeg)
    }

    @Test
    fun switchingLensCancelsLateBindAndReleasesStaleCamera() {
        val currentEpoch = AtomicLong(1L)
        val binder = FakeBinder(
            onBind = { _, _ -> currentEpoch.set(2L) } // 綁定途中切鏡／取消
        )
        val (result, factory) = run(
            binder = binder,
            epoch = 1L,
            isCurrentEpoch = { it == currentEpoch.get() }
        )

        assertTrue(result is PreviewBindRoundResult.Stale)
        val stale = result as PreviewBindRoundResult.Stale
        assertTrue("late bind result was cancelled after bind", stale.cancelledAfterBind)
        assertEquals(1, stale.attempts.size)
        assertEquals(1, factory.created.size)
        assertEquals(1, binder.bindCalls)
        assertEquals("stale session must be released", 1, binder.released)
        assertEquals("stale use cases must be cleaned", 1, factory.cleaned.size)
        // 不得拿舊 camera 繼續嘗試後續候選。
        assertEquals(1, factory.created.size)
    }

    @Test
    fun epochChangeDuringFactorySkipsBindEntirely() {
        val currentEpoch = AtomicLong(1L)
        val factory = FakeFactory().also { f ->
            f.onEpochChanged = { if (f.created.isEmpty()) currentEpoch.set(9L) }
        }
        val binder = FakeBinder()
        val (result, created) = run(
            binder = binder,
            factory = factory,
            epoch = 1L,
            isCurrentEpoch = { it == currentEpoch.get() }
        )
        assertTrue(result is PreviewBindRoundResult.Stale)
        val stale = result as PreviewBindRoundResult.Stale
        assertFalse(stale.cancelledAfterBind)
        assertEquals(0, binder.bindCalls)
        assertEquals(1, created.created.size)
        assertEquals(1, created.cleaned.size)
    }

    @Test
    fun cameraManagerUsesInjectableCandidateRunnerAndBuildsFreshUseCases() {
        val source = listOf(
            "app/src/main/java/com/spektrashoot/app/camera/CameraManager.kt",
            "../app/src/main/java/com/spektrashoot/app/camera/CameraManager.kt"
        ).map { java.io.File(it) }.first { it.exists() }.readText().replace("\r\n", "\n")

        val runnerStart = source.indexOf("val runner = PreviewBindRunner<")
        assertTrue("CameraManager must use PreviewBindRunner", runnerStart >= 0)
        val runnerEnd = source.indexOf("val round = runner.run(", runnerStart)
        assertTrue("runner.run must exist", runnerEnd > runnerStart)
        val runnerBody = source.substring(runnerStart, runnerEnd)
        assertTrue(
            "formal path must inject a real use-case factory and binder",
            runnerBody.contains("object : PreviewBindAttemptFactory<BindCandidateUseCases>") &&
                runnerBody.contains("object : PreviewBindBinder<LifecycleOwner, CameraSelector, BindCandidateUseCases, Camera>")
        )
        assertTrue("factory gives every candidate a higher analysis attempt", runnerBody.contains("holder.attempt = ++analysisAttempt"))
        assertTrue("fresh Preview builder created each candidate", runnerBody.contains("previewBuilder = Preview.Builder()"))
        assertTrue("fresh ImageCapture builder created each candidate", runnerBody.contains("ImageCapture.Builder()"))
        assertTrue(
            "standard candidate uses plain preview builder with rotation only",
            Regex("previewBuilder = Preview\\.Builder\\(\\)\\s*\\n\\s*\\.setTargetRotation\\(displayRotation\\)").containsMatchIn(runnerBody)
        )
        assertTrue(
            "standard candidate uses plain JPEG capture builder with rotation only",
            Regex("captureBuilder = ImageCapture\\.Builder\\(\\)\\s*\\n\\s*\\.setTargetRotation\\(displayRotation\\)\\s*\\n\\s*\\.build\\(\\)").containsMatchIn(runnerBody)
        )
        assertTrue("standard candidate skips custom preview config", runnerBody.contains("if (candidate.standardJpeg) {"))
        assertTrue("failure cleanup shuts executor", runnerBody.contains("builtExecutor?.shutdownNow()"))
        assertTrue("failure cleanup unbinds provider", runnerBody.contains("unbindAll = { runCatching { provider.unbindAll() } }"))
        assertTrue(
            "stale epoch result is discarded through runner predicate",
            source.contains("runner.run(lifecycleOwner, cameraSelector, epoch, candidates) { it == bindEpoch }")
        )
        assertEquals(
            1,
            Regex("provider\\.bindToLifecycle\\(").findAll(source).count()
        )
        assertTrue(
            "standard JPEG fallback must not leave a manual request pending forever",
            source.contains(
                "selectedCandidate.kind == PreviewBindCandidatePolicy.Kind.STANDARD_JPEG &&\n" +
                    "                boundManualState.requestedRevision > boundManualState.appliedRevision"
            )
        )
        assertTrue(
            "standard JPEG fallback marks the manual bind failed so the shutter stays usable",
            source.contains("boundManualState = BoundManualRequestPolicy.markBindFailed(boundManualState)")
        )
        // RAW 拍後 rebind 必須在 capture slot 釋放（onSuccess/onError wrapper）之後，
        // 否則 pendingCaptures > 0 的守衛會吞掉還原預覽。
        val rawBlockStart = source.indexOf("fun captureRawDng(")
        assertTrue("captureRawDng must exist", rawBlockStart >= 0)
        val rawBlock = source.substring(rawBlockStart, source.indexOf("fun clearMeteringOnStop", rawBlockStart))
        val successAt = rawBlock.lastIndexOf("onSuccess(deliverFile)")
        val rebindAt = rawBlock.lastIndexOf("if (owner != null && pendingCaptures == 0)")
        assertTrue("RAW success path must restore preview after slot release", successAt >= 0 && rebindAt > successAt)
        // 手動 stale bind 不可再被早期 return 拒絕（否則標準 JPEG 降級時快門永久卡住）。
        val takePhotoAt = source.indexOf("fun takePhoto(")
        val jpegAdmission = source.substring(takePhotoAt, source.indexOf("val boundOptions = when (bindAdmission)", takePhotoAt))
        assertFalse(
            "ProceedWithStaleBind must fail-open to auto exposure instead of rejecting shutter",
            jpegAdmission.contains("Admission.ProceedWithStaleBind")
        )
    }

    private fun assertNotNullUseCases(useCases: FakeUseCases) {
        assertTrue("Preview must be present", useCases.preview.id > 0)
        assertTrue("ImageCapture must be present", useCases.imageCapture.id > 0)
        assertEquals(useCases.preview.id, useCases.imageCapture.id)
    }
}

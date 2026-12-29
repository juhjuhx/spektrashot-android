package com.spektrashoot.app.camera
import org.junit.Assert.*
import org.junit.Test
class R5LensRoutePolicyTest {
    private val cameras = listOf(
        R5CameraCandidate("L", null, true, 24f, true, true),
        R5CameraCandidate("UW", "L", true, 14.4f, false, false),
        R5CameraCandidate("W", "L", true, 24f, false, false),
        R5CameraCandidate("T", "L", true, 84f, false, false),
        R5CameraCandidate("F", null, false, 24f, true, false)
    )
    private val fixedCameras = listOf(R5CameraCandidate("L", null, true, 24f, true, false))

    @Test fun logicalParentHasThreeCandidateChildStopsEvenWithOneExposedId() {
        val stops = R5LensRoutePolicy.stops(cameras, R5LogicalZoom("L", .6f, 5f, 24f))
        assertTrue(stops.any { it.candidatePhysicalId == "UW" })
        assertTrue(stops.any { it.candidatePhysicalId == "W" })
        assertTrue(stops.any { it.candidatePhysicalId == "T" })
        assertTrue(stops.all { it.route is R5LensRoute.LogicalZoom })
    }
    @Test fun oneFixedLensShowsNoFictitiousOpticalStops() {
        val stops = R5LensRoutePolicy.stops(fixedCameras, R5LogicalZoom("L",1f,1f,24f))
        assertEquals(listOf("1.0×"),stops.map { it.label })
        assertTrue(stops.single().route is R5LensRoute.DirectExposed)
    }
    @Test fun fixedLensLegalZoomBeyondPhysicalAngleIsDigitalCropNotLogicalZoom() {
        val stops = R5LensRoutePolicy.stops(fixedCameras, R5LogicalZoom("L",1f,3f,24f))
        assertEquals(listOf("1.0×","2.0×","3.0×"), stops.map { it.label })
        val one = stops.first { it.label == "1.0×" }
        assertEquals(R5LensRoute.DirectExposed("L"), one.route)
        assertEquals("L", one.candidatePhysicalId)
        val two = stops.first { it.label == "2.0×" }
        assertEquals(R5LensRoute.DigitalCrop("L", 2f), two.route)
        assertNull(two.candidatePhysicalId)
        val three = stops.first { it.label == "3.0×" }
        assertEquals(R5LensRoute.DigitalCrop("L", 3f), three.route)
        assertNull(three.candidatePhysicalId)
        assertTrue(stops.none { it.route is R5LensRoute.LogicalZoom })
    }
    @Test fun fixedLensStopsDoNotExceedSupportedZoomRange() {
        val stops = R5LensRoutePolicy.stops(fixedCameras, R5LogicalZoom("L",1f,2f,24f))
        assertEquals(listOf("1.0×","2.0×"), stops.map { it.label })
        assertTrue(stops.none { it.label == "3.0×" || it.label == "5.0×" })
    }
    @Test fun unknownPhysicalIsNotConfirmedAndWrongPhysicalIsDistinct() {
        val t=R5LensRoute.LogicalZoom("L",3.5f,"T")
        assertEquals(R5PhysicalVerdict.SYSTEM_SELECTED,R5LensRoutePolicy.verdict(t,true,true,"L",3.5f,null))
        assertEquals(R5PhysicalVerdict.DIFFERENT_PHYSICAL,R5LensRoutePolicy.verdict(t,true,true,"L",3.5f,"W"))
        assertEquals(R5PhysicalVerdict.CONFIRMED_PHYSICAL,R5LensRoutePolicy.verdict(t,true,true,"L",3.5f,"T"))
        assertEquals(R5PhysicalVerdict.PENDING,R5LensRoutePolicy.verdict(t,true,false,"L",3.5f,"T"))
        assertEquals(R5PhysicalVerdict.PENDING,R5LensRoutePolicy.verdict(t,true,true,"L",1f,"W"))
    }
    @Test fun unavailableBaseNeverOpensHiddenPhysicalId() {
        val stops = R5LensRoutePolicy.stops(cameras, R5LogicalZoom("UW",1f,1f,24f))
        assertEquals(1, stops.size)
        assertEquals(R5LensRoute.Unavailable(R5LensRoutePolicy.REASON_BASE_NOT_DIRECTLY_EXPOSED), stops[0].route)
        assertNull(stops[0].candidatePhysicalId)
        assertEquals("鏡頭不可用", stops[0].label)
    }
    @Test fun invalidZoomRangeIsUnavailableNotThrown() {
        val stops = R5LensRoutePolicy.stops(cameras, R5LogicalZoom("L", 0f, 5f, 24f))
        assertEquals(1, stops.size)
        assertEquals(R5LensRoute.Unavailable(R5LensRoutePolicy.REASON_INVALID_ZOOM_RANGE), stops[0].route)
    }
    @Test fun unavailableRouteVerdictIsUnavailableEvenWithoutStreaming() {
        val route = R5LensRoute.Unavailable(R5LensRoutePolicy.REASON_BASE_NOT_DIRECTLY_EXPOSED)
        assertEquals(R5PhysicalVerdict.UNAVAILABLE,
            R5LensRoutePolicy.verdict(route, streaming = false, epochMatches = false, boundLogicalOrDirect = null, confirmedRatio = null, actualPhysicalId = null))
    }
    @Test fun digitalCropVerdictRequiresConfirmedRatioAndSameBoundLens() {
        val route = R5LensRoute.DigitalCrop("L", 2f)
        assertEquals(R5PhysicalVerdict.DIGITAL_CROP,
            R5LensRoutePolicy.verdict(route, true, true, "L", 2f, null))
        assertEquals(R5PhysicalVerdict.DIGITAL_CROP,
            R5LensRoutePolicy.verdict(route, true, true, "L", 2.05f, null))
        assertEquals(R5PhysicalVerdict.PENDING,
            R5LensRoutePolicy.verdict(route, true, true, "L", 1f, null))
        assertEquals(R5PhysicalVerdict.UNAVAILABLE,
            R5LensRoutePolicy.verdict(route, true, true, "OTHER", 2f, null))
        assertEquals(R5PhysicalVerdict.PENDING,
            R5LensRoutePolicy.verdict(route, false, true, "L", 2f, null))
    }
    @Test fun applyPolicyRebindsBeforeZoomForDigitalCropAndLogicalZoom() {
        assertEquals(LensSelectOutcome.ZoomOnly(2f),
            R5LensApplyPolicy.onSelect(R5LensRoute.DigitalCrop("L", 2f), "L", 5L))
        assertEquals(
            LensSelectOutcome.RebindThenZoom("L", PendingLensZoom("L", 2f, 5L)),
            R5LensApplyPolicy.onSelect(R5LensRoute.DigitalCrop("L", 2f), "OTHER", 5L))
        assertEquals(
            LensSelectOutcome.RebindThenZoom("L", PendingLensZoom("L", 2f, 5L)),
            R5LensApplyPolicy.onSelect(R5LensRoute.LogicalZoom("L", 2f, "T"), "OTHER", 5L))
    }
    @Test fun applyPolicyUnavailableSendsNoBindOrZoom() {
        val outcome = R5LensApplyPolicy.onSelect(
            R5LensRoute.Unavailable(R5LensRoutePolicy.REASON_BASE_NOT_DIRECTLY_EXPOSED), "L", 5L)
        assertEquals(LensSelectOutcome.Unavailable(R5LensRoutePolicy.REASON_BASE_NOT_DIRECTLY_EXPOSED), outcome)
    }
    @Test fun noBaselineDoesNotInventFocalStops() {
        val stops=R5LensRoutePolicy.stops(cameras,R5LogicalZoom("L",.6f,5f,null))
        assertTrue(stops.none { it.candidatePhysicalId != null })
    }
}

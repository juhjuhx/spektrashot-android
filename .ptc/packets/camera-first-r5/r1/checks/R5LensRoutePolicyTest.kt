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
    @Test fun logicalParentHasThreeCandidateChildStopsEvenWithOneExposedId() {
        val stops = R5LensRoutePolicy.stops(cameras, R5LogicalZoom("L", .6f, 5f, 24f))
        assertTrue(stops.any { it.candidatePhysicalId == "UW" })
        assertTrue(stops.any { it.candidatePhysicalId == "W" })
        assertTrue(stops.any { it.candidatePhysicalId == "T" })
        assertTrue(stops.all { it.route is R5LensRoute.LogicalZoom })
    }
    @Test fun oneFixedLensShowsNoFictitiousOpticalStops() {
        val stops = R5LensRoutePolicy.stops(listOf(cameras[0].copy(logical = false)), R5LogicalZoom("L",1f,1f,24f))
        assertEquals(listOf("1.0×"),stops.map { it.label })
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
        assertTrue(R5LensRoutePolicy.stops(cameras,R5LogicalZoom("UW",1f,1f,24f)).isEmpty())
    }
    @Test fun noBaselineDoesNotInventFocalStops() {
        val stops=R5LensRoutePolicy.stops(cameras,R5LogicalZoom("L",.6f,5f,null))
        assertTrue(stops.none { it.candidatePhysicalId != null })
    }
}

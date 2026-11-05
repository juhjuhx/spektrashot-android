package com.spektrashoot.app

import com.spektrashoot.app.camera.OutputFormatPolicy
import org.junit.Assert.*
import org.junit.Test

/** R9.3 slice 3 — Ultra HDR must be a real, capability-gated output format, never a label. */
class OutputFormatPolicyTest {

    @Test
    fun appliedOnlyWhenCapabilityAdvertisesUltraHdr() {
        val r = OutputFormatPolicy.resolve(
            requested = true,
            advertisedFormats = setOf(0, 1),
            queryFailed = false,
            requiresDngPath = false
        )
        assertEquals(OutputFormatPolicy.Status.APPLIED, r.status)
        assertEquals(OutputFormatPolicy.OUTPUT_FORMAT_JPEG_ULTRA_HDR, r.builderOutputFormat)
        assertEquals("jpeg(ultra-hdr)", r.label)
        assertNull(r.reason)
    }

    @Test
    fun notRequestedNeverSetsAnOutputFormat() {
        val r = OutputFormatPolicy.resolve(false, setOf(0, 1), false, false)
        assertEquals(OutputFormatPolicy.Status.NOT_REQUESTED, r.status)
        assertNull(r.builderOutputFormat)
        assertEquals("jpeg", r.label)
    }

    @Test
    fun queryFailedIsNeverReportedAsUnsupportedHardware() {
        val r = OutputFormatPolicy.resolve(true, null, queryFailed = true, requiresDngPath = false)
        assertEquals(OutputFormatPolicy.Status.QUERY_FAILED, r.status)
        assertNull(r.builderOutputFormat)
        assertTrue(r.reason!!.contains("QUERY_FAILED"))
    }

    @Test
    fun nullFormatsWithoutQueryFlagAreStillQueryFailed() {
        val r = OutputFormatPolicy.resolve(true, null, false, false)
        assertEquals(OutputFormatPolicy.Status.QUERY_FAILED, r.status)
    }

    @Test
    fun missingUltraHdrInFormatsDowngradesHonestly() {
        val r = OutputFormatPolicy.resolve(true, setOf(0, 2, 3), false, false)
        assertEquals(OutputFormatPolicy.Status.UNSUPPORTED, r.status)
        assertNull(r.builderOutputFormat)
        assertEquals("jpeg", r.label)
        assertTrue(r.reason!!.contains("DEVICE_PENDING"))
    }

    @Test
    fun emptyFormatsAreUnsupportedNotApplied() {
        assertEquals(
            OutputFormatPolicy.Status.UNSUPPORTED,
            OutputFormatPolicy.resolve(true, emptySet(), false, false).status
        )
    }

    @Test
    fun rawDngPathAlwaysTakesPrecedenceOverUltraHdr() {
        val r = OutputFormatPolicy.resolve(true, setOf(0, 1), false, requiresDngPath = true)
        assertEquals(OutputFormatPolicy.Status.RAW_PATH_TAKES_PRECEDENCE, r.status)
        assertNull(r.builderOutputFormat)
        assertEquals("dng", r.label)
    }

    @Test
    fun unknownFormatIntsDoNotEnableUltraHdr() {
        assertEquals(
            OutputFormatPolicy.Status.UNSUPPORTED,
            OutputFormatPolicy.resolve(true, setOf(0, 99, -1), false, false).status
        )
    }

    @Test
    fun supportedFormatsLabelIsStableAndHumanReadable() {
        val l = OutputFormatPolicy.supportedFormatsLabel(setOf(3, 0, 1))
        assertEquals("JPEG, JPEG_ULTRA_HDR, RAW_JPEG", l)
    }

    @Test
    fun supportedFormatsLabelHandlesNullAndUnknown() {
        assertEquals("NOT_QUERIED", OutputFormatPolicy.supportedFormatsLabel(null))
        assertEquals("JPEG, UNKNOWN(77)", OutputFormatPolicy.supportedFormatsLabel(setOf(77, 0)))
    }
}

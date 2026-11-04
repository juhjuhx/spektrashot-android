package com.spektrashoot.app

import com.spektrashoot.app.perf.PerfTraceBuffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * R9-30: perf tracing must be OPT-IN and BOUNDED.
 *
 * R8 shipped an always-on, unbounded ConcurrentLinkedQueue in PerfLog. Tracing
 * must cost nothing when the user has not enabled it, and must never grow
 * without limit when it is enabled.
 */
class PerfTraceBufferTest {

    @Test
    fun `tracing is disabled by default and add is a no-op`() {
        val buffer = PerfTraceBuffer(maxEntries = 4)
        assertFalse("opt-in must default to OFF", buffer.enabled)
        assertFalse(buffer.add("""{"event":"a"}"""))
        assertEquals(0, buffer.size())
        assertEquals(0L, buffer.droppedCount())
        assertEquals("[]", buffer.dumpJsonArray())
    }

    @Test
    fun `enabling allows entries and disabling stops them again`() {
        val buffer = PerfTraceBuffer(maxEntries = 4)
        buffer.setEnabled(true)
        assertTrue(buffer.enabled)
        assertTrue(buffer.add("""{"event":"a"}"""))
        assertEquals(1, buffer.size())
        buffer.setEnabled(false)
        assertFalse(buffer.add("""{"event":"b"}"""))
        assertEquals(1, buffer.size())
    }

    @Test
    fun `buffer keeps only the newest entries and reports honest dropped count`() {
        val buffer = PerfTraceBuffer(maxEntries = 3)
        buffer.setEnabled(true)
        repeat(7) { i -> buffer.add("""{"n":$i}""") }
        assertEquals(3, buffer.size())
        assertEquals(4L, buffer.droppedCount())
        assertEquals(
            listOf("""{"n":4}""", """{"n":5}""", """{"n":6}"""),
            buffer.entries()
        )
    }

    @Test
    fun `dumpJsonArray is valid json array text of the retained entries`() {
        val buffer = PerfTraceBuffer(maxEntries = 2)
        buffer.setEnabled(true)
        buffer.add("""{"event":"a"}""")
        buffer.add("""{"event":"b"}""")
        assertEquals(
            """[{"event":"a"},{"event":"b"}]""",
            buffer.dumpJsonArray()
        )
    }

    @Test
    fun `clear resets entries and dropped count for a fresh trace session`() {
        val buffer = PerfTraceBuffer(maxEntries = 2)
        buffer.setEnabled(true)
        repeat(5) { i -> buffer.add("""{"n":$i}""") }
        assertEquals(3L, buffer.droppedCount())
        buffer.clear()
        assertEquals(0, buffer.size())
        assertEquals(0L, buffer.droppedCount())
        assertTrue(buffer.enabled) // clearing does not silently re-enable/disable
    }

    @Test(expected = IllegalArgumentException::class)
    fun `a non positive capacity is rejected rather than silently unbounded`() {
        PerfTraceBuffer(maxEntries = 0)
    }
}

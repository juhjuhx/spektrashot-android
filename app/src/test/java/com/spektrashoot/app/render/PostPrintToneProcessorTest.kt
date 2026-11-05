package com.spektrashoot.app.render

import com.spektrashoot.app.model.PostPrintTone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PostPrintToneProcessorTest {

    @Test
    fun `neutral transform preserves exact source pixels`() {
        val source = 0x7f7a4c21
        assertEquals(source, PostPrintToneProcessor.transformArgb(source, PostPrintTone.DEFAULT))
    }

    @Test
    fun `post print exposure changes preview pixels without changing alpha`() {
        val source = 0x7f808080
        val output = PostPrintToneProcessor.transformArgb(source, PostPrintTone(exposureEv = 1f))

        assertEquals(source ushr 24, output ushr 24)
        assertTrue((output shr 16 and 0xff) > (source shr 16 and 0xff))
    }

    @Test
    fun `zero saturation produces neutral gray while preserving alpha`() {
        val output = PostPrintToneProcessor.transformArgb(
            0x8040a0e0.toInt(),
            PostPrintTone(saturation = -1f)
        )
        val red = output shr 16 and 0xff
        val green = output shr 8 and 0xff
        val blue = output and 0xff

        assertEquals(output ushr 24, 0x80)
        assertTrue(kotlin.math.abs(red - green) <= 1)
        assertTrue(kotlin.math.abs(green - blue) <= 1)
    }
}

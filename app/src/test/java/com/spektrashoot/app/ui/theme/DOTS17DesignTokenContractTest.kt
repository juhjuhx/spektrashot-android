package com.spektrashoot.app.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * DOTS-17 (owner 8187255018 item 17) — R5 graphite + warm ivory design tokens must stay
 * the single palette source and keep the packet's measured WCAG contrasts.
 */
class DOTS17DesignTokenContractTest {

    private fun read(rel: String): String {
        val file = listOf(rel, "../$rel", "../../$rel").map { File(it) }.firstOrNull { it.isFile }
            ?: error("找不到檔案 $rel (cwd=${File(".").absolutePath})")
        return file.readText()
    }

    private fun argb(hex: Long): Int = (0xFF000000L or hex).toInt()

    @Test
    fun paletteMatchesR5VisualContractHexValues() {
        assertEquals(argb(0x101417), R5Palette.bg.toArgb())
        assertEquals(argb(0x1B2226), R5Palette.surface.toArgb())
        assertEquals(argb(0x344047), R5Palette.line.toArgb())
        assertEquals(argb(0xF1EEE4), R5Palette.ink.toArgb())
        assertEquals(argb(0xB5C0BF), R5Palette.muted.toArgb())
        assertEquals(argb(0xE2AD66), R5Palette.amber.toArgb())
        assertEquals(argb(0x70B6AD), R5Palette.jade.toArgb())
        assertEquals(argb(0xD77F72), R5Palette.coral.toArgb())
        assertEquals(
            setOf("bg", "surface", "line", "ink", "muted", "amber", "jade", "coral"),
            R5Palette.all.map { it.first }.toSet()
        )
        assertEquals(8, R5Palette.all.size)
    }

    @Test
    fun textTokensMeetWcagAaOnBackgroundAndSurface() {
        val onBg = mapOf(
            "ink" to R5Contrast.ratio(R5Palette.ink, R5Palette.bg),
            "muted" to R5Contrast.ratio(R5Palette.muted, R5Palette.bg),
            "amber" to R5Contrast.ratio(R5Palette.amber, R5Palette.bg),
            "jade" to R5Contrast.ratio(R5Palette.jade, R5Palette.bg),
            "coral" to R5Contrast.ratio(R5Palette.coral, R5Palette.bg)
        )
        val onSurface = mapOf(
            "ink" to R5Contrast.ratio(R5Palette.ink, R5Palette.surface),
            "muted" to R5Contrast.ratio(R5Palette.muted, R5Palette.surface),
            "amber" to R5Contrast.ratio(R5Palette.amber, R5Palette.surface),
            "jade" to R5Contrast.ratio(R5Palette.jade, R5Palette.surface),
            "coral" to R5Contrast.ratio(R5Palette.coral, R5Palette.surface)
        )
        (onBg + onSurface).forEach { (name, ratio) ->
            assertTrue("$name contrast $ratio must be >= ${R5Contrast.MIN_TEXT}", ratio >= R5Contrast.MIN_TEXT)
        }
    }

    @Test
    fun contrastsMatchThePacketVerificationNumbers() {
        // checks/verification.md (R5 packet, commit 0b2c3caa): 15.95 / 9.92 / 9.17 / 7.92 / 6.32 on bg.
        assertEquals(15.95, R5Contrast.ratio(R5Palette.ink, R5Palette.bg), 0.05)
        assertEquals(9.92, R5Contrast.ratio(R5Palette.muted, R5Palette.bg), 0.05)
        assertEquals(9.17, R5Contrast.ratio(R5Palette.amber, R5Palette.bg), 0.05)
        assertEquals(7.92, R5Contrast.ratio(R5Palette.jade, R5Palette.bg), 0.05)
        assertEquals(6.32, R5Contrast.ratio(R5Palette.coral, R5Palette.bg), 0.05)
    }

    @Test
    fun lineTokenIsDecorativeAndNotUsedForTextContrast() {
        val lineOnBg = R5Contrast.ratio(R5Palette.line, R5Palette.bg)
        assertTrue("line is a 1dp separator, not text: $lineOnBg", lineOnBg < R5Contrast.MIN_LARGE)
        assertEquals(1.737, lineOnBg, 0.01)
        assertEquals(1.0, R5Contrast.ratio(R5Palette.ink, R5Palette.ink), 1e-9)
    }

    @Test
    fun metricsMatchR5SpecGridAndHitTargets() {
        assertEquals(8.dp, R5Metrics.grid)
        assertEquals(R5Metrics.grid * 6, R5Metrics.minTarget)
        assertEquals(48.dp, R5Metrics.minTarget)
        assertEquals(72.dp, R5Metrics.shutter)
        assertEquals(54.dp, R5Metrics.review)
        assertEquals(54.dp, R5Metrics.header)
    }

    @Test
    fun chromeUsesSharedTokensInsteadOfRawHex() {
        val chrome = read("app/src/main/java/com/spektrashoot/app/ui/components/CameraFirstChromeR5.kt")
        listOf("0xFF101417", "0xFF1B2226", "0xFF344047", "0xFFF1EEE4", "0xFFB5C0BF", "0xFFE2AD66", "0xFF70B6AD")
            .forEach { raw -> assertFalse("chrome must not hard-code $raw", chrome.contains(raw)) }
        listOf(
            "import com.spektrashoot.app.ui.theme.R5Palette",
            "R5Palette.bg", "R5Palette.surface", "R5Palette.line", "R5Palette.ink",
            "R5Palette.muted", "R5Palette.amber", "R5Palette.jade"
        ).forEach { token -> assertTrue("chrome must use $token", chrome.contains(token)) }
    }
}

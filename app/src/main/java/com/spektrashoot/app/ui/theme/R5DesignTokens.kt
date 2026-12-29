package com.spektrashoot.app.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import kotlin.math.pow

/**
 * R5 CAMERA-FIRST design tokens (vc52 / DOTS-17).
 *
 * Single source of truth for the graphite + warm ivory camera chrome palette from
 * `.ptc/packets/camera-first-r5/r1/SPEC.md` (pinned at commit 0b2c3caa):
 *  - [bg] #101417, [surface] #1B2226, [line] #344047, [ink] #F1EEE4,
 *    [muted] #B5C0BF, [amber] #E2AD66 (selected/focus only),
 *    [jade] #70B6AD (real FAST/SPECTRAL status only), [coral] #D77F72 (failure only).
 *
 * Text contrasts are enforced by `DOTS17DesignTokenContractTest` with the WCAG 2.1
 * relative-luminance formula (same numbers as the packet's `checks/verification.md`:
 * ink 15.95, muted 9.92, amber 9.17, jade 7.92, coral 6.32 on bg).
 */
object R5Palette {
    val bg = Color(0xFF101417)
    val surface = Color(0xFF1B2226)
    val line = Color(0xFF344047)
    val ink = Color(0xFFF1EEE4)
    val muted = Color(0xFFB5C0BF)
    val amber = Color(0xFFE2AD66)
    val jade = Color(0xFF70B6AD)
    val coral = Color(0xFFD77F72)

    /** Name → token, for diagnostics / contract tests. */
    val all: List<Pair<String, Color>> = listOf(
        "bg" to bg,
        "surface" to surface,
        "line" to line,
        "ink" to ink,
        "muted" to muted,
        "amber" to amber,
        "jade" to jade,
        "coral" to coral
    )
}

/**
 * R5 layout metrics (8dp grid, 48dp minimum touch target, 72dp shutter,
 * 54dp review thumbnail / header row).
 */
object R5Metrics {
    val grid = 8.dp
    val minTarget = 48.dp
    val shutter = 72.dp
    val review = 54.dp
    val header = 54.dp
}

/** WCAG 2.1 contrast math used by the token contract test and diagnostics. */
object R5Contrast {
    const val MIN_TEXT = 4.5
    const val MIN_LARGE = 3.0

    fun channel(v: Float): Double {
        val c = v.toDouble()
        return if (c <= 0.03928) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
    }

    fun relativeLuminance(color: Color): Double =
        0.2126 * channel(color.red) + 0.7152 * channel(color.green) + 0.0722 * channel(color.blue)

    fun ratio(a: Color, b: Color): Double {
        val la = relativeLuminance(a)
        val lb = relativeLuminance(b)
        val hi = maxOf(la, lb)
        val lo = minOf(la, lb)
        return (hi + 0.05) / (lo + 0.05)
    }
}

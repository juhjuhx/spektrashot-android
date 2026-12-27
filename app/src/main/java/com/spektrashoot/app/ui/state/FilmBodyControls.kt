package com.spektrashoot.app.ui.state

import kotlin.math.roundToInt

/** A requested stop is not a hardware confirmation. Invalid metadata disables the wheel. */
internal fun EvState.offsetForStop(stop: Float): Float? {
    if (!stop.isFinite() || !step.isFinite() || step <= 0f || lowerIndex >= upperIndex) return null
    return (stop.roundToInt().coerceIn(lowerIndex, upperIndex) * step).takeIf { it.isFinite() }
}

/** Display orientation, not available panel width, determines which edge is long. */
internal fun finderRatio(output: Float?, portrait: Boolean): Float {
    val ratio = output?.takeIf { it.isFinite() && it > 0f } ?: (4f / 3f)
    return if (portrait) 1f / ratio else ratio
}

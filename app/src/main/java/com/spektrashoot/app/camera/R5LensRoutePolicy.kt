package com.spektrashoot.app.camera

// R5 seed. Adapt to existing CameraCatalog / CameraManager instead of parallel
// catalog. This file is intentionally in the control packet, not compiled by CI yet.
// All fields are read from actual registered CameraX/C2 capabilities.
data class R5CameraCandidate(
    val id: String, val parentLogicalId: String?, val backFacing: Boolean,
    val equivalentMm: Float?, val directlyExposed: Boolean, val logical: Boolean
)
data class R5LogicalZoom(
    val baseCameraId: String, val min: Float, val max: Float,
    val confirmedDefaultEquivalentMm: Float?
)
sealed interface R5LensRoute {
    data class DirectExposed(val id: String) : R5LensRoute
    data class LogicalZoom(val id: String, val ratio: Float, val expectedPhysicalId: String?) : R5LensRoute

    /**
     * R5 C1b：非 logical（直接曝露）鏡頭在合法 zoom 範圍內、超過其物理等效視角的倍率。
     * 這是裁切，不是光學；UI/verdict 不得標成 LogicalZoom 或 CONFIRMED_PHYSICAL。
     */
    data class DigitalCrop(val id: String, val ratio: Float) : R5LensRoute

    /**
     * R5 C1b：沒有可安全綁定的目標。選取時不送 selectLens / requestZoomRatio，
     * 只回報原因並讓其他可用 stop 繼續可選（fallback）。
     */
    data class Unavailable(val reason: String) : R5LensRoute
}
data class R5Stop(
    val stableId: String, val ratio: Float?, val label: String,
    val route: R5LensRoute, val candidatePhysicalId: String?
)
enum class R5PhysicalVerdict { PENDING, CONFIRMED_PHYSICAL, SYSTEM_SELECTED, DIFFERENT_PHYSICAL, DIGITAL_CROP, UNAVAILABLE }
object R5LensRoutePolicy {
    const val REASON_BASE_NOT_FOUND = "BASE_NOT_FOUND"
    const val REASON_BASE_NOT_DIRECTLY_EXPOSED = "BASE_NOT_DIRECTLY_EXPOSED"
    const val REASON_INVALID_ZOOM_RANGE = "INVALID_ZOOM_RANGE"

    private fun unavailableStop(baseCameraId: String, reason: String): R5Stop =
        R5Stop("unavailable:$baseCameraId", null, "鏡頭不可用",
            R5LensRoute.Unavailable(reason), null)

    fun stops(catalog: List<R5CameraCandidate>, actual: R5LogicalZoom): List<R5Stop> {
        val rangeValid = actual.min.isFinite() && actual.max.isFinite() &&
            actual.min > 0f && actual.max >= actual.min
        if (!rangeValid) return listOf(unavailableStop(actual.baseCameraId, REASON_INVALID_ZOOM_RANGE))
        val baseCandidate = catalog.firstOrNull { it.id == actual.baseCameraId && it.backFacing }
            ?: return emptyList()
        if (!baseCandidate.directlyExposed)
            return listOf(unavailableStop(actual.baseCameraId, REASON_BASE_NOT_DIRECTLY_EXPOSED))
        val base = baseCandidate
        val eq = actual.confirmedDefaultEquivalentMm?.takeIf { it.isFinite() && it > 0f }
        fun ratio(c: R5CameraCandidate): Float? =
            if (eq != null && c.equivalentMm != null && c.equivalentMm.isFinite() && c.equivalentMm > 0f)
                c.equivalentMm / eq else null
        fun label(r: Float) = String.format(java.util.Locale.US, "%.1f×", r)
        val feasible = actual.min..actual.max
        val output = mutableListOf<R5Stop>()
        // Logical children are descriptive; never direct-open an ID not exposed by CameraX.
        if (base.logical) {
            catalog.filter { it.backFacing && it.parentLogicalId == base.id }.forEach { c ->
                val r = ratio(c)
                // 0.08 ratio tolerance (same as verdict): float division of
                // 14.4/24 = 0.59999996 must still count as the 0.6x boundary stop.
                if (r != null && r >= feasible.start - 0.08f && r <= feasible.endInclusive + 0.08f) {
                    output += R5Stop("logical:${base.id}:${c.id}", r, label(r),
                        R5LensRoute.LogicalZoom(base.id, r, c.id), c.id)
                }
            }
        }
        // Standard zoom choices with actual same-session range, marked system-selected,
        // not optical assertions. No generic tele stop beyond supported max.
        // R5 C1b: for a non-logical (directly exposed) base, 1× is that lens itself and any
        // legal ratio beyond its physical angle is a DigitalCrop — never LogicalZoom.
        listOf(actual.min.takeIf { it < 1f }, 1f.takeIf { it in feasible },
            actual.max.takeIf { it < 1f }, 2f.takeIf { it in feasible },
            3f.takeIf { it in feasible }, 5f.takeIf { it in feasible }).filterNotNull().forEach { r ->
            if (output.none { it.ratio != null && kotlin.math.abs(it.ratio - r) < 0.08f }) {
                val route: R5LensRoute
                val candidateId: String?
                if (base.logical) {
                    route = R5LensRoute.LogicalZoom(base.id, r, null)
                    candidateId = null
                } else if (kotlin.math.abs(r - 1f) < 0.08f) {
                    route = R5LensRoute.DirectExposed(base.id)
                    candidateId = base.id
                } else if (r > 1f + 0.08f) {
                    route = R5LensRoute.DigitalCrop(base.id, r)
                    candidateId = null
                } else {
                    route = R5LensRoute.LogicalZoom(base.id, r, null)
                    candidateId = null
                }
                output += R5Stop("zoom:${base.id}:${label(r)}", r, label(r), route, candidateId)
            }
        }
        // Discrete directly exposed IDs, including when a second camera can't be reached
        // through base logical range. If logical and direct routes are both valid for
        // a stop, prefer same-session unless caller explicitly requests direct lens lock.
        catalog.filter { it.backFacing && it.directlyExposed && it.id != base.id }.forEach { c ->
            val r = ratio(c)
            if (r == null || output.none { it.ratio != null && kotlin.math.abs(it.ratio - r) < 0.08f })
                output += R5Stop("direct:${c.id}", r, r?.let(::label) ?: "鏡頭 ${c.id}",
                    R5LensRoute.DirectExposed(c.id), c.id)
        }
        if (output.isEmpty()) output += R5Stop("base:${base.id}", null, "目前鏡頭",
            R5LensRoute.DirectExposed(base.id), null)
        return output.sortedWith(compareBy<R5Stop> { it.ratio ?: Float.MAX_VALUE }.thenBy { it.stableId })
    }

    // Require matching bind epoch and real streaming readback in caller; never
    // synthesize physical success from a selected chip or requested ratio.
    fun verdict(route: R5LensRoute, streaming: Boolean, epochMatches: Boolean,
                boundLogicalOrDirect: String?, confirmedRatio: Float?, actualPhysicalId: String?): R5PhysicalVerdict {
        if (route is R5LensRoute.Unavailable) return R5PhysicalVerdict.UNAVAILABLE
        if (!epochMatches || !streaming) return R5PhysicalVerdict.PENDING
        return when (route) {
            is R5LensRoute.Unavailable -> R5PhysicalVerdict.UNAVAILABLE
            is R5LensRoute.DirectExposed ->
                if (boundLogicalOrDirect != route.id) R5PhysicalVerdict.UNAVAILABLE
                else if (actualPhysicalId == route.id) R5PhysicalVerdict.CONFIRMED_PHYSICAL
                else R5PhysicalVerdict.SYSTEM_SELECTED
            is R5LensRoute.LogicalZoom -> {
                if (boundLogicalOrDirect != route.id) return R5PhysicalVerdict.UNAVAILABLE
                if (confirmedRatio == null || kotlin.math.abs(confirmedRatio - route.ratio) > 0.08f)
                    return R5PhysicalVerdict.PENDING
                when {
                    route.expectedPhysicalId == null || actualPhysicalId == null -> R5PhysicalVerdict.SYSTEM_SELECTED
                    route.expectedPhysicalId == actualPhysicalId -> R5PhysicalVerdict.CONFIRMED_PHYSICAL
                    else -> R5PhysicalVerdict.DIFFERENT_PHYSICAL
                }
            }
            is R5LensRoute.DigitalCrop -> {
                if (boundLogicalOrDirect != route.id) R5PhysicalVerdict.UNAVAILABLE
                else if (confirmedRatio == null || kotlin.math.abs(confirmedRatio - route.ratio) > 0.08f)
                    R5PhysicalVerdict.PENDING
                else R5PhysicalVerdict.DIGITAL_CROP
            }
        }
    }
}

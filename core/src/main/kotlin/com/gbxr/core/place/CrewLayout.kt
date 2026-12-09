package com.gbxr.core.place

/**
 * Where the crew stands on a table, in meters, in the desk anchor's local space.
 * +Z points back at the wearer. Y is up. X is to the wearer's right.
 */
data class DeskCandidate(
    val center: Vec3,
    val distanceMeters: Float,
    val inFront: Boolean,
    val horizontalUp: Boolean,
    val tracking: Boolean,
    val table: Boolean,
)

object CrewLayout {
    const val SPACING_METERS = 0.18f
    const val ROW_GAP_METERS = 0.22f
    /** About 20 cm tall when the GLB is authored at roughly 1 m. */
    const val FIGURE_SCALE = 0.20f
    const val FALLBACK_FORWARD_METERS = 0.7f
    const val FALLBACK_DROP_METERS = 0.5f

    /**
     * Two staggered rows so 24 figures stay in front of the wearer without
     * stacking on one point. A single bot stands at the origin.
     */
    fun seatOffsets(count: Int): List<Vec3> {
        if (count <= 0) return emptyList()
        if (count == 1) return listOf(Vec3(0f, 0f, 0f))
        val backCount = count / 2
        val frontCount = count - backCount
        return row(frontCount, z = ROW_GAP_METERS / 2f) +
            row(backCount, z = -ROW_GAP_METERS / 2f, stagger = SPACING_METERS / 2f)
    }

    /** Prefer a tracked tabletop in front of the wearer. Otherwise the nearest horizontal plane. */
    fun chooseDesk(candidates: List<DeskCandidate>): DeskCandidate? =
        candidates
            .filter { it.tracking && it.horizontalUp && it.inFront && it.distanceMeters in 0.15f..2.5f }
            .sortedWith(compareBy<DeskCandidate> { if (it.table) 0 else 1 }.thenBy { it.distanceMeters })
            .firstOrNull()

    private fun row(n: Int, z: Float, stagger: Float = 0f): List<Vec3> {
        if (n <= 0) return emptyList()
        val start = -((n - 1) * SPACING_METERS) / 2f + stagger
        return List(n) { i -> Vec3(start + i * SPACING_METERS, 0f, z) }
    }
}

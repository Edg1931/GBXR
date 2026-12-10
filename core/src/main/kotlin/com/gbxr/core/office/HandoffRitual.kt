package com.gbxr.core.office

/**
 * The handoff ritual, as a pure timeline the headset animates.
 *
 * VISUAL DEMO ONLY: the progress is simulated on the device. Nothing here messages a real
 * bot or starts a real task.
 *
 * Phases: Jack announces ("Handing this to Lisa"), a task card flies from Jack to the
 * teammate, the teammate goes to their desk, a "working..." bubble fills, then done.
 */
class HandoffRitual(
    val fromBotId: String,
    val toBotId: String,
    val toBotName: String,
    val task: String,
    val announceMs: Long = 1_200,
    val flightMs: Long = 1_400,
    val walkMs: Long = 1_200,
    val workMs: Long = 8_000,
    val doneMs: Long = 2_500,
) {
    enum class Phase { ANNOUNCE, CARD_FLIGHT, WALK, WORKING, DONE, FINISHED }

    data class Frame(
        val phase: Phase,
        /** 0..1 inside the current phase. */
        val t: Float,
        /** Simulated work progress, 0..1 (only moves in WORKING). */
        val progress: Float,
    )

    val totalMs: Long get() = announceMs + flightMs + walkMs + workMs + doneMs

    val announcement: String get() = "Handing this to ${toBotName.substringBefore(' ')}"

    fun frame(elapsedMs: Long): Frame {
        var e = elapsedMs.coerceAtLeast(0)
        val spans = listOf(Phase.ANNOUNCE to announceMs, Phase.CARD_FLIGHT to flightMs, Phase.WALK to walkMs, Phase.WORKING to workMs, Phase.DONE to doneMs)
        for ((phase, len) in spans) {
            if (e < len) {
                val t = if (len == 0L) 1f else e.toFloat() / len
                val progress = when (phase) {
                    Phase.WORKING -> easeProgress(t)
                    Phase.DONE -> 1f
                    else -> 0f
                }
                return Frame(phase, t, progress)
            }
            e -= len
        }
        return Frame(Phase.FINISHED, 1f, 1f)
    }

    /** What the teammate's thought bubble says in a frame. */
    fun thought(frame: Frame): String = when (frame.phase) {
        Phase.ANNOUNCE, Phase.CARD_FLIGHT -> ""
        Phase.WALK -> "On it\u2026"
        Phase.WORKING -> "working\u2026 ${(frame.progress * 100).toInt()}%\n${ProjectBoardText.clip(task, 60)}"
        Phase.DONE -> "Done (demo): ${ProjectBoardText.clip(task, 50)}"
        Phase.FINISHED -> ""
    }

    companion object {
        const val DEMO_LABEL = "Demo \u2014 simulated progress, no real bot was messaged"

        /** Progress that moves in small bursts, like real work, but always reaches 100%. */
        fun easeProgress(t: Float): Float {
            val x = t.coerceIn(0f, 1f)
            val smooth = x * x * (3 - 2 * x)
            val bursty = smooth + 0.03f * kotlin.math.sin(x * 18f)
            return bursty.coerceIn(0f, 1f).let { if (x >= 1f) 1f else it }
        }

        /** Point along a small arc from [a] to [b] (x,y,z), lifted by [lift] at the middle. */
        fun arc(a: FloatArray, b: FloatArray, t: Float, lift: Float): FloatArray {
            val s = t.coerceIn(0f, 1f)
            val k = s * s * (3 - 2 * s)
            return floatArrayOf(
                a[0] + (b[0] - a[0]) * k,
                a[1] + (b[1] - a[1]) * k + lift * 4 * s * (1 - s),
                a[2] + (b[2] - a[2]) * k,
            )
        }
    }
}

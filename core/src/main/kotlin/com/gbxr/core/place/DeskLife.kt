package com.gbxr.core.place

import kotlin.math.atan2
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/** Rectangle on the desk, in the anchor's local meters. +Z faces the wearer. */
data class DeskBounds(val halfWidth: Float, val halfDepth: Float) {
    fun contains(x: Float, z: Float, margin: Float = 0f) =
        x in (-halfWidth + margin)..(halfWidth - margin) && z in (-halfDepth + margin)..(halfDepth - margin)
}

/**
 * What a figure is doing. They work at their own desk, and leave only for a
 * reason: water, coffee, a teammate's desk, or the meeting table.
 */
enum class DeskActivity {
    WORK, TO_WATER, AT_WATER, TO_COFFEE, AT_COFFEE, TO_PARTNER, AT_PARTNER,
    TO_MEETING, AT_MEETING, RETURN, HANDOFF, ATTENDING,
}

data class DeskSnapshot(
    val id: String,
    val x: Float,
    val z: Float,
    val yawRadians: Float,
    val bobMeters: Float,
    val walking: Boolean,
    val bubble: String?,
    val activity: DeskActivity,
)

data class OfficeFixtures(
    val waterX: Float,
    val waterZ: Float,
    val coffeeX: Float,
    val coffeeZ: Float,
    val meetingX: Float,
    val meetingZ: Float,
)

/**
 * Office routine for the crew. Each bot has a home desk and spends most of
 * the time there. Trips are short and end back at that desk.
 */
class DeskLife(
    seeds: List<Seed>,
    val bounds: DeskBounds,
    private val fixtures: OfficeFixtures = OfficeFixtures(0.8f, 0f, -0.8f, 0f, 0f, 0.35f),
    private val random: Random = Random(1),
) {
    data class Seed(val id: String, val name: String, val role: String, val x: Float, val z: Float)

    private class Actor(
        val id: String,
        val name: String,
        val role: String,
        val homeX: Float,
        val homeZ: Float,
        var x: Float,
        var z: Float,
        var yaw: Float,
        var activity: DeskActivity,
        var untilMillis: Long,
        var goalX: Float,
        var goalZ: Float,
        var bubble: String?,
        var bubbleUntil: Long,
    )

    private val actors = seeds.map {
        val x = it.x.coerceIn(-bounds.halfWidth, bounds.halfWidth)
        val z = it.z.coerceIn(-bounds.halfDepth, bounds.halfDepth)
        Actor(
            id = it.id, name = it.name, role = it.role,
            homeX = x, homeZ = z, x = x, z = z, yaw = 0f,
            activity = DeskActivity.WORK, untilMillis = Long.MAX_VALUE,
            goalX = x, goalZ = z, bubble = null, bubbleUntil = 0L,
        )
    }
    private val byId = actors.associateBy { it.id }
    private var started = false

    fun attend(id: String) {
        val actor = byId[id] ?: return
        actor.activity = DeskActivity.ATTENDING
        actor.bubble = null
        actor.yaw = 0f
        actor.untilMillis = Long.MAX_VALUE
    }

    fun release(id: String, nowMillis: Long) {
        val actor = byId[id] ?: return
        if (actor.activity == DeskActivity.ATTENDING) returnHome(actor, nowMillis)
    }

    /** Walk [moverId] over to [targetId]'s desk. Used when a reply hands work off. */
    fun approach(moverId: String, targetId: String, nowMillis: Long) {
        val mover = byId[moverId] ?: return
        val target = byId[targetId] ?: return
        if (mover.activity == DeskActivity.ATTENDING || moverId == targetId) return
        mover.activity = DeskActivity.HANDOFF
        mover.goalX = target.homeX
        mover.goalZ = target.homeZ
        mover.untilMillis = nowMillis + 12_000L
        mover.bubble = "Taking this to ${target.name}."
        mover.bubbleUntil = nowMillis + 4_000L
    }

    /**
     * Send [id] back to its own desk and keep it working there for [workMillis].
     * Used by the (simulated) handoff ritual.
     */
    fun focus(id: String, nowMillis: Long, workMillis: Long) {
        val actor = byId[id] ?: return
        if (actor.activity == DeskActivity.ATTENDING) return
        focusUntil[id] = nowMillis + workMillis
        if (distance(actor.x, actor.z, actor.homeX, actor.homeZ) < 0.07f) {
            actor.activity = DeskActivity.WORK
            actor.yaw = 0f
            actor.bubble = null
            actor.untilMillis = nowMillis + workMillis
        } else {
            returnHome(actor, nowMillis)
        }
    }

    private val focusUntil = mutableMapOf<String, Long>()

    /** A purposeful trip, used by the routine and by tests. */
    fun sendTo(id: String, place: String, nowMillis: Long) {
        val actor = byId[id] ?: return
        if (actor.activity == DeskActivity.ATTENDING) return
        when (place) {
            "water" -> go(actor, fixtures.waterX, fixtures.waterZ, DeskActivity.TO_WATER, nowMillis)
            "coffee" -> go(actor, fixtures.coffeeX, fixtures.coffeeZ, DeskActivity.TO_COFFEE, nowMillis)
            "meeting" -> go(actor, fixtures.meetingX, fixtures.meetingZ, DeskActivity.TO_MEETING, nowMillis)
            else -> {
                val partner = byId[place] ?: return
                go(actor, partner.homeX, partner.homeZ, DeskActivity.TO_PARTNER, nowMillis)
            }
        }
    }

    fun tick(nowMillis: Long, dtSeconds: Float): List<DeskSnapshot> {
        val dt = dtSeconds.coerceIn(0.01f, 0.2f)
        if (!started) {
            started = true
            actors.forEach { actor ->
                actor.activity = DeskActivity.WORK
                actor.untilMillis = nowMillis + 4_000L + random.nextLong(10_000L)
            }
        }
        for (actor in actors) {
            if (nowMillis >= actor.bubbleUntil) actor.bubble = null
            val traveling = isTraveling(actor.activity)
            if (actor.activity != DeskActivity.ATTENDING &&
                (nowMillis >= actor.untilMillis || (traveling && closeToGoal(actor)))
            ) {
                advance(actor, nowMillis)
            }
            step(actor, dt, nowMillis)
        }
        separate()
        return actors.map { snap(it, nowMillis) }
    }

    private fun advance(actor: Actor, nowMillis: Long) {
        when (actor.activity) {
            DeskActivity.TO_WATER -> arrive(actor, DeskActivity.AT_WATER, "${actor.name} is at the cooler.", nowMillis)
            DeskActivity.TO_COFFEE -> arrive(actor, DeskActivity.AT_COFFEE, "${actor.name} is getting coffee.", nowMillis)
            DeskActivity.TO_MEETING -> arrive(actor, DeskActivity.AT_MEETING, "Quick one at the board.", nowMillis)
            DeskActivity.TO_PARTNER, DeskActivity.HANDOFF -> arrive(actor, DeskActivity.AT_PARTNER, "Handing this over.", nowMillis)
            DeskActivity.AT_WATER, DeskActivity.AT_COFFEE, DeskActivity.AT_MEETING, DeskActivity.AT_PARTNER ->
                returnHome(actor, nowMillis)
            DeskActivity.RETURN -> {
                actor.x = actor.homeX
                actor.z = actor.homeZ
                actor.activity = DeskActivity.WORK
                actor.yaw = 0f
                actor.bubble = null
                actor.untilMillis = maxOf(nowMillis + 8_000L + random.nextLong(12_000L), focusUntil.remove(actor.id) ?: 0L)
            }
            else -> pickTrip(actor, nowMillis)
        }
    }

    private fun pickTrip(actor: Actor, nowMillis: Long) {
        val roll = random.nextInt(100)
        val partner = deskPartner(actor.id)?.let { byId[it] }
        when {
            roll < 58 -> {
                actor.activity = DeskActivity.WORK
                actor.untilMillis = nowMillis + 8_000L + random.nextLong(14_000L)
                actor.goalX = actor.homeX
                actor.goalZ = actor.homeZ
            }
            roll < 74 -> go(actor, fixtures.waterX, fixtures.waterZ, DeskActivity.TO_WATER, nowMillis)
            roll < 88 -> go(actor, fixtures.coffeeX, fixtures.coffeeZ, DeskActivity.TO_COFFEE, nowMillis)
            roll < 96 && partner != null -> go(actor, partner.homeX, partner.homeZ, DeskActivity.TO_PARTNER, nowMillis)
            else -> go(actor, fixtures.meetingX, fixtures.meetingZ, DeskActivity.TO_MEETING, nowMillis)
        }
    }

    private fun isTraveling(activity: DeskActivity) = activity == DeskActivity.TO_WATER ||
        activity == DeskActivity.TO_COFFEE ||
        activity == DeskActivity.TO_MEETING ||
        activity == DeskActivity.TO_PARTNER ||
        activity == DeskActivity.HANDOFF ||
        activity == DeskActivity.RETURN

    private fun closeToGoal(actor: Actor) =
        distance(actor.x, actor.z, actor.goalX, actor.goalZ) < 0.07f

    private fun go(actor: Actor, x: Float, z: Float, activity: DeskActivity, nowMillis: Long) {
        actor.activity = activity
        actor.goalX = x
        actor.goalZ = z
        actor.untilMillis = nowMillis + 14_000L
        actor.bubble = null
    }

    private fun arrive(actor: Actor, activity: DeskActivity, line: String, nowMillis: Long) {
        actor.activity = activity
        actor.bubble = line
        actor.bubbleUntil = nowMillis + 3_500L
        actor.untilMillis = nowMillis + 3_000L + random.nextLong(2_500L)
    }

    private fun returnHome(actor: Actor, nowMillis: Long) {
        actor.activity = DeskActivity.RETURN
        actor.goalX = actor.homeX
        actor.goalZ = actor.homeZ
        actor.bubble = null
        actor.untilMillis = nowMillis + 14_000L
    }

    private fun step(actor: Actor, dt: Float, nowMillis: Long) {
        when (actor.activity) {
            DeskActivity.ATTENDING -> actor.yaw = 0f
            DeskActivity.WORK -> {
                actor.yaw = sin(nowMillis / 900f) * 0.15f
                if (distance(actor.x, actor.z, actor.homeX, actor.homeZ) > 0.05f) {
                    walkToward(actor, actor.homeX, actor.homeZ, dt, 0.16f)
                }
            }
            DeskActivity.TO_WATER, DeskActivity.TO_COFFEE, DeskActivity.TO_MEETING,
            DeskActivity.TO_PARTNER, DeskActivity.HANDOFF, DeskActivity.RETURN ->
                walkToward(actor, actor.goalX, actor.goalZ, dt, 0.18f)
            DeskActivity.AT_WATER -> face(actor, fixtures.waterX, fixtures.waterZ)
            DeskActivity.AT_COFFEE -> face(actor, fixtures.coffeeX, fixtures.coffeeZ)
            DeskActivity.AT_MEETING -> face(actor, fixtures.meetingX, fixtures.meetingZ)
            DeskActivity.AT_PARTNER -> Unit
        }
        clamp(actor)
    }

    private fun walkToward(actor: Actor, tx: Float, tz: Float, dt: Float, speed: Float) {
        val dx = tx - actor.x
        val dz = tz - actor.z
        val dist = sqrt(dx * dx + dz * dz)
        if (dist < 0.05f) return
        val step = minOf(speed * dt, dist)
        actor.x += dx / dist * step
        actor.z += dz / dist * step
        actor.yaw = atan2(dx, dz)
    }

    private fun face(actor: Actor, tx: Float, tz: Float) {
        actor.yaw = atan2(tx - actor.x, tz - actor.z)
    }

    private fun separate() {
        val min = 0.13f
        for (i in actors.indices) {
            for (j in i + 1 until actors.size) {
                val a = actors[i]
                val b = actors[j]
                val dx = b.x - a.x
                val dz = b.z - a.z
                val dist = sqrt(dx * dx + dz * dz).coerceAtLeast(0.0001f)
                val need = if (a.activity == DeskActivity.ATTENDING || b.activity == DeskActivity.ATTENDING) 0.26f else min
                if (dist >= need) continue
                val push = (need - dist) / 2f
                val ux = dx / dist
                val uz = dz / dist
                if (a.activity != DeskActivity.ATTENDING) {
                    a.x -= ux * push
                    a.z -= uz * push
                }
                if (b.activity != DeskActivity.ATTENDING) {
                    b.x += ux * push
                    b.z += uz * push
                }
                clamp(a)
                clamp(b)
            }
        }
    }

    private fun clamp(actor: Actor) {
        val m = 0.04f
        actor.x = actor.x.coerceIn(-bounds.halfWidth + m, bounds.halfWidth - m)
        actor.z = actor.z.coerceIn(-bounds.halfDepth + m, bounds.halfDepth - m)
    }

    private fun distance(x: Float, z: Float, tx: Float, tz: Float): Float {
        val dx = x - tx
        val dz = z - tz
        return sqrt(dx * dx + dz * dz)
    }

    private fun snap(actor: Actor, nowMillis: Long): DeskSnapshot {
        val walking = actor.activity == DeskActivity.TO_WATER ||
            actor.activity == DeskActivity.TO_COFFEE ||
            actor.activity == DeskActivity.TO_MEETING ||
            actor.activity == DeskActivity.TO_PARTNER ||
            actor.activity == DeskActivity.HANDOFF ||
            actor.activity == DeskActivity.RETURN
        val bob = when {
            walking -> sin(nowMillis / 180f + actor.homeX) * 0.008f
            actor.activity == DeskActivity.WORK -> sin(nowMillis / 140f) * 0.003f
            else -> 0f
        }
        return DeskSnapshot(actor.id, actor.x, actor.z, actor.yaw, bob, walking, actor.bubble, actor.activity)
    }
}

/** A short in-character line. It names the bot's own job and does not call anyone. */
fun ambientLine(name: String, role: String, salt: Int): String {
    val topic = role.replaceFirstChar { it.lowercase() }
    val lines = listOf(
        "$name here. I'm on $topic.",
        "I can take the $topic piece.",
        "Still turning $topic over.",
        "That fits what I do.",
    )
    val index = salt.mod(lines.size).let { if (it < 0) it + lines.size else it }
    return lines[index]
}

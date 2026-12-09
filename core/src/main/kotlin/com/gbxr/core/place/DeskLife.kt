package com.gbxr.core.place

import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/** Rectangle on the desk, in the anchor's local meters. +Z faces the wearer. */
data class DeskBounds(val halfWidth: Float, val halfDepth: Float) {
    fun contains(x: Float, z: Float, margin: Float = 0f) =
        x in (-halfWidth + margin)..(halfWidth - margin) && z in (-halfDepth + margin)..(halfDepth - margin)
}

/**
 * What a figure is doing on the desk when nobody has selected it.
 * [ATTENDING] is the selected bot: it stops and faces the wearer.
 */
enum class DeskActivity { WANDER, IDLE, LOOK, PAIR, CLUSTER, ROLE, HANDOFF, ATTENDING }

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

/**
 * Moves the crew around the desk on its own clock.
 * Each bot picks its next activity at a random time so they do not move in step.
 */
class DeskLife(
    seeds: List<Seed>,
    val bounds: DeskBounds,
    private val random: Random = Random(1),
) {
    data class Seed(val id: String, val name: String, val role: String, val x: Float, val z: Float)

    private class Actor(
        val id: String,
        val name: String,
        val role: String,
        var x: Float,
        var z: Float,
        var yaw: Float,
        var activity: DeskActivity,
        var untilMillis: Long,
        var partnerId: String?,
        var goalX: Float,
        var goalZ: Float,
        var bubble: String?,
        var bubbleUntil: Long,
    )

    private val actors = seeds.map {
        Actor(
            id = it.id,
            name = it.name,
            role = it.role,
            x = it.x.coerceIn(-bounds.halfWidth, bounds.halfWidth),
            z = it.z.coerceIn(-bounds.halfDepth, bounds.halfDepth),
            yaw = 0f,
            activity = DeskActivity.IDLE,
            untilMillis = 0L,
            partnerId = null,
            goalX = it.x,
            goalZ = it.z,
            bubble = null,
            bubbleUntil = 0L,
        )
    }
    private val byId = actors.associateBy { it.id }
    private var started = false

    fun attend(id: String) {
        val actor = byId[id] ?: return
        actor.activity = DeskActivity.ATTENDING
        actor.partnerId = null
        actor.bubble = null
        actor.yaw = 0f
        actor.untilMillis = Long.MAX_VALUE
    }

    fun release(id: String, nowMillis: Long) {
        val actor = byId[id] ?: return
        if (actor.activity == DeskActivity.ATTENDING) pickNext(actor, nowMillis)
    }

    /** The named teammate walks over to [id]. Used when a reply hands work off. */
    fun approach(moverId: String, targetId: String, nowMillis: Long) {
        val mover = byId[moverId] ?: return
        val target = byId[targetId] ?: return
        if (mover.activity == DeskActivity.ATTENDING || moverId == targetId) return
        mover.activity = DeskActivity.HANDOFF
        mover.partnerId = targetId
        mover.goalX = target.x
        mover.goalZ = target.z
        mover.untilMillis = nowMillis + 8_000L
        mover.bubble = "Heading over to ${target.name}."
        mover.bubbleUntil = nowMillis + 4_000L
    }

    fun tick(nowMillis: Long, dtSeconds: Float): List<DeskSnapshot> {
        val dt = dtSeconds.coerceIn(0.01f, 0.2f)
        if (!started) {
            started = true
            actors.forEach { pickNext(it, nowMillis - random.nextLong(4_000L)) }
        }
        for (actor in actors) {
            if (nowMillis >= actor.bubbleUntil) actor.bubble = null
            if (actor.activity != DeskActivity.ATTENDING && nowMillis >= actor.untilMillis) {
                pickNext(actor, nowMillis)
            }
            step(actor, nowMillis, dt)
        }
        separate()
        return actors.map { snap(it, nowMillis) }
    }

    private fun pickNext(actor: Actor, nowMillis: Long) {
        val roll = random.nextInt(100)
        val next = when {
            roll < 34 -> DeskActivity.WANDER
            roll < 52 -> DeskActivity.IDLE
            roll < 66 -> DeskActivity.LOOK
            roll < 82 -> DeskActivity.PAIR
            roll < 92 -> DeskActivity.CLUSTER
            else -> DeskActivity.ROLE
        }
        actor.activity = next
        actor.untilMillis = nowMillis + when (next) {
            DeskActivity.WANDER -> 3_000L + random.nextLong(4_000L)
            DeskActivity.IDLE -> 1_500L + random.nextLong(3_500L)
            DeskActivity.LOOK -> 1_200L + random.nextLong(2_000L)
            DeskActivity.PAIR -> 4_000L + random.nextLong(3_000L)
            DeskActivity.CLUSTER -> 3_000L + random.nextLong(3_000L)
            DeskActivity.ROLE -> 2_000L + random.nextLong(2_000L)
            else -> 2_000L
        }
        actor.partnerId = null
        when (next) {
            DeskActivity.WANDER -> {
                actor.goalX = random.nextFloat() * bounds.halfWidth * 1.6f - bounds.halfWidth * 0.8f
                actor.goalZ = random.nextFloat() * bounds.halfDepth * 1.6f - bounds.halfDepth * 0.8f
            }
            DeskActivity.PAIR -> {
                val partner = nearestOther(actor)
                if (partner == null || partner.activity == DeskActivity.ATTENDING) {
                    actor.activity = DeskActivity.IDLE
                } else {
                    actor.partnerId = partner.id
                    partner.activity = DeskActivity.PAIR
                    partner.partnerId = actor.id
                    partner.untilMillis = actor.untilMillis
                    val line = ambientLine(actor.name, actor.role, random.nextInt())
                    val reply = ambientLine(partner.name, partner.role, random.nextInt())
                    actor.bubble = line
                    partner.bubble = reply
                    val show = nowMillis + 3_500L
                    actor.bubbleUntil = show
                    partner.bubbleUntil = show
                }
            }
            DeskActivity.ROLE -> {
                actor.bubble = ambientLine(actor.name, actor.role, random.nextInt())
                actor.bubbleUntil = nowMillis + 3_000L
            }
            else -> Unit
        }
    }

    private fun step(actor: Actor, nowMillis: Long, dt: Float) {
        when (actor.activity) {
            DeskActivity.ATTENDING -> {
                actor.yaw = 0f
            }
            DeskActivity.IDLE -> Unit
            DeskActivity.LOOK -> actor.yaw = sin(nowMillis / 450f) * 0.6f
            DeskActivity.WANDER, DeskActivity.HANDOFF -> walkToward(actor, actor.goalX, actor.goalZ, dt, if (actor.activity == DeskActivity.HANDOFF) 0.22f else 0.14f)
            DeskActivity.PAIR -> {
                val partner = actor.partnerId?.let { byId[it] }
                if (partner == null) {
                    actor.activity = DeskActivity.IDLE
                } else {
                    walkToward(actor, partner.x, partner.z, dt, 0.12f)
                    if (distance(actor, partner) < 0.28f) face(actor, partner.x, partner.z)
                }
            }
            DeskActivity.CLUSTER -> {
                val mates = actors.filter { it.activity == DeskActivity.CLUSTER && it.id != actor.id }
                if (mates.isEmpty()) {
                    actor.activity = DeskActivity.IDLE
                } else {
                    val cx = mates.map { it.x }.average().toFloat()
                    val cz = mates.map { it.z }.average().toFloat()
                    walkToward(actor, cx, cz, dt, 0.1f)
                }
            }
            DeskActivity.ROLE -> actor.yaw = sin(nowMillis / 300f) * 0.25f
        }
        clamp(actor)
    }

    private fun walkToward(actor: Actor, tx: Float, tz: Float, dt: Float, speed: Float) {
        val dx = tx - actor.x
        val dz = tz - actor.z
        val dist = sqrt(dx * dx + dz * dz)
        if (dist < 0.04f) return
        val step = minOf(speed * dt, dist)
        actor.x += dx / dist * step
        actor.z += dz / dist * step
        actor.yaw = atan2(dx, dz)
    }

    private fun face(actor: Actor, tx: Float, tz: Float) {
        actor.yaw = atan2(tx - actor.x, tz - actor.z)
    }

    private fun separate() {
        val min = 0.14f
        for (i in actors.indices) {
            for (j in i + 1 until actors.size) {
                val a = actors[i]
                val b = actors[j]
                val dx = b.x - a.x
                val dz = b.z - a.z
                val dist = sqrt(dx * dx + dz * dz).coerceAtLeast(0.0001f)
                val need = if (a.activity == DeskActivity.ATTENDING || b.activity == DeskActivity.ATTENDING) 0.28f else min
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

    private fun nearestOther(actor: Actor): Actor? =
        actors.filter { it.id != actor.id && it.activity != DeskActivity.ATTENDING }
            .minByOrNull { distance(actor, it) }

    private fun distance(a: Actor, b: Actor): Float {
        val dx = a.x - b.x
        val dz = a.z - b.z
        return sqrt(dx * dx + dz * dz)
    }

    private fun snap(actor: Actor, nowMillis: Long): DeskSnapshot {
        val walking = actor.activity == DeskActivity.WANDER ||
            actor.activity == DeskActivity.HANDOFF ||
            actor.activity == DeskActivity.CLUSTER ||
            (actor.activity == DeskActivity.PAIR && actor.partnerId != null)
        val bob = if (walking) sin(nowMillis / 180f + actor.x) * 0.008f else 0f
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

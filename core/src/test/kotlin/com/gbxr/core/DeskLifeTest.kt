package com.gbxr.core

import com.gbxr.core.place.DeskActivity
import com.gbxr.core.place.DeskBounds
import com.gbxr.core.place.DeskLife
import com.gbxr.core.place.OfficeLayout
import com.gbxr.core.place.ambientLine
import com.gbxr.core.place.deskPartner
import kotlin.math.sqrt
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DeskLifeTest {
    private val bounds = DeskBounds(halfWidth = 1.1f, halfDepth = 0.5f)

    @Test
    fun focusSendsABotHomeAndKeepsItWorking() {
        val life = life()
        var now = 0L
        repeat(60) { now += 100; life.tick(now, 0.1f) }
        life.focus("lisa", now, 20_000L)
        var atDesk = false
        repeat(200) {
            now += 100
            val lisa = life.tick(now, 0.1f).first { it.id == "lisa" }
            if (lisa.activity == DeskActivity.WORK) atDesk = true
            if (atDesk && now < 18_000L) assertEquals(DeskActivity.WORK, lisa.activity, "stays at work during the demo")
        }
        assertTrue(atDesk, "lisa got back to her desk")
    }

    @Test
    fun wanderingStaysInsideTheDesk() {
        val life = life()
        var now = 0L
        repeat(400) {
            now += 100
            val snaps = life.tick(now, 0.1f)
            for (s in snaps) {
                assertTrue(bounds.contains(s.x, s.z, margin = 0.03f), "${s.id} left the desk at ${s.x}, ${s.z}")
            }
        }
    }

    @Test
    fun figuresDoNotOccupyTheSamePoint() {
        val life = life()
        var now = 0L
        var closest = Float.MAX_VALUE
        repeat(200) {
            now += 100
            val snaps = life.tick(now, 0.1f)
            closest = minOf(closest, closestPair(snaps.map { it.x to it.z }))
        }
        assertTrue(closest > 0.08f, "closest pair was $closest")
    }

    @Test
    fun theSelectedBotStopsAndFacesTheWearer() {
        val life = life()
        life.tick(0L, 0.1f)
        life.attend("maggie")
        val before = life.tick(1_000L, 0.1f).first { it.id == "maggie" }
        val after = life.tick(4_000L, 0.1f).first { it.id == "maggie" }
        assertEquals(DeskActivity.ATTENDING, after.activity)
        assertEquals(0f, after.yawRadians)
        assertEquals(before.x, after.x)
        assertEquals(before.z, after.z)
        assertTrue(after.bubble == null)
        val others = life.tick(5_000L, 0.1f).filter { it.id != "maggie" }
        assertTrue(others.any { it.activity != DeskActivity.ATTENDING })
    }

    @Test
    fun releasingTheBotLetsItRoamAgain() {
        val life = life()
        life.tick(0L, 0.1f)
        life.attend("clair")
        life.release("clair", 2_000L)
        val later = life.tick(3_000L, 0.1f).first { it.id == "clair" }
        assertTrue(later.activity != DeskActivity.ATTENDING)
    }

    @Test
    fun aHandoffWalksTowardTheNamedTeammate() {
        val life = life()
        life.tick(0L, 0.1f)
        val start = life.tick(100L, 0.1f).first { it.id == "lisa" }
        life.approach("lisa", "bobby", 200L)
        var now = 200L
        var lisa = start
        repeat(30) {
            now += 100
            lisa = life.tick(now, 0.1f).first { it.id == "lisa" }
        }
        val bobby = life.tick(now, 0.1f).first { it.id == "bobby" }
        val moved = sqrt((lisa.x - start.x) * (lisa.x - start.x) + (lisa.z - start.z) * (lisa.z - start.z))
        assertTrue(moved > 0.05f, "lisa did not walk")
        val gap = sqrt((lisa.x - bobby.x) * (lisa.x - bobby.x) + (lisa.z - bobby.z) * (lisa.z - bobby.z))
        assertTrue(gap < 0.6f, "lisa did not head toward bobby ($gap)")
    }

    @Test
    fun theyStartAtTheirOwnDesksInsteadOfWandering() {
        val life = life()
        val snaps = life.tick(1_000L, 0.1f)
        val maggie = snaps.first { it.id == "maggie" }
        assertEquals(DeskActivity.WORK, maggie.activity)
        assertTrue(kotlin.math.abs(maggie.x - -0.4f) < 0.05f)
        assertTrue(!maggie.walking)
    }

    @Test
    fun aWaterTripGoesToTheCoolerAndComesBack() {
        val life = life()
        life.tick(0L, 0.1f)
        life.sendTo("lisa", "water", 100L)
        var now = 100L
        var lisa = life.tick(now, 0.1f).first { it.id == "lisa" }
        var reached = false
        repeat(80) {
            now += 100
            lisa = life.tick(now, 0.1f).first { it.id == "lisa" }
            if (kotlin.math.abs(lisa.x - 0.8f) < 0.2f) reached = true
        }
        assertTrue(reached, "lisa never reached the cooler")
        repeat(160) {
            now += 100
            lisa = life.tick(now, 0.1f).first { it.id == "lisa" }
        }
        assertEquals(DeskActivity.WORK, lisa.activity)
        assertTrue(kotlin.math.abs(lisa.x - 0.4f) < 0.15f, "lisa did not return to her desk (${lisa.x})")
    }

    @Test
    fun theOfficeHasADeskPerBotAndSharedPlacesInsideTheBounds() {
        val plan = OfficeLayout.plan(24)
        assertEquals(24, plan.desks.size)
        val spots = plan.desks + plan.water + plan.coffee + plan.meeting + plan.plants + plan.cabinets
        for (spot in spots) {
            assertTrue(plan.bounds.contains(spot.x, spot.z, margin = 0.02f), "$spot is outside the office")
        }
        // Furniture: a workstation per bot, a back wall with a whiteboard and bulletin boards, water and coffee.
        val kinds = plan.props.groupingBy { it.kind }.eachCount()
        assertEquals(24, kinds[com.gbxr.core.place.PropKind.WORKSTATION])
        assertEquals(1, kinds[com.gbxr.core.place.PropKind.WHITEBOARD])
        assertTrue((kinds[com.gbxr.core.place.PropKind.BULLETIN_BOARD] ?: 0) >= 2)
        assertEquals(1, kinds[com.gbxr.core.place.PropKind.WATER_COOLER])
        assertEquals(1, kinds[com.gbxr.core.place.PropKind.COFFEE_STATION])
        assertTrue((kinds[com.gbxr.core.place.PropKind.PLANT] ?: 0) >= 2)
        for (prop in plan.props) {
            assertTrue(plan.bounds.contains(prop.x, prop.z, margin = 0.02f), "$prop is outside the office")
        }
        // Side furniture stays clear of the outer desks, and the walk-to spots are not inside the furniture.
        val outerDeskEdge = plan.desks.maxOf { kotlin.math.abs(it.x) } + 0.075f
        for (prop in plan.props.filter { it.kind in setOf(com.gbxr.core.place.PropKind.WATER_COOLER, com.gbxr.core.place.PropKind.COFFEE_STATION, com.gbxr.core.place.PropKind.MEETING_TABLE) }) {
            assertTrue(kotlin.math.abs(prop.x) - 0.05f > outerDeskEdge, "$prop overlaps a desk")
        }
        val world = plan.bounds.halfWidth * 2 * com.gbxr.core.place.OfficeLayout.SCENE_SCALE
        assertTrue(world < 1.2f, "the office is still ${world} m wide")
        assertEquals("clair", deskPartner("lisa"))
        assertEquals("maggie", deskPartner("mark"))
    }

    @Test
    fun ambientLinesUseTheBotsRole() {
        val line = ambientLine("Penny Pincher", "Financial", 1)
        assertTrue(line.contains("financial"), line)
    }

    private fun life() = DeskLife(
        listOf(
            DeskLife.Seed("maggie", "Maggie", "Golden Group marketing", -0.4f, 0.1f),
            DeskLife.Seed("clair", "Clair Toclose", "Transaction coordinator", 0f, 0.1f),
            DeskLife.Seed("lisa", "Lisa Listwell", "Listing launch", 0.4f, -0.1f),
            DeskLife.Seed("bobby", "Bobby Buysmart", "Buyers, showings and tours", -0.2f, -0.1f),
        ),
        bounds,
        random = Random(7),
    )

    private fun closestPair(points: List<Pair<Float, Float>>): Float {
        var best = Float.MAX_VALUE
        for (i in points.indices) {
            for (j in i + 1 until points.size) {
                val dx = points[i].first - points[j].first
                val dz = points[i].second - points[j].second
                val d = sqrt(dx * dx + dz * dz)
                if (d < best) best = d
            }
        }
        return best
    }
}

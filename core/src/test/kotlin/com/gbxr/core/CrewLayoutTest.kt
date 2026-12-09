package com.gbxr.core

import com.gbxr.core.place.CrewLayout
import com.gbxr.core.place.DeskCandidate
import com.gbxr.core.place.Vec3
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CrewLayoutTest {
    @Test
    fun noBotsMeansNoSeats() {
        assertTrue(CrewLayout.seatOffsets(0).isEmpty())
    }

    @Test
    fun oneBotStandsAtTheCenter() {
        assertEquals(listOf(Vec3(0f, 0f, 0f)), CrewLayout.seatOffsets(1))
    }

    @Test
    fun twentyFourBotsUseTwoRowsAndStayApart() {
        val seats = CrewLayout.seatOffsets(24)
        assertEquals(24, seats.size)
        assertTrue(seats.all { it.y == 0f })
        assertEquals(2, seats.map { it.z }.distinct().size)
        val closest = closestPair(seats)
        assertTrue(closest >= CrewLayout.SPACING_METERS * 0.9f, "closest pair was $closest")
        val width = seats.maxOf { it.x } - seats.minOf { it.x }
        assertTrue(width < 2.2f, "row was $width m wide")
    }

    @Test
    fun aTableBeatsACloserFloor() {
        val floor = DeskCandidate(Vec3(0f, 0f, -1f), 0.4f, inFront = true, horizontalUp = true, tracking = true, table = false)
        val table = DeskCandidate(Vec3(0f, 0.7f, -1f), 0.9f, inFront = true, horizontalUp = true, tracking = true, table = true)
        val behind = DeskCandidate(Vec3(0f, 0.7f, 1f), 0.3f, inFront = false, horizontalUp = true, tracking = true, table = true)
        assertEquals(table, CrewLayout.chooseDesk(listOf(floor, behind, table)))
    }

    @Test
    fun noUsablePlaneMeansNoChoice() {
        val lost = DeskCandidate(Vec3(0f, 0f, 0f), 0.5f, inFront = true, horizontalUp = true, tracking = false, table = true)
        val wall = DeskCandidate(Vec3(0f, 0f, 0f), 0.5f, inFront = true, horizontalUp = false, tracking = true, table = false)
        assertNull(CrewLayout.chooseDesk(listOf(lost, wall)))
    }

    private fun closestPair(seats: List<Vec3>): Float {
        var best = Float.MAX_VALUE
        for (i in seats.indices) {
            for (j in i + 1 until seats.size) {
                val d = seats[i] - seats[j]
                val dist = sqrt(d.x * d.x + d.y * d.y + d.z * d.z)
                if (dist < best) best = dist
            }
        }
        return best
    }
}

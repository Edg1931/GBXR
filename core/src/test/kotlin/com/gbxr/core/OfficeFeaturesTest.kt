package com.gbxr.core

import com.gbxr.core.model.BotProfile
import com.gbxr.core.office.HandoffRitual
import com.gbxr.core.office.LeftOff
import com.gbxr.core.office.ProjectBoard
import com.gbxr.core.office.ProjectBoardText
import com.gbxr.core.office.resolveBot
import com.gbxr.core.place.ChatTurn
import java.io.File
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OfficeFeaturesTest {
    private val roster = generateSequence(File("").absoluteFile) { it.parentFile }
        .map { File(it, "bots") }.first { it.isDirectory }
        .listFiles { f -> f.extension == "json" }!!.map { BotProfile.parse(it.readText()) }

    private val snapshot = generateSequence(File("").absoluteFile) { it.parentFile }
        .map { File(it, "backend/src/projects.json") }.first { it.isFile }.readText()

    private val now = Instant.parse("2026-12-10T22:00:00Z").toEpochMilli()

    @Test
    fun snapshotParsesIntoFiveProjects() {
        val board = ProjectBoard.parse(snapshot)
        assertEquals(listOf("Relens", "Digital Streets", "Real-Estate-CRM", "GBXR", "Family Locker"), board.projects.map { it.name })
        assertEquals("snapshot", board.source)
        assertTrue(ProjectBoardText.sourceLine(board, now).startsWith("Snapshot"))
    }

    @Test
    fun panelRowsAreShortEnoughForTheGlasses() {
        val board = ProjectBoard.parse(
            """{"source":"github","updatedAt":"2026-12-10T21:00:00Z","projects":[
              {"id":"relens","name":"Relens","openPrs":2,"ci":"failure","lastCommitAt":"2026-12-10T19:00:00Z",
               "lastCommit":"A very long commit message that keeps going well past what fits on a tiny panel"}]}""",
        )
        val (title, detail) = ProjectBoardText.panelRows(board, now).single()
        assertEquals("\u2717 Relens", title)
        assertTrue(detail.startsWith("2 open PRs \u00b7 CI failing \u00b7 3h ago"), detail)
        assertTrue(detail.lines().last().length <= 46, "commit line clipped")
        assertEquals("Live from GitHub \u00b7 1h ago", ProjectBoardText.sourceLine(board, now))
        assertEquals(listOf("\u2717 Relens \u2022 2 PR"), ProjectBoardText.boardLines(board))
    }

    @Test
    fun leftOffNoteKeepsTheLastLinesAndRoundTrips() {
        val history = listOf(ChatTurn(true, "Hi"), ChatTurn(true, "Price the Elm St listing"), ChatTurn(false, "I'd list it at 425k."))
        val note = LeftOff.noteFrom(history, "Lisa Listwell")
        assertEquals("You: Price the Elm St listing / Lisa: I'd list it at 425k.", note)
        assertTrue(LeftOff.noteFrom(List(5) { ChatTurn(false, "x".repeat(200)) }, "Lisa").length <= LeftOff.MAX_NOTE)

        val saved = LeftOff("lisa", note, "2026-12-10T21:00:00Z")
        assertEquals(saved, LeftOff.decode(saved.encode()))
        assertNull(LeftOff.decode("not json"))
        assertNull(LeftOff.decode(null))

        val bot = roster.first { it.id == "chief" }
        assertEquals("Picking up where you left off: hello", LeftOff.greeting(LeftOff("chief", "hello"), bot))
        assertTrue(LeftOff.greeting(LeftOff("chief"), bot).endsWith("with ${bot.name}."))

        val older = LeftOff("chief", "a", "2026-12-10T10:00:00Z")
        assertEquals(saved, LeftOff.newest(older, saved))
        assertEquals(saved, LeftOff.newest(saved, older))
        assertEquals(older, LeftOff.newest(older, null))
    }

    @Test
    fun botsResolveByIdOrName() {
        val chief = roster.first { it.id == "chief" }
        assertEquals(chief, resolveBot(roster, "chief"))
        assertEquals(chief, resolveBot(roster, chief.name.substringBefore(' ').uppercase()))
        assertNull(resolveBot(roster, "nobody-here"))
        assertNull(resolveBot(roster, " "))
    }

    @Test
    fun handoffRitualRunsThroughEveryPhase() {
        val r = HandoffRitual("chief", "lisa", "Lisa Listwell", "Draft the listing")
        assertEquals("Handing this to Lisa", r.announcement)
        val phases = (0..r.totalMs + 100 step 100).map { r.frame(it).phase }.distinct()
        assertEquals(HandoffRitual.Phase.entries.toList(), phases)

        var last = -1f
        for (ms in 0..r.totalMs step 50) {
            val p = r.frame(ms).progress
            if (r.frame(ms).phase == HandoffRitual.Phase.WORKING) assertTrue(p in 0f..1f)
            last = p
        }
        assertEquals(1f, last)
        val mid = r.frame(r.announceMs + r.flightMs + r.walkMs + r.workMs / 2)
        assertEquals(HandoffRitual.Phase.WORKING, mid.phase)
        assertTrue(r.thought(mid).startsWith("working\u2026 "))
        assertTrue(r.thought(r.frame(r.totalMs - 1)).startsWith("Done (demo)"))

        val a = floatArrayOf(0f, 0f, 0f)
        val b = floatArrayOf(1f, 0f, 0f)
        assertEquals(0.1f, HandoffRitual.arc(a, b, 0.5f, 0.1f)[1], 1e-5f)
        assertEquals(1f, HandoffRitual.arc(a, b, 1f, 0.1f)[0], 1e-5f)
    }
}

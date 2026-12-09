package com.gbxr.core

import com.gbxr.core.place.ConversationLog
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ConversationLogTest {
    @Test
    fun partialUserSpeechStreamsThenBecomesOneTurn() {
        val log = ConversationLog()
        log.userWords("hel", partial = true)
        log.userWords("lo", partial = true)
        assertEquals("hello", log.userPartial)
        assertTrue(log.history().isEmpty())
        log.userWords("hello there", partial = false)
        assertEquals("", log.userPartial)
        assertEquals(listOf(false to "hello there").map { it.second }, log.history().map { it.text })
        assertTrue(log.history().single().fromUser)
    }

    @Test
    fun aFinalTranscriptReplacesThePartialInsteadOfDuplicatingIt() {
        val log = ConversationLog()
        log.botWords("On ", partial = true)
        log.botWords("it.", partial = true)
        log.botWords("On it.", partial = false)
        assertEquals(1, log.history().size)
        assertEquals("On it.", log.history().single().text)
        assertTrue(!log.history().single().fromUser)
    }

    @Test
    fun historyKeepsOnlyTheLatestTurns() {
        val log = ConversationLog(maxTurns = 3)
        repeat(5) { log.userWords("line $it", partial = false) }
        assertEquals(listOf("line 2", "line 3", "line 4"), log.history().map { it.text })
    }

    @Test
    fun historyStaysWhenNewPartialsArrive() {
        val log = ConversationLog()
        log.userWords("Find a listing", partial = false)
        log.botWords("I'll ask Lisa.", partial = false)
        log.userWords("and ", partial = true)
        assertEquals(2, log.history().size)
        assertEquals("and ", log.userPartial)
    }
}

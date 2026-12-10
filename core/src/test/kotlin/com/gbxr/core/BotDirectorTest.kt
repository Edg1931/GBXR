package com.gbxr.core

import com.gbxr.core.api.BotBackend
import com.gbxr.core.api.BotNotification
import com.gbxr.core.api.PerceptionResult
import com.gbxr.core.api.VoiceSessionGrant
import com.gbxr.core.behavior.BotState
import com.gbxr.core.behavior.Priority
import com.gbxr.core.director.AvatarStage
import com.gbxr.core.director.BotDirector
import com.gbxr.core.director.VoiceLink
import com.gbxr.core.model.BotProfile
import com.gbxr.core.model.PerceptionKind
import com.gbxr.core.model.Placement
import com.gbxr.core.model.TriggerSpec
import com.gbxr.core.place.SensorFrame
import com.gbxr.core.place.Vec3
import com.gbxr.core.voice.VoiceListener
import kotlinx.serialization.json.JsonObject
import java.io.File
import java.time.LocalDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class BotDirectorTest {
    private val roster = generateSequence(File("").absoluteFile) { it.parentFile }
        .map { File(it, "bots") }.first { it.isDirectory }
        .listFiles { f -> f.extension == "json" }!!.map { BotProfile.parse(it.readText()) }

    private fun placed(id: String, perception: PerceptionKind, triggers: List<TriggerSpec>) = BotProfile(
        id = id,
        name = id,
        role = "test",
        voice = "rex",
        personality = "",
        instructions = "",
        avatar = "placeholder.glb",
        placement = Placement("Spot", triggers, perception = perception),
    )

    private class FakeBackend : BotBackend {
        val perceived = mutableListOf<Pair<String, PerceptionKind>>()
        val tools = mutableListOf<String>()
        var perception = PerceptionResult("Your spinach needs using today.", Priority.NORMAL)
        var pending = listOf<BotNotification>()
        override fun voiceSession(botId: String) = VoiceSessionGrant("s", 0, JsonObject(emptyMap()))
        override fun chat(botId: String, text: String, history: List<Pair<Boolean, String>>) = "On it."
        override fun perceive(botId: String, kind: PerceptionKind, jpegFrames: List<ByteArray>) =
            perception.also { perceived += botId to kind }
        override fun callTool(botId: String, name: String, argumentsJson: String): String {
            tools += "$botId:$name"
            if (name == "delegate_task") return """{"simulated":true,"botId":"lisa","botName":"Lisa","task":"Draft the listing"}"""
            if (name == "delegate_to_bot") return """{"missionId":"m1","tasks":[{"taskId":"a","botId":"maggie","title":"x"},{"taskId":"b","botId":"clair","title":"y"}]}"""
            return if (name == "create_task") """{"taskId":"t9","status":"queued"}""" else """{"ok":true}"""
        }
        override fun notifications() = pending.also { pending = emptyList() }
    }

    private class Harness(roster: List<BotProfile>, pillBotId: String = "", voiceReady: Boolean = false) {
        val backend = FakeBackend()
        val typed = mutableListOf<Pair<String, String>>()
        var listens = 0
        val said = mutableListOf<Pair<String, String>>()
        val phone = mutableListOf<Pair<String, String>>()
        val states = mutableListOf<Pair<String, BotState>>()
        val listeners = mutableMapOf<String, VoiceListener>()
        val toolResults = mutableListOf<String>()
        val handoffs = mutableListOf<Triple<String, String, String>>()
        val director = BotDirector(
            bots = roster,
            backend = backend,
            camera = { n -> List(n) { byteArrayOf(1) } },
            stage = object : AvatarStage {
                override fun setState(botId: String, state: BotState) { states += botId to state }
                override fun showCaption(botId: String, text: String) {}
            },
            voice = { bot, _, listener ->
                listeners[bot.id] = listener
                object : VoiceLink {
                    override val ready = voiceReady
                    override fun listen() { listens++ }
                    override fun sendUserText(text: String) { typed += bot.id to text }
                    override fun say(text: String) { said += bot.id to text }
                    override fun sendToolResult(callId: String, outputJson: String) { toolResults += outputJson }
                    override fun close() {}
                }
            },
            companion = { bot, text -> phone += bot.id to text },
            io = { it.run() },
            medsReminder = { "It's time for your Metformin." },
            pillBotId = pillBotId,
            talk = object : com.gbxr.core.director.TalkSurface {
                override fun onHandoff(fromBotId: String, toBotId: String, task: String) { handoffs += Triple(fromBotId, toBotId, task) }
            },
        )
    }

    private val fridge = Vec3(0f, 1.2f, -1f)
    private val head = Vec3(0f, 1.6f, 0f)
    private val gaze = (fridge - head).let { Vec3(it.x / it.length(), it.y / it.length(), it.z / it.length()) }
    private val noon = LocalDateTime.of(2026, 11, 24, 12, 0)

    @Test
    fun openingTheFridgeMakesPantryLookAndSpeak() {
        val bot = placed("bobby", PerceptionKind.FRIDGE, listOf(TriggerSpec.Gaze(dwellMillis = 800, requireSceneChange = true)))
        val h = Harness(listOf(bot))
        h.director.placeBot("bobby", "fridge-anchor")
        h.director.onFrame(SensorFrame(noon, 0, head, gaze, mapOf("fridge-anchor" to fridge), sceneChange = 0.8f))
        h.director.onFrame(SensorFrame(noon, 900, head, gaze, mapOf("fridge-anchor" to fridge), sceneChange = 0.8f))

        assertEquals(listOf("bobby" to PerceptionKind.FRIDGE), h.backend.perceived)
        assertEquals(listOf("bobby" to "Your spinach needs using today."), h.said)
        assertTrue(h.states.contains("bobby" to BotState.NOTICING))

        // Bot starts talking, then finishes: body language follows.
        h.listeners.getValue("bobby").onAudio(byteArrayOf(0))
        assertEquals(BotState.SPEAKING, h.director.state("bobby"))
        h.listeners.getValue("bobby").onResponseDone()
        assertEquals(BotState.LISTENING, h.director.state("bobby"))
    }

    @Test
    fun pillReminderGoesToPhoneWhenGlassesAreOff() {
        val bot = placed("mandy", PerceptionKind.PILLS, listOf(TriggerSpec.Schedule(listOf("08:00"))))
        val h = Harness(listOf(bot), pillBotId = "mandy")
        h.director.placeBot("mandy", "pills-anchor")
        val morning = LocalDateTime.of(2026, 11, 24, 8, 2)
        h.director.onFrame(SensorFrame(morning, 0, head, Vec3(0f, 0f, 1f), emptyMap(), worn = false))
        assertEquals(listOf("mandy" to "It's time for your Metformin."), h.phone)
        assertTrue(h.said.isEmpty())
    }

    @Test
    fun delegatedTaskShowsWorkingAndReportsBack() {
        val h = Harness(roster)
        h.director.summon("maggie")
        h.director.onFrame(SensorFrame(noon, 0, head, gaze, emptyMap()))
        h.listeners.getValue("maggie").onToolCall("c1", "create_task", """{"title":"Compare glasses"}""")
        assertEquals(listOf("maggie:create_task"), h.backend.tools)
        assertEquals(1, h.toolResults.size)
        h.director.dismiss("maggie")
        assertEquals(BotState.WORKING, h.director.state("maggie"))

        h.backend.pending = listOf(BotNotification("maggie", "Task finished: Compare glasses", "t", taskId = "t9"))
        h.director.checkNotifications()
        assertEquals(BotState.NOTICING, h.director.state("maggie"))
        assertTrue(h.said.last().second.startsWith("Task finished: Compare glasses"))
    }

    @Test
    fun chiefDelegatesAndTheTeamGetsToWork() {
        val h = Harness(roster)
        h.director.onFrame(SensorFrame(noon, 0, head, gaze, emptyMap()))
        h.director.summon("chief")
        h.listeners.getValue("chief").onToolCall("c1", "delegate_to_bot", """{"goal":"trip"}""")
        assertEquals(BotState.WORKING, h.director.state("maggie"))
        assertEquals(BotState.WORKING, h.director.state("clair"))

        h.backend.pending = listOf(BotNotification("maggie", "Task finished: x", "t", taskId = "a"))
        h.director.checkNotifications()
        assertEquals(BotState.NOTICING, h.director.state("maggie"))
        assertEquals(BotState.WORKING, h.director.state("clair"), "still on its assignment")
    }

    @Test
    fun delegateTaskPlaysTheSimulatedHandoff() {
        val h = Harness(roster)
        h.director.summon("chief")
        h.listeners.getValue("chief").onToolCall("c2", "delegate_task", """{"bot":"Lisa","task":"Draft the listing"}""")
        assertEquals(listOf(Triple("chief", "lisa", "Draft the listing")), h.handoffs)
        assertTrue(h.toolResults.last().contains("\"simulated\":true"), "Jack is told it was a demo")
    }

    @Test
    fun newsDuringQuietHoursIsHeldUntilYouTalk() {
        val h = Harness(roster)
        h.director.onFrame(SensorFrame(LocalDateTime.of(2026, 11, 24, 23, 0), 0, head, gaze, emptyMap()))
        h.backend.pending = listOf(BotNotification("maggie", "Task finished: report", "t", taskId = "z"))
        h.director.checkNotifications()
        assertTrue(h.said.isEmpty(), "quiet at night")
        assertEquals(BotState.NOTICING, h.director.state("maggie"))
        assertEquals(1, h.director.heldMessages("maggie").size)

        h.director.summon("maggie")
        assertTrue(h.said.single().second.startsWith("While you were away: Task finished: report"))
        assertTrue(h.director.heldMessages("maggie").isEmpty())
    }

    @Test
    fun typedWordsGoToTheLiveVoiceSoTheBotAnswersInItsOwnVoice() {
        val h = Harness(roster, voiceReady = true)
        h.director.summon("lisa")
        h.director.sendUserText("lisa", "Can you hear me?")
        assertEquals(listOf("lisa" to "Can you hear me?"), h.typed)
    }

    @Test
    fun tappingMicAgainReopensTheMicrophoneOnTheSameSession() {
        val h = Harness(roster)
        h.director.summon("lisa")
        assertEquals(0, h.listens)
        h.director.summon("lisa")
        assertEquals(1, h.listens)
    }

    @Test
    fun typedWordsUseTextChatWhenTheVoiceIsNotReady() {
        val h = Harness(roster, voiceReady = false)
        h.director.summon("lisa")
        h.director.sendUserText("lisa", "Can you hear me?")
        assertEquals(emptyList(), h.typed)
    }

    @Test
    fun everyBotHasALook() {
        for (bot in roster) assertTrue(bot.appearance?.signatureMoves?.isNotEmpty() == true, bot.id)
    }

    @Test
    fun quietFindingsStaySilent() {
        val bot = placed("stan", PerceptionKind.OBJECTS, listOf(TriggerSpec.Gaze(maxDistanceMeters = 2f, dwellMillis = 2000)))
        val h = Harness(listOf(bot))
        h.backend.perception = PerceptionResult(null, Priority.LOW)
        h.director.placeBot("stan", "counter")
        val counter = Vec3(0f, 1.0f, -1.5f)
        val look = (counter - head).let { Vec3(it.x / it.length(), it.y / it.length(), it.z / it.length()) }
        h.director.onFrame(SensorFrame(noon, 0, head, look, mapOf("counter" to counter)))
        h.director.onFrame(SensorFrame(noon, 2100, head, look, mapOf("counter" to counter)))
        assertEquals(listOf("stan" to PerceptionKind.OBJECTS), h.backend.perceived)
        assertTrue(h.said.isEmpty())
    }
}

package com.gbxr.core.office

import com.gbxr.core.model.BotProfile
import com.gbxr.core.place.ChatTurn
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Where the wearer left off: the bot they last faced and a short note. */
@Serializable
data class LeftOff(val botId: String, val note: String = "", val updatedAt: String = "") {
    fun encode(): String = json.encodeToString(serializer(), this)

    companion object {
        private val json = Json { ignoreUnknownKeys = true }
        fun decode(text: String?): LeftOff? =
            text?.takeIf { it.isNotBlank() }?.let { runCatching { json.decodeFromString(serializer(), it) }.getOrNull() }

        const val MAX_NOTE = 140

        /** The last couple of lines, newest last, as a short note ("You: ... / Lisa: ..."). */
        fun noteFrom(history: List<ChatTurn>, botName: String, maxChars: Int = MAX_NOTE): String {
            val first = botName.substringBefore(' ')
            val lines = history.takeLast(2).map { (if (it.fromUser) "You" else first) + ": " + it.text.trim() }
            return ProjectBoardText.clip(lines.joinToString(" / "), maxChars)
        }

        /** The bubble shown on the next launch. */
        fun greeting(leftOff: LeftOff, bot: BotProfile): String =
            "Picking up where you left off" + if (leftOff.note.isBlank()) " with ${bot.name}." else ": ${leftOff.note}"

        /** Newest wins between the local copy and the backend copy. */
        fun newest(local: LeftOff?, remote: LeftOff?): LeftOff? = when {
            local == null -> remote
            remote == null -> local
            remote.updatedAt > local.updatedAt -> remote
            else -> local
        }
    }
}

/** Finds a teammate by id or by (part of) name, case-insensitive. */
fun resolveBot(bots: Collection<BotProfile>, query: String): BotProfile? {
    val q = query.trim().lowercase()
    if (q.isEmpty()) return null
    return bots.firstOrNull { it.id.lowercase() == q }
        ?: bots.firstOrNull { it.name.lowercase() == q }
        ?: bots.firstOrNull { it.name.lowercase().split(' ').any { w -> w == q } }
        ?: bots.firstOrNull { it.name.lowercase().contains(q) }
}

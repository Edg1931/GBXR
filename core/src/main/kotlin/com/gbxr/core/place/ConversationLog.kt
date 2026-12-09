package com.gbxr.core.place

/** One finished line above a bot's head. */
data class ChatTurn(val fromUser: Boolean, val text: String)

/**
 * The last few turns with the wearer, plus the line that is still being spoken.
 * Partial updates append. A final transcript replaces the partial so it is not stored twice.
 */
class ConversationLog(private val maxTurns: Int = 6) {
    private val done = ArrayDeque<ChatTurn>()
    var userPartial: String = ""
        private set
    var botPartial: String = ""
        private set

    fun userWords(text: String, partial: Boolean) = words(text, partial, fromUser = true)
    fun botWords(text: String, partial: Boolean) = words(text, partial, fromUser = false)

    fun history(): List<ChatTurn> = done.toList()

    fun clear() {
        done.clear()
        userPartial = ""
        botPartial = ""
    }

    private fun words(text: String, partial: Boolean, fromUser: Boolean) {
        if (partial) {
            if (fromUser) userPartial += text else botPartial += text
            return
        }
        val partialSoFar = if (fromUser) userPartial else botPartial
        val line = text.ifBlank { partialSoFar }.trim()
        if (fromUser) userPartial = "" else botPartial = ""
        if (line.isEmpty()) return
        done.addLast(ChatTurn(fromUser, line))
        while (done.size > maxTurns) done.removeFirst()
    }
}

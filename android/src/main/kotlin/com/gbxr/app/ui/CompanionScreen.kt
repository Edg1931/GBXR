package com.gbxr.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gbxr.app.data.DebugDraft
import com.gbxr.core.behavior.BotState
import com.gbxr.core.model.BotProfile

/**
 * The 2D version for phones and tablets (or when the glasses are off).
 * Large text and big buttons, one action per bot: talk to it.
 * In XR the same composable is shown as a floating panel.
 */
@Composable
fun CompanionScreen(
    bots: List<BotProfile>,
    crew: CrewState,
    onTalk: (String) -> Unit,
    onDone: (String) -> Unit,
    /** XR only: drop a place bot on the surface you're looking at. */
    onPlace: ((String) -> Unit)? = null,
    onClose: (() -> Unit)? = null,
    notices: List<String> = emptyList(),
    onSignOut: (() -> Unit)? = null,
    debugDraft: DebugDraft? = null,
    onDebugChange: ((DebugDraft) -> Unit)? = null,
    onSaveDebug: (() -> Unit)? = null,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        items(notices) { note ->
            Text(note, fontSize = 18.sp)
        }
        items(bots, key = { it.id }) { bot ->
            val state = crew.states[bot.id] ?: BotState.IDLE
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(20.dp)) {
                    Text(
                        bot.name,
                        fontSize = 28.sp,
                        style = MaterialTheme.typography.headlineMedium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val look = bot.appearance
                    if (look != null) {
                        Text(look.archetype, fontSize = 18.sp, color = accentOf(bot), maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    Text(bot.role, fontSize = 18.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(statusLabel(state), fontSize = 18.sp, modifier = Modifier.padding(top = 4.dp))
                    crew.captions[bot.id]?.let {
                        Text("“$it”", fontSize = 22.sp, modifier = Modifier.padding(top = 12.dp))
                    }
                    Column(Modifier.padding(top = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { onTalk(bot.id) }, modifier = Modifier.fillMaxWidth()) {
                            Text("Talk to ${bot.name}", fontSize = 20.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        val placement = bot.placement
                        if (onPlace != null && placement != null) {
                            OutlinedButton(onClick = { onPlace(bot.id) }, modifier = Modifier.fillMaxWidth()) {
                                Text("Place on ${placement.anchorLabel.lowercase()}", fontSize = 18.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        if (state != BotState.IDLE && state != BotState.SLEEPING) {
                            OutlinedButton(onClick = { onDone(bot.id) }, modifier = Modifier.fillMaxWidth()) { Text("Done", fontSize = 20.sp) }
                        }
                        if (onClose != null) {
                            OutlinedButton(onClick = onClose, modifier = Modifier.fillMaxWidth()) { Text("Close", fontSize = 20.sp) }
                        }
                    }
                }
            }
        }
        if (onSignOut != null) {
            item {
                OutlinedButton(onClick = onSignOut) { Text("Sign out", fontSize = 18.sp) }
            }
        }
        if (debugDraft != null && onDebugChange != null && onSaveDebug != null) {
            item {
                DebugSettingsForm(draft = debugDraft, onChange = onDebugChange, onSave = onSaveDebug)
            }
        }
    }
}

/**
 * The bot's main outfit color. Near-black accents disappear on additive
 * glasses, so those are lifted toward white.
 */
private fun accentOf(bot: BotProfile): Color {
    val parsed = bot.appearance?.palette?.firstOrNull()
        ?.let { runCatching { Color(android.graphics.Color.parseColor(it)) }.getOrNull() }
        ?: return Color.Unspecified
    if (parsed.luminance() >= 0.35f) return parsed
    return Color(
        red = parsed.red + (1f - parsed.red) * 0.55f,
        green = parsed.green + (1f - parsed.green) * 0.55f,
        blue = parsed.blue + (1f - parsed.blue) * 0.55f,
    )
}

private fun statusLabel(s: BotState) = when (s) {
    BotState.SLEEPING -> "Resting"
    BotState.IDLE -> "Ready"
    BotState.NOTICING -> "Has something for you"
    BotState.LISTENING -> "Listening…"
    BotState.THINKING -> "Thinking…"
    BotState.SPEAKING -> "Talking"
    BotState.WORKING -> "Working on a task"
}

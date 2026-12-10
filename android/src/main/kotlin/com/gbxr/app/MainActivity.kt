package com.gbxr.app

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.gbxr.app.audio.AndroidVoiceConnector
import com.gbxr.app.audio.DeviceVoice
import com.gbxr.app.camera.CameraXFrames
import com.gbxr.app.camera.SceneChangeMeter
import com.gbxr.app.camera.attachCameras
import com.gbxr.app.data.AppSettings
import com.gbxr.app.data.DebugDraft
import com.gbxr.app.data.GoTrueClient
import com.gbxr.app.data.SupabaseAuthSession
import com.gbxr.app.ui.AuraTheme
import com.gbxr.app.ui.CompanionScreen
import com.gbxr.app.ui.CrewState
import com.gbxr.app.ui.SignInScreen
import com.gbxr.app.xr.XrStage
import com.gbxr.core.api.GbxrBackend
import com.gbxr.core.care.Medication
import com.gbxr.core.care.MedicationSchedule
import com.gbxr.core.director.BotDirector
import com.gbxr.core.director.CompanionNotifier
import com.gbxr.core.director.TalkSurface
import com.gbxr.core.model.BotProfile
import com.gbxr.core.place.ConversationLog
import com.gbxr.core.place.SensorFrame
import com.gbxr.core.place.Vec3
import com.gbxr.core.runtime.StartupPlan
import com.gbxr.core.runtime.isAcceptableBackendUrl
import com.gbxr.core.runtime.startupPlan
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import java.time.LocalDateTime
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

class MainActivity : ComponentActivity() {

    private val http = OkHttpClient.Builder().readTimeout(60, TimeUnit.SECONDS).build()
    private val settings by lazy { AppSettings(this) }
    private val goTrue by lazy { GoTrueClient(http) }
    private val auth by lazy { SupabaseAuthSession(settings, goTrue) }
    private val backend by lazy { GbxrBackend({ settings.backendUrl() }, http, auth::token) }
    private val crew = CrewState()
    @Volatile private var meds: List<Medication> = emptyList()

    private lateinit var bots: List<BotProfile>
    private lateinit var director: BotDirector
    private var stageRef: XrStage? = null
    private val sessionStarted = AtomicBoolean(false)

    private var signedIn by mutableStateOf(false)
    private var busy by mutableStateOf(false)
    private var authMessage by mutableStateOf<String?>(null)
    private var email by mutableStateOf("")
    private var password by mutableStateOf("")
    private var draft by mutableStateOf(DebugDraft("", "", "", "", "700", "800"))
    private var plan by mutableStateOf(startupPlan(emptySet()))
    private var spatial by mutableStateOf(false)
    private var crewOnDesk by mutableStateOf(false)
    private var seating by mutableStateOf(false)
    private var selectedBotId by mutableStateOf<String?>(null)
    private var missingAvatarIds by mutableStateOf<Set<String>>(emptySet())
    private val conversations = mutableMapOf<String, ConversationLog>()
    private val thinking = mutableSetOf<String>()
    /** Latest voice problem per bot, shown small in the cloud instead of as the bot's words. */
    private val voiceStatus = mutableMapOf<String, String>()
    private val deviceVoice by lazy { DeviceVoice(this) }
    private val talk = object : TalkSurface {
        override fun onUserWords(botId: String, text: String, partial: Boolean) {
            runOnUiThread {
                conversation(botId).userWords(text, partial)
                if (!partial) thinking += botId
                refreshBubble(botId)
            }
        }
        override fun onBotWords(botId: String, text: String, partial: Boolean) {
            runOnUiThread {
                voiceStatus -= botId
                conversation(botId).botWords(text, partial)
                if (!partial) {
                    thinking -= botId
                    handoffIfNamed(botId, text)
                }
                refreshBubble(botId)
            }
        }
        override fun onVoiceError(botId: String, message: String) {
            android.util.Log.e("GBXR", "Voice failed for $botId: $message")
            runOnUiThread {
                voiceStatus[botId] = "Voice: " + message.take(140)
                thinking -= botId
                refreshBubble(botId)
            }
        }
        override fun onSpeakLocally(botId: String, text: String) {
            val bot = bots.firstOrNull { it.id == botId } ?: return
            android.util.Log.w("GBXR", "No realtime audio for $botId; using on-device TTS")
            deviceVoice.speak(bot.name, bot.voice, bot.voicePitch, bot.voiceRate, text)
        }
    }

    private var voiceConnector: AndroidVoiceConnector? = null

    private val micPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        voiceConnector?.microphone = granted
        plan = plan.copy(microphone = granted)
        val id = selectedBotId ?: return@registerForActivityResult
        if (granted) {
            voiceStatus -= id
            if (::director.isInitialized) director.summon(id) // reopen the mic now that it is allowed
        } else {
            voiceStatus[id] = "Voice: microphone permission is off. Turn it on in Settings > Apps > GBXR > Permissions."
        }
        refreshBubble(id)
    }

    private fun askForMic() {
        runCatching { micPermission.launch(Manifest.permission.RECORD_AUDIO) }
            .onFailure { android.util.Log.e("GBXR", "Could not ask for the microphone: ${it.javaClass.simpleName}") }
    }

    private val permissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { grants ->
        lifecycleScope.launch {
            try {
                runSession(planFromGrants(grants))
            } catch (t: Throwable) {
                sessionStarted.set(false)
                busy = false
                signedIn = false
                authMessage = "Could not start: ${t.javaClass.simpleName}"
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        draft = settings.debugDraft()
        bots = assets.list("bots").orEmpty().filter { it.endsWith(".json") }
            .map { BotProfile.parse(assets.open("bots/$it").bufferedReader().readText()) }
            .sortedBy { it.placement == null } // place bots first
        setContent {
            val officeComplete = signedIn && spatial && stageRef != null && crewOnDesk && !seating && missingAvatarIds.isEmpty()
            if (officeComplete) {
                // Full space, every figure seated: the activity window stays hidden.
                Box(Modifier.fillMaxSize()) {}
            } else AuraTheme {
                if (!signedIn) {
                    SignInScreen(
                        showDebug = BuildConfig.DEBUG,
                        draft = draft,
                        onDraft = { draft = it },
                        busy = busy,
                        message = authMessage,
                        onSignIn = { address, secret -> authenticate(address, secret, signUp = false) },
                        onSignUp = { address, secret -> authenticate(address, secret, signUp = true) },
                        onDevUser = { continueAsDevUser() },
                        onSaveDebug = { saveDebug() },
                        email = email,
                        password = password,
                        onEmail = { email = it },
                        onPassword = { password = it },
                    )
                } else {
                    val shown = if (spatial && (crewOnDesk || seating)) {
                        if (seating) emptyList() else bots.filter { it.id in missingAvatarIds }
                    } else {
                        bots
                    }
                    val screen = @androidx.compose.runtime.Composable {
                        CompanionScreen(
                            bots = shown,
                            crew = crew,
                            onTalk = { id -> if (::director.isInitialized) director.summon(id) },
                            onDone = { id ->
                                if (::director.isInitialized) director.dismiss(id)
                                if (selectedBotId == id) selectedBotId = null
                            },
                            onClose = null,
                            onPlace = if (spatial && crewOnDesk) {
                                null
                            } else {
                                stageRef?.let { stage ->
                                    { botId: String ->
                                        lifecycleScope.launch {
                                            if (::director.isInitialized) {
                                                stage.placeInFront(bots.first { it.id == botId })?.let { director.placeBot(botId, it) }
                                            }
                                        }
                                        Unit
                                    }
                                }
                            },
                            notices = notices(plan, spatial),
                            onSignOut = { signOut() },
                            debugDraft = if (BuildConfig.DEBUG && !(spatial && crewOnDesk)) draft else null,
                            onDebugChange = if (BuildConfig.DEBUG) ({ draft = it }) else null,
                            onSaveDebug = if (BuildConfig.DEBUG) ({ saveDebug() }) else null,
                        )
                    }
                    screen()
                }
            }
        }
        if (settings.hasUsableSession()) begin()
    }

    private fun openBot(id: String) {
        if (selectedBotId == id) {
            closeBot(id)
            return
        }
        selectedBotId?.let { closeBot(it) }
        selectedBotId = id
        stageRef?.attend(id)
        if (::director.isInitialized) director.summon(id)
        refreshBubble(id)
    }

    private fun closeBot(id: String) {
        if (selectedBotId == id) selectedBotId = null
        thinking -= id
        stageRef?.release(id)
        if (::director.isInitialized) director.dismiss(id)
    }

    private fun conversation(id: String) = conversations.getOrPut(id) { ConversationLog() }

    private fun refreshBubble(id: String) {
        val bot = bots.firstOrNull { it.id == id } ?: return
        val log = conversation(id)
        // The cloud is small: the last few lines, each kept short.
        val history = log.history().takeLast(4).joinToString("\n") { turn ->
            val words = if (turn.text.length > 160) turn.text.take(157) + "…" else turn.text
            (if (turn.fromUser) "You" else bot.name.substringBefore(' ')) + ": " + words
        }
        stageRef?.showConversation(id, bot.name, id in thinking, history, log.userPartial, log.botPartial, voiceStatus[id].orEmpty())
    }

    private fun handoffIfNamed(speakerId: String, text: String) {
        val other = bots.firstOrNull { it.id != speakerId && text.contains(it.name, ignoreCase = true) } ?: return
        stageRef?.handoff(speakerId, other.id)
    }

    private fun saveDebug() {
        authMessage = settings.saveDebug(draft) ?: "Saved."
        draft = settings.debugDraft()
    }

    private fun continueAsDevUser() {
        val error = settings.saveDebug(draft)
        if (error != null) {
            authMessage = error
            return
        }
        draft = settings.debugDraft()
        if (settings.devUserId().isEmpty()) {
            authMessage = "Enter a dev user id, or sign in with email."
            return
        }
        begin()
    }

    private fun authenticate(address: String, secret: String, signUp: Boolean) {
        if (address.isBlank() || secret.isBlank()) {
            authMessage = "Enter an email and a password."
            return
        }
        if (BuildConfig.DEBUG) {
            val saved = settings.saveDebug(draft)
            if (saved != null) {
                authMessage = saved
                return
            }
            draft = settings.debugDraft()
            if (settings.devUserId().isNotEmpty()) {
                authMessage = "A dev user id is set, so Supabase is skipped. Clear it to sign in with email."
                return
            }
        }
        val url = settings.supabaseUrl()
        val key = settings.supabaseAnonKey()
        if (!isAcceptableBackendUrl(url) || key.isBlank()) {
            authMessage = if (BuildConfig.DEBUG) {
                "Add the Supabase project URL and anon key in debug settings."
            } else {
                "This build has no Supabase project configured."
            }
            return
        }
        busy = true
        authMessage = if (signUp) "Creating the account…" else "Signing in…"
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    if (signUp) goTrue.signUp(url, key, address, secret) else goTrue.signIn(url, key, address, secret)
                }
            }
            busy = false
            result.onSuccess { session ->
                settings.saveSession(session)
                password = ""
                authMessage = null
                begin()
            }.onFailure { error ->
                authMessage = error.message ?: "Sign-in failed"
            }
        }
    }

    private fun begin() {
        if (!sessionStarted.compareAndSet(false, true)) return
        val already = RUNTIME_PERMISSIONS.associateWith { permission ->
            ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED
        }
        val launch = {
            lifecycleScope.launch {
                try {
                    runSession(planFromGrants(already))
                } catch (t: Throwable) {
                    sessionStarted.set(false)
                    busy = false
                    signedIn = false
                    authMessage = "Could not start: ${t.javaClass.simpleName}"
                }
            }
        }
        if (already.values.all { it }) {
            launch()
        } else {
            try {
                permissions.launch(RUNTIME_PERMISSIONS)
            } catch (t: Throwable) {
                sessionStarted.set(false)
                authMessage = "Could not ask for permissions: ${t.javaClass.simpleName}"
            }
        }
    }

    private suspend fun runSession(granted: StartupPlan) {
        plan = granted
        val voice = AndroidVoiceConnector(this, http, granted.microphone) { botId, level ->
            crew.mouth[botId] = level
            stageRef?.setMouth(botId, level)
        }
        voiceConnector = voice
        voice.onMicStatus = { botId, line ->
            runOnUiThread {
                if (line == null) voiceStatus -= botId else voiceStatus[botId] = line
                refreshBubble(botId)
            }
        }
        voice.onMicLevel = { botId, level -> runOnUiThread { stageRef?.setMicLevel(botId, level) } }
        voice.requestMicPermission = { runOnUiThread { askForMic() } }
        voice.spatialize = { botId, track -> stageRef?.spatialize(botId, track) }
        val frames = CameraXFrames()
        val meter = SceneChangeMeter()
        director = BotDirector(
            bots = bots,
            backend = backend,
            camera = frames,
            stage = crew,
            voice = voice,
            companion = phoneNotifier(granted.notifications),
            io = Executors.newCachedThreadPool(),
            talk = talk,
            medsReminder = { now ->
                val schedule = MedicationSchedule(meds)
                schedule.reminderLine(schedule.dueNow(now, emptyList()))
            },
        )

        // Scene understanding is requested before the session. A denial, or any
        // failure inside XrStage, stays on the 2D screen instead of crashing.
        val stage = if (granted.attemptSpatial) {
            val xr = XrStage(this)
            if (xr.start()) xr else null
        } else {
            null
        }
        stageRef = stage
        spatial = stage != null
        seating = stage != null
        stage?.let { xr ->
            xr.onAvatarSelected = { id -> openBot(id) }
            xr.onTalk = { id -> if (::director.isInitialized) director.summon(id) }
            xr.onDone = { id ->
                if (::director.isInitialized) director.dismiss(id)
                thinking -= id
            }
            xr.onClose = { id -> closeBot(id) }
            xr.onTyped = { id, text ->
                thinking += id
                val earlier = conversations[id]?.history()?.map { it.fromUser to it.text }.orEmpty()
                if (::director.isInitialized) director.sendUserText(id, text, earlier)
            }
            xr.onSignOut = { signOut() }
        }
        if (granted.camera) attachCameras(this, this, frames, if (stage != null) meter else null)
        crew.onStateChanged = { id, state -> stage?.play(id, state) }

        // Phone/tablet mode has no room anchors, but scheduled bots (pills,
        // exercise, check-ins) still need to run.
        if (stage == null) {
            bots.filter { b -> b.placement?.triggers?.any { it is com.gbxr.core.model.TriggerSpec.Schedule } == true }
                .forEach { director.placeBot(it.id, "companion:${it.id}") }
        }

        lifecycleScope.launch {
            meds = withContext(Dispatchers.IO) { runCatching { backend.medications() }.getOrDefault(emptyList()) }
            stage?.restore(bots.associateBy { it.id })?.forEach { (botId, anchorId) -> director.placeBot(botId, anchorId) }
            val seated = stage?.seatCrew(bots)
            crewOnDesk = seated?.placed == true
            missingAvatarIds = seated?.failedIds.orEmpty()
            seating = false
            if (stage != null && (seated?.placed != true || seated.failedIds.isNotEmpty())) {
                android.util.Log.e("GBXR", "Avatar seating incomplete; showing the crew list for ${seated?.failedIds?.joinToString().orEmpty().ifEmpty { "every bot" }}")
                stage.showActivityWindow()
            }
        }

        // ~10 Hz sensor loop while the app is in front of the wearer.
        if (stage != null) lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                while (isActive) {
                    stage.tickDesk()
                    director.onFrame(
                        SensorFrame(
                            now = LocalDateTime.now(),
                            elapsedMillis = SystemClock.elapsedRealtime(),
                            headPosition = stage.headPosition(),
                            gazeDirection = stage.gazeDirection(),
                            anchors = stage.anchorPositions(),
                            sceneChange = if (meter.bound) meter.level else 0f,
                            worn = stage.isWorn(),
                        ),
                    )
                    delay(100)
                }
            }
        }

        // Schedules (pills at 8am) keep running when the headset loop isn't.
        // Open on a tablet = present (the bot talks); closed = phone notification.
        // TODO: move to AlarmManager/WorkManager so reminders survive the app being killed.
        lifecycleScope.launch {
            while (isActive) {
                val resumed = lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
                if (stage == null || !resumed) {
                    director.onFrame(
                        SensorFrame(
                            LocalDateTime.now(), SystemClock.elapsedRealtime(), Vec3(0f, 0f, 0f), Vec3(0f, 0f, -1f),
                            emptyMap(), worn = stage == null && resumed,
                        ),
                    )
                }
                delay(30_000)
            }
        }

        lifecycleScope.launch {
            while (isActive) {
                director.checkNotifications()
                delay(30_000)
            }
        }

        signedIn = true
        authMessage = null
    }

    private fun notices(granted: StartupPlan, spatialOn: Boolean): List<String> = buildList {
        if (!granted.microphone) add("Microphone is off. The bots can still speak. They cannot hear you.")
        if (!granted.camera) add("Camera is off. The bots will not look at the room.")
        if (!granted.notifications) add("Notifications are off. Reminders stay in the app while it is open.")
        if (!spatialOn) add("Room tracking is off. This is the flat screen.")
    }

    private fun signOut() {
        settings.clearSession()
        settings.clearDevUser()
        finish()
        startActivity(intent)
    }

    private fun phoneNotifier(enabled: Boolean): CompanionNotifier {
        if (!enabled) return CompanionNotifier { _, _ -> }
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("bots", "Bot reminders", NotificationManager.IMPORTANCE_HIGH))
        return CompanionNotifier { bot, text ->
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                return@CompanionNotifier
            }
            nm.notify(
                bot.id.hashCode(),
                NotificationCompat.Builder(this, "bots")
                    .setSmallIcon(android.R.drawable.ic_dialog_info)
                    .setContentTitle(bot.name)
                    .setContentText(text)
                    .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                    .setAutoCancel(true)
                    .build(),
            )
        }
    }
}

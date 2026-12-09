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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.gbxr.app.audio.AndroidVoiceConnector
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
import com.gbxr.app.xr.XrPanel
import com.gbxr.app.xr.XrStage
import com.gbxr.core.api.GbxrBackend
import com.gbxr.core.care.Medication
import com.gbxr.core.care.MedicationSchedule
import com.gbxr.core.director.BotDirector
import com.gbxr.core.director.CompanionNotifier
import com.gbxr.core.model.BotProfile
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
            AuraTheme {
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
                    val waitingForFigures = spatial && (crewOnDesk || seating)
                    val shown = if (waitingForFigures) {
                        bots.filter { it.id == selectedBotId || it.id in missingAvatarIds }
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
                            onClose = if (waitingForFigures && selectedBotId != null) {
                                { selectedBotId = null }
                            } else {
                                null
                            },
                            onPlace = if (waitingForFigures) {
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
                            notices = if (shown.size <= 1 && waitingForFigures) emptyList() else notices(plan, spatial),
                            onSignOut = { signOut() },
                            debugDraft = if (BuildConfig.DEBUG && !waitingForFigures) draft else null,
                            onDebugChange = if (BuildConfig.DEBUG) ({ draft = it }) else null,
                            onSaveDebug = if (BuildConfig.DEBUG) ({ saveDebug() }) else null,
                        )
                    }
                    if (spatial && stageRef != null) {
                        val signOutOnly = crewOnDesk && !seating && shown.isEmpty()
                        if (shown.isNotEmpty() || signOutOnly) {
                            val compact = waitingForFigures
                            XrPanel(
                                screen,
                                width = if (signOutOnly) 280.dp else if (compact) 520.dp else settings.panelWidthDp().dp,
                                height = if (signOutOnly) 160.dp else if (compact) 520.dp else settings.panelHeightDp().dp,
                            )
                        }
                    } else {
                        screen()
                    }
                }
            }
        }
        if (settings.hasUsableSession()) begin()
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
        val voice = AndroidVoiceConnector(http, granted.microphone) { botId, level ->
            crew.mouth[botId] = level
            stageRef?.setMouth(botId, level)
        }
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
        stage?.onAvatarSelected = { id ->
            selectedBotId = if (selectedBotId == id) null else id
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
            if (stage != null && seated?.placed != true) {
                android.util.Log.e("GBXR", "Avatar seating failed; showing the flat crew list")
            }
        }

        // ~10 Hz sensor loop while the app is in front of the wearer.
        if (stage != null) lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                while (isActive) {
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

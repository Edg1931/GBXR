package com.gbxr.app.xr

import android.content.Context
import android.graphics.Color
import android.util.Log
import android.util.TypedValue
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.lifecycle.Lifecycle
import androidx.xr.arcore.Anchor
import androidx.xr.arcore.AnchorCreateSuccess
import androidx.xr.arcore.ArDevice
import androidx.xr.arcore.Plane
import androidx.xr.arcore.PlaneLabel
import androidx.xr.arcore.PlaneType
import androidx.xr.arcore.TrackingState
import androidx.xr.arcore.hitTest
import androidx.xr.runtime.AnchorPersistenceMode
import androidx.xr.runtime.Config
import androidx.xr.runtime.DeviceTrackingMode
import androidx.xr.runtime.PlaneTrackingMode
import androidx.xr.runtime.Session
import androidx.xr.runtime.SessionConfigureSuccess
import androidx.xr.runtime.SessionCreateSuccess
import androidx.xr.runtime.XrDevice
import androidx.xr.runtime.math.Pose
import androidx.xr.runtime.math.Quaternion
import androidx.xr.runtime.math.Ray
import androidx.xr.runtime.math.Vector3
import androidx.xr.scenecore.scene
import androidx.xr.scenecore.AnchorSpace
import androidx.xr.scenecore.Entity
import androidx.xr.scenecore.ExperimentalGltfAnimationApi
import androidx.xr.scenecore.GltfAnimation
import androidx.xr.scenecore.GltfAnimationStartOptions
import androidx.xr.scenecore.GltfModel
import androidx.xr.scenecore.GltfModelEntity
import androidx.xr.scenecore.InputEvent
import androidx.xr.scenecore.InteractableComponent
import com.gbxr.core.model.BotProfile
import androidx.xr.runtime.math.FloatSize2d
import androidx.xr.scenecore.PanelEntity
import androidx.xr.scenecore.PointSourceParams
import androidx.xr.scenecore.SpatialAudioTrack
import com.gbxr.core.behavior.BotState
import com.gbxr.core.place.CrewLayout
import com.gbxr.core.place.DeskActivity
import com.gbxr.core.place.DeskCandidate
import com.gbxr.core.place.DeskLife
import com.gbxr.core.place.OfficeFixtures
import com.gbxr.core.place.OfficeLayout
import com.gbxr.core.place.Vec3
import com.gbxr.core.office.HandoffRitual
import com.gbxr.core.office.ProjectBoard
import android.media.AudioTrack
import kotlinx.coroutines.delay
import java.nio.file.Paths
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The only file that uses Jetpack XR (runtime, SceneCore, ARCore for Jetpack
 * XR 1.0). The rest of the app only talks to this class.
 *
 * Responsibilities:
 *  - start an XR session (or report "not XR" so the app runs in 2D mode)
 *  - seat the whole crew as 3D figures on a desk in front of the wearer
 *  - place a bot on a surface you're looking at, persist the anchor, restore it
 *  - load each bot's glTF avatar and play the animation for its state
 *  - report head position/direction and anchor positions for the place-bot engine
 */
/** [placed] is true when at least one figure is on the desk. [failedIds] still need a card. */
data class CrewSeatResult(val placed: Boolean, val failedIds: Set<String>)

@OptIn(ExperimentalGltfAnimationApi::class)
class XrStage(private val activity: ComponentActivity) {
    private lateinit var session: Session
    private val anchors = mutableMapOf<String, Anchor>() // anchorId -> anchor
    private val avatars = mutableMapOf<String, GltfModelEntity>() // botId -> avatar
    private val playing = mutableMapOf<String, GltfAnimation>() // botId -> current animation
    private val prefs = activity.getSharedPreferences("gbxr_anchors", Context.MODE_PRIVATE)

    /** Pinch or tap on a figure. The activity opens that bot's chat panel. */
    var onAvatarSelected: (String) -> Unit = {}
    var onTalk: (String) -> Unit = {}
    var onDone: (String) -> Unit = {}
    var onClose: (String) -> Unit = {}
    var onTyped: (String, String) -> Unit = { _, _ -> }
    var onSignOut: () -> Unit = {}
    /** Whiteboard tapped, or the Projects chip. */
    var onProjects: () -> Unit = {}
    /** "Forget spot" chip: clear the remembered desk and note. */
    var onForgetSpot: () -> Unit = {}
    /** Debug "Demo handoff" chip (simulated ritual only). */
    var onDemoHandoff: () -> Unit = {}

    private var boardFace: TextView? = null
    private var projectsCard: OfficeViews.ProjectsPanel? = null
    private var projectsPanel: PanelEntity? = null
    private val lastSnaps = mutableMapOf<String, com.gbxr.core.place.DeskSnapshot>()
    private var ritual: HandoffRitual? = null
    private var ritualStart = 0L
    private var ritualFocused = false
    private var ritualSay: Pair<PanelEntity, TextView>? = null
    private var ritualCard: Pair<PanelEntity, TextView>? = null
    private var ritualThought: Pair<PanelEntity, TextView>? = null

    private var deskLife: DeskLife? = null
    private var deskSpace: Entity? = null
    private val roster = mutableMapOf<String, BotProfile>()
    private var selectedId: String? = null
    private var talkCard: OverheadCard? = null
    private var talkPanel: PanelEntity? = null
    private val walking = mutableSetOf<String>()
    private val working = mutableSetOf<String>()
    private var lastDeskTick = 0L
    private val nameTags = mutableMapOf<String, PanelEntity>()

    /**
     * False on phones, or when configure fails: the caller shows the 2D screen.
     * Uses the lifecycle-owner [Session.create] and [DeviceTrackingMode.SPATIAL].
     */
    suspend fun start(): Boolean = try {
        val created = withContext(Dispatchers.IO) {
            Session.create(context = activity, lifecycleOwner = activity)
        }
        val opened = (created as? SessionCreateSuccess)?.session ?: return false
        session = opened
        val config = Config.Builder(opened.config)
            .setPlaneTracking(PlaneTrackingMode.HORIZONTAL_AND_VERTICAL) // desks and fridge doors
            .setDeviceTracking(DeviceTrackingMode.SPATIAL) // 6DoF head pose for gaze triggers
            .setAnchorPersistence(AnchorPersistenceMode.LOCAL) // bots stay where you put them
            .build()
        when (val configured = opened.configure(config)) {
            is SessionConfigureSuccess -> {
                hideActivityWindow()
                true
            }
            else -> {
                Log.w(TAG, "XR configure declined (${configured.javaClass.simpleName}); using the 2D screen")
                false
            }
        }
    } catch (t: Throwable) {
        Log.w(TAG, "XR unavailable, using the 2D screen: ${t.javaClass.simpleName}: ${t.message}")
        false
    }

    /**
     * Whether the glasses are on someone's face.
     *
     * Device availability uses STARTED for worn and CREATED for not worn.
     * RESUMED is not a glasses signal (the activity itself reports that), so
     * then we use AR tracking: TRACKING means on, anything else means off.
     * If neither signal can be read, assume worn so a missing API does not
     * silence the bots. Not yet checked on Aura hardware.
     */
    fun isWorn(): Boolean {
        val deviceState = runCatching {
            XrDevice.getCurrentDevice(activity).getLifecycle().currentState
        }.getOrNull()
        when (deviceState) {
            Lifecycle.State.STARTED -> return true
            Lifecycle.State.CREATED,
            Lifecycle.State.INITIALIZED,
            Lifecycle.State.DESTROYED,
            -> return false
            Lifecycle.State.RESUMED, null -> Unit
        }
        val tracking = runCatching { ArDevice.getInstance(session).state.value.trackingState }.getOrNull()
            ?: return true
        return tracking == TrackingState.TRACKING
    }

    /** Re-attach bots to the anchors saved last time. Returns botId -> anchorId. */
    suspend fun restore(bots: Map<String, BotProfile>): Map<String, String> {
        val placed = mutableMapOf<String, String>()
        for ((anchorId, botId) in prefs.all) {
            val bot = bots[botId as? String] ?: continue
            val loaded = Anchor.load(session, UUID.fromString(anchorId))
            val anchor = (loaded as? AnchorCreateSuccess)?.anchor ?: continue
            anchors[anchorId] = anchor
            attachAvatar(bot, anchor)
            placed[bot.id] = anchorId
        }
        return placed
    }

    /**
     * Stand every bot that is not already on an anchor, in two rows on a
     * horizontal plane in front of the wearer. A virtual desk is used when no
     * plane is tracking. [CrewSeatResult.placed] is false when the anchor or
     * every model fails. [CrewSeatResult.failedIds] are bots with no figure,
     * so the activity can still open them from a card.
     */
    suspend fun seatCrew(bots: List<BotProfile>): CrewSeatResult {
        val pending = bots.filter { it.id !in avatars }.sortedBy { it.name }
        if (pending.isEmpty()) return CrewSeatResult(avatars.isNotEmpty(), emptySet())
        val head = runCatching { ArDevice.getInstance(session).state.value.devicePose }.getOrElse {
            Log.e(TAG, "Plane detection failed: no head pose (${it.javaClass.simpleName}: ${it.message})")
            return CrewSeatResult(false, pending.map { it.id }.toSet())
        }
        val forward = forwardOf(head)
        val (pose, source) = deskPose(head, forward)
        val anchor = (Anchor.create(session, pose) as? AnchorCreateSuccess)?.anchor
        if (anchor == null) {
            Log.e(TAG, "Avatar seating failed: could not create a desk anchor ($source)")
            return CrewSeatResult(false, pending.map { it.id }.toSet())
        }
        val space = AnchorSpace.create(session, anchor)
        deskSpace = space
        val office = OfficeLayout.plan(pending.size)
        val failed = mutableSetOf<String>()
        val seeds = mutableListOf<DeskLife.Seed>()
        pending.forEachIndexed { index, bot ->
            val seat = office.desks[index]
            val local = Pose(Vector3(seat.x * S, 0f, seat.z * S), Quaternion.Identity)
            if (attachAvatar(bot, space, local)) {
                roster[bot.id] = bot
                seeds += DeskLife.Seed(bot.id, bot.name, bot.role, seat.x, seat.z)
                nameTag(bot, space, seat.x, seat.z)
            } else {
                failed += bot.id
            }
        }
        if (seeds.isNotEmpty()) {
            deskLife = DeskLife(
                seeds,
                office.bounds,
                OfficeFixtures(office.water.x, office.water.z, office.coffee.x, office.coffee.z, office.meeting.x, office.meeting.z),
            )
            lastDeskTick = android.os.SystemClock.uptimeMillis()
            placeOffice(space, office)
        }
        signOutChip(space, office.bounds.halfDepth)
        officeChips(space, office.bounds.halfDepth)
        val loaded = pending.size - failed.size
        Log.i(TAG, "Seated $loaded of ${pending.size} avatars on $source")
        if (failed.isNotEmpty()) {
            Log.w(TAG, "Avatar load left these bots on the card list: ${failed.joinToString()}")
        }
        return CrewSeatResult(loaded > 0, failed)
    }

    /** Put a bot on the surface the wearer is looking at. Returns the new anchor id. */
    suspend fun placeInFront(bot: BotProfile): String? {
        val head = ArDevice.getInstance(session).state.value.devicePose
        val forward = forwardOf(head)
        val hit = hitTest(session, Ray(head.translation, forward)).firstOrNull()
        val pose = hit?.hitPose ?: Pose(head.translation + forward * 0.6f, head.rotation)
        val anchor = (Anchor.create(session, pose) as? AnchorCreateSuccess)?.anchor ?: return null
        val uuid = anchor.persist()
        val anchorId = uuid.toString()
        anchors[anchorId] = anchor
        prefs.edit().putString(anchorId, bot.id).apply()
        attachAvatar(bot, anchor)
        return anchorId
    }

    fun remove(anchorId: String) {
        anchors.remove(anchorId)?.let { a ->
            runCatching { Anchor.unpersist(session, UUID.fromString(anchorId)) }
            a.detach()
        }
        prefs.edit().remove(anchorId).apply()
    }

    /** Advance wandering. Call about ten times a second from the sensor loop. */
    fun tickDesk(nowMillis: Long = android.os.SystemClock.uptimeMillis()) {
        val life = deskLife ?: return
        val dt = ((nowMillis - lastDeskTick).coerceIn(16L, 200L)) / 1000f
        lastDeskTick = nowMillis
        val snaps = runCatching { life.tick(nowMillis, dt) }.getOrElse {
            Log.e(TAG, "Desk life failed: ${it.javaClass.simpleName}: ${it.message}")
            return
        }
        for (snap in snaps) {
            val entity = avatars[snap.id] ?: continue
            val yaw = Math.toDegrees(snap.yawRadians.toDouble()).toFloat()
            runCatching {
                entity.setPose(Pose(Vector3(snap.x * S, snap.bobMeters * S, snap.z * S), Quaternion.fromEulerAngles(0f, yaw, 0f)))
            }.onFailure { Log.e(TAG, "Avatar move failed for ${snap.id}: ${it.message}") }
            if (snap.id != selectedId) {
                if (snap.walking) setWalking(snap.id, true)
                else if (snap.activity == DeskActivity.WORK) setWorking(snap.id)
                else setWalking(snap.id, false)
            }
            nameTags[snap.id]?.setPose(Pose(Vector3(snap.x * S, tagY(snap.bobMeters), snap.z * S), Quaternion.Identity))
            lastSnaps[snap.id] = snap
        }
        positionTalkPanel(snaps.firstOrNull { it.id == selectedId })
        runCatching { tickRitual(nowMillis) }.onFailure { Log.e(TAG, "Handoff ritual failed: ${it.javaClass.simpleName}: ${it.message}") }
    }

    /** Is the office seated (so the board, chips and ritual can show)? */
    val officeReady: Boolean get() = deskSpace != null && deskLife != null

    fun hasAvatar(botId: String): Boolean = botId in avatars

    // ---- Project board -------------------------------------------------------------------

    fun showBoardSummary(board: ProjectBoard) {
        runCatching { boardFace?.text = OfficeViews.boardText(board) }
    }

    /** Open the readable projects panel; [board] null shows "Loading...". */
    fun showProjects(board: ProjectBoard?, message: String = "") {
        val parent = deskSpace ?: return
        runCatching {
            if (projectsPanel == null) {
                val card = OfficeViews.ProjectsPanel(activity) { hideProjects() }
                projectsCard = card
                // In front of the whiteboard, a little nearer the wearer, sized for a small field of view.
                projectsPanel = PanelEntity.create(
                    session, card.view, FloatSize2d(PROJECTS_W, PROJECTS_H), "gbxr-projects",
                    Pose(Vector3(0f, PROJECTS_H / 2f + 0.03f, 0.05f), Quaternion.Identity), parent,
                )
            }
            projectsCard?.show(board, message)
            projectsPanel?.setEnabled(true)
        }.onFailure { Log.e(TAG, "Projects panel failed: ${it.javaClass.simpleName}: ${it.message}") }
    }

    fun hideProjects() {
        runCatching { projectsPanel?.setEnabled(false) }
    }

    private fun whiteboardFace(parent: Entity, x: Float, z: Float) {
        val face = OfficeViews.boardFace(activity) { onProjects() }
        boardFace = face
        runCatching {
            // Covers the board's white surface (design: 0.162 x 0.087 at y 0.0975, front at +0.004).
            PanelEntity.create(
                session, face, FloatSize2d(0.158f * S, 0.083f * S), "gbxr-board",
                Pose(Vector3(x * S, 0.0975f * S, (z + 0.0045f) * S), Quaternion.Identity), parent,
            )
        }.onFailure { Log.e(TAG, "Whiteboard face failed: ${it.javaClass.simpleName}: ${it.message}") }
    }

    // ---- Handoff ritual (VISUAL DEMO ONLY: simulated progress, no real bot is messaged) ----

    fun startHandoff(r: HandoffRitual) {
        if (deskSpace == null || r.toBotId !in avatars) return
        clearRitual()
        ritual = r
        ritualStart = android.os.SystemClock.uptimeMillis()
        ritualFocused = false
    }

    private fun tickRitual(now: Long) {
        val r = ritual ?: return
        val parent = deskSpace ?: return
        val frame = r.frame(now - ritualStart)
        val from = lastSnaps[r.fromBotId]
        val to = lastSnaps[r.toBotId] ?: return
        val fromX = from?.x ?: 0f
        val fromZ = from?.z ?: (OfficeLayout.plan(1).bounds.halfDepth)
        val headY = (OfficeLayout.HEAD_TOP + 0.03f) * S

        // Jack's speech line.
        val sayOn = frame.phase == HandoffRitual.Phase.ANNOUNCE || frame.phase == HandoffRitual.Phase.CARD_FLIGHT
        if (sayOn) {
            val say = ritualSay ?: piece(parent, "gbxr-handoff-say", 0.12f, 0.024f, "#E62563EB").also { ritualSay = it }
            say.second.text = r.announcement
            say.first.setPose(Pose(Vector3(fromX * S, bubbleY(0f), fromZ * S), Quaternion.Identity))
            say.first.setEnabled(true)
        } else ritualSay?.first?.setEnabled(false)

        // The task card flies from Jack to the teammate.
        if (frame.phase == HandoffRitual.Phase.CARD_FLIGHT) {
            val card = ritualCard ?: piece(parent, "gbxr-handoff-card", 0.07f, 0.03f, "#F2FBBF24").also { ritualCard = it }
            card.second.setTextColor(Color.parseColor("#1F2937"))
            card.second.text = "\uD83D\uDCCB " + com.gbxr.core.office.ProjectBoardText.clip(r.task, 28)
            val p = HandoffRitual.arc(floatArrayOf(fromX * S, headY, fromZ * S), floatArrayOf(to.x * S, headY, to.z * S), frame.t, 0.06f)
            card.first.setPose(Pose(Vector3(p[0], p[1], p[2]), Quaternion.Identity))
            card.first.setEnabled(true)
        } else ritualCard?.first?.setEnabled(false)

        // The teammate heads to its desk and gets to work.
        if (frame.phase >= HandoffRitual.Phase.WALK && !ritualFocused) {
            ritualFocused = true
            deskLife?.focus(r.toBotId, now, r.walkMs + r.workMs + r.doneMs)
        }
        val thinking = frame.phase == HandoffRitual.Phase.WALK || frame.phase == HandoffRitual.Phase.WORKING || frame.phase == HandoffRitual.Phase.DONE
        if (thinking && r.toBotId != selectedId) {
            val t = ritualThought ?: piece(parent, "gbxr-handoff-thought", 0.13f, 0.05f, "#E6FFFFFF").also { ritualThought = it }
            t.second.setTextColor(Color.parseColor("#111827"))
            val bar = if (frame.phase == HandoffRitual.Phase.WORKING) "\n" + OfficeViews.progressBar(frame.progress) else ""
            t.second.text = r.thought(frame) + bar + "\n(demo)"
            t.first.setPose(Pose(Vector3(to.x * S, bubbleY(to.bobMeters) - BUBBLE_H / 2f + 0.03f, to.z * S), Quaternion.Identity))
            t.first.setEnabled(true)
        } else ritualThought?.first?.setEnabled(false)

        if (frame.phase == HandoffRitual.Phase.FINISHED) clearRitual()
    }

    private fun clearRitual() {
        ritual = null
        listOf(ritualSay, ritualCard, ritualThought).forEach { p -> runCatching { p?.first?.setEnabled(false) } }
    }

    private fun piece(parent: Entity, name: String, w: Float, h: Float, color: String): Pair<PanelEntity, TextView> {
        val view = OfficeViews.pill(activity, "", 9f, color)
        val panel = PanelEntity.create(session, view, FloatSize2d(w, h), name, Pose(Vector3(0f, -1f, 0f), Quaternion.Identity), parent)
        return panel to view
    }

    fun attend(id: String) {
        selectedId = id
        deskLife?.attend(id)
        setWalking(id, false)
        play(id, BotState.NOTICING)
        ensureTalkPanel()
        talkPanel?.setEnabled(true)
    }

    fun release(id: String) {
        deskLife?.release(id, android.os.SystemClock.uptimeMillis())
        if (selectedId == id) {
            selectedId = null
            talkPanel?.setEnabled(false)
        }
        setWalking(id, false)
        play(id, BotState.IDLE)
    }

    fun handoff(fromId: String, toId: String) {
        deskLife?.approach(toId, fromId, android.os.SystemClock.uptimeMillis())
    }

    fun showConversation(id: String, name: String, thinking: Boolean, history: String, userLive: String, botLive: String, status: String = "") {
        if (id != selectedId) return
        runCatching {
            ensureTalkPanel()
            talkCard?.show(id, name, thinking, history, userLive, botLive, status)
            talkPanel?.setEnabled(true)
        }.onFailure { Log.e(TAG, "Conversation bubble failed for $id: ${it.javaClass.simpleName}: ${it.message}") }
    }

    /** Live mic loudness in the cloud of the selected bot; -1 hides the meter. */
    fun setMicLevel(botId: String, level: Float) {
        if (botId != selectedId) return
        runCatching { talkCard?.setMicLevel(level) }
    }

    fun spatialize(botId: String, track: AudioTrack) {
        val entity = avatars[botId] ?: return
        runCatching {
            SpatialAudioTrack.setPointSourceParams(session, track, PointSourceParams(), entity)
            Log.i(TAG, "Spatial audio attached to $botId")
        }.onFailure { Log.w(TAG, "Spatial audio failed for $botId: ${it.javaClass.simpleName}: ${it.message}") }
    }

    private fun ensureTalkPanel() {
        if (talkPanel != null) return
        val parent = deskSpace ?: return
        val card = OverheadCard(activity, onTalk, onDone, onClose, onTyped)
        talkCard = card
        talkPanel = runCatching {
            PanelEntity.create(
                session,
                card.view,
                FloatSize2d(BUBBLE_W, BUBBLE_H),
                "gbxr-talk",
                Pose(Vector3(0f, bubbleY(0f), 0f), Quaternion.Identity),
                parent,
            )
        }.getOrElse {
            Log.e(TAG, "Conversation bubble failed to create: ${it.javaClass.simpleName}: ${it.message}")
            null
        }
    }

    private fun positionTalkPanel(snap: com.gbxr.core.place.DeskSnapshot?) {
        val panel = talkPanel ?: return
        val place = snap ?: return
        runCatching {
            // Bottom of the cloud (its trailing circles) sits just above this bot's name tag.
            panel.setPose(Pose(Vector3(place.x * S, bubbleY(place.bobMeters), place.z * S), Quaternion.Identity))
        }.onFailure { Log.e(TAG, "Conversation bubble move failed: ${it.message}") }
    }

    private fun setWalking(id: String, walkingNow: Boolean) {
        val wasWorking = id in working
        if (walkingNow == (id in this.walking) && (walkingNow || !wasWorking)) return
        if (!walkingNow) working -= id
        if (walkingNow) {
            this.walking += id
            working -= id
        } else this.walking -= id
        val clips = animationsOf(avatars[id] ?: return)
        val walk = clips.firstOrNull { it.name == "walk" }
        if (walk != null && walkingNow) {
            playing.remove(id)?.takeIf { it !== walk }?.stop()
            walk.start(GltfAnimationStartOptions(true))
            playing[id] = walk
        } else if (!walkingNow) {
            play(id, BotState.IDLE)
        }
    }

    private fun hideActivityWindow() {
        runCatching { session.scene.mainPanelEntity.setEnabled(false) }
            .onFailure { Log.e(TAG, "Could not hide the activity window: ${it.javaClass.simpleName}: ${it.message}") }
    }

    /** Bring the flat crew list back when seating did not place every bot. */
    fun showActivityWindow() {
        runCatching { session.scene.mainPanelEntity.setEnabled(true) }
            .onFailure { Log.e(TAG, "Could not show the activity window: ${it.javaClass.simpleName}: ${it.message}") }
    }

    private fun nameTag(bot: BotProfile, parent: Entity, x: Float, z: Float) {
        val view = TextView(activity).apply {
            text = bot.name
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
            gravity = android.view.Gravity.CENTER
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding(10, 2, 10, 2)
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(Color.parseColor("#CC1B2430"))
                cornerRadius = 40f
            }
        }
        val panel = runCatching {
            PanelEntity.create(
                session, view, FloatSize2d(TAG_W, TAG_H), "gbxr-name-${bot.id}",
                Pose(Vector3(x * S, tagY(0f), z * S), Quaternion.Identity), parent,
            )
        }.getOrElse {
            Log.e(TAG, "Name tag failed for ${bot.id}: ${it.javaClass.simpleName}: ${it.message}")
            null
        }
        if (panel != null) nameTags[bot.id] = panel
    }

    private fun signOutChip(parent: Entity, halfDepth: Float) {
        val view = TextView(activity).apply {
            text = "Sign out"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            gravity = android.view.Gravity.CENTER
            setPadding(16, 8, 16, 8)
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(Color.parseColor("#CC1B2430"))
                cornerRadius = 48f
            }
            setOnClickListener { onSignOut() }
        }
        runCatching {
            PanelEntity.create(
                session, view, FloatSize2d(0.08f, 0.026f), "gbxr-settings",
                Pose(Vector3(0f, 0.02f, (halfDepth + 0.04f) * S), Quaternion.Identity), parent,
            )
        }.onFailure { Log.e(TAG, "Settings chip failed: ${it.javaClass.simpleName}: ${it.message}") }
    }

    /** Projects, Forget spot and the debug Demo handoff chip, in a row beside Sign out. */
    private fun officeChips(parent: Entity, halfDepth: Float) {
        val chips = listOf(
            Triple("Projects", "gbxr-chip-projects", { onProjects() }),
            Triple("Forget spot", "gbxr-chip-forget", { onForgetSpot() }),
            Triple("Demo handoff", "gbxr-chip-demo", { onDemoHandoff() }),
        )
        chips.forEachIndexed { i, (label, name, action) ->
            runCatching {
                val view = OfficeViews.pill(activity, label, 11f, if (i == 2) "#CC7C2D12" else "#CC1B2430", action)
                PanelEntity.create(
                    session, view, FloatSize2d(0.08f, 0.026f), name,
                    Pose(Vector3(floatArrayOf(-0.09f, 0.09f, 0.18f)[i], 0.02f, (halfDepth + 0.04f) * S), Quaternion.Identity), parent,
                )
            }.onFailure { Log.e(TAG, "Chip $label failed: ${it.javaClass.simpleName}: ${it.message}") }
        }
    }

    /** Every piece of furniture from the plan, shrunk to the scene scale. */
    private suspend fun placeOffice(parent: Entity, office: com.gbxr.core.place.OfficePlan) {
        for (item in office.props) {
            val model = prop(item.kind.file) ?: continue
            runCatching {
                val pose = Pose(
                    Vector3(item.x * S, 0f, item.z * S),
                    Quaternion.fromEulerAngles(0f, item.yawDegrees, 0f),
                )
                val entity = GltfModelEntity.create(session, model, pose, parent)
                entity.setScale(Vector3(S * item.sx, S, S * item.sz))
                if (item.kind == com.gbxr.core.place.PropKind.WHITEBOARD) {
                    val taps = InteractableComponent.create(session) { event ->
                        if (event.action == InputEvent.Action.UP) onProjects()
                    }
                    entity.addComponent(taps)
                    whiteboardFace(parent, item.x, item.z)
                }
            }.onFailure { Log.e(TAG, "Office prop ${item.kind} failed to place: ${it.javaClass.simpleName}: ${it.message}") }
        }
    }

    private val propModels = mutableMapOf<String, GltfModel>()

    private val missingProps = mutableSetOf<String>()

    private suspend fun prop(file: String): GltfModel? {
        propModels[file]?.let { return it }
        if (file in missingProps) return null
        return runCatching { GltfModel.create(session, Paths.get("props", file)) }
            .onSuccess { propModels[file] = it }
            .onFailure {
                missingProps += file
                Log.e(TAG, "Office prop failed to load ($file): ${it.javaClass.simpleName}: ${it.message}")
            }
            .getOrNull()
    }

    private fun setWorking(id: String) {
        if (id in working) return
        working += id
        walking -= id
        play(id, BotState.WORKING)
    }

    /** Plays the avatar animation named after the state (falls back to "idle"). */
    fun play(botId: String, state: BotState) {
        val clips = animationsOf(avatars[botId] ?: return)
        val anim = clips.firstOrNull { it.name == state.animation }
            ?: clips.firstOrNull { it.name == BotState.IDLE.animation }
            ?: return
        playing.remove(botId)?.takeIf { it !== anim }?.stop()
        anim.start(GltfAnimationStartOptions(state != BotState.NOTICING))
        playing[botId] = anim
    }

    /** Lip-sync: 0..1 mouth openness from the bot's voice loudness. */
    fun setMouth(botId: String, level: Float) {
        // Needs a "mouth_open" morph target on the model; wire up once the
        // SceneCore glTF node/morph API settles. Until then, the talk animation covers it.
    }

    fun headPosition(): Vec3 = ArDevice.getInstance(session).state.value.devicePose.translation.toVec3()

    fun gazeDirection(): Vec3 = forwardOf(ArDevice.getInstance(session).state.value.devicePose).toVec3()

    fun anchorPositions(): Map<String, Vec3> = anchors.mapValues { (_, a) -> a.state.value.pose.translation.toVec3() }

    /** Missing or broken avatar files are skipped (the bot still works by voice and panel). */
    private suspend fun attachAvatar(bot: BotProfile, anchor: Anchor): Boolean =
        attachAvatar(bot, AnchorSpace.create(session, anchor), Pose.Identity)

    private suspend fun attachAvatar(bot: BotProfile, parent: Entity, pose: Pose): Boolean {
        return try {
            loadAvatar(bot, parent, pose)
            true
        } catch (t: Throwable) {
            Log.e(TAG, "Avatar load failed for ${bot.id} (${bot.avatar}): ${t.javaClass.simpleName}: ${t.message}")
            false
        }
    }

    private suspend fun loadAvatar(bot: BotProfile, parent: Entity, pose: Pose) {
        val file = avatarFile(bot)
        val model = GltfModel.create(session, Paths.get("avatars", file))
        val entity = GltfModelEntity.create(session, model, pose, parent)
        entity.setScale(CrewLayout.FIGURE_SCALE * S) // ~12 cm once the office is shrunk
        val taps = InteractableComponent.create(session) { event ->
            if (event.action == InputEvent.Action.UP) onAvatarSelected(bot.id)
        }
        if (!entity.addComponent(taps)) {
            Log.w(TAG, "Avatar input was not attached for ${bot.id}; pinch will not open the chat")
        }
        avatars[bot.id] = entity
        play(bot.id, BotState.IDLE)
        Log.i(TAG, "Avatar loaded for ${bot.id} from avatars/$file")
    }

    /**
     * A tracked table or other upward plane in front of the wearer, else a
     * virtual desk 0.7 m ahead and about half a meter below eye height.
     */
    private suspend fun deskPose(head: Pose, forward: Vector3): Pair<Pose, String> {
        val rotation = yawFacingWearer(forward)
        val hit = runCatching {
            val origin = head.translation + forward * 0.45f + Vector3.Up * 0.35f
            hitTest(session, Ray(origin, Vector3(0f, -1f, 0f)))
                .firstOrNull { (it.trackable as? Plane)?.type == PlaneType.HORIZONTAL_UPWARD_FACING }
        }.getOrElse {
            Log.w(TAG, "Plane hit test failed: ${it.javaClass.simpleName}: ${it.message}")
            null
        }
        if (hit != null) {
            Log.i(TAG, "Plane detection used a downward hit ${hit.distance} m below the gaze")
            return Pose(hit.hitPose.translation, rotation) to "a detected plane"
        }
        var tracked = trackedDesks(head.translation, forward)
        if (CrewLayout.chooseDesk(tracked.map { it.second }) == null) {
            delay(1500)
            tracked = trackedDesks(head.translation, forward)
        }
        val chosen = CrewLayout.chooseDesk(tracked.map { it.second })
        val plane = tracked.firstOrNull { it.second == chosen }?.first
        if (plane != null) {
            Log.i(TAG, "Plane detection chose ${plane.state.value.label} at ${plane.state.value.centerPose.translation}")
            return Pose(plane.state.value.centerPose.translation, rotation) to "a detected plane"
        }
        Log.w(TAG, "Plane detection found no horizontal surface in front; using a virtual desk 0.7 m ahead")
        val pos = head.translation + forward * CrewLayout.FALLBACK_FORWARD_METERS + Vector3(0f, -CrewLayout.FALLBACK_DROP_METERS, 0f)
        return Pose(pos, rotation) to "the virtual desk"
    }

    private fun trackedDesks(head: Vector3, forward: Vector3): List<Pair<Plane, DeskCandidate>> {
        val planes = runCatching { Plane.subscribe(session).value }.getOrElse {
            Log.w(TAG, "Plane.subscribe failed: ${it.javaClass.simpleName}: ${it.message}")
            return emptyList()
        }
        return planes.mapNotNull { plane ->
            val state = plane.state.value
            val center = state.centerPose.translation
            val to = center - head
            val distance = to.length
            val inFront = distance > 1e-3f && (to / distance) dot forward > 0.2f
            plane to DeskCandidate(
                center = center.toVec3(),
                distanceMeters = distance,
                inFront = inFront,
                horizontalUp = plane.type == PlaneType.HORIZONTAL_UPWARD_FACING,
                tracking = state.trackingState == TrackingState.TRACKING,
                table = state.label == PlaneLabel.TABLE,
            )
        }
    }

    /** Anchor +Z points back at the wearer so a +Z-facing model looks at them. */
    private fun yawFacingWearer(forward: Vector3): Quaternion {
        val toward = Vector3(-forward.x, 0f, -forward.z)
        if (toward.length < 1e-4f) return Quaternion.Identity
        return Quaternion.fromLookTowards(toward.toNormalized(), Vector3.Up)
    }

    /** Named model when it is in assets; otherwise the shared stand-in. */
    private fun avatarFile(bot: BotProfile): String {
        val named = "avatars/${bot.avatar}"
        val present = runCatching { activity.assets.open(named).close() }.isSuccess
        if (present) return bot.avatar
        Log.w(TAG, "No avatar file $named for ${bot.id}; using placeholder.glb")
        return "placeholder.glb"
    }

    /**
     * GltfModelEntity.getAnimations() exists in SceneCore 1.0 but is not
     * visible from Kotlin source yet, so read it through the Java getter.
     */
    private fun animationsOf(entity: GltfModelEntity): List<GltfAnimation> =
        runCatching {
            (entity.javaClass.getMethod("getAnimations").invoke(entity) as List<*>).filterIsInstance<GltfAnimation>()
        }.getOrDefault(emptyList())

    /** Rotate -Z (forward in OpenXR) by the pose's rotation. */
    private fun forwardOf(p: Pose): Vector3 {
        val q = p.rotation
        val x = -(2 * (q.x * q.z + q.w * q.y))
        val y = -(2 * (q.y * q.z - q.w * q.x))
        val z = -(1 - 2 * (q.x * q.x + q.y * q.y))
        return Vector3(x, y, z)
    }

    private fun Vector3.toVec3() = Vec3(x, y, z)

    private fun tagY(bob: Float) = (OfficeLayout.HEAD_TOP + bob) * S + TAG_H / 2f + 0.004f

    private fun bubbleY(bob: Float) = tagY(bob) + TAG_H / 2f + 0.004f + BUBBLE_H / 2f

    private companion object {
        const val TAG = "GBXR"
        /** Design meters -> world meters for the whole office. */
        const val S = OfficeLayout.SCENE_SCALE
        const val TAG_W = 0.085f
        const val TAG_H = 0.018f
        const val BUBBLE_W = 0.20f
        const val BUBBLE_H = 0.19f
        const val PROJECTS_W = 0.24f
        const val PROJECTS_H = 0.20f
    }
}

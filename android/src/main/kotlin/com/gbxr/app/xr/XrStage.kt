package com.gbxr.app.xr

import android.content.Context
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.lifecycle.Lifecycle
import androidx.xr.arcore.Anchor
import androidx.xr.arcore.AnchorCreateSuccess
import androidx.xr.arcore.ArDevice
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
import androidx.xr.runtime.math.Ray
import androidx.xr.runtime.math.Vector3
import androidx.xr.scenecore.AnchorSpace
import androidx.xr.scenecore.ExperimentalGltfAnimationApi
import androidx.xr.scenecore.GltfAnimation
import androidx.xr.scenecore.GltfAnimationStartOptions
import androidx.xr.scenecore.GltfModel
import androidx.xr.scenecore.GltfModelEntity
import com.gbxr.core.behavior.BotState
import com.gbxr.core.model.BotProfile
import com.gbxr.core.place.Vec3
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
 *  - place a bot on a surface you're looking at, persist the anchor, restore it
 *  - load each bot's glTF avatar and play the animation for its state
 *  - report head position/direction and anchor positions for the place-bot engine
 */
@OptIn(ExperimentalGltfAnimationApi::class)
class XrStage(private val activity: ComponentActivity) {
    private lateinit var session: Session
    private val anchors = mutableMapOf<String, Anchor>() // anchorId -> anchor
    private val avatars = mutableMapOf<String, GltfModelEntity>() // botId -> avatar
    private val playing = mutableMapOf<String, GltfAnimation>() // botId -> current animation
    private val prefs = activity.getSharedPreferences("gbxr_anchors", Context.MODE_PRIVATE)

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
            is SessionConfigureSuccess -> true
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
    private suspend fun attachAvatar(bot: BotProfile, anchor: Anchor) {
        runCatching { loadAvatar(bot, anchor) }
            .onFailure { android.util.Log.w("GBXR", "No avatar for ${bot.id} (${bot.avatar}): ${it.message}") }
    }

    private suspend fun loadAvatar(bot: BotProfile, anchor: Anchor) {
        val file = avatarFile(bot)
        val model = GltfModel.create(session, Paths.get("avatars", file))
        val entity = GltfModelEntity.create(session, model)
        entity.parent = AnchorSpace.create(session, anchor) // follows the anchor in the room
        entity.setScale(0.15f) // desk-sized companions
        // Additive see-through optics (Aura) only add light. Dark outfits and
        // black cloth render faint or disappear. Prefer light colors on the model.
        avatars[bot.id] = entity
        play(bot.id, BotState.IDLE)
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

    private companion object {
        const val TAG = "GBXR"
    }
}

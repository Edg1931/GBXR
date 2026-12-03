package com.gbxr.core.runtime

/**
 * What the app is allowed to do after the permission dialog.
 * A denied permission turns that feature off. The rest of the app keeps going.
 */
enum class AppPermission { MICROPHONE, CAMERA, NOTIFICATIONS, SCENE_UNDERSTANDING }

data class StartupPlan(
    /** Ask Jetpack XR to start. False when scene understanding was denied. */
    val attemptSpatial: Boolean,
    val microphone: Boolean,
    val camera: Boolean,
    val notifications: Boolean,
)

fun startupPlan(granted: Set<AppPermission>): StartupPlan = StartupPlan(
    attemptSpatial = AppPermission.SCENE_UNDERSTANDING in granted,
    microphone = AppPermission.MICROPHONE in granted,
    camera = AppPermission.CAMERA in granted,
    notifications = AppPermission.NOTIFICATIONS in granted,
)

/** The spatial panel is shown only when the session actually starts. */
fun showSpatialUi(plan: StartupPlan, sessionStarted: Boolean): Boolean =
    plan.attemptSpatial && sessionStarted

enum class CameraRole { BACK, EXTERNAL, OTHER }

/**
 * Prefer the world-facing camera, then an external camera, then any other.
 * No permission or no camera means the bots skip photos.
 */
fun pickCamera(hasPermission: Boolean, available: Set<CameraRole>): CameraRole? {
    if (!hasPermission) return null
    return cameraBindOrder(hasPermission).firstOrNull { it in available }
}

/** Bind attempts when the device has not listed cameras yet. Empty if permission was denied. */
fun cameraBindOrder(hasPermission: Boolean): List<CameraRole> =
    if (hasPermission) listOf(CameraRole.BACK, CameraRole.EXTERNAL, CameraRole.OTHER) else emptyList()

/**
 * Try each option until one returns true. A throw is a failed attempt, not a crash.
 * Used for camera bind, where the back camera may be missing on the puck.
 */
fun <T> firstSuccessful(attempts: List<T>, attempt: (T) -> Boolean): T? {
    for (item in attempts) {
        val ok = try {
            attempt(item)
        } catch (_: Throwable) {
            false
        }
        if (ok) return item
    }
    return null
}

/**
 * Cleartext is only for adb reverse onto this machine.
 * Anything else must be https. `http://127.0.0.1.example` is not loopback.
 */
fun isAcceptableBackendUrl(url: String): Boolean {
    val trimmed = url.trim()
    if (trimmed.startsWith("https://") && trimmed.length > "https://".length) return true
    return isLoopbackHttp(trimmed)
}

fun isLoopbackHttp(url: String): Boolean {
    val trimmed = url.trim()
    if (!trimmed.startsWith("http://")) return false
    val hostPort = trimmed.removePrefix("http://").substringBefore("/").substringBefore("?")
    if (hostPort.isEmpty()) return false
    val host = if (hostPort.startsWith("[")) {
        hostPort.substringBefore("]")
    } else {
        hostPort.substringBefore(":")
    }
    return host == "127.0.0.1" || host == "localhost"
}

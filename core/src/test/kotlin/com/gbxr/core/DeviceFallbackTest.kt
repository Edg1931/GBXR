package com.gbxr.core

import com.gbxr.core.runtime.AppPermission
import com.gbxr.core.runtime.CameraRole
import com.gbxr.core.runtime.cameraBindOrder
import com.gbxr.core.runtime.firstSuccessful
import com.gbxr.core.runtime.isAcceptableBackendUrl
import com.gbxr.core.runtime.pickCamera
import com.gbxr.core.runtime.showSpatialUi
import com.gbxr.core.runtime.startupPlan
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DeviceFallbackTest {

    @Test
    fun allGrantedPermissionsEnableEveryFeature() {
        val plan = startupPlan(AppPermission.entries.toSet())
        assertTrue(plan.attemptSpatial)
        assertTrue(plan.microphone)
        assertTrue(plan.camera)
        assertTrue(plan.notifications)
        assertTrue(showSpatialUi(plan, sessionStarted = true))
    }

    @Test
    fun deniedSceneUnderstandingSkipsTheSpatialStage() {
        val plan = startupPlan(
            setOf(AppPermission.MICROPHONE, AppPermission.CAMERA, AppPermission.NOTIFICATIONS),
        )
        assertFalse(plan.attemptSpatial)
        assertTrue(plan.microphone)
        assertTrue(plan.camera)
        assertFalse(showSpatialUi(plan, sessionStarted = true))
    }

    @Test
    fun oneDeniedPermissionDoesNotDisableTheOthers() {
        val noCamera = startupPlan(
            setOf(AppPermission.MICROPHONE, AppPermission.NOTIFICATIONS, AppPermission.SCENE_UNDERSTANDING),
        )
        assertFalse(noCamera.camera)
        assertTrue(noCamera.microphone)
        assertTrue(noCamera.attemptSpatial)

        val noMic = startupPlan(setOf(AppPermission.CAMERA, AppPermission.SCENE_UNDERSTANDING))
        assertFalse(noMic.microphone)
        assertFalse(noMic.notifications)
        assertTrue(noMic.camera)
        assertTrue(showSpatialUi(noMic, sessionStarted = true))
    }

    @Test
    fun spatialSessionFailureFallsBackToThePhoneUi() {
        val plan = startupPlan(setOf(AppPermission.SCENE_UNDERSTANDING, AppPermission.MICROPHONE))
        assertTrue(plan.attemptSpatial)
        assertFalse(showSpatialUi(plan, sessionStarted = false))
    }

    @Test
    fun nothingGrantedMeansAQuietPhoneScreen() {
        val plan = startupPlan(emptySet())
        assertFalse(plan.attemptSpatial)
        assertFalse(plan.microphone)
        assertFalse(plan.camera)
        assertFalse(plan.notifications)
    }

    @Test
    fun cameraPrefersBackThenExternalThenAnythingElse() {
        assertEquals(
            listOf(CameraRole.BACK, CameraRole.EXTERNAL, CameraRole.OTHER),
            cameraBindOrder(hasPermission = true),
        )
        assertEquals(emptyList(), cameraBindOrder(hasPermission = false))
        assertEquals(CameraRole.BACK, pickCamera(true, setOf(CameraRole.OTHER, CameraRole.EXTERNAL, CameraRole.BACK)))
        assertEquals(CameraRole.EXTERNAL, pickCamera(true, setOf(CameraRole.OTHER, CameraRole.EXTERNAL)))
        assertEquals(CameraRole.OTHER, pickCamera(true, setOf(CameraRole.OTHER)))
        assertNull(pickCamera(true, emptySet()))
        assertNull(pickCamera(false, setOf(CameraRole.BACK)))
    }

    @Test
    fun cameraBindSkipsAThrowAndUsesTheNextCamera() {
        val tried = mutableListOf<String>()
        val picked = firstSuccessful(listOf("back", "external", "any")) { name ->
            tried += name
            when (name) {
                "back" -> throw IllegalArgumentException("no back camera")
                "external" -> false
                else -> true
            }
        }
        assertEquals("any", picked)
        assertEquals(listOf("back", "external", "any"), tried)
        assertNull(firstSuccessful(emptyList<String>()) { true })
    }

    @Test
    fun backendUrlAllowsHttpsAndLoopbackCleartextOnly() {
        assertTrue(isAcceptableBackendUrl("https://gbxr.example.com"))
        assertTrue(isAcceptableBackendUrl("http://127.0.0.1:8787"))
        assertTrue(isAcceptableBackendUrl("http://localhost:8787/"))
        assertFalse(isAcceptableBackendUrl("http://10.0.2.2:8787"))
        assertFalse(isAcceptableBackendUrl("http://127.0.0.1.example"))
        assertFalse(isAcceptableBackendUrl("http://example.com"))
        assertFalse(isAcceptableBackendUrl("https://"))
        assertFalse(isAcceptableBackendUrl(""))
    }
}

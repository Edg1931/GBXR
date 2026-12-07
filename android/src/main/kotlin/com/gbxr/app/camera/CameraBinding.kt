package com.gbxr.app.camera

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.util.Log
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.UseCase
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import com.gbxr.core.runtime.CameraRole
import com.gbxr.core.runtime.cameraBindOrder
import com.gbxr.core.runtime.firstSuccessful

data class CameraBindResult(val capture: Boolean, val analysis: Boolean)

/**
 * Binds the still camera and, when the glasses session is up, the scene-change
 * analyzer. The permission dialog is shown by this app on the device that runs
 * it (the Aura compute puck), not on a separate paired phone.
 *
 * Order: world-facing (back), then external, then any camera the provider
 * lists. A missing permission or a failed bind leaves that feature off.
 */
fun attachCameras(
    context: Context,
    owner: LifecycleOwner,
    frames: CameraXFrames,
    meter: SceneChangeMeter?,
) {
    if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
        Log.w(TAG, "CAMERA not granted; photos and scene-change stay off")
        return
    }
    val future = ProcessCameraProvider.getInstance(context)
    future.addListener({
        val provider = runCatching { future.get() }.getOrElse {
            Log.w(TAG, "Camera provider unavailable: ${it.message}")
            return@addListener
        }
        val result = bindCameras(provider, owner, frames.capture, meter?.analysis)
        frames.bound = result.capture
        if (meter != null) meter.bound = result.analysis
        if (!result.capture && (meter == null || !result.analysis)) {
            Log.w(TAG, "No camera could be opened")
        }
    }, ContextCompat.getMainExecutor(context))
}

internal fun bindCameras(
    provider: ProcessCameraProvider,
    owner: LifecycleOwner,
    capture: ImageCapture,
    analysis: ImageAnalysis?,
): CameraBindResult {
    val selectors = selectorsInOrder(provider)
    if (selectors.isEmpty()) return CameraBindResult(false, false)
    if (analysis != null) {
        val both = bindFirst(provider, owner, selectors, capture, analysis)
        if (both) return CameraBindResult(true, true)
    }
    val photos = bindFirst(provider, owner, selectors, capture)
    if (photos) return CameraBindResult(capture = true, analysis = false)
    if (analysis != null && bindFirst(provider, owner, selectors, analysis)) {
        return CameraBindResult(capture = false, analysis = true)
    }
    return CameraBindResult(false, false)
}

private fun bindFirst(
    provider: ProcessCameraProvider,
    owner: LifecycleOwner,
    selectors: List<CameraSelector>,
    vararg useCases: UseCase,
): Boolean = firstSuccessful(selectors) { selector ->
    provider.bindToLifecycle(owner, selector, *useCases)
    true
} != null

private fun selectorsInOrder(provider: ProcessCameraProvider): List<CameraSelector> {
    val external = CameraSelector.Builder()
        .requireLensFacing(CameraSelector.LENS_FACING_EXTERNAL)
        .build()
    val other = runCatching { provider.availableCameraInfos.firstOrNull()?.cameraSelector }.getOrNull()
    return cameraBindOrder(hasPermission = true).mapNotNull { role ->
        when (role) {
            CameraRole.BACK -> CameraSelector.DEFAULT_BACK_CAMERA
            CameraRole.EXTERNAL -> external
            CameraRole.OTHER -> other
        }
    }.distinct()
}

private const val TAG = "GBXR"

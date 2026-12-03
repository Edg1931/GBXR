package com.gbxr.app.camera

import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import com.gbxr.core.director.CameraFrames
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Still captures from the world-facing camera on the glasses (the app runs on
 * the Aura compute puck) or the phone's back camera in companion mode.
 * Android XR maps that camera to the "back" camera once CAMERA is granted.
 * The permission dialog is shown on this device, not on a paired phone.
 *
 * [attachCameras] tries the back camera, then an external camera, then any
 * camera the device reports. With no permission or no camera, [capture]
 * returns an empty list and the bots skip looking.
 *
 * Frames are only taken when a place bot wakes, never continuously, and the
 * bot shows its "looking" animation while it happens.
 */
class CameraXFrames : CameraFrames {
    internal val capture = ImageCapture.Builder()
        .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
        .setJpegQuality(80)
        .build()
    private val executor = Executors.newSingleThreadExecutor()

    @Volatile var bound: Boolean = false

    /** Blocking; call off the main thread. */
    override fun capture(count: Int): List<ByteArray> {
        if (!bound || count <= 0) return emptyList()
        return (0 until count).mapNotNull {
            val latch = CountDownLatch(1)
            var jpeg: ByteArray? = null
            runCatching {
                capture.takePicture(executor, object : ImageCapture.OnImageCapturedCallback() {
                    override fun onCaptureSuccess(image: ImageProxy) {
                        image.use {
                            val buffer = it.planes[0].buffer
                            jpeg = ByteArray(buffer.remaining()).also(buffer::get)
                        }
                        latch.countDown()
                    }
                    override fun onError(exception: ImageCaptureException) = latch.countDown()
                })
            }.onFailure { latch.countDown() }
            latch.await(3, TimeUnit.SECONDS)
            if (it < count - 1) Thread.sleep(250) // a second angle as the door swings
            jpeg
        }
    }
}

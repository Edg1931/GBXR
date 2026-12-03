package com.gbxr.app.camera

import android.util.Size
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import java.util.concurrent.Executors
import kotlin.math.abs

/**
 * How much the view changed since the last check (0..1), e.g. a fridge door
 * swinging open. Uses a tiny grayscale thumbnail a few times a second; the
 * pixels are compared on-device and immediately discarded — nothing is stored
 * or uploaded. Real photos are only taken when a bot wakes.
 *
 * Binding is done by [attachCameras]. If the camera permission is missing or
 * no camera opens, [level] stays 0.
 */
class SceneChangeMeter {
    @Volatile var level: Float = 0f
        private set

    @Volatile var bound: Boolean = false

    private var previous: ByteArray? = null
    private var lastAt = 0L

    internal val analysis: ImageAnalysis = ImageAnalysis.Builder()
        .setResolutionSelector(
            ResolutionSelector.Builder()
                .setResolutionStrategy(ResolutionStrategy(Size(160, 120), ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER))
                .build(),
        )
        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
        .build()
        .also { useCase ->
            useCase.setAnalyzer(Executors.newSingleThreadExecutor()) { image ->
                if (!bound) {
                    image.close()
                    return@setAnalyzer
                }
                image.use {
                    val now = System.currentTimeMillis()
                    if (now - lastAt < 300) return@use
                    lastAt = now
                    val plane = it.planes[0].buffer
                    val step = maxOf(1, plane.remaining() / 2048)
                    val sample = ByteArray(plane.remaining() / step) { i -> plane.get(i * step) }
                    val prev = previous
                    level = if (prev == null || prev.size != sample.size) 0f
                    else sample.indices.sumOf { i -> abs((sample[i].toInt() and 0xff) - (prev[i].toInt() and 0xff)) }
                        .toFloat() / (sample.size * 255f) * 4f
                    previous = sample
                }
            }
        }
}

package com.thermalscope.app.ui.components

import android.graphics.Bitmap
import android.graphics.Matrix
import android.os.SystemClock
import android.view.Surface
import androidx.camera.core.CameraSelector
import androidx.camera.core.CameraState
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Observer
import androidx.lifecycle.compose.LocalLifecycleOwner
import java.util.concurrent.Executors

internal data class VisibleFrame(val bitmap: Bitmap, val receivedAtMs: Long) {
    fun isRecent(): Boolean = SystemClock.elapsedRealtime() - receivedAtMs <= 1_000L
}

@Composable
internal fun VisibleCamera(onFrame: (VisibleFrame) -> Unit, onUnavailable: () -> Unit) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val configuration = LocalConfiguration.current
    val view = LocalView.current
    val deliverFrame = rememberUpdatedState(onFrame)
    val reportUnavailable = rememberUpdatedState(onUnavailable)

    DisposableEffect(context, owner, view, configuration.orientation) {
        val mainExecutor = ContextCompat.getMainExecutor(context)
        val analyzerExecutor = Executors.newSingleThreadExecutor()
        val provider = ProcessCameraProvider.getInstance(context.applicationContext)
        val analysis = ImageAnalysis.Builder()
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .setTargetRotation(view.display?.rotation ?: Surface.ROTATION_0)
            .setResolutionSelector(
                ResolutionSelector.Builder().setResolutionStrategy(
                    ResolutionStrategy(
                        android.util.Size(640, 480),
                        ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER
                    )
                ).build()
            )
            .build()
        var active = true
        var lastFrameMs = 0L
        var cameraState: androidx.lifecycle.LiveData<CameraState>? = null
        val cameraObserver = Observer<CameraState> { state ->
            if (state.error != null) reportUnavailable.value()
        }

        analysis.setAnalyzer(analyzerExecutor) { image ->
            try {
                val now = SystemClock.elapsedRealtime()
                if (now - lastFrameMs < 66L) return@setAnalyzer
                lastFrameMs = now
                val source = image.toBitmap()
                val crop = image.cropRect
                val rotation = Matrix().apply { postRotate(image.imageInfo.rotationDegrees.toFloat()) }
                val upright = Bitmap.createBitmap(source, crop.left, crop.top, crop.width(), crop.height(), rotation, true)
                if (upright !== source) source.recycle()
                mainExecutor.execute {
                    if (active) deliverFrame.value(VisibleFrame(upright, now)) else upright.recycle()
                }
            } finally {
                image.close()
            }
        }

        provider.addListener({
            if (active) {
                try {
                    val camera = provider.get().bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, analysis)
                    cameraState = camera.cameraInfo.cameraState.also { it.observe(owner, cameraObserver) }
                } catch (_: Exception) {
                    reportUnavailable.value()
                }
            }
        }, mainExecutor)

        onDispose {
            active = false
            cameraState?.removeObserver(cameraObserver)
            analysis.clearAnalyzer()
            if (provider.isDone) runCatching { provider.get().unbind(analysis) }
            analyzerExecutor.shutdown()
        }
    }
}

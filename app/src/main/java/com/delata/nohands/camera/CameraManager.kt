package com.delata.nohands.camera

import android.content.Context
import android.util.Log
import android.util.Size
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import java.util.concurrent.Executor
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.coroutines.suspendCoroutine

/**
 * Manages CameraX initialization, device checks, and lifecycle-bound preview and analysis.
 */
class CameraManager {

    companion object {
        private const val TAG = "NoHands"
    }

    /**
     * Asynchronously retrieves the ProcessCameraProvider instance.
     */
    suspend fun getCameraProvider(context: Context): ProcessCameraProvider =
        suspendCoroutine { continuation ->
            val cameraProviderFuture = ProcessCameraProvider.getInstance(context)
            cameraProviderFuture.addListener(
                {
                    try {
                        val provider = cameraProviderFuture.get()
                        Log.d(TAG, "provider ready")
                        continuation.resume(provider)
                    } catch (e: Exception) {
                        Log.d(TAG, "onError: ${e.message}")
                        continuation.resumeWithException(e)
                    }
                },
                ContextCompat.getMainExecutor(context)
            )
        }

    /**
     * Checks if the device has a front-facing camera available.
     */
    fun hasFrontCamera(provider: ProcessCameraProvider): Boolean {
        return try {
            provider.hasCamera(CameraSelector.DEFAULT_FRONT_CAMERA)
        } catch (e: Exception) {
            Log.d(TAG, "onError: ${e.message}")
            false
        }
    }

    /**
     * Asynchronously retrieves the ProcessCameraProvider via callbacks (delivered on the main thread).
     */
    fun getCameraProviderAsync(
        context: Context,
        onReady: (ProcessCameraProvider) -> Unit,
        onError: (Throwable) -> Unit
    ) {
        val future = ProcessCameraProvider.getInstance(context)
        future.addListener(
            {
                try {
                    val provider = future.get()
                    Log.d(TAG, "provider ready")
                    onReady(provider)
                } catch (e: Exception) {
                    Log.d(TAG, "onError: ${e.message}")
                    onError(e)
                }
            },
            ContextCompat.getMainExecutor(context)
        )
    }

    /**
     * Binds the front camera ImageAnalysis plus an optional Preview in a single bindToLifecycle call.
     * Must be called on the main thread. Returns true on success.
     */
    fun bindAnalysis(
        provider: ProcessCameraProvider,
        lifecycleOwner: LifecycleOwner,
        previewUseCase: Preview?,
        analyzer: ImageAnalysis.Analyzer,
        executor: Executor,
        onError: (Throwable) -> Unit
    ): Boolean {
        return try {
            Log.d(TAG, "bind start")

            if (!hasFrontCamera(provider)) {
                val error = IllegalStateException("Front camera is not available on this device.")
                Log.d(TAG, "onError: ${error.message}")
                onError(error)
                return false
            }

            val resolutionSelector = ResolutionSelector.Builder()
                .setResolutionStrategy(
                    ResolutionStrategy(
                        Size(320, 240),
                        ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER
                    )
                )
                .build()

            val imageAnalysis = ImageAnalysis.Builder()
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                .setResolutionSelector(resolutionSelector)
                .build()

            imageAnalysis.setAnalyzer(executor, analyzer)

            if (previewUseCase != null) {
                provider.bindToLifecycle(
                    lifecycleOwner,
                    CameraSelector.DEFAULT_FRONT_CAMERA,
                    previewUseCase,
                    imageAnalysis
                )
            } else {
                provider.bindToLifecycle(
                    lifecycleOwner,
                    CameraSelector.DEFAULT_FRONT_CAMERA,
                    imageAnalysis
                )
            }
            Log.d(TAG, "bind success")
            true
        } catch (e: Exception) {
            Log.d(TAG, "onError: ${e.message}")
            onError(e)
            false
        }
    }

    /**
     * Unbinds all use cases from the camera provider.
     */
    fun unbindAll(provider: ProcessCameraProvider) {
        try {
            provider.unbindAll()
        } catch (e: Exception) {
            Log.d(TAG, "onError: ${e.message}")
        }
    }
}

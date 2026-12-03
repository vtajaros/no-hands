package com.delata.nohands.engine

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.lifecycle.LifecycleOwner
import com.delata.nohands.camera.CameraAnalyzer
import com.delata.nohands.camera.CameraManager
import com.delata.nohands.gesture.GestureStateHolder
import com.delata.nohands.settings.SettingsRepository
import com.delata.nohands.settings.UserSettings
import com.delata.nohands.vision.HandLandmarkerHelper
import com.delata.nohands.vision.TrackingStateHolder
import com.google.mediapipe.tasks.core.Delegate
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

enum class PauseReason {
    USER,
    SCREEN_OFF
}

/** Observable lifecycle state of the tracking pipeline. */
sealed interface EngineState {
    data object Stopped : EngineState
    data object Starting : EngineState
    data object Running : EngineState
    data class Paused(val reason: PauseReason) : EngineState
    data class Error(val message: String) : EngineState
}

/** UI-facing delegate chip state. */
data class DelegateUiState(
    val label: String = "Idle",
    val activeDelegate: Delegate = Delegate.GPU,
    val canToggle: Boolean = false
)

/**
 * Process-scoped owner of the camera + MediaPipe + gesture pipeline.
 * Driven by [TrackingService]; the UI only observes it.
 *
 * Public mutating functions may be called from any thread; they execute on the main thread.
 */
object TrackingEngine {
    private const val TAG = "NoHands"
    private const val SVC_TAG = "NH_SERVICE"

    val trackingStateHolder = TrackingStateHolder()
    val gestureStateHolder = GestureStateHolder()

    private val analysisExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "Camera-Analysis")
    }
    private val helperLifecycleExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "HandLandmarker-Lifecycle")
    }

    private val cameraManager = CameraManager()
    val analyzer = CameraAnalyzer(null, trackingStateHolder)
    private val mainHandler = Handler(Looper.getMainLooper())

    private val _engineState = MutableStateFlow<EngineState>(EngineState.Stopped)
    val engineState: StateFlow<EngineState> = _engineState.asStateFlow()

    private val _delegateState = MutableStateFlow(DelegateUiState())
    val delegateState: StateFlow<DelegateUiState> = _delegateState.asStateFlow()

    private val generation = AtomicInteger(0)
    private val activeHelper = AtomicReference<HandLandmarkerHelper?>(null)
    @Volatile private var isSwitching = false

    /**
     * When true (Test & Calibrate screen visible), real Accessibility swipes are suppressed
     * so calibration flicks never swipe out of the app.
     */
    @Volatile
    var isInAppTestMode: Boolean = false

    // Main-thread only
    private var cameraProvider: ProcessCameraProvider? = null
    private var previewUseCase: Preview? = null
    private var pendingSurfaceProvider: Preview.SurfaceProvider? = null

    @Volatile private var overlaySizePx: String = "N/A"
    @Volatile private var previewViewSizePx: String = "N/A"
    @Volatile private var previewResolution: String = "N/A"

    init {
        trackingStateHolder.setTrackingActive(false)
    }

    private fun onMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block() else mainHandler.post(block)
    }

    fun applySettings(settings: UserSettings) {
        gestureStateHolder.updateConfig(settings.toFlickConfig())
        analyzer.adaptiveIdleEnabled = settings.adaptiveIdleFps
    }

    /**
     * Starts the pipeline: creates the helper (GPU first, CPU fallback) and binds the camera to
     * [lifecycleOwner]. Idempotent while STARTING or RUNNING.
     */
    fun start(context: Context, lifecycleOwner: LifecycleOwner) = onMain {
        val current = _engineState.value
        if (current == EngineState.Starting || current == EngineState.Running) {
            return@onMain
        }
        val wasStopped = current is EngineState.Stopped || current is EngineState.Error
        if (wasStopped) {
            gestureStateHolder.resetSessionCount()
        }

        val appContext = context.applicationContext
        SettingsRepository.init(appContext)
        applySettings(SettingsRepository.settings.value)
        analyzer.resetIdleTimer()

        val gen = generation.incrementAndGet()
        val startTime = SystemClock.uptimeMillis()

        Log.d(SVC_TAG, "engine start")
        _engineState.value = EngineState.Starting
        _delegateState.value = DelegateUiState("Loading...", Delegate.GPU, false)
        isSwitching = false
        trackingStateHolder.setTrackingActive(true)

        helperLifecycleExecutor.execute {
            val created = try {
                createHelperWithFallback(appContext, Delegate.GPU)
            } catch (e: Exception) {
                mainHandler.post { fail(gen, "Failed to create hand tracker: ${e.message}") }
                return@execute
            }
            val (helper, label, finalDelegate) = created

            mainHandler.post {
                if (gen != generation.get()) {
                    try { helper.close() } catch (_: Exception) {}
                    return@post
                }
                applyDiagnostics(helper)
                activeHelper.set(helper)
                analyzer.setHelper(helper)
                _delegateState.value = DelegateUiState(label, finalDelegate, true)

                val tookMs = SystemClock.uptimeMillis() - startTime
                Log.d(TAG, "initial helper ready total=${tookMs}ms delegate=${finalDelegate.name}")

                bindCamera(appContext, lifecycleOwner, gen)
            }
        }
    }

    /**
     * Pauses the pipeline by unbinding camera and closing the helper while keeping [TrackingService]
     * alive so it can be resumed cleanly.
     */
    fun pause(reason: PauseReason) = onMain {
        val current = _engineState.value
        if (current != EngineState.Running && current != EngineState.Starting) {
            return@onMain
        }
        Log.d(SVC_TAG, "engine pause reason=$reason")
        teardown()
        _engineState.value = EngineState.Paused(reason)
    }

    /**
     * Resumes a paused pipeline.
     */
    fun resume(context: Context, lifecycleOwner: LifecycleOwner) = onMain {
        if (_engineState.value is EngineState.Paused) {
            Log.d(SVC_TAG, "engine resume")
            start(context, lifecycleOwner)
        }
    }

    private fun bindCamera(context: Context, lifecycleOwner: LifecycleOwner, gen: Int) {
        cameraManager.getCameraProviderAsync(
            context = context,
            onReady = { provider ->
                if (gen != generation.get()) return@getCameraProviderAsync
                if (!cameraManager.hasFrontCamera(provider)) {
                    val msg = "Front camera is not available on this device."
                    Log.d(TAG, "onError: $msg")
                    fail(gen, msg)
                    return@getCameraProviderAsync
                }
                cameraProvider = provider
                val preview = Preview.Builder().build()
                pendingSurfaceProvider?.let { preview.surfaceProvider = it }
                previewUseCase = preview

                val bound = cameraManager.bindAnalysis(
                    provider = provider,
                    lifecycleOwner = lifecycleOwner,
                    previewUseCase = preview,
                    analyzer = analyzer,
                    executor = analysisExecutor,
                    onError = { throwable ->
                        val msg = throwable.localizedMessage ?: "Failed to bind camera."
                        Log.d(TAG, "onError: $msg")
                        Log.d(SVC_TAG, "camera bind failure: $msg")
                        fail(gen, msg)
                    }
                )
                if (bound && gen == generation.get()) {
                    Log.d(SVC_TAG, "camera bind success")
                    _engineState.value = EngineState.Running
                }
            },
            onError = { throwable ->
                val msg = throwable.localizedMessage ?: "Failed to initialize camera provider."
                Log.d(TAG, "onError: $msg")
                Log.d(SVC_TAG, "camera provider failure: $msg")
                fail(gen, msg)
            }
        )
    }

    private fun fail(gen: Int, message: String) {
        if (gen != generation.get()) return
        teardown()
        _engineState.value = EngineState.Error(message)
    }

    /**
     * Stops the pipeline: unbinds the camera, closes the helper, marks tracking inactive and
     * resets gestures. Idempotent. When [preserveError] is true an ERROR state is kept.
     */
    fun stop(preserveError: Boolean = false) = onMain {
        Log.d(SVC_TAG, "engine stop")
        teardown()
        val current = _engineState.value
        if (!(preserveError && current is EngineState.Error)) {
            _engineState.value = EngineState.Stopped
        }
    }

    /** Clears an ERROR state back to STOPPED. */
    fun clearError() = onMain {
        if (_engineState.value is EngineState.Error) {
            _engineState.value = EngineState.Stopped
        }
    }

    private fun teardown() {
        generation.incrementAndGet()
        isSwitching = false
        try { cameraProvider?.unbindAll() } catch (e: Exception) {
            Log.d(TAG, "onError: ${e.message}")
        }
        cameraProvider = null
        previewUseCase = null

        analyzer.setHelper(null)
        val helper = activeHelper.getAndSet(null)
        helperLifecycleExecutor.execute {
            try { helper?.close() } catch (_: Exception) {}
        }

        trackingStateHolder.setTrackingActive(false)
        trackingStateHolder.updateFps(0)
        trackingStateHolder.updateResults(
            isHandPresent = false,
            landmarks = emptyList(),
            inferenceTimeMs = 0L
        )
        gestureStateHolder.reset()
        _delegateState.value = DelegateUiState()
    }

    /**
     * Switches between GPU and CPU delegates.
     */
    fun switchDelegate(target: Delegate) = onMain {
        val ds = _delegateState.value
        if (_engineState.value != EngineState.Running || !ds.canToggle || isSwitching) {
            return@onMain
        }
        val appContext = cameraAppContext ?: return@onMain
        val gen = generation.get()
        val switchStartTime = SystemClock.uptimeMillis()

        isSwitching = true
        _delegateState.value = ds.copy(label = "Switching...", canToggle = false)
        analyzer.setHelper(null)

        trackingStateHolder.updateFps(0)
        trackingStateHolder.updateResults(
            isHandPresent = false,
            landmarks = emptyList(),
            inferenceTimeMs = 0L
        )
        gestureStateHolder.reset()

        val oldHelper = activeHelper.get()

        helperLifecycleExecutor.execute {
            oldHelper?.close()
            val (newHelper, label, finalDelegate) = createHelperWithFallback(appContext, target)

            mainHandler.post {
                if (gen != generation.get()) {
                    try { newHelper.close() } catch (_: Exception) {}
                    return@post
                }
                applyDiagnostics(newHelper)
                activeHelper.set(newHelper)
                analyzer.setHelper(newHelper)
                _delegateState.value = DelegateUiState(label, finalDelegate, true)
                isSwitching = false

                val totalMs = SystemClock.uptimeMillis() - switchStartTime
                Log.d(TAG, "switch done total=${totalMs}ms")
            }
        }
    }

    private var cameraAppContext: Context? = null

    /** Attach/detach the UI preview surface. Pass null while the UI is not visible. */
    fun setSurfaceProvider(provider: Preview.SurfaceProvider?) = onMain {
        pendingSurfaceProvider = provider
        previewUseCase?.surfaceProvider = provider
        analyzer.isPreviewVisible = (provider != null)
        if (provider != null) {
            analyzer.resetIdleTimer()
        }
    }

    fun updateOverlaySize(sizePx: String) {
        overlaySizePx = sizePx
        activeHelper.get()?.overlaySizePx = sizePx
    }

    fun updatePreviewInfo(sizePx: String, resolution: String) {
        previewViewSizePx = sizePx
        previewResolution = resolution
        activeHelper.get()?.let {
            it.previewViewSizePx = sizePx
            it.previewResolution = resolution
        }
    }

    private fun applyDiagnostics(helper: HandLandmarkerHelper) {
        helper.overlaySizePx = overlaySizePx
        helper.previewViewSizePx = previewViewSizePx
        helper.previewResolution = previewResolution
    }

    private fun createHelperWithFallback(
        context: Context,
        targetDelegate: Delegate
    ): Triple<HandLandmarkerHelper, String, Delegate> {
        cameraAppContext = context
        return if (targetDelegate == Delegate.GPU) {
            try {
                val helper = HandLandmarkerHelper(context, trackingStateHolder, gestureStateHolder, Delegate.GPU)
                Triple(helper, "GPU", Delegate.GPU)
            } catch (e: Exception) {
                Log.d(TAG, "GPU delegate failed: ${e.message}")
                val fallbackHelper = HandLandmarkerHelper(context, trackingStateHolder, gestureStateHolder, Delegate.CPU)
                Triple(fallbackHelper, "CPU (GPU failed)", Delegate.CPU)
            }
        } else {
            val helper = HandLandmarkerHelper(context, trackingStateHolder, gestureStateHolder, Delegate.CPU)
            Triple(helper, "CPU", Delegate.CPU)
        }
    }
}

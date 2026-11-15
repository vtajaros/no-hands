package com.delata.nohands.ui

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.os.Build
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.view.ViewGroup
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.delata.nohands.action.ActionBridge
import com.delata.nohands.engine.EngineState
import com.delata.nohands.engine.TrackingEngine
import com.delata.nohands.engine.TrackingService
import com.delata.nohands.action.NoHandsAccessibilityService
import com.delata.nohands.camera.CameraAnalyzer
import com.delata.nohands.camera.CameraManager
import com.delata.nohands.gesture.DetectorState
import com.delata.nohands.gesture.GestureDebug
import com.delata.nohands.gesture.GestureStateHolder
import com.delata.nohands.gesture.SwipeDirection
import com.delata.nohands.gesture.SwipeEvent
import com.delata.nohands.vision.HandLandmarkerHelper
import com.delata.nohands.vision.HandOverlay
import com.delata.nohands.vision.TrackingState
import com.delata.nohands.vision.TrackingStateHolder
import com.google.mediapipe.tasks.core.Delegate
import kotlinx.coroutines.delay
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * Main application screen handling camera permission states, error states,
 * hosting the front camera preview, hand tracking overlay, and minimal HUD.
 */
@Composable
fun HomeScreen(
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val activity = context as? Activity

    var hasCameraPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.CAMERA
            ) == PackageManager.PERMISSION_GRANTED
        )
    }

    var permissionRequested by rememberSaveable { mutableStateOf(false) }
    val engineState by TrackingEngine.engineState.collectAsState()

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        hasCameraPermission = isGranted
        permissionRequested = true
    }

    // Auto-request permission on launch if not granted
    LaunchedEffect(Unit) {
        if (!hasCameraPermission) {
            permissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    // Re-check permission when returning to the app (e.g., from settings or background)
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                val granted = ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.CAMERA
                ) == PackageManager.PERMISSION_GRANTED
                hasCameraPermission = granted
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    Surface(
        modifier = modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background
    ) {
        when {
            !hasCameraPermission -> {
                val shouldShowRationale = activity?.let {
                    ActivityCompat.shouldShowRequestPermissionRationale(it, Manifest.permission.CAMERA)
                } ?: false

                val isPermanentlyDenied = permissionRequested && !shouldShowRationale

                PermissionDeniedContent(
                    isPermanentlyDenied = isPermanentlyDenied,
                    onRetry = {
                        permissionLauncher.launch(Manifest.permission.CAMERA)
                    },
                    onOpenSettings = {
                        openAppSettings(context)
                    }
                )
            }

            engineState is EngineState.Error -> {
                CameraErrorContent(
                    errorMessage = (engineState as? EngineState.Error)?.message ?: "Unknown camera error.",
                    onRetry = {
                        TrackingEngine.clearError()
                    }
                )
            }

            else -> {
                CameraPreviewView()
            }
        }
    }
}

/**
 * Front camera preview surface and HUD. The camera + MediaPipe pipeline lives in
 * [TrackingService]/[TrackingEngine]; this composable only attaches its PreviewView to the
 * service's Preview use case while visible and observes engine state.
 */
@Composable
fun CameraPreviewView(
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    val trackingStateHolder = TrackingEngine.trackingStateHolder
    val gestureStateHolder = TrackingEngine.gestureStateHolder
    val engineState by TrackingEngine.engineState.collectAsState()
    val delegateUi by TrackingEngine.delegateState.collectAsState()

    // Gesture feedback and swipe counter state
    var lastSwipeText by remember { mutableStateOf<String?>(null) }
    var swipeCount by remember { mutableStateOf(0) }
    var showSwipeFeedback by remember { mutableStateOf(false) }

    // Accessibility service status, refreshed on ON_RESUME
    var isAccessibilityEnabled by remember {
        mutableStateOf(NoHandsAccessibilityService.instance != null)
    }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                isAccessibilityEnabled = NoHandsAccessibilityService.instance != null
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    // Counter and pill only; actions are dispatched by TrackingService.
    LaunchedEffect(gestureStateHolder.swipeEvents) {
        gestureStateHolder.swipeEvents.collect { event ->
            swipeCount++
            lastSwipeText = if (event.direction == SwipeDirection.UP) "NEXT ▲" else "PREV ▼"
            showSwipeFeedback = true
            delay(600)
            showSwipeFeedback = false
        }
    }

    val mainHandler = remember { Handler(Looper.getMainLooper()) }

    val previewView = remember {
        PreviewView(context).apply {
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
            scaleType = PreviewView.ScaleType.FILL_CENTER
        }
    }

    // Attach the preview surface only while the screen is visible.
    DisposableEffect(lifecycleOwner, previewView) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START,
                Lifecycle.Event.ON_RESUME -> TrackingEngine.setSurfaceProvider(previewView.surfaceProvider)
                Lifecycle.Event.ON_STOP -> TrackingEngine.setSurfaceProvider(null)
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            TrackingEngine.setSurfaceProvider(null)
        }
    }

    // Notification permission (API 33+): requested before starting, never blocks starting.
    var notificationAsked by rememberSaveable { mutableStateOf(false) }
    val notificationLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { _ ->
        TrackingService.start(context)
    }

    val onToggleEngine: () -> Unit = {
        when (engineState) {
            EngineState.Starting, EngineState.Running -> TrackingService.stop(context)
            else -> {
                val needsNotificationPermission = Build.VERSION.SDK_INT >= 33 &&
                    ContextCompat.checkSelfPermission(
                        context,
                        Manifest.permission.POST_NOTIFICATIONS
                    ) != PackageManager.PERMISSION_GRANTED
                if (needsNotificationPermission && !notificationAsked) {
                    notificationAsked = true
                    notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                } else {
                    TrackingService.start(context)
                }
            }
        }
    }

    val onToggleDelegate: () -> Unit = {
        val target = if (delegateUi.activeDelegate == Delegate.CPU) Delegate.GPU else Delegate.CPU
        TrackingEngine.switchDelegate(target)
    }

    val trackingState by trackingStateHolder.state.collectAsState()
    val gestureDebug by gestureStateHolder.debugState.collectAsState()

    Box(modifier = modifier.fillMaxSize()) {
        AndroidView(
            factory = {
                (previewView.parent as? ViewGroup)?.removeView(previewView)
                previewView
            },
            modifier = Modifier
                .fillMaxSize()
                .onSizeChanged { size ->
                    val sizeStr = "${size.width}x${size.height}"
                    val resStr = getPreviewResolution(previewView)
                    TrackingEngine.updatePreviewInfo(sizeStr, resStr)
                }
        )

        // Landmark skeleton overlay with size measurement
        HandOverlay(
            trackingState = trackingState,
            modifier = Modifier
                .fillMaxSize()
                .onSizeChanged { size ->
                    TrackingEngine.updateOverlaySize("${size.width}x${size.height}")
                }
        )

        // Large centered label for swipe feedback (600 ms display with short fade)
        AnimatedVisibility(
            visible = showSwipeFeedback,
            enter = fadeIn(animationSpec = tween(100)),
            exit = fadeOut(animationSpec = tween(200)),
            modifier = Modifier.align(Alignment.Center)
        ) {
            lastSwipeText?.let { text ->
                Surface(
                    shape = RoundedCornerShape(24.dp),
                    color = MaterialTheme.colorScheme.inverseSurface.copy(alpha = 0.85f),
                    shadowElevation = 8.dp,
                    modifier = Modifier.padding(24.dp)
                ) {
                    Text(
                        text = text,
                        style = MaterialTheme.typography.displayMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.inverseOnSurface,
                        modifier = Modifier.padding(horizontal = 32.dp, vertical = 20.dp)
                    )
                }
            }
        }

        // Minimal non-blocking HUD with delegate toggle and gesture metrics
        TrackingHud(
            trackingState = trackingState,
            gestureDebug = gestureDebug,
            swipeCount = swipeCount,
            delegateLabel = delegateUi.label,
            canToggleDelegate = delegateUi.canToggle,
            isAccessibilityEnabled = isAccessibilityEnabled,
            engineState = engineState,
            onToggleDelegate = onToggleDelegate,
            onToggleTracking = onToggleEngine,
            onOpenAccessibilitySettings = {
                context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            },
            onTestSwipeIn5s = {
                mainHandler.postDelayed({
                    ActionBridge.dispatch(
                        SwipeEvent(
                            direction = SwipeDirection.UP,
                            timestampMs = SystemClock.uptimeMillis(),
                            displacement = 1f,
                            peakSpeed = 0f,
                            durationMs = 220L
                        )
                    )
                }, 5000L)
            },
            modifier = Modifier.fillMaxSize()
        )
    }
}

/**
 * Minimal Material 3 HUD overlay.
 * Does not intercept touch events except on interactive chips and buttons.
 */
@Composable
fun TrackingHud(
    trackingState: TrackingState,
    gestureDebug: GestureDebug,
    swipeCount: Int,
    delegateLabel: String,
    canToggleDelegate: Boolean,
    isAccessibilityEnabled: Boolean = false,
    engineState: EngineState? = null,
    onToggleDelegate: () -> Unit,
    onToggleTracking: () -> Unit,
    onOpenAccessibilitySettings: () -> Unit = {},
    onTestSwipeIn5s: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val isDebugBuild = remember(context) {
        (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
    }
    var isDebugVisible by rememberSaveable { mutableStateOf(true) }

    // Highlight swipe counter briefly (300 ms) when swipe count increments
    var swipeHighlighted by remember { mutableStateOf(false) }
    LaunchedEffect(swipeCount) {
        if (swipeCount > 0) {
            swipeHighlighted = true
            delay(300)
            swipeHighlighted = false
        }
    }
    val swipeColor = if (swipeHighlighted) {
        Color(0xFF00E676)
    } else {
        MaterialTheme.colorScheme.primary
    }

    Box(modifier = modifier) {
        // Top status and metrics bar in a Column with two translucent surfaces
        Column(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(top = 16.dp, start = 16.dp, end = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // 1. Main pill (single row, never wraps)
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.75f),
                tonalElevation = 4.dp
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    val statusText = if (!trackingState.isTrackingActive) {
                        "Stopped"
                    } else if (trackingState.isHandPresent) {
                        "Tracking"
                    } else {
                        "Searching..."
                    }

                    val statusColor = if (!trackingState.isTrackingActive) {
                        MaterialTheme.colorScheme.outline
                    } else if (trackingState.isHandPresent) {
                        Color(0xFF00E676)
                    } else {
                        Color(0xFFFFB300)
                    }

                    // Status Chip with fixed min-width and centered text (toggles debug line)
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = statusColor.copy(alpha = 0.2f),
                        contentColor = statusColor,
                        modifier = Modifier
                            .widthIn(min = 96.dp)
                            .clickable { isDebugVisible = !isDebugVisible }
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        ) {
                            Text(
                                text = statusText,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                textAlign = TextAlign.Center,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }

                    // Interactive Delegate Chip ("Loading...", "Switching...", "GPU", "CPU", or "CPU (GPU failed)")
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.secondaryContainer.copy(
                            alpha = if (canToggleDelegate) 0.85f else 0.4f
                        ),
                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = if (canToggleDelegate) {
                            Modifier.clickable(onClick = onToggleDelegate)
                        } else {
                            Modifier
                        }
                    ) {
                        Text(
                            text = delegateLabel,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }

                    // Swipe counter (never allowed to wrap or shrink)
                    Text(
                        text = "Swipes $swipeCount",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = swipeColor,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp)
                    )
                }
            }

            // 2. Debug line (secondary surface directly below, 8.dp gap)
            AnimatedVisibility(
                visible = isDebugVisible,
                enter = fadeIn(animationSpec = tween(150)),
                exit = fadeOut(animationSpec = tween(150))
            ) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.65f),
                    tonalElevation = 2.dp
                ) {
                    val uStr = String.format(Locale.US, "%.2f", gestureDebug.ptU)
                    val poseStr = if (gestureDebug.ptPoseOk) "OK" else "no"
                    Text(
                        text = "FPS ${trackingState.fps} · ${trackingState.inferenceTimeMs} ms · PT ${gestureDebug.ptState} u $uStr pose $poseStr",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
                    )
                }
            }
        }

        // Bottom center controls: debug accessibility row + Start/Stop control button
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (isDebugBuild && isDebugVisible) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.75f),
                    tonalElevation = 2.dp
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "Accessibility: ${if (isAccessibilityEnabled) "ON" else "OFF"}",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = if (isAccessibilityEnabled) Color(0xFF00E676) else Color(0xFFFFB300),
                            maxLines = 1,
                            softWrap = false
                        )
                        OutlinedButton(
                            onClick = onOpenAccessibilitySettings,
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            modifier = Modifier.height(30.dp)
                        ) {
                            Text(
                                text = "Settings",
                                style = MaterialTheme.typography.labelSmall,
                                maxLines = 1
                            )
                        }
                        OutlinedButton(
                            onClick = onTestSwipeIn5s,
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            modifier = Modifier.height(30.dp)
                        ) {
                            Text(
                                text = "Test swipe in 5s",
                                style = MaterialTheme.typography.labelSmall,
                                maxLines = 1
                            )
                        }
                    }
                }
            }

            Button(onClick = onToggleTracking) {
                Text(
                    when (engineState) {
                        EngineState.Starting -> "Starting..."
                        EngineState.Running -> "Stop"
                        EngineState.Stopped, is EngineState.Error -> "Start"
                        null -> if (trackingState.isTrackingActive) "Stop" else "Start"
                    }
                )
            }
        }
    }
}

/**
 * Extracts the Preview resolution from PreviewView's internal implementation if available.
 */
private fun getPreviewResolution(previewView: PreviewView): String {
    return try {
        val field = PreviewView::class.java.getDeclaredField("mImplementation")
        field.isAccessible = true
        val impl = field.get(previewView)
        if (impl != null) {
            var clazz: Class<*>? = impl.javaClass
            var resField: java.lang.reflect.Field? = null
            while (clazz != null && resField == null) {
                try {
                    resField = clazz.getDeclaredField("mResolution")
                } catch (_: NoSuchFieldException) {
                    clazz = clazz.superclass
                }
            }
            if (resField != null) {
                resField.isAccessible = true
                val size = resField.get(impl) as? android.util.Size
                if (size != null) "${size.width}x${size.height}" else "N/A"
            } else {
                "N/A"
            }
        } else {
            "N/A"
        }
    } catch (_: Exception) {
        "N/A"
    }
}

/**
 * UI presented when camera permission is denied.
 */
@Composable
fun PermissionDeniedContent(
    isPermanentlyDenied: Boolean,
    onRetry: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .padding(24.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                text = "Camera Permission Required",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center
            )

            Spacer(modifier = Modifier.height(12.dp))

            Text(
                text = if (isPermanentlyDenied) {
                    "No Hands needs access to your front camera to show the live preview. Permission was denied permanently, please enable it in system settings."
                } else {
                    "No Hands needs access to your front camera to display the live preview."
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )

            Spacer(modifier = Modifier.height(24.dp))

            if (!isPermanentlyDenied) {
                Button(
                    onClick = onRetry,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Grant Permission")
                }

                Spacer(modifier = Modifier.height(8.dp))
            }

            OutlinedButton(
                onClick = onOpenSettings,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Open App Settings")
            }
        }
    }
}

/**
 * UI presented when the front camera is unavailable or an error occurs.
 */
@Composable
fun CameraErrorContent(
    errorMessage: String,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .padding(24.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                text = "Camera Unavailable",
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.error,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center
            )

            Spacer(modifier = Modifier.height(12.dp))

            Text(
                text = errorMessage,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )

            Spacer(modifier = Modifier.height(24.dp))

            Button(
                onClick = onRetry,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Retry")
            }
        }
    }
}

/**
 * Opens the application details page in Android Settings.
 */
private fun openAppSettings(context: Context) {
    val intent = Intent(
        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
        Uri.fromParts("package", context.packageName, null)
    ).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    context.startActivity(intent)
}

@Preview(name = "HUD - Searching (360dp)", widthDp = 360, showBackground = true)
@Composable
private fun TrackingHudSearchingPreview() {
    MaterialTheme {
        TrackingHud(
            trackingState = TrackingState(isTrackingActive = true, isHandPresent = false, fps = 30, inferenceTimeMs = 33),
            gestureDebug = GestureDebug(state = DetectorState.ARMED, windowedDy = 0.12f, speed = 0.45f),
            swipeCount = 0,
            delegateLabel = "GPU",
            canToggleDelegate = true,
            onToggleDelegate = {},
            onToggleTracking = {}
        )
    }
}

@Preview(name = "HUD - Tracking 3-digit Swipes (360dp)", widthDp = 360, showBackground = true)
@Composable
private fun TrackingHudTrackingPreview() {
    MaterialTheme {
        TrackingHud(
            trackingState = TrackingState(isTrackingActive = true, isHandPresent = true, fps = 30, inferenceTimeMs = 28),
            gestureDebug = GestureDebug(state = DetectorState.ARMED, windowedDy = 0.85f, speed = 2.10f),
            swipeCount = 142,
            delegateLabel = "GPU",
            canToggleDelegate = true,
            onToggleDelegate = {},
            onToggleTracking = {}
        )
    }
}

@Preview(name = "HUD - Stopped CPU Fallback (360dp)", widthDp = 360, showBackground = true)
@Composable
private fun TrackingHudStoppedFallbackPreview() {
    MaterialTheme {
        TrackingHud(
            trackingState = TrackingState(isTrackingActive = false, isHandPresent = false, fps = 0, inferenceTimeMs = 0),
            gestureDebug = GestureDebug(state = DetectorState.SETTLING, windowedDy = 0.00f, speed = 0.00f),
            swipeCount = 21,
            delegateLabel = "CPU (GPU failed)",
            canToggleDelegate = true,
            onToggleDelegate = {},
            onToggleTracking = {}
        )
    }
}

@Preview(name = "HUD - Worst Case All Long (360dp)", widthDp = 360, showBackground = true)
@Composable
private fun TrackingHudWorstCasePreview() {
    MaterialTheme {
        TrackingHud(
            trackingState = TrackingState(isTrackingActive = true, isHandPresent = false, fps = 30, inferenceTimeMs = 145),
            gestureDebug = GestureDebug(state = DetectorState.SETTLING, windowedDy = 1.25f, speed = 3.50f),
            swipeCount = 999,
            delegateLabel = "CPU (GPU failed)",
            canToggleDelegate = true,
            onToggleDelegate = {},
            onToggleTracking = {}
        )
    }
}

package com.delata.nohands.ui

import android.view.ViewGroup
import androidx.camera.view.PreviewView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.delata.nohands.engine.EngineState
import com.delata.nohands.engine.TrackingEngine
import com.delata.nohands.engine.TrackingService
import com.delata.nohands.gesture.SwipeDirection
import com.delata.nohands.settings.SettingsRepository
import com.delata.nohands.settings.UserSettings
import com.delata.nohands.vision.HandOverlay
import com.google.mediapipe.tasks.core.Delegate
import kotlinx.coroutines.delay
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Live camera preview + skeleton + finger velocity meter + inline sensitivity calibration screen.
 * Suppresses real Accessibility swipes via [TrackingEngine.isInAppTestMode] while visible.
 */
@Composable
fun CalibrationScreen(
    settings: UserSettings,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    val trackingState by TrackingEngine.trackingStateHolder.state.collectAsState()
    val gestureDebug by TrackingEngine.gestureStateHolder.debugState.collectAsState()
    val engineState by TrackingEngine.engineState.collectAsState()
    val delegateUi by TrackingEngine.delegateState.collectAsState()

    var testSwipeCount by remember { mutableIntStateOf(0) }
    var lastSwipeText by remember { mutableStateOf<String?>(null) }
    var lastSwipeColor by remember { mutableStateOf(NoHandsColors.ActiveGreen) }
    var showSwipeFeedback by remember { mutableStateOf(false) }
    var localDebugVisible by rememberSaveable(settings.showDebugHud) {
        mutableStateOf(settings.showDebugHud)
    }

    // Ensure pipeline is running when entering Calibration
    LaunchedEffect(Unit) {
        when (TrackingEngine.engineState.value) {
            EngineState.Stopped, is EngineState.Error -> TrackingService.start(context)
            is EngineState.Paused -> TrackingService.resume(context)
            EngineState.Starting, EngineState.Running -> Unit
        }
    }

    // Observe test swipe events (Accessibility dispatch is suppressed while isInAppTestMode = true)
    val latestInvert by rememberUpdatedState(settings.invertDirection)
    LaunchedEffect(TrackingEngine.gestureStateHolder.swipeEvents) {
        TrackingEngine.gestureStateHolder.swipeEvents.collect { event ->
            testSwipeCount++
            val mappedDir = if (latestInvert) {
                when (event.direction) {
                    SwipeDirection.UP -> SwipeDirection.DOWN
                    SwipeDirection.DOWN -> SwipeDirection.UP
                }
            } else {
                event.direction
            }
            when (mappedDir) {
                SwipeDirection.UP -> {
                    lastSwipeText = "NEXT ▲"
                    lastSwipeColor = NoHandsColors.ActiveGreen
                }
                SwipeDirection.DOWN -> {
                    lastSwipeText = "PREV ▼"
                    lastSwipeColor = NoHandsColors.Primary
                }
            }
            showSwipeFeedback = true
            delay(650)
            showSwipeFeedback = false
        }
    }

    val previewView = remember {
        PreviewView(context).apply {
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
            scaleType = PreviewView.ScaleType.FILL_CENTER
        }
    }

    DisposableEffect(lifecycleOwner, previewView) {
        TrackingEngine.isInAppTestMode = true
        TrackingEngine.setSurfaceProvider(previewView.surfaceProvider)

        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START,
                Lifecycle.Event.ON_RESUME -> {
                    TrackingEngine.isInAppTestMode = true
                    TrackingEngine.setSurfaceProvider(previewView.surfaceProvider)
                }
                Lifecycle.Event.ON_STOP -> {
                    TrackingEngine.isInAppTestMode = false
                    TrackingEngine.setSurfaceProvider(null)
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            TrackingEngine.isInAppTestMode = false
            TrackingEngine.setSurfaceProvider(null)
        }
    }

    Box(modifier = modifier.fillMaxSize()) {
        AndroidView(
            factory = {
                (previewView.parent as? ViewGroup)?.removeView(previewView)
                previewView
            },
            modifier = Modifier
                .fillMaxSize()
                .onSizeChanged { size ->
                    TrackingEngine.updatePreviewInfo(
                        "${size.width}x${size.height}",
                        getPreviewResolution(previewView)
                    )
                }
        )

        HandOverlay(
            trackingState = trackingState,
            poseReady = gestureDebug.poseReady,
            modifier = Modifier
                .fillMaxSize()
                .onSizeChanged { size ->
                    TrackingEngine.updateOverlaySize("${size.width}x${size.height}")
                }
        )

        // Top Bar & Optional Debug Telemetry
        Column(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(top = 12.dp, start = 14.dp, end = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = NoHandsColors.Background.copy(alpha = 0.78f),
                tonalElevation = 4.dp
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = NoHandsColors.SurfaceElevated,
                        modifier = Modifier.clickable(onClick = onBack)
                    ) {
                        Text(
                            text = "← Back",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = NoHandsColors.TextPrimary,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                        )
                    }

                    val statusText = when {
                        engineState == EngineState.Starting -> "Starting"
                        !trackingState.isTrackingActive -> "Stopped"
                        trackingState.isHandPresent -> "Tracking"
                        else -> "Searching..."
                    }
                    val statusColor = when {
                        !trackingState.isTrackingActive || engineState == EngineState.Starting -> NoHandsColors.TextSecondary
                        trackingState.isHandPresent -> NoHandsColors.ActiveGreen
                        else -> NoHandsColors.WarningAmber
                    }

                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = statusColor.copy(alpha = 0.18f),
                        modifier = Modifier.clickable { localDebugVisible = !localDebugVisible }
                    ) {
                        Text(
                            text = statusText,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = statusColor,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                        )
                    }

                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = NoHandsColors.SurfaceElevated.copy(
                            alpha = if (delegateUi.canToggle) 0.9f else 0.45f
                        ),
                        modifier = if (delegateUi.canToggle) {
                            Modifier.clickable {
                                val target = if (delegateUi.activeDelegate == Delegate.CPU) Delegate.GPU else Delegate.CPU
                                TrackingEngine.switchDelegate(target)
                            }
                        } else {
                            Modifier
                        }
                    ) {
                        Text(
                            text = delegateUi.label,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = NoHandsColors.TextPrimary,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp)
                        )
                    }

                    Text(
                        text = "Test: $testSwipeCount",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = NoHandsColors.Primary,
                        modifier = Modifier.padding(horizontal = 4.dp)
                    )
                }
            }

            AnimatedVisibility(visible = localDebugVisible) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = NoHandsColors.Background.copy(alpha = 0.75f)
                ) {
                    val curlsText = if (gestureDebug.curlsDeg.size >= 4) {
                        String.format(
                            Locale.US,
                            "curls=[%.0f,%.0f,%.0f,%.0f]",
                            gestureDebug.curlsDeg[0],
                            gestureDebug.curlsDeg[1],
                            gestureDebug.curlsDeg[2],
                            gestureDebug.curlsDeg[3]
                        )
                    } else {
                        "curls=2D"
                    }
                    val rejectSuffix = if (gestureDebug.lastRejectReason.isNotEmpty()) {
                        " · rej=${gestureDebug.lastRejectReason}"
                    } else {
                        ""
                    }
                    Text(
                        text = String.format(
                            Locale.US,
                            "FPS %d · %dms · %s · vy=%.2f · %s%s",
                            trackingState.fps,
                            trackingState.inferenceTimeMs,
                            gestureDebug.flickState,
                            gestureDebug.effectiveVy,
                            curlsText,
                            rejectSuffix
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = NoHandsColors.TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp)
                    )
                }
            }
        }

        // Center Animated Swipe Feedback Pill
        AnimatedVisibility(
            visible = showSwipeFeedback,
            enter = fadeIn(animationSpec = tween(90)),
            exit = fadeOut(animationSpec = tween(200)),
            modifier = Modifier.align(Alignment.Center)
        ) {
            lastSwipeText?.let { text ->
                Surface(
                    shape = RoundedCornerShape(24.dp),
                    color = NoHandsColors.Background.copy(alpha = 0.88f),
                    shadowElevation = 8.dp
                ) {
                    Text(
                        text = text,
                        style = MaterialTheme.typography.displaySmall,
                        fontWeight = FontWeight.Bold,
                        color = lastSwipeColor,
                        modifier = Modifier.padding(horizontal = 32.dp, vertical = 18.dp)
                    )
                }
            }
        }

        // Bottom Calibration Panel (Pose hint, bidirectional velocity meter, inline sensitivity)
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = NoHandsColors.Background.copy(alpha = 0.84f),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 16.dp)
                .fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val poseColor = when {
                        !trackingState.isHandPresent -> NoHandsColors.TextSecondary
                        gestureDebug.poseReady -> NoHandsColors.ActiveGreen
                        else -> NoHandsColors.WarningAmber
                    }
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = poseColor.copy(alpha = 0.16f)
                    ) {
                        Text(
                            text = gestureDebug.poseHint,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            color = poseColor,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                        )
                    }

                    Text(
                        text = "Swipes muted here (test mode)",
                        style = MaterialTheme.typography.labelSmall,
                        color = NoHandsColors.TextSecondary
                    )
                }

                // Bidirectional vertical velocity meter
                VelocityMeter(
                    effectiveVy = gestureDebug.effectiveVy,
                    triggerThreshold = gestureDebug.triggerThresholdSpeed
                )

                // Inline Sensitivity Slider
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Sensitivity",
                        style = MaterialTheme.typography.labelLarge,
                        color = NoHandsColors.TextPrimary
                    )
                    Text(
                        text = sensitivityLabel(settings.sensitivity),
                        style = MaterialTheme.typography.labelMedium,
                        color = NoHandsColors.Primary,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                Slider(
                    value = settings.sensitivity,
                    onValueChange = { value ->
                        SettingsRepository.update { it.copy(sensitivity = value) }
                    },
                    valueRange = 0f..1f
                )
            }
        }
    }
}

@Composable
private fun VelocityMeter(
    effectiveVy: Float,
    triggerThreshold: Float
) {
    val maxScale = (triggerThreshold * 1.6f).coerceAtLeast(1f)
    val norm = (effectiveVy / maxScale).coerceIn(-1f, 1f)
    val triggerFrac = (triggerThreshold / maxScale).coerceIn(0f, 1f)

    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "▼ DOWN",
                style = MaterialTheme.typography.labelSmall,
                color = NoHandsColors.Primary
            )
            Text(
                text = String.format(Locale.US, "Velocity %.2f", effectiveVy),
                style = MaterialTheme.typography.labelSmall,
                color = NoHandsColors.TextSecondary
            )
            Text(
                text = "UP ▲",
                style = MaterialTheme.typography.labelSmall,
                color = NoHandsColors.ActiveGreen
            )
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(14.dp)
                .clip(RoundedCornerShape(7.dp))
                .background(NoHandsColors.SurfaceElevated)
        ) {
            // Left half (DOWN = negative vy)
            Box(
                modifier = Modifier
                    .fillMaxWidth(0.5f)
                    .fillMaxHeight()
                    .align(Alignment.CenterStart)
            ) {
                if (norm < 0f) {
                    val frac = abs(norm)
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(frac)
                            .fillMaxHeight()
                            .align(Alignment.CenterEnd)
                            .background(
                                if (frac >= triggerFrac) NoHandsColors.Primary else NoHandsColors.Primary.copy(alpha = 0.5f)
                            )
                    )
                }
            }

            // Right half (UP = positive vy)
            Box(
                modifier = Modifier
                    .fillMaxWidth(0.5f)
                    .fillMaxHeight()
                    .align(Alignment.CenterEnd)
            ) {
                if (norm > 0f) {
                    val frac = norm
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(frac)
                            .fillMaxHeight()
                            .align(Alignment.CenterStart)
                            .background(
                                if (frac >= triggerFrac) NoHandsColors.ActiveGreen else NoHandsColors.ActiveGreen.copy(alpha = 0.5f)
                            )
                    )
                }
            }

            // Center divider
            Box(
                modifier = Modifier
                    .width(2.dp)
                    .fillMaxHeight()
                    .align(Alignment.Center)
                    .background(NoHandsColors.TextSecondary.copy(alpha = 0.6f))
            )
        }
    }
}

internal fun sensitivityLabel(sensitivity: Float): String {
    val pct = (sensitivity * 100f).roundToInt()
    val tier = when {
        sensitivity < 0.33f -> "Strict"
        sensitivity <= 0.67f -> "Balanced"
        else -> "Sensitive"
    }
    return "$tier ($pct%)"
}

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

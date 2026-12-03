package com.delata.nohands.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.delata.nohands.action.NoHandsAccessibilityService
import com.delata.nohands.engine.EngineState
import com.delata.nohands.engine.TrackingEngine
import com.delata.nohands.engine.TrackingService
import com.delata.nohands.settings.SettingsRepository

private enum class AppScreen {
    DASHBOARD,
    CALIBRATION
}

/**
 * Root application UI hosting Dashboard, Test & Calibrate preview, and Settings modal sheet.
 */
@Composable
fun HomeScreen(
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    var currentScreen by rememberSaveable { mutableStateOf(AppScreen.DASHBOARD) }
    var showSettings by rememberSaveable { mutableStateOf(false) }

    var hasCameraPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.CAMERA
            ) == PackageManager.PERMISSION_GRANTED
        )
    }
    var hasNotificationPermission by remember {
        mutableStateOf(
            Build.VERSION.SDK_INT < 33 || ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        )
    }

    val isAccessibilityEnabled by NoHandsAccessibilityService.isConnected.collectAsState()
    val engineState by TrackingEngine.engineState.collectAsState()
    val settings by SettingsRepository.settings.collectAsState()
    val sessionSwipeCount by TrackingEngine.gestureStateHolder.sessionSwipeCount.collectAsState()

    val cameraLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasCameraPermission = granted
    }

    val notificationLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasNotificationPermission = granted
    }

    // Refresh permissions when returning from system Settings
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                hasCameraPermission = ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.CAMERA
                ) == PackageManager.PERMISSION_GRANTED
                hasNotificationPermission = Build.VERSION.SDK_INT < 33 ||
                    ContextCompat.checkSelfPermission(
                        context,
                        Manifest.permission.POST_NOTIFICATIONS
                    ) == PackageManager.PERMISSION_GRANTED
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    if (currentScreen == AppScreen.CALIBRATION) {
        BackHandler {
            currentScreen = AppScreen.DASHBOARD
        }
    }

    NoHandsTheme {
        Surface(
            modifier = modifier.fillMaxSize(),
            color = NoHandsColors.Background
        ) {
            when (currentScreen) {
                AppScreen.DASHBOARD -> {
                    DashboardScreen(
                        engineState = engineState,
                        settings = settings,
                        hasCameraPermission = hasCameraPermission,
                        isAccessibilityEnabled = isAccessibilityEnabled,
                        hasNotificationPermission = hasNotificationPermission,
                        sessionSwipeCount = sessionSwipeCount,
                        onStartOrResume = {
                            if (!hasCameraPermission) {
                                cameraLauncher.launch(Manifest.permission.CAMERA)
                            } else if (engineState is EngineState.Paused) {
                                TrackingService.resume(context)
                            } else {
                                TrackingService.start(context)
                            }
                        },
                        onPause = { TrackingService.pause(context) },
                        onStop = { TrackingService.stop(context) },
                        onClearError = { TrackingEngine.clearError() },
                        onRequestCameraPermission = {
                            cameraLauncher.launch(Manifest.permission.CAMERA)
                        },
                        onOpenAccessibilitySettings = {
                            context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                        },
                        onRequestNotificationPermission = {
                            if (Build.VERSION.SDK_INT >= 33) {
                                notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                            }
                        },
                        onOpenCalibration = {
                            if (hasCameraPermission) {
                                currentScreen = AppScreen.CALIBRATION
                            } else {
                                openAppSettings(context)
                            }
                        },
                        onOpenSettings = { showSettings = true }
                    )
                }

                AppScreen.CALIBRATION -> {
                    CalibrationScreen(
                        settings = settings,
                        onBack = { currentScreen = AppScreen.DASHBOARD }
                    )
                }
            }

            if (showSettings) {
                SettingsSheet(
                    settings = settings,
                    onDismiss = { showSettings = false }
                )
            }
        }
    }
}

private fun openAppSettings(context: Context) {
    val intent = Intent(
        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
        Uri.fromParts("package", context.packageName, null)
    ).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    context.startActivity(intent)
}

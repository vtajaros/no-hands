package com.delata.nohands.engine

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.lifecycleScope
import com.delata.nohands.MainActivity
import com.delata.nohands.R
import com.delata.nohands.action.ActionBridge
import com.delata.nohands.action.HapticHelper
import com.delata.nohands.gesture.SwipeDirection
import com.delata.nohands.settings.SettingsRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Foreground service hosting the camera + MediaPipe + gesture pipeline so it keeps working
 * while other apps are on screen. Handles notification controls, screen-off auto-pause/stop,
 * haptics, direction inversion, and Accessibility action dispatch.
 */
class TrackingService : Service(), LifecycleOwner {

    companion object {
        private const val TAG = "NH_SERVICE"
        private const val CHANNEL_ID = "tracking"
        private const val NOTIFICATION_ID = 1001
        private const val SCREEN_OFF_AUTO_STOP_MS = 15L * 60L * 1000L

        const val ACTION_PAUSE = "com.delata.nohands.action.PAUSE_TRACKING"
        const val ACTION_RESUME = "com.delata.nohands.action.RESUME_TRACKING"
        const val ACTION_STOP = "com.delata.nohands.action.STOP_TRACKING"

        fun start(context: Context) {
            ContextCompat.startForegroundService(
                context,
                Intent(context, TrackingService::class.java)
            )
        }

        fun pause(context: Context) {
            ContextCompat.startForegroundService(
                context,
                Intent(context, TrackingService::class.java).setAction(ACTION_PAUSE)
            )
        }

        fun resume(context: Context) {
            ContextCompat.startForegroundService(
                context,
                Intent(context, TrackingService::class.java).setAction(ACTION_RESUME)
            )
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, TrackingService::class.java))
        }
    }

    private val lifecycleRegistry = LifecycleRegistry(this)
    override val lifecycle: Lifecycle get() = lifecycleRegistry

    private var pipelineStarted = false
    private var isShuttingDown = false
    private val mainHandler = Handler(Looper.getMainLooper())
    private val autoStopRunnable = Runnable {
        Log.d(TAG, "screen-off timeout reached; stopping service")
        shutdown()
    }

    private val screenStateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    mainHandler.removeCallbacks(autoStopRunnable)
                    val settings = SettingsRepository.settings.value
                    val state = TrackingEngine.engineState.value
                    if (settings.autoPauseOnScreenOff &&
                        (state == EngineState.Running || state == EngineState.Starting)
                    ) {
                        TrackingEngine.pause(PauseReason.SCREEN_OFF)
                        mainHandler.postDelayed(autoStopRunnable, SCREEN_OFF_AUTO_STOP_MS)
                    }
                }
                Intent.ACTION_USER_PRESENT -> {
                    mainHandler.removeCallbacks(autoStopRunnable)
                    if (TrackingEngine.engineState.value == EngineState.Paused(PauseReason.SCREEN_OFF)) {
                        TrackingEngine.resume(this@TrackingService, this@TrackingService)
                    }
                }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        SettingsRepository.init(this)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
        createChannel()

        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_USER_PRESENT)
        }
        ContextCompat.registerReceiver(
            this,
            screenStateReceiver,
            filter,
            ContextCompat.RECEIVER_EXPORTED
        )
        Log.d(TAG, "service created")
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                Log.d(TAG, "ACTION_STOP received")
                enterForeground(TrackingEngine.engineState.value)
                shutdown()
                return START_NOT_STICKY
            }
            ACTION_PAUSE -> {
                Log.d(TAG, "ACTION_PAUSE received")
                mainHandler.removeCallbacks(autoStopRunnable)
                enterForeground(EngineState.Paused(PauseReason.USER))
                if (!pipelineStarted) {
                    shutdown()
                } else {
                    TrackingEngine.pause(PauseReason.USER)
                }
                return START_NOT_STICKY
            }
            ACTION_RESUME -> {
                Log.d(TAG, "ACTION_RESUME received")
                mainHandler.removeCallbacks(autoStopRunnable)
                enterForeground(EngineState.Starting)
                val hasCamera = ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) ==
                    PackageManager.PERMISSION_GRANTED
                if (!hasCamera) {
                    shutdown()
                    return START_NOT_STICKY
                }
                if (!pipelineStarted) {
                    startPipeline()
                } else {
                    TrackingEngine.resume(this, this)
                }
                return START_NOT_STICKY
            }
        }

        enterForeground(TrackingEngine.engineState.value)

        val hasCamera = ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED
        if (!hasCamera) {
            Log.d(TAG, "camera permission not granted; stopping service")
            shutdown()
            return START_NOT_STICKY
        }

        if (!pipelineStarted) {
            startPipeline()
        }
        return START_NOT_STICKY
    }

    private fun startPipeline() {
        pipelineStarted = true
        isShuttingDown = false
        Log.d(TAG, "service start")
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_START)
        TrackingEngine.start(this, this)

        lifecycleScope.launch {
            TrackingEngine.gestureStateHolder.swipeEvents.collect { event ->
                val settings = SettingsRepository.settings.value
                val mappedDir = if (settings.invertDirection) {
                    when (event.direction) {
                        SwipeDirection.UP -> SwipeDirection.DOWN
                        SwipeDirection.DOWN -> SwipeDirection.UP
                    }
                } else {
                    event.direction
                }
                if (settings.hapticFeedback) {
                    HapticHelper.performSwipeHaptic(this@TrackingService, mappedDir)
                }
                if (!TrackingEngine.isInAppTestMode) {
                    ActionBridge.dispatch(event.copy(direction = mappedDir))
                }
            }
        }
        lifecycleScope.launch {
            TrackingEngine.engineState.collect { state ->
                Log.d(TAG, "engine state=$state")
                NoHandsTileService.requestListeningState(this@TrackingService)
                if (state is EngineState.Error) {
                    Log.d(TAG, "engine error: ${state.message}; stopping service")
                    shutdown()
                } else if (!isShuttingDown && pipelineStarted) {
                    updateNotification(state)
                }
            }
        }
        lifecycleScope.launch {
            TrackingEngine.trackingStateHolder.state.first { it.fps > 0 }
            Log.d(TAG, "first frame result received")
        }
    }

    override fun onDestroy() {
        Log.d(TAG, "service destroy")
        isShuttingDown = true
        mainHandler.removeCallbacks(autoStopRunnable)
        try {
            unregisterReceiver(screenStateReceiver)
        } catch (_: Exception) {}
        TrackingEngine.stop(preserveError = true)
        NoHandsTileService.requestListeningState(this)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_STOP)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
        super.onDestroy()
    }

    private fun shutdown() {
        isShuttingDown = true
        mainHandler.removeCallbacks(autoStopRunnable)
        TrackingEngine.stop(preserveError = true)
        NoHandsTileService.requestListeningState(this)
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun enterForeground(state: EngineState) {
        val notification = buildNotification(state)
        if (Build.VERSION.SDK_INT >= 30) {
            ServiceCompat.startForeground(
                this,
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun updateNotification(state: EngineState) {
        try {
            val nm = getSystemService(NotificationManager::class.java)
            nm?.notify(NOTIFICATION_ID, buildNotification(state))
        } catch (_: Exception) {}
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Hand tracking",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                setSound(null, null)
                enableVibration(false)
            }
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun buildNotification(state: EngineState): Notification {
        val stopIntent = PendingIntent.getService(
            this,
            0,
            Intent(this, TrackingService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val openIntent = PendingIntent.getActivity(
            this,
            1,
            Intent(this, MainActivity::class.java).addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            ),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val isPaused = state is EngineState.Paused
        val toggleActionIntent = PendingIntent.getService(
            this,
            if (isPaused) 2 else 3,
            Intent(this, TrackingService::class.java).setAction(
                if (isPaused) ACTION_RESUME else ACTION_PAUSE
            ),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val title = if (isPaused) "No Hands is paused" else "No Hands is active"
        val text = when (state) {
            is EngineState.Paused -> if (state.reason == PauseReason.SCREEN_OFF) {
                "Paused while screen was off — tap Resume"
            } else {
                "Tap Resume to continue gesture control"
            }
            else -> "Flick index UP (Next) or DOWN (Prev)"
        }

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(title)
            .setContentText(text)
            .setSmallIcon(R.drawable.ic_nohands_mono)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setSilent(true)
            .setContentIntent(openIntent)
            .addAction(0, if (isPaused) "Resume" else "Pause", toggleActionIntent)
            .addAction(0, "Stop", stopIntent)
            .build()
    }
}

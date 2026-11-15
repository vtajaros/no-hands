package com.delata.nohands.engine

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.lifecycleScope
import com.delata.nohands.MainActivity
import com.delata.nohands.action.ActionBridge
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Foreground service hosting the camera + MediaPipe + gesture pipeline so it keeps working
 * while other apps are on screen. Also the only place that dispatches swipe actions.
 *
 * Implemented as a plain [Service] + [LifecycleOwner] (equivalent to LifecycleService) because the
 * lifecycle-service artifact is not a project dependency.
 */
class TrackingService : Service(), LifecycleOwner {

    companion object {
        private const val TAG = "NH_SERVICE"
        private const val CHANNEL_ID = "tracking"
        private const val NOTIFICATION_ID = 1001
        const val ACTION_STOP = "com.delata.nohands.action.STOP_TRACKING"

        fun start(context: Context) {
            ContextCompat.startForegroundService(
                context,
                Intent(context, TrackingService::class.java)
            )
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, TrackingService::class.java))
        }
    }

    private val lifecycleRegistry = LifecycleRegistry(this)
    override val lifecycle: Lifecycle get() = lifecycleRegistry

    private var pipelineStarted = false

    override fun onCreate() {
        super.onCreate()
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
        createChannel()
        Log.d(TAG, "service created")
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            Log.d(TAG, "ACTION_STOP received")
            // Promote first in case the service was started via startForegroundService.
            enterForeground()
            shutdown()
            return START_NOT_STICKY
        }

        enterForeground()

        val hasCamera = ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED
        if (!hasCamera) {
            Log.d(TAG, "camera permission not granted; stopping service")
            shutdown()
            return START_NOT_STICKY
        }

        if (!pipelineStarted) {
            pipelineStarted = true
            Log.d(TAG, "service start")
            lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_START)
            TrackingEngine.start(this, this)

            lifecycleScope.launch {
                TrackingEngine.gestureStateHolder.swipeEvents.collect { event ->
                    ActionBridge.dispatch(event)
                }
            }
            lifecycleScope.launch {
                TrackingEngine.engineState.collect { state ->
                    Log.d(TAG, "engine state=$state")
                    if (state is EngineState.Error) {
                        Log.d(TAG, "engine error: ${state.message}; stopping service")
                        shutdown()
                    }
                }
            }
            lifecycleScope.launch {
                TrackingEngine.trackingStateHolder.state.first { it.fps > 0 }
                Log.d(TAG, "first frame result received")
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        Log.d(TAG, "service destroy")
        TrackingEngine.stop(preserveError = true)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_STOP)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
        super.onDestroy()
    }

    private fun shutdown() {
        TrackingEngine.stop(preserveError = true)
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun enterForeground() {
        val notification = buildNotification()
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

    private fun buildNotification(): Notification {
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
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("No Hands is active")
            .setContentText("Hand tracking running")
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setSilent(true)
            .setContentIntent(openIntent)
            .addAction(0, "Stop", stopIntent)
            .build()
    }
}

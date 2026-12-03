package com.delata.nohands.engine

import android.Manifest
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import com.delata.nohands.MainActivity

/**
 * Quick Settings Tile for toggling No Hands tracking from the system shade.
 */
@RequiresApi(Build.VERSION_CODES.N)
class NoHandsTileService : TileService() {

    companion object {
        const val EXTRA_AUTO_START = "com.delata.nohands.extra.AUTO_START"

        fun requestListeningState(context: Context) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                try {
                    requestListeningState(
                        context.applicationContext,
                        ComponentName(context.applicationContext, NoHandsTileService::class.java)
                    )
                } catch (_: Exception) {}
            }
        }
    }

    override fun onStartListening() {
        super.onStartListening()
        syncTile()
    }

    override fun onClick() {
        super.onClick()
        val state = TrackingEngine.engineState.value
        when (state) {
            EngineState.Running, EngineState.Starting -> {
                TrackingService.pause(this)
            }
            is EngineState.Paused -> {
                if (Build.VERSION.SDK_INT >= 34) {
                    launchMainForAutoStart()
                } else {
                    TrackingService.resume(this)
                }
            }
            EngineState.Stopped, is EngineState.Error -> {
                val hasCamera = ContextCompat.checkSelfPermission(
                    this,
                    Manifest.permission.CAMERA
                ) == PackageManager.PERMISSION_GRANTED

                if (!hasCamera || Build.VERSION.SDK_INT >= 34) {
                    launchMainForAutoStart()
                } else {
                    TrackingService.start(this)
                }
            }
        }
        syncTile()
    }

    @Suppress("DEPRECATION")
    private fun launchMainForAutoStart() {
        val intent = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            putExtra(EXTRA_AUTO_START, true)
        }
        if (Build.VERSION.SDK_INT >= 34) {
            val pi = PendingIntent.getActivity(
                this,
                100,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            startActivityAndCollapse(pi)
        } else {
            startActivityAndCollapse(intent)
        }
    }

    private fun syncTile() {
        val tile = qsTile ?: return
        val state = TrackingEngine.engineState.value
        tile.label = "No Hands"
        when (state) {
            EngineState.Running, EngineState.Starting -> {
                tile.state = Tile.STATE_ACTIVE
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    tile.subtitle = "Active"
                }
            }
            is EngineState.Paused -> {
                tile.state = Tile.STATE_INACTIVE
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    tile.subtitle = "Paused"
                }
            }
            EngineState.Stopped, is EngineState.Error -> {
                tile.state = Tile.STATE_INACTIVE
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    tile.subtitle = "Off"
                }
            }
        }
        tile.updateTile()
    }
}

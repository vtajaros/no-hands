package com.delata.nohands

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.core.content.ContextCompat
import com.delata.nohands.engine.EngineState
import com.delata.nohands.engine.NoHandsTileService
import com.delata.nohands.engine.TrackingEngine
import com.delata.nohands.engine.TrackingService
import com.delata.nohands.settings.SettingsRepository
import com.delata.nohands.ui.HomeScreen

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        SettingsRepository.init(this)
        handleAutoStartIntent(intent)
        enableEdgeToEdge()
        setContent {
            HomeScreen()
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleAutoStartIntent(intent)
    }

    private fun handleAutoStartIntent(intent: Intent?) {
        if (intent?.getBooleanExtra(NoHandsTileService.EXTRA_AUTO_START, false) != true) {
            return
        }
        intent.removeExtra(NoHandsTileService.EXTRA_AUTO_START)
        val hasCamera = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.CAMERA
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasCamera) return

        when (TrackingEngine.engineState.value) {
            is EngineState.Paused -> TrackingService.resume(this)
            EngineState.Stopped, is EngineState.Error -> TrackingService.start(this)
            EngineState.Starting, EngineState.Running -> Unit
        }
        moveTaskToBack(true)
    }
}

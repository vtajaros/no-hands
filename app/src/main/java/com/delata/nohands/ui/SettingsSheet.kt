package com.delata.nohands.ui

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.delata.nohands.action.ActionBridge
import com.delata.nohands.gesture.SwipeDirection
import com.delata.nohands.gesture.SwipeEvent
import com.delata.nohands.settings.SettingsRepository
import com.delata.nohands.settings.UserSettings
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsSheet(
    settings: UserSettings,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = NoHandsColors.Surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .navigationBarsPadding()
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Settings",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    color = NoHandsColors.TextPrimary
                )
                TextButton(onClick = { SettingsRepository.resetToDefaults() }) {
                    Text("Reset")
                }
            }

            // Sensitivity
            Column {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Flick Sensitivity",
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = NoHandsColors.TextPrimary
                    )
                    Text(
                        text = sensitivityLabel(settings.sensitivity),
                        style = MaterialTheme.typography.bodyMedium,
                        color = NoHandsColors.Primary
                    )
                }
                Text(
                    text = "Higher values react to gentler, smaller finger flicks.",
                    style = MaterialTheme.typography.bodySmall,
                    color = NoHandsColors.TextSecondary
                )
                Slider(
                    value = settings.sensitivity,
                    onValueChange = { valNext ->
                        SettingsRepository.update { it.copy(sensitivity = valNext) }
                    },
                    valueRange = 0f..1f
                )
            }

            // Symmetric Swipe Cooldown
            Column {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Swipe Cooldown",
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = NoHandsColors.TextPrimary
                    )
                    Text(
                        text = "${settings.cooldownMs} ms",
                        style = MaterialTheme.typography.bodyMedium,
                        color = NoHandsColors.Primary
                    )
                }
                Text(
                    text = "Minimum pause between swipes to prevent accidental double-triggers.",
                    style = MaterialTheme.typography.bodySmall,
                    color = NoHandsColors.TextSecondary
                )
                Slider(
                    value = settings.cooldownMs.toFloat(),
                    onValueChange = { msFloat ->
                        val snapped = ((msFloat / 50f).roundToInt() * 50L).coerceIn(300L, 1000L)
                        SettingsRepository.update { it.copy(cooldownMs = snapped) }
                    },
                    valueRange = 300f..1000f
                )
            }

            HorizontalDivider(color = NoHandsColors.Outline)

            SettingSwitchRow(
                title = "Invert Swipe Direction",
                subtitle = "Swap Next and Previous mapping",
                checked = settings.invertDirection,
                onCheckedChange = { checked ->
                    SettingsRepository.update { it.copy(invertDirection = checked) }
                }
            )

            SettingSwitchRow(
                title = "Haptic Feedback",
                subtitle = "Subtle vibration when a flick registers",
                checked = settings.hapticFeedback,
                onCheckedChange = { checked ->
                    SettingsRepository.update { it.copy(hapticFeedback = checked) }
                }
            )

            SettingSwitchRow(
                title = "Adaptive Idle FPS",
                subtitle = "Throttle camera checks when no hand is visible",
                checked = settings.adaptiveIdleFps,
                onCheckedChange = { checked ->
                    SettingsRepository.update { it.copy(adaptiveIdleFps = checked) }
                }
            )

            SettingSwitchRow(
                title = "Auto-Pause on Screen Off",
                subtitle = "Pause camera when locked; auto-stop after 15m",
                checked = settings.autoPauseOnScreenOff,
                onCheckedChange = { checked ->
                    SettingsRepository.update { it.copy(autoPauseOnScreenOff = checked) }
                }
            )

            SettingSwitchRow(
                title = "Auto-Close TikTok Rewards",
                subtitle = "Dismiss the floating gift/rewards badge when TikTok opens",
                checked = settings.autoDismissTikTokRewards,
                onCheckedChange = { checked ->
                    SettingsRepository.update { it.copy(autoDismissTikTokRewards = checked) }
                }
            )

            SettingSwitchRow(
                title = "Show Debug Telemetry",
                subtitle = "Display live FPS, velocity, and curl angles in Test mode",
                checked = settings.showDebugHud,
                onCheckedChange = { checked ->
                    SettingsRepository.update { it.copy(showDebugHud = checked) }
                }
            )

            HorizontalDivider(color = NoHandsColors.Outline)

            OutlinedButton(
                onClick = {
                    Toast.makeText(
                        context,
                        "Switch to TikTok/Reels — swiping in 5s",
                        Toast.LENGTH_SHORT
                    ).show()
                    mainHandler.postDelayed({
                        ActionBridge.dispatch(
                            SwipeEvent(
                                direction = SwipeDirection.UP,
                                timestampMs = SystemClock.uptimeMillis(),
                                displacement = 1f,
                                peakSpeed = 0f,
                                durationMs = 130L
                            )
                        )
                    }, 5000L)
                },
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.dp, NoHandsColors.Outline),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Test Accessibility Swipe in 5s", color = NoHandsColors.TextPrimary)
            }

            Spacer(modifier = Modifier.height(4.dp))
        }
    }
}

@Composable
private fun SettingSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                color = NoHandsColors.TextPrimary
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = NoHandsColors.TextSecondary
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange
        )
    }
}

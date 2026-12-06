package com.delata.nohands.ui

import android.os.Build
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.delata.nohands.R
import com.delata.nohands.engine.EngineState
import com.delata.nohands.engine.PauseReason
import com.delata.nohands.settings.UserSettings

@Composable
fun DashboardScreen(
    engineState: EngineState,
    settings: UserSettings,
    hasCameraPermission: Boolean,
    isAccessibilityEnabled: Boolean,
    hasNotificationPermission: Boolean,
    sessionSwipeCount: Int,
    onStartOrResume: () -> Unit,
    onPause: () -> Unit,
    onStop: () -> Unit,
    onClearError: () -> Unit,
    onRequestCameraPermission: () -> Unit,
    onOpenAccessibilitySettings: () -> Unit,
    onRequestNotificationPermission: () -> Unit,
    onOpenCalibration: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier
) {
    val setupReady = hasCameraPermission && isAccessibilityEnabled
    var checklistExpanded by rememberSaveable { mutableStateOf(false) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(NoHandsColors.Background)
            .statusBarsPadding()
            .navigationBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // Header
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Surface(
                    shape = CircleShape,
                    color = NoHandsColors.Surface,
                    border = BorderStroke(1.dp, NoHandsColors.Outline),
                    modifier = Modifier.size(44.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Image(
                            painter = painterResource(id = R.drawable.ic_nohands_logo),
                            contentDescription = "No Hands logo",
                            modifier = Modifier.size(34.dp)
                        )
                    }
                }
                Column {
                    Text(
                        text = "No Hands",
                        style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.Bold,
                        color = NoHandsColors.TextPrimary
                    )
                    Text(
                        text = "Touch-free video feed control",
                        style = MaterialTheme.typography.bodySmall,
                        color = NoHandsColors.TextSecondary
                    )
                }
            }
            OutlinedButton(
                onClick = onOpenSettings,
                shape = RoundedCornerShape(14.dp),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                border = BorderStroke(1.dp, NoHandsColors.Outline)
            ) {
                Text("Settings", color = NoHandsColors.TextPrimary)
            }
        }

        // Hero Control Card
        HeroControlCard(
            engineState = engineState,
            hasCameraPermission = hasCameraPermission,
            sessionSwipeCount = sessionSwipeCount,
            onStartOrResume = onStartOrResume,
            onPause = onPause,
            onStop = onStop,
            onClearError = onClearError
        )

        // Setup Checklist Card
        SetupChecklistCard(
            setupReady = setupReady,
            expanded = checklistExpanded || !setupReady,
            onToggleExpand = { checklistExpanded = !checklistExpanded },
            hasCameraPermission = hasCameraPermission,
            isAccessibilityEnabled = isAccessibilityEnabled,
            hasNotificationPermission = hasNotificationPermission,
            onRequestCamera = onRequestCameraPermission,
            onOpenAccessibility = onOpenAccessibilitySettings,
            onRequestNotification = onRequestNotificationPermission
        )

        // Gesture Guide Card
        GestureGuideCard(
            invertDirection = settings.invertDirection
        )

        // Test & Calibrate Entry Card
        Card(
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = NoHandsColors.Surface),
            border = BorderStroke(1.dp, NoHandsColors.Outline),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(18.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                    Text(
                        text = "Test & Calibrate",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = NoHandsColors.TextPrimary
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = if (hasCameraPermission) {
                            "Preview live hand landmarks, finger velocity meter, and tune sensitivity."
                        } else {
                            "Grant camera permission above to preview and calibrate."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = NoHandsColors.TextSecondary
                    )
                }
                Button(
                    onClick = onOpenCalibration,
                    enabled = hasCameraPermission,
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Text("Open")
                }
            }
        }
    }
}

@Composable
private fun HeroControlCard(
    engineState: EngineState,
    hasCameraPermission: Boolean,
    sessionSwipeCount: Int,
    onStartOrResume: () -> Unit,
    onPause: () -> Unit,
    onStop: () -> Unit,
    onClearError: () -> Unit
) {
    val (badgeLabel, badgeColor) = when (engineState) {
        EngineState.Running -> "Active" to NoHandsColors.ActiveGreen
        EngineState.Starting -> "Starting..." to NoHandsColors.Primary
        is EngineState.Paused -> "Paused" to NoHandsColors.WarningAmber
        EngineState.Stopped -> "Off" to NoHandsColors.TextSecondary
        is EngineState.Error -> "Error" to NoHandsColors.ErrorRed
    }

    val subtitle = when (engineState) {
        EngineState.Running -> "Ready — switch to TikTok, Reels, or Shorts."
        EngineState.Starting -> "Warming up front camera and hand tracker..."
        is EngineState.Paused -> if (engineState.reason == PauseReason.SCREEN_OFF) {
            "Paused automatically when screen turned off."
        } else {
            "Camera paused to save battery. Tap Resume anytime."
        }
        EngineState.Stopped -> if (hasCameraPermission) {
            "Start tracking, then open your favorite video app."
        } else {
            "Complete the setup checklist below to get started."
        }
        is EngineState.Error -> engineState.message
    }

    Card(
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = NoHandsColors.Surface),
        border = BorderStroke(
            width = 1.dp,
            color = if (engineState == EngineState.Running) {
                NoHandsColors.ActiveGreen.copy(alpha = 0.45f)
            } else {
                NoHandsColors.Outline
            }
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = badgeColor.copy(alpha = 0.16f)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(badgeColor)
                        )
                        Text(
                            text = badgeLabel,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            color = badgeColor
                        )
                    }
                }

                if (sessionSwipeCount > 0 || engineState == EngineState.Running || engineState is EngineState.Paused) {
                    Text(
                        text = "Swipes: $sessionSwipeCount",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = NoHandsColors.TextSecondary
                    )
                }
            }

            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = if (engineState is EngineState.Error) NoHandsColors.ErrorRed else NoHandsColors.TextSecondary
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                when (engineState) {
                    EngineState.Running -> {
                        Button(
                            onClick = onPause,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = NoHandsColors.WarningAmber,
                                contentColor = Color(0xFF1A1200)
                            ),
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(50.dp)
                        ) {
                            Text("Pause", fontWeight = FontWeight.Bold)
                        }
                        OutlinedButton(
                            onClick = onStop,
                            shape = RoundedCornerShape(16.dp),
                            border = BorderStroke(1.dp, NoHandsColors.Outline),
                            modifier = Modifier.height(50.dp)
                        ) {
                            Text("Stop", color = NoHandsColors.TextPrimary)
                        }
                    }

                    EngineState.Starting -> {
                        Button(
                            onClick = {},
                            enabled = false,
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(50.dp)
                        ) {
                            Text("Starting...")
                        }
                        OutlinedButton(
                            onClick = onStop,
                            shape = RoundedCornerShape(16.dp),
                            border = BorderStroke(1.dp, NoHandsColors.Outline),
                            modifier = Modifier.height(50.dp)
                        ) {
                            Text("Stop", color = NoHandsColors.TextPrimary)
                        }
                    }

                    is EngineState.Paused -> {
                        Button(
                            onClick = onStartOrResume,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = NoHandsColors.ActiveGreen,
                                contentColor = Color(0xFF032111)
                            ),
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(50.dp)
                        ) {
                            Text("Resume", fontWeight = FontWeight.Bold)
                        }
                        OutlinedButton(
                            onClick = onStop,
                            shape = RoundedCornerShape(16.dp),
                            border = BorderStroke(1.dp, NoHandsColors.Outline),
                            modifier = Modifier.height(50.dp)
                        ) {
                            Text("Stop", color = NoHandsColors.TextPrimary)
                        }
                    }

                    is EngineState.Error -> {
                        Button(
                            onClick = onClearError,
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(50.dp)
                        ) {
                            Text("Dismiss Error", fontWeight = FontWeight.Bold)
                        }
                    }

                    EngineState.Stopped -> {
                        Button(
                            onClick = onStartOrResume,
                            enabled = hasCameraPermission,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = NoHandsColors.ActiveGreen,
                                contentColor = Color(0xFF032111)
                            ),
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(52.dp)
                        ) {
                            Text("Start No Hands", fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SetupChecklistCard(
    setupReady: Boolean,
    expanded: Boolean,
    onToggleExpand: () -> Unit,
    hasCameraPermission: Boolean,
    isAccessibilityEnabled: Boolean,
    hasNotificationPermission: Boolean,
    onRequestCamera: () -> Unit,
    onOpenAccessibility: () -> Unit,
    onRequestNotification: () -> Unit
) {
    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = NoHandsColors.Surface),
        border = BorderStroke(
            1.dp,
            if (setupReady) NoHandsColors.ActiveGreen.copy(alpha = 0.35f) else NoHandsColors.WarningAmber.copy(alpha = 0.4f)
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(18.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(enabled = setupReady, onClick = onToggleExpand),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(10.dp)
                            .clip(CircleShape)
                            .background(if (setupReady) NoHandsColors.ActiveGreen else NoHandsColors.WarningAmber)
                    )
                    Text(
                        text = if (setupReady) "Setup complete" else "Setup required",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = NoHandsColors.TextPrimary
                    )
                }
                if (setupReady) {
                    Text(
                        text = if (expanded) "Hide" else "Show",
                        style = MaterialTheme.typography.labelMedium,
                        color = NoHandsColors.Primary
                    )
                }
            }

            AnimatedVisibility(visible = expanded) {
                Column(
                    modifier = Modifier.padding(top = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    ChecklistRow(
                        title = "Front Camera",
                        subtitle = if (hasCameraPermission) "Granted" else "Required to track your index finger",
                        isDone = hasCameraPermission,
                        actionLabel = "Grant",
                        onAction = onRequestCamera
                    )
                    ChecklistRow(
                        title = "Accessibility Service",
                        subtitle = if (isAccessibilityEnabled) {
                            "Enabled — can swipe other apps"
                        } else {
                            "Required to swipe TikTok, Reels & Shorts"
                        },
                        isDone = isAccessibilityEnabled,
                        actionLabel = "Enable",
                        onAction = onOpenAccessibility
                    )
                    if (Build.VERSION.SDK_INT >= 33) {
                        ChecklistRow(
                            title = "Notifications",
                            subtitle = if (hasNotificationPermission) {
                                "Granted — shows Pause/Stop controls"
                            } else {
                                "Optional — lets you Pause/Stop from shade"
                            },
                            isDone = hasNotificationPermission,
                            actionLabel = "Allow",
                            onAction = onRequestNotification
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ChecklistRow(
    title: String,
    subtitle: String,
    isDone: Boolean,
    actionLabel: String,
    onAction: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = NoHandsColors.SurfaceElevated
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = NoHandsColors.TextPrimary
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (isDone) NoHandsColors.ActiveGreen else NoHandsColors.TextSecondary
                )
            }
            if (isDone) {
                Text(
                    text = "Ready",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = NoHandsColors.ActiveGreen
                )
            } else {
                TextButton(onClick = onAction) {
                    Text(actionLabel, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
private fun GestureGuideCard(
    invertDirection: Boolean
) {
    val upAction = if (invertDirection) "Previous Video" else "Next Video"
    val downAction = if (invertDirection) "Next Video" else "Previous Video"

    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = NoHandsColors.Surface),
        border = BorderStroke(1.dp, NoHandsColors.Outline),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "How to Flick",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = NoHandsColors.TextPrimary
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                GestureTile(
                    arrow = "▲",
                    title = "Flick Index UP",
                    action = upAction,
                    accent = NoHandsColors.ActiveGreen,
                    modifier = Modifier.weight(1f)
                )
                GestureTile(
                    arrow = "▼",
                    title = "Flick Index DOWN",
                    action = downAction,
                    accent = NoHandsColors.Primary,
                    modifier = Modifier.weight(1f)
                )
            }

            Text(
                text = "Tip: Keep your wrist relaxed, tuck your middle/ring/pinky fingers, and flick your index finger briskly.",
                style = MaterialTheme.typography.bodySmall,
                color = NoHandsColors.TextSecondary
            )
        }
    }
}

@Composable
private fun GestureTile(
    arrow: String,
    title: String,
    action: String,
    accent: Color,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = NoHandsColors.SurfaceElevated,
        modifier = modifier
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = arrow,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = accent
            )
            Text(
                text = title,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = NoHandsColors.TextPrimary
            )
            Text(
                text = action,
                style = MaterialTheme.typography.bodySmall,
                color = NoHandsColors.TextSecondary
            )
        }
    }
}

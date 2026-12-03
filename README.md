# No Hands

**No Hands** is a touch-free gesture navigation app for Android built for short-form vertical video feeds (TikTok, Instagram Reels, YouTube Shorts). It uses the front-facing camera with [Google MediaPipe Tasks Vision](https://developers.google.com/mediapipe/solutions/vision/hand_landmarker) and [Android Jetpack CameraX](https://developer.android.com/training/camerax) to detect close-up index-finger flicks (`UP` = Next, `DOWN` = Previous) and dispatches cross-app swipes via an Android `AccessibilityService`.

---

## Features

### Finger-Flick Gesture Recognition (`IndexFlickDetector`)
- **Close-Up Index Tracking**: Tracks a hand-scale-normalized blend of index fingertip (`tip 8`) and wrist-relative fingertip velocity in aspect-corrected coordinates, tuned for minimal wrist motion at 15–35 cm viewing distance.
- **3D Joint-Angle Pose Gating**: Computes 3D finger curl angles from MediaPipe `worldLandmarks` (with a 2D landmark-ratio fallback) so open-palm waves, closed fists, and rigid whole-arm lifts are rejected.
- **Resting-Anchor Net Displacement & Finger-Dominance Gate**: Tracks a resting starting anchor before each flick and computes net start-to-end displacement, requiring finger-relative motion (`minFingerDominance`) and vertical dominance (`verticalDominance`) so whole-hand repositions and sideways waves are rejected.
- **Symmetric Impulse Arbiter & Return Suppression**: Uses a `PendingStroke` confirmation window (`confirmWindowMs`) to discard gentle wind-ups before a stronger opposite flick, plus symmetric `cooldownMs` and settle gating so returning your finger to rest never double-fires or triggers the opposite swipe.
- **Hand-Loss Bridging**: Tolerates brief tracking dropouts (`handLostGraceMs`) without resetting mid-gesture.

### Background Service, Power & Controls
- **Foreground Tracking Service (`TrackingService`)**: Keeps tracking active across apps with persistent notification controls (**Pause** / **Resume** / **Stop**).
- **Quick Settings Tile (`NoHandsTileService`)**: Toggle or pause/resume No Hands directly from Android's Quick Settings shade.
- **Adaptive Idle FPS**: Automatically throttles camera frame submission (~8–9 fps) after 4 seconds without a hand while running in the background, waking immediately on hand appearance.
- **Screen-Off Auto-Pause**: Pauses camera tracking when the screen locks, resumes on unlock, and automatically stops after 15 minutes with the screen off.
- **Cross-App Reels/TikTok/Shorts Swipes (`NoHandsAccessibilityService`)**: Queries physical screen bounds via `WindowManager` and dispatches crisp `140 ms` vertical flings (`78% -> 12%` height for `UP`, `22% -> 82%` for `DOWN` at `45%` width) to clear pager snap thresholds without triggering pull-to-refresh.
- **Haptic Confirmation**: Distinct subtle vibration feedback for `UP` (Next) and `DOWN` (Prev) swipes.

---

## Recent Changes (since `2287c3c`)

- **New `IndexFlickDetector` Engine**: Replaced legacy `MotionDetector`, `PointingSwipeDetector`, and `FingerFlickDetector` with a pure-Kotlin index-finger vertical flick detector featuring resting-anchor net displacement, finger-dominance gating, symmetric `PendingStroke` wind-up arbitration, and 29 unit tests.
- **Full Material 3 UI & Live Calibration**: Added `DashboardScreen`, `CalibrationScreen` (live skeleton overlay, velocity meter, inline sensitivity slider), `SettingsSheet`, and `NoHandsTheme`.
- **Background Service & Power Management**: Added foreground `TrackingService` with notification controls, `NoHandsTileService` Quick Settings tile, adaptive idle FPS, screen-off auto-pause/auto-stop, `SettingsRepository`, and `HapticHelper`.
- **Instagram Reels & TikTok Swipe Tuning**: Updated `NoHandsAccessibilityService` to use physical `WindowManager` display bounds and `140 ms` vertical flings.

### In-App Experience
- **Dashboard (`DashboardScreen`)**: Start/Pause/Resume/Stop controls, reactive setup checklist (Camera, Accessibility Service, Notifications), gesture guide, and session swipe counter.
- **Test & Calibrate (`CalibrationScreen`)**: Live front-camera skeleton overlay (highlighting the index finger when pose-ready), bidirectional vertical velocity meter, animated swipe feedback pill, GPU/CPU delegate toggle, and inline sensitivity slider. Real Accessibility swipes are muted while calibrating.
- **Settings (`SettingsSheet`)**: Configurable sensitivity, return-stroke lockout duration, direction inversion, haptics, adaptive idle FPS, screen-off auto-pause, debug telemetry toggle, and a 5-second Accessibility test swipe button.

---

## Architecture & Code Layout

```
app/src/main/java/com/delata/nohands/
├── MainActivity.kt                  # Entry point, settings init, Quick Settings auto-start
├── action/
│   ├── ActionBridge.kt              # Bridges SwipeEvents to NoHandsAccessibilityService
│   ├── HapticHelper.kt              # Direction-distinct vibration feedback
│   └── NoHandsAccessibilityService.kt # Cross-app vertical swipe dispatch & connection state
├── camera/
│   ├── CameraAnalyzer.kt            # Upright mirrored bitmap conversion + adaptive idle FPS
│   └── CameraManager.kt             # CameraX front-camera binding
├── engine/
│   ├── TrackingEngine.kt            # Camera + MediaPipe + gesture pipeline coordinator
│   ├── TrackingService.kt           # Foreground service, notification controls, screen-off lifecycle
│   └── NoHandsTileService.kt        # Quick Settings tile
├── gesture/
│   ├── GestureTypes.kt              # SwipeDirection, SwipeEvent, DetectorState, GestureDebug
│   ├── IndexFlickConfig.kt          # Tunable thresholds for IndexFlickDetector
│   ├── IndexFlickDetector.kt        # Pure Kotlin index-finger vertical flick detector
│   └── GestureState.kt              # StateFlow/SharedFlow holder for events, debug, & count
├── settings/
│   ├── UserSettings.kt              # User settings model & sensitivity-to-config mapping
│   └── SettingsRepository.kt        # SharedPreferences persistence & live engine updates
├── ui/
│   ├── NoHandsTheme.kt              # High-contrast dark Material 3 palette
│   ├── HomeScreen.kt                # Root navigation & runtime permission flow
│   ├── DashboardScreen.kt           # Main control hub & setup checklist
│   ├── CalibrationScreen.kt         # Live preview, velocity meter, & sensitivity tuning
│   └── SettingsSheet.kt             # Modal settings sheet
└── vision/
    ├── HandLandmarkerHelper.kt      # MediaPipe HandLandmarker LIVE_STREAM wrapper (GPU/CPU)
    ├── HandOverlay.kt               # Compose Canvas skeleton overlay with index highlight
    └── TrackingState.kt             # Thread-safe tracking metrics StateFlow
```

---

## Build & Test

1. **Run unit tests**:
   ```bash
   ./gradlew testDebugUnitTest
   ```
2. **Assemble debug APK**:
   ```bash
   ./gradlew assembleDebug
   ```
3. **Install on connected device**:
   ```bash
   ./gradlew installDebug
   ```

---

## License

Licensed under the Apache License, Version 2.0.

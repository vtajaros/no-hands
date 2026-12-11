<p align="center">
  <img src="assets/nohands-icon.png" alt="No Hands Icon" width="128" />
</p>

# No Hands

**No Hands** is a touch-free gesture navigation app for Android built for short-form vertical video feeds (TikTok, TikTok Lite, Instagram Reels, YouTube Shorts). It uses the front-facing camera with [Google MediaPipe Tasks Vision](https://developers.google.com/mediapipe/solutions/vision/hand_landmarker) and [Android Jetpack CameraX](https://developer.android.com/training/camerax) to detect close-up index-finger flicks (`UP` = Next, `DOWN` = Previous) and dispatches cross-app swipes via an Android `AccessibilityService`.

This app was made because I needed to scroll TikTok or Reels while eating.

---

## Minimum Requirements

To install and run **No Hands** (or sideload the APK), your device needs:

- **Android Version**: **Android 7.0 (Nougat, API 24)** or higher (`targetSdk 36`).
- **Camera**: Working **front-facing camera** (requests `320×240` analysis frames via CameraX).
- **Architecture**: `arm64-v8a`, `armeabi-v7a`, `x86`, or `x86_64`.
- **Graphics / Compute**: OpenGL ES GPU support for MediaPipe HandLandmarker (includes a **CPU delegate** fallback in *Test & Calibrate* if GPU acceleration is unavailable).
- **Storage**: ~60 MB for the debug APK, plus space for installation.
- **Permissions & System Services**:
  - **Camera** (`CAMERA`) for hand tracking.
  - **Accessibility Service** (`NoHandsAccessibilityService`) to dispatch cross-app swipes.
  - **Notifications** (`POST_NOTIFICATIONS` on Android 13+) for persistent foreground service controls (**Pause** / **Resume** / **Stop**).
  - **Install unknown apps** enabled on your device if sideloading the `.apk` directly.
- **Optional**: Vibration motor for haptic swipe confirmation.

---

## Features

### Finger-Flick Gesture Recognition (`IndexFlickDetector`)
- **Close-Up Index Tracking**: Tracks a hand-scale-normalized blend of index fingertip (`tip 8`) and wrist-relative fingertip velocity in aspect-corrected coordinates, tuned for relaxed index flicks with natural wrist follow-through at 15–35 cm viewing distance.
- **3D Joint-Angle Pose Gating**: Computes 3D finger curl angles from MediaPipe `worldLandmarks` (with a 2D landmark-ratio fallback) so open-palm waves, closed fists, and rigid whole-arm lifts are rejected.
- **Resting-Anchor Net Displacement & Finger-Dominance Gate**: Tracks a resting starting anchor before each flick (`restAnchorMaxAgeMs = 300 ms`) and computes net start-to-end displacement, requiring finger-relative motion (`minFingerDominance`) and vertical dominance (`verticalDominance`) so whole-hand repositions and sideways waves are rejected.
- **Next-Favored Emit-First & Soft Post-UP Return Guard**: Non-reversed `UP` flicks emit immediately (`0 ms` confirmation delay), while reversed `UP` strokes and `DOWN` strokes use asymmetric `PendingStroke` arbitration (`confirmWindowMs = 220 ms`) so rapid intentional `DOWN` flicks override a moderate reset-`UP` without ever letting normal downward returns flip `UP` into `DOWN`. A soft `1200 ms` post-`UP` return guard absorbs delayed relax-downs while allowing sharp deliberate `DOWN` flicks.
- **Hand-Loss Bridging**: Tolerates brief tracking dropouts (`handLostGraceMs`) without resetting mid-gesture.

### Background Service, Power & Controls
- **Foreground Tracking Service (`TrackingService`)**: Keeps tracking active across apps with persistent notification controls (**Pause** / **Resume** / **Stop**).
- **Quick Settings Tile (`NoHandsTileService`)**: Toggle or pause/resume No Hands directly from Android's Quick Settings shade.
- **Low-Overhead Camera & GPU Pacing (`CameraAnalyzer` & `CameraManager`)**: Requests native `320×240` front-camera analysis frames, reuses a bounded `Bitmap` pool (`ArrayBlockingQueue`) with cached rotation/mirror `Matrix` (eliminating per-frame native allocation churn), drops frames when MediaPipe has `>= 2` pending inferences, caps active background tracking at **~15 fps**, and throttles idle polling after 2.5 s without a hand to **~4.5 fps**.
- **Screen-Off Auto-Pause**: Pauses camera tracking when the screen locks, resumes on unlock, and automatically stops after 15 minutes with the screen off.
- **TikTok & TikTok Lite Swipe Tuning + Rewards Auto-Closer (`NoHandsAccessibilityService`)**: Queries physical screen bounds via `WindowManager` and dispatches crisp `220 ms` center-canvas vertical flings (`68% -> 22%` height for `UP`, `28% -> 74%` for `DOWN` at `50%` width). Includes an optional **Auto-Close TikTok Rewards** toggle that dismisses the floating gift/rewards pendant (`touchpoint_normal_pendant`) within a 15-second session window upon opening TikTok or TikTok Lite (`com.ss.android.ugc.trill`, `com.zhiliaoapp.musically`, `com.zhiliaoapp.musically.go`, `com.ss.android.ugc.trill.go`), with zero UI-tree traversal while scrolling.
- **Haptic Confirmation**: Distinct subtle vibration feedback for `UP` (Next) and `DOWN` (Prev) swipes.

---

## Recent Changes

- **TikTok-First Gesture Tuning**: Re-calibrated `IndexFlickDetector` and `UserSettings` for close-up relaxed index flicks, added Next-favored emit-first `UP` detection, asymmetric reversal arbitration (fixing rapid `UP -> DOWN` loops), and a soft post-`UP` return guard (`40` unit tests across `IndexFlickDetectorTest` and `TikTokRewardsMatcherTest`).
- **CPU / GPU / Memory Optimization**: Lowered CameraX analysis resolution to native `320×240`, added reusable `Bitmap` pooling in `CameraAnalyzer` + `HandLandmarkerHelper` release callbacks, added pending-frame backpressure, and capped background FPS (~15 fps active / ~4.5 fps idle) to free GPU headroom for video playback.
- **TikTok & TikTok Lite Optimization**: Tuned `NoHandsAccessibilityService` swipes to `220 ms` center-canvas flings (`50%` width, `68% <-> 22%`), added **Auto-Close TikTok Rewards** (`autoDismissTikTokRewards`) with 15-second session-scoped checking, and added TikTok Lite support.
- **House Gardener–Inspired Heraldic Icon**: Redesigned the app launcher icon (Adaptive + `mipmap-*dpi` legacy PNGs), monochrome notification/Quick Settings tile icon (`ic_nohands_mono`), Dashboard header badge (`ic_nohands_logo`), and saved master copies in [`assets/nohands-icon.svg`](assets/nohands-icon.svg) and [`assets/nohands-icon.png`](assets/nohands-icon.png).

### In-App Experience
- **Dashboard (`DashboardScreen`)**: Start/Pause/Resume/Stop controls, reactive setup checklist (Camera, Accessibility Service, Notifications), gesture guide, and session swipe counter.
- **Test & Calibrate (`CalibrationScreen`)**: Live front-camera skeleton overlay (highlighting the index finger when pose-ready), bidirectional vertical velocity meter, animated swipe feedback pill, GPU/CPU delegate toggle, and inline sensitivity slider. Real Accessibility swipes are muted while calibrating.
- **Settings (`SettingsSheet`)**: Configurable sensitivity, return-stroke lockout duration, direction inversion, haptics, adaptive idle FPS, screen-off auto-pause, Auto-Close TikTok Rewards toggle, debug telemetry toggle, and a 5-second Accessibility test swipe button.

---

## Architecture & Code Layout

```
assets/
├── nohands-icon.svg                 # Master House Gardener-inspired vector emblem
└── nohands-icon.png                 # 1024x1024 rendered emblem

app/src/main/java/com/delata/nohands/
├── MainActivity.kt                  # Entry point, settings init, Quick Settings auto-start
├── action/
│   ├── ActionBridge.kt              # Bridges SwipeEvents to NoHandsAccessibilityService
│   ├── HapticHelper.kt              # Direction-distinct vibration feedback
│   └── NoHandsAccessibilityService.kt # Cross-app vertical swipe dispatch & TikTok rewards auto-closer
├── camera/
│   ├── CameraAnalyzer.kt            # Pooled upright mirrored bitmap conversion + FPS pacing
│   └── CameraManager.kt             # CameraX front-camera binding (native 320x240 analysis)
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

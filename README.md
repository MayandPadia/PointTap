# PointTap

Operate your Android phone with your index finger in front of the front camera—no screen touch needed. Built for wet, dirty, or busy hands, or whenever touch is difficult.

## Milestone status

- [x] **Milestone 1** — Camera preview with hand landmarks
- [x] **Milestone 2** — Simultaneous dual-hand + face detection, One Euro smoothed cursor, and 4-dot calibration
- [x] **Milestone 3** — Gesture state machine (unit tested), hold-to-tap dwell arc + ripple, and Practice screen (tap 5, scroll list, drag card) (current)
- [ ] **Milestone 4** — System-wide tap via Accessibility Service (`dispatchGesture`, `canRetrieveWindowContent=false`), `TYPE_ACCESSIBILITY_OVERLAY`, foreground camera service with Stop notification button, and onboarding permissions disclosure
- [ ] **Milestone 5** — Floating 2×4 dock, scroll & swipe anchor mode, drag-and-drop, Welcome/Home/Settings screens, pause/resume badge (1.5 s hold), sound & vibration, and final polish

## Architecture

Multi-module Gradle project targeting Android 17 (API 37, minSdk 26):

| Module | Purpose |
| --- | --- |
| `:core` | Pure Kotlin models (`DetectedHand`, `FaceMeshData`, `CalibrationProfile`, `CalibrationMapper` homography, `PointerTuning`, `GestureState`) |
| `:tracking` | CameraX front-camera stream, pooled zero-GC mirrored bitmaps, concurrent MediaPipe Hand (`numHands=2`) + Face (`numFaces=1`) `LIVE_STREAM` engines, sticky primary-hand lock, luma & idle throttling |
| `:filtering` | 1D/2D One Euro Filter with smoothing-level mapping and unit tests |
| `:settings` | Local `SharedPreferencesSettingsRepository` persisting calibration and cursor preferences |
| `:gesture` | Gesture state machine (`Idle`, `Pointing`, `Holding`, `Fired`, `Dragging`, `Scrolling`, `Paused`) — Milestones 3–5 |
| `:actions` | `AccessibilityService` gesture dispatcher — Milestones 4–5 |
| `:overlay` | Non-touchable `TYPE_ACCESSIBILITY_OVERLAY` cursor and dock — Milestones 4–5 |
| `:app` | Jetpack Compose Material 3 UI |

## Privacy

- All hand and face tracking runs on-device using bundled MediaPipe models (`hand_landmarker.task` and `face_landmarker.task`).
- `android.permission.INTERNET` is explicitly removed during manifest merging.
- Camera frames stay in a small reusable in-memory bitmap pool and are never saved.

## Install steps

### From GitHub Actions
1. Open **Actions** on GitHub → latest **Build Debug APK** run.
2. Download **`pointtap-debug-apk`** under **Artifacts** and unzip `app-debug.apk`.
3. Open `app-debug.apk` on your phone, allow **Install from this source** if asked, and install.

### Via USB (`adb`)
```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

## Milestone 2 test checklist

- [ ] **Both hands + face** render simultaneously (`2 hands · Face` shown in the status pill).
- [ ] Waving a **second hand** in leaves the primary cursor locked on your **first hand**.
- [ ] **Face mesh contours** stay clean and toggle off/on inside **Tune**.
- [ ] **Calibrate**: point at each of the 4 corner dots and hold 1 s; arc fills clockwise and saves.
- [ ] **Cursor** view shows the **32 dp white ring** with dark outline, center dot, and mode chip; fades out **0.3 s** after dropping the pointing pose.
- [ ] Moving over the 5 **64 dp guide rings** reaches all 4 corners comfortably; **Cam / Dim / Dark** backdrop toggle helps judge cursor visibility.
- [ ] **Tune** sheet sliders (Smoothing, Sensitivity, Cursor size) update cursor feel immediately and persist across app restarts.

# PointTap

Operate your Android phone with your index finger in front of the front camera—no screen touch needed. Built for wet, dirty, or busy hands, or whenever touch is difficult.

## Milestone status

- [x] **Milestone 1** — Camera preview with hand landmarks (current)
- [ ] **Milestone 2** — Cursor smoothing (One Euro filter) and 4-dot calibration
- [ ] **Milestone 3** — Hold-to-tap on the practice screen
- [ ] **Milestone 4** — System-wide tap via Accessibility Service and foreground camera service
- [ ] **Milestone 5** — Floating dock, scroll, drag, settings, onboarding polish, and sound/vibration

## Architecture

Multi-module Gradle project targeting Android 17 (API 37, minSdk 26):

| Module | Purpose |
| --- | --- |
| `:core` | Pure Kotlin shared models (`HandLandmark`, `PoseClassification`, `GestureState`, `DockAction`, `TrackingHint`) |
| `:tracking` | CameraX front-camera stream, horizontal mirroring, low-light estimator, idle throttling, MediaPipe Hand Landmarker (`LIVE_STREAM`, 1 hand, bundled offline `hand_landmarker.task`) |
| `:filtering` | One Euro cursor filter (Milestone 2) |
| `:gesture` | Gesture state machine (`Idle`, `Pointing`, `Holding`, `Fired`, `Dragging`, `Scrolling`, `Paused`) and tests (Milestones 2–5) |
| `:actions` | `AccessibilityService` gesture dispatcher (Milestones 4–5) |
| `:overlay` | Non-touchable `TYPE_ACCESSIBILITY_OVERLAY` cursor and dock (Milestones 4–5) |
| `:settings` | Calibration and preference storage (Milestones 2 & 5) |
| `:app` | Jetpack Compose Material 3 UI |

## Privacy

- All hand tracking runs on-device using the bundled MediaPipe model (`tracking/src/main/assets/hand_landmarker.task`).
- The app does **not** request `android.permission.INTERNET` (and explicitly strips it during manifest merging).
- Camera frames are reused strictly in memory and never saved.

## Key assumptions (Milestone 1)

- **Android version:** Targets Android 17 (API 37) as the latest stable release, with `minSdk = 26`. Uses `com.google.mediapipe:tasks-vision:1.2.3` because newer 1.3+ releases raised their minimum SDK to 28.
- **Single hand:** Configured with `numHands = 1` per the technical requirements (tracks the primary detected hand with lowest latency).
- **Theme:** Dark theme is default (`#0E1116` background, `#171C23` surface, `#3DDC97` accent with dark text); a **Light/Dark** chip lets you preview the light theme right away.
- **Idle throttling:** After 10 seconds with no hand visible, frame analysis drops to ~5 fps (`Power saving`) and wakes immediately once a hand appears.
- **Rotation:** Rotating the phone recreates the screen and rebinds CameraX to the new display rotation so landmarks stay aligned.
- **Foreground service & Accessibility:** Deferred to Milestone 4 so Milestone 1 stays focused on camera tracking and performance verification.

## Plain install steps

### From GitHub Actions
1. Open the repository on GitHub and click **Actions**.
2. Select the latest **Build Debug APK** workflow run (or run it manually with **Run workflow**).
3. Under **Artifacts**, download **`pointtap-debug-apk`** and unzip it to get `app-debug.apk`.
4. Transfer `app-debug.apk` to your Android phone (or download it directly on the phone).
5. Open `app-debug.apk` in your phone's Files app.
6. If Android asks to allow installing from your browser or Files app, tap **Settings**, turn on **Allow from this source**, then go back and tap **Install**.
7. Open **PointTap** and tap **Allow camera**.

### From a computer via USB (`adb`)
```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

## Milestone 1 test checklist

- [ ] Front camera preview fills the screen and moves like a mirror.
- [ ] All 21 landmarks and the skeleton line up with your hand in **portrait** and **landscape**.
- [ ] Your index fingertip (**landmark 8**) shows the bright ring and dot.
- [ ] Status switches to **Pointing** when only your index finger is extended and **Hand seen** when other fingers open.
- [ ] Stats readout shows **≥ 20 fps** and **< 150 ms** latency (and shows `GPU` or `CPU`).
- [ ] Hide your hand for **10 s** → status switches to **Power saving** (~5 fps), then wakes instantly when your hand returns.
- [ ] Cover the camera or dim the room → **More light** hint appears.
- [ ] Tap **Stop** → camera stops and scrim appears; **Start camera** resumes cleanly.
- [ ] Switch **Light / Dark** to confirm both themes stay legible.

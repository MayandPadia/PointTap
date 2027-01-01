# PointTap (`1.0.0`)

Operate your Android phone with your index finger in front of the front camera—no screen touch needed. Built for wet, dirty, or busy hands, or whenever touch is difficult.

## Milestones

- [x] **Milestone 1** — Camera preview with hand landmarks
- [x] **Milestone 2** — Simultaneous dual-hand + face detection, One Euro smoothed cursor, and guided 4-dot calibration
- [x] **Milestone 3** — Gesture state machine (unit tested), hold-to-tap dwell arc + ripple, and Practice screen (tap 5, scroll list, drag card)
- [x] **Milestone 4** — System-wide tap via Accessibility Service (`dispatchGesture`, `canRetrieveWindowContent=false`), non-touchable `TYPE_ACCESSIBILITY_OVERLAY`, foreground camera service with Stop notification button, and Permissions disclosure
- [x] **Milestone 5** — Floating **64 dp edge dock tab** + **2×4 grid of 72 dp buttons** (`Tap`, `Long press`, `Scroll`, `Drag`, `Back`, `Home`, `Recents`, `Pause`), grey **Paused badge** (`1.5 s` hold to resume), complete first-run flow (`Welcome → Permissions → Calibrate → Practice → Home`), full **Settings** screen (hold time, cursor size, sensitivity, smoothing, left/right hand, dock side, sound, vibration), and raster PNG launcher icons

## Architecture

Multi-module Gradle project targeting Android 17 (API 37, `minSdk = 26`):

| Module | Purpose |
| --- | --- |
| `:core` | Pure Kotlin models (`DetectedHand`, `FaceMeshData`, `CalibrationProfile`, `CalibrationMapper`, `PointerTuning`, `GestureState`, `DockAction`, `DockSide`) |
| `:tracking` | CameraX front-camera stream (preview + headless), pooled zero-GC mirrored bitmaps, concurrent MediaPipe Hand (`numHands=2`) + Face (`numFaces=1`) `LIVE_STREAM` engines, sticky primary-hand lock with preferred-hand bias, luma & 10 s idle throttling |
| `:filtering` | 1D/2D One Euro Filter tuned for normalized `[0, 1]` coordinates |
| `:gesture` | Pure Kotlin state machine (`IDLE`, `POINTING`, `HOLDING`, `FIRED`, `DRAGGING`, `SCROLLING`, `PAUSED`) with 24 dp re-arm, 80 dp scroll repeats, auto-return to Tap, and safe cancel |
| `:actions` | `PointTapAccessibilityService` (`canRetrieveWindowContent="false"`, `canPerformGestures="true"`) with edge-safe swipes, tap, long press, drag, Back/Home/Recents |
| `:overlay` | Non-touchable `TYPE_ACCESSIBILITY_OVERLAY` window, `DockLayout` geometry/hit-testing, 32 dp cursor ring, clockwise dwell arc, ripple, 64 dp dock tab, 2×4 72 dp grid, grey Paused badge, scroll anchor & drag line |
| `:settings` | Local `SharedPreferencesSettingsRepository` (calibration, onboarding flag, all user preferences) |
| `:app` | Jetpack Compose Material 3 UI (`Welcome`, `Permissions`, `Calibrate`, `Practice`, `Home`, `Settings`, `Camera Preview`) + `PointTapForegroundService` (`foregroundServiceType="camera"`) |

## Privacy & Security

- All tracking runs 100% on-device using bundled MediaPipe models (`hand_landmarker.task` and `face_landmarker.task`).
- `android.permission.INTERNET` is explicitly stripped during manifest merging (`tools:node="remove"`).
- `android:canRetrieveWindowContent="false"` and empty `onAccessibilityEvent` ensure PointTap never reads your screen.
- Camera frames stay in a small in-memory pool and are never saved.

## Plain install steps

### Option 1 — Via USB (`adb`, recommended — keeps Play Protect on)
1. On your phone: **Settings → About phone** → tap **Build number** 7 times.
2. **Settings → Developer options** → enable **USB debugging**.
3. Connect USB and run:
   ```bash
   adb install -r app/build/outputs/apk/debug/app-debug.apk
   ```

### Option 2 — Directly on your phone
1. Download `app-debug.apk` from GitHub Actions (**Actions → Build Debug APK → `pointtap-debug-apk`**) or Google Drive.
2. Because sideloaded apps with an Accessibility Service can trigger **Google Play Protect Enhanced Fraud Protection** (*"App blocked to protect your device"*), temporarily turn off **Play Store → profile photo → Play Protect → ⚙ → Scan apps with Play Protect**, install the APK, then **immediately turn Play Protect back on**.
3. On Android 13+, if the Accessibility toggle is greyed out: **App info → ⋮ menu → Allow restricted settings**, then return and enable **PointTap**.

## Acceptance criteria verification checklist

- [x] State machine unit tested for all 7 states, 24 dp re-arm, and 2 minutes of movement without pointing pose → 0 actions.
- [x] One Euro filter unit tested for jitter reduction and fast response.
- [x] 4-dot homography calibration unit tested for corner mapping and degenerate fallback.
- [x] Dock geometry unit tested (`64 dp` tab, eight `72 dp` buttons, hit-testing).
- [x] No `INTERNET` permission, `canRetrieveWindowContent=false`, `foregroundServiceType="camera"`, notification Stop button works at any time.
- [ ] On-device verification: ≥ 9/10 hits on 64 dp target, cursor lag < 150 ms, ≥ 20 fps on target mid-range phone.

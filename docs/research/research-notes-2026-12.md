# CatDad Jr — Research Notes (compiled 2026-12-07)

These notes condense four research passes: the platform/toolchain, kids policy and security,
drawing/pixel/notes tech, and launcher tech. They were done on 2026-12-07 using primary sources where
possible. Items marked **UNCONFIRMED** could not be verified against a primary source, so check them
before you rely on them. None of this is legal advice.

---

## 1. Platform status
- **Android 17 (API 37, "CINNAMON_BUN")** reached stable on 2026-06-16. QPR1 (37.1) shipped around
  Sept 2026 and QPR2 (37.2) on 2026-12-03. **Android 18 Beta 1** came out on 2026-12-04.
  — https://developer.android.com/about/versions/17/release-notes · https://developer.android.com/blog/posts/android-17-qpr-2-is-live-in-aosp
- **Play target API:** new apps and updates must target API 36 from 2026-08-31. API 37 is expected
  around Aug 2027 (UNCONFIRMED). — https://developer.android.com/google/play/requirements/target-sdk
- **Play vitals:** memory and bitmap thresholds plus a DEX-optimisation (≥25%) requirement apply
  from Feb 2027.
  — https://developer.android.com/blog/posts/elevating-app-quality-reducing-memory-usage-and-improving-device-migration

## 2. Android 16 (API 36)
— https://developer.android.com/about/versions/16/behavior-changes-16 · /behavior-changes-all · /features
- **Edge-to-edge** can no longer be opted out of.
- **Predictive back** is on by default. `onBackPressed` is not called and `KEYCODE_BACK` is not dispatched.
- On sw ≥ 600dp the system **ignores** orientation, resizability and aspect-ratio settings. Games are
  exempt. The temporary opt-out stops working at targetSdk 37.
- **Safer Intents** are opt-in via `android:intentMatchingFlags="enforceIntentFilter"`.
  **Intent-redirection hardening** is on by default.
- 16 KB page-size compatibility mode exists.
- `announceForAccessibility` is deprecated. Use `paneTitle` / `liveRegion` instead.
- **Haptics:** `VibrationEffect.BasicEnvelopeBuilder` and `WaveformEnvelopeBuilder` (the latter is
  hardware-dependent), and `VibrationEffect.Builder`, which falls back gracefully (exact API level
  UNCONFIRMED). — https://developer.android.com/develop/ui/views/haptics/custom-haptic-effects
- **AGSL:** `RuntimeXfermode` (custom blend modes) and `RuntimeColorFilter`.
- **Adaptive refresh rate (ARR):** `Display.hasArrSupport()` and `getSuggestedFrameRate()`.
- Headroom APIs and `Build.VERSION.SDK_INT_FULL`.
- **16 QPR2:** the system auto-generates themed icons for apps that lack a monochrome layer. There is
  no public API for third-party launchers to read the generated icon (UNCONFIRMED).

## 3. Android 17 (API 37)
— https://developer.android.com/about/versions/17/behavior-changes-17 · /behavior-changes-all · /features
- **Orientation/resize opt-out is removed** on ≥600dp.
- Some config changes no longer restart the activity (keyboard, navigation, touchscreen, colour mode,
  UI mode desk). Use `android:recreateOnConfigChanges` to opt back in.
- **Widgets:** a `RemoteViews` bitmap cap of about 6 × screen width × height bytes. Exceeding it throws
  `IllegalArgumentException`.
- **Memory limiter** scales with device RAM (`REASON_MEMORY_LIMITER` in 37.2). 37.2 adds
  `<memory-budget>` / `MemoryBudgetManager`.
- Background audio needs a foreground service. Background-activity-launch rules are hardened
  (`MODE_BACKGROUND_ACTIVITY_START_ALLOW_IF_VISIBLE`).
- `ContentCaptureManager.setContentCaptureEnabled(false)` no longer works. Use **`FLAG_SECURE`**.
- `ACCESS_LOCAL_NETWORK` is a runtime permission. Keystore is capped at 50k keys per app.
- **Planned for Android 18:** no implicit URI grants on `ACTION_SEND` / `ACTION_SEND_MULTIPLE` /
  `ACTION_IMAGE_CAPTURE`. Add `FLAG_GRANT_READ_URI_PERMISSION` now. Detect misses with lint
  `MissingExplicitUriGrant` and `StrictMode.detectImplicitUriPermissionGrant()`.
- **New APIs:**
  - **`ACTION_OPEN_EYE_DROPPER`** is a system colour sampler that needs no capture permission.
  - `RenderNode.setBackdropRenderEffect()` (37.2), `SurfaceView.setBlurRegions()` (37.2) and
    `Window.setDimColor()`.
  - Users can hide app labels on the home screen, and can bubble any app.
  - `ProfilingManager` triggers: cold start, OOM, anomaly.
- **`Manifest.permission.LOCK_APPS`** (App Lock) is granted to ROLE_HOME holders, with
  `PackageManager.getEnableAppLockIntentForPackage()`. The exact API level is **UNCONFIRMED**.
  — https://developer.android.com/reference/android/Manifest.permission#LOCK_APPS

## 4. Toolchain (stable as of 2026-12-07)
| Item | Version | Source |
|---|---|---|
| Kotlin | 2.5.0 (2026-12-02); 2.4.21 previous | https://kotlinlang.org/docs/releases.html |
| AGP | 9.5.3 (Gradle ≥ 9.6, JDK 17) | https://developer.android.com/build/releases/gradle-plugin |
| Gradle | 9.9.3 | https://gradle.org/releases/ |
| Compose | 1.13.1; BOM 2026.11.01 (needs compileSdk 37.1) | https://developer.android.com/jetpack/androidx/releases/compose |
| Material 3 | 1.5.0 (Expressive mostly stable; `MaterialShapes` and `LoadingIndicator` still experimental) | https://developer.android.com/jetpack/androidx/releases/compose-material3 |
| Navigation 3 | 1.2.2 | https://developer.android.com/jetpack/androidx/releases/navigation3 |
| Room 3 | 3.0.3 (`androidx.room3`, KSP-only, SQLiteDriver, `@Fts5`) | https://developer.android.com/jetpack/androidx/releases/room3 |
| DataStore | 1.3.0 | https://developer.android.com/jetpack/androidx/releases/datastore |
| Hilt | 2.61 (year UNCONFIRMED) | https://github.com/google/dagger/releases |
| kotlinx.serialization | 1.13.0 | https://github.com/Kotlin/kotlinx.serialization/releases |
| Benchmark / Baseline Profile | 1.5.0 | https://developer.android.com/jetpack/androidx/releases/benchmark |
| Ink | 1.0.0 stable (2025-12-17); 1.1.0-alpha13 | https://developer.android.com/jetpack/androidx/releases/ink |
| graphics-core | 1.0.4 stable; 1.1.0-beta01 | https://developer.android.com/jetpack/androidx/releases/graphics |
| input-motionprediction | 1.0.1 | https://developer.android.com/jetpack/androidx/releases/input |

**Compose 1.13 notes**
- `computedStateOf`, `CapturedAnimatedVisibility`, progressive blur, `PolygonShape` / `MorphPolygonShape`,
  and `FlexBox` / `Grid` are stable.
- `BasicTextField(value, onValueChange)` is deprecated. Use `TextFieldState`.
- **`Modifier.clickable` now plays system click sounds.**

## 5. Kids policy and compliance
**Play Families**
- Accurate target audience, IARC rating, and a Data safety form (an offline app can declare
  "no data collected").
- A privacy policy is required.
- No AAID or device identifiers, no location, and no non-approved SDKs.
- Ads only from certified SDKs.
- Social features need adult action and parental controls.
- Sources: https://support.google.com/googleplay/android-developer/answer/9893335 ·
  /10787469 · /17134731

**COPPA amended rule**
- Effective 2025-06-23. The compliance date was **2026-04-22**.
- Adds biometric identifiers, separate consent for third-party disclosure, and a written retention policy.
- An app with no network and no SDKs effectively collects nothing.
- Source: https://www.govinfo.gov/content/pkg/FR-2025-04-22/html/2025-05904.htm

**US state app-store laws**

| State | Status / date |
|---|---|
| Texas | In force (SCOTUS denied the application to vacate on 2026-07-06) |
| Alabama | 2027-01-01 |
| California AB 1043 | 2027-01-01 |
| Utah | 2027-05-06 |
| Louisiana | 2027-07-01 |

The Play **Age Signals API** is in beta and optional. If used, it may only gate content.
— https://developer.android.com/google/play/age-signals/overview

**UK Children's Code and EU DSA minors guidelines** are useful as design benchmarks. Write a short DPIA.

**Parental gates**
- Play lists a PIN or password as acceptable "adult action".
- Math challenges are weak against older kids.
- PIN storage per OWASP: PBKDF2-SHA256 at 600k iterations, or Argon2id (19 MiB, t=2, p=1), plus a Keystore
  HMAC pepper and a persisted backoff.
- Source: https://cheatsheetseries.owasp.org/cheatsheets/Password_Storage_Cheat_Sheet.html

**Security hardening**
- Use `dataExtractionRules` (covers both cloud and device-transfer).
- `security-crypto` is **deprecated**. Use Keystore or Tink instead.
- Use FileProvider, MediaStore and the Photo Picker. Do not request `READ_MEDIA_*`.
- Play Integrity is not needed offline.
- Use Gradle dependency verification, and map against OWASP MASVS v2.
- Sources: https://developer.android.com/privacy-and-security/risks/backup-best-practices ·
  https://developer.android.com/privacy-and-security/cryptography · https://mas.owasp.org/MASVS/

## 6. Drawing, pixel art and notes tech
**Ink 1.0** — https://developer.android.com/develop/ui/compose/touch-input/stylus-input/ink-api-modules
- Modules: authoring (`InProgressStrokes`, which includes front-buffering and motion prediction), brush,
  geometry, rendering, strokes and storage.
- `CanvasStrokeRenderer` draws strokes onto any Canvas, including Bitmap layers.
- Stock brushes are limited to: marker, pressurePen, highlighter, dashedLine and emojiHighlighter.
- Custom `BrushFamily` (textures, particles) is experimental in 1.0 and further along in 1.1 alpha.
- Partial eraser (`Stroke.subtract`) arrives only in 1.1 alpha.
- There is no fill, smudge or blend-to-canvas, so those must be raster-side.
- Reference sample: Cahier, an Ink + Room notes app. — https://android-developers.googleblog.com/2025/10/introducing-cahier-new-android-github.html

**Low latency**
- `CanvasFrontBufferedRenderer` / `LowLatencyCanvasView`: use them for small incremental regions only.
- `MotionEventPredictor`: never commit predicted points.
- Palm rejection: handle `ACTION_CANCEL` and `FLAG_CANCELED`.
- Call `requestUnbufferedDispatch`.
- Source: https://developer.android.com/develop/adaptive-apps/cookbook/stylus-palm-rejection

**Raster painting**
- Layers: ARGB_8888, about 2048² max (16 MB per layer).
- Brushes: AGSL `RuntimeShader` brushes; `RuntimeXfermode` on API 36.
- Fill: scanline flood fill with tolerance, a line-art barrier, 1–2 px dilation and gap closing.
- Undo: a hybrid of a command log and 256² tile snapshots, capped by memory (64–128 MB) and by about 30–50 steps.

**Pixel art**
- Render with `FilterQuality.None`, integer zoom and a pixel-snapped pan.
- Fill: 4-connected scanline, exact match.
- Write in-house GIF89a (LZW, GCE transparency, NETSCAPE2.0 loop) and APNG encoders.
- Export PNG with `createScaledBitmap(filter=false)`.
- Defer animated WebP; it needs libwebp via the NDK.
- `.aseprite` spec: https://github.com/aseprite/aseprite/blob/main/docs/ase-file-specs.md
- Do not use the PICO-8 name (a Lexaloffle trademark). Check the licence of each Lospec palette.

**Notes**
- Text: `BasicTextField(TextFieldState)` with `InputTransformation` / `OutputTransformation`;
  `undoState` is stable.
- Rich text: `compose-rich-editor` is Apache-2.0, but audit it for Ktor/Coil modules first.
- Search: Room 3 `@Fts5` with the trigram tokenizer.
- **ML Kit Digital Ink is excluded** because it needs model downloads and sends telemetry.
  — https://developers.google.com/ml-kit/tips/installation-paths
- `TextToSpeech`: needs a `<queries>` entry; pick voices where `!isNetworkConnectionRequired`; highlight
  words with `onRangeStart`.
- On-device `SpeechRecognizer` needs `RECORD_AUDIO` and has a deprecation flag (API "10000").

**Saving and sharing**
- MediaStore with `IS_PENDING`; FileProvider share; `PickVisualMedia`; `AtomicFile`.
- OpenRaster-style ZIP files.

**Kid UX**
- Touch targets of about 2 cm (about 126 dp) for young kids.
  — https://www.nngroup.com/articles/children-ux-physical-development/
- Okabe–Ito colour-blind-safe palette.
- Avoid drag-only interactions.
- Put spoken labels on long-press.

## 7. Launcher tech
**Becoming the home app**
- Use `RoleManager.createRequestRoleIntent(ROLE_HOME)`, with `Settings.ACTION_HOME_SETTINGS` as a fallback.
- AOSP Launcher3 manifest attributes: `singleTask`, `stateNotNeeded`, `clearTaskOnLaunch`, `taskAffinity=""`,
  `resumeWhilePausing`. — https://android.googlesource.com/platform/packages/apps/Launcher3/+/refs/heads/main/AndroidManifest.xml

**App list**
- Use `LauncherApps`: `getActivityList`, `startMainActivity` and `Callback`.
- Use `<queries>` for MAIN/LAUNCHER. Avoid `QUERY_ALL_PACKAGES`: launchers are not a listed permitted use.
  — https://support.google.com/googleplay/android-developer/answer/10158779
- Private Space requires `ACCESS_HIDDEN_PROFILES`. We are **not** declaring it, which keeps the parent's
  private space hidden.

**Launch animations**
- Third-party launchers cannot use remote/shell transitions, and `makeScaleUpAnimation` /
  `makeClipRevealAnimation` are best-effort. Animate inside our own UI first.
  — https://help.niagaralauncher.app/article/81-app-launch-animations
- GestureNavContract is undocumented and best-effort.

**Icons**
- Use `AdaptiveIconDrawable.getMonochrome()` for themed icons, with our own fallback.
- Cache icons on disk keyed by component + user + lastUpdateTime.

**Widgets** — https://developer.android.com/develop/ui/views/appwidgets/host
- Host with `AppWidgetHost`. Bind with `bindAppWidgetIdIfAllowed`, falling back to `ACTION_APPWIDGET_BIND`.
- Use generated previews.

**Wallpaper**
- The wallpaper bitmap is not readable (Android 14+). Use `getWallpaperColors`, offsets,
  `setResource` / `setBitmap` with `SET_WALLPAPER`.

**Blur**
- `RenderEffect`, `FLAG_BLUR_BEHIND`, and `setBackdropRenderEffect` (37.2).

**Frame rate**
- `Modifier.preferredFrameRate`; ARR.

**Kid safety without a device owner**
- Hiding apps does not block them. Kids can still reach the shade, Quick Settings, Recents,
  notifications, the Assistant and deep links.
- `ACTION_CLOSE_SYSTEM_DIALOGS` has been blocked since API 31.
- Lock-task mode with an allowlist needs a device owner. Without one, `startLockTask()` falls back to
  screen pinning, which the user can exit.
- Android 16 has PIN-protected Parental Controls (Pixel), and Family Link offers stronger enforcement.
  — https://support.google.com/android/answer/16766047

**Licences**
- AOSP Launcher3 is Apache-2.0, so it can be adapted with attribution.
- Lawnchair, Kvaesitso, Neo Launcher and Olauncher are **GPL**. Use them as behavioural reference only.

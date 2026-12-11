# CatDad Jr — Shared Platform Spec (all four apps)

**Studio:** Cat Dad Studios · **Suite:** CatDad Jr · **Spec date:** 2026-12-07 · **Status:** Draft v1
**Applies to:** CatDadSketchPad, CatDadPixelPad, CatDadNotePad, CatDadLauncher

This document is the contract every app spec builds on. Per-app specs (`01`–`04`) only describe what
is *different* or *additional*. If a per-app spec conflicts with this one, this one wins unless the
per-app spec explicitly says "overrides §x of 00-shared-platform".

---

## 1. Product decisions (locked by the owner, 2026-12-07)

| Topic | Decision |
|---|---|
| Audience | Ages **4–9**. Icon-first by default; capability "grows" with the child via parent toggles and age presets. |
| Visual style | **Playful Expressive** — Material 3 Expressive base: bold rounded shapes, springy motion, bright tonal colour. |
| Colour | **Brand palette + kid themes**: each app has a signature colour; the child may pick from a small set of curated themes; a parent can lock the theme. No wallpaper-derived dynamic colour. |
| Parent gate | **App-specific parent PIN only** (no device credential / biometric). |
| Network | **Fully offline.** No `INTERNET` permission in any app, ever. |
| Mascot | As in other Cat Dad Studios apps (Plinth, Longbox): the studio cat appears on the **About screen** (`StudioAboutScreen`, cat peeking over the header band). Not an in-app companion. **No in-app art (stamps, templates, loaders, backgrounds) may depict the studio cat**; generic cats are fine. |
| Sounds | **Kid-controlled** visible mute button + parent master switch. |
| Code layout | **One Gradle monorepo**, shared `core` modules, four app modules, each shipped as its own app. |
| Business | **Paid upfront** on Google Play. No billing, ads, IAP or third-party SDKs that phone home. |
| Launcher | Kid launcher with parent allowlist (details in `04`). |
| NotePad | Text-first (details in `03`). |

---

## 2. Platform & toolchain baseline

Versions verified against primary sources on 2026-12-07 (see `docs/research/research-notes-2026-12.md`).
**At scaffold time, re-check each version and pin the newest stable patch; never use alpha in the
default build unless this spec names it.**

| Item | Version / setting | Notes |
|---|---|---|
| minSdk | **36** (Android 16) | User requirement: Android 16–17. Lets us use RuntimeXfermode, new haptics, etc. without checks. |
| targetSdk | **37** (Android 17) | Play requires 36 since 2026-08-31; 37 expected by ~Aug 2027. |
| compileSdk | **37, minor 1 or 2** (`compileSdk { version = release(37) { minorApiLevel = 2 } }`) | Compose 1.13 requires compileSdk 37.1. Guard 37.x minor APIs with `Build.VERSION.SDK_INT_FULL`. |
| Kotlin | 2.5.0 (stable 2026-12-02) — **or latest 2.4.x if KSP for 2.5 isn't out yet** | KSP needed for Room 3 / Hilt. |
| AGP | 9.5.x | Needs Gradle ≥ 9.6, JDK 17+ (the build itself needs **JDK 21+**: Robolectric's SDK 36/37 jars require it; amended 2026-12-08, WP-C03). |
| Gradle | 9.9.x (wrapper with `distributionSha256Sum`) | |
| Compose | BOM 2026.11.01+ (Compose 1.13.x) | |
| Material 3 | 1.5.0 (Expressive mostly stable) | Experimental Expressive APIs (e.g. `MaterialShapes`, `LoadingIndicator`) only inside `:core:designsystem`, behind our own wrappers. |
| Navigation | Navigation 3 1.2.x | `NavigationBackHandler` for predictive back. |
| DI | Hilt 2.61 (KSP) | |
| Persistence | DataStore 1.3.0 (settings); Room 3.0.x with `BundledSQLiteDriver` (indexes, notes) | Room 3 package is `androidx.room3`. |
| Serialization | kotlinx.serialization 1.13.x | Document manifests, DataStore serializers. |
| Ink / stylus | androidx.ink 1.0.0 stable; `input-motionprediction` 1.0.1; `graphics-core` 1.0.4 | Ink 1.1 alpha only if a per-app spec opts in for a named feature. |
| Perf | Benchmark / Macrobenchmark / Baseline Profile plugin 1.5.0 | |
| Screenshot tests | Roborazzi (Apache-2.0) or Compose Preview Screenshot Testing | Must run on JVM (no device farm / no network). |

### 2.1 Android 16/17 behaviours every app must handle
- **Edge-to-edge is mandatory** (no opt-out). All screens use `WindowInsets` correctly; toolbars never sit under gesture areas.
- **Predictive back is on.** `onBackPressed` is never called. Use `BackHandler` / `PredictiveBackHandler` / Nav3 `NavigationBackHandler`. **Back must never lose work** — editors autosave on back.
- **No orientation lock on ≥600dp** (targetSdk 37 removes the opt-out). Every screen must work in portrait, landscape, split-screen, freeform windows, foldables. Phones (<600dp) may *prefer* an orientation but must still work in both.
- **Config changes without restart** (keyboard, navigation, touchscreen, colour mode, desk mode) — state must survive both in-place config changes and process death.
- **Android 17 memory limiter** — heavy bitmap apps declare a memory budget (`<memory-budget>` / `MemoryBudgetManager`, 37.2+), trim caches in `onTrimMemory`, and log `ApplicationExitInfo` reasons (`REASON_MEMORY_LIMITER`) to a local-only diagnostics file.
- **Explicit URI grants** (`FLAG_GRANT_READ_URI_PERMISSION`) on every share intent (Android 18 removes implicit grants). Enable `StrictMode.detectImplicitUriPermissionGrant()` in debug.
- **Background audio**: sounds only play while the app is visible (Android 17 restriction) — fine, we never play in background.
- **Compose 1.13 clickables play system click sounds** by default. Our own sound system replaces this: disable the platform click sound on our components (verify the exact opt-out API at scaffold time; if none, set `isSoundEffectsEnabled = false` on the host `ComposeView`/window decor) so the kid mute button really mutes everything.

---

## 3. Repository layout

```
CatDadJr/
├─ settings.gradle.kts            # includes all modules below
├─ build.gradle.kts
├─ gradle/
│  ├─ libs.versions.toml          # single version catalog, all versions pinned
│  ├─ verification-metadata.xml   # Gradle dependency verification (sha256 + pgp)
│  └─ wrapper/                    # wrapper jar + distributionSha256Sum
├─ build-logic/convention/        # convention plugins (see §3.1)
├─ core/
│  ├─ designsystem/   :core:designsystem   theme, kid components, motion, about screen, sounds, haptics
│  ├─ parental/       :core:parental       PIN gate, parent area scaffold, recovery code, lockout
│  ├─ features/       :core:features       feature-flag framework + presets + common flags
│  ├─ storage/        :core:storage        atomic files, doc containers (zip), MediaStore save, share, import
│  ├─ canvas/         :core:canvas         raster layers, flood fill, tile-undo, symmetry (SketchPad only in v1)
│  ├─ ink/            :core:ink            InkCanvas, KidBrushCatalog, StrokeCodec, StrokeRasterizer, WholeStrokeEraser (Sketch + Note)
│  ├─ speech/         :core:speech         SpeechEngine: offline TTS for spoken labels / read-aloud (all apps)
│  ├─ diagnostics/    :core:diagnostics    local-only crash/exit logs, parent "copy diagnostics" (no network)
│  └─ testing/        :core:testing        test rules, fakes, flag-matrix helpers, screenshot helpers
├─ CatDadSketchPad/   :sketchpad (+ :sketchpad:baselineprofile)
├─ CatDadPixelPad/    :pixelpad  (+ :pixelpad:engine [pure JVM], :pixelpad:baselineprofile)
├─ CatDadNotePad/     :notepad   (+ :notepad:baselineprofile)
├─ CatDadLauncher/    :launcher  (+ :launcher:baselineprofile)
└─ docs/
   ├─ specs/          this file + 01–04
   ├─ research/       research notes with sources
   └─ agents/         subagent briefing (security + workflow), read before any coding task
```

Application IDs / packages (same scheme as `studio.catdad.plinth`):

| App | applicationId | Launcher label | Store title |
|---|---|---|---|
| SketchPad | `studio.catdad.jr.sketchpad` | SketchPad | CatDad SketchPad |
| PixelPad | `studio.catdad.jr.pixelpad` | PixelPad | CatDad PixelPad |
| NotePad | `studio.catdad.jr.notepad` | NotePad | CatDad NotePad |
| Launcher | `studio.catdad.jr.launcher` | CatDad Home | CatDad Launcher |

Module rules:
- `core:*` modules are Android libraries; **no core module may depend on an app module**; apps never depend on each other.
- `:core:ink` is used by SketchPad and NotePad; `:core:canvas` by SketchPad only in v1 (PixelPad has its own integer pixel engine in `:pixelpad:engine`; Launcher uses neither). The canonical `:core:ink` API (`InkCanvas`, `KidBrushCatalog`, `StrokeCodec`, `StrokeRasterizer`, `WholeStrokeEraser`) is built by SketchPad WP-S02a/S02b.
- Every module applies the security convention plugin (§3.1).

### 3.1 Convention plugins (`build-logic`)
- `catdad.android.application` / `catdad.android.library` — SDK levels, Java/Kotlin toolchain, R8 (`isMinifyEnabled = true`, `isShrinkResources = true` for release), lint config (`warningsAsErrors` for security lints), `debuggable=false` for release.
- `catdad.compose` — Compose compiler, BOM, stability config, `-Xcontext-parameters` if needed.
- `catdad.security` — **build-failing checks** (see §9.6): forbidden merged-manifest permissions, dependency deny-list, exported component audit, backup-rules presence.
- `catdad.baselineprofile` — Baseline + Startup profile generation wiring.
- `catdad.jvm.library` — for pure-JVM modules (e.g. `:pixelpad:engine`): Kotlin toolchain + the same dependency deny-list check as `catdad.security`.

---

## 4. Architecture conventions (every app)

- **Single activity**, Compose-only UI, Navigation 3. No Fragments, no XML layouts (XML only for manifest, backup rules, file paths, themes for the window).
- **UDF/MVVM**: `ViewModel` exposes one immutable `UiState` via `StateFlow`; UI sends `Intent`/events; side effects through a `Channel`/`SharedFlow`. No business logic in composables.
- **Repositories** own data; ViewModels never touch files/DB directly.
- **Coroutines** with injected dispatchers (`@IoDispatcher`, `@DefaultDispatcher`) for testability. Heavy bitmap work on `Default`, file IO on `IO`, never on Main.
- **Process death**: editor state (current document id, tool, colour, zoom/pan, unsaved buffer) is restorable. Autosave makes this mostly free (§8.4).
- **Errors**: never crash on user content. Every decode/parse path returns a typed `Result`; corrupted documents are quarantined (moved to `quarantine/`) and the kid sees a friendly "couldn't open this one" card, the parent sees details in the diagnostics area.
- **No WebView, no dynamic code loading, no reflection on platform internals, no native code** unless a per-app spec justifies it. Accepted native libraries: Ink's `.so`, `androidx.sqlite:sqlite-bundled` (Room's `BundledSQLiteDriver`) and Compose's `libandroidx.graphics.path.so`; all must be 16 KB page aligned, which AndroidX handles.
- **Strings** in resources (localisable later; v1 ships English). Kid-facing text is short (≤ 3 words) and always paired with an icon.

---

## 5. Feature-flag framework (`:core:features`) — the parent toggle system

> Requirement from the owner: *advanced features can be toggled on/off by a parent; when disabled,
> the elements are completely removed from the layout and UI.*

### 5.1 Model
```kotlin
/** Declared once per feature, in the app (or core for common flags). */
data class FeatureKey(
    val id: String,                 // stable, persisted: "sketch.layers"
    val title: StringRes, val description: StringRes,   // parent-facing explanation
    val group: FeatureGroup,        // for grouping in the parent panel
    val defaults: Map<AgePreset, Boolean>,
    val requires: Set<FeatureKey> = emptySet(),          // dependency: auto-off if a requirement is off
)

enum class AgePreset { LITTLE /*4–5*/, GROWING /*6–7*/, BIG_KID /*8–9*/, CUSTOM }

interface FeatureFlags {
    val state: StateFlow<FeatureSnapshot>   // immutable map id -> Boolean, plus current preset
    suspend fun set(key: FeatureKey, enabled: Boolean)   // switches preset to CUSTOM
    suspend fun applyPreset(preset: AgePreset)
}
```
- Persisted in a **DataStore** file (`features.pb`, kotlinx.serialization). Flags *are* included in backup (harmless preferences); the PIN material is not (§6.6).
- `FeatureSnapshot` is provided to the UI through a `CompositionLocal` (`LocalFeatures`) at the root.

### 5.2 Hard rules for "completely removed"
1. **Not composed when off.** Use `if (features[KEY]) { ... }` or the helper `FeatureGate(KEY) { ... }`. Never `alpha = 0f`, `enabled = false`, `visible=false`-with-space, or an empty placeholder slot.
2. **Layouts reflow.** Toolbars/menus use `FlexBox`/`Row` with `Arrangement.spacedBy` and no fixed slot counts, so remaining items re-centre and can grow to bigger targets.
3. **All entry points are gated**: buttons, menus, long-press actions, gestures (e.g. two-finger tap = undo), keyboard shortcuts, intents/deep links, share targets, Quick Settings tiles, app shortcuts. A disabled feature must be unreachable, not just invisible.
4. **Data is never deleted by a toggle.** Content created while a feature was on keeps rendering correctly (read-only where necessary). Each feature declares its **"off-behaviour"** in its per-app spec (e.g. *Layers off → existing layers still render, editing targets the top layer, the layers panel is gone*).
5. **Dependencies cascade**: turning off a feature turns off features that `require` it, and the parent panel shows that explicitly.
6. **Live update**: changes apply when the parent leaves the parent area (no restart). A tool that becomes disabled while selected falls back to that app's default tool.
7. **Test obligation** (§10): for every `FeatureKey`, an automated test asserts that, with the flag off, **no semantics node with the feature's test tag exists** anywhere in each screen, and that its gestures/shortcuts do nothing.

### 5.3 Age presets
- First-run setup asks the parent for the child's age band → applies a preset. Presets are just bundles of flag values; editing any toggle switches to **Custom**.
- Presets also set **UI scale** (§7.3) and **labels** defaults.
- Preset names shown to parents: "Little (4–5)", "Growing (6–7)", "Big Kid (8–9)", "Custom".

### 5.4 Common flags (defined in core; each app registers the ones that apply)
An app's feature registry opts in to the common flags it uses (e.g. the Launcher has no save/share/import/delete). Unregistered flags don't appear in that app's parent panel. When registering, an app **may override a common flag's preset defaults** (e.g. NotePad sets `common.save_to_gallery` off/off/off, because Pictures is shared storage).

**Sound rule:** `common.sounds` and the kid mute button govern **sound effects and automatic speech** (letter echo, spoken labels). Speech the child **explicitly asks for** (read-aloud, tapping a picture word) is governed by its own feature flag and still plays when muted.


| id | Default L/G/B | What it controls | Off-behaviour |
|---|---|---|---|
| `common.labels` | off/on/on | Words under icons | Icon-only UI |
| `common.spoken_labels` | on/on/off | Long-press an icon → spoken name (TTS, offline voices only) | No TTS initialised at all |
| `common.save_to_gallery` | on/on/on | "Save to Photos" (MediaStore) | Button removed |
| `common.share` | off/off/off | Android share sheet (per-use PIN gate by default, §6.5) | Button removed |
| `common.import_photos` | off/off/on | Photo Picker imports (where the app supports it) | Button removed |
| `common.kid_theme_picker` | on/on/on | Kid can change colour theme | Theme fixed to parent choice |
| `common.sounds` (master) | on/on/on | Allows sounds; kid mute button visible | No sounds at all; mute button removed |
| `common.haptics` | on/on/on | Haptic feedback | No vibration |
| `common.calm_motion` | off/off/off | Reduces bouncy motion/particles | Full motion (system "remove animations" always wins) |
| `common.delete` | off/on/on | Kid can delete their own creations (with "are you sure" + 5-second undo snackbar) | Only parents can delete (in parent area) |

---

## 6. Parent area & PIN gate (`:core:parental`)

### 6.1 Entry
- A small **parent button** (adult+lock glyph, 48dp, low-contrast, top-end corner of the app's home screen; never on the editor canvas) — **press-and-hold 2 s** with a filling ring → PIN pad.
- Not shown in the kid's main toolbars. TalkBack label: "Grown-ups".
- The PIN pad and parent screens set **`FLAG_SECURE`** (blocks screenshots/recents thumbnail/content capture; on API 37 `setContentCaptureEnabled(false)` no longer works, so `FLAG_SECURE` is the remaining block — UNCONFIRMED whether it's the *only* one).
- `FLAG_SECURE` is per window: **every PIN or parent UI shown in its own window** (`Dialog`, `ModalBottomSheet`, `Popup`) must set `securePolicy = SecureFlagPolicy.SecureOn` via `DialogProperties` / `ModalBottomSheetProperties` / `PopupProperties`. An instrumented test asserts `FLAG_SECURE` on every such window.

### 6.2 First run
1. Welcome (parent-facing, text OK) → "Set a parent PIN" (4–8 digits, recommend 6; reject trivial PINs: all-same, ascending/descending runs, `1234`-style, birth-year-like `19xx/20xx` → warning, not block).
2. Confirm PIN.
3. **Recovery code**: show a one-time 12-character Base32 code (grouped `XXXX-XXXX-XXXX`, from `SecureRandom`), with "I wrote it down" checkbox. Stored only as a hash (same scheme as the PIN).
4. Child's age band → preset (§5.3).
5. App-specific setup (per-app spec; e.g. Launcher allowlist).

### 6.3 PIN storage (no third-party crypto)
- `salt` = 16 random bytes (`SecureRandom`).
- `stretched` = **PBKDF2-HMAC-SHA256, 600,000 iterations**, 32-byte output (`SecretKeyFactory("PBKDF2WithHmacSHA256")`). Runs on `Dispatchers.Default` with a friendly spinner (~0.3–1.5 s).
- `verifier` = **HMAC-SHA256(keystoreKey, stretched)** where `keystoreKey` is a non-exportable Android Keystore HMAC key (`KeyProperties.PURPOSE_SIGN`, StrongBox if `PackageManager.FEATURE_STRONGBOX_KEYSTORE`, else TEE). This "pepper" makes an exfiltrated hash useless off-device.
- Persist `{version, salt, iterations, verifier}` in a dedicated DataStore file `parental.pb` in `noBackupFilesDir`.
- Compare with `MessageDigest.isEqual` (constant time).
- Never log PIN digits, never keep the PIN in a `String` longer than needed (use `CharArray`, zero it after).
- Store a `schemeVersion` so the hash can be upgraded on next successful login (e.g. to Argon2id later).

### 6.4 Brute-force protection
- Failed-attempt counter and lockout deadline are **persisted before** the verification result is shown (increment → verify → reset on success), so killing the app doesn't reset them.
- Schedule: 5 free attempts, then lockouts of 30 s, 1 min, 5 min, 15 min, then 60 min per attempt.
- Lockout timing must survive clock changes: store `(Settings.Global.BOOT_COUNT, elapsedRealtime deadline)`; if boot count changed, fall back to the wall-clock deadline **and** require at least the remaining duration measured from boot. (A kid changing the clock or rebooting must not skip the lockout.)
- During lockout the PIN pad shows a friendly timer; the recovery-code path is subject to the same counter.

### 6.5 Session rules
- Parent session ends when: the app goes to background (`onStop`), screen turns off, **2 minutes** of inactivity, or the parent taps "Done".
- **Per-action gates** (re-ask PIN even inside a kid session): leaving the app to an external destination (share sheet, store links, mailto), deleting all data, changing the PIN, Launcher-specific actions in `04`. If `common.share` is on, the parent chooses in the parent area whether each share also needs the PIN ("Ask for PIN each time I share", default **on**).

### 6.6 Recovery & reset
- "Forgot PIN" → recovery code → set new PIN (and a new recovery code is shown).
- If both are lost: the only path is Android Settings → Apps → *App* → Clear storage (destroys app data). The parent area explains this at setup time. **No backdoor, no "email me a reset"** (we have no network and want none).
- PIN files live in `noBackupFilesDir` **and** are excluded in `dataExtractionRules` from both `<cloud-backup>` and `<device-transfer>`. The Keystore key can't migrate anyway; after a restore/transfer the app treats the PIN as unset and re-runs §6.2 (creations are kept).

### 6.7 Parent area layout (shared scaffold, every app)
A normal (adult) Material 3 settings screen — readable text, standard sizes — with sections:
1. **Child profile** — age preset selector.
2. **Features** — every `FeatureKey` grouped by `FeatureGroup`, each with a title, one-line plain-language description, and a small illustration/preview of what appears. Dependency notes inline.
3. **Look & sound** — theme (and "Let my child change the theme"), UI size (§7.3), sounds master, haptics, calm motion, left-handed layout (mirrors toolbars).
4. **Creations** — parent-only delete, storage used, "Save all to Photos" (if relevant).
5. **App-specific settings** (per-app spec).
6. **Security** — change PIN, view/regenerate recovery code (requires PIN), lockout status.
7. **Help** — "How to keep your child in this app" (screen pinning guide; for Launcher see `04`), privacy statement ("Nothing leaves this device. This app has no internet access.").
8. **About** — the Cat Dad Studios About screen (§7.7).
9. **Diagnostics** — local crash/exit log viewer + "Copy diagnostics" (to clipboard only; parent decides where to paste). Nothing is sent anywhere.

---

## 7. Design system (`:core:designsystem`) — "Playful Expressive"

### 7.1 Theme
- Built on Material 3 1.5 Expressive: expressive `MotionScheme` (spring-based), rounded/shape-morphing containers, emphasized typography. (Verify the exact Expressive theme entry point in the M3 1.5 API reference at scaffold time.)
- **Brand signature colours** (seed colours; generate full light+dark tonal schemes at design time with Material Theme Builder and commit them as code — no runtime colour library needed):

| App | Signature | Seed (proposal — tweak in design pass) |
|---|---|---|
| SketchPad | Tangerine | `#FF7A1A` |
| PixelPad | Electric Teal | `#00B3A6` |
| NotePad | Sunshine Yellow / Ink Blue accent | `#FFC21A` (+ `#2F5BEA`) |
| Launcher | Grape | `#7A4DFF` |

- **Kid themes** (shared across the suite, kid-selectable when `common.kid_theme_picker` is on): the app's **Signature** (default), **Ocean**, **Jungle**, **Candy**, **Sunset**, **Night Sky** (the dark option). Each is a full light scheme except Night Sky (dark). Parents can also set "Follow system light/dark" which maps Signature → its dark variant at night.
- Theme picker for kids = big swatch cards with a tiny animated preview (no text needed).
- Contrast: text ≥ WCAG AA (4.5:1), icons/UI ≥ 3:1. **Never encode state by colour alone** (selected tools get a shape/size change + check mark). Use Okabe-Ito-safe hues for any status colour.

### 7.2 Typography
- Bundled, OFL-licensed rounded font family (proposal: **Nunito** for UI, **Fredoka** for display/titles — confirm licences and include `OFL.txt` in the APK's licences screen). **No downloadable fonts** (needs network).
- Kid text: ≥ 20sp; parent area: standard M3 scale. Respect system font scale (test at 200%).

### 7.3 Sizing & touch targets (ages 4–9)
Research: young children need roughly 2 cm targets (≈126 dp). Phones can't fit that everywhere, so size is a parent setting with preset defaults:

| UI size | Primary kid controls | Secondary | Spacing | Default for |
|---|---|---|---|---|
| Large | 96 dp | 72 dp | 16 dp | Little (4–5) |
| Medium | 80 dp | 64 dp | 12 dp | Growing (6–7) |
| Standard | 64 dp | 56 dp | 12 dp | Big Kid (8–9) |

- Absolute minimum anywhere in kid UI: 56 dp; parent UI: 48 dp.
- Avoid drag-only interactions and precision gestures for core actions; everything must also work with a tap.
- **Left-handed layout** mirrors tool rails.
- Keep core controls away from screen edges (gesture-nav zones); use `systemGestureExclusion` only on canvas edges where needed (system caps ~200 dp/edge).

### 7.4 Kid component kit
`KidToolButton` (icon + optional label, squish-on-press spring, selected = morphs to a "blob" shape + check), `KidColorSwatch` (with pattern overlay for colour-blind safety and spoken colour name on long-press), `KidIconButton`, `KidDialog` (max 2 big choices, icons + words), `KidConfirm` ("Delete?" with a big ✓ / ✗ and a 5 s undo snackbar after), `GalleryGrid` (thumbnails, big "+" new card first), `MuteButton`, `ParentButton` (hold-to-open), `UndoRedoPair` (always visible in editors, big), `CelebrationBurst` (lightweight particle burst for "Saved!").

**`KidTextField`** — the **only** text input allowed in kid UI (all apps; NotePad builds its editor on it): custom `TextToolbar`/context menu limited to Cut / Copy / Paste / Select all (no Share, Web search, Translate or `PROCESS_TEXT` actions — those are ungated exits); plain-text paste only; no `contentReceiver` (refuses keyboard GIFs/stickers/images); IME `IME_FLAG_NO_PERSONALIZED_LEARNING` via `InterceptPlatformTextInput`; excluded from Autofill; hardware shortcuts only for features whose flags are on. (Exact Compose APIs for toolbar/IME interception: verify at scaffold — UNCONFIRMED.)

### 7.5 Motion
- Springs from the expressive `MotionScheme`; press = scale 0.9 spring; selection = shape morph; screen transitions = shared-element/container transforms where cheap.
- **Performance rules**: animate via `graphicsLayer {}` lambdas / draw-phase reads; zero recompositions when idle; no infinite animations on idle screens except subtle, low-frequency ambient effects that pause in `onStop`.
- **Accessibility**: if system animator duration scale = 0 ("Remove animations") → no motion at all; if `common.calm_motion` → short fades only, no particles/bounce.

### 7.6 Sound & haptics
- `SoundPool` with short bundled OGG clips (custom or CC0 — keep a `docs/licenses/sounds.md` provenance list). Categories: tap, tool-select, pop, save-chime, undo-whoosh, error-boop. Max ~10 clips per app, total < 300 KB.
- **Kid mute button**: always visible in each app's top bar when `common.sounds` is on; state persisted. The parent master switch (`common.sounds`) removes all sounds *and* the mute button.
- Haptics: Compose `LocalHapticFeedback` (`Confirm`, `Reject`, `ToggleOn`, `SegmentTick`) or `VibrationEffect.Builder` with presets/basic envelopes (auto-fallback; exact API level UNCONFIRMED — verify at scaffold, else use `VibrationEffect.createPredefined`). Never `WaveformEnvelopeBuilder` without a support check. Respect system haptic settings and `common.haptics`.

### 7.7 About screen (Cat Dad Studios standard)
- Copy `~/.claude/templates/StudioAboutScreen.kt` into `:core:designsystem` (package `studio.catdad.jr.core.designsystem.about`), same as Plinth/TCTracker did. It provides the peeking `CatMascot` header band, centred app identity, version + "Email us" pills, and the optional "More from Cat Dad Studios" row.
- Lives **inside the parent area only** (it contains `mailto:` and store links, which take the user out of the app — Families policy wants adult action for that).
- Parameters for each app: `appName` = store title, `version` = `BuildConfig.VERSION_NAME`, `tagline` = per-app spec, `studioName = "Cat Dad Studios"`, `contactEmail = "catdadstudios@gmail.com"`, `appIcon` = the app's icon, `moreApps` = **`emptyList()` in v1**. Cross-promoting our own apps may count as ads for the Play "Contains ads" declaration and Families ad rules (UNCONFIRMED). Before ever enabling it, check the Play Console Ads declaration help; if it's allowed, the row lists the other three CatDad Jr apps, each opening `market://details?id=…` behind the per-action PIN gate (§6.5).
- If `material-icons-core` is unavailable in the current Compose BOM, replace `Icons.Filled.*` with bundled Material Symbols vector drawables.
- Below the About content (parent area only): **Licences** screen (fonts, sounds, Apache/OFL notices) and the privacy statement.

### 7.8 App icons
Adaptive icons with **monochrome layer** (themed icons) for every app. Design direction: the app's tool glyph (brush / pixel heart / notebook / house) on its signature colour, with a subtle cat-ear notch motif shared across the suite so the four read as a family. Final icon design is a separate design pass.

---

## 8. Storage, saving, sharing (`:core:storage`)

### 8.1 Locations
- Creations: app-private `filesDir/creations/<uuid>/` (Android file-based encryption protects at rest). Thumbnails in `filesDir/thumbs/`. Temp/share files in `cacheDir/share/`: on each `onStart` delete files older than 10 min; on cold start clear all. Never delete right after the share sheet returns, because the receiving app may read the URI later.
- Index: Room 3 DB (`creations.db`; NotePad's is `notes.db`, which also holds the content) with id, title (optional), created/modified, thumbnail path, format version, flags (favourite, coloring-page origin, etc.).
- **No app-level encryption of creations** in v1 (decided: low value, adds key-loss risk). The PIN and parental settings are the only "secret" material (§6.3).

### 8.2 Document container
- **Working format** (what autosave writes) is chosen per app for speed: a per-document folder of atomically written files (SketchPad), a ZIP (PixelPad), or Room rows + attachment files (NotePad). It must still carry the versioned manifest below (as a file or DB columns).
- **Interchange format** (export/import/backup-to-file) is always a **versioned ZIP container** (`manifest.json` + payload files); format specifics in per-app specs. *(Amended 2026-12-07 after the per-app specs: rewriting a large ZIP on every autosave is too slow for SketchPad, and NotePad is DB-native.)*
- `manifest.json`: `{ "format": "catdad.<app>", "formatVersion": <int>, "minReaderVersion": <int>, "app": "<versionName>", "created": ..., "modified": ... }`.
- Readers check `formatVersion`; run forward migrations; **refuse unknown majors** (quarantine instead of crashing).

### 8.3 Untrusted-input hardening (any file we didn't just write — imports, restored data, corrupted saves)
- ZIP: reject entries with absolute paths, `..`, or symlinks (**zip-slip**); cap entry count (e.g. 512), per-entry uncompressed size, total uncompressed size, and compression ratio (**zip-bomb**).
- Images: decode with `ImageDecoder` + `setTargetSize`/`OnHeaderDecodedListener` enforcing max dimensions (per-app cap, e.g. 4096²) and `ALLOCATOR_SOFTWARE` when we need pixels; reject >100 MB sources.
- JSON: kotlinx.serialization with `ignoreUnknownKeys = true`, explicit size limits, no polymorphic class loading from input.
- Never trust filenames/MIME from imports; generate our own names.

### 8.4 Autosave & crash safety
- Debounced autosave (~2 s after last edit) + on `onStop` + before navigation away.
- **Atomic writes**: `AtomicFile` (or temp + `fsync` + rename); keep the previous good version as `.bak` until the new write is verified (re-read manifest).
- Saves run off the main thread; the UI never blocks; a tiny "saving…" indicator for parents/debug only — kids just see a soft "Saved!" burst on explicit saves.

### 8.5 Save to Photos (`common.save_to_gallery`)
- MediaStore insert into `Pictures/CatDad <App>/` with `IS_PENDING=1` → write PNG → `IS_PENDING=0`. **No storage permission** needed.
- File names: `<App>_<yyyyMMdd_HHmmss>.png`. No child's name or text content in filenames/metadata. Strip/never add EXIF location.

### 8.6 Share (`common.share`, parent-gated)
- Write export to `cacheDir/share/`, expose via `FileProvider` (`exported=false`, `grantUriPermissions=true`, narrow `<cache-path>`), `ACTION_SEND` with `ClipData` + `FLAG_GRANT_READ_URI_PERMISSION`, `Intent.createChooser`.
- Show the PIN gate first unless the parent turned that off (§6.5).

### 8.7 Import (`common.import_photos`)
- `ActivityResultContracts.PickVisualMedia(ImageOnly)` — **no `READ_MEDIA_*` permissions ever** (Play policy).
- Copy the picked image into app storage immediately (downscaled per §8.3); never keep a long-lived URI grant.

### 8.8 Backup
- `android:allowBackup="true"` with `dataExtractionRules`:
  - `<cloud-backup disableIfNoEncryptionCapabilities="true">`: include creations + index + feature flags; **exclude** `parental.pb`, Keystore-dependent files, caches, diagnostics.
  - `<device-transfer>`: same includes/excludes.
  - `<cross-platform-transfer>` (Android 16+): if the platform default without this section would transfer app data, declare it with the same excludes; WP-C01 fix pass determines this from the official docs and the `catdad.security` backup check enforces the result.
  - PIN state lives at `datastore/parental.pb` under `noBackupFilesDir`, and backup rules still exclude it explicitly (belt and braces).
- This is Android's own backup to the user's Google account — the app itself sends nothing. (Owner can flip to `allowBackup=false` if preferred; noted as open question in README.)

---

## 9. Security & privacy baseline (MANDATORY for every app)

### 9.1 Permissions
**Forbidden in every merged manifest** (build fails, §9.6): `INTERNET`, `ACCESS_NETWORK_STATE`, `ACCESS_WIFI_STATE`, `ACCESS_LOCAL_NETWORK`, `com.google.android.gms.permission.AD_ID`, any location, `READ_MEDIA_*`, `READ/WRITE_EXTERNAL_STORAGE`, `MANAGE_EXTERNAL_STORAGE`, `READ_CONTACTS`, `READ_PHONE_STATE`, `CAMERA`, `RECORD_AUDIO`, `SYSTEM_ALERT_WINDOW`, `QUERY_ALL_PACKAGES`, `ACCESS_HIDDEN_PROFILES`, `BIND_ACCESSIBILITY_SERVICE` (declaring one), `REQUEST_INSTALL_PACKAGES`, `POST_NOTIFICATIONS` (no notifications to children).
**`VIBRATE` is permitted, not required.** An app's security-plugin allowlist includes `VIBRATE` only if it uses `Vibrator`/`VibrationEffect` directly; Compose `LocalHapticFeedback` alone doesn't need it.
Each app spec lists any **additional** allowed permissions explicitly; anything not listed is forbidden. Library-injected permissions are removed with `tools:node="remove"` *and* the dependency is reviewed.

### 9.2 Components & intents
- Every component `android:exported="false"` except the entry activity (and Launcher's HOME activity).
- `<application android:intentMatchingFlags="enforceIntentFilter">` (Android 16 Safer Intents).
- Never call `Intent.removeLaunchSecurityProtection()`. Never launch an `Intent` taken from another intent's extras.
- `PendingIntent.FLAG_IMMUTABLE` always.
- No `ContentProvider` other than `FileProvider` (non-exported) and the known-safe AndroidX entries below.
- **Known-safe merged entries** (allowed by the §9.6 checks; anything else fails the build):
  - `uses-permission ${applicationId}.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION` (signature-level, from `androidx.core`)
  - `androidx.startup.InitializationProvider` (`exported=false`)
  - `androidx.profileinstaller.ProfileInstallReceiver` (exported but guarded by `android.permission.DUMP`; needed for Baseline Profiles)
  - App Startup `<meta-data>` initializers merged under `InitializationProvider` (e.g. `androidx.lifecycle.ProcessLifecycleInitializer`, `androidx.profileinstaller.ProfileInstallerInitializer`); `EmojiCompatInitializer` excepted (below)
  - `<queries>`: one `<intent>` with only the action `android.intent.action.TTS_SERVICE` (from `:core:speech`, which lists the text-to-speech engines with it). Every other `<queries>` entry in a merged manifest (`<package>`, `<provider>`, any other `<intent>`), in an app or a library module, fails the build unless the app's spec lists it and its build allowlists it with that section (for example the Launcher's entries, 04 §7.2). *(Amended 2026-12-09, WP-C07 review: `<queries>` was listed but not checked before.)*
  - Debug variants only: Compose tooling `androidx.compose.ui.tooling.PreviewActivity` (exported; never allowed in release)
- **Remove `androidx.emoji2`'s `EmojiCompatInitializer`** (`tools:node="remove"` on its `<meta-data>` in a core library manifest). It would load a downloadable emoji font through Google Play Services, and system emoji on API 36+ is enough.
- Dynamic receivers are registered with `RECEIVER_NOT_EXPORTED`, never `RECEIVER_EXPORTED`.

### 9.3 Data
- No analytics, crash reporting, remote config, ads, or "rate us" flows. No accounts. No identifiers collected.
- Local diagnostics only (`:core:diagnostics`), rotated, max 256 KB, viewable/copyable by the parent:
  - uncaught exceptions: **exception class names and stack frames only; messages are dropped** (they often contain user text, SQL/FTS queries or package names);
  - `ApplicationExitInfo`: **reason, status, importance, timestamp only**, never `getDescription()` or `getTraceInputStream()`;
  - a test plants note text and a package name and asserts that neither appears in diagnostics output.
- Release builds: strip `Log.v/d/i` via R8 `-assumenosideeffects`; never log user text, PINs, file contents, or installed-app lists.
- No `security-crypto` (deprecated). If encryption is ever needed: Keystore AES-GCM or Tink with Keystore-wrapped key.

### 9.4 UI security
- `FLAG_SECURE` on parent-area and PIN screens only, including their dialog/sheet/popup windows (§6.1). Not on canvases, since parents may legitimately screenshot art.
- All kid text input uses `KidTextField` (§7.4), so the system text toolbar can't be used as an ungated way out of the app.
- Parent-gate every exit from the app (share, links, mail, store) and every destructive bulk action.

### 9.5 Supply chain
- Pinned versions in `libs.versions.toml`; **Gradle dependency verification** (`verification-metadata.xml`, sha256 + PGP where available); wrapper `distributionSha256Sum`.
- **Dependency policy**: AndroidX, Kotlin/JetBrains, Google Dagger/Hilt, and test-only libraries are pre-approved. Any other runtime library needs: licence check (Apache-2.0/MIT/BSD/OFL — **no GPL/LGPL/AGPL** in the app), maintenance check, and a scan proving it contains no network client/telemetry. Record decisions in `docs/licenses/dependencies.md`.
- No Google Play Services / Firebase / ML Kit dependencies (they bring network + telemetry).
- Play App Signing; upload keystore never in the repo (path + passwords from env vars or an ignored `keystore.properties`).
- Do **not** enable Play "automatic integrity protection" or LVL licensing unless verified to add no permissions/network code (accept piracy risk for v1).

### 9.6 Build-failing security checks (`catdad.security` plugin + CI)
1. Merged-manifest permission check against §9.1 + per-app allowlist (+ the known-safe entries in §9.2).
2. Exported-component audit (only the allowed entry points + the known-safe entries in §9.2).
3. Dependency deny-list on the resolved runtime classpath: `okhttp`, `retrofit`, `ktor-client`, `firebase`, `play-services`, `gms`, `mlkit`, `crashlytics`, `sentry`, `bugsnag`, `appsflyer`, `adjust`, `facebook`, `admob` …
4. `dataExtractionRules` present and excludes `parental.pb`.
5. Lint: `MissingExplicitUriGrant`, `ExportedReceiver`, `UnsafeIntentLaunch`, `UnspecifiedImmutableFlag`, etc. as errors.
6. Release APK check: `debuggable=false`, no `android:usesCleartextTraffic`, no network-security-config needed.

### 9.7 Compliance (engineering view — not legal advice)
- **Play Families**: target audience = children's age bands only (5 & under, 6–8, 9–12 as appropriate — owner chooses per app in Console); IARC rating; Data safety = **"No data collected, no data shared"**; privacy policy URL (hosted by the studio). Register under Android developer verification.
- **COPPA (amended rule, compliance date 2026-04-22)**: with no network and no SDKs, nothing is "collected online". Keep it that way; any future network feature requires a full COPPA review first.
- **US state app-store laws** (Texas in force; Alabama & California 2027-01-01; Utah 2027-05-06; Louisiana 2027-07-01): accurate age rating; adding purchases/ads later would be a "significant change". Play Age Signals API is **not** used in v1.
- **UK Children's Code / EU DSA minors guidelines** as design benchmarks: high-privacy defaults, no nudges/streaks/notifications, no engagement loops, parental controls visible to the child (the "Grown-ups" button is visible), short written DPIA in `docs/compliance/dpia.md` stating nothing leaves the device.

---

## 10. Quality: testing, performance, accessibility

### 10.1 Tests (definition of done for every feature)
- **Unit tests** (JVM): algorithms (fill, Bresenham, encoders, PIN hashing w/ fake Keystore, lockout schedule incl. clock/boot tampering), repositories, serializers, migrations.
- **Compose UI tests**: main flows; **flag-matrix test** (§5.2 rule 7) for every `FeatureKey`; parent gate flows (wrong PIN, lockout, recovery).
- **Screenshot tests**: key screens × {Large/Medium/Standard UI size} × {Signature, Night Sky} × {phone portrait, tablet landscape} × {feature preset Little, Big Kid}.
- **Security tests**: manifest/permission check (§9.6), backup-rules test, zip-slip/zip-bomb/oversized-image fixtures for every importer.
- **Macrobenchmarks**: cold start, editor open, stroke/frametime, gallery scroll. Baseline + Startup Profiles committed.

### 10.2 Performance budgets (mid-range 2024 device, release build)
| Metric | Creative apps | Launcher |
|---|---|---|
| Cold start to first frame | ≤ 600 ms | ≤ 350 ms |
| Jank (slow frames) during core interaction | < 1 % | < 1 % |
| Idle CPU on home/gallery | ~0 (no running animations) | ~0 |
| Memory (steady) | per-app budget in spec | ≤ 120 MB PSS |

### 10.3 Accessibility
- Every icon has a `contentDescription`; TalkBack can operate every kid feature; Switch Access works; font scale 200 % doesn't clip; high-contrast/outline text respected; never colour-only state.

### 10.4 Device matrix
Emulators: Android 16 and 17 phone (gesture + 3-button nav), 10" tablet, foldable (book posture). Physical (when available): one Pixel, one Samsung tablet (S-Pen for SketchPad/NotePad).

---

## 11. Build order & milestones (whole suite)

| Milestone | Content | Can run in parallel? |
|---|---|---|
| **M0 — Foundation** | Repo scaffold, convention plugins, security checks, `:core:designsystem`, `:core:features`, `:core:parental`, `:core:storage`, `:core:diagnostics`, `:core:testing`, a tiny "sample" screen exercising gate + flags. | No — everything depends on it. |
| **M1** | SketchPad MVP (+ `:core:canvas`, `:core:ink`) | — |
| **M1′** | PixelPad MVP | Yes, parallel with M1 (no shared canvas code) |
| **M1″** | Launcher MVP | Yes, parallel with M1 (independent) |
| **M2** | NotePad MVP (reuses `:core:ink` from M1, WP-S02a/S02b) | After M1's core modules stabilise |
| **M3** | Advanced (parent-toggled) features per app | Per app |
| **M4** | Polish: icons, sounds, screenshot suite, baseline profiles, Play listings, DPIA, privacy policy | Per app |

Each per-app spec breaks its MVP/advanced work into numbered work packages sized for one coding-subagent task each.

---

## 12. Working with coding subagents
Every coding task brief **must** include (or link) `docs/agents/SUBAGENT-BRIEFING.md`, which contains the security rules above in imperative form, the model/effort policy, and the definition of done.

---

## 13. M0 work packages (foundation — everything else depends on these)

Every M0 WP follows `docs/agents/SUBAGENT-BRIEFING.md`. Model policy: complex/risky → **Opus 5.5 · max**; simpler UI → **Fable 5.2** (effort as listed).

| WP | Scope | Depends on | Acceptance criteria | Model · effort |
|---|---|---|---|---|
| **WP-C01** | Repo scaffold: `settings.gradle.kts`, version catalog, wrapper with `distributionSha256Sum`, `verification-metadata.xml`, convention plugins (§3.1) incl. **`catdad.security`** (§9.6 checks 1–6, known-safe list §9.2, dependency deny-list) and `catdad.jvm.library`. Manifest + `dataExtractionRules` + `file_paths.xml` **templates** that app WPs copy. A CI script runs all checks. | — | Planting `INTERNET`, an exported receiver, an `okhttp` dependency, or a backup rule missing the `parental.pb` exclusion each fails the build with a clear message. Known-safe AndroidX entries pass. | Opus 5.5 · max |
| **WP-C02** | `:core:parental`: PIN hashing (§6.3), Keystore HMAC pepper, lockout with boot-count/elapsed logic (§6.4), recovery code, session rules (§6.5), PIN pad and hold-to-open `ParentButton`, `FLAG_SECURE` on all windows (§6.1). | C01, C05 (UI kit) | Unit tests: hash vectors, constant-time compare, lockout schedule, clock-change and reboot tampering, process-kill mid-attempt. UI tests: wrong PIN, lockout, recovery. Instrumented `FLAG_SECURE` test on dialogs and sheets. | Opus 5.5 · max |
| **WP-C03** | `:core:features`: `FeatureKey` registry (per-app opt-in + default overrides, §5.4), `FeatureFlags` DataStore, presets, dependency cascade, `FeatureGate`/`LocalFeatures`, **flag-matrix test helpers** (semantics-tree absence + gesture no-op assertions). Parent-panel features section. | C01 | Flag-matrix helper proven on a sample flag. Cascade and preset→Custom tests. Live update after leaving the parent area. | Opus 5.5 · max |
| **WP-C04** | `:core:storage`: `AtomicFile` helpers + `.bak`, ZIP reader/writer with zip-slip/zip-bomb limits, safe image decode (§8.3), MediaStore save (§8.5), FileProvider share with explicit grants + temp cleanup (§8.1/§8.6), Photo Picker import (§8.7), manifest/version checks + quarantine (§8.2). | C01 | Fixture tests: zip-slip, zip-bomb, oversized/huge-header images, truncated files, unknown major version → quarantine. StrictMode `detectImplicitUriPermissionGrant` clean. | Opus 5.5 · max |
| **WP-C05** | `:core:designsystem`: Expressive theme, brand + kid themes (§7.1), fonts (§7.2), UI-size system (§7.3), kid component kit incl. **`KidTextField`** (§7.4), motion and calm-motion (§7.5), `SoundPool` SFX + `MuteButton` + haptics (§7.6), `StudioAboutScreen` port (§7.7), licences screen. | C01 | Screenshot tests across themes × UI sizes. `KidTextField` toolbar shows only Cut/Copy/Paste/Select all, refuses image paste, and the no-learning IME flag is verified. Muting silences SFX and automatic speech. | Fable 5.2 · high (KidTextField part: Opus 5.5 · max) |
| **WP-C06** | `:core:diagnostics`: uncaught-exception + `ApplicationExitInfo` capture per §9.3 (class names/frames/reason only), rotation, parent viewer, "Copy diagnostics", crash-loop detector API (used by Launcher safe mode and SketchPad). | C01, C05 | The planted-content test (§9.3) passes. Rotation cap holds. Nothing logged in release except via this module. | Opus 5.5 · max |
| **WP-C07** | `:core:speech`: `SpeechEngine` (lazy init only when a speech feature is on, system-engine-only selection via `FLAG_SYSTEM`, offline-voice filter `!isNetworkConnectionRequired` and not `KEY_FEATURE_NOT_INSTALLED`, word-range callbacks, rate control, obeys the §5.4 sound rule). Declares the `<queries>` for `android.intent.action.TTS_SERVICE` in its own manifest. | C01, C03 | With `common.spoken_labels` off, no TTS is initialised. With only network voices available, it is silent and the parent area shows a hint. Unit tests with a fake engine. | Opus 5.5 · max |
| **WP-C08** | `:core:parental` parent-area scaffold (§6.7 sections 1–9 shell), first-run flow (§6.2), help/privacy/About/licences/diagnostics wiring. Plus a sample app exercising gate + flags end to end. | C02, C03, C05, C06 | First-run → PIN → recovery → preset works end to end on phone and tablet, after process death, in both orientations. | Fable 5.2 · high |

**Order:** C01 → (C03, C04, C05 in parallel) → (C02, C06, C07) → C08. App MVP work (M1/M1′/M1″) may start once C01, C03 and C05 land, but no app ships before all of M0 is done.

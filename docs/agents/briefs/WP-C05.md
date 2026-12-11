# WP-C05 brief: `:core:designsystem` (Playful Expressive theme + kid component kit)

**Spec:** `docs/specs/00-shared-platform.md` §13 WP-C05 row (acceptance), all of §7, §5.2 (removal rules), §5.4 (sound
rule), §10.1 and §10.3. Follow `_GENERIC-WP-BRIEF.md`. Reuse `:core:features` (`rememberFeatureEnabled`, `FeatureGate`,
`featureTag`, `CommonFeatures`) and `:core:testing` (`RobolectricComposeHost`, flag-matrix, `scrollThrough`); read
README §3.2.

The WP runs as **two parts, one after the other**:
- **Part A:** Fable 5.2 · high. Everything except `KidTextField`.
- **Part B:** Opus 5.5 · max. `KidTextField`, which is security-relevant (ungated exits) and gets an Opus review.

Your task prompt says which part you are. Don't do the other part's work. Part A leaves a clearly marked place for
`KidTextField`.

## Environment and sourcing constraints (binding)
- **No file downloads.** The network is for Gradle repositories and official docs pages only.
- **Fonts:** Nunito, Fredoka and Andika are **not** on this machine. Build the typography against a `KidFonts` /
  `res/font` slot that falls back to the system default (`FontFamily.Default`, or `SansSerif` where sensible) when the
  TTFs are missing. Write `docs/licenses/fonts.md` listing the exact files the owner must add (family, weights,
  official OFL source URL, licence) and the path to drop them in. Once the owner adds them, nothing else should change.
  Never use downloadable fonts or GMS font providers (§7.2).
- **Sounds:** don't download clips. Generate tiny **synthesized** clips (tap, tool-select, pop, save-chime,
  undo-whoosh, error-boop) as 16-bit mono PCM WAV with a small deterministic JVM generator committed in the repo (a
  Gradle task or test-fixture tool is fine; commit the generated files). Keep the total under 300 KB. Log them in
  `docs/licenses/sounds.md` as "original, generated in-repo". The owner can replace them later.
- **About screen:** copy `C:\Users\senal\.claude\templates\StudioAboutScreen.kt` (read-only source, outside the repo)
  into `studio.catdad.jr.core.designsystem.about` exactly as §7.7 says: `moreApps = emptyList()` in v1, and the parent
  area only. Keep its look. Adapt only the package and any API changes the current BOM forces. If `Icons.Filled.*` /
  material-icons are unavailable, use bundled vector drawables.
- **Material 3 Expressive:** check the real entry point (e.g. `MaterialExpressiveTheme`, `MotionScheme.expressive()`)
  against the Material 3 version that the catalog BOM resolves to. Read the AAR's classes/API, or developer.android.com.
  Never guess an API; mark anything you couldn't check as UNCONFIRMED.

## Part A scope
1. **Theme (§7.1).**
   - Brand seed schemes for the four apps, plus the kid themes (Signature, Ocean, Jungle, Candy, Sunset, Night Sky =
     dark), and the "Follow system" mapping.
   - Generate the tonal schemes offline. Either use M3's own `dynamicColorScheme`-free tonal algorithm if the library
     exposes it, or hand-commit the schemes as code. No runtime colour library.
   - A contrast test asserts WCAG AA (≥ 4.5:1) for every on-colour/colour text pair, and ≥ 3:1 for UI, in every scheme.
2. **Typography (§7.2):** kid text ≥ 20sp and the parent M3 scale; a 200% font-scale screenshot is included.
3. **UI-size system (§7.3):**
   - Large/Medium/Standard tokens, with the absolute minimums (kid 56dp, parent 48dp) enforced by a test helper.
   - Preset defaults from `AgePreset`.
   - Left-handed mirroring support (a CompositionLocal).
4. **Kid component kit (§7.4), except `KidTextField`:** `KidToolButton`, `KidColorSwatch` (pattern overlay +
   long-press spoken name hook), `KidIconButton`, `KidDialog`, `KidConfirm` (+ 5 s undo snackbar), `GalleryGrid`,
   `MuteButton`, `ParentButton` (hold-to-open: only the gesture/visual; WP-C02 wires the PIN), `UndoRedoPair`,
   `CelebrationBurst`, and the kid theme picker (big swatch cards).
   - Never encode state by colour alone.
   - Every component has content descriptions and roles.
5. **Motion (§7.5):**
   - Expressive springs.
   - "Remove animations" (animator duration scale 0) means **no motion**; `common.calm_motion` means fades only, no
     particles or bounce.
   - Zero recompositions when idle (prove it for the main components with a recomposition-count test).
   - `CelebrationBurst` draws in the draw phase and pauses in onStop.
6. **Sound & haptics (§7.6, §5.4):**
   - A `SoundPool`-backed `KidSounds` with the six categories. Lazy-load it; release it in onStop/onDestroy.
   - `MuteButton` state is persisted (a DataStore entry or the features store; justify the choice).
   - **Sound rule:** `common.sounds` off removes all sounds AND the mute button (composed out). The kid mute silences
     SFX and **automatic** speech. Expose an `AutomaticSpeechGate` for WP-C07's `SpeechEngine` to consult; explicitly
     requested speech is governed by its own flag.
   - Haptics through `LocalHapticFeedback` plus `common.haptics`; respect the system setting.
7. **Licences screen + privacy statement** (parent area). It lists the fonts (once present), sounds, and the
   Apache/OFL/MIT notices of the bundled libraries.
8. **Screenshot tests (Roborazzi, offline, via Robolectric):**
   - Key components × {Large, Medium, Standard} × {Signature, Night Sky} × {phone portrait, tablet landscape}.
   - Commit the reference images. Keep the matrix reasonable: well under 200 images.
   - If the Roborazzi library is missing from `verification-metadata.xml`, add it per README §7. Roborazzi's Gradle
     plugin is third-party and banned by WP-C01, so drive capture with the library's JUnit rule/API and a system
     property, and add a `recordRoborazzi`-like Gradle task in the convention plugin if needed. Document it.
9. **Flag-matrix:** for `common.sounds` (mute button), `common.kid_theme_picker` (picker) and `common.calm_motion`
   (no particles), use the `:core:testing` matrix.

## Part B scope: `KidTextField` (§7.4, Opus · max)
- **The only kid text input.** Custom `TextToolbar`/context menu limited to **Cut, Copy, Paste, Select all**: no Share,
  Web search, Translate, Autofill, `PROCESS_TEXT` or any OEM extra.
  - This must hold for the long-press floating toolbar, the M3/Compose 1.13 text context menu (check the current
    API: e.g. `TextContextMenu`/`AppendTextContextMenuComponents`; UNCONFIRMED until checked), drag handles, the
    hardware keyboard and mouse right-click.
- **Plain-text paste only.** No `contentReceiver`, so keyboard GIFs, stickers and images are refused (and the IME is
  told so).
- **IME:** `IME_FLAG_NO_PERSONALIZED_LEARNING` via `InterceptPlatformTextInput`. No autofill (excluded from Autofill
  semantics); no suggestions for spell-check if that can be disabled per field (report it).
- **Hardware shortcuts:** only for features whose flags are on (take a set of allowed shortcuts from the caller).
- **Built on `BasicTextField(TextFieldState)`,** so NotePad's SpanStore (spec 03) can layer on it. Expose
  `TextFieldState` and an `outputTransformation` hook.
- **Tests (Robolectric):**
  - Toolbar/menu items are exactly the 4 allowed ones, on the long-press and right-click paths.
  - Image/rich content commits are refused; a paste of HTML/styled text lands as plain text.
  - The `EditorInfo` has the no-learning flag.
  - The field isn't an autofill target.
  - `PROCESS_TEXT` activities resolvable on the device never appear (install a shadow activity that handles
    `PROCESS_TEXT` and assert it's absent).
- **Muting silences SFX and automatic speech:** test it with Part A's `AutomaticSpeechGate`.

## Acceptance (WP row)
- Screenshot tests across themes × UI sizes.
- `KidTextField`'s toolbar shows only Cut/Copy/Paste/Select all, image paste is refused, and the no-learning IME flag
  is verified.
- Muting silences SFX and automatic speech.
- Both CI scripts pass; verification metadata is strict and updated.

## Report (≤ 50 lines), per `_GENERIC-WP-BRIEF.md`
Also include: the component API list, the Expressive APIs actually used (with how you verified them), the font
fallback status, and what WP-C02/C07/C08 and the apps must wire.

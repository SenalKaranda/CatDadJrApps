# CatDad Jr build guide

How to build the monorepo, how the build-failing security checks work, how to declare an exception,
and how to add or update a dependency without weakening dependency verification.

Background: `docs/specs/00-shared-platform.md` §2 (stack), §3 and §3.1 (modules, convention plugins),
§9 (security baseline), §9.6 (build-failing checks). Rules for coding agents:
`docs/agents/SUBAGENT-BRIEFING.md`.

> **Never weaken a security check to get a green build** (briefing §1.10). Fix the cause, or stop and
> report. The only supported exception is the per-module `catdadSecurity { }` allowlist (section 5).

## 1. Requirements

| What | Needed | Notes |
|---|---|---|
| JDK | 21 or newer (verified with Temurin 25.0.3) | `JAVA_HOME` must be the JDK root, not its `bin` folder. Gradle never downloads a JDK. Bytecode is always Java 17. Compiling works on 17, but the Robolectric tests of `check` run Android 17 (SDK 37) code, which needs Java 21. |
| Android SDK | platform `android-37.1`, build-tools `36.0.0` | Found through `ANDROID_HOME` or `local.properties` (`sdk.dir=...`, git-ignored). AGP never installs packages: a missing one is an error. |
| Gradle | 9.9.3, through `./gradlew` only | `distributionSha256Sum` is pinned in `gradle/wrapper/gradle-wrapper.properties`. |
| Network | build time only | `google()`, `mavenCentral()`, the Gradle plugin portal (for `kotlin-dsl` only) and `services.gradle.org` (wrapper). The apps themselves never use the network. |

## 2. Build commands

```bash
./gradlew :build-logic:convention:check   # tests of the build logic itself
./gradlew check catdadSecurityReport      # every module: unit tests, lint, security checks; prints the reports
./gradlew assembleRelease bundleRelease   # release APK and AAB: R8, the security checks, lintVitalRelease, the package check
bash scripts/ci.sh                        # all three, as CI runs them (Linux, macOS, Git Bash)
powershell -File scripts\ci.ps1           # the same on Windows
```

- `./gradlew check assembleRelease catdadSecurityReport` in one run also works and runs every security
  check. But AGP then skips `lintVitalRelease`, because `lint` is in the same run, and `lint` only
  analyses the debug variant. The CI scripts therefore run `check` and `assembleRelease bundleRelease`
  separately.
- The CI scripts fail if `gradle/verification-metadata.xml` changed during the run (sha256 before and
  after), and refuse `--write-verification-metadata`: updating the file is a separate, reviewed step
  (section 7), run with `./gradlew` directly.
- Run Gradle from the repository root. `build-logic/` refuses to build on its own, because dependency
  verification would not apply there.
- If Windows blocks the script, add `-ExecutionPolicy Bypass` to that one `powershell` call.
- The configuration cache is on and strict (`problems=fail`): build logic that is not compatible fails.
- `assembleRelease` produces unsigned APKs. Signing is not set up yet; keystores never go in the repo.

Where to look after a build:

| Output | Path |
|---|---|
| Security report per variant | `<module>/build/reports/catdad-security/<variant>.txt` |
| Package check of the final APK / AAB | `<module>/build/reports/catdad-security/<variant>-apk.txt`, `<variant>-bundle.txt` |
| All variants in one file (`catdadSecurityReport` also prints it) | `<module>/build/reports/catdad-security/security-report.txt` |
| Lint | `<module>/build/reports/lint-results-debug.html` |
| Which manifest injected an element | `<module>/build/outputs/logs/manifest-merger-<variant>-report.txt` |

## 3. Layout

```
settings.gradle.kts               repositories (declared only here), content filters, verification guard
build.gradle.kts                  every Gradle plugin, once, with `apply false`; applies the module guard (catdad.root)
gradle.properties                 configuration cache, strict verification, no JDK / SDK downloads
gradle/libs.versions.toml         every version, with the reasoning in comments
gradle/verification-metadata.xml  sha256 of every artifact the build may use (section 7)
gradle/compose-stability.conf     shared Compose stability configuration
build-logic/convention/           the catdad.* convention plugins, the security checkers and their tests
build-logic/classguard/           the class-file reader and the constant-call check: one source folder, compiled into build-logic and into :core:testing (section 3.6)
templates/app/                    manifest, backup rules, FileProvider paths, R8 rules and the guard test to copy (section 6)
core/features/                    parent feature toggles: registry, common flags, features.pb store, Compose API, Features section
core/testing/                     test support (test configurations only): FakeFeatureFlags, flag-matrix and touch-target helpers, class guards, window watch (section 3.8)
core/storage/                     atomic files + .bak, quarantine, documents (ZIP / folder), safe images, save, share, import
core/designsystem/                theme, UI sizes, kid component kit, sounds + mute + haptics, About / licences / privacy (section 3.4)
core/parental/                    parent PIN: store + lockout, recovery code, session, gates, PIN screens, FLAG_SECURE windows (section 3.5)
core/diagnostics/                 local crash / exit log, crash-loop detector, DiagLog, the parent's diagnostics viewer (section 3.6)
core/speech/                      offline-only system text-to-speech: spoken labels, letter echo, read-aloud (section 3.7)
core/parentarea/                  the parent area's scaffold and nine sections, the first run, the "first run finished" marker (section 3.8)
core/app/                         the app shell: composition root, activity base, the root that puts first run / parent area / kid UI on screen (section 3.8)
sample/                           proof app built from the templates; never published
scripts/ci.sh, scripts/ci.ps1     CI entry points
```

Convention plugins (a module applies these, never AGP or Kotlin plugins directly):

| Plugin id | For | What it does |
|---|---|---|
| `catdad.android.application` | app modules | AGP with built-in Kotlin; compileSdk 37.1, minSdk 36, targetSdk 37 (from the catalog); Java 17 bytecode; release = R8 + resource shrinking, not debuggable; JVM tests on the JUnit Platform; applies `catdad.security`. |
| `catdad.android.library` | `core:*` and feature libraries | Same SDK levels, lint and tests; applies `catdad.security`. |
| `catdad.compose` | on top of either | Compose compiler plugin, Compose BOM on every classpath, the stability file. Adds no tooling dependency. |
| `catdad.jvm.library` | pure JVM modules | Kotlin/JVM, Java 17 API and bytecode, JUnit Platform; applies `catdad.security` (dependency deny-list). |
| `catdad.robolectric` | on top of an Android module | JVM tests with Robolectric, offline (section 3.1): the verified `android-all-instrumented` jar, `robolectric.offline`, the JUnit 4 stack on the JUnit Platform, Android resources in unit tests, and `ui-test-manifest` for the unit tests of Compose libraries. |
| `catdad.serialization` | on top of any of the three | The kotlinx.serialization compiler plugin and `kotlinx-serialization-json`. Generated serializers only (00 §8.3). |
| `catdad.baselineprofile` | reserved | **Placeholder**: logs a warning and configures nothing. Its work package replaces it. |
| `catdad.security` | applied by the three above | The checks in section 4. Modules that use no convention plugin (a `com.android.test` module, a plain `java-library`) apply it directly. |
| `catdad.root` | the root project only | The module guard: every project that applies an Android plugin (application, library, test, dynamic-feature, KMP library) or `java`, `java-library`, `application`, Kotlin JVM or Kotlin Multiplatform must also apply `catdad.security`, or configuration stops. `catdad.security` in turn refuses to run when the root project does not apply `catdad.root`. Exempt: the root project and the included `build-logic` build. The guard runs after all projects are evaluated and again when the task graph is ready (plugins applied in `afterEvaluate` count). A `buildSrc` directory and any included build other than `build-logic/` stop the build. Asset packs (`com.android.asset-pack`, `asset-pack-bundle`), AI packs, fused libraries, SDK bundles and Kotlin Multiplatform modules are refused by `catdad.security` until it can audit them. AGP's internal plugin ids behind the public ones (`com.android.internal.application`, …) are guarded and checked the same way, so applying one directly does not escape. Registers the security ledger (section 4). |

The plugins also fail the build if the Kotlin Gradle plugin on the classpath is not the catalog's version.

### 3.1 JVM tests with Robolectric (offline)

Robolectric runs JVM tests (Compose UI tests included) on an instrumented Android framework jar,
`org.robolectric:android-all-instrumented`. Left alone it downloads that jar from Maven Central while the
tests run, outside Gradle and outside dependency verification. `catdad.robolectric` prevents that:

- The jar is an ordinary Gradle dependency (configuration `catdadRobolectricSdk`), pinned in the catalog
  (`robolectric-androidAll`) and verified by `gradle/verification-metadata.xml`.
- Every test task gets `-Drobolectric.offline=true` and `-Drobolectric.dependency.dir=<the jar's directory in
  the Gradle cache>`. Robolectric then uses its `LocalDependencyResolver`, which only looks in that directory.
- Robolectric's downloader (`org.robolectric:plugins-maven-dependency-resolver`) is excluded from every
  configuration of a module that applies `catdad.robolectric`, so it is never resolved and is not in
  `gradle/verification-metadata.xml`: a test JVM without the properties fails instead of downloading, and strict
  verification refuses the downloader wherever else it might turn up. `RobolectricOfflineTest` in
  `:core:features` checks the test side on every run.
- Tests run on the target SDK (Robolectric's default), and only that SDK's jar is available:
  `robolectric-sdk` must equal `android-targetSdk` (the plugin checks it). A test with `@Config(sdk = …)`
  for another level fails with "Unable to locate dependency".
- After a Robolectric or targetSdk update, take the jar version for the SDK from Robolectric's
  `org.robolectric.plugins.DefaultSdkProvider` (`javap -c` on the class in the Robolectric jar: e.g. SDK 37 is
  `17-robolectric-16653203-i7`), update `robolectric-sdk` and `robolectric-androidAll` together, then the
  verification metadata (section 7).

Compose UI tests use `createComposeRule()` from `androidx.compose.ui.test.junit4.v2`. In library modules the
rule's host activity comes from `ui-test-manifest`, merged into the unit-test manifest only. App modules run
their unit tests on the app's own merged manifest; adding `ui-test-manifest` there would put an exported test
activity into the debug APK, so their tests register the activity with Robolectric instead:
`@get:Rule(order = 0) val host = RobolectricComposeHost()` (from `:core:testing`) before the compose rule.
`:core:testing` is for `testImplementation` / `androidTestImplementation` only. The security check enforces
it: `project(":core:testing")` on an app's runtime classpath fails every variant, and in shipping variants so
do androidx.test, Compose `ui-test*`, JUnit and Robolectric (`dependency.test-code`, section 4).

### 3.2 Feature toggles (`:core:features`)

The contract other work packages build on; details in the KDoc of `FeatureFlags` and `FeatureFlagsStore`.

- Kid-facing UI reads `applied` (through `ProvideFeatures`); the parent's Features section edits `state`.
  Until `features.pb` has been read, **every feature is off**: an entry point that runs at cold start
  (intent, app shortcut, deep link) calls `awaitLoaded()` before it checks a flag.
- **The parent area (WP-C08) must call `applyPendingChanges()` on every way out**: back / up, the PIN
  session timing out, and `onStop` while the parent area is shown. Call it from the parent-area scaffold, not
  from a screen, so no exit is missed. Until then the kid UI keeps the old values (00 §5.2 rule 6).
- Calls run in call order (one queue). Click handlers start them with `CoroutineStart.UNDISPATCHED`, as
  `FeaturesSection` does, so a switch flipped just before leaving is queued before the exit's apply.
- A corrupt file, or one with an unknown version or preset, gives the LITTLE values, and `FeaturesSection`
  shows the parent a "settings were reset" notice until it is dismissed. A read error (IO) is retried;
  meanwhile everything stays off. A future field that restricts anything must bump
  `StoredFeatures.FORMAT_VERSION` (older readers drop unknown fields).
- Flag-matrix screen cases (`:core:testing`) scroll every scroll container through; what the matrix
  cannot see is listed in the KDoc of `flagMatrix`.

### 3.3 Files, documents, share and import (`:core:storage`)

The contract other work packages build on (00 §8, WP-C04); details in the KDoc. Every call returns a
`StorageResult`: success, or a `StorageError` (`NotFound`, `Io`, `Rejected(reason)`, `Quarantined(reason, id)`,
`Denied` when a parent gate said no) whose `Rejection` codes never carry a message or user content. Nothing throws on
untrusted input.

- **One instance per process**, in the app's composition root: `QuarantineStore.create(context, io)`,
  `AtomicFiles(io, quarantine)`, `DocumentArchives(atomicFiles, quarantine)`,
  `DocumentFolders(atomicFiles, quarantine, io)`, `SafeImageDecoder(Dispatchers.Default)`,
  `ShareCache.create(context, io)`, `Sharer.create(context, "<App>", shareCache)`,
  `GallerySaver.create(context, "<App>", io)`, `PhotoImporter.create(context, io, Dispatchers.Default)`.
- **Atomic files:** `AtomicFiles.write(file, verify = …) { out -> … }` and `read(file) { parse }`. `verify` is
  required on every write path (`write`, `writeBytes`; there is no default) and must accept every good version (it
  also decides whether the old file becomes `.bak`). A bad file falls back to its `.bak`; when both are bad both
  move to `filesDir/quarantine/<uuid>/`. Not `android.util.AtomicFile`: it cannot keep a verified `.bak`.
- **Documents:** `DocumentFormat("<app>", currentVersion, migration)` for `manifest.json`. ZIP form:
  `DocumentArchives.open/write` with an `ArchiveLayout` (allowlist of entry names → keys; read entries by key
  only). Folder form: `DocumentFolders.readManifest/writeManifest` (write the manifest first); open payload files
  only through `resolve(folder, relativePath)`. An unknown major version is quarantined with its `.bak`, never
  answered with the `.bak`. A manifest with a key twice in one object is `MANIFEST_INVALID`. A folder with no
  manifest at all is `MANIFEST_MISSING` and nothing moves; a broken folder is quarantined under its manifest's lock,
  and a folder that holds other documents (a sub-folder with its own manifest) never moves: only its bad manifest
  files do. Payload problems found later: `quarantine(file or folder, reason)` (under the same lock;
  `FOLDER_HOLDS_DOCUMENTS` for such a folder).
- **Quarantine (WP-C06):** the parent diagnostics area calls `list()` (newest first), `inspect(id)` (reason code,
  origin, time, sizes, and old names only if generated or UUID-style, else `ORIGINAL_NAME_NOT_KEPT`; never content)
  and `delete(id)` / `deleteAll()`. Nothing is pruned automatically. `restore(id, destination)` puts an item back
  (a `VERSION_UNSUPPORTED` document after an update): its file or folder becomes `destination`, its backup
  `destination.bak`; always give a fresh generated `<uuid>` name in `filesDir` (the existence check and the rename are not atomic, and restore takes no `AtomicFiles` lock), never a path inside the quarantine folder (that throws `IllegalArgumentException`, a programming error). It never overwrites (`QUARANTINE_RESTORE_TARGET_EXISTS`),
  refuses an item that is not one file or folder plus at most one backup (`QUARANTINE_RESTORE_UNSUPPORTED`), returns
  `NotFound` for an unknown or invalid id and moves everything back if a move fails.
- **Share (WP-C02, apps):** `Sharer.prepare(format, gate, title) { out -> … }` asks the `ShareGate` first (WP-C02
  implements it: the PIN gate unless the parent turned it off for sharing), writes
  `cacheDir/share/<random>/<App>_<yyyyMMdd_HHmmss>.<ext>` and returns the chooser (`ACTION_SEND`, `EXTRA_STREAM` +
  `ClipData`, `FLAG_GRANT_READ_URI_PERMISSION` only). Apps call `shareCache.clearOnColdStart()` from
  `Application.onCreate` and add `shareCache.lifecycleObserver(lifecycleScope)` to the single activity (exports
  older than 10 minutes go on `onStart`). Nothing is deleted when the sheet returns. The FileProvider comes from
  this library's manifest (section 6).
- **Save to Photos:** `GallerySaver.savePng(bitmap)` or `savePng { out -> … }`: `Pictures/CatDad <App>/`,
  `IS_PENDING` 1 → 0, pending row deleted on failure, EXIF / text / time chunks dropped.
- **Import:** `rememberLauncherForActivityResult(PhotoPicker.contract())`; in a coroutine,
  `PhotoPicker.request(gate).getOrNull()?.let(launcher::launch)` (the `ImportGate` is asked first; `Denied` → do not
  open the picker). Hand the URI to `PhotoImporter.importTo(uri, dir, gate, format, limits, options)` (or
  `decode(uri, gate, …)`) at once and never keep it: it asks the gate again before reading a byte, and opens only
  `content://` URIs (anything else is `IMPORT_URI_SCHEME`, refused before the gate is asked).
- **What others must wire:** WP-C02 implements `ShareGate` and `ImportGate` (the PIN gate unless the parent allowed
  that action without it; the feature defaults are unchanged). A gate may reuse an approval only for the one share or import it was given for, never for a time window; the gate inside `decode`/`importTo` is the real enforcement, because `PhotoPicker.contract()` is public. WP-C06 shows the quarantine (`list`, `inspect`,
  `restore`, `delete`). Every app passes a real `verify` to each `AtomicFiles` write and checks the feature gates.
- **Feature gates are the caller's:** `common.share`, `common.save_to_gallery`, `common.import_photos`.
- **Default caps:** ZIP archive 80 MiB, 512 entries, 32 MiB per entry, 64 MiB inflated in total, ratio 100 for
  entries over 64 KiB, names ≤ 255 bytes and 8 segments of `A-Z a-z 0-9 . _ -`; no ZIP64, encryption or data
  descriptors. `manifest.json` 64 KiB. Images: source 100 MB, header 4096 × 4096 (an app raises it per its spec and
  downscales with `maxLongEdge`), decoded bitmap at most 4096 × 4096 pixels (`maxDecodedPixels`: a larger image is
  downscaled, aspect kept, even when the header caps are raised), sniffed PNG, JPEG, WebP, GIF, HEIF and AVIF only.

### 3.4 Design system (`:core:designsystem`)

"Playful Expressive" (00 §7): the theme, the kid component kit, sounds and haptics, and the parent-area About,
licences and privacy pieces. Details are in the KDoc of each type; what other work packages need to know:

- **Compose it like this**, once per app: `ProvideFeatures(flags) { CatDadJrTheme(AppBrand.X, look, sounds = kidSounds) { … } }`
  for kid UI and `CatDadJrParentTheme(AppBrand.X) { … }` for the parent area. `look` is
  `lookStore.settings.collectAsState()`. The theme provides the colour scheme, kid typography, `LocalUiSize`,
  `LocalHandedness`, `LocalKidMotion`, `LocalKidSoundPlayer`, `LocalAutomaticSpeechGate`, and a `LocalHapticFeedback`
  that does nothing while `common.haptics` is off. It also turns the platform's click sound off.
- **A window of the kit guards its own keys.** `ExitKeys` and the composable `GuardWindowKeys()` live here
  (`window/ExitKeys.kt`; 3.8 says which keys and why). `KidDialog` and the text menu's popup call
  `GuardWindowKeys()` first thing in their content, as do the secure wrappers of `:core:parental`. A new component
  that opens a window (`Dialog`, `Popup`, a sheet) must do the same; `KidKitTest`, `KidTextFieldTest` and
  `SecureWindowsTest` check each existing one without any activity that guards.
- **Look settings** (`LookSettingsStore`, `datastore/look.pb`): the parent's theme, "Follow system", UI size and
  left-handed layout, and the child's theme pick and mute. They apply at once and never touch `features.pb`.
  The parent area (WP-C08) stores `UiSize.defaultFor(preset)` with `setUiSize` when a preset is applied: a Custom
  preset carries no age, so without a stored size it gets Large.
- **Sound rule** (00 §5.4): create one `KidSounds.create(context, flags, lookStore)` per process and add it to the
  activity's lifecycle. `common.sounds` off: no clip is loaded or played and `MuteButton` composes nothing. The kid
  mute silences sound effects and automatic speech: `:core:speech` (WP-C07) asks `AutomaticSpeechGate` (`KidSounds`
  implements it) before any speech the child did not ask for, and collects `AutomaticSpeechGate.changes`, which
  `KidSounds` emits when the mute changes or becomes known, so that a label being spoken stops at once (section 3.7).
- **Gates that are the caller's:** `ParentButton` is only the two-second hold; its `onOpen` must show the PIN pad
  (WP-C02). `StudioAboutScreen` opens nothing itself: `onContactClick` must go through the per-action PIN gate
  before it starts `mailto:`. `KidUndoSnackbar` gives the five seconds; the app keeps "hidden, not yet deleted"
  durable.
- **Text input:** `KidTextField` (`components/KidTextField.kt`, WP-C05 part B) is the only text input allowed in
  kid UI. It is `BasicTextField(TextFieldState)` with the exits closed: its own text menu (Cut, Copy, Paste, Select
  all, nothing else) on long-press, handles and right-click; a kit clipboard (Copy and Cut never write the system
  clipboard, whose Android 13+ overlay has a Share chip and an editor); plain text only, at most 10,000 characters
  per paste or drop, also for a `contentReceiver` on or around the field; no rich content from the keyboard;
  `IME_FLAG_NO_PERSONALIZED_LEARNING`, no suggestions, no extract UI, no microphone key (`nm`, the private IME option
  of the platform's `SearchView`; the caller's private options are dropped, LatinIME's `noSettingsKey` included);
  only typing and editing keys from the keyboard app (Call, Search, Assist and the rest are swallowed); not an
  autofill target; Ctrl / Meta chords denied unless allowed. What the caller owns:
  - `allowedShortcuts`: only the groups whose features are on (00 §5.2 rule 3); leave out `UndoRedo` when the app
    runs its own undo. App shortcuts (NotePad's Ctrl+B / I / U) go in an `onPreviewKeyEvent` in `modifier`, attached
    only while their flag is on.
  - `allowPersonalizedLearning` from the parent's setting (NotePad Q4; default off), and
    `keyboardOptions.autoCorrectEnabled = true` only while `note.spelling` is on (Compose has no spell checker of its
    own; the suggestion strip is the keyboard's).
  - `allowSystemClipboardPaste` (default off): Paste then also takes the system clipboard's plain text when the kit
    clipboard is empty. Off, Paste brings only what was copied in the app's KidTextFields. Whether a parent setting
    turns it on is an owner decision; until then no app passes `true`.
  - `onSpeakLabel` from `:core:speech` (WP-C07): it speaks a menu item's name on long-press.
  - Never wrap it in an `InterceptPlatformTextInput`: an outer interceptor edits what the keyboard is told after the
    field has (it could take away the no-learning and no-full-screen flags), and the field cannot detect that.
  - Keep `ComposeFoundationFlags.isNewContextMenuEnabled` on. Off, the long-press toolbar is still the kit's, but a
    press with a secondary button on the field does nothing: Compose's legacy right-click menu cannot be replaced
    and offers Autofill, so the field consumes those presses. Secondary means Compose's `isSecondaryPressed`: a
    mouse's right button or a stylus's `BUTTON_STYLUS_SECONDARY`. A stylus's usual barrel button
    (`BUTTON_STYLUS_PRIMARY`) is primary to Compose and opens no right-click menu.
  - NotePad's spans: `outputTransformation`, `onTextLayout` and `decorator` are the plain `BasicTextField` ones. The
    inner field a `decorator` gets provides the kit's clipboard, menu providers and legacy toolbar again, so a
    `CompositionLocalProvider` in the decorator cannot replace them (Compose reads the toolbar provider inside it).
- **Beyond the text field** (for WP-C08 and the parent help):
  - The activity base (WP-C08) consumes the hardware keys that would leave the app, app-wide and in every dialog
    (`ExitKeys.KEY_CODES`; section 3.8 has the list and why): Call, Camera, Search, Assist, Voice assist, and every
    media key, the headset button (`KEYCODE_HEADSETHOOK`, 79) and play/pause (`KEYCODE_MEDIA_PLAY_PAUSE`, 85) first:
    held down, those two start a voice search. The kid apps play no media, so nothing is lost. Unhandled, the
    window's fallback handler starts the dialer, a search or that voice search; KidTextField only filters the keys
    the keyboard app sends through it. The base also sets `importantForAutofill = NO_EXCLUDE_DESCENDANTS` on the
    root view.
  - The keyboard app's own UI is outside the app: its settings, clipboard panel (it can type in the system
    clipboard's text, whatever `allowSystemClipboardPaste` says), GIF and sticker search, voice typing on keyboards
    that ignore `nm` (Gboard's handling is unconfirmed), translation and themes. So are the system's Meta and Alt
    shortcuts, which the system handles before the app sees them. Only screen pinning (lock task) contains them: the
    parent help says so, and WP-C08 offers it.
  - TalkBack offers its Paste action only while the system clipboard holds text (Compose asks the system clipboard
    for it); what it pastes follows the kit's rules.
- **Fonts:** none is bundled yet; everything falls back to the system font. `docs/licenses/fonts.md` lists the
  files to add to `core/designsystem/src/main/assets/fonts/`; no code changes when they arrive.
- **Minimum touch targets:** `assertTouchTargetsAtLeast(56.dp)` (kid UI) or `48.dp` (parent area) from
  `:core:testing`, in every screen test.

**Generated files.** Two kinds of committed files are generator output, and tests compare them with their generator
on every run: the tonal colour schemes (`theme/GeneratedTonalSchemes.kt`, from `tools/SchemeGenerator.kt`, an
in-repo HCT implementation) and the six sound clips (`res/raw/ds_sfx_*.wav`, from `tools/SoundGenerator.kt`).
After changing a seed or a generator:

```bash
./gradlew :core:designsystem:testDebugUnitTest -Pcatdad.regenerate=true   # rewrites them; run the tests again after
```

The contrast test (`ColorContrastTest`) checks every scheme: text pairs at least 4.5:1, UI pairs at least 3:1.

**Screenshot tests.** Roborazzi (the library only; its Gradle plugin is not an approved plugin) on Robolectric's
native graphics: JVM, offline. The reference images are committed in `core/designsystem/src/test/screenshots/`.
The module's build file turns the Gradle property `catdad.screenshots` into Roborazzi's `roborazzi.test.*` system
properties:

| Command | What it does |
|---|---|
| `./gradlew :core:designsystem:testDebugUnitTest` (and `check`, CI) | **verify**: fails if a screen differs from its reference, or a reference is missing or stale |
| `… -Pcatdad.screenshots=record` | writes the reference images; review them (`git diff --stat`, an image viewer) and commit |
| `… -Pcatdad.screenshots=compare` | writes `*_compare.png` diff images to `core/designsystem/build/outputs/roborazzi/` without failing |
| `… -Pcatdad.screenshots=off` | skips the comparison (the screens are still composed) |

A shot fails when more than 0.1 % of its pixels differ. The references were recorded on Windows; Robolectric
bundles its own renderer and fonts, but identical pixels on Linux and macOS are UNCONFIRMED. If a clean checkout
fails there on untouched screens, compare, look at the diff images, and re-record on the CI OS. Adding a bundled
font changes every image with text: re-record.

### 3.5 Parent PIN (`:core:parental`)

The parent gate of 00 §6 (WP-C02). Details are in the KDoc of `ParentalControls`, `ParentGate`, `ParentSession`,
`ParentalStore` and `ui/ParentalFlows.kt`; what other work packages need to know:

- **One per process**, created on the main thread in the composition root:
  `ParentalControls.create(context, appScope, Dispatchers.IO, Dispatchers.Default, onSessionEnded = { … })`. The hook
  runs on the main thread when a parent session ends, however it ends: it is 3.2's "every way out" for the parent area,
  so it starts `flags.applyPendingChanges()` with `appScope.launch(start = CoroutineStart.UNDISPATCHED) { … }` (queued
  behind a switch flipped just before). Compose `ParentGateHost(controls, AppBrand.X)` **once**, at the root of the UI
  inside the kid theme: it shows the PIN prompt for every gate. With no host on screen, every gate says no.
- **The parent button** (`ParentButton(onOpen = …)`, 3.4): call `controls.openParentArea()` from a UI coroutine.
  `Entered`: a parent session runs, show the parent area. `NeedsSetup`: show `FirstRunPinSetup(controls, brand,
  onComplete, onCancel)` (00 §6.2 steps 1–3); `onComplete` runs once, inside a new parent session, where WP-C08
  continues with steps 4–5. `Denied` / `Unavailable`: stay in the kid UI.
- **REQUIRED (WP-C08, owner decision):** while `controls.status` is `PinStatus.Unset` (the first run, but also a
  corrupt `parental.pb` or a lost Keystore key), the app runs the first-run setup **before any kid UI**, so that a
  parent, not a child who finds the parent button first, sets the PIN. This module offers `FirstRunPinSetup`; the
  order is WP-C08's to enforce.
- **Sessions:** only this module starts one (`ParentSession.start()` is internal): a correct PIN in
  `openParentArea()`, or the end of the first-run setup. It starts only while the app is in the foreground (the
  process lifecycle and the activity showing `ParentGateHost` / `FirstRunPinSetup` at least STARTED): a PIN approved
  just as the app goes to the background gives `Denied`, and a setup that ends then calls `onCancel` (the PIN is
  saved; the parent signs in with it next time).
- **The parent area** (WP-C08) goes inside `ParentArea(controls, onExit) { … }`: composed only while
  `controls.session` runs, with FLAG_SECURE on the activity's window. The session ends on the first of: the
  scaffold's Done / back / up (`controls.session.end(SessionEndReason.Done)`, WP-C08 calls it), the activity or the
  process stopping (not a rotation), the screen turning off, two minutes without a touch or key. Then `onExit` runs.
  Windows in parent UI open only through `SecureDialog`, `SecureBottomSheet` and `SecurePopup` (FLAG_SECURE is per
  window; Material's `AlertDialog`, `DropdownMenu`, `ModalBottomSheet` and tooltips would each open an unprotected
  one). Each wrapper also guards its window against the exit keys where it is made (`GuardWindowKeys()`, 3.8).
  Inside this module three tests enforce it: `SourceGuardTest` (the sources), `CompiledClassGuardTest` (every
  window, text-field and `Log` reference in the compiled classes, wherever it came from; platform windows also by
  type: each referenced class is loaded, and any `Dialog`, `PopupWindow` or `Presentation` subclass is a window, as
  is `addView` / `updateViewLayout` on a window manager) and the window walk and window watch of every UI test (see
  **Tests**). WP-C08 copies both for its parent area; in review a source scan alone was beaten by one fully
  qualified `androidx.compose.ui.window.Popup(…SecureFlagPolicy.SecureOff…)`, and a list of names by an
  `androidx.activity.ComponentDialog`. While a session holds the activity's FLAG_SECURE, code that clears it gets it
  put back at once, and parent UI that replaces parent UI keeps it throughout (the flag goes one main-thread message
  after the last hold).
- **Per-action gates** ask every time, also inside a session, and an approval covers one call only:
  `controls.parentGate.requirePin(GateReason.X)` for leaving the app (the About screen's `mailto:`, store links,
  system settings), delete-all and app actions; `controls.shareGate` for every `Sharer.prepare`;
  `controls.newImportGate()` for each photo import (one gate per import). Pass every picker result through it:
  `rememberLauncherForActivityResult(PhotoPicker.contract()) { uri -> gate.onPickerResult(uri)?.let(::import) }`. The
  PIN entered for the picker covers that import's read only after a picked item, and only within two minutes of the
  PIN; an empty result (the picker cancelled), an unreported result or a late read asks again.
  No PIN set, `parental.pb` unreadable, another prompt showing or no host: the answer is no.
- **Security section** (00 §6.7 item 6, WP-C08): `ChangePinFlow` and `NewRecoveryCodeFlow` (a recovery code cannot
  be shown again, only its hash is kept), `controls.settings`, `setAskPinForShare(ask)`, `setReadPinKeysAloud(on)`,
  `lockoutStatus()`. Only inside a parent session: a setter answers `SettingChange.NoSession` without one
  (`Unavailable` without a PIN, `Failed` when it could not be written, else `Saved`), and the two flows show nothing
  and call `onDone(false)`.
- **TalkBack (owner decision):** by default the pads' character keys tell accessibility services nothing about which
  key they are: each says only "PIN key" / "Recovery code key" (the key's semantics replace its label's, which is
  never a node of its own, and no action label names it: no "Double-tap to 5"). The typed count is still announced;
  Delete, OK, Cancel and Forgot PIN keep their names. The parent setting **"Read PIN keys aloud (for screen-reader
  users)"** (`settings.readPinKeysAloud`, default off, kept in `parental.pb`, damage reads as off) gives the keys
  their characters back. Caveat: a blind parent would meet the first-run setup with silent keys, so WP-C08's
  first-run screen offers this toggle **before** `FirstRunPinSetup`: before a PIN exists `setReadPinKeysAloud` needs
  no session, applies to the setup pads at once and is stored with the PIN. A new recovery code follows the same
  rule (first run, New recovery code, the prompt's reset): by default a screen reader hears only "Recovery code
  shown on screen — write it down" (the drawn code has no semantics); with the setting on it spells the code out. A
  key's test tag (`parental:key_5`) would reach any accessibility service that asks for it as extra data, so only a
  debuggable app tags the keys (never a release app). Residual: the pad's fixed layout gives a key away by its
  place, so the setting silences what is announced, not what a determined service can infer (Compose's
  `isSensitiveData` would hide the pads from non-tool services; not done).
- **The store** is `noBackupFilesDir/datastore/parental.pb` (never backed up; the app template's backup rules exclude
  `datastore/parental.pb` too). The PIN and the recovery code are kept as PBKDF2-HMAC-SHA256 (600,000) + HMAC with a
  Keystore key (`AndroidKeyStorePepper`, StrongBox when available). A missing file, a broken header or hash record,
  or a missing key (restore, device transfer), reads as "no PIN set", which never unlocks anything: the parent sets a
  new PIN. A damaged failure counter or lockout never does: the PIN stays and a 60-minute lockout starts (fail
  closed); a damaged setting reads as its safe default. Lockout (00 §6.4): 5 free attempts, then 30 s, 1 min, 5 min,
  15 min, then 60 min per failure (the owner confirmed the 60-minute cap for this age group), one counter for the PIN
  and the recovery code; it survives process death, clock changes, reboots and a hand-edited `BOOT_COUNT`.
  Platform limit: the JCA provider's own copy of the password bytes and the returned `SecretKey` cannot be zeroed
  (only this module's arrays are).
- **Screens:** the PIN pad replaces any text field (no keyboard, no clipboard, nothing in saved state); flows keep
  their step across a rotation (state in `ParentalControls`, never in a `Bundle`) and start over when the app goes
  to the background. Parent theme, 48 dp targets, portrait, landscape and tablets.
- **Logged for the owner (WP-C02 review), not implemented here:** "Clear storage" in system settings deletes
  `parental.pb`, a reset anyone with the device's settings can reach (it leads to the first-run setup, so the
  REQUIRED rule above matters); easy PINs get a warning but are not refused; shoulder-surfing through Android's
  "Show taps" developer option is not detected. Decided: no lockout escalation past the 60-minute cap; TalkBack off
  by default on the pads (above).
- **Tests:** Robolectric has no AndroidKeyStore: JVM tests use a fake `PepperKey`. The window walk: the UI test
  fixture (`ParentalUiFixture`) registers a Compose `IdlingResource` that, at every sync point while a PIN or parent
  screen is up (`ParentalTestTags.SCREEN` / `PARENT_AREA`), reads every window from
  `WindowInspector.getGlobalWindowViews()` and records any without FLAG_SECURE; every helper step (`press`,
  `waitFor…`) asserts it, and `close()` fails the test if any step saw one. The window watch covers the time in
  between: a Robolectric shadow of `WindowManagerGlobal.addView` / `updateViewLayout` (`testing/WindowWatch.kt`,
  extending Robolectric's own `ShadowWindowManagerGlobal`) checks each window as it is added or changed and records
  any without FLAG_SECURE while parent UI shows, so a window opened and closed between two steps, or a flag cleared
  and set again within one frame, fails the next step (or `close()`).
  `src/test/resources/studio/catdad/jr/core/parental/robolectric.properties` installs it for every test of the
  module, the fixture fails if it is not installed, and the build file keeps JUnit's discovery out of it
  (`exclude("**/testing/WindowWatchShadow.class")`: its superclass names hidden platform types). WP-C08 copies all
  three with the fixture. The instrumented tests (`src/androidTest`: the real Keystore key, the device's PBKDF2,
  FLAG_SECURE on device windows) are compiled and packaged by `check` but run only on a device:
  `./gradlew :core:parental:connectedDebugAndroidTest`. Screenshot tests of the PIN screens work as in 3.4
  (`-Pcatdad.screenshots=record|compare|off`, references in `core/parental/src/test/screenshots/`).

### 3.6 Diagnostics (`:core:diagnostics`)

The local crash and exit log of 00 §9.3 (WP-C06): nothing leaves the device, and no message, file name or user text
is ever stored. Details are in the KDoc of `Diagnostics`, `CrashLoopDetector`, `DiagLog` and `ui/DiagnosticsScreen.kt`;
what other work packages need to know:

- **Install it first, once per process** (main process only), before anything else can crash: in
  `Application.onCreate`, `Diagnostics.install(context, files, quarantine, Dispatchers.IO)` with the process's one
  `AtomicFiles` and `QuarantineStore` (3.3), then `appScope.launch { diagnostics.collect() }`. The proof app has no
  `Application` class (its manifest is the template's), so `SampleServices.diagnostics(context)` does it first thing in
  `MainActivity.onCreate`. `install` puts in the uncaught-exception handler: it records the exception chain's class
  names and stack frames only (capped; app frames keep method, file and line, platform and library frames their class
  name only, any other frame nothing; nothing the exception says about itself is read: no message, `toString`, field
  or thread name), writes it with one small synchronous write to `filesDir/diagnostics/pending/`, and always calls the
  handler it replaced, also when the write fails. Each crash is recorded once, also when a library wrapped the handler
  and `install` ran again. `collect()` moves those records into the log, with the process exits Android reports
  (`ApplicationExitInfo`: reason, status, importance and timestamp only; each exit once). Reading applies the
  recorder's name rules again, so an edited or damaged file cannot show anything the recorder would not have written.
- **Storage:** `filesDir/diagnostics/`: two segments `log-0.jsonl` / `log-1.jsonl` (format version 1, one JSON line per
  entry, written through `AtomicFiles` with a `.bak`), `state.json` (the exits already seen) and `pending/` (at most 4
  records). The whole folder stays under 256,000 bytes at every moment (the worst case is 239,616 bytes, see
  `DiagnosticsLog`; each process first deletes the temp files that killed writes left); the oldest entries go first.
  A damaged segment falls back to its `.bak`; if both are damaged the pair is quarantined (origin `diagnostics`) and
  the log starts again. Never fatal. The folder is outside every `<include>` of the template's backup rules
  (`BackupRulesTest`); add no rule that reaches it.
- **Crash loops** (`diagnostics.crashLoop`, state in `noBackupFilesDir/crashloop/state`): counts uncaught exceptions,
  and native crashes and ANRs from the exit reasons, across restarts, on elapsed time since boot (the wall clock only
  across a reboot). `isLooping(CrashLoopPolicy.Launcher)` is 04 §6.11's "3 crashes within 120 s": show SafeModeHome;
  after `cleanAfterMillis` (30 s) of healthy uptime the Launcher calls `markCleanStart()`, which also resets the
  count. `CrashLoopPolicy.SketchPad` is 2 within 60 s; "of opening the same picture" (WP-S25) is SketchPad's to track:
  this API counts crashes, not pictures. Await `collect()` before asking, so that the native crashes and ANRs of the
  exit reasons are in. The clock is injected (`DiagnosticsClock`) for tests.
- **Events** (04 §6.10's wrapped OEM failures and the like): define each event once, from a string literal or a
  `const val`, and keep it:
  `object LauncherEvents { val OemFailure = DiagnosticsEvent.define("launcher.oem-failure") }`,
  then `diagnostics.recordEvent(LauncherEvents.OemFailure)`. A code is `[a-z0-9][a-z0-9._-]{0,63}` and never built from
  run-time values (`"launcher.launch-failed." + pkg` would log a package name, 00 §9.3): there is no
  `recordEvent(String)` and no public constructor, and the constant check below fails on a `define` whose argument is
  not a constant. A code outside the format is refused (`recordEvent` returns false); a repeat of the last event adds
  to its count.
- **The constant check runs twice.** For every app module the build runs it itself, on every class that ships with
  each variant (the app's own, the project's library modules' and the external libraries'):
  `catdadGuardCheck<Variant>` (section 4), which no app can leave out. The check's pure-JVM core
  (`ClassFile`, `ConstantCallCheck`, `DiagnosticsCalls`) is the source folder `build-logic/classguard`, compiled into
  the convention plugins and into `:core:testing`, whose `DiagnosticsCallGuard` and `ClassFile` are thin wrappers
  around it: one implementation, no copy.
  **In every library module that calls `DiagLog` or `DiagnosticsEvent.define`** (and in every app, through the
  template's `AppGuardsTest`, section 3.8): add one unit test
  (`testImplementation(project(":core:testing"))`, as `sample/` does in `SampleDiagnosticsGuardTest`):
  `@Test fun diagnosticsCallsAreConstant() { DiagnosticsCallGuard.assertConstantArguments(MainActivity::class.java) }`.
  It reads the module's compiled classes in the anchor's package and below (pass `packagePath` for another root; a Java
  class needs its own anchor; finding no class is an error) and fails on every call whose arguments are not string
  constants loaded right before it: a variable, a parameter, a property, a template, a branch (`if (a) x else "c"`), a
  method reference (`DiagnosticsEvent::define`), or an event code outside the format. Test code is not checked.
  :core:diagnostics' `CompiledClassGuardTest` runs it on its own classes, with probes that show each kind of bad call
  is caught.
- **Viewer** (00 §6.7 item 9; WP-C08 puts it in the parent area): `DiagnosticsScreen(diagnostics, controls.parentGate,
  restoreTarget = …)` inside `ParentArea`. Each entry shows its time (the device's time zone; the copied text is in
  UTC), the exception class or the exit reason; a crash opens to its frames. "Copy diagnostics" asks for the PIN
  every time (`GateReason.AppAction`: the clipboard is outside the app, 00 §6.5) and only then puts
  `Diagnostics.plainText()` on the clipboard, not marked `EXTRA_IS_SENSITIVE`: it holds codes, class names and frames
  only, and the system's clipboard preview appears in the PIN-gated parent area in front of the parent who copied it
  (the KDoc has the reasoning). "Clear diagnostics" asks first. The quarantine list (3.3) shows each item's time,
  reason, origin and size, never its file names: Restore (to `restoreTarget(item)`, a new `<uuid>` name; the default
  is `filesDir/<uuid>.<ext>`, so an app passes the folder its documents live in), Delete (asks first) and Delete all
  (asks first, then the PIN: `GateReason.DeleteAll`, 00 §9.4). A damaged log is not offered for restore. FLAG_SECURE
  on every window (`SecureActivityWindow`, `SecureDialog`); 48 dp targets.
- **Logging:** `DiagLog.d/i/w/e(TAG, "a constant")`. It logs nothing unless the app is debuggable, and this module's
  consumer rules (`core/diagnostics/consumer-rules.pro`, merged into every app that uses it) strip every `DiagLog`
  call, and `Log.v/d/i`, from release builds (R8 `-assumenosideeffects`, which needs optimisation on: AGP refuses
  `-dontoptimize` in consumer rules, and the security plugin refuses it in an app's own rule files). Pass string
  constants only, never a message, name or path (the constant check above). `LoggingPolicyTest` checks that the
  consumer rules are exactly these two `-assumenosideeffects` blocks, with exactly these members, and no other
  directive. The security plugin's R8 audit reads these consumer rules as well, in every app and in this module's own
  check, before R8 and again in R8's printed configuration after it, and allows exactly these two blocks (section 4,
  "R8 rules"; WP-C01-fix2). `Log.w` / `Log.e` stay in release builds; other modules should log through `DiagLog` too.
- **Not covered (platform):** the system logs every crash itself before any handler runs (logcat's "FATAL EXCEPTION"
  line with the message, and DropBox): outside the app's reach. Only the main process is handled (one `Diagnostics`
  per process). Memory-limiter kills (00 §2.1, 04 §6.10): `REASON_MEMORY_LIMITER` is not in SDK 37.1 (javap; 04 says
  37.2+), so the log shows its raw number (`REASON_<n>`) once a device reports it; on 37.0/37.1 04 expects
  `REASON_OTHER` with the description "MemoryLimiter:AnonSwap", and since the description is never read, such an exit
  is logged as `OTHER` only (owner decision, reported with WP-C06).
- **Tests:** JVM (Robolectric). `PlantedContentTest` plants a child's text, a package name and a file path in
  exception messages, `toString`, fields, the thread name, and in an exit's description, process name and trace, then
  checks the stored files, the viewer, the plain text, the clipboard and logcat. The viewer tests use the window walk
  and window watch of 3.5 (`testing/WindowWatch.kt`, installed by
  `src/test/resources/studio/catdad/jr/core/diagnostics/robolectric.properties`). A JVM test that calls
  `Diagnostics.install` must put the previous default handler back afterwards: the JVM has no runtime handler to chain
  to, so a later uncaught exception on any thread would end the test process, as Android's runtime handler would.

### 3.7 Speech (`:core:speech`)

Offline-only system text-to-speech (00 §5.4, §13 WP-C07): spoken labels, letter echo, read-aloud with word ranges. No
spoken text is ever logged, stored or put in an utterance id. Details are in the KDoc of `SpeechEngine`, `KidSpeech`,
`EngineSelection`, `VoiceSelection` and `AndroidTts.kt`; what other work packages need to know:

- **Wire it once per process**, on the main thread, next to `KidSounds`:
  `val speech = KidSpeech.create(context, flags, automaticSpeechGate = kidSounds, features = SpeechFeatures(…))`, then
  `ProvideFeatures(flags) { CatDadJrTheme(AppBrand.X, look, sounds = kidSounds) { ProvideSpeech(speech) { … } } }`.
  The same `KidSounds` is the theme's sound player and speech gate and the engine's gate: that is the bridge.
  `common.spoken_labels` is always a feature (automatic); NotePad (WP-N07) adds
  `SpeechFeatures(automatic = setOf(LetterEcho), requested = setOf(ReadAloud, PictureWords))`. `create` observes the
  process lifecycle itself (`ProcessLifecycleOwner`, as `ParentalControls` does): nothing to add to the activity, a
  rotation keeps the engine, leaving the foreground stops speech and shuts it down.
- **Kit hooks:** `KidToolButton(…, onSpeakLabel = rememberLabelSpeaker(label))`, the same for `KidIconButton`, and
  `KidColorSwatch(…, onSpeakName = rememberLabelSpeaker(name))`; `KidTextField(…, onSpeakLabel = LocalSpeech.current::speakLabel)`.
  Outside `ProvideSpeech`, `LocalSpeech` is `NoSpeech`, which never speaks (previews, screenshot tests).
- **The sound rule:** automatic speech (`speakLabel(text)`; `echoLetter(letter, flag)` with the app's own flag) needs
  its flag, `common.sounds` and `AutomaticSpeechGate.isAutomaticSpeechAllowed()` (the kid mute, loaded). Requested
  speech (`readAloud(text, flag, onWord, onDone)`) needs only the flag the caller passes, and plays while muted. A flag
  the app did not declare for that kind of speech is refused (fail closed). A refused call returns false and starts
  nothing. The rule also holds while something is being spoken: automatic speech stops at once when its flag or
  `common.sounds` is turned off, or the child mutes. `KidSounds` signals the mute through
  `AutomaticSpeechGate.changes` (WP-C07 review; a gate that does not override it never signals and is only asked
  when speech starts). A label is at most `SpeechEngine.MAX_LABEL_LENGTH` (200) characters: a longer text is refused
  whole, never cut (half a name is another name; long text is for read-aloud). A letter echo is one `Char`.
- **Lazy and short-lived:** no `TextToSpeech` exists until a speech feature is on and something needs speech: a call
  that passes the rule, or `checkAvailability()` while something could be spoken now (a requested-speech feature on,
  or automatic speech the rule allows). With every speech feature off none is ever created; while the kid mute is on,
  an app whose only speech is automatic (SketchPad, PixelPad, the Launcher) creates none either (02 §5.5, WP-P13).
  It is shut down on `onStop`, after 60 s without speech and when every speech feature turns off, and started again
  at the next need.
- **System engines only:** the engines are listed the way `TextToSpeech.getEngines()` lists them (that method needs a
  constructed `TextToSpeech`, which would already bind the default engine): `queryIntentServices(TTS_SERVICE)`, made
  visible by this library's one `<queries>` entry, which every app merges (no `QUERY_ALL_PACKAGES`, no permission, no
  app declares its own). Only packages with `FLAG_SYSTEM` / `FLAG_UPDATED_SYSTEM_APP` and exactly one TTS service
  qualify, the user's default first if it is one of them; a downloaded engine is never chosen. The chosen package
  goes to `TextToSpeech(context, listener, package)`, **which may bind another engine**: its public constructors
  always allow a fallback. When the package is not an installed engine at that moment, or binding it fails although
  it is installed (crashed, frozen, being updated), `TextToSpeech` binds the user's default engine
  (`Settings.Secure.TTS_DEFAULT_SYNTH`: a downloaded one too) and, failing that, the highest-ranked engine, which it
  takes from the system image only. A call that fails with a `RemoteException` reconnects the same way, and no public
  API names the engine that is bound (WP-C07 review, MEDIUM 1).
- **No engine at all while the default engine is a downloaded one:** if the default names an installed package with
  a TTS service that is not part of the system image (`EngineSelection.isDownloadedDefault`; stricter than
  `TextToSpeech`, which wants exactly one service), no `TextToSpeech` is created, not even for a system engine:
  `NonSystemDefault`, silence, and the parent hint. Then every engine the fallback can reach is part of the system
  image. (With no system engine installed the answer stays `NoEngine`.) The same holds while the system does not say
  which engine is the default (reading the setting throws a `SecurityException`): a default that is not known is not
  taken for a safe one, no `TextToSpeech` is created and the answer is `Failed` (WP-C07 re-review; before, such a
  read counted as "no default"). The engines and the default are read right
  before the constructor. The engine (same version and update time) and the default are checked again when the
  session has started, before anything is sent, and then before utterances, at most once a second
  (`KidSpeech.ENGINE_CHECK_MILLIS`, on `SystemClock.elapsedRealtime`: the check is two binder calls and letter echo
  speaks on every keystroke; only a "yes" is kept). Any failed call ends the session, so a reconnect is never used.
- **Offline voices only:** `!isNetworkConnectionRequired`, neither `KEY_FEATURE_NOT_INSTALLED` (selecting it would
  download it) nor `KEY_FEATURE_NETWORK_SYNTHESIS` in its features, and the language of the app's strings:
  `R.string.speech_text_language` ("en"); **an app that adds a translation sets it in that `values-xx` too**. Preferred:
  the engine's default voice, then the country of that locale or of the device's locales, quality, latency. The voice
  is set before anything is spoken; `setLanguage` is never called and the `speak` parameters are always null. Only
  network voices: silent, `NoOfflineVoice`. The chosen voice is checked again during a session: before every
  requested utterance (read-aloud, picture words), and for automatic speech when its last check is 10 s old
  (`KidSpeech.VOICE_CHECK_MILLIS`: a session used again after a pause; the list of voices is too big a call for
  every keystroke). The engine must still list the voice unchanged (so installed and offline) and in the app's
  language; otherwise the offline voice that would be chosen now is set first, and with none left, or an engine that
  does not answer, the session ends before anything is sent (the next need then finds `NoOfflineVoice`).
- **Availability, for WP-C08:** `speech.availability` is `Off` (no speech feature on; automatic ones count only with
  `common.sounds` on), `Unknown` (not needed yet), `Starting`, `Ready`, `NoEngine`, `NoOfflineVoice`, `Failed` (the
  engine did not start or stopped working, or the default engine could not be read) or
  `NonSystemDefault` (a system engine is installed, but the default engine in the system settings is a downloaded
  one); `needsParentHint` is true for the last four. For `NonSystemDefault` the hint text is this module's
  `R.string.speech_hint_non_system_default` ("Set a built-in speech engine as the default in Android settings.").
  The parent area shows its hint from the availability and calls `checkAvailability()`
  when the screen opens (with the kid mute on and automatic speech only, that starts nothing and it stays `Unknown`;
  while the app is not in the foreground it does nothing at all).
  A problem found stands, and speech calls start no engine, until `checkAvailability()` runs again or the app returns
  to the foreground (then it reads `Unknown` until the next need). NotePad's "sleeping speaker" follows
  `needsParentHint`.
- **Read-aloud, for WP-N07:** one utterance at a time; any new speech interrupts (`QUEUE_FLUSH`); `stop()`. `onWord`
  gets the engine's `onRangeStart` ranges of that call's text, in order, on the main thread (a range at or before the
  previous one is dropped); `onDone` comes once per accepted call: `Completed`, `Stopped` (stop, newer speech, `onStop`,
  flag off) or `Failed`. Text over `TextToSpeech.getMaxSpeechInputLength()` (4,000) is refused: chunk it and read the
  next chunk from `onDone(Completed)`. Utterance ids are the engine's counter (`u1`, `u2`, …): 03 §6.7's
  `"$blockId:$chunkStart"` mapping lives in the caller's `onWord` closure. `setRate` is clamped to 0.6–1.2 (03 §4.3)
  and applies to all speech. Choosing among offline voices (03 §6.7 "persisted voice choice") is not in this API yet.
- **Audio attributes:** automatic speech uses `USAGE_ASSISTANCE_SONIFICATION`, like the kit's clips (the same volume,
  silent when the device is silenced); requested speech uses `USAGE_MEDIA` (the media volume, which the volume keys
  control in an app). Both are `CONTENT_TYPE_SPEECH`. Letter echo is a `TtsSpan` of type verbatim: the letter's name.
- **Not covered:** that an engine honours a voice's `isNetworkConnectionRequired = false` is the platform's promise,
  not checked here; how real engines (Google, Samsung) list voice features, and whether they read a verbatim `TtsSpan`
  as the letter's name, are UNCONFIRMED (no device in CI). About the engine that answers (WP-C07 review):
  - *Which system engine.* When the chosen system engine cannot be bound, `TextToSpeech` binds another engine of the
    system image (the default if it is one, else the highest-ranked), and nothing says which. That is still a system
    engine, and the voice rule is applied to the voices of whichever engine answers; but the engine check (version,
    update time) describes the engine that was asked for.
  - *Between two checks.* An engine replaced, or a default engine changed, during a session is noticed by the first
    utterance more than a second after the last check; a changed voice by the next requested utterance, or within
    10 s of automatic speech. (Changing the default engine means using the system settings: outside multi-window
    that takes the app out of the foreground, which already ends the session.)
  - *A reconnect.* When a call fails, `TextToSpeech` reconnects on its own, by the same fallback, to the default
    engine of that moment. Nothing is sent over that connection: the failed call ends the session (`shutdown()`).
  - *Between the check and the constructor.* The engines and the default are read on the main thread immediately
    before `TextToSpeech(…)` is called, but these are two steps. If, in the microseconds between them, the default
    becomes a downloaded engine and the chosen system engine cannot be bound, `TextToSpeech` falls back to that
    default and binds it. No text reaches it: the check that runs when the session has started, before anything
    is sent, ends the session.
  - *The collectors' lifetime.* `KidSpeech` listens to the flags and to the mute signal on a scope that is never
    cancelled (one `KidSpeech` per process, for as long as the process lives), not only between `onStart` and
    `onStop`. Outside the foreground the two collectors can only stop speech and switch the availability between
    `Off` and `Unknown`; they start nothing. A `KidSpeech` that an app created and then dropped would keep
    listening until the process ends.
  - *The fallback is not run by any test.* Robolectric's `ShadowTextToSpeech` binds nothing: the tests prove that no
    `TextToSpeech` is constructed, not what a real one would bind. How `TextToSpeech` and `TtsEngines` choose
    (`initTts`, `getDefaultEngine`, `getHighestRankedEngineName`) was read with `javap` from the Android 17
    framework classes that Robolectric ships; a device maker's framework may differ: UNCONFIRMED.
- **Tests:** JVM. `SelectionTest` holds the pure rules (engines, the downloaded default, voices); `KidSpeechTest`
  runs the logic on a fake platform (virtual time, also for the engine and voice re-checks, the mute pushed after
  `onStop` and `onStart`, and a default engine that cannot be read; `AndroidTtsTest` has that last case on the real
  platform, with a `Settings.Secure` shadow that throws); `AndroidTtsTest` and
  `SoundRuleIntegrationTest` run the real platform on Robolectric's `ShadowPackageManager` and `ShadowTextToSpeech`,
  the latter with the app's real `KidSounds` as the gate; `ManifestTest` reads the library manifest;
  `CompiledClassGuardTest` checks the compiled classes (only `AndroidTts.kt` touches the platform, only the needed
  `TextToSpeech` calls, no `Bundle`, no logging, no networking).

### 3.8 Parent area, first run and the app shell (`:core:parentarea`, `:core:app`)

The parent area's scaffold, the first run and the shell every app's single activity uses (00 §4, §6.2, §6.7, §13
WP-C08). Two modules: the scaffold cannot live in `:core:parental` (`:core:diagnostics` and `:core:speech`, whose
screens and state it shows, depend on `:core:parental` or sit beside it), and the shell needs all of them plus
`:core:storage`. Details are in the KDoc of `CatDadJrApp`, `CatDadJrActivity`, `CatDadJrRoot`, `ParentAreaScreen`,
`ParentAreaConfig`, `FirstRun.kt` and `SetupStore`; what an app work package needs to know:

- **An app's whole wiring** is its activity:

  ```kotlin
  class MainActivity : CatDadJrActivity() {
      override fun appSpec() = AppSpec(fileName = "SketchPad", registry = SketchFeatures.registry)
      override fun onCreate(savedInstanceState: Bundle?) {
          super.onCreate(savedInstanceState)
          setShellContent(parentAreaConfig) { openParentArea -> SketchHome(app, openParentArea) }
      }
  }
  ```

  `fileName` is the `<App>` of export names (letters and digits). `app` is the process's `CatDadJrApp`: `flags`,
  `look`, `sounds`, `speech`, `controls`, `diagnostics`, `quarantine`, `files`, `shareCache`, `sharer`, `gallery`,
  `photos`, `archives`, `folders`, `images`, `setup`, `scope`. The kid UI puts the kit's `ParentButton(onOpen =
  openParentArea)` somewhere; nothing else opens the parent area. Inside `setShellContent` the features, the theme
  (with the app's `KidSounds`) and speech are already provided: do not wrap the kid UI in them again.
- **The composition root** (`CatDadJrApp.install`, main thread, idempotent) creates one of everything per process, in
  the order the contracts above require: the quarantine and `AtomicFiles`; diagnostics (crash handler first, then
  `collect()` in the background); the share cache and `clearOnColdStart()`; the feature flags and the look settings;
  `KidSounds`, then `KidSpeech` with that `KidSounds` as its gate; the parental controls with
  `onSessionEnded = { scope.launch(start = UNDISPATCHED) { flags.applyPendingChanges() } }`; the rest of storage; the
  setup marker. `CatDadJrActivity` calls it first thing in `onCreate`, before `super.onCreate`. The app template's
  manifest declares no `Application` class and needs none; an app that has one may call `install` from its
  `onCreate` as well (same root).
- **What is on screen** is decided in one place, `shellRoute` (`ShellRouteTest` holds its whole truth table):
  nothing while the PIN status, the setup marker or the look settings are still being read; the **first run** while
  no PIN is set, whatever else is stored (a fresh install, a restore or a device transfer, a lost or damaged PIN
  file); "finish setting up" (PIN, then the remaining steps) while a PIN is set and the first run was not finished;
  the **parent area** while a parent session runs; the **kid UI** otherwise. This is the REQUIRED rule of 3.5: the
  kid UI is not composed in any other state, and it is not composed under the parent area either (its saveable state
  is kept and comes back).
- **First run** (00 §6.2): step 0 is the welcome with the "Read PIN keys aloud" switch (owner decision: off, offered
  here); steps 1–3 are `:core:parental`'s `FirstRunPinSetup`; step 4 the age band (a named band applies its preset
  and stores `UiSize.defaultFor(preset)`; a restored Custom set can be kept); step 5 the app's own
  `ParentAreaConfig.firstRunStep`, if it has one. Steps 4 and 5 run inside the parent session the PIN setup started;
  finishing writes the marker, applies the settings and ends the session. That last step (`finishFirstRun`) starts
  at once and runs to its end even when its screen is gone in the same moment (the screen off right after the tap):
  it is not left waiting for a composition scope that was cancelled, which would leave "Finish" dead.
  - *What survives:* a rotation keeps the step everywhere (and the session). Process death before the PIN was saved
    starts again at step 0 (a PIN or code is never in saved state or on disk before `:core:parental` saves it).
    Process death, the app leaving the foreground or two idle minutes after the PIN was saved lead to "finish setting
    up": the parent enters the PIN, then step 4.
  - *The marker* is `noBackupFilesDir/setup/first-run`, one fixed line, never backed up (the template's rules exclude
    nothing in `noBackupFilesDir` because the system never includes it). Missing, unreadable or anything but its
    "complete" line reads as not finished: fail closed. A new first run writes "started" over it; when that cannot
    be written, the marker is deleted, so an old "complete" cannot outlive a lost PIN. It holds no secret and
    nothing about the child.
- **The parent area** (`ParentAreaScreen`, shown by the root; apps never call it): the nine sections of 00 §6.7 in
  that order; two panes at 840 dp and wider. An app plugs in through `ParentAreaConfig`:
  - `creations` (section 4) and `appSection` (section 5): composables with a `ParentSectionScope` receiver. Use
    `DeleteAllButton(label, confirmTitle, confirmText) { … }` for "delete everything": it confirms in a
    `SecureDialog`, asks for the PIN (`GateReason.DeleteAll`) and only then runs the block, to its end. Use
    `scope.controls.parentGate.requirePin(GateReason.X)` before anything else that leaves the app or destroys a lot.
    `ParentSectionHeading`, `ParentSectionText`, `ParentSwitchRow` and `ParentChoiceRow` are the scaffold's own rows.
    Without `creations` / `appSection` the section is not listed.
  - `featurePreview` (the picture beside a feature's switch), `licences` (added to the shared ones), `restoreTarget`
    (for the diagnostics viewer's quarantine), `about` (`AboutInfo`: name, `appVersionName(context)`, tagline, icon).
  - **An app's parent sections live in the sub-package `parent` of its namespace** (`studio.catdad.jr.sketch.parent`;
    `sample/…/sample/parent/SampleParentArea.kt`): everything its `ParentAreaConfig` shows. The template's
    `AppGuardsTest` runs two compiled-class checks of `:core:testing` on that package, and both fail when it holds
    no class:
    - the window rule, `ParentUiClassGuard.assertNoRawWindows(anchor, packagePath)`: windows follow 3.5
      (`SecureDialog`, `SecureBottomSheet`, `SecurePopup` only), no text field, no logger. Its lists hold every
      class of Material 3 and Foundation whose code reaches a window or a text field, also those that only bring
      a tooltip, an overflow menu or an input field along (`Snackbar`, `Label`, `AppBarRow`, `ButtonGroup`,
      `SearchBar`, `ModalWideNavigationRail`, `DatePicker`, `TimeInput`, a bottom sheet's drag handle):
      `MaterialWindowOwnersTest` reads the pinned libraries, follows their calls method by method and fails when
      a class that opens a `Dialog`, a `Popup` or a platform window, or brings a text field, is on no list (a
      library update that adds one fails there). Like the exit rule it follows the package's code into the app's
      other classes;
    - the exit rule, `ParentExitGuard.assertGatedExits(anchor, packagePath, allowed)`: nothing that leads out of the
      app. It fails on every reference to:
      - any member of a platform or AndroidX class (not Compose's own) whose name begins with `start`, `send` or
        `bind` (`startActivity*`, `startSearch`, `LauncherApps.startMainActivity`, `ShareCompat…startChooser`,
        `startService`, `sendBroadcast*`, `bindService`), except `startLockTask`; the usual names of those calls on
        any class, whoever the receiver is, and `showAssist` / `triggerSearch`;
      - an `Intent` constructor, `Intent.createChooser` / `parseUri`, `PendingIntent`, `IntentSender`,
        `PackageManager.getLaunchIntentForPackage`, `ShareCompat`, `LauncherApps`, `SearchManager`;
      - the clipboard: `ClipboardManager`, `ClipData`, Compose's `Clipboard` / `ClipboardManager` /
        `LocalClipboard`, and the text toolbar;
      - `UriHandler` and `LocalUriHandler`, `LinkAnnotation` / `UrlAnnotation`, `SelectionContainer` (its text
        menu shares and searches), the activity-result launchers, `android.webkit` and `androidx.browser`;
      - a platform view in Compose (`androidx.compose.ui.viewinterop`, `AndroidView`), `Linkify`,
        `LinkMovementMethod`, `URLSpan`, `TextView.setAutoLinkMask` / `setTextIsSelectable` / `setLinksClickable`
        / `setMovementMethod`;
      - reflection: `java.lang.reflect`, `Class.forName` and the `Class` lookups, `ClassLoader.loadClass`, method
        handles.

      Also as a method reference. A call on the app's own class is judged by the class that declares the member:
      `startSearch(…)` inside a subclass of `Activity` is `Activity.startSearch`. A call is also judged by what
      its owner **is**: every class a reference names is loaded, and one that extends or implements a listed
      class is one of them, whoever wrote it (`AndroidUriHandler(context).openUri(…)`, a library's `UriHandler`
      or `WebView` subclass, `LabeledIntent(…)` for `Intent(…)`); a class that cannot be loaded fails the rule.
      The classes behind Compose's interfaces are listed by name as well (`AndroidUriHandler`,
      `AndroidClipboardManager`, `AndroidClipboard`, `AndroidTextToolbar`, and `Html_androidKt`:
      `AnnotatedString.fromHtml` and `Spanned.toAnnotatedString` make a `LinkAnnotation.Url` from every
      `<a href>`). And the rule **follows the
      package's code into the rest of the module**: a call to a function of another class of the app is followed
      into its body, and on from there (a call through one of the app's own types reaches every override in the
      app; making an object reaches all of its methods; a lambda reaches its body), so a helper outside `parent`
      hides nothing; a finding there says where it was reached from. What it does not follow: an object or a
      lambda that code outside `parent` made and only hands in (a `() -> Unit` parameter that the kid UI passes to
      a parent section). Keep such callbacks out of parent sections. A place that is behind the PIN is listed as a
      `GatedExit(className, method, references, reason)`: one method, exactly the references it uses, and a written
      reason. An entry without a reason, with a reference the method does not use, or that matches nothing fails.
      The rule sees what a method names, not who calls it or what the intent holds: the reason is what the reviewer
      reads, and the behaviour test (no intent before the PIN) stays the proof.
    - and over **every** class of the app, kid UI included, the kit rule,
      `ParentUiClassGuard.assertOnlyKitWindows(anchor)`: no Compose, Material or platform window and no text field
      but the kit's own (`KidDialog`, `KidTextField` and the kit's menus; the secure wrappers). A raw
      `DropdownMenu`, `AlertDialog`, `Popup`, tooltip, `Toast` or `TextField` in kid UI fails: the kit guards its
      windows against the exit keys where it makes them (below), and its text field has no platform text menu.
      It also runs over `:core:app` and `:core:parentarea`.
    The same two rules run over `:core:parentarea` (`ParentAreaClassGuardTest`: one allowed place, `openMail`, the
    About contact, which has one caller) and `:core:app` (`AppClassGuardTest`: none). The exit rule also runs over
    the diagnostics viewer (`:core:diagnostics`, `DiagnosticsUiExitGuardTest`: one allowed place, `copyToClipboard`,
    "Copy diagnostics", which has one caller, after `requirePin(GateReason.AppAction)`).
- **Leaving the parent area:** every way out ends the parent session, and the session's end is the one place that
  applies the parent's changes (the root's `onSessionEnded` above). Done, back and up at the top level end it in the
  scaffold; the activity stopping, the screen turning off and two idle minutes end it in `:core:parental`. No screen
  calls `applyPendingChanges()` itself, so none can forget to. On one pane, up and back inside a section lead to the
  list; at the list back leaves and "Done" is always there. A predictive back gesture arrives at the same handler.
- **What leaves the app from the parent area** asks for the PIN again each time: the About screen's contact
  (`ACTION_SENDTO`, `mailto:` and nothing else, only after `GateReason.ExternalExit`; a mail app that is missing or
  may not be started ends in the same quiet "no mail app" line), delete-all, and the diagnostics viewer's own
  actions (3.6: copy to the clipboard, delete all). So does what loosens a gate: switching "Ask for PIN each time I
  share" **off** (Security) asks for the PIN, every time; switching it on does not. "Pin this app now" in Help calls `Activity.startLockTask()`; it starts no
  other app. What the system then shows (its own confirmation, or nothing when app pinning is off in Settings) is
  UNCONFIRMED on devices.
- **Speech:** the parent area calls `speech.checkAvailability()` each time it opens, and "Look and sound" shows a
  hint whenever `availability.needsParentHint` (for `NonSystemDefault`, `:core:speech`'s
  `speech_hint_non_system_default`).
- **The window guards** (`CatDadJrActivity`, `ExitKeys`): edge to edge; `importantForAutofill =
  NO_EXCLUDE_DESCENDANTS` on the root view; the hardware keys of `ExitKeys.KEY_CODES` consumed, pressed and
  released, in `onKeyDown` / `onKeyUp` (androidx restricts overriding `dispatchKeyEvent`), and `onSearchRequested()`
  answers false. The keys, and what the window's fallback handler (`PhoneFallbackEventHandler`) does with each when
  nobody consumes it:
  - Call (dialer; held: voice command), Camera (held: the `CAMERA_BUTTON` broadcast, which a camera app answers),
    Search (held: `SEARCH_LONG_PRESS`), Assist and Voice assist;
  - the voice keys, `KEYCODE_HEADSETHOOK` (79, a wired headset's button) and `KEYCODE_MEDIA_PLAY_PAUSE` (85): the
    handler passes media keys to the media session service, whose long press on these two (`isVoiceKey`) starts
    `RecognizerIntent.ACTION_WEB_SEARCH`, a voice search outside the app, with no PIN;
  - every other media key the handler passes on (`KeyEvent.isMediaSessionKey`, and audio track): play (126), pause
    (127), stop, next, previous, rewind, fast forward, record. They are no voice keys today, but they drive whatever
    media app ran last, and the kid apps play no media, so nothing is lost by consuming them.
  Volume keys are left alone. A dialog is a window of its own whose keys do not pass the activity. A window is
  guarded (autofill off, and a `View.OnUnhandledKeyEventListener`, which the platform asks before the fallback
  handler) in three layers; `ExitKeys` and the hook live in `:core:designsystem` (`window/ExitKeys.kt`;
  `studio.catdad.jr.core.app.ExitKeys` is an alias), so the kit guards its own windows without any wiring:
  1. **where it is made:** the content of every window-creating component of the kit calls `GuardWindowKeys()`,
     which guards `LocalView.current.rootView`: `SecureDialog`, `SecureBottomSheet`, `SecurePopup`
     (`:core:parental`), `KidDialog` and the text menu's popup (`:core:designsystem`). These five are all the
     windows the modules open. A PIN prompt that comes back with a new activity (a rotation while it shows) is
     composed in the activity window's first traversal and gets the focus directly: no window changes its focus,
     so nothing but the dialog itself can ask (`CatDadJrShellTest`: "a PIN prompt that comes back with a new
     activity is guarded…");
  2. **layout:** every guarded window guards all windows on screen whenever it is laid out
     (`OnGlobalLayoutListener`);
  3. **focus:** and whenever its window focus changes.

  The two listeners sit on the window's `ViewTreeObserver`, which is new whenever the root view gets a new window
  (a platform `Dialog` that is dismissed and shown again keeps its decor view), so a guarded root puts them on
  again each time it is attached (`ExitKeysTest`: "a dialog that is dismissed and shown again watches its new
  window").

  `ExitKeysTest` sends every key, down and up, through a guarded dialog's real input pipeline (`ViewRootImpl`) and
  through an unguarded one's. The handler and the service were read with `javap` from the Android 17 framework
  classes that Robolectric ships; a device maker's framework is UNCONFIRMED. Keys the system takes before any app
  are out of reach, and only app pinning contains them: Home, Recents, power, most assistant gestures, and the
  keyboard's app-launch keys and shortcuts, which the input service turns into key gestures before a window sees
  them (`com.android.server.input.KeyGestureController` with `AppLaunchShortcutManager`: `KEYCODE_EXPLORER` (64,
  browser), `KEYCODE_ENVELOPE` (65, mail), `KEYCODE_CONTACTS` (207), `KEYCODE_CALENDAR` (208), `KEYCODE_MUSIC`
  (209), `KEYCODE_CALCULATOR` (210), and the Meta/Search shortcuts for the assistant, settings, search and the
  default apps, `KeyGestureEvent.KEY_GESTURE_TYPE_LAUNCH_*`; read with `javap` from the same classes, behaviour on
  devices UNCONFIRMED). That focus really moves this way on devices, and that
  the listener runs before the fallback there, is UNCONFIRMED: `ShellInstrumentedTest` (compiled by `check`, run with
  `./gradlew :core:app:connectedDebugAndroidTest`) is the test for it.
- **Tests, and what app modules reuse** (`:core:testing`):
  - `SecureWindowWatch` is 3.5's window walk and window hook for any module: `start(parentUiTags)`,
    `watch(composeRule)`, `assertSecure()` after every step. The module needs
    `src/test/resources/<its package path>/robolectric.properties` with
    `shadows=studio.catdad.jr.core.testing.WindowWatchShadow`; `assertSecure()` fails if the hook never ran.
  - `TestProcessLifecycle.install(application)`: Robolectric does not run the `androidx.startup` initializer that
    attaches `ProcessLifecycleOwner`, so in a local test the process never counts as in the foreground and no parent
    session starts. This drives the real object from the test's activities (and puts it back in `close()`).
  - `FakeAndroidKeyStore.install()`: an "AndroidKeyStore" provider for the JVM, so that the real
    `AndroidKeyStorePepper` and the real composition root run in a local test (`deleteAllKeys()` is a restore or a
    device transfer). Never on a device: it only exists on test classpaths.
  - `ParentUiSteps.kt` (`pressTag`, `awaitTag`, `awaitThat`, `awaitTextAt`): steps that assert the window watch.
    A PIN check is PBKDF2 at its real cost on a real thread: wait for the pad's answer (`awaitTextAt(MESSAGE)`)
    before typing again.
  - End to end on the real app: `sample`'s `SampleShell` starts `MainActivity`, drives it by its UI, and "kills the
    process" between launches with `CatDadJrApp.installed?.shutDownForTest()` (test-only). Copy it for an app's own
    end-to-end tests. Its kid watch fails a test if the kid home is on screen in any state but "PIN set, first run
    finished, no parent session".
  - `androidx` `FileProvider` maps nothing on a host whose file separator is not `/`: the one test that needs the
    share sheet's intent is skipped on Windows (as 3.3's `FileProviderDeclarationTest`); the share **gate** is tested
    on every host.
- **One activity, and a second instance changes nothing.** The template sets no `launchMode` (the launcher's
  `singleTask` is its own spec's). Whatever starts another instance of the activity (a second task, a launcher
  shortcut, multi-window) gets the same screen: the PIN state, the parent session, the first-run marker and the
  first-run progress belong to the process (`CatDadJrApp`, one per process), not to an activity, and `shellRoute`
  reads only those (`ShellRouteTest`). A second instance cannot show the kid UI while the first shows the first
  run, nor the parent area without the session; `CatDadJrShellTest` ("a second instance of the activity shows what
  the first shows") starts one beside a finished first run: same root, kid UI, no parent area. A window reaches the
  window manager before its content is composed, so `CatDadJrActivity.onCreate` holds FLAG_SECURE on every new
  activity window until its first traversal has run (`secureUntilFirstLayout`, `:core:parental`): the first
  composition runs in that traversal and takes its own hold if it shows parent UI (`SecureActivityWindow`);
  otherwise the flag goes one message later. A second instance beside parent UI, and an activity that comes back
  with a PIN prompt, therefore never have a window without the flag (`CatDadJrShellTest`: "a second instance beside
  parent UI has a secure window from the start, and kid UI loses the flag again"; the JVM window watch reported the
  window before). The release is a counted one, never a plain `clearFlags`: a window that was secure before, and one
  under a parent hold, stay secure (`SecureUntilFirstLayoutTest`). The platform attaches the views in the window's first traversal, before the first relayout and
  the first draw (`ViewRootImpl.performTraversals`, read with `javap` from the Android 17 framework classes that
  Robolectric ships); the behaviour on devices is UNCONFIRMED.
- **Every app ships the guards, and the build checks that it does.** `templates/app/src/test/kotlin/AppGuardsTest.kt`
  (section 6) runs `DiagnosticsCallGuard` over every class the app module compiled, whatever its package, and the
  window rule and the exit rule over the app's `parent` package, and the kit rule over all of its classes (above).
  The rules load the app's and the platform's classes, and the exit rule's allowed places and their reasons are
  written in the test, so they stay a unit test; `catdadGuardCheck<Variant>` (section 4) fails the build of an app
  that has no `AppGuardsTest.kt` with the three calls (a scan of the source text: it shows that the test is there, not what it is pointed at; fix pass 2
  left it at that, since running the rules in the build would need the platform's classes and the app's list of
  allowed places there), and runs the diagnostics check itself, so that one does not depend on the file at all.

## 4. How the security checks work

`catdad.security` registers one task per variant, `catdadSecurityCheck<Variant>` (`...Jvm` for JVM
modules), plus `catdadSecurityCheck` (all variants, part of `check`) and `catdadSecurityReport`.

- For Android modules the task **transforms the merged manifest** (AGP Artifacts API): it audits the
  manifest that AGP merged, including everything libraries injected, and only then hands a byte-for-byte
  copy on to packaging. `assembleDebug`, `assembleRelease`, `bundle*` and an IDE run all go through it.
- The task cannot be switched off. Excluding it with `-x` while something needs it (or while a task it
  finalizes runs), `enabled = false`, `onlyIf`, `doFirst`, `doLast` and any change to `actions` all stop
  the build. (A skipped check would leave the manifest that an earlier build verified in place, and
  packaging would reuse it.) When the task graph is ready, every check must still have exactly its own
  one action, so actions added through Gradle's internal API fail too. The same `-x` / `enabled = false`
  guard covers the lint tasks of non-debuggable variants (`lintVital*`, `lintAnalyze*`, `lintReport*`,
  `lint<Variant>`).
- **Ledger** (defence in depth): every check tells a build service (`catdadSecurityLedger`, registered
  by `catdad.root`, configuration-cache safe) when its audit ran to the end. A task-completion listener
  fails the build when a check was skipped, finished without completing its audit (an action stopped or
  replaced it after all guards ran), or reported UP-TO-DATE without its report. Its report, and the
  package an app's package check guards, are deleted; run `./gradlew clean` after removing the cause.
- **R8 check** (WP-C01-fix2): every minified app and library variant also gets `catdadR8Check<Variant>`, which
  audits R8's printed configuration (every rule R8 used) after `minify<Variant>WithR8`; see "R8 rules" below.
- **Guard check** (WP-C08 review): every app module also gets `catdadGuardCheck<Variant>`, for every variant. It
  reads **every class that ships with the variant** (AGP's class artifact of scope `ALL`: the module's own
  classes, the project's library modules' and the external libraries'; nothing is transformed; `:sample`: about
  13 000 classes, no finding outside the project's own code) and fails when a `DiagLog` or
  `DiagnosticsEvent.define` call passes anything but string constants (section 3.6), in the app or in a library
  module it ships; when there is no class (the generated `R` classes do not count: a check that read nothing must
  not pass); when a class cannot be read, or a class jar the variant lists is missing (it is not skipped); when the
  app's entry activity (every activity with a `MAIN` intent
  filter in the merged manifest, an alias as its target) is not among the classes read, which is how the check
  knows that it read the app; and when the module has no `src/test/**/AppGuardsTest.kt` that calls
  `ParentUiClassGuard.assertNoRawWindows(`, `ParentExitGuard.assertGatedExits(` and
  `ParentUiClassGuard.assertOnlyKitWindows(` outside comments and strings (section 3.8). Its inputs (class folders, class jars, manifest) are set by the plugin and locked
  (`disallowChanges()`): a build script that sets them afterwards fails the configuration, and what a script
  registered for every task runs before the plugin's wiring and is overwritten by it. `catdadSecurityCheck` and
  `package<Variant>` / `package<Variant>Bundle` depend on it, and like every check it cannot be excluded or
  disabled. Its report is `build/reports/catdad-security/<variant>-guards.txt`.
- **Package check** (00 §9.6(6)): app modules also get `catdadPackageCheck<Variant>Apk` and
  `catdadPackageCheck<Variant>Bundle`. `assemble<Variant>` / `install<Variant>` depend on the first,
  `bundle<Variant>` on the second, and neither can be skipped. They also finalize the tasks that write
  the packages (`package<Variant>`, `sign<Variant>Bundle`), so running those on their own still audits
  the result. APKs made out of the bundle get their own finalizing checks:
  `catdadPackageCheck<Variant>UniversalApk` (`package<Variant>UniversalApk`), `…ApksFromBundle`
  (`makeApkFromBundleFor<Variant>`), `…ExtractedApks` and `…ExtractedApksFromBundle` (the `.apks` sets of
  `extractApksFor<Variant>` / `extractApksFromBundleFor<Variant>`); every APK in their output, also inside
  an `.apks`, is audited (splits as features), and the output is deleted on a violation. The graph check
  also goes by task name: when `package*`, `sign*Bundle`, `assemble*`, `bundle*`, `install*` or one of the
  bundle-APK tasks is in the build, its check must be too, after the task that writes the package (before
  `assemble` / `bundle` / `install`). Removing a finalizer or a dependency in a build script does not help.
  They read the **compiled** manifest out
  of the final APK, and out of every module of the final AAB, and judge it with the same rules as the
  merged-manifest check. That catches what changes the manifest after the merged-manifest audit:
  aapt2 parameters (`--debug-mode`), a manifest transform registered later by another plugin or a
  build script, a plugin that rewrites the package. On a violation the package is deleted (for APKs, the
  whole output directory, so packaging runs again); the message asks for `./gradlew clean` after the fix.
  - The `dataExtractionRules` of the compiled manifest are followed through the package's resource table
    (`resources.arsc`, every configuration; for an AAB, `aapt2 convert` of the whole module) to the rules
    file(s) that ship, which are decoded and judged by the same backup-rules audit as the source file.
    Rules that cannot be resolved or read fail (`package.backup-rules-unreadable`).
  - **Code placement** (00 §4: no dynamic code loading, no native code except the accepted libraries;
    owner decision, fix pass 3). Judged by content (magic bytes), not only by name. DEX (and CompactDex,
    ODEX, VDEX, OAT) may only be `classes.dex`, `classes2.dex`, … at the APK root, without a gap, or
    `<module>/dex/classes*.dex` of the AAB's base and dynamic-feature modules. Native code (ELF or `.so`)
    may only be `lib/<abi>/<name>` (`<module>/lib/<abi>/` in an AAB) with `<name>` on the module's
    `catdadSecurity { nativeLibraries }` list, ELF magic, and every LOAD segment aligned to at least
    16 KB; nothing else may sit under `lib/`. `<module>/root/` of an AAB (copied to the APK root),
    `assets/`, `res/`, `META-INF/` and asset or AI packs hold no code. Archives inside the package are
    scanned recursively (same caps as the content scan); DEX or native code inside one fails. Unreadable
    packages fail. Dependency archives are not judged for DEX: AARs carry tooling jars that never ship
    (Compose UI's App Inspection `inspector.jar` is DEX).
  - **The DEX is the D8 / R8 output** (fix pass 4). The check takes the variant's DEX directories
    from AGP as task inputs (the same artifacts packaging reads: project, external-library and
    library DEX, global synthetics, desugared library; R8's output in release) and requires the root
    `classes*.dex` of every app APK (also the universal APK and the base APK of an `.apks`) and
    `base/dex/` of the AAB to be the same files: same count, same SHA-256 each (packaging renumbers
    them, so names are not compared) (`package.dex-mismatch`). AGP exposes these artifacts only
    through its internal API (`AgpInternals.kt`); if a future AGP moves them, the build stops instead
    of skipping the comparison.
  - **Java resources** are copied to the package root, so a resource named `classes2.dex` would run
    as code. The variant's merged Java resources (directories and jars, from the module and its
    dependencies) are scanned; DEX or native code among them, by content or by name, fails with "a
    Java resource that would be packaged as code" (`package.java-resource-code`). AGP drops `.so`
    files from Java resources; a dependency jar's `lib/<abi>/*.so` is merged as a native library and
    judged by the list.
  - The audited files of a check (the DEX output, the Java resources, the derived APKs of the bundle
    tasks) are fixed when the check is registered; a build script cannot swap them for a decoy.
  - The compiled manifest is decoded by the plugin's own binary-XML reader (`security/XmlTree.kt`),
    which reads attributes by their resource id, as the platform does. It refuses a second or late
    string pool or resource map, and, in compiled manifests, duplicate attributes, attributes out of
    resource-id order, android attributes without a framework id and framework ids outside the android
    namespace (`manifest.foreign-namespace`): the platform and the decoder could read those differently.
    The same goes for an attribute with **two readings** (WP-C07 re-review). A compiled attribute stores
    a raw string and a typed value. The platform reads most of the manifest from the typed value
    (`TypedArray`), but the `<action>` and `<category>` of an intent, `package`, `split`, the installer's
    first look at `<uses-sdk>` and the backup rules from the raw string (`XmlBlock.Parser.getAttributeValue`).
    aapt2 writes a string with the same string as both and gives no other type a raw string, so anything
    else was written by something else: a raw `android.intent.action.MAIN` under a typed `…TTS_SERVICE`
    would otherwise pass as the known-safe query. Such an attribute fails wherever it is
    (`manifest.foreign-namespace`), in a `<queries>` entry also as `manifest.malformed-query`; on the
    `split` name of an APK made from the bundle as `package.unreadable`; in the shipped backup rules as
    `package.backup-rules-unreadable`. `aapt2 dump xmltree` was not
    used: its text output does not escape line breaks in values, so a crafted value could forge lines.
    The aapt2 that AGP uses (`androidComponents.sdkComponents.aapt2`) is used twice: `aapt2 convert`
    turns each AAB module's proto manifest into the binary format (as bundletool does), and
    `aapt2 dump badging` (which escapes line breaks) is compared with the decoder's reading; any
    disagreement fails (`package.decoder-mismatch`).
- `com.android.test` modules (macrobenchmark, baseline profile generators) apply `catdad.security`
  for the module guard but have no check: they build instrumentation APKs that never ship and are
  never installed outside a test run, and the app they test is audited. Dynamic-feature modules are
  audited like libraries (kind `dynamic-feature`), and again inside the app's AAB.
- Every failure message says what was found, why it matters, how to fix it and which spec section
  applies. The same text is in the report file.
- All tasks work with the configuration cache.

Example (a planted `INTERNET` permission):

```
> CatDad Jr security check FAILED for :sample (release): 1 violation(s).
  1. [manifest.forbidden-permission] Forbidden permission in the merged manifest: android.permission.INTERNET
     Why:  CatDad Jr apps are fully offline: no network access, ever (00 §1).
     Fix:  Remove the <uses-permission>. If a library injects it, build/outputs/logs/manifest-merger-<variant>-report.txt names the source; ...
     Spec: 00-shared-platform §9.1, §9.6(1)
```

### Rules

| Rule id | Fails when | Can be allowlisted |
|---|---|---|
| `manifest.forbidden-permission` | A permission of 00 §9.1 is in the merged manifest (`INTERNET`, network state, location, storage, `READ_MEDIA_*`, camera, microphone, `AD_ID`, `POST_NOTIFICATIONS`, ...), or one of the **never-allowlist tier** (WP-C01 review M3): `CHANGE_NETWORK_STATE`, `CHANGE_WIFI_STATE`, `CHANGE_WIFI_MULTICAST_STATE`, `NEARBY_WIFI_DEVICES`, `UWB_RANGING`, every `BLUETOOTH*`, every `ACCESS_ADSERVICES_*`, `com.google.android.c2dm.permission.RECEIVE`, `com.android.vending.BILLING`, `GET_ACCOUNTS`, `PACKAGE_USAGE_STATS`, `READ_CALL_LOG`, `READ_SMS`. `LOCK_APPS` and `VIBRATE` stay allowable (spec 04). | Never |
| `manifest.unlisted-permission` | Any other `<uses-permission>`. | `permissions` |
| `manifest.declared-permission` | A custom `<permission>` other than the androidx.core one. | `declaredPermissions` |
| `manifest.unlisted-query` | A `<queries>` entry (package visibility: which other apps this app can see) other than the known-safe one of 00 §9.2, the `<intent>` with only the action `android.intent.action.TTS_SERVICE` that `:core:speech` declares (WP-C07 review). Every `<package>`, every `<provider>` authority and every other `<intent>` fails (another action, or that action with a category or data added), in the merged manifest of every app and library variant and again in the built APK and AAB, wherever it was merged from. The message prints the entry in the form the allowlist takes. | `queries` |
| `manifest.malformed-query` | A `<queries>` entry that the audit cannot read exactly as the platform does: a resource reference, a control character, a blank or missing name; an `<intent>` with more than one action, scheme, host or type, or with neither an action nor data; an attribute or child element that is not part of a query; an element other than `<package>`, `<provider>` and `<intent>` (the platform skips it, but reads the entries inside it); in a compiled manifest, an attribute whose raw string and typed value are two readings (the platform reads an intent's action and category from the raw string; WP-C07 re-review). | Never |
| `manifest.exported-component`, `.exported-missing`, `.exported-not-literal` | A component is exported (or does not say), other than the one MAIN/LAUNCHER entry activity. | `exportedComponents` |
| `manifest.exported-privileged` | An allowlisted exported component is privileged: a VpnService, NotificationListenerService, AccessibilityService, input method, device admin receiver, or any component guarded by a `BIND_*` permission. The Launcher's HOME activity is not privileged. | Never |
| `manifest.privileged-component` | Such a service or receiver is declared at all (exported or not). | Never |
| `manifest.foreign-namespace` | A namespace trick (WP-C01 review B1): an element in any namespace (`<x:uses-permission>`; the platform reads elements by local name, so the check does too and judges them as well), an attribute outside none / `android` / `tools` (aapt2's private `.../apk/prv/res/android` namespace is read as `android` and refused), or, in a compiled manifest, a framework attribute id under another name, or an attribute whose raw string and typed value are two readings (see "Package check" above). `dist:` is allowed inside `<dist:module>` of a feature only. | Never |
| `manifest.target-sdk` | The manifest does not target the `android-targetSdk` of the version catalog (00 §2; WP-C07 re-review): `<uses-sdk>` has another `android:targetSdkVersion` or none (the platform then takes `minSdkVersion`), there is no `<uses-sdk>` or more than one, or, in a compiled manifest, the level is not a plain decimal integer under the attribute's own resource id (the platform reads a string there as a codename). Checked in the merged manifest of every app variant and again in the built APK and AAB. Package visibility is filtered only for apps that target 30 or later, so below that `<queries>` would mean nothing. The manifest of a library has no target level, and neither has a configuration split that bundletool writes (both have `minSdkVersion` only; measured): there a missing level passes, and one that is there must be the same. The level is a task input that the plugin reads from the catalog and locks; a catalog that pins a level below 30 fails every module, since every manifest would agree with it. | Never |
| `manifest.shared-user-id` | `android:sharedUserId` or `android:sharedUserMaxSdkVersion` on `<manifest>`. | Never |
| `manifest.test-only`, `manifest.instrumentation` | `android:testOnly="true"`, or an `<instrumentation>` element, in a non-debuggable variant. | Never |
| `aapt2.additional-parameters` | `androidResources.additionalParameters` (refused at configuration time) or the variant API's `aaptAdditionalParameters` is not empty. | Never |
| `package.*` | The package check (above): an APK / AAB cannot be read or decoded (`package.unreadable`), its shipped backup rules cannot be resolved or read (`package.backup-rules-unreadable`), aapt2 and the decoder disagree (`package.decoder-mismatch`), DEX or ART code sits outside the DEX slots (`package.dex-location`), native code sits outside `lib/<abi>/` (`package.native-location`), a native library is not on the list or not ELF (`package.native-library`) or not 16 KB aligned (`package.native-alignment`), an archive inside the package holds code (`package.nested-code`), the DEX is not exactly what D8 / R8 wrote (`package.dex-mismatch`), or a Java resource would be packaged as code (`package.java-resource-code`). The other rules of this table apply to the compiled manifest too. | Never |
| `manifest.unexpected-provider` | A ContentProvider other than `FileProvider` and the App Startup provider. | `providers` |
| `manifest.fileprovider-exported` | `FileProvider` is exported. | Never |
| `manifest.known-safe-guard-missing` | A known-safe entry of 00 §9.2 lost its guard: `ProfileInstallReceiver` without `android.permission.DUMP`, an exported `InitializationProvider`, the dynamic-receiver permission not at `signature` level. | Never |
| `manifest.emoji-compat-initializer` | `EmojiCompatInitializer` survives the merge. | Never |
| `manifest.unknown-startup-initializer` | An App Startup initializer other than `ProcessLifecycleInitializer` and `ProfileInstallerInitializer`. | `startupInitializers` |
| `manifest.intent-matching-flags` | `<application>` lacks `intentMatchingFlags="enforceIntentFilter"`, or a component overrides it. | Never |
| `manifest.cleartext-traffic`, `.network-security-config`, `.backup-agent`, `.accessibility-service` | The attribute or service exists at all. | Never |
| `manifest.allow-backup`, `.data-extraction-rules` | `allowBackup` is not a literal, or `dataExtractionRules` does not point at an `@xml/` file of the module. | Never |
| `manifest.release-debuggable` | A release variant is debuggable. | Never |
| `manifest.malformed` | The merged manifest cannot be parsed (a DOCTYPE or entity is refused on purpose), an app has no `<application>`, or a permission has no name. | Never |
| `backup.*` | The rules file (or one shipped by a dependency) is missing or unreadable; lacks `<cloud-backup>`, `<device-transfer>` or `<cross-platform-transfer platform="ios">`; lacks `disableIfNoEncryptionCapabilities="true"`; does not exclude `parental.pb` in every section; lets any `parental.pb` location through; or has an unknown section. | Never |
| `fileprovider.*` | `file_paths.xml` exposes anything but `<cache-path path="share/">`. | Never |
| `r8.minify-disabled` | A non-debuggable build type of an app does not run R8 with resource shrinking. | `unminifiedBuildTypes` (never `release`) |
| `r8.log-stripping-missing` | The `Log.v/d/i` stripping rule is gone from an app variant's rule files. | Never |
| `r8.forbidden-directive` | A rule uses `-dontoptimize`, `-dontshrink`, `-dontobfuscate`, `-include` or an `@file` line, `-basedirectory`, `-applymapping`, `-injars`, `-outjars`, `-libraryjars`, or any directive that is not on the allowlist (`R8Policy.ALLOWED`: the keep family, `-if`, the two allowlisted assume directives, `-dontwarn`, `-dontnote`, `-keepattributes`, `-allowaccessmodification`, `-repackageclasses` and a few harmless others). Which rules are read: "R8 rules" below. | Never |
| `r8.assume-not-allowed` | An `-assume*` rule (`-assumenosideeffects`, `-assumevalues`, `-assumenoexternalsideeffects`, ...) that is not on `R8Policy.ASSUME_ALLOWLIST`: the `Log.v/d/i` and `DiagLog` stripping, and the reviewed AndroidX / Compose / kotlinx rules listed below. A rule may list a subset of an entry's members, nothing else. | Never (a new entry needs a security review) |
| `r8.keep-everything` | A keep rule that keeps every class, or every member of every class, without an annotation, supertype or class-type constraint: `-keep class ** { *; }`, `-keep public class *`, `-keepnames class **`, `-keepclassmembers class * { *; }`, `-if class ** -keep class <1>`. | Never |
| `r8.protected-target` | A keep, `-if` or assume rule names the parental-control code (`studio.catdad.jr.core.parental.**`), the design system's internal guards (`...core.designsystem.internal.**`) or the `Secure*` window wrappers (`studio.catdad.jr.**.Secure*`): by name, by a pattern with a literal part of those names (`studio.**`, `**.parental.**`, `**.Secure*`), as a supertype, annotation or member type. | Never (none is needed today) |
| `r8.unparseable`, `r8.rules-unreadable` | Rule text the audit cannot read as rules (a directive or `@` glued to a name, quotes other than `''`, an unclosed `{`, an `-if` without a keep rule), or a rule input that is missing, unreadable or larger than 1 MiB. | Never |
| `r8.configuration-missing` | `catdadR8Check<Variant>`: a minified variant without R8's printed configuration (`build/outputs/mapping/<variant>/configuration.txt`). | Never |
| `guards.diagnostics-constants` | `catdadGuardCheck<Variant>`: a `DiagLog.d/i/w/e` or `DiagnosticsEvent.define` call in the app's compiled classes whose arguments are not string constants loaded right before it, or a method reference to one (section 3.6). | Never |
| `guards.no-classes`, `guards.unreadable-class`, `guards.missing-classes` | `catdadGuardCheck<Variant>`: the variant has no compiled class of its own, a class file cannot be parsed, or a class jar that the variant lists is not there. | Never |
| `guards.launcher-activity` | `catdadGuardCheck<Variant>`: an activity that the merged manifest starts the app with (a `MAIN` intent filter; an alias counts as its target) is not among the classes the check read, or the manifest has none. The check was pointed at other classes, or the activity does not exist. | Never |
| `guards.app-guards-test` | `catdadGuardCheck<Variant>`: the app has no `src/test/**/AppGuardsTest.kt`, or none that calls the two parent-section guards and the kit rule (section 3.8). | Never |
| `lint.security-suppression` | An inline suppression of a security lint id (or `all`) in the module's own sources, resources or manifests: `tools:ignore`, `@SuppressLint`, `@Suppress`, `@SuppressWarnings`, `//noinspection`. Suppressing other ids is fine. | Never |
| `dependency.denied-content`, `dependency.unscannable` | The content scan: every jar, AAR and AAR `classes.jar` / `libs/` jar on the runtime classpath, whatever its coordinates (also `files()` jars of any module), contains a class path of a denied family (`okhttp3/`, `com/google/firebase/`, `io/sentry/`, ...; shaded copies under other prefixes match too), checked both on entry names and on the class each `.class` file declares (`this_class`), or cannot be scanned completely (streaming reader with caps: 200 000 entries, 1 GiB, nesting depth 3; nested `.jar`, `.aar`, `.zip`, `.apk`, `.aab` are scanned; entry names are treated as data, so `../` names are harmless; malformed or crafted archives and unreadable class files fail). | Hard families: never, also not with `file:`. Others: only the exact `group:name` of a reviewed module, never `file:` |
| `dependency.denied` | The runtime classpath contains a deny-listed library (00 §9.6 item 3). Hard families: OkHttp, Retrofit, Ktor client, Firebase, Play Services, ML Kit, Crashlytics, Sentry, Bugsnag, AppsFlyer, Adjust, Facebook, AdMob, `androidx.security:security-crypto`. Also name patterns of those and other network, telemetry, ads and billing SDKs. | Hard families: never. Pattern and extended matches: `dependencies` |
| `dependency.test-code` | Test code on the runtime classpath of an app or dynamic feature (WP-C03 review L3). Every variant: `project(":core:testing")`. Shipping variants (not debuggable, or the `release` build type) also: `androidx.test*`, `androidx.compose.ui:ui-test*`, `junit:junit`, `org.junit*`, `org.robolectric*`. In debuggable variants a test framework is caught by what it merges: androidx.test's exported `InstrumentationActivityInvoker$*` activities fail `manifest.exported-component`, and `androidx.test.*` components can never be allowlisted. Library modules are not checked for it: they ship through an app. | Never |
| `dependency.unresolved`, `dependency.local-file` | A dependency cannot be resolved, or a resolved runtime artifact is a `files()` / `fileTree()` jar, of this module or of any module it depends on. The key is the path relative to the module, or else to the repository root. | Local files: `dependencies` with `file:<path>` (never exempts the content scan) |
| `allowlist.unused` | An allowlist entry that nothing in the variant needs. | - |

The policy itself (lists of permissions, known-safe entries, deny rules) is one file:
`build-logic/convention/src/main/kotlin/studio/catdad/jr/buildlogic/security/SecurityPolicy.kt`.
Changing it needs a spec change and the security review first.

### Lint (00 §9.6 check 5)

- 52 security lint checks are `fatal` in every Android module (`LintPolicy.SECURITY_LINT_IDS`), so
  they also fail `lintVital<Variant>`, which runs in every release build.
- `UnknownIssueId` is fatal too. If an AGP update renames or removes a check, lint fails and names the
  id; update the list then. That is also how to confirm that a new id exists.
- A module cannot undo this: `disable`, `baseline`, `checkOnly`, `abortOnError = false`,
  `checkReleaseBuilds = false`, lowering a severity, or a `lint.xml` that touches a security id all fail
  at configuration time. Excluding or disabling the release lint tasks fails too (section 4), and so does
  an inline suppression of a security id (`lint.security-suppression`). For a false positive of a
  security lint, report it for the security review (briefing §5); suppressing other lint ids inline is
  fine.
- Lint checks that query the network during the build (newer versions, Play SDK Index) are disabled.

### R8 rules and logging (00 §3.1, §9.3)

`catdad.security` adds `-assumenosideeffects` for `android.util.Log` `v` / `d` / `i` to every app
variant. To see the proof: `<module>/build/outputs/mapping/release/configuration.txt` contains the rule,
and `dexdump -d` on the release APK shows no call to `Log.v`, `Log.d` or `Log.i`.

Any R8 rule can undo that, or worse: `-assumenosideeffects class android.view.Window { setFlags(int,int); }`
makes R8 delete the FLAG_SECURE calls, and an `-assumevalues` rule can make a gate always open. So every rule
R8 reads is parsed and judged (`security/R8Rules.kt`, WP-C01-fix2), twice:

- **Before R8**, in `catdadSecurityCheck<Variant>`: the variant's rule files (`proguardFiles`: the module's own,
  AGP's defaults, the CatDad base rules), the consumer rules of every library and module on the runtime classpath
  as R8 reads them (AGP's `android-filtered-proguard-rules` artifacts: this repository's modules, such as
  `:core:diagnostics`, and AARs and jars alike), a library's own `consumerProguardFiles`, the variant's
  `keepRules` source directories, and the rule files inside every dependency archive (the content scan).
  Directories are read recursively. A missing or unreadable input fails (`r8.rules-unreadable`). The files that a
  (forbidden) `-include` names are read too, so the report shows what they hold.
- **After R8**, in `catdadR8Check<Variant>`: R8's printed configuration, which holds the text of every rule source
  R8 used, including those the first check cannot see (rules that AGP generates from the module's own classes,
  `META-INF/proguard` in a class directory a build script added). Its report,
  `build/reports/catdad-security/<variant>-r8.txt`, lists every rule with its source and verdict. It finalizes
  `minify<Variant>WithR8`, `package<Variant>`, `package<Variant>Bundle` and `bundle<Variant>Aar` depend on it, and
  it cannot be skipped or excluded. `check` does not run it (it needs R8); `assembleRelease` / `bundleRelease` do.

The policy: directives from an allowlist only; never `-dontoptimize`, `-dontshrink`, `-dontobfuscate`, `-include` /
`@file`, `-basedirectory`, `-applymapping`, `-injars`, `-outjars`, `-libraryjars`; no keep-everything rule; no keep,
`-if` or assume rule that names the protected code; and assume rules only from this allowlist
(`R8Policy.ASSUME_ALLOWLIST`; the release graph of `:sample` has exactly these):

| Rule (class: members) | Why it is safe |
|---|---|
| `-assumenosideeffects android.util.Log`: `v`, `d`, `i` | 00 §9.3: release builds do not log below WARN |
| `-assumenosideeffects studio.catdad.jr.core.diagnostics.DiagLog`: `d`, `i`, `w`, `e` | 00 §9.3: `:core:diagnostics` consumer rules |
| Compose animation: `-assumevalues IsLookaheadAnimationVisualDebuggingEnabledKt` (`false`), `-assumenosideeffects` on static methods returning `LookaheadAnimationVisualDebugConfig` (`null`) and on `LookaheadAnimationVisualDebugHelperKt.LookaheadAnimationVisualDebugging` | A debug overlay of Compose itself; the `class *` rule only matches methods returning that Compose type |
| Compose runtime: `ComposerKt.sourceInformation*` calls removed; `Composer` / `ComposerImpl` `<clinit>` without side effects; `ComposeStackTraceMode.isMinified`, `ComposeRuntimeFlags.isMinified` = `true` | Tooling data for Layout Inspector, and "this app is minified" flags of Compose |
| DataStore: `SharedCounter$Factory.isDalvik()` = `true` | Platform detection: an Android app runs on ART |
| kotlinx-coroutines: `MainDispatcherLoader.FAST_SERVICE_LOADER_ENABLED` = `false`, `FastServiceLoaderKt.ANDROID_DETECTED` = `true`, `MainDispatchersKt.SUPPORT_MISSING` = `false`, `DebugKt` debug / assertion / stack-trace-recovery modes = `false` | Platform detection and debug modes of the coroutines library |
| AndroidX Startup: `StartupLogger` static methods removed | The library's own log calls |
| AndroidX Tracing: `ThreadTrack.assertThreadIdWhenNotOptimized` removed | A thread assertion meant for unoptimised builds |

A dependency update that brings a new assume rule, or changes one, fails the build: review what the rule removes
(it must only touch the library's own debug, logging, tooling or platform-detection code, never Android APIs or
our code), then add the exact rule to `R8Policy.ASSUME_ALLOWLIST` with its reason, in its own reviewed change.

## 5. Declaring an exception (allowlist)

In the module's build file. Each entry names one exact item and the spec section or review that allows it.

```kotlin
catdadSecurity {
    permissions.allow("android.permission.VIBRATE", reason = "01-catdad-sketchpad §7: Vibrator is used directly")
    exportedComponents.allowInDebuggableBuilds(
        "androidx.compose.ui.tooling.PreviewActivity",
        reason = "Compose previews; debugImplementation only",
    )
}
```

| Category | Entry is | Typical use |
|---|---|---|
| `permissions` | permission name | A permission that the app's own spec lists. |
| `exportedComponents` | fully qualified class name | The Launcher's HOME activity; debug tooling activities. |
| `providers` | fully qualified class name | A provider that a spec requires. |
| `startupInitializers` | fully qualified class name | An initializer that was reviewed. |
| `declaredPermissions` | permission name | A custom `<permission>` that a spec requires. |
| `queries` | the entry as the failure message and the report print it: `package <name>`, `provider <authority>`, or `intent` followed by its parts in this order: `action=`, `category=` (sorted), `scheme=`, `host=`, `mimeType=` | A package-visibility query that the app's spec lists, such as the Launcher's (04 §7.2): `queries.allow("intent action=android.intent.action.MAIN category=android.intent.category.LAUNCHER", reason = "04 §7.2")`. |
| `dependencies` | `group:name` or `file:<path>` | A false positive of the name patterns; a library approved by the 00 §9.5 review. |
| `unminifiedBuildTypes` | build type name | A build type that never ships, such as `nonMinifiedRelease` for baseline profiles. |

- Native libraries are a list, not an allowlist category: `catdadSecurity { nativeLibraries.add("libfoo.so") }`
  (cite the spec in a comment). It defaults to the libraries 00 §4 accepts: `libandroidx.graphics.path.so`
  (Compose), `libink.so` (`androidx.ink:ink-nativeloader` 1.0.0) and `libsqliteJni.so`
  (`androidx.sqlite:sqlite-bundled` 2.7.1). A listed library must still be ELF, 16 KB aligned and under
  `lib/<abi>/`.
- DataStore 1.3 brings `libdatastore_shared_counter.so`, which only `MultiProcessDataStoreFactory` loads. The
  apps use the single-process `DataStoreFactory`, so `catdad.android.application` leaves the file out of every
  package (`packaging.jniLibs.excludes`) instead of listing it; 00 §4 accepts no such library. Multi-process
  DataStore would fail on a device and needs a spec first (WP-C03).
- `allow(name, reason)` applies to every variant. `allowInDebuggableBuilds(name, reason)` applies to
  debuggable variants only: use it for anything that comes from a `debugImplementation` dependency.
- A blank reason is an error. So is an entry for something that can never be allowed (the "Never" rows
  above): the build fails at configuration time. The check tasks validate every entry again when they
  run, so an entry that got past the DSL (reflection, a write to a task input) fails then. The entry
  maps are not public; `allow()` and `allowInDebuggableBuilds()` are the only way in.
- An entry that a variant does not need fails that variant (`allowlist.unused`). Remove entries when
  the reason goes away.
- A `queries` entry in any other form than the printed one is refused at configuration time (it could never
  match). The text-to-speech query needs no entry, in any module; an entry for it is unused. A library module
  that declares a query allowlists it too, and so does every app that merges it.
- There is no global switch and no way to skip a rule for a whole module.

`ui-tooling` merges the exported `androidx.compose.ui.tooling.PreviewActivity` into debug builds, and
`ui-test-manifest` adds an exported activity of its own (the failure message names it). A module that
adds them declares the activity with `allowInDebuggableBuilds`, as `sample/build.gradle.kts` does.

## 6. Starting an app module from the templates

1. Copy the files of `templates/app/` into the module. Four keep their paths:
   `src/main/AndroidManifest.xml`, `src/main/res/xml/data_extraction_rules.xml`,
   `src/main/res/xml/file_paths.xml`, `proguard-rules.pro`. The fifth, `src/test/kotlin/AppGuardsTest.kt`, goes to
   `src/test/kotlin/<the app's package path>/` with its package line changed to the app's namespace (section 3.8);
   the build fails without it (`catdadGuardCheck<Variant>`). Put what the app shows in the parent area and the
   first run into the sub-package `parent` of the namespace: the guard test checks that package and fails while it
   is empty. Everywhere else in the app, open windows and text fields only through the kit (`KidDialog`,
   `KidTextField`, the secure wrappers): the guard test's kit rule fails on any other.
   Each file's header cites its spec sections and says what may change. `android:fullBackupContent` is not needed:
   only Android 11 and lower read it.
2. Apply `catdad.android.application`, `catdad.compose` and `catdad.robolectric`; set `namespace`, `applicationId`,
   `versionCode` and `versionName`; depend on `:core:app` and add `testImplementation(project(":core:testing"))`.
   The app's `MainActivity` extends `CatDadJrActivity` (section 3.8). See `sample/build.gradle.kts`.
3. Add the module to `settings.gradle.kts`, then run the commands of section 2.
4. Manifest, backup rules and FileProvider changes need the security review (briefing §5).
5. An app that depends on `:core:storage` inherits its FileProvider, the same element as the template's (the
   merger folds the two into one; `FileProviderDeclarationTest` keeps them identical). An app with no share
   feature replaces the element with
   `<provider android:name="androidx.core.content.FileProvider" tools:node="remove" />`.

The build-logic tests check that the templates pass the checks and that `sample/` uses them unchanged.

## 7. Dependencies and dependency verification

`gradle/verification-metadata.xml` lists the sha256 of every artifact, POM and module file that the
build uses: plugins, build tools and libraries, for the root build and for `build-logic/`. Verification
is strict. An unknown or changed file fails the build, and `settings.gradle.kts` stops the build if the
file is missing or if someone passes `--dependency-verification lenient` or `off`.

**Status: checksums only.** PGP signature verification is not enabled yet (see "Adding PGP" below).

### Adding or updating a dependency

1. Do the 00 §9.5 review if it is a runtime library outside AndroidX, Kotlin and Dagger/Hilt.
2. Change `gradle/libs.versions.toml` only. Versions are never written in module build files.
3. Regenerate with a **new, empty Gradle user home**. With a warm cache Gradle does not re-read parent
   POMs and BOMs, so it does not record them, and the next clean machine fails. A directory left over
   from a failed run counts as warm: use a fresh one every time.
   ```bash
   GH="$(mktemp -d)"
   for tasks in ":build-logic:convention:check" "check catdadSecurityReport" "assembleRelease bundleRelease"; do
     ./gradlew -g "$GH" --write-verification-metadata sha256 --rerun-tasks $tasks
   done
   ```
   These are the three CI runs, so exactly what CI resolves is recorded. They have to run real tasks,
   not `help` or `--dry-run`: lint, aapt2 and the Kotlin compiler are resolved only when tasks run. If
   your change affects a task that CI does not run, run it the same way:
   `./gradlew -g "$GH" --write-verification-metadata sha256 <task>`.
4. Review the diff of `gradle/verification-metadata.xml` before it is committed:
   - Every new component is one you can explain (`./gradlew :module:dependencyInsight --dependency <name>`).
   - No checksum of an existing version changed. If one did, stop and report: the artifact was
     republished or tampered with.
   - No `also-trust` element appeared (two different files under one name).
   - `<configuration>` is unchanged: `verify-metadata` is `true`, and the only trusted artifacts are
     `-sources.jar` and `-javadoc.jar` (the IDE downloads them; they are never on a build classpath).
   - Delete the components of versions that are no longer used. Gradle only adds entries.
5. Prove it on a second empty Gradle user home, without the write flag:
   ```bash
   GH2="$(mktemp -d)"
   bash scripts/ci.sh -g "$GH2" --rerun-tasks
   ./gradlew -g "$GH" --stop; ./gradlew -g "$GH2" --stop; rm -rf "$GH" "$GH2"   # about 1.5 GB each
   ```
   Step 3 verifies nothing (Gradle does not check while it writes), so this run is the proof.

Never delete the file, never edit a checksum by hand to make an error go away, and never add a
`<trust>` entry for a group.

**Repositories.** The Google groups (`androidx`, `com.android`, `com.google.android`,
`com.google.testing.platform`) are `exclusiveContent` of `google()` in both settings files: no other
repository can ever serve them, so a look-alike published to Maven Central under one of those groups is
never resolved. Since `ci.*` refuses `--write-verification-metadata` (section 2), steps 3 and 5 below run
the three CI commands through `./gradlew` directly: `:build-logic:convention:check`, then
`check catdadSecurityReport`, then `assembleRelease bundleRelease`, each with the same extra arguments.

**Other operating systems.** AGP downloads `aapt2` for the OS it runs on. The file holds the Windows,
Linux and macOS checksums of `com.android.tools.build:aapt2`; the Linux and macOS ones were resolved on
Windows and have not been used in a real build yet. After an AGP update, refresh all three: run step 3
once on each OS, or resolve `com.android.tools.build:aapt2:<version>:linux@jar` and `:osx@jar` in a
throwaway build with `--write-verification-metadata sha256` and copy the two `<artifact>` entries over.

### Adding PGP

Gradle fetches public keys from key servers (`keys.openpgp.org`, `keyserver.ubuntu.com`). Those are not
Gradle repositories, so the owner has to approve that network access first. Then:

```bash
./gradlew -g "$GH" --write-verification-metadata pgp,sha256 --export-keys --rerun-tasks <each CI command>
```

(Run the three CI commands with `./gradlew` as in step 3; `ci.*` refuses the write flag.)
Review every `<trusted-key>` (the key must belong to the publisher of that group), commit
`gradle/verification-keyring.keys`, and keep the sha256 entries for artifacts that are not signed
(00 §9.5: "PGP where available").

### Updating Gradle or AGP

- Gradle: `./gradlew wrapper --gradle-version <v> --gradle-distribution-sha256-sum <sum>`, with the sum
  from <https://gradle.org/release-checksums/>. Then compare `sha256sum gradle/wrapper/gradle-wrapper.jar`
  with the "Wrapper JAR" checksum on the same page (9.9.3: `621008af...3cdaf8`, checked on 2026-12-07).
- AGP: also check the lint ids (the `UnknownIssueId` failure tells you) and refresh the aapt2 entries.

## 8. Tests of the build logic

`./gradlew :build-logic:convention:check` runs:

- **Unit tests** of the pure-Kotlin checkers (manifest, backup rules, FileProvider paths, dependencies,
  R8 rules, allowlist, lint policy) and of the templates.
- **Functional tests** (Gradle TestKit): real Android builds with planted violations. Each must fail
  with its message: `INTERNET`, an exported receiver, an OkHttp dependency (a local stub; nothing is
  downloaded), backup rules without the `parental.pb` exclusion, a surviving `EmojiCompatInitializer`,
  wider FileProvider paths, a release without R8, a debuggable release, `-dontoptimize`, an unused
  allowlist entry, attempts to allowlist forbidden items or to weaken lint, and attempts to skip the
  check task. The clean fixture with the three known-safe AndroidX entries must pass.
  The WP-C01 review plants (`SecurityReviewFixFunctionalTest`, `PackageCheckFunctionalTest`, and the
  new cases of `SecurityConfigurationFunctionalTest`): namespaced and `prv`-namespace manifest entries,
  aapt2 parameters (DSL and variant API), a later manifest transform caught in the built APK and AAB,
  a module without `catdad.security`, a missing root guard, `files()` jars of another module, okhttp
  classes under innocent coordinates and in an allowlisted local jar, shared UID, test-only,
  instrumentation, never-allowlist permissions, an allowlisted VpnService, allowlist bypasses past the
  DSL, `-x lintVital*` and a disabled `lintVitalRelease`, inline suppressions, and `-dontoptimize` in
  a dependency's consumer rules. Fix pass 3 adds (`PackageContentsTest`, `F*` functional cases): DEX
  under `assets/`, by content under another name, in a jar under `res/raw/`, at `base/root/` of an AAB,
  after a gap and in an asset pack; an unlisted, non-ELF, unaligned or misplaced `.so`; the universal
  APK and the `.apks` sets; `setFinalizedBy(emptyList())` on `packageRelease` and `setDependsOn` on
  `assembleRelease`; AI-pack and internal-id plugins. Fix pass 4 adds: a DEX among the module's Java resources and in a
  dependency jar (TestKit uses `classes42.dex`: debug builds are multidex, and AGP stops on a duplicate
  `classes2.dex`; the `classes2.dex` release case was run by hand on `:sample`), `.so` files among the
  Java resources and in a dependency jar, a DEX added after D8 / R8 (unit test) and a decoy
  `derivedOutputs`. Fix pass 2 adds (`ReviewFix2Test` and new cases of the functional
  tests): `doFirst` / `doLast` / `actions.clear()` and internal-API action changes on a check, a check
  emptied after every guard (caught by the ledger), `package*` / `sign*Bundle` alone and with `-x` of
  their package check, crafted compiled manifests (duplicate and unsorted attributes, android attributes
  without ids, a late string pool), a later transform that points `dataExtractionRules` at unaudited
  rules, renamed classes, `.dex` in a nested APK, `afterEvaluate` plugins, `buildSrc`, other included
  builds and an asset-pack module. TestKit builds the APK and AAB of the debug variant: release packaging
  needs lint's jars, which the offline stub repository does not have. CI covers the release APK and AAB
  of `:sample`. The WP-C03 fix pass adds test code on app classpaths (`dependency.test-code`): a
  `:core:testing` stand-in that brings stubs of androidx.test:core (with its real manifest entries) and
  JUnit, through `implementation` and `debugImplementation`, and JUnit alone.
- **`validatePlugins`** in strict mode.

A change to a checker needs a test that fails without it.

WP-C01-fix2 adds `R8RulesTest` (the policy and the parser: every rule shape of the release graph passes; the
plants, glued directives and quotes fail) and `R8RulesFunctionalTest`: in a fixture library's `consumer-rules.pro`
and, in a second set, through an `-include` of a file outside the module, the Window `-assumenosideeffects`, an
`-assumevalues` on a gate class, `-keep class ** {*;}`, `-include` and `-dontobfuscate` each fail the app's (and the
library's) check; an assume rule on a non-AndroidX class in an external AAR fails, an allowlisted AndroidX one
passes; rules generated from the module's own classes fail the post-R8 check; a deleted printed configuration
fails; `-x catdadR8Check<Variant>` is refused.

The WP-C08 review adds the guard check: `GuardAuditorTest` (class files built by hand: no class of its own, only
`R` classes, an unreadable class; a guard test that is missing, half there, or whose calls are in a comment or a
string) and `GuardCheckFunctionalTest`, real builds of fixture apps, whose code is Java (the fixtures build without
Kotlin): an app with one class and the template's guard test passes in both variants; constant `DiagLog` arguments
pass and are reported; a computed one fails; an app without a class fails; an app without `AppGuardsTest.kt`, and
one with the exit rule commented out, fail; nothing is packaged from classes that failed; `-x` and `enabled = false`
are refused. `TemplatesTest` checks that the template's guard test passes the rule and that `:sample` keeps its
parent sections in `parent`. Every fixture app now has a class and the guard test (`Fixture.app`).

Fix pass 2 adds: `GuardAuditorTest` on the entry-activity rule (another module's classes, an alias, two entries,
none) and on reading one class at a time; `GuardCheckFunctionalTest` with an app whose classes do not hold its
entry activity, an app that ships a library module with a computed `DiagLog` text (the app fails), an external
jar whose class is counted, three build scripts that try to point the check at a folder of clean classes
(`afterEvaluate`, `configureEach`, `taskGraph.whenReady`: each is refused or ignored, none passes), and the
package tasks themselves: `:app:packageDebug` with a failing check packages nothing, the check is in the plan
before `packageDebug` and `packageReleaseBundle`, and `-x` is refused for both. The fixture apps' one class is
now the entry activity the template manifest names (`MainActivity`).

Fix pass 3 adds, in `GuardAuditorTest`, a class jar that is missing (`guards.missing-classes`; what is there is
still read) and the third required call of the guard test. In `:core:testing`: `ParentExitGuardTest` with the
classes behind Compose's interfaces, links made from HTML (two probes are Java: the APIs are internal to Kotlin
callers), a class judged by what it extends or implements, and a class that cannot be loaded;
`ParentUiClassGuardTest` with the Material components that bring a window or a text field along, a helper outside
the checked package, and the kit rule (a raw `DropdownMenu` in kid UI fails, the kit's dialog and text field
pass); `MaterialWindowOwnersTest` (above, 3.8).

The WP-C07 review adds the `<queries>` audit: `QueriesAuditTest` (the known-safe entry and nothing near it; every
`<package>`, `<provider>` authority and other `<intent>`; entries that cannot be read exactly; text and compiled
manifests give the same entries; the allowlist form) and `QueriesFunctionalTest`: the text-to-speech query passes in
the library that declares it and in the app that merges it; a planted `<package>`, a `<provider>`, a foreign
`<intent>`, a query merged from a library module (in the app and in the library's own check) and from a third-party
AAR each fail; allowlisted entries pass and are reported; an unreadable entry fails whatever the allowlist says; an
unused entry and an entry in another form fail; a query added after the merged-manifest check is caught in the APK
and the AAB.

The WP-C07 re-review adds two audits. `RawAndTypedValueTest` builds compiled files by hand (`CompiledXml`: aapt2 does
not write them): a raw `MAIN` under a typed `TTS_SERVICE` is not the known-safe query; an attribute with two readings
fails on every `<queries>` entry, on a permission, on `exported`, on `allowBackup`, on the package name and on the
`split` name, and in the shipped backup rules; what aapt2 writes passes, which `PackageCheckFunctionalTest` shows with
the real aapt2 (`pkg-values`: text with escapes, an empty string, numbers and a boolean in the manifest of an APK and
an AAB). `TargetSdkAuditTest` has the target level in text and compiled manifests (other levels, none, two
`<uses-sdk>`, a string, another type, another resource id; a library and a split without one; a catalog level below
30), and `TargetSdkFunctionalTest` as real builds: the catalog level passes in the app, the APK, the AAB, the
universal APK and the APK set (the app's APK and a real configuration split, which has no level); `targetSdk` in a
module's build file fails the merged-manifest check; a level lowered by a later manifest transform fails in the APK
and the AAB; a library has no level and passes, also when its source manifest names one (AGP does not write it into
the merged manifest); a build script cannot change the level that a check compares with (a write before the plugin
configures the task is replaced, a later one is refused).

## 9. Known limits

- Checksum-only dependency verification (no PGP yet).
- The checks read manifests, resources, rule files and the dependency graph. They do not analyse code, with one
  exception: `catdadGuardCheck<Variant>` reads the classes that ship with the app for the diagnostics calls. The
  parent-UI window rule and exit rule and the kit rule are unit tests (the template's `AppGuardsTest`); the build
  only checks that the test is there and makes the three calls (a text scan), not what it is pointed at.
- The unit-test rules read the class folder that holds the app's `MainActivity` (the Kotlin output). Classes an app
  compiles from Java sources are not in it; the build's own diagnostics check reads them, the parent and kit rules
  do not. The apps are Kotlin only.
- The exit rule follows a parent package's code through the module's own classes, not into another module (each
  module runs it on its own parent UI) and not into an object or lambda that code outside the package made and
  handed in. It reads names, so reflection is refused as a whole rather than understood.
- Build files are code. The plugin refuses the usual ways to skip a check (`-x`, `enabled`, `onlyIf`,
  action changes on its own tasks, with the ledger behind them; `-x` and `enabled` on release lint
  tasks), but it cannot see every kind of tampering, such as an `onlyIf` on AGP's lint tasks or a build
  file that patches the plugin's classes. Build files are reviewed, and CI builds from a clean checkout.
- Only the variants an app ships are audited. `androidTest` APKs and `com.android.test` modules are not
  (section 4 says why).
- `<cross-platform-transfer>` (Android 16 QPR2, API 36.1, minSdk is 36): whether a missing section makes
  that mode copy all app data, as for the other two sections, is **UNCONFIRMED** in the official docs.
  The check requires the section anyway (fail-safe), with the `parental.pb` exclusion, and the template
  has one (it names no real iOS app).
- The content scan matches class-path families and declared class names, not code: obfuscated copies
  of a denied library (classes renamed to `a/b/c`) are not found. Inline suppressions are found by a text scan of the module's own files; a
  suppression in generated code is not.
- `<queries>` entries are judged by what they declare (section 4), not by what the code does with what it sees:
  an allowlisted query is trusted to be used as its spec says. The manifests of `androidTest` and unit-test builds,
  which never ship, are not audited: androidx.test merges three `<package>` queries into them.
- How the platform reads a compiled attribute (`TypedArray`, `XmlBlock.Parser.getAttributeValue`,
  `TypedValue.coerceToString`, `ParsingPackageUtils.parseUsesSdk`, `ApkLiteParseUtils`, `ParsedIntentInfoUtils`,
  `FullBackup.BackupScheme`) was read with `javap` from the Android 17 framework classes that Robolectric ships.
  The native half of the raw-string read and a device maker's framework are **UNCONFIRMED**. That aapt2 gives a
  string its string as both readings and no other type a raw string was measured with the aapt2 of AGP 9.5.3
  (this build's APKs and converted AABs; text with escapes, empty strings and numbers, in a manifest and in an XML
  resource without namespaces such as the backup rules), not read in aapt2's source.
  `PackageCheckFunctionalTest` (`pkg-values`) repeats the manifest part on every run, with the aapt2 of the
  installed build-tools. For `manifest.target-sdk`: that package visibility is filtered from
  target level 30 on is from the Android documentation; in those classes it is the compatibility change
  `PackageManager.FILTER_APPLICATION_QUERY`, whose level is not in the class file (**UNCONFIRMED** there).
- R8 rules (WP-C01-fix2): a pattern that names protected code only through wildcards and a class name, such as
  `**PinGate`, is not treated as naming it (it matches that name in every package). The audit splits a word where
  `-` + letter or `@` is glued to it, as R8 stops a name there; whether R8 tokenizes every such case the same way is
  **UNCONFIRMED** against R8's parser, so the audit is the stricter of the two (a Kotlin member name with `-` in a
  rule would be refused). An activity or other manifest component in a protected package would get an
  AAPT-generated keep rule, which the post-R8 check refuses until it is reviewed and listed in `R8Policy`.
- Hilt, KSP, Room 3 and the baseline profile plugin are pinned and loaded, but no module applies them
  yet (kotlinx.serialization is used by `:core:features` since WP-C03). Their first use adds artifacts
  (annotation processors, runtime libraries) to the verification file.
- Android Studio sync with strict verification has not been tried. If it needs more artifacts, add them
  with step 3 above; do not relax verification.

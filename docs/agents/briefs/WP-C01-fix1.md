# WP-C01 fix pass 1: findings from the security review

**Model:** Opus 5.5 · max. Follow `_GENERIC-WP-BRIEF.md` (read order, rules, Git, JAVA_HOME, network, report).
Context: `docs/agents/briefs/WP-C01.md` (original brief), `docs/build/README.md`, and the code in `build-logic/`.
The independent review found the bypasses below. Each was **proven** by a planted test: the release APK shipped the
violation and the check passed. Fix them all. Add a TestKit plant for each one, and show that the plant fails the
build after your fix (and would have passed before it).

## BLOCKER
**B1. The manifest parser ignores namespaces.** `security/ManifestModel.kt:99-125` matches by `tagName` (the
qualified name); `SecureXml.kt:52-53` reads only attributes in the android namespace.
- (a) `<x:uses-permission xmlns:x="urn:…" android:name="android.permission.INTERNET" tools:ignore="ManifestTypo"/>`:
  the check passed and aapt2 shows INTERNET in the APK. The same works for `<x:receiver>`, `<x:activity>` and so on.
- (b) Private namespace `xmlns:p="http://schemas.android.com/apk/prv/res/android"`, with `p:debuggable="true"` and
  `p:exported="true"`: aapt2 compiles these to the real attribute IDs.
- Fix: match on localName + namespaceURI. Fail on any manifest element with a namespace, and on any attribute whose
  namespace is not none, android or tools. At minimum treat `prv/res/android` as android, but rejecting it outright is preferred.

## HIGH
**H1. aapt2 `androidResources.additionalParameters += "--debug-mode"`** makes the release APK debuggable after the
audit. Fix: refuse `additionalParameters` in `finalizeDsl`, or at least `--debug-mode`, `--rename-manifest-package`,
`-R`, `--non-final-ids`, `--allow-reserved-package-id`, `--debuggable` (allowlist the empty set by default).
**Also add a post-packaging audit of the final APK/AAB.** Use aapt2 from the SDK build-tools that AGP uses (find it
through AGP's SDK components / `androidComponents.sdkComponents`; no new downloads). It dumps the **binary** manifest
(`aapt2 dump xmltree --file AndroidManifest.xml` or `dump badging`/`permissions`) and applies the same policy:
forbidden permissions, debuggable, exported components, cleartext, backup attributes. Wire it so that `assemble*` and
`bundle*` for release (and debug too, if cheap) depend on it, and it can't be skipped with `-x`/`enabled`/`onlyIf`
(reuse the existing guard). This is the 00 §9.6(6) "release APK check". The policy code should be shared between the
merged-manifest and binary-manifest checks.

**H2. A later `toTransform(MERGED_MANIFEST)` registered by a module or plugin runs after the audit.** The
post-packaging audit (H1) must catch it; add a TestKit plant.

**H3. Modules without `catdad.security` are invisible, and so are `files()` jars in other modules.**
- Add a settings- or root-level guard: every project that applies an Android plugin (application, library, test,
  dynamic-feature) or a JVM/Kotlin-JVM plugin must also apply `catdad.security` (or a `catdad.*` convention plugin
  that applies it). Otherwise the build fails with an actionable message.
  - Exempt only the root project and `build-logic`.
  - `com.android.test`: audit it, or explicitly state in the report why it's exempt. It never ships.
  - `com.android.dynamic-feature`: must be audited; it ships in the AAB.
- Audit the **resolved artifact files** of the runtime classpath (`incoming.artifacts`), not just the declared file
  dependencies. Combine this with M2 below.
- Plant for TestKit: a plain `java-library` module with `implementation(files("libs/<stub okhttp jar>"))`, consumed by
  the app. Build the stub jar locally in the test; never download it.

## MEDIUM
- **M1.** Fail on `android:sharedUserId` (and `sharedUserMaxSdkVersion`). Fail on `android:testOnly="true"` and on
  `<instrumentation>` in release variants.
- **M2.** Content scan: look inside runtime jars/AARs (`classes.jar` inside AARs) for class-path segments of the
  denied families. Cover at least okhttp3, retrofit2, `io/ktor/client`, `com/google/firebase`, `com/google/android/gms`,
  `io/sentry`, `com/facebook`, `com/appsflyer`, `com/adjust`, `com/amplitude`, `com/mixpanel`, `com/segment`,
  `com/datadog`, `io/branch`, `com/onesignal`, `com/bugsnag`, `com/crashlytics`, `org/apache/http/impl/client`, and
  the existing deny-list families.
  - Use a streaming ZipInputStream with entry-count and size caps, and handle zip-slip paths as data (never extract).
  - The content scan must also apply to `file:` allowlist entries; an allowlist entry can't exempt a denied family.
- **M3. Tighten the allowlists.**
  - A never-allowlist tier for permissions: `CHANGE_NETWORK_STATE`, `CHANGE_WIFI_STATE`, `CHANGE_WIFI_MULTICAST_STATE`,
    `NEARBY_WIFI_DEVICES`, `BLUETOOTH*`, `UWB_RANGING`, `com.google.android.c2dm.permission.RECEIVE`,
    `com.android.vending.BILLING`, `ACCESS_ADSERVICES_*`, `com.google.android.gms.permission.AD_ID`, `GET_ACCOUNTS`,
    `PACKAGE_USAGE_STATS`, `READ_CONTACTS`, `READ_CALL_LOG`, `READ_SMS`, `RECORD_AUDIO`, `CAMERA`,
    `ACCESS_*_LOCATION`, `SYSTEM_ALERT_WINDOW`, `REQUEST_INSTALL_PACKAGES`, `QUERY_ALL_PACKAGES`,
    `MANAGE_EXTERNAL_STORAGE`, `BIND_ACCESSIBILITY_SERVICE`. Merge this with whatever §9.1 already forbids; don't
    duplicate it.
    - Exception: spec 04 (Launcher) needs `LOCK_APPS` and VIBRATE only, so those must stay allowable.
  - `exportedComponents` can never allowlist a component that is a VpnService, NotificationListenerService,
    AccessibilityService, InputMethodService, DeviceAdminReceiver, or one with a `BIND_*` permission. The exception
    is the Launcher HOME activity, which spec 04 allows as an exported override; keep that possible.
  - Validate the allowlist reasons again at task execution time (no blank reasons), and make the public
    `MapProperty` unable to bypass the validation.
- **M4.** `<cross-platform-transfer>`: read the official Android docs (developer.android.com backup/data extraction
  rules pages only) and determine the default when the section is absent.
  - If the default is "transfer everything", the template must declare a `<cross-platform-transfer>` section that
    excludes `parental.pb`, the auditor must require it, and the reasoning goes in docs/build/README.md.
  - If you can't confirm, make the template and auditor require an explicit section anyway, if aapt2/the platform
    accepts it at minSdk 36 (fail-safe), and mark it UNCONFIRMED.

## LOW
- **L1.** Extend the skip guard so that `-x` on `lintVitalAnalyze*`/`lintVital*`/`lint*` for release variants fails the
  build. Report inline `tools:ignore`/`@SuppressLint` on the security lint IDs found in the module's own sources and
  manifests: a scan is cheap, and it should fail on security-lint IDs only.
- **L2.** Make the repository content filters exclusive (`exclusiveContent`) for the Google groups
  (`com.android.*`, `androidx.*`, `com.google.android.*`, `com.google.testing.platform`, …) so mavenCentral can never
  serve them.
- **L3.** Audit dependency consumer R8 rules, and rule files under `build/`, for `-dontoptimize`/`-dontshrink`/
  `-dontobfuscate`, or document why AGP 9 ignores global options in consumer rules (cite the official source).
- **L4.** In `scripts/ci.*`, fail if `gradle/verification-metadata.xml` changed during the run (hash it before and after).
- **Nit.** CI also runs `bundleRelease`, and the post-packaging audit covers the AAB.

## Constraints
- Don't weaken anything that already works. All existing tests must still pass.
- Keep the configuration cache working.
- New dependencies: none expected. If you need one, it must be Apache/MIT/BSD-licensed, added to the catalog, and
  have reviewed verification metadata. Write the verification metadata from an empty Gradle user home, as the author
  did, if it changes.
- Update `docs/build/README.md` (new checks, the APK audit, the module guard, the never-allowlist tier).
- Run `scripts/ci.ps1` and `bash scripts/ci.sh` at the end. Both must pass.
- Report ≤ 60 lines: per finding, give the fix, the test name, and the observed failure message.

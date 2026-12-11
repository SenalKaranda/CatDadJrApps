# WP-C03 brief: `:core:features` (parent feature toggles) + `:core:testing` flag-matrix helpers

**Model:** Opus 5.5 · max. **Spec:** `docs/specs/00-shared-platform.md` §13 WP-C03 row (acceptance criteria), §5 (all),
§6.7 item 2, §3 (module rules), §4, §10.1. Follow `_GENERIC-WP-BRIEF.md` (read order, rules, report). WP-C01 is done:
read `docs/build/README.md` closely, because every new module must apply `catdad.security` via the `catdad.*`
convention plugins and the root guard enforces it.

**Security-relevant:** yes. These flags *are* the parental controls, so an independent security review follows.

## Environment facts
- No device and no system images; emulators can't run. Use **Robolectric** for Compose UI tests (JVM). Instrumented
  tests may be written, but must compile only.
- Robolectric normally downloads `android-all` jars at test time, outside Gradle verification. Configure **offline
  mode** instead: resolve `org.robolectric:android-all-instrumented` (the version matching your Robolectric and SDK
  36/37) as a Gradle dependency so it's covered by `verification-metadata.xml`, and point
  `robolectric.offline=true` / `robolectric.dependency.dir` at it. Put this in the convention plugin (e.g. a
  `catdad.android.library` test setup or a `catdad.robolectric` plugin) so every later module reuses it.
  - If that can't be made to work, stop and report it as a blocker. Don't let Robolectric fetch from the network.
- Verification metadata: update it as WP-C01's README describes (from an empty Gradle user home, reviewed, strict).

## Scope
1. **`:core:features`** (Android library + Compose). Implement §5.1 as specified, with these decisions:
   - **Registry.** An app's `FeatureRegistry` opts in to the common flags (optionally overriding their per-preset
     defaults, §5.4) and adds its own `FeatureKey`s. At build time it validates:
     - unique ids, matching `^[a-z][a-z0-9_]*(\.[a-z][a-z0-9_]*)+$`
     - defaults present for LITTLE, GROWING and BIG_KID (never CUSTOM)
     - every `requires` key is registered, with no cycles
     - group ordering is deterministic

     Validation failures are programming errors: throw with a clear message, and unit-test them.
   - **`CommonFeatures`.** The 10 common flags from the §5.4 table, with exactly those defaults. Titles and
     descriptions go in string resources (plain, parent-facing English).
   - **Effective value.** stored value AND every requirement's effective value (the cascade). Turning a feature off
     turns off its dependents, which the snapshot shows. Turning on a feature whose requirement is off also turns
     the requirement on; the panel must say so in the dependency note. Document this in KDoc.
   - **Fail-safe defaults.** No stored file, an unreadable file or an unknown preset → LITTLE preset values (the most
     restrictive). Stored ids no longer registered are **kept** (never deleted, §5.2 rule 4) but ignored. Newly
     registered keys with no stored value take the current preset's default; when the preset is CUSTOM, use the
     last non-custom preset (persist it).
   - **Persistence.** DataStore 1.3 file `features.pb` in the standard DataStore location, with a
     kotlinx.serialization serializer (protobuf or JSON; your choice, justified). It is included in backup, which is
     fine (§5.1). Harden it:
     - read with a size cap (e.g. 64 KiB)
     - cap the entry count
     - corruption handler → fail-safe defaults
     - never throw into the UI

     The format carries a version field.
   - **`set()` switches the preset to CUSTOM; `applyPreset()` overwrites all registered flags.** Re-applying the
     same named preset after a CUSTOM edit is allowed.
   - **Live-update rule (§5.2 rule 6).** Parent edits are persisted immediately, so process death loses nothing.
     The kid-facing snapshot is a separate *applied* `StateFlow` that only advances when `applyPendingChanges()` is
     called; the parent-area scaffold (WP-C08) calls it on leaving. Cold start loads stored values directly. Expose
     both, and show the semantics in tests.
   - **Compose API.**
     - `LocalFeatures` (no default, to prevent silent use outside the root), a `ProvideFeatures(...)` root helper,
       `FeatureGate(key) { }` (composes nothing when off) and `rememberFeatureEnabled(key)`.
     - `Modifier.featureTag(key)` sets testTag `"feature:<id>"`, so tests and the flag matrix can find a feature's UI.
     - Non-UI entry points (intents, shortcuts, gestures, key shortcuts): a non-composable `isEnabled(key)` on the
       applied snapshot, plus a `FeatureGuard` helper for handlers ("if off: no-op and return false").
   - **Parent-panel Features section (§6.7 item 2).** A composable that lists every registered key grouped by
     `FeatureGroup`, with title, one-line description, a switch, an optional illustration slot, and inline dependency
     notes ("Needs X", "Also turns off Y"). It also shows the current preset label ("Little (4–5)" …, "Custom").
     - Use plain Material 3 now. `:core:designsystem` (WP-C05) will theme it later, so don't build theme code here.
     - Accessibility: each switch row is one merged semantics node with a role and state description.
   - **DI.** Keep DI out for now: a plain constructor/factory (`FeatureFlagsStore(context/dataStore, registry,
     scope)`). Hilt wiring comes later. Inject dispatchers; don't hard-code `Dispatchers.IO`.
2. **`:core:testing`** (Android library, test-support only; consumed by `testImplementation`/`androidTestImplementation`):
   - `FakeFeatureFlags` (in-memory, same semantics including the cascade)
   - **Flag-matrix helpers (§5.2 rule 7).** For a given screen composable, registry and key, assert that with the
     key off (cascade applied) **no semantics node tagged `feature:<id>` exists in any root**: unmerged tree,
     including dialogs and popups. With it on, assert at least one exists (a **positive control**, so a feature
     that forgot `featureTag` fails loudly).
     - A `flagMatrix(registry) { key -> screens/gestures }` runner iterates every registered key, so an app's
       matrix test is one call and a newly added key without coverage fails the test.
     - Gesture/shortcut no-op helper: perform the action with the flag off and assert a supplied state probe is
       unchanged.
3. **Prove it in `:sample`.** Register `CommonFeatures` plus one sample flag (e.g. `sample.stickers` in a "Fun"
   group) that requires `common.sounds` (to exercise the cascade). Add a gated button and a gated gesture, plus the
   matrix test using the helper. Keep `:sample` passing every `catdad.security` check.

## Acceptance (from the WP row, made concrete)
- Flag-matrix helper proven on the sample flag: the off case passes, the positive control passes, and a deliberately
  untagged variant fails (shown in a test that expects the failure).
- Tests:
  - cascade (off cascades; on pulls in requirements)
  - preset→CUSTOM on `set()`
  - preset re-apply
  - fail-safe defaults (missing, corrupt, oversized and unknown-preset files)
  - unknown stored ids preserved
  - new keys get preset defaults
  - registry validation errors
- Live update: an applied snapshot that doesn't change until `applyPendingChanges()`, then does, in a Compose test
  (the gated button appears or disappears without a restart).
- `scripts/ci.ps1` passes, verification metadata is strict and updated, and the configuration cache works.

## Report (≤ 50 lines), per `_GENERIC-WP-BRIEF.md`
Also include: the public API summary (signatures), the persistence format decision, the Robolectric offline setup
and its verification status, and anything WP-C05/C08 must know.

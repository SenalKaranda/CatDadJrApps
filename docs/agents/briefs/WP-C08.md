# WP-C08 brief: parent-area scaffold, first run, end-to-end sample

**Spec:** `docs/specs/00-shared-platform.md`: the §13 WP-C08 row (acceptance), §6.2 (first run, steps 4–5), §6.5 (sessions),
§6.7 (the parent area, sections 1–9), §5 (feature flags and presets; §5.2 removal rules), §7.3 (UI size), §7.7 (About),
§9.3 and §9.4, and §2.1 (Android 16/17 behaviours: edge-to-edge, predictive back, large screens).

Follow `_GENERIC-WP-BRIEF.md` and `SUBAGENT-BRIEFING.md`.

**Model:** Fable 5.2 · high. If the work blocks on a security question, stop and report it rather than guessing. An
independent security review follows (Opus 5.5, or Fable 5.2 max while Opus is rate-limited), because this WP wires every gate.

## Read the module contracts first (binding)
`docs/build/README.md` §3.2 (features: `awaitLoaded`, `applyPendingChanges` on **every** parent-area exit), §3.3
(storage), §3.4 (design system, including KidTextField's caller rules and "Beyond the text field"), §3.5 (parental:
**REQUIRED** items, the `Secure*` wrappers, the FLAG_SECURE test patterns, the readPinKeysAloud first-run toggle), and
the diagnostics (§3.6) and speech (§3.7) sections written by WP-C06/C07. WP-C07 is done; wire speech per §3.7:
- create one `KidSpeech` per process on the main thread, with the app's `KidSounds` as its gate;
- put `ProvideSpeech` inside `ProvideFeatures` and `CatDadJrTheme(sounds = ...)`;
- the parent area calls `checkAvailability()` when it opens;
- Look & sound (section 3) shows the parent hint whenever `availability.needsParentHint`. The hint covers
  `NoOfflineVoice`, `NonSystemDefault` (string `speech_hint_non_system_default`) and the others §3.7 lists.

## Scope
1. **A parent-area scaffold in `:core:parental`** (or a new `:core:parentarea` if that is cleaner; justify the choice).
   - A standard adult Material 3 settings screen in `CatDadJrParentTheme`, entered only through
     `ParentGateHost`/`openParentArea()`, with all windows secure.
   - It has the 9 sections of §6.7:
     1. Child profile (presets).
     2. Features: every registered `FeatureKey` grouped by `FeatureGroup`, with title, one-line description,
        dependency notes and a preview slot.
     3. Look & sound: theme and "let my child change the theme", UI size, sounds master, haptics, calm motion,
        left-handed.
     4. Creations: a slot the app fills; delete-all is gated by `requirePin`.
     5. App-specific slot.
     6. Security: change PIN, new recovery code, lockout status, "Ask for PIN each time I share", "Read PIN keys aloud".
     7. Help: the screen-pinning guide, privacy statement, the keyboard caveat from README §3.4, and the
        Clear-storage caveat.
     8. About: `StudioAboutScreen` with `onContactClick` gated by `requirePin`, plus licences.
     9. Diagnostics: the WP-C06 viewer, with quarantine.
   - Apps plug in sections 4 and 5 and the feature previews through a small API.
   - **Every** exit (Done, back, up, predictive back, onStop, timeout, screen off) ends the session, and the session
     end calls `applyPendingChanges()`. Test each exit.
2. **First run** (§6.2 steps 1–5).
   - It runs **before any kid UI** whenever no PIN is set: on first launch, after a restore or transfer, and after a
     corrupt-to-unset event. This is **required** by README §3.5. Test that no kid composable is composed while unset.
   - Step 0 offers the "Read PIN keys aloud" toggle.
   - Steps 1–3 are `FirstRunPinSetup`.
   - Step 4 is the age band → preset.
   - Step 5 is an app-specific slot.
   - It survives process death and rotation (decide what resumes and what restarts; never persist a PIN or code in
     saved state).
   - Kid UI starts only after completion and `awaitLoaded()`.
3. **An app shell helper** that every app's `MainActivity` and `Application` use:
   - edge-to-edge;
   - root `importantForAutofill = NO_EXCLUDE_DESCENDANTS` (README §3.4);
   - consume the hardware CALL, SEARCH and ASSIST keys app-wide (README §3.4);
   - the composition root that creates `ParentalControls`, the features store, `KidSounds`, the storage singletons and
     diagnostics, in the order the READMEs require;
   - `shareCache.clearOnColdStart()` and the lifecycle observers.
   - Put it in a small `:core:app` (or equivalent) so the four apps share it.
4. **The app template ships the guards.** Every app (and `templates/app`) has a test source set that runs
   `DiagnosticsCallGuard.assertConstantArguments(...)` over **all** of the app's packages (pass `packagePath` for each
   root), so no app can call `DiagnosticsEvent.define`/`DiagLog` with a computed string (README §3.6). If a convention
   plugin can run it automatically instead, prefer that, and fail closed when it finds no classes.
5. **`:sample` end to end.**
   - Wire `:sample` (and `templates/app` where it is the template) to the shell.
   - It needs a kid home with the `ParentButton`, a couple of sample flags with visible effects, a fake "Creations"
     section and a share button gated through `shareGate`.

## Acceptance (from §13, all tested on Robolectric; instrumented tests compile)
- First run → PIN → recovery → preset works end to end on phone and tablet sizes, in both orientations, and after
  process death mid-flow.
- No kid UI while unset.
- Every parent-area exit applies pending flag changes; a flag toggled in the parent area takes effect in kid UI after
  exit.
- FLAG_SECURE on every parent window, using the README §3.5 window walk and the `WindowWatch` hook.
- About contact and every other external exit are PIN-gated.
- The flag-matrix test for the sample flags.
- Both CI scripts print "ci: all checks passed".
- `catdad.security` passes for every app variant: manifest (including the new `<queries>` default-deny and
  `manifest.target-sdk`), backup, dependency, package and R8. Allowlist nothing without a written reason, and report
  every allowlist entry you add.
- Plant regressions for: kid UI shown while unset; `applyPendingChanges` missing on one exit; the About contact
  ungated. Each must be caught, then reverted.

## Out of scope
App-specific sections (in each app's WPs), Launcher-specific HOME handling (Launcher WPs), and real device runs.

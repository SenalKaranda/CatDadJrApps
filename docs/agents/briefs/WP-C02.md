# WP-C02 brief: `:core:parental` (parent PIN, lockout, recovery, sessions, gates)

**Spec:** `docs/specs/00-shared-platform.md` §13 WP-C02 row (acceptance), all of §6 (6.1–6.6; §6.7 is WP-C08's), §8.8
(backup exclusions), §5.2 and §10. Follow `_GENERIC-WP-BRIEF.md` and `SUBAGENT-BRIEFING.md`. Model: Opus 5.5 · max.
An independent Opus security review follows.

## What exists already (reuse it; don't fork it)
- `:core:features` (WP-C03): the flags and presets, `applyPendingChanges()`, and `awaitLoaded()` (README §3.2).
- `:core:storage` (WP-C04): `ShareGate` and `ImportGate` (suspend `approve(): Boolean`), which **you implement**. README §3.3 says
  an approval covers only the one share or import it was asked for, **never a time window**.
- `:core:designsystem` (WP-C05): `ParentButton(onOpen)` (hold-to-open ring), the kid kit, `CatDadJrParentTheme`,
  `KidDialog`, `StudioAboutScreen` (its `onContactClick` is an external exit that you must gate), and `LicencesScreen`. Read
  README §3.4 in full, including "Beyond the text field".
- `:core:testing`: `RobolectricComposeHost`, the flag-matrix helpers, `assertTouchTargetsAtLeast`.
- `templates/app` `data_extraction_rules.xml` already excludes `datastore/parental.pb` from every section, and the
  security plugin's backup auditor enforces it. Keep the file at exactly that path under `noBackupFilesDir`.

## Scope
1. **PIN hashing (§6.3)**
   - `PinHasher`: salt from `SecureRandom` (16 bytes); PBKDF2WithHmacSHA256 with 600,000 iterations and a 32-byte
     output, run on `Dispatchers.Default`; the verifier is the HMAC-SHA256 of that output under a non-exportable Keystore
     HMAC key.
   - The Keystore key uses `PURPOSE_SIGN` and StrongBox when `FEATURE_STRONGBOX_KEYSTORE` is present, falling back to
     TEE if StrongBox creation throws.
   - `schemeVersion` with upgrade-on-login.
   - Compare with `MessageDigest.isEqual`. PINs only ever as a `CharArray`, zeroed in `finally`.
   - No third-party crypto, no logging, no `toString` that exposes secrets.
   - Put the Keystore behind a small `PepperKey` interface. Robolectric has no AndroidKeyStore, so tests use a fake;
     production uses `AndroidKeyStorePepper`.
   - Published PBKDF2-HMAC-SHA256 test vectors (RFC 7914 §11 / the well-known vectors) prove the stretch is correct.
2. **Store**: `parental.pb` (DataStore, under `noBackupFilesDir/datastore/`) with `{schemeVersion, salt, iterations,
   verifier, recoverySalt, recoveryVerifier, failedAttempts, lockout{bootCount, elapsedDeadline, wallDeadline}}`.
   - A corrupt or unreadable file or a missing Keystore key (e.g. after a restore or transfer) → PIN treated as
     **unset** → §6.2 runs again. Creations are untouched.
   - It must never fail open into an "unlocked" state: unset means "go to first-run setup", which itself needs no
     PIN. Document this and test it.
   - One FIFO actor or mutex for every operation, as in `:core:features`.
3. **PIN rules (§6.2)**: 4–8 digits. Trivial PINs (all-same digits, ascending or descending runs, 19xx/20xx) are a
   warning, not a block.
4. **Lockout (§6.4)**
   - Persist increment → verify → reset on success, so killing the process mid-attempt can't reset the counter. Test it
     by "crashing" between the steps.
   - Schedule: 5 free attempts, then 30 s, 1 min, 5 min, 15 min, then 60 min per attempt.
   - Read `Settings.Global.BOOT_COUNT` with no permission. Clock-change and reboot tampering are covered by the rules in
     §6.4.
   - The recovery code shares the counter.
   - Injectable `Clock` (elapsedRealtime, wall time, boot count) for tests.
5. **Recovery (§6.2 step 3, §6.6)**
   - A 12-character Base32 code from `SecureRandom`, shown as XXXX-XXXX-XXXX and stored only as a hash (same scheme).
   - Input is case-insensitive; dashes and spaces are ignored.
   - "Forgot PIN" → code → new PIN → a new recovery code is shown, and the old one becomes invalid.
6. **Sessions (§6.5)**
   - `ParentSession` ends on `onStop` (process lifecycle *and* activity), screen off, 2 minutes of inactivity, or
     "Done".
   - It ends by calling a hook that WP-C08 wires to `applyPendingChanges()`. Expose `onSessionEnded`.
   - Per-action gates re-ask the PIN even inside a session:
     - `ParentGate.requirePin(reason)`, used for external exits, delete-all and change-PIN.
     - `PinShareGate` implements `ShareGate`. It honours a parent setting "Ask for PIN each time I share" (default
       **on**). Store that setting next to the other parental settings, never in the kid-writable features store
       unless README §3.2 says that is the parent's store.
     - `PinImportGate` implements `ImportGate`. It always asks the PIN by default; whether a parent setting may relax
       it is an **owner decision** (logged in PROGRESS). Build it so a single boolean setting could relax it later,
       defaulting to PIN required.
     - An approval is never cached across actions.
7. **UI**
   - `PinPad`: large digits, no system keyboard, no text field. Dots, not digits.
   - Haptic and sound follow the kit rules. Friendly lockout countdown. "Forgot PIN" link.
   - TalkBack must announce digit *count* only, never the digits.
   - First-run screens for steps 1–3 of §6.2 (welcome, set, confirm, recovery code with an "I wrote it down"
     checkbox).
   - Steps 4–5 and the parent-area scaffold are WP-C08's: expose a composable flow with a completion callback.
   - Use `CatDadJrParentTheme`.
8. **FLAG_SECURE (§6.1)**
   - Every PIN or parent window — Dialog, ModalBottomSheet, Popup — sets `SecureFlagPolicy.SecureOn`, and so does the
     activity window while a parent UI is up.
   - Provide `SecureDialog` / `SecureBottomSheet` / `SecurePopup` wrappers, plus a Robolectric test that walks the
     window list and asserts `FLAG_SECURE` on every such window.
   - Also write the instrumented `androidTest` the spec asks for. There is no device or emulator here, so it must
     **compile** in CI (assembleAndroidTest, if the conventions allow it; otherwise report how to run it) and is
     UNCONFIRMED.
   - Ask yourself whether anything in the parent UI could show the system clipboard overlay (e.g. a "copy recovery
     code" button); don't add one. The recovery code is shown and written down, never copied.

## Acceptance (from §13, all tested)
- Hash vectors and the constant-time compare.
- The lockout schedule.
- Clock-change and reboot tampering.
- Process kill mid-attempt.
- Recovery flow.
- UI tests for wrong PIN, lockout and recovery.
- The FLAG_SECURE test (Robolectric now, instrumented compiled).
- The gate implementations: an approval for one share or import is not reused for the next.
- An unset or corrupt store never reads as unlocked.
- Both `bash scripts/ci.sh` and `powershell -NoProfile -File scripts/ci.ps1` print "ci: all checks passed".
- Plant regressions for at least: counter persisted after verify; `==` compare; `FLAG_SECURE` missing on one dialog.
  Report that each is caught, then revert it.

## Out of scope
The parent-area scaffold and first-run steps 4–5 (WP-C08), diagnostics (WP-C06) and speech (WP-C07). Don't wire
`:sample` beyond what the tests need; WP-C08 does the end-to-end sample.

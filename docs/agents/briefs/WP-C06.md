# WP-C06 brief: `:core:diagnostics` (local crash/exit log, viewer, crash-loop detector)

**Spec:** `docs/specs/00-shared-platform.md` §13 WP-C06 row (acceptance), §9.3 (data rules: binding), §9.2, §9.6, §6.7
item 9. Follow `_GENERIC-WP-BRIEF.md` and `SUBAGENT-BRIEFING.md`. Model: Opus 5.5 · max. An independent Opus security
review follows (privacy: nothing personal may ever reach the log).

## Reuse
- `:core:storage`: `AtomicFiles` (temp + fsync + rename, `.bak`; `verify` is required) for the log files, and
  `QuarantineStore` (`list`/`inspect`/`restore`/`delete`/`deleteAll`; README §3.3). The quarantine viewer belongs in
  this WP's parent UI.
- `:core:designsystem`: `CatDadJrParentTheme`. Parent UI windows go through WP-C02's secure wrappers
  (`SecureDialog`/…) if they exist when you start; otherwise use `SecureFlagPolicy.SecureOn` directly and note it.
- `:core:testing`.

## Scope
1. **Capture.**
   - An uncaught-exception handler that chains to the previous handler and records **only the exception class names
     and stack frames** (declaring class, method, file, line) for the whole cause/suppressed chain, depth-capped.
     **Messages are dropped**, along with `toString()`, localized messages and any custom fields.
   - Frames from non-app classes are kept (class names only). Truncate deep chains and long frame lists.
   - `ApplicationExitInfo` via `ActivityManager.getHistoricalProcessExitReasons` at startup: **reason, status,
     importance and timestamp only**. Never `getDescription()`, never `getTraceInputStream()`, never the process name
     if it can contain anything beyond our own package.
   - Dedupe exits already recorded (remember the last timestamp seen).
   - The handler must be crash-safe: no allocation-heavy work, a synchronous small write and no coroutines. If writing
     fails, it still chains.
2. **Storage and rotation.**
   - `filesDir/diagnostics/` (outside every backup include: check `templates/app` data_extraction_rules.xml and add an
     explicit exclude if the rules need one; the security plugin must still pass).
   - Rotation keeps the total ≤ **256 KB** (two or more files; drop the oldest entries). The format is small, versioned
     JSON lines or a compact binary.
   - A corrupt log is quarantined or reset, never fatal.
3. **Crash-loop detector API.** It answers "N crashes within T since the last clean start" (the defaults come from the
   Launcher's safe mode, 04 spec, and SketchPad; read their specs for the thresholds they need and expose
   parameters). It also has a "mark clean start" call (e.g. after 30 s of uptime or the first successful frame).
   Deterministic tests use an injected clock.
4. **Parent viewer (§6.7 item 9).**
   - A composable list of entries: time, exception class or exit reason, frames (collapsible). It also lists
     quarantined items with delete, delete-all and restore (restore uses a fresh generated `<uuid>` name, per
     README §3.3).
   - "Copy diagnostics" puts the plain-text log on the **clipboard** (parent area only; the parent decides where to
     paste). `EXTRA_IS_SENSITIVE` is not needed, because the log holds no personal data by construction. The
     clipboard overlay's Share chip is acceptable here because this is inside the PIN-gated parent area. Document that
     reasoning.
   - "Clear diagnostics".
   - FLAG_SECURE on every window.
5. **Logging policy.**
   - A release-build R8 rule `-assumenosideeffects` for `android.util.Log` v/d/i in a consumer rules file (verify the
     security plugin's R8 audit accepts it).
   - A tiny `DiagLog` facade that is a no-op in release.
   - A test, or a check in the build-logic, that main code in this module never calls `Log.*` with non-constant
     strings.

## Acceptance (from §13, all tested)
- **The planted-content test (§9.3).** Throw an exception whose message holds planted note text ("Emma's secret
  diary"), a package name (`com.example.secretapp`) and a file path. Simulate an exit whose description and trace hold
  the same. Assert that none of them appears anywhere in the stored files, the viewer text or the copied text.
- **The rotation cap holds** under a flood: 10k entries stay ≤ 256 KB, the newest are kept and the file stays
  readable.
- **Nothing is logged in release except via this module.** The R8 rule is present and a release build passes the
  security checks.
- The handler chains to the previous one and survives a write failure.
- The crash-loop detector gives the right counts across simulated process restarts.
- Both CI scripts print "ci: all checks passed".
- Plant regressions for: a message kept, `getDescription()` used, the rotation cap removed. Each must be caught, then
  reverted.

## Out of scope
Wiring into the parent-area scaffold (WP-C08 places the viewer); app-specific safe modes (in the Launcher and SketchPad
WPs).

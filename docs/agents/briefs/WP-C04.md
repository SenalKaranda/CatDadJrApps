# WP-C04 brief: `:core:storage` (atomic files, ZIP containers, untrusted-input hardening, save, share, import)

**Model:** Opus 5.5 · max. **Spec:** `docs/specs/00-shared-platform.md` §13 WP-C04 row (acceptance criteria), all of §8,
§9.2–§9.4, §4 (errors, dispatchers, no native code). Follow `_GENERIC-WP-BRIEF.md`. Reuse what WP-C01/C03 built:
- the `catdad.*` convention plugins, including `catdad.robolectric` (offline) and `catdad.serialization`;
- the JSON hardening approach in `core/features/.../StoredFeatures.kt` (size caps, strict UTF-8);
- the `RobolectricComposeHost` notes in `docs/build/README.md`.

**Security-relevant:** yes. This module is every app's untrusted-input boundary and the share/export exit, so an
independent security review follows.

## Scope
1. **Atomic files (§8.4).**
   - `AtomicFile`-based write helpers that write, `fsync` and rename.
   - The previous good version is kept as `.bak` until the new write is verified (re-read and validate via a callback).
   - Recovery on read: try the primary, fall back to `.bak`, and quarantine both if both are bad.
   - Use an injected IO dispatcher; never block Main.
2. **Versioned document container (§8.2).**
   - `manifest.json` model:
     - fields: `format`, `formatVersion`, `minReaderVersion`, `app`, `created`, `modified`;
     - format id must match `catdad.<app>`;
     - per-app forward-migration hook.
   - Reader outcomes:
     - unknown major (`minReaderVersion` > supported) → **quarantine** (move to `filesDir/quarantine/<uuid>/` with a
       small reason file), and return a typed result;
     - a typed `Result`/sealed outcome for every path; **never throw on user content**.
   - Both working-folder and ZIP forms (the per-app specs choose one).
3. **ZIP reader/writer (§8.3).**
   - Reader:
     - streaming;
     - reject absolute paths, `..`, backslash tricks, drive letters, NUL, duplicate names (case-insensitive too) and
       symlinks/special entries;
     - cap the entry count (default 512), per-entry uncompressed size, total uncompressed size and compression ratio;
     - count the actual bytes inflated, never trust header sizes;
     - check the central directory against the local headers;
     - never extract to a path we didn't build ourselves: generate our own names, and map the allowed entry names
       through an allowlist supplied by the caller (format spec).
   - Writer: deterministic, with no extra fields we don't control.
   - Caps are configurable per app, with safe defaults.
4. **Safe image decode (§8.3).**
   - `ImageDecoder` with `OnHeaderDecodedListener`: reject before allocation if the header dimensions exceed the cap
     (per app; default 4096²) or the source is > 100 MB.
   - Downscale with `setTargetSize`; use `ALLOCATOR_SOFTWARE` when pixels are needed.
   - Handle truncated, corrupt, huge-header, animated and HDR/gainmap images.
   - Fixtures are crafted in tests (no downloads).
5. **Save to Photos (§8.5).**
   - Insert into MediaStore at `Pictures/CatDad <App>/` with `IS_PENDING=1`, write the PNG, then set `IS_PENDING=0`.
   - On failure, delete the pending row.
   - File name `<App>_<yyyyMMdd_HHmmss>.png`; no child text or names in any metadata; never write EXIF location.
   - No storage permission.
   - The API takes a Bitmap/encoder callback. The feature gate (`common.save_to_gallery`) is applied by callers, but
     document it.
6. **Share (§8.1, §8.6).**
   - Write the export to `cacheDir/share/<random>/<generated name>`.
   - `FileProvider` (non-exported, `grantUriPermissions`, the WP-C01 `file_paths.xml` template: cache `share/` only).
   - `ACTION_SEND` with `ClipData` and `FLAG_GRANT_READ_URI_PERMISSION`, plus `Intent.createChooser`. No other flags:
     never a write grant or a persistable grant.
   - Cleanup: on each `onStart`, delete share files older than 10 min, and clear all on cold start; never delete
     right after the chooser returns. Hook it to process and lifecycle events with an API the apps call.
   - `PendingIntent`s, if any, use `FLAG_IMMUTABLE`.
   - The PIN gate before sharing is WP-C02's job: expose a hook and document it.
   - The FileProvider `<provider>` declaration lives in this library's manifest, so app manifests inherit it. It must
     pass every `catdad.security` check (`exported=false`, paths exactly the template).
7. **Photo Picker import (§8.7).**
   - `PickVisualMedia(ImageOnly)`, with no `READ_MEDIA_*` permissions.
   - Copy the image into app storage immediately, through the safe decoder (downscaled).
   - Never keep or persist the URI grant; generate our own names; never trust the MIME type or file name.
8. **Quarantine store.** List and inspect items for the parent diagnostics area (WP-C06 wires it later). Exception
   messages never contain user content.

## Acceptance (WP row, made concrete)
- **Fixture tests:**
  - zip-slip (`../`, absolute, `C:\`, backslash, NUL, symlink entry)
  - zip-bomb (ratio, total, entry count, a header-size lie)
  - duplicate entries
  - central-directory/local-header mismatch
  - oversized and huge-header images (header says 100000², and > 100 MB)
  - truncated PNG/JPEG/ZIP
  - an unknown major version → quarantine
  - `.bak` fallback and both-bad → quarantine
- **StrictMode:** a Robolectric or instrumented-compile test enables `detectImplicitUriPermissionGrant` (+
  `detectContentUriWithoutPermission`, `detectFileUriExposure`) around the share flow and shows it is clean.
- **Share cleanup:** a test of the 10-min and cold-start rules with an injected clock.
- **MediaStore:** a Robolectric test (shadow ContentResolver) shows `IS_PENDING` 1→0, failure cleanup, and no EXIF location.
- **CI:** `scripts/ci.sh` and `ci.ps1` pass, with metadata strict and updated (empty Gradle home per README §7; if
  Maven Central rate-limits, note it as WP-C03 did). `:sample` must still pass every `catdad.security` check with the
  provider merged in.

## Report (≤ 50 lines), per `_GENERIC-WP-BRIEF.md`
Also include: the public API summary, the default caps, and what WP-C02/C06 and the apps must wire.

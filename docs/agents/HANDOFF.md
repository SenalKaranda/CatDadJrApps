# Handoff — CatDad Jr build orchestration (2026-12-11)

## State
- **M0 (WP-C01…C08) done and staged** (never committed: repo has **no commits and no remote**). To use a cloud env, the owner must first commit and push to GitHub themselves.
- CI was green on the staged tree: `bash scripts/ci.sh` / `powershell -NoProfile -File scripts/ci.ps1` → "ci: all checks passed"; 1505 tests, 0 failed, 2 skipped.
- Full per-WP log, owner decisions and open owner items: `docs/agents/PROGRESS.md` (read it first).

## In-flight work (stopped mid-way)
- **WP-S01 `:core:canvas`** (brief `docs/agents/briefs/WP-S01.md`, Opus 5.5 max) was stopped right after it started:
  - `settings.gradle.kts` has an **unstaged** `include(":core:canvas")` edit, and `core/canvas/` is **untracked, partial**.
  - Either discard both (`git checkout -- settings.gradle.kts`; delete `core/canvas/`) and restart S01 from the brief, or let a new S01 agent continue from them. Do **not** commit them as-is; CI may not pass.

## Process (per work package)
1. Brief in `docs/agents/briefs/` (start from `_GENERIC-WP-BRIEF.md`; spec row in `docs/specs/0x-*.md` §10/§13).
2. Coding subagent (model per the spec row; Opus 5.5 max for security/engine work, Fable 5.2 high/medium otherwise; Fable 5.2 max fallback on rate limits).
3. Orchestrator re-runs CI itself, checks `git diff gradle/` (verification metadata/catalog), stages with `git add -A`. **Never commit/push unless the owner asks; no AI co-author trailer.**
4. Independent security review per `_SECURITY-REVIEW-BRIEF.md` (Opus preferred). Fixes go back to the same coding agent; each fix needs a test that fails on the old code (planted regression, restored byte-for-byte with sha256).
5. Log the row in PROGRESS.md.

## Next steps
- SketchPad: S01 → S02a → S02b → S03 → (S04, S06a, S07) → S05 → S06b → S10b → S08 → S09 → S10 → S11 → S25 = MVP; then S06c, S08b, S12–S21, S22–S23 (`docs/specs/01-catdad-sketchpad.md` §10).
- Then PixelPad (P01–P15), NotePad (N01–N20; N13 needs S02a/S02b), Launcher (L01–L22).
- Morning summary in PROGRESS.md with all owner decisions.

## Environment notes (this was a Windows host)
- JDK 25 at `C:/Program Files/Eclipse Adoptium/jdk-25.0.3.9-hotspot`, set per command (the owner's JAVA_HOME is wrong). A cloud env needs JDK 25 + Android SDK 37 (android-37.1) + Gradle 9.9.3 wrapper.
- Verification metadata is strict sha256; Robolectric jars (SDK 37) must be downloadable (Maven Central sometimes returns 429).
- One `:core:storage` test and the share-sheet intent test are skipped on Windows (FileProvider path separators); they should run on Linux.
- Toolchain: AGP 9.5.3, Kotlin 2.4.21, Compose BOM 2026.12.00, minSdk 36, target/compile 37.

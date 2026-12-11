# CatDad Jr

A suite of four offline Android apps for kids aged 4–9, from **Cat Dad Studios**. Each app ships separately on Google Play as a paid-upfront app with no ads, no in-app purchases and no internet permission.

| App | Folder | Spec | What it is |
|---|---|---|---|
| CatDad SketchPad | `CatDadSketchPad/` | [01-catdad-sketchpad.md](docs/specs/01-catdad-sketchpad.md) | Drawing and painting |
| CatDad PixelPad | `CatDadPixelPad/` | [02-catdad-pixelpad.md](docs/specs/02-catdad-pixelpad.md) | Pixel art and simple animation |
| CatDad NotePad | `CatDadNotePad/` | [03-catdad-notepad.md](docs/specs/03-catdad-notepad.md) | Text-first notes |
| CatDad Launcher | `CatDadLauncher/` | [04-catdad-launcher.md](docs/specs/04-catdad-launcher.md) | Kid home screen showing only the apps a parent allows |

## Where to start
1. [docs/specs/00-shared-platform.md](docs/specs/00-shared-platform.md): shared architecture, the parent-toggle (feature flag) system, the parent PIN, the design system, storage, and the security and privacy baseline.
2. The spec for the app you're working on. Each one ends with numbered work packages, each sized for a single coding-subagent task.
3. [docs/agents/SUBAGENT-BRIEFING.md](docs/agents/SUBAGENT-BRIEFING.md): **must be included in every coding-subagent brief**. It covers the security rules, conduct, definition of done, and the model and effort policy.
4. [docs/research/research-notes-2026-12.md](docs/research/research-notes-2026-12.md): verified platform and policy facts, with sources.

## Locked decisions (2026-12-07)
- **Ages:** 4–9. Icon-first. Parents unlock more as the child grows, using age presets plus individual toggles.
- **Style:** Playful Expressive (Material 3 Expressive). Each app has its own signature colour, and kids can pick from a few curated themes.
- **Parent gate:** an app-specific PIN with a recovery code. Disabled features are removed from the UI entirely.
- **Network:** fully offline, with no `INTERNET` permission. This is enforced by build checks.
- **Mascot:** the studio cat appears on the Cat Dad Studios About screen (`StudioAboutScreen`), as in Plinth and Longbox.
- **Sounds:** a mute button the kid controls, plus a parent master switch.
- **Code:** one Gradle monorepo with `core/*` modules and four app modules.
- **Launcher:** an allowlist, plus time windows and app timers enforced when an app is launched, screen pinning, and Android 17 App Lock where available. A setup guide points parents to Family Link for hard blocking.
- **NotePad:** text-first, with no microphone.
- **SketchPad:** 64-colour base palette. Coloring pages and stamps come from vetted open-source art where possible (see `docs/licenses/art-sources.md`); otherwise the owner sources them.
- **PixelPad:** canvas-size slider with stops at 16, 32, 64, 128, 256 and 512. The parent sets the allowed range.
- All other per-app open questions use their recommended defaults (decided 2026-12-07).

## Build order
M0 is the foundation: core modules and security checks, work packages WP-C01–C08 in 00 §13. Then SketchPad, PixelPad and Launcher can be built in parallel. NotePad comes after SketchPad's `core:ink` work packages (WP-S02a/S02b). Advanced features and polish follow. See 00 §11.

## Open questions
Shared items still open:
- One parent PIN per app (the current spec) vs one shared suite PIN. Sharing would need a signature-protected provider and is out of scope for v1.
- Android Auto Backup for creations: on by default, with the PIN always excluded. Turning it off is the alternative.
- About screen "More from Cat Dad Studios" row: empty in v1 until it's confirmed that cross-promoting our own apps doesn't count as ads under Play Families (00 §7.7).

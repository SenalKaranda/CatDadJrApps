# CatDadPixelPad — App Spec (pixel art)

**Studio:** Cat Dad Studios · **Suite:** CatDad Jr · **Spec date:** 2026-12-07 · **Status:** Draft v1
**Builds on:** `00-shared-platform.md` (referred to as "00"). This document only adds or narrows; 00 wins on conflict
unless a section here says "overrides §x of 00".

---

## 1. Summary & About tagline

CatDadPixelPad is a pixel-art studio for ages 4–9. A four-year-old taps big chunky blocks onto a 16×16 board with
a 16-colour kid palette and hears a happy 8-bit blip per block. An eight-year-old can, once a parent enables it,
pick bigger canvases on a size slider (16 → 512, within a parent-set range), draw sprites with layers, mirror, shapes
and selection, animate a flipbook with onion skin, and export GIF, APNG, sprite sheets, or `.aseprite` files.
Everything stays on the device (00 §1, §9).

| Item | Value |
|---|---|
| applicationId | `studio.catdad.jr.pixelpad` (00 §3) |
| Launcher label / store title | PixelPad / CatDad PixelPad |
| Signature colour | Electric Teal `#00B3A6` (00 §7.1) |
| **About tagline** | "Big blocks, tiny pixels, endless creations." |
| Modules | `:pixelpad` (Android app), `:pixelpad:engine` (pure-Kotlin JVM engine — §6.1), `:pixelpad:baselineprofile` |
| Core deps | `:core:designsystem` (incl. `KidTextField`), `:core:features`, `:core:parental`, `:core:storage`, `:core:speech` (`SpeechEngine` for spoken labels), `:core:diagnostics`, `:core:testing`. **Not** `:core:canvas` or `:core:ink` (00 §3). |
| Build plugins | `:pixelpad` applies `catdad.android.application` + `catdad.security`; `:pixelpad:engine` is a **JVM** module and applies `catdad.jvm.library`, which carries the same dependency deny-list check (00 §9.6 item 3). |

---

## 2. App-specific decisions & assumptions

### 2.1 Decisions made in this spec
1. **Indexed colour everywhere.** Every cel stores one byte per pixel = palette index; index 0 is always
   transparent. This keeps documents tiny, makes "change a palette colour → every pixel of that colour updates"
   free (a magical kid moment), and makes GIF export trivial (no quantisation).
2. **Integer engine in a pure-JVM module** (`:pixelpad:engine`, `kotlin("jvm")`, no Android imports). Justification:
   all algorithms, the document codec, and the GIF/APNG/PNG/`.aseprite` codecs are deterministic byte-level code that
   must be fuzzed and golden-tested quickly on the JVM (with `javax.imageio` available as an independent reference
   decoder in tests). Android-only work (Bitmap, MediaStore, Compose rendering) stays in `:pixelpad`.
3. **Canvas sizes = a 6-stop slider: 16, 32, 64, 128, 256, 512 (square), constrained by the parent** (owner
   decision Q2, §4.4). New documents and "Resize canvas" only offer stops inside the parent's allowed range. The
   engine itself supports any `w, h` in `1..512` (imports and photo-pixelate keep the source aspect ratio, longest
   side = a slider stop). Per-document caps: ≤ 64 frames, ≤ 8 layers, 256 palette entries (UI exposes ≤ 64 in the
   palette editor), **and a cel-data budget of 64 MiB** (`frames × layers × w × h ≤ 64 MiB`), which only binds at
   512² (≤ 256 cels, e.g. 32 frames × 8 layers or 64 × 4) — see §6.2.
4. **Bucket fill samples the merged visible image** of the current frame but writes to the active layer. Template
   line-art on a locked layer therefore acts as a wall, even when the Layers feature is off.
5. **Kid palette "CatDad 16"** — our own curated palette, our own name (no third-party palette names). Proposal
   (tweak in the design pass; check every adjacent pair is distinguishable for deuteranopia/protanopia in the
   swatch-pattern overlay, 00 §7.4):

   | # | Name (spoken on long-press) | Hex | # | Name | Hex |
   |---|---|---|---|---|---|
   | 0 | (transparent — eraser) | — | 9 | Leaf | `#1E8C4E` |
   | 1 | Night | `#1B1B2F` | 10 | Sky | `#36C5F0` |
   | 2 | Snow | `#FFFFFF` | 11 | Blue | `#2F5BEA` |
   | 3 | Kitty Grey | `#9AA6AD` | 12 | Grape | `#7A4DFF` |
   | 4 | Stone | `#5A6470` | 13 | Bubblegum | `#FF77B7` |
   | 5 | Red | `#E8383D` | 14 | Peach | `#F2C9A0` |
   | 6 | Orange | `#FF8A1F` | 15 | Cocoa | `#A0673A` |
   | 7 | Sun | `#FFD23F` | 16 | Bark | `#5C3A21` |
   | 8 | Lime | `#7ACC3A` | | | |

   ("Kitty Grey" is just a colour name. **No in-app art — templates, stamps, loaders, confetti — depicts the studio
   cat mascot** from `StudioAboutScreen`; generic cats are fine. The mascot appears only on the About screen, 00 §1.)
6. **Bonus palettes** (palette switcher, §4.2): "Pickle 4" (4 greens, retro handheld feel), "Pastel Party 12",
   "Night Lights 8" (dark bg + neons), "Skin & Hair 12", "Ocean 8". All original names; values are our own picks.
7. **Each colour has a note.** Palette index → note of a C-major pentatonic scale (wraps over two octaves), so a
   drag across colours always sounds musical (§5.5).

### 2.2 Assumptions
- Phones are ~360–430 dp wide; on a 360 dp phone a 16×16 canvas gives ~20 dp pixels (good for age 4) and 32×32
  gives ~10 dp pixels (needs zoom). Tablets fit 32×32 at ~20+ dp. At 256² and 512² a "fit" view shows pixels of
  ~1–2 device px on a phone, so those sizes are always drawn zoomed in, with the mini-map (§6.5) for navigation.
- Kids use fingers; stylus works as a finger (no pressure/tilt needed for pixels).
- MVP English only; colour names are string resources (localisable).

### 2.3 Owner questions — all decided (2026-12-07)
| # | Question | Decision |
|---|---|---|
| Q1 | What does an empty "pixel" look like on the board? | **Decided: recommended default** — square pixels + subtle grid; "Beads" view as a kid-switchable display style (`pixel.bead_view`, render-only, export always square). |
| Q2 | Canvas sizes / default canvas for "Little (4–5)" | **Decided (owner): "Offer a slider spanning 16×, 32×, 64×, 128×, 256×, 512×. Parent can constrain."** Implemented as the size slider + parent min/max/default range (§4.4). Little's preset range is 16–32 with 16 preselected. |
| Q3 | Colour-to-note musical blips on by default? | **Decided: recommended default** — on (respecting the kid mute button and `common.sounds`). |
| Q4 | Default export background | **Decided: recommended default** — white for Little/Growing, transparent for Big Kid (parent can change). |
| Q5 | Onion-skin style | **Decided: recommended default** — plain 30 % ghost of the previous frame; tint only when "show next frame" is on. |
| Q6 | Kid-facing name for the `.aseprite` feature | **Decided: recommended default** — "Pro pixel file (.aseprite)", nominative mention only, no logo. |
| Q7 | Template theme mix | **Decided: recommended default** — general themes with ~25 % (generic) cats. |

---

## 3. Core kid loop & screen map

### 3.1 Loop
```
Gallery ──(+ New)──► Size picker* ──► Editor ──(Back / ✓ Save)──► Gallery (thumbnail "pops" in)
   (* skipped when the parent's allowed range is a single size: "+ New" opens the editor directly)
   │                    └─(Templates row)──► Editor (template loaded on locked "Lines" layer)
   └─(tap a creation)──► Editor (continue)       Editor ──(▶ when animation on)──► Player overlay
```

### 3.2 Screens
| Screen | Contents | Notes |
|---|---|---|
| **Gallery** (home) | Big "+" card first, then creations grid (newest first, thumbnails rendered pixel-perfect with `FilterQuality.None`), Templates row (when `pixel.templates`), top bar: mute (00 §7.6), theme picker (00 §5.4), Grown-ups button (00 §6.1). | Long-press a creation → action sheet: Duplicate, Save to Photos, Share, Delete — each item present only if its flag is on. |
| **Size picker** | **Discrete size slider** with stops 16 · 32 · 64 · 128 · 256 · 512, showing **only the stops inside the parent's allowed range** (§4.4). Above it a **live preview**: a mini-grid of the chosen size drawn at the device's real "fit" pixel size, plus a "block size" illustration (a fingertip next to one pixel) and an icon label (16 "Giant blocks", 32 "Big blocks", 64 "Medium", 128 "Small", 256 "Tiny", 512 "Super tiny"). Big **−/+** step buttons on both sides and tap-a-stop (no drag-only interaction, 00 §7.3); thumb ≥ the UI-size target. Big **✓ Go** button. | Opens with the parent's default stop preselected. If the allowed range has one stop the screen is skipped (00 §5.2: no slider is composed). |
| **Editor** | Canvas, tool rail, palette strip, Undo/Redo pair (always visible, 00 §7.4), Save ✓, Home; frames strip when `pixel.animation`; layers panel when `pixel.layers`. | Detailed in §5. |
| **Player overlay** | Full-screen looping playback of the animation at its fps, big ✕. | Only reachable when `pixel.animation` is on. |
| **Export sheet** | Opened from Save menu / long-press: Photos (PNG), Animation (GIF/APNG), Sprite sheet, Pro file — each present only if its flag (and 00 `common.save_to_gallery` / `common.share`) allows. | Share goes through the per-use PIN gate unless the parent turned that off (00 §6.5). "Pro file" (system file picker) **always** asks for the parent PIN per action (§4.2 `pixel.aseprite`). |
| **Parent area** | 00 §6.7 scaffold + PixelPad section (§4.3). | |

### 3.3 Layouts (window size classes; every layout works in both orientations, 00 §2.1)
| Window | Arrangement |
|---|---|
| **Compact portrait (phone)** | Canvas fills top, centred. Bottom: tool row (horizontal, scrollable only in Big Kid) above a palette strip (2 rows × 8 swatches for 16 colours). Frames strip slides in above the tools when animation is on. |
| **Compact landscape (phone)** | Tool rail vertical at the start edge, palette as a 2-column vertical strip at the end edge, canvas in the middle. Frames strip at the bottom (collapsible). |
| **Medium/Expanded (tablet, foldable, freeform)** | Tool rail at start, palette + layers panel stacked at end, frames timeline along the bottom, canvas centred with generous margins. Panels never overlap the canvas. |
| **Left-handed** (00 §6.7 "left-handed layout") | Mirror the horizontal arrangement (tool rail ↔ palette side). Canvas content is never mirrored. |

The canvas always stays clear of gesture-nav zones; `systemGestureExclusion` is applied only to the canvas's
left/right 24 dp bands when the canvas touches those edges (00 §7.3). The bottom home-gesture area is a mandatory
system gesture and cannot be excluded — the canvas is padded by `WindowInsets.mandatorySystemGestures` there.

---

## 4. Features

### 4.1 Base (always on — no flag)
- **Canvas size slider** (16–512) limited to the parent-set range (§4.4); preset ranges keep Little at 16–32.
- Palette "CatDad 16" (swatches with patterns + spoken names via 00 `common.spoken_labels` and core `SpeechEngine`).
- Tools: **Pencil** (1-pixel), **Eraser** (paints index 0), **Bucket** (4-connected, exact match), **Undo/Redo**.
- **Zoom & pan** (two fingers) with integer zoom steps; **Fit** button (double-tap on empty margin also fits);
  **mini-map navigator** automatically shown when the canvas doesn't fit at a drawable zoom (§6.5).
- **Grid** shown automatically when pixels render ≥ 8 device px (kid cannot hide it unless `pixel.grid_toggle`).
- Autosave (00 §8.4), back = save (§5.6), gallery, duplicate.
- Export of a still **scaled PNG** to Photos — **gated by 00 `common.save_to_gallery`**, not a PixelPad flag.
- Common flags from 00 §5.4 apply as usual (`common.labels`, `common.share`, `common.delete`, …).
  **`common.import_photos` is PixelPad's only photo-import gate**: when on, the Gallery "+" menu offers
  **Photo → pixels** (photo pixelate, §6.3). There is no separate `pixel.photo_pixelate` flag (finding #40 — one
  feature, one switch).

### 4.2 Advanced FeatureKey table
Defaults are **L**ittle (4–5) / **G**rowing (6–7) / **B**ig Kid (8–9). "Off-behaviour" follows 00 §5.2 rule 4:
content is never deleted, UI and every entry point disappear.

| id | L/G/B | What it adds | Off-behaviour | requires |
|---|---|---|---|---|
| `pixel.templates` | on/on/on | Templates row in gallery: ~30 bundled line-art pictures (cat face, fish, rocket, heart, robot, flower…) loaded onto a locked "Lines" layer to colour in. | Row removed. Existing template-based docs still open and keep their locked Lines layer (it stays locked and visible). | — |
| `pixel.stamps` | on/on/on | Stamp tool: ~40 bundled tiny sprites (8×8–12×12; star, heart, paw, mushroom…) in kid-palette indices; tap to preview, drag to position, ✓ to place. | Tool removed; placed stamps are just pixels (nothing to preserve). | — |
| `pixel.mirror` | on/on/on | Mirror tool modifier: X, Y, or both axes; mirror line drawn on canvas. Applies to pencil, eraser, shapes, stamps, dither. | Toggle removed; mirror state forced off. | — |
| `pixel.grid_toggle` | off/on/on | Kid button to hide/show the grid. | Grid follows the automatic rule (§4.1). | — |
| `pixel.gesture_shortcuts` | off/off/on | Two-finger tap = undo, three-finger tap = redo. | Gestures not recognised at all (two-finger taps do nothing). | — |
| `pixel.resize_canvas` | off/off/on | **Resize canvas** action in the editor: the same size slider (only stops inside the parent's allowed range, §4.4) + a 3×3 anchor picker; crop or extend; one undo step. Refused with a friendly message if the new size would break the cel-data budget (§6.2). | Action removed. Canvas keeps its current size. | — |
| `pixel.eyedropper` | off/on/on | Eyedropper tool + long-press-on-canvas to pick the colour under the finger (samples merged image). | Tool removed; long-press on canvas does nothing special. | — |
| `pixel.shapes` | off/on/on | Line, Rectangle, Ellipse tools (outline / filled toggle); live preview on overlay, commit on lift. | Tools removed; if one was selected → Pencil. | — |
| `pixel.palette_switcher` | off/on/on | Palette picker: CatDad 16 + bonus palettes (§2.1.6) + any custom palettes. Changing palette on an existing doc offers "Swap colours" (remap by index) or "Match colours" (nearest colour in OKLab). | Picker removed. Docs keep whatever palette they have (it's stored in the doc); new docs use CatDad 16. | — |
| `pixel.palette_editor` | off/off/on | Edit/add/remove swatches (≤ 64), HSV + hex picker, "add from canvas", **system Eye Dropper** (Android 17 `ACTION_OPEN_EYE_DROPPER`, guarded by `SDK_INT >= 37`; constant name UNCONFIRMED — verify in API 37 reference), save as custom palette (≤ 12 custom palettes). | Editor removed; custom palettes still selectable if switcher is on; docs unchanged. | `pixel.palette_switcher` |
| `pixel.shift_colour` | off/off/on | "Shift" brush: paints index ±1 within the palette (lighten/darken style shading). | Tool removed. | — |
| `pixel.dither` | off/off/on | Dither brush (2×2 checker of current colour over existing pixels; optional 4×4 Bayer light/medium/heavy). | Tool removed. | — |
| `pixel.select_move` | off/off/on | Rectangle select, move (drag + nudge arrows), copy/paste within doc and across frames, flip H/V, rotate 90°, delete selection. | Tools removed; active selection is committed (floating pixels are stamped down) before the UI disappears. | — |
| `pixel.layers` | off/off/on | Layers panel: add (≤ 8, and within the cel-data budget §6.2), reorder (↑/↓ buttons, plus drag on tablets), show/hide, lock, rename (icon picker for Little-readers; optional text via core `KidTextField`, 00 §9.4), merge down, delete (confirm). | Panel removed. All layers still render in order; editing targets the **topmost unlocked visible layer**; **if no such layer exists, a new normal layer is created on top (nothing deleted) and targeted**; template Lines layers stay locked; hidden layers remain hidden (a parent-area note says "This drawing has hidden layers"). | — |
| `pixel.animation` | off/on/on | Frames strip: add blank / duplicate frame (≤ 64, and within the cel-data budget §6.2), delete (confirm), reorder (← / → buttons; drag on tablets), ▶ play overlay; fixed **6 fps** unless `pixel.fps_control`. | Strip and ▶ removed. Multi-frame docs open on **frame 1** only and edits go to frame 1; other frames are preserved untouched; gallery thumbnail = frame 1. | — |
| `pixel.onion_skin` | off/on/on | Ghost of previous frame (30 % alpha); Big Kid adds "show next frame" (tinted, Q5). | Toggle removed; onion off. | `pixel.animation` |
| `pixel.fps_control` | off/off/on | Speed dial 2–12 fps per document; per-frame "hold" (×1/×2/×3 duration). | Control removed; stored fps/holds still used for playback/export (read-only). | `pixel.animation` |
| `pixel.export_animation` | off/on/on | Export the animation as **GIF** (default) or **APNG** (parent setting §4.3) to Photos/Share. | Option removed from export sheet; still PNG of frame 1 via `common.save_to_gallery`. | `pixel.animation` (and visible only where `common.save_to_gallery` or `common.share` is on) |
| `pixel.sprite_sheet` | off/off/on | Export all frames as one PNG grid (columns = ⌈√n⌉) + optional `frames.json` (in Share only). | Option removed. | `pixel.animation` |
| `pixel.aseprite` | off/off/off | "Pro pixel file": export `.aseprite` and import `.aseprite/.ase` via the system file picker (SAF `ACTION_CREATE_DOCUMENT` / `ACTION_OPEN_DOCUMENT`, no permission). The system file picker leaves the app (it can browse device files and write to cloud providers), so **every import/export asks for the parent PIN first (per-action gate, 00 §6.5)** — consistent with SketchPad treating SAF as a parent action. There is no "don't ask" option. Imports are limited to the parent's allowed max size (§4.4, ≤ 512²). | Import/export entries removed. Imported docs are ordinary PixelPad docs. | — |
| `pixel.bead_view` | on/on/on | Kid switch (Q1 decided): pixels drawn as rounded beads on a pegboard. Render-only; only offered for canvases ≤ 64×64 (performance, §6.5). | Switch removed; square view. | — |

> **Flag migration note.** Pre-release drafts had `pixel.big_canvas`, `pixel.custom_size` and `pixel.photo_pixelate`.
> They are **removed** (sizes → §4.4 range setting; resize → `pixel.resize_canvas`; photo import → `common.import_photos`).
> Nothing has shipped, so no persisted values exist; the flag store ignores unknown ids anyway (00 §5.1).

### 4.3 PixelPad section of the parent area (00 §6.7 item 5)
- **Canvas sizes** (§4.4): allowed min, allowed max, default; default palette.
- Export: size (**Standard 512 px** longest side / Large 1024 px; output always capped at 4096 px per side, §6.8),
  background (**White** / Transparent, Q4), animation format (**GIF** / APNG).
- "Show next frame in onion skin" (Big Kid).
- Template & stamp packs on/off individually (e.g. hide spooky pack).
- Storage used; delete creations (parent-only delete, 00 §6.7 item 4).

### 4.4 Canvas-size range (owner decision Q2)
Stops: `16, 32, 64, 128, 256, 512` (square). The parent sets three values in the PixelPad section, using the
same slider component with two handles plus a "default" marker:

| Setting | Meaning | Little | Growing | Big Kid |
|---|---|---|---|---|
| `minSize` | Smallest stop the kid may pick | 16 | 16 | 16 |
| `maxSize` | Largest stop the kid may pick | 32 | 64 | 128 |
| `defaultSize` | Preselected stop (clamped into `min..max`) | 16 | 32 | 32 |

- **256 and 512 are never in a preset range**; only a parent can raise `maxSize` to them (the panel notes "Very
  big canvases are for experienced pixel artists — they need lots of zooming").
- Stored in PixelPad's settings DataStore (not a boolean `FeatureKey`). Applying an age preset (00 §5.3) sets the
  three values above; editing them switches the preset to **Custom**, like any toggle. Backed up with the flags.
- **Composition rule (00 §5.2):** the slider only composes stops in `min..max`; if `min == max` the slider (and the
  size-picker screen) is not composed at all and that size is used directly. `pixel.resize_canvas` uses the same
  range.
- **Existing documents** larger than the current `maxSize` still open and edit normally (00 §5.2 rule 4); the range
  only limits creation, resize, imports (`.aseprite`) and photo pixelate.
- Per-size caps derived from the cel-data budget (§6.2) are shown next to each stop in the parent panel
  (e.g. "512: up to 256 frame-layers").

---

## 5. UX detail

### 5.1 Toolbars per preset (with default flags; parent edits re-flow per 00 §5.2 rule 2)
| Preset | Tool rail (in order) | Other visible controls |
|---|---|---|
| **Little** | Pencil, Eraser, Bucket, Stamps, Mirror | Palette 16 big swatches, Undo/Redo, ✓ Save, Home, Mute. No frames strip. |
| **Growing** | Pencil, Eraser, Bucket, Line/Rect/Ellipse (one button with a 3-choice pop-out), Eyedropper, Stamps, Mirror | + palette switcher button, grid toggle, frames strip with ▶ and onion toggle. |
| **Big Kid** | Pencil, Eraser, Bucket, Shapes, Select, Eyedropper, Shift, Dither, Stamps, Mirror | + layers panel, fps dial, palette editor, Resize canvas (in the "More" sheet), export sheet with all formats. On compact screens, rarely used tools go to a "More" sheet (never a hidden gesture). |

Selected tool = shape-morph + check mark (never colour only, 00 §7.1). The current colour is shown as a large
swatch in the rail head; tapping it scrolls the palette into view.

### 5.2 Touch rules (finger and stylus)
| Input | Result |
|---|---|
| 1 finger down/drag on canvas | Use current tool. Pencil/eraser/shift/dither paint every pixel the path crosses (Bresenham between samples). Painting needs a **drawable zoom** (integer scale ≥ 1 device px per canvas pixel); below that (overview of a 256/512 canvas on a small window) the canvas is view-only and a one-finger tap zooms in to the "comfortable" zoom (canvas pixel ≈ 12 dp, clamped to integer scale) centred on the tap, with a "zoom in to draw" hint. |
| 2 fingers | Pinch = zoom (snaps to integer scale), drag = pan. Never paints. |
| 2-finger / 3-finger tap | Undo / Redo **only** if `pixel.gesture_shortcuts`. |
| Long-press (450 ms, < 1 px movement) | Eyedropper if `pixel.eyedropper` (picks the colour; nothing is painted). Otherwise it behaves like a tap: exactly one pixel is placed. |
| Double-tap on margin (outside canvas) | Fit to screen. |
| Stylus eraser end (`TOOL_TYPE_ERASER`) | Temporary eraser. |

**Preventing accidental strokes when zooming** (core kid frustration):
1. The first finger's stroke is **provisional** for up to **120 ms** or until it moves ≥ 1 canvas pixel, whichever
   is first; pixels are drawn on the overlay only.
2. If a second pointer lands while provisional → discard the provisional stroke silently and enter gesture mode.
3. If a second pointer lands after the stroke became real → **roll back the whole in-progress stroke** (it's one
   undo unit not yet committed) and enter gesture mode. No undo entry is created.
4. After a gesture ends, painting resumes only on a fresh `ACTION_DOWN` (lifting one finger of a pinch never paints).
5. Touches with `ACTION_CANCEL` or `FLAG_CANCELED` (palm rejection / system gesture) roll back the stroke.
6. In **Little** at 16×16 the canvas always fits — zoom/pan gestures are recognised but zoom is clamped to "fit"
   so a stray pinch can't lose the canvas off-screen.
7. Two-finger tap (undo) / three-finger tap (redo) are recognised by the same arbiter **only when
   `pixel.gesture_shortcuts` is on**; a tap is ≤ 200 ms with < 1 canvas pixel of movement on every pointer, so it
   never collides with pinch-zoom. With the flag off the arbiter has no tap branch at all.

**Default view on open:** canvases ≤ 64 open at "fit". Canvases ≥ 128 open at the document's last saved view
(zoom + centre, stored in the Room index) or, for a new document, at the comfortable zoom centred on the canvas.
Fit is always one tap away.

**Big-pixel "tap to place" for age 4:** at 16×16 every pixel is ≥ 18 dp on phones (≥ 32 dp on tablets). A tap
places exactly one block with a tiny "pop-in" scale animation of that block (draw-phase only, 120 ms); dragging
paints a path. Each newly coloured block plays its note (§5.5). Eraser shows the block "poofing" (4-frame sparkle).

### 5.3 Animation strip (when on)
- Thumbnails 64–96 dp (UI size, 00 §7.3), current frame outlined + check. Buttons: **+** (duplicate current — the
  most useful default for kids), **+ blank** (Big Kid), **←/→** reorder, **🗑** (confirm, 00 §7.4 `KidConfirm`).
- ▶ opens the player overlay; tapping anywhere pauses; ✕ returns.
- Onion skin toggle is a "ghost" icon next to ▶.

### 5.4 Layers panel (when on)
Vertical list (max 8): eye (show/hide), lock, thumbnail, name (icon + optional text label), ↑/↓, merge down,
delete. Active layer highlighted with shape + check. A locked template "Lines" layer shows a padlock and can be
unlocked by the kid only when `pixel.layers` is on.

### 5.5 Sound & haptics (00 §7.6)
- **Governance:** `common.sounds` and the kid mute button govern **all** sound effects *and* automatic speech
  (spoken colour/tool names on long-press via core `SpeechEngine`). With `common.sounds` off or mute on, nothing
  plays and the TTS engine isn't initialised.
- **8-bit blip per newly coloured pixel**: pitch = pentatonic note for the palette index (C-D-E-G-A over two
  octaves, index 0/eraser = soft "poof" noise). Rate-limited to one per 50 ms during drags (skip, don't queue).
- Other clips: tool select "bip", bucket "whoosh-fill", undo "rewind", save "level-up arpeggio", error "boop".
- Clips are original, generated with an sfxr-style generator by the studio, exported to OGG mono 22 kHz,
  ≤ 12 clips (16 note clips can be pitch-shifted from 1 base clip via `SoundPool.play(rate)` to save size).
  Provenance recorded in `docs/licenses/sounds.md` (00 §7.6).
- Haptics: Compose `LocalHapticFeedback` only — `SegmentTick` per new pixel (rate-limited to 20/s), `Confirm` on
  save, `Reject` on a no-op bucket (same colour) or a blocked action (availability of these
  `HapticFeedbackType` values in the pinned Compose version: UNCONFIRMED — verify at scaffold; fall back to
  `LongPress`/`TextHandleMove`). Haptics respect `common.haptics` and the system haptic setting (not the sound mute).
  PixelPad never uses `Vibrator` directly, so it needs no `VIBRATE` permission (§7).

### 5.6 Saving, back, celebration
- **Back = autosave** → gallery; the new/updated thumbnail pops in with a spring. Never a "discard?" dialog.
- ✓ Save button: forces save, plays the arpeggio, and fires `CelebrationBurst` as **pixel confetti** (squares in
  the doc's palette colours, ≤ 60 particles, ≤ 1.2 s, skipped under calm motion / remove-animations).
- If `common.save_to_gallery` is on, the ✓ menu also offers "Save to Photos" (PNG, or GIF/APNG if animated and
  `pixel.export_animation`).

---

## 6. Technical architecture

### 6.1 Modules & layering
```
:pixelpad:engine   (pure Kotlin/JVM, no Android)  ── model, tools, undo, codecs (.cdpx, PNG, GIF, APNG, .aseprite), quantiser
:pixelpad          (Android app)                  ── Compose UI, renderer, gestures, ViewModels, repositories,
                                                     Room index, MediaStore/Share/SAF glue, feature keys, parent section
```
- Engine uses only the Kotlin stdlib + `java.util.zip` (`Deflater`, `Inflater`, `CRC32`, `ZipInputStream`) and
  kotlinx.serialization-json — all available on JVM and Android.
- Engine API is synchronous and allocation-conscious; the app calls it on `Dispatchers.Default` for heavy ops
  (export, import, fills on canvases ≥ 256) and inline for per-pointer pencil ops and fills ≤ 128 (microseconds
  to low milliseconds). While a background fill runs, canvas input is held (≤ 1–2 frames typically).
- `:pixelpad:engine` applies the `catdad.jvm.library` convention plugin (dependency deny-list, Kotlin toolchain,
  no Android SDK on the classpath).

### 6.2 Data model (engine)
```kotlin
@JvmInline value class ColorIndex(val v: Int)          // 0..255, 0 = transparent

class Palette(val colors: IntArray /* ARGB, size 1..256; colors[0] ignored = transparent */, val name: String)

class Cel(val width: Int, val height: Int, val pixels: ByteArray /* size w*h, row-major, unsigned index */)

data class Layer(val id: Long, val name: String, val icon: String?, val visible: Boolean, val locked: Boolean,
                 val kind: LayerKind /* NORMAL, TEMPLATE_LINES */)

data class Frame(val id: Long, val holdTicks: Int /* 1..3 */)

class PixelDocument(
    val id: Uuid, val width: Int, val height: Int,          // 1..512 (new docs: square slider stops)
    var palette: Palette, val layers: MutableList<Layer>,   // bottom → top, ≤ 8
    val frames: MutableList<Frame>,                          // ≤ 64
    val cels: MutableMap<CelKey, Cel>,                       // sparse: missing = fully transparent
    var fps: Int,                                            // 2..12, default 6
)
data class CelKey(val frameId: Long, val layerId: Long)
```
- **Cel-data budget** (`DocLimits`, engine): `maxCelSlots = min(64 × 8, floor(64 MiB / (w·h)))` where a "slot" is one
  frame × layer pair (`frames × layers ≤ maxCelSlots`). Resulting caps:

  | Size | Bytes / cel | Max frame × layer slots | Examples |
  |---|---|---|---|
  | 16²–128² | 256 B – 16 KiB | 512 (64 × 8) | no practical limit |
  | 256² | 64 KiB | 512 (64 × 8) = 32 MiB | no practical limit |
  | 512² | 256 KiB | **256** | 32 frames × 8 layers, 64 × 4, … |

  Add-frame / add-layer / duplicate / resize / import operations check the budget **before** mutating. When it
  would be exceeded the button stays (the feature is on) but the action shows a `KidDialog` "This picture is full!"
  (icon: full box) and a parent-area explanation; nothing is half-applied.
- Memory in the editor: cels (≤ 64 MiB worst case at 512², typical < 2 MiB) + composite `IntArray` (w·h·4 = 1 MiB at
  512²) + display `Bitmap` (1 MiB) + onion bitmaps (≤ 2 MiB) + undo (§6.4, ≤ 32 MiB) ⇒ worst case ≈ 100 MiB of app
  data, typical ≪ 20 MiB.
- **Compositing** (`Compositor.composite(doc, frameId, rect, out: IntArray)`): for each pixel in `rect`, top-down
  over visible layers, first non-zero index wins (no partial alpha in v1, so compositing is a pure "first opaque"
  pass). The same pass produces the ARGB buffer the renderer uploads **and** a parallel merged-index buffer
  (`ByteArray`, used by bucket fill and eyedropper). Full composite of 512² × 8 layers ≈ 2.1M reads ≈ 2–4 ms on
  device — only done on doc open, frame switch, layer visibility/order change, or palette change.
- **Dirty tracking**: tools report a dirty rect; the compositor recomposites only that rect and the renderer uploads
  only that rect (§6.5). A typical pencil step touches ≤ 4 pixels regardless of canvas size.

### 6.3 Tools & algorithms (engine, all integer)
| Tool | Algorithm |
|---|---|
| Pencil / Eraser / Shift / Dither | Bresenham line between successive input samples (canvas coords floored), no duplicate pixel within one stroke (bitset per stroke) so Shift/Dither don't compound. Shift: `idx ± 1` clamped to `1..paletteSize-1`. Dither: paint only where `(x + y) % 2 == 0` (checker) or 4×4 Bayer threshold. |
| Mirror | For each painted (x, y) also paint `(w-1-x, y)`, `(x, h-1-y)`, or both; dedupe via the stroke bitset. |
| Line | Bresenham (all octants), preview on overlay. |
| Rectangle | Outline = 4 Bresenham edges; filled = row spans. Shift-constrain to square via a "square" toggle (no modifier keys for kids). |
| Ellipse | Midpoint ellipse (integer, handles even/odd diameters by computing in half-pixel space or via the "rect-bounded" variant); filled via horizontal spans. Golden-image tests for all sizes 1–32. |
| Bucket | **4-connected scanline span fill**, explicit growable `IntArray` stack of `(y, xLeft, xRight, dir)`, never recursion. Region test on the **merged-index buffer** from the compositor (exact index match, 0 = transparent counts as a colour); writes the fill index to the active layer only where the region matches; a visited `BitSet(w·h)` (32 KiB at 512²) prevents re-pushing spans. Worst case 512² (262 144 px) ≈ a few ms on JVM; runs on `Dispatchers.Default` for canvases ≥ 256 (§6.1). If target == fill colour on the active layer and merged → no-op + `Reject` haptic. |
| Eyedropper | Read merged composite at (x, y); if index 0 → selects eraser. |
| Select/Move | Selection = rect; lifting creates a floating `Cel` fragment; move with drag / nudge buttons; commit on tool change, frame change, or save. Flip/rotate operate on the floating fragment (rotate 90° swaps w/h, clipped to canvas). |
| Stamp | Stamp = small indexed sprite (stamp palette = CatDad 16; when the doc uses another palette, map by nearest OKLab colour at placement time). Preview on overlay; commit on ✓. |
| Resize canvas | New size = a slider stop within the parent range (§4.4) + 3×3 anchor; copies cels with offset, clipping; budget pre-check (§6.2). One undo step (stores old cels, deflated, §6.4). |
| Photo pixelate (`common.import_photos`) | `ImageDecoder` (app side, size-capped per 00 §8.3) → engine receives `IntArray` ARGB at target size (longest side = a slider stop within the parent range; aspect ratio kept) computed by **area averaging** from a ≤ 1024 px pre-scale (≤ 2048 px when target is 512); palette match in **OKLab** (nearest), optional 4×4 ordered dither; alpha < 50 % → index 0. |

### 6.4 Undo/redo
- Command log in the engine (`UndoStack`), each entry one user action:
  - `PixelPatch(celKey, indices: IntArray, before: ByteArray, after: ByteArray)` — built from the stroke's dirty
    pixel set (diff only). Bucket/large edits fall back to `CelSnapshot(celKey, before: ByteArray?, after)` when
    the patch would exceed 50 % of the cel.
  - Structural: `AddFrame`, `DeleteFrame(frame, cels)`, `MoveFrame`, `AddLayer`, `DeleteLayer(layer, cels)`,
    `MoveLayer`, `MergeDown(before cels)`, `ResizeCanvas(old doc snapshot)`, `PaletteChange(old, new, remap?)`,
    `SetFps`, `SetHold`.
- Patch encoding: `indices` is a sorted run-length list of changed positions (start, length) rather than one int
  per pixel, so a 512-wide row fill costs a few bytes of positions. `CelSnapshot` payloads > 16 KiB are stored
  **deflated** (`Deflater` level 1; indexed pixel art typically compresses 10–100×), so even 512² snapshots usually
  cost < 30 KiB.
- Caps: **200 steps** and a payload budget of **16 MiB for canvases ≤ 128, 32 MiB for 256/512** (measured on the
  stored, compressed payload), oldest evicted first. On `onTrimMemory(TRIM_MEMORY_RUNNING_LOW)` or higher, history
  is trimmed to the newest 20 steps. Undo history is **in-memory only**
  (not persisted) but survives configuration changes via the ViewModel; after process death the doc reloads from
  autosave with an empty history (acceptable; documented).
- Undo/redo of an action on another frame/layer switches the UI to that frame/layer so the kid sees the change.

### 6.5 Rendering (app, Compose)
- A single `Canvas` composable. State read **in the draw phase only**: a `renderGeneration: Long` (snapshot state)
  bumped after each engine change; no recomposition per pixel.
- The compositor writes into a reused `IntArray`; the app copies **only the dirty rect** into a reused mutable
  `Bitmap` (`ARGB_8888`, w×h, ≤ 1 MiB at 512²) via `setPixels(pixels, offset, stride = w, x, y, rw, rh)` — never a
  full-image upload per stroke step — and draws it with
  `drawImage(image, srcOffset, srcSize, dstOffset, dstSize, filterQuality = FilterQuality.None)`, with `srcOffset/
  srcSize` clipped to the **visible viewport** so a zoomed-in 512² canvas only samples what's on screen.
  **`FilterQuality.None` is required** — disabling anti-aliasing alone doesn't give nearest-neighbour.
- **Scale**: drawable zooms are integers `scale ∈ {1, 2, 3, …}` device px per canvas pixel. If the canvas cannot fit
  at scale 1 (e.g. 512² in a small or landscape phone window) the "fit" view uses an **overview scale** `1/2, 1/3,
  1/4` (nearest sampling, so thin lines may visually drop — acceptable for overview) and painting is disabled
  (§5.2). Fit = largest such scale where the canvas fits. Pinch updates a continuous scale during the gesture but
  rendering always uses the nearest allowed scale; on release it animates (spring) to it. Pan offset is rounded to
  whole device pixels. Max zoom: pixel = 96 dp. "Comfortable" zoom ≈ 12 dp per canvas pixel (integer-rounded).
- **Mini-map navigator** (Base, automatic): when the canvas is larger than the viewport at the current zoom, a
  small thumbnail (≤ 96 dp, top-end corner of the canvas area, opposite the tool rail) shows the whole frame plus a
  viewport rectangle; tap or drag on it to jump. It reuses the gallery-thumbnail downscale (refreshed at most every
  500 ms while drawing) and is not composed when the canvas fits.
- **Layers of the draw pass** (in order): transparency checkerboard (an 8×8 two-tone `ImageShader` with `TileMode.Repeated`,
  aligned to canvas pixels, `FilterQuality.None`) → onion skin (prev/next composited into separate small bitmaps,
  drawn with alpha) → document image → overlay (shape preview, stamp preview, selection marching-ants in
  alternating 2-pixel dashes, mirror axis line, floating selection) → grid → template lock badge → mini-map.
- **Grid pass:** minor lines (1 per canvas pixel boundary, 1-px hairlines, `outlineVariant` at 40 %) when a canvas
  pixel ≥ 8 device px; **major lines** every 16 canvas pixels (`outlineVariant` at 70 %) for canvases ≥ 64 when a
  canvas pixel ≥ 3 device px. Only lines inside the visible viewport are drawn (≤ a few hundred `drawLine`s per
  frame at any size), batched into one `Path` per weight and cached until zoom/pan changes.
- **Bead view** (`pixel.bead_view`, Q1 decided): draw each non-transparent pixel as a rounded square/circle of its
  colour — only offered for canvases ≤ 64×64 (performance); the switch is not composed for larger canvases;
  export ignores it.
- Gallery thumbnails: rendered to ≤ 256 px longest side and stored in `filesDir/thumbs/` (00 §8.1). Canvases ≤ 256
  use integer nearest-neighbour upscale (drawn with `FilterQuality.None`); **512² canvases use a 2×2 box-filter
  downscale** (nearest would drop pixels), drawn with `FilterQuality.Low`.

### 6.6 Gesture pipeline (app)
`Modifier.pointerInput` with a custom arbiter implementing §5.2: tracks pointer count, provisional window,
movement thresholds (in canvas pixels), `PointerEventType` + `isConsumed`, and cancellation (`changes.any {
it.isCanceled }` / interop `FLAG_CANCELED` via `pointerInteropFilter` where needed). Maps screen → canvas with the
current integer transform. Emits `StrokeBegin/StrokeTo/StrokeEnd/StrokeCancel` and `Transform(zoom, pan)` events
to the ViewModel, which calls the engine. Unit-test the arbiter with synthetic pointer sequences.

### 6.7 Document format `.cdpx` (versioned ZIP — both working and interchange format, 00 §8.2 amended)
```
manifest.json        { "format":"catdad.pixelpad", "formatVersion":1, "minReaderVersion":1, "app":"1.0.0",
                       "created":..., "modified":..., "width":32, "height":32, "fps":6,
                       "palette":{ "name":"CatDad 16", "colors":["#00000000","#FF1B1B2F", ...] },
                       "layers":[{"id":1,"name":"Lines","icon":"pencil","visible":true,"locked":true,"kind":"TEMPLATE_LINES"}, ...],
                       "frames":[{"id":1,"hold":1}, ...],
                       "cels":[{"frame":1,"layer":2,"file":"cels/1_2.bin"}, ...],
                       "origin":{"template":"cat_face_v1"} }      // optional
cels/<frame>_<layer>.bin   raw w*h bytes (indices), ZIP-deflated
```
- Written via 00 §8.4 atomic write (+ `.bak`). At 512² a full save rewrites ≤ 64 MiB of raw cels; to keep autosave
  cheap, the writer **reuses unchanged cel entries** by copying their already-compressed bytes from the previous
  file (`ZipFile` raw copy of entries whose cel isn't dirty), so a typical autosave only deflates the dirty cels.
- Reader validates (all **before** allocating): `format`, `formatVersion` (migrate / refuse unknown majors),
  `1 ≤ w,h ≤ 512`, ≤ 64 frames, ≤ 8 layers, `frames × layers ≤ maxCelSlots(w, h)` (§6.2), palette 1..256, every
  cel file length == w·h, every index < palette size (out-of-range → clamp to 0 and log to diagnostics), unique ids,
  referential integrity.
- **ZIP limits** (narrows 00 §8.3 for this format): ≤ 600 entries; `manifest.json` ≤ **256 KiB** uncompressed
  (a 64-frame × 8-layer doc lists 512 cel entries + 256 palette colours ≈ 30–40 KiB); **each cel entry ≤ w·h bytes
  uncompressed** (≤ 256 KiB at 512²), enforced while inflating with an exact output cap — stop and refuse the
  moment output exceeds it; total uncompressed ≤ 64 MiB + 256 KiB. **No compression-ratio cap for cel entries**:
  blank or flat-colour cels legitimately compress > 1000:1, and the exact per-entry output cap already bounds a
  zip bomb (this replaces the generic ratio rule of 00 §8.3 for `.cdpx` only). Unknown entries are ignored without
  inflating them.
- Room 3 index (`creations` table, 00 §8.1) + `pixel_meta` columns: `width`, `height`, `frameCount`,
  `layerCount`, `paletteName`, `templateId`, `viewZoom`, `viewCenterX`, `viewCenterY`.

### 6.8 Export codecs (engine, in-house, no third-party libraries)
**Common:** export scale `k = clamp(target / max(w, h), 1, 32)`, integer, then additionally capped so the output
is **≤ 4096 px per side**: `k ≤ floor(4096 / max(w, h))` (so a 512² canvas exports at k ∈ {1, 2}: Standard → 512 px,
Large → 1024 px). Pixels replicated `k×k`. Background white → index 0 rendered as `#FFFFFF`; transparent → keep
alpha. **All encoders stream row by row** from indexed cels (scaling on the fly), so no full-size ARGB bitmap of the
output is ever allocated.

| Format | Implementation |
|---|---|
| **Still PNG** | Engine `PngWriter` (indexed, streamed) for every still PNG. *(Changed from the `Bitmap.createScaledBitmap(filter=false)` path: at 4096² that path would allocate a 64 MiB ARGB bitmap.)* |
| **Engine PNG writer** (`PngWriter`) | Used for still PNG, APNG and sprite sheets. Writes signature, `IHDR` (colour type **3 indexed**, bit depth 8), `PLTE` (palette RGB), `tRNS` (alpha of index 0 = 0, others 255) when transparent, `IDAT` (zlib via `Deflater(9)`, filter byte 0 per row — or adaptive filter "None/Sub" chosen per row by minimal sum), `IEND`. CRC32 over type+data. Rows are generated and deflated one at a time. |
| **APNG** | `PngWriter` + `acTL` (num_frames, num_plays = 0 loop forever) before the first `IDAT`; per frame `fcTL` (sequence_number, width, height, x/y offset 0, `delay_num = hold`, `delay_den = fps`, `dispose_op = 0 NONE`, `blend_op = 0 SOURCE`); frame 0 data in `IDAT`, frames ≥ 1 in `fdAT` (sequence_number + data). **Sequence numbers are shared across `fcTL` and `fdAT`, starting at 0, no gaps.** Do **not** build APNG from `Bitmap.compress` output: Skia may choose a different colour type per frame (e.g. RGB vs RGBA), making IDAT streams incompatible. |
| **GIF89a** | Header `GIF89a`; Logical Screen Descriptor (w·k, h·k, global colour table flag, size `n` with `2^(n+1) ≥ paletteSize`, padded); Global Colour Table; **NETSCAPE2.0** application extension (`21 FF 0B "NETSCAPE2.0" 03 01 <loop u16 LE = 0> 00`) for infinite loop; per frame **Graphic Control Extension** (`21 F9 04 <packed: disposal=2 (restore to bg) <<2 | transparentFlag> <delay u16 LE in 1/100 s = round(100·hold/fps)> <transparentIndex=0> 00`) then Image Descriptor (`2C`, full canvas, no local table) and **LZW** image data: min code size = max(2, bitsNeeded), clear code first, code width grows 3..12 bits, emit clear and reset when the table reaches 4096, end-of-information code, packed LSB-first into ≤ 255-byte sub-blocks, `00` terminator; trailer `3B`. Note: GIF delays < 2 cs are clamped by many viewers — enforce ≥ 2 cs (max fps 12 ⇒ 8 cs, fine). |
| **Sprite sheet** | One indexed PNG via `PngWriter`: columns = ⌈√n⌉, rows = ⌈n/cols⌉, 1-px transparent gutter optional (off). Sheet must be ≤ 4096 px per side: `k` is reduced (down to 1) until it fits; if it still doesn't fit at k = 1 (e.g. 64 frames of 512²), the option shows "Too big for one sheet — try Animation instead" and nothing is written. Optional `frames.json` `{ frameWidth, frameHeight, count, fps, holds[] }` zipped with it when sharing. |
| **`.aseprite` export** | Header (128 B: file size, magic `0xA5E0`, frames, w, h, colour depth **8** (indexed), flags, transparent index 0, number of colours, pixel ratio 1:1); per frame: frame header (16 B: bytes, magic `0xF1FA`, old-chunk count, duration ms = `1000·hold/fps`, new chunk count); frame 0 carries Layer chunks (`0x2004`, one per layer, visible/locked flags, name) and the new Palette chunk (`0x2019`); Cel chunks (`0x2005`, type **2 = compressed image**, zlib) for non-empty cels. Exact field layouts per the public spec (`docs/ase-file-specs.md` in the aseprite repo) — re-verify field order at implementation time. |

**Animation size budget (GIF/APNG):** `frames × outW × outH ≤ 64 Mpx` (e.g. 64 frames at 1024², or 256 frames-worth
of 512²). Over budget → `k` is reduced first; if still over at k = 1, export is refused with a friendly message. Frames
are encoded and written one at a time (streaming), never all held scaled in memory.

GIF/APNG/sheet export runs on `Dispatchers.Default` behind a kid-friendly progress animation (a generic pixel-cat
"loading" bar — **not** the studio mascot, §2.1.5), cancellable via `ensureActive()` between frames and rows.

### 6.9 `.aseprite` / `.ase` import (untrusted input — see §8)
Supported: colour depth **8 (indexed)** and **32 (RGBA)**; 16 (greyscale) converted; cel types 0 (raw), 1
(linked → copy), 2 (zlib compressed); chunks: layer `0x2004` (normal layers only; group layers flattened into
children; tilemap layers ignored), cel `0x2005`, palette `0x2019` (and old `0x0004`/`0x0011` if no new palette),
frame durations. Ignored safely: tags `0x2018`, user data `0x2020`, slices `0x2022`, tilesets `0x2023`, colour
profile `0x2007`, cel extra `0x2006`, unknown types (skipped by size). RGBA docs: if ≤ 255 distinct opaque colours
→ build palette exactly; else quantise to 64 colours (median cut in OKLab) and tell the kid "We simplified the
colours". Docs whose longest side exceeds the parent's allowed `maxSize` (§4.4; hard limit 512) → refuse with a
friendly message (no automatic downscale in v1). Docs whose frames × layers exceed the cel-data budget (§6.2) →
refuse. RGBA cels are converted to indices **one cel at a time** (colour histogram built in a streaming first pass),
so at most one decoded RGBA cel (≤ 1 MiB at 512²) is held at once.

---

## 7. Manifest & permissions

| Item | Value |
|---|---|
| **Allowed permissions** | **None.** (Every permission in 00 §9.1 is forbidden; MediaStore insert, Photo Picker, SAF and share need none.) `VIBRATE` is **not** declared: PixelPad uses only Compose `LocalHapticFeedback`, never `Vibrator` (§5.5). If a later change uses `Vibrator` directly, add `VIBRATE` per 00 §9.1. |
| Activities | `MainActivity` — `exported="true"` with `MAIN/LAUNCHER` only; `launchMode="singleTask"`; resizable; no `screenOrientation`. No other exported component. |
| `<application>` | `android:intentMatchingFlags="enforceIntentFilter"`, `allowBackup="true"`, `dataExtractionRules="@xml/data_extraction_rules"`, `fullBackupContent` equivalent, `localeConfig`, no `usesCleartextTraffic`, no `networkSecurityConfig`. |
| FileProvider | `androidx.core.content.FileProvider`, `exported="false"`, `grantUriPermissions="true"`, paths: `<cache-path name="share" path="share/"/>` only. |
| `<queries>` | **None declared by PixelPad.** The TTS-service query needed for spoken labels lives in the `:core:speech` library manifest (merged automatically). Photo Picker via `PickVisualMedia`, SAF and chooser intents resolve without visibility (verify at implementation). |
| Backup rules | Per 00 §8.8: include `files/creations/`, `files/thumbs/`, `databases/creations.db*`, `datastore/features.pb`, `datastore/pixelpad_settings.pb` (size range etc.); exclude `no_backup/` (parental), `cache/`, diagnostics. Same for `<device-transfer>`. |
| Memory | Worst case ≈ 100 MiB app data at 512² (§6.2). Declare a memory budget via `<memory-budget>` / `MemoryBudgetManager` on 37.2+ (element/attribute names UNCONFIRMED — verify against the 37.2 reference at implementation); in `onTrimMemory` drop onion/thumbnail/mini-map caches first, then trim undo history (§6.4). |
| Share temp files | `cacheDir/share/`: files older than 10 min are deleted on the next `onStart`; the whole folder is cleared on cold start. **Never** deleted on return from the share sheet (receivers often read the URI later). |

---

## 8. Security & privacy (maps to 00 §8.3 and §9)

### 8.1 Threat model
| Asset / entry point | Threat | Mitigation |
|---|---|---|
| `.aseprite` import (SAF) | Malformed/malicious file: huge dimensions, lying chunk sizes, zlib bombs, deep recursion, integer overflow, OOM, infinite loops | §8.2 hardened parser. **Primary guards are the byte budgets and loop counters** (rules 1–9), which bound work deterministically. The 5 s `withTimeout` is only a backstop: timeouts are cooperative, so the reader calls `coroutineContext.ensureActive()` once per chunk and once per `Inflater.inflate` block, otherwise a CPU-bound loop would never observe cancellation. Any failure → typed `ImportError`, friendly kid message, details (error type + size only) to diagnostics. |
| `.cdpx` load (own files, but may be corrupted or restored from backup) | Corruption, version skew, zip-slip, zip-bomb | 00 §8.2/§8.3 validation (§6.7 limits); quarantine on failure. |
| Photo Picker import | Huge/odd images, decoder bugs | `ImageDecoder` with `setTargetSize` ≤ 1024 px longest side pre-scale, `ALLOCATOR_SOFTWARE`, reject > 100 MB; copy into app storage, drop URI immediately (00 §8.7). |
| Share / Save to Photos | Leaking more than intended; child sharing to strangers | Share goes through the per-use PIN gate unless the parent turned it off (00 §6.5); exports contain only pixels — no names, no EXIF, filenames `PixelPad_<timestamp>.png/.gif`. |
| SAF (`.aseprite` import/export) | Child browsing device files or writing to cloud providers through the system file picker | Only when `pixel.aseprite` is on (default off for all presets) **and** the parent enters the PIN for each import/export (per-action gate, 00 §6.5); writes only the doc; no persisted URI permission. |
| Very large canvases (512²) | Memory exhaustion via many frames/layers, huge exports | Cel-data budget (§6.2) checked before every structural op; export output cap 4096 px/side and 64 Mpx animation budget (§6.8); streaming encoders; `onTrimMemory` handling (§7). |
| Kid text input (layer names, palette names, hex field) | Platform text toolbar offering Share / web search / `PROCESS_TEXT` to other apps (ungated exit); keyboard learning | All kid text inputs use core `KidTextField` (restricted toolbar: Cut/Copy/Paste/Select all, plain-text paste, no content receiver, no personalised learning, autofill excluded — 00 §9.4). |
| Eye dropper (API 37) | Sampling other on-screen content | System-mediated, returns one colour, nothing stored except the chosen swatch. |
| Parent area | Kid bypass | 00 §6 unchanged. |

### 8.2 `.aseprite` parser hardening rules (engine `AseReader`)
1. Read through a bounded `ByteReader` over a **fully-buffered input capped at 32 MiB** (refuse larger files before
   reading; the SAF stream is copied with a counting limit). All reads bounds-checked; every length field validated
   against remaining bytes **before** allocation.
2. Header: magic `0xA5E0` required; `1 ≤ w,h ≤ min(512, parent maxSize)`; frames `1..64`; colour depth ∈ {8, 16, 32};
   header file-size field must equal actual length (± tolerance 0) else refuse. `frames × layers` (after rule 4) must
   fit the cel-data budget (§6.2).
3. Frames: magic `0xF1FA`; frame byte count ≤ remaining; chunk count: use new count if non-zero else old;
   **≤ 1024 chunks per frame**; each chunk size ≥ 6 and ≤ remaining frame bytes; unknown chunk types skipped by
   size; a chunk that would not advance the cursor → refuse (no infinite loop).
4. Layers ≤ 8 normal layers after flattening groups (child level ≤ 8 deep, iterative, no recursion); more → refuse.
5. Cels: position/size validated (cel may extend outside canvas → clip); cel `w*h ≤ 512*512`;
   **zlib via `Inflater` with an exact output cap = `w*h*bytesPerPixel`** (≤ 1 MiB for a 512² RGBA cel), stop and
   refuse if more output is produced or input ends early; compressed input cap 4 MiB per cel; `ensureActive()` per
   inflate block; linked cel must reference an earlier frame (no forward/self links, no chains).
6. Palette: entries ≤ 256; index range checks; names ignored (never displayed raw beyond 32 chars, stripped of
   control/bidi characters if shown as layer names).
7. Strings (layer names) length-prefixed ≤ 64 bytes, decoded as UTF-8 with replacement, sanitised.
8. Arithmetic with `Math.multiplyExact`/`addExact` (overflow → refuse).
9. Total decoded **index** bytes across all cels ≤ 64 MiB (the cel-data budget); RGBA cels converted one at a time
   (§6.9), so peak transient RGBA memory ≤ 1 MiB.
10. Loop counters: ≤ 64 frames × 1024 chunks visited in total; any chunk/inflate loop also calls `ensureActive()`.

### 8.3 Other
- Engine module has **no I/O of its own beyond streams handed in**, no reflection, no dynamic class loading, no
  network classes (enforced by 00 §9.6 dependency deny-list + a unit test that scans the engine classpath for
  `java.net.Socket`/`HttpURLConnection` references).
- No logging of document contents or layer/palette names; diagnostics log only error type + file size (exception
  messages dropped, 00 §9.3).
- Spoken labels go through core `SpeechEngine` (offline voices only, system TTS engines only); PixelPad does not talk
  to `TextToSpeech` directly.

---

## 9. Testing plan (adds to 00 §10)

| Area | Tests |
|---|---|
| Algorithms (engine, JVM) | Bresenham all octants & single points; midpoint ellipse goldens for every bbox 1..32 (ASCII-art fixtures); bucket fill on mazes, spirals, whole-canvas, transparent regions, merged-vs-active-layer semantics, template walls — **at 16², 128² and 512²** (512² worst-case spiral and checkerboard); mirror dedupe; shift clamping; dither patterns; select/move/flip/rotate; resize with each anchor and between every pair of stops. |
| Size range & budget | Slider composes only stops in `min..max`; `min == max` ⇒ no slider node and size-picker screen skipped; preset application sets min/max/default; editing ⇒ Custom; existing doc > `maxSize` still opens/edits; `DocLimits` table (§6.2) for every stop; add-frame/add-layer/resize/import refused atomically at the budget edge (doc byte-identical after refusal). |
| Undo | Property test: random sequence of 500 operations, then undo-all → byte-identical to start; redo-all → identical to end; memory cap eviction (both 16 MiB and 32 MiB tiers); 512² bucket-fill snapshot stored deflated < 64 KiB for flat-colour art; trim-on-`onTrimMemory` keeps 20 steps. |
| Codecs — goldens | `.cdpx` round-trip identity, including a **maximum-size fixture** (64 frames × 8 layers at 128², and 32 frames × 8 layers at 512², 256-colour palette) — written, re-read, byte-identical; manifest ≤ 256 KiB; per-cel entry cap enforced; raw-copy of unchanged entries on re-save verified; **GIF**: byte-exact goldens for fixed fixtures + decode with `javax.imageio` (JVM) and `ImageDecoder`/`AnimatedImageDrawable` (instrumented) — compare every frame pixel-exactly and check delays, loop count, transparency; **APNG**: chunk-structure validator test (signature, `acTL` before `IDAT`, `fcTL`/`fdAT` sequence numbers contiguous from 0, CRCs valid, dims), first frame decoded by `javax.imageio` equals frame 0, all frames decoded by `ImageDecoder` on device; **PNG** indexed writer decoded by `javax.imageio` pixel-exact; sprite sheet layout; **`.aseprite`**: round-trip export → import identity; import fixtures created with Aseprite/LibreSprite by the owner (8-bit, 32-bit, linked cels, groups) — fixtures checked into `testdata/` with their licences. |
| Import fuzzing | Seeded mutation harness (bit flips, byte insert/delete, truncation, length-field inflation to `0x7FFFFFFF`, chunk-count inflation, zlib bombs, cyclic links) over the fixture corpus (incl. 512² fixtures): **10 000 iterations per CI run** for `.aseprite` and `.cdpx`; assert only `ImportError` results, wall time < 5 s each, peak allocation under cap (counting allocator wrapper in the reader), **and that cancellation is observed**: a test cancels the import job mid-inflate of a 4 MiB compressed cel and asserts the reader stops within one inflate block (proves `ensureActive()` placement). Optional local deep fuzz with Jazzer (Apache-2.0) — test-only dependency. |
| Gesture arbiter | Synthetic pointer sequences: provisional discard, late-second-finger rollback, pinch never paints, lift-one-finger no paint, cancel rollback, long-press eyedropper vs single pixel; two/three-finger taps undo/redo only with `pixel.gesture_shortcuts` on; overview scale (< 1) never paints and tap zooms in. |
| Flag matrix (00 §5.2 rule 7) | For every `pixel.*` key: off → no node with tag `feature:<id>` on Gallery, Size picker, Editor (all panels), Export sheet; related gestures inert (e.g. two-finger tap does nothing when `pixel.gesture_shortcuts` off); docs created with the feature on still open and render (e.g. 64-frame doc opens on frame 1 with animation off; 4-layer doc edits top unlocked layer with layers off; doc whose layers are all hidden/locked gets a new top layer when layers are off). `common.import_photos` off ⇒ no "Photo → pixels" entry. `pixel.aseprite` on ⇒ PIN pad shown before every SAF intent (test asserts no SAF intent fires without a successful PIN). |
| Rendering | Dirty-rect upload test: a single pencil step on 512² calls `setPixels` with a rect ≤ 2×2 (spy); viewport-clipped `drawImage`; grid draws only visible lines; mini-map composed only when the canvas exceeds the viewport; bead switch absent for canvases > 64. |
| Screenshots (00 §10.1 matrix) | Gallery, size picker (full range, narrowed range, single-stop = skipped), editor (Little 16×16, Big Kid 64×64 with layers + frames, 512² zoomed with mini-map + major grid), export sheet, player, parent PixelPad section incl. range slider; + bead view. |
| Macrobench | Cold start; open 128×128×64-frame doc; open 512²×32-frame×8-layer doc; continuous scribble at 32² and 512² (frame timing); pinch zoom at 512²; bucket fill worst case at 512²; GIF export of 64 frames at 512 px; GIF export of 32 frames of a 512² canvas at k = 2. |
| Security | 00 §9.6 checks; engine no-network classpath test; zip-slip/zip-bomb `.cdpx` fixtures. |

---

## 10. Work packages

Model policy (00 §12, `docs/agents/SUBAGENT-BRIEFING.md`): **Opus 5.5 · max** for complex/risky work; **Fable 5.2**
with the effort shown for simpler UI work. Every WP brief must include the subagent briefing doc. All WPs depend
on suite milestone **M0** (core modules) unless noted.

| WP | Scope | Depends on | Acceptance criteria | Model / effort |
|---|---|---|---|---|
| **WP-P01** Engine scaffold & model | `:pixelpad:engine` JVM module (applies `catdad.jvm.library`), `PixelDocument` (1..512), `Palette`, `Cel`, layers/frames ops, **`DocLimits` cel-data budget (§6.2)**, `Compositor` with dirty rects + merged-index buffer, CatDad 16 + bonus palettes as data. | M0 | Unit tests for model invariants, budget table for every stop, compositing; no Android imports (build check); classpath no-network test; deny-list check runs on the JVM module. | Opus 5.5 · max |
| **WP-P02** Drawing algorithms | Pencil/eraser (Bresenham + stroke bitset), bucket (scanline, merged sampling, visited bitset), line/rect/ellipse, mirror, shift, dither, eyedropper, select/move/flip/rotate, stamp placement, resize canvas (engine side, budget pre-check). | P01 | §9 algorithm goldens pass at 16²/128²/512²; fill on 512² worst case < 15 ms on JVM. | Opus 5.5 · max |
| **WP-P03** Undo/redo | `UndoStack`, run-length patch / deflated snapshot / structural commands, size-tiered caps, trim on memory pressure, frame/layer focus on undo. | P01, P02 | Property test (500 random ops) passes at 32² and 512²; cap eviction tests for both tiers. | Opus 5.5 · max |
| **WP-P04** `.cdpx` format & repository | Codec + validation (§6.7 limits: per-cel ≤ w·h, manifest ≤ 256 KiB, no ratio cap) + migrations scaffold; raw-copy of unchanged entries on save; app repository with atomic save, `.bak`, quarantine, Room 3 index (`pixel_meta` incl. view state), thumbnails (box-filter for 512²). | P01, M0 `:core:storage` | Round-trip identity incl. max-size fixtures; corrupt/zip-slip/zip-bomb fixtures quarantined; autosave on stop verified in instrumented test; 512² autosave of one dirty cel < 50 ms. | Opus 5.5 · max |
| **WP-P05** Canvas renderer & gesture arbiter | Compose canvas: integer + overview scales, pixel-snapped pan, dirty-rect `setPixels`, viewport-clipped draw, checkerboard, onion, overlay, minor/major grid (visible lines only), **mini-map navigator**, draw-phase-only invalidation; §5.2 arbiter incl. drawable-zoom rule and **`pixel.gesture_shortcuts`** tap branch (flag-gated). | P01–P03 | Arbiter tests pass; rendering tests (§9); no recomposition per stroke (recomposition counter test); jank < 1 % in scribble macrobench at 32² and 512². | Opus 5.5 · max |
| **WP-P06** Editor screen & toolbars | Editor UI per preset (§5.1), palette strip, tool state, adaptive layouts (§3.3), left-handed mirror, back = autosave, celebration, "picture is full" dialog. Feature gating for every tool. | P05, M0 designsystem/features | Screenshot suite for editor; flag-matrix tests for tool keys; works in all window sizes/orientations. | Fable 5.2 · high |
| **WP-P07** Gallery, size picker, templates & stamps | Gallery grid, action sheet, **size slider component** (stops, live preview, −/+ buttons, single-stop skip) used by the size picker, **Resize canvas sheet** (`pixel.resize_canvas`, slider + anchor picker) and the parent range editor; template + stamp catalogs (bundled assets + loader + validation; generic cats only, no studio mascot); parent PixelPad section (§4.3/§4.4) incl. range setting + preset mapping. | P04, P06 | Size-range tests (§9); flag-matrix tests for `pixel.templates/stamps/resize_canvas`; assets validated at build time (dims, palette indices). | Fable 5.2 · high |
| **WP-P08** Animation | Frames strip, add/dup/delete/reorder (budget-aware), player overlay, onion skin toggle, fps dial + holds; off-behaviour (open on frame 1). | P05, P06 | Flag-matrix for animation keys; multi-frame doc with animation off edits frame 1 only (test); add-frame refused cleanly at the 512² budget edge. | Fable 5.2 · high |
| **WP-P09a** Export codecs (engine) | Streaming indexed `PngWriter`, GIF89a encoder (LZW), APNG writer, sprite-sheet writer; output caps (4096 px/side, 64 Mpx animation budget, sheet fit rule); cancellation via `ensureActive()`. | P01 | All codec golden & decoder-cross-check tests (§9); peak memory for a 4096² PNG export < 24 MiB (no full ARGB bitmap). | Opus 5.5 · max |
| **WP-P09b** Export flows & UI | Export sheet, still/animated save to MediaStore (PNG/GIF/APNG), FileProvider share via the per-use PIN gate (unless parent turned it off), share temp-file cleanup rule (§7), progress UI + cancel. | P04, P07, P09a, M0 storage/parental | Flag-matrix for export options; instrumented MediaStore + share tests; exported files open in Google Photos (manual check list). | Fable 5.2 · high |
| **WP-P10** `.aseprite` import/export | `AseReader` (hardened, §8.2, 512² caps, `ensureActive()`), `AseWriter`, streaming RGBA→palette conversion, SAF flows behind `pixel.aseprite` **with the per-action parent PIN before every SAF intent**. | P01, P04, P09a (zlib helpers shared) | Round-trip identity; owner-provided fixtures import correctly; fuzz harness 10k iterations clean incl. cancellation test; no SAF intent without PIN (test). | Opus 5.5 · max |
| **WP-P11** Palettes | Palette switcher (swap vs match remap), palette editor (HSV/hex via `KidTextField`, add from canvas, custom palettes), Android 17 eye dropper with SDK check. | P06 | Flag-matrix for palette keys; remap undoable; eye dropper path guarded and tested on API 36 (absent) and 37. | Fable 5.2 · high |
| **WP-P12** Photo pixelate | `ImageDecoder` import (00 §8.7) behind `common.import_photos`, size choice via the slider within the parent range, area-average downscale, OKLab matching, ordered dither, new-doc flow. | P01, P06, P07 | Fixtures produce expected palette indices; oversized/odd images rejected safely; entry absent when `common.import_photos` off. | Opus 5.5 · max |
| **WP-P13** Sound, speech & haptics | Note mapping, clip set, rate limiting, mute integration, spoken labels via core `SpeechEngine`, `LocalHapticFeedback` mapping. | P06, M0 `:core:speech` | Mute or `common.sounds` off ⇒ zero `SoundPool.play` calls and no TTS init (test doubles); haptics obey `common.haptics`; no `Vibrator` usage (lint/grep check). | Fable 5.2 · medium |
| **WP-P15** View extras | `pixel.bead_view` renderer (≤ 64² only) + kid switch, `pixel.grid_toggle` button, layer rename via `KidTextField`. | P05, P06 | Flag-matrix tests for `pixel.bead_view` / `pixel.grid_toggle`; bead switch not composed > 64²; screenshot tests. | Fable 5.2 · medium |
| **WP-P14** Perf & polish | Baseline/startup profiles, macrobenchmarks (incl. 512² scenarios), full screenshot matrix, accessibility pass (TalkBack labels for tools/swatches/frames/slider stops). | All | §11 budgets met; accessibility scanner clean. | Fable 5.2 · high |

Parallelism: P02/P04/P09a can run in parallel after P01; P10 after P09a; P07/P08/P11/P13/P15 in parallel after P06;
P09b after P07 and P09a; P12 after P07.

---

## 11. Performance budgets (mid-range 2024 device, release; extends 00 §10.2)
| Metric | Budget |
|---|---|
| Cold start to gallery first frame | ≤ 600 ms |
| Touch → pixel visible | ≤ 1 frame after the input event is delivered (engine op + dirty upload < 2 ms) |
| Composite 128×128 × 8 layers (full) | < 1 ms |
| Composite 512×512 × 8 layers (full; only on open/frame switch/visibility change) | < 6 ms |
| Bucket fill 128×128 worst case | < 5 ms |
| Bucket fill 512×512 worst case (background) | < 25 ms on device |
| Pencil step + dirty upload at 512² | < 2 ms (same as small canvases) |
| Open largest doc (128×128, 64 frames, 8 layers) | < 300 ms |
| Open largest 512² doc (32 frames × 8 layers) | < 1.2 s (progress shown after 300 ms) |
| Save (autosave) typical / largest | < 30 ms / < 200 ms at ≤ 128²; 512²: < 50 ms for one dirty cel, < 2 s full rewrite (off main thread) |
| GIF export 64 frames @ 512 px | < 3 s (background, cancellable) |
| GIF export at the 64 Mpx budget (e.g. 64 × 1024²) | < 12 s (background, cancellable) |
| Memory steady (largest ≤ 128² doc open) | < 150 MB PSS |
| Memory steady (largest 512² doc open) | < 260 MB PSS |
| Idle CPU (gallery/editor, no interaction) | ~0 (no running animations; player only while visible) |

---

## 12. Risks, mitigations, out of scope

### 12.1 Risks
| Risk | Mitigation |
|---|---|
| 32×32 pixels too small for 4-year-olds on phones | 16×16 default for Little (Q2); zoom clamp; UI-size setting; tablets recommended in store listing. |
| Pinch gestures causing stray pixels (frustration) | §5.2 provisional/rollback arbiter with dedicated tests. |
| `.aseprite` spec drift / incompatibility | Version-check header; ignore unknown chunks; owner-supplied fixtures from current Aseprite/LibreSprite; feature default off. |
| Trademark concerns (palette or tool names) | Own palette names only; `.aseprite` mentioned nominatively (Q6). |
| APNG from `Bitmap.compress` mismatched colour types | In-house indexed `PngWriter` (§6.8). |
| GIF viewer quirks (delays, disposal) | ≥ 2 cs delays, disposal 2, full-frame images; cross-decode tests. |
| Large animated exports filling the Photos app | Export size default 512 px; parent can switch to 1024. |
| Compose canvas jank on low-end tablets | Draw-phase-only invalidation, dirty-rect uploads, integer scaling, macrobench gate. |
| 256²/512² canvases overwhelming kids (tiny pixels, endless zooming) or the device (memory) | Never in a preset range — parent opt-in only (§4.4); comfortable-zoom default + mini-map; cel-data budget, streaming export, size-tiered undo; macrobench at 512². |
| Low-RAM devices at 512² | If `ActivityManager.isLowRamDevice()` or memory class < 256 MiB, the parent panel shows 512 as "may be slow on this device" (still allowed); budgets tested on the low end of the device matrix. |

### 12.2 Out of scope for v1 / future ideas
- Partial alpha / layer opacity / blend modes; tilemaps & tilesets; palette cycling animation; animation tags.
- Timelapse replay of drawing; per-frame sounds; "pixel music" sequencer.
- Animated WebP export (needs libwebp/NDK — revisit later).
- Import of GIF/APNG as frames (could reuse decoders later; untrusted-input work required).
- Canvases > 512, non-square new-document sizes from the slider, and canvas sizes per frame.
- Sharing to other CatDad Jr apps (e.g. PixelPad sprite as a Launcher icon) — needs a signature-protected
  cross-app channel; revisit with the suite PIN question in README.
- Sprite-stacking / pseudo-3D.

# CatDadSketchPad — App Spec

**App:** CatDad SketchPad (`studio.catdad.jr.sketchpad`, launcher label "SketchPad") · **Spec date:** 2026-12-07 · **Status:** Draft v1
**Builds on:** `00-shared-platform.md` (referred to as "00"). This document only adds or overrides; where it says "§x of 00", that section applies unchanged.

---

## 1. Summary & About tagline

A drawing and painting app for ages 4–9. A 4-year-old opens it and gets a blank page, big fat brushes, a rainbow of colours, a paint bucket, an eraser and a giant undo button. Nothing to read and nothing to break. As the child grows, a parent switches on magic brushes, layers, zoom, symmetry, shapes and so on. Each one appears in the UI only when it's switched on (§5 of 00).

- **About tagline** (`StudioAboutScreen.tagline`): **"Big brushes, bright colours, and a whole lot of mess (the good kind)."**
- **Signature colour:** Tangerine `#FF7A1A` (§7.1 of 00).
- **Store title:** CatDad SketchPad.

---

## 2. App-specific decisions & assumptions

| # | Decision / assumption | Rationale |
|---|---|---|
| D1 | **Raster painting app** with a **hybrid engine**. Jetpack Ink draws smooth brushes live with low latency. Every finished stroke is rasterised into tiled bitmap layers. | Kids expect a paint bucket, an eraser that "rubs out" and textured crayons. Ink is a vector stroke engine with no fill or blend compositing, so the document has to be raster. |
| D2 | **Default build uses Ink 1.0.0 stable only.** No 1.1-alpha API is needed for v1. The raster eraser replaces Ink's partial eraser, and our own AGSL dab engine replaces Ink custom `BrushFamily` textures. | Keeps the app on stable dependencies (§2 of 00). Any future 1.1 use goes behind `InkVersionFacade` (§6.2). |
| D3 | **Fixed document size, chosen at creation**: 2048×1536 (landscape) or 1536×2048 (portrait), matching the window's orientation when the page is created. Low-RAM devices get 1600×1200 / 1200×1600 (§6.4). | The document is never resampled on rotation or resize. The view letterboxes it instead (§6.3). |
| D4 | The **working copy is a directory bundle**; the OpenRaster-compatible **ZIP** is the interchange format, produced only for export and import, per 00 §8.2 (amended): rewriting a 12 MB-per-layer ZIP on every autosave is too slow, whereas per-layer atomic files make autosave incremental. | Performance and crash safety (§6.8). |
| D5 | **Undo is not persisted** across app restarts. Within a session: 50 steps, memory-capped. | Simpler. Kids rarely expect undo after reopening. Revisit in v2. |
| D6 | **Replay (timelapse)** needs a deterministic history log. Every random brush effect (glitter, chalk jitter) uses a per-stroke seed that is stored in the log. | Replay must reproduce the picture exactly. |
| D7 | **No in-app camera.** Photos come only through the Photo Picker (`common.import_photos`). | Matches the forbidden permissions in §9.1 of 00. |
| D8 | **OpenRaster export is a parent-area action**, not a kid feature flag. | It leaves the app through SAF, so it needs adult action (§6.5 of 00). |
| D9 | **No in-app art (stamps, coloring pages, papers, loaders, celebrations) depicts the studio cat mascot.** Generic cats are fine. | The owner keeps the mascot on the About screen only. |
| D10 | Every tool must be usable with **one finger and a tap**. Multi-finger gestures are only added by `sketch.zoom`. | Kid motor skills (§7.3 of 00). |
| D11 | **Shared core services, no per-app copies:** spoken labels use `SpeechEngine` from `:core:speech`; every kid text input (incl. `sketch.text`) uses `KidTextField` from `:core:designsystem` (restricted selection toolbar, no personalised IME learning, no autofill, plain-text paste). | One implementation of TTS safety and text-escape protection for the whole suite. |
| D12 | **Sound rule:** `common.sounds` and the kid mute govern sound effects *and* automatic speech (spoken labels on long-press, colour names). SketchPad has no explicitly-requested speech feature. | Matches 00 §5.4/§7.6 as amended. |

### 2.1 Owner decisions on the open questions (2026-12-07)

| # | Question | Decision |
|---|---|---|
| Q1 | Default paper look | **Decided: recommended default**: white with a subtle paper grain, drawn as a separate procedural paper layer and never baked into exports unless the parent chooses "include paper". |
| Q2 | Which brushes are in Base (always on)? | **Decided: recommended default**: Marker + Crayon + Paint. |
| Q3 | Base palette size | **Decided: 64 colours** (owner). 8 colour families × 8 tones, picked in two taps on phones and from a full 8×8 grid on large tablets. See §5.5. |
| Q4 | Fill animation | **Decided: recommended default**: ~250 ms radial "paint splash" wipe; instant under `common.calm_motion` or the system's "remove animations". |
| Q5 | Coloring-page art | **Researched — see `docs/licenses/art-sources.md`:** Openclipart + FreeSVG (CC0), optionally SuperColoring CC BY 4.0 items, all passed through cleanup + closed-region check; cats, cute dinosaurs and space pages likely drawn in-house/commissioned. Owner decides final picks or sources art. Target stays ~30 pages in 5 themes (animals, cats, vehicles, space, dinosaurs). Every asset gets a provenance entry in `docs/licenses/art.md`. |
| Q6 | Stamp set | **Researched — see `docs/licenses/art-sources.md`:** ~30 Microsoft Fluent Emoji (MIT, Flat SVG) + ~10 Kenney Animal Pack (CC0), Noto Emoji as fallback; emoji via allow-list. Owner decides final picks or sources art. Target stays ~40 mixed stamps (stars, hearts, animals incl. generic cats, food, vehicles, faces). No mascot (D9). |
| Q7 | Should "Clear page" exist for Little (4–5)? | **Decided: recommended default**: yes, with a big ✓/✗ confirm, and the clear is undoable. |
| Q8 | Drawing sound | **Decided: recommended default**: silent strokes; sounds on discrete actions only (§5.4). |

---

## 3. Core kid loop & screen map

```
          ┌──────────── Parent area (hold 2 s + PIN) ───────────┐
          │ presets · features · look & sound · creations ·      │
          │ export .ora · save all to Photos · security · About  │
          └──────────────────────────────────────────────────────┘
                 ▲ hold "Grown-ups"
┌────────────┐  tap "+"   ┌──────────────────┐  pick   ┌──────────────┐
│  Gallery   │──────────▶ │ New page sheet   │───────▶ │   Editor     │
│ (home)     │            │ (only if ≥1 of:  │         │              │
│ + card,    │◀───────────│ coloring pages,  │         │ draw · fill  │
│ thumbnails │   back     │ paper choices,   │         │ erase · undo │
└────────────┘            │ photo background)│         └──────┬───────┘
      ▲   tap thumbnail ──────────────────────────────────────┘│
      │                                                        │ "Done" ✓ or back
      └──────── celebration + thumbnail flies into gallery ◀───┘
                 (Replay ▶ on a thumbnail if sketch.replay)
```

- **Gallery (home).** The first card is a big "+". After it come the child's pictures, newest first, in a `LazyVerticalGrid` with adaptive columns (min cell 160 dp phone, 200 dp tablet). Tapping a picture opens it in the Editor.
  - **Picture actions:** long-press a thumbnail opens a `KidActionSheet` (a single row of big icon+word buttons, not a `KidDialog`). Each button is composed only when its flag is on: ▶ **Replay** (`sketch.replay`, history available) · 📷 **Save to Photos** (`common.save_to_gallery`) · 📤 **Share** (`common.share`; per-use PIN gate unless the parent turned it off, 00 §6.5) · 🗑 **Delete** (`common.delete`). If none is on, long-press does nothing.
  - Top bar: app title glyph, then the top-end cluster: theme button (if `common.kid_theme_picker`), mute button (§7.6 of 00), and the **"Grown-ups" hold button** (top-end corner, §6.1 of 00; never on the bottom gesture edge).
- **New page sheet.** Skipped entirely when there's nothing to choose: if `sketch.coloring_pages` and `sketch.paper_choices` are both off and `common.import_photos` is off, "+" opens a blank page straight away. Otherwise it's a bottom sheet (phone) or dialog (tablet) with big picture cards: Blank paper (and colours/textures if `sketch.paper_choices`), Coloring pages (category row, then page grid), and From a photo (if `common.import_photos`).
- **Editor.** See §5.1 for the layouts.
- **Leaving the Editor.**
  - "Done ✓" saves, shows the celebration (§5.4), and returns to the gallery with a shared-element thumbnail transition. Save to Photos / Share for the picture are then one long-press away in the gallery action sheet (above); the editor itself stays focused on drawing.
  - **System back** does exactly the same, minus the celebration. A predictive-back preview shows the gallery peeking. Work is never lost (§6.8).
  - An empty, untouched new page is discarded rather than saved.
- **Replay screen** (`sketch.replay`): full-screen player with ▶/⏸, a speed toggle (1×/2×/4×/8×) and a progress bar. It's read-only.

### 3.1 Layouts by window size (no orientation lock; §2.1 of 00)

| Window | Tools | Colours | Top bar |
|---|---|---|---|
| Compact portrait (phone) | Bottom tool rail (horizontal, scrollable if it overflows; inset by `mandatorySystemGestures`) | Family row + shade row above the tool rail (§5.5) | Back/Done, Undo, Redo, Mute |
| Compact landscape | Start-side vertical tool rail | End-side vertical colour column (family column + shade column, §5.5) | Floating Undo/Redo pill (top-centre); top-end cluster: Mute, Done |
| Medium/Expanded (tablet, unfolded) | Start-side vertical rail; secondary tools in a second column when there are more than 7 | End-side colour panel (family + shade columns; full 8×8 grid popover on Expanded, §5.5) | Same as compact landscape (Mute + Done top-end) |

- **Left-handed layout** (§7.3 of 00) swaps start and end for every rail and moves Undo/Redo to the opposite side.
- Rails never sit inside the system gesture insets. The canvas fills the remaining space with letterboxing (§6.3).

---

## 4. Features

### 4.1 Base (always on; cannot be disabled)
| Feature | Detail |
|---|---|
| Brushes: **Marker**, **Crayon**, **Paint** | Marker = Ink `StockBrushes.marker()`. Crayon = AGSL dab brush (wax grain). Paint = Ink `pressurePen`-family stroke with soft opacity build-up (no real wet mixing). |
| **3 brush sizes** | Small / Medium / Large, shown as big dots. Canvas pixels for a 2048 canvas: 8 / 24 / 56 px. |
| **Palette** | **64 curated colours**: 8 families × 8 tones (§5.5), each with a colour-blind family pattern and a spoken name on long-press (`KidColorSwatch`, §7.4 of 00). Defined in `SketchPalette.kt`. |
| **Fill bucket** | Tolerance 32/255, gap closing r = 2 px, edge dilation 1 px (§6.6). Radial-wipe reveal (Q4). |
| **Eraser** | Raster eraser using the same 3 sizes. A stylus eraser end switches to it automatically while that end is in use. |
| **Undo / Redo** | Always visible, big (`UndoRedoPair`). 50 steps (§6.7). |
| **Clear page** | Confirm dialog, then undoable. |
| **Save / Done** | Autosave plus an explicit Done with celebration. |
| **Save to Photos** | Via `common.save_to_gallery` (common flag; on by default). Exports the flattened PNG (paper included). |
| Palm rejection, hover brush preview (stylus), basic stylus support | Always on. Pressure *influence* is the advanced flag `sketch.stylus_pressure`. |

### 4.2 Advanced feature flags (`sketch.*`)
Defaults are listed as Little / Growing / Big Kid (L/G/B). The "Off-behaviour" column follows rule 4 in §5.2 of 00: data is never deleted. When a flag is turned off and its tool is selected, the tool falls back to **Marker** (rule 6 in §5.2 of 00).

| id | L/G/B | Adds | Off-behaviour | requires |
|---|---|---|---|---|
| `sketch.coloring_pages` | on/on/on | Coloring-page cards in the New page sheet. A line-art layer locked on top. Fill uses the line art as a barrier. | Sheet loses the Coloring section. Existing coloring pictures still show and edit normally (the line-art layer stays locked on top). | — |
| `sketch.paper_choices` | off/on/on | Paper colours (8) and textures (plain, grain, dots, lines, kraft) in the New page sheet | Section removed; new pages use the default paper (Q1). Existing papers render unchanged. | — |
| `sketch.stamps` | on/on/on | Stamp tool: tap to stamp one of ~40 bundled vector stamps. Size follows the brush size, with a small random tilt (seeded). | Tool removed. Stamps already placed are pixels and stay. | — |
| `sketch.magic_brushes` | off/on/on | Brushes: **Glitter, Rainbow, Chalk, Neon** (AGSL) | Brushes removed from the picker; existing strokes stay. | — |
| `sketch.watercolor` | off/off/on | **Watercolor** brush: wet layer, edge darkening, granulation via `RuntimeXfermode` (API 36) | Brush removed. | — |
| `sketch.brush_size_slider` | off/on/on | Continuous size slider (2–160 px) replacing the 3 dots | Back to the 3 dots. The current size snaps to the nearest of S/M/L. | — |
| `sketch.opacity` | off/off/on | Opacity slider (10–100 %) per tool | Slider removed; opacity resets to 100 %. | — |
| `sketch.color_picker` | off/on/on | HSV wheel + value slider, 8 "recent colours" slots, and **"Pick from screen"** (Android 17 system eye dropper, §6.10) | Picker button removed. The current colour stays until another swatch is tapped. Recents are kept but hidden. | — |
| `sketch.eyedropper` | off/on/on | Eyedropper tool: tap the canvas to pick a colour (samples the composite) | Tool removed. | — |
| `sketch.symmetry` | off/on/on | Symmetry button with modes: mirror ↔, mirror ↕, quad, kaleidoscope (6) | Button removed; mode resets to none. | — |
| `sketch.zoom` | off/on/on | Two-finger pinch zoom (1×–8×) and pan; double-tap with two fingers to "fit". | View resets to fit and multi-touch is ignored again (§5.2). | — |
| `sketch.rotate_view` | off/off/on | Two-finger rotate of the *view* (snaps to 0/90/180/270 within ±8°), plus a "reset" chip | View rotation resets to 0°. | `sketch.zoom` |
| `sketch.layers` | off/off/on | Layers panel: up to **5** user layers (3 on low-RAM devices). Add, delete (confirm), reorder (drag handle *and* ↑/↓ buttons), hide/show, merge down, per-layer opacity if `sketch.opacity`. | Panel removed. Existing layers still render. Edits go to the **topmost visible, unlocked user layer**; if none exists, a new top normal layer is created and targeted (no data deleted). Hidden layers stay hidden; a parent can unhide all in the parent area ("Show all hidden layers"). | — |
| `sketch.shapes` | off/off/on | Shape tool: line, rectangle, ellipse, star, heart. Drag to size, live preview, commits on lift. Optional "filled" toggle. | Tool removed. | — |
| `sketch.text` | off/off/on | Text tool: tap the canvas, type in a large `KidDialog` containing a core `KidTextField` (D11; max 40 chars, 3 bundled fonts), drag to place, ✓ to rasterise | Tool removed. | — |
| `sketch.fill_tolerance` | off/off/on | "Fill strength" slider for the bucket (tolerance 0–128) and a "Fill gaps" toggle (gap-close radius 0–6 px) | Back to the defaults (32 and 2). | — |
| `sketch.stylus_pressure` | off/on/on | Stylus pressure changes size/opacity, depending on the brush (§6.5). Tilt shades for Crayon/Chalk. | Pressure and tilt are ignored (constant width). | — |
| `sketch.replay` | off/on/on | ▶ Replay of how a picture was drawn (gallery long-press and an Editor menu) | Entry points removed. History keeps being recorded so the feature works again when re-enabled (bounded, §6.8). | — |

**Photo background uses the common flag directly.** SketchPad has exactly one photo-import feature, so there is no `sketch.photo_background` flag: when `common.import_photos` is on, "From a photo" appears in the New page sheet (the picked image becomes a locked bottom layer the child draws over). Off-behaviour: option removed; existing photo layers still render. One switch, so a parent never turns something on and sees nothing change.

**Parent-area actions** (in the "Creations" section, §6.7 of 00): **Export picture file (.ora)** via `ACTION_CREATE_DOCUMENT` (PIN-gated per action), **Save all to Photos**, **Show all hidden layers** (for a chosen picture), **Delete pictures**.

### 4.3 Preset summary (what the child sees)
- **Little (4–5).** Marker, Crayon, Paint · 3 sizes · 64 colours (family → shade) · Fill · Eraser · Stamps · Undo/Redo · Clear · Done. New page sheet: Blank and Coloring pages.
- **Growing (6–7).** Little's set, plus magic brushes, size slider, colour picker and eyedropper, symmetry, zoom, stylus pressure, replay, paper choices.
- **Big Kid (8–9).** Everything, including layers, opacity, watercolor, shapes, text, rotate view, fill strength, and a photo background (`common.import_photos`, on in Big Kid).

---

## 5. UX detail

### 5.1 Toolbars per preset (UI size per §7.3 of 00)
- **Tool rail order:** Brush (opens the brush picker if there's more than one brush) · Eraser · Fill · Stamps · Shapes · Text · Eyedropper · Symmetry · Layers.
  - Only enabled items are composed. The rail re-centres and buttons grow up to the "primary" size when there are fewer than 6 items (rule 2 in §5.2 of 00).
- **Brush picker:** a flyout of big brush "tips" drawn as a live preview of the brush in the current colour. With only 3 brushes on phone portrait it's an inline segmented `ButtonGroup` (Expressive), so there's no flyout.
- **Size control:** 3 dots, or a slider with a live dot preview.
- **Colours:** the 64-colour family/shade control (§5.5), then the "🎨 more" (picker) button if `sketch.color_picker` is on.
- **Selected state:** the tool shape morphs into a blob, gets a ✓ and is 10 % larger. Colour isn't the only signal (§7.1 of 00).
- **Labels:** `common.labels` shows 1-word labels under tools ("Paint", "Fill", "Erase", …).

### 5.2 Interaction rules
| Situation | Behaviour |
|---|---|
| One pointer down on canvas | Starts the current tool. |
| Second pointer down, `sketch.zoom` **off** | Ignored. The first pointer keeps drawing; no gestures. |
| Second pointer down within **150 ms** of the first and the stroke is shorter than 24 dp, `sketch.zoom` **on** | Cancel the in-progress stroke (no history entry) and switch to the pinch/pan gesture. |
| Second pointer later than that | Ignored (the child is drawing). |
| `ACTION_CANCEL` or `FLAG_CANCELED` on pointer up (palm rejection / system gesture) | Roll back that pointer's stroke, which never reaches a layer or the undo stack. |
| Stylus present (`TOOL_TYPE_STYLUS`) | Stylus draws. Touch keeps working too (no "stylus only" mode in v1). `TOOL_TYPE_ERASER` = eraser while that end is used. Hover (`AXIS_DISTANCE`) shows a brush-size ring. |
| Tap with Fill | Fill at the tap point; shows the radial reveal. |
| Tap with Stamp | Stamp centred at the tap point. Dragging places a trail of stamps every 1.2× stamp size, which kids love. |
| Long-press on canvas | Nothing (avoids mystery actions), except with the Eyedropper tool. |
| Edge swipes | The bottom home-gesture area is a **mandatory** system gesture and cannot be excluded: the canvas and rails are padded by `WindowInsets.mandatorySystemGestures` at the bottom. `Modifier.systemGestureExclusion` is applied only to the **left/right** back-gesture edges, and only where the canvas touches them (within the ~200 dp/edge system cap). System gestures still win anywhere else; any stroke they cancel is rolled back. |

### 5.3 Accidental-exit protection
- Back and predictive back autosave and return to the gallery. No "are you sure?" is needed because nothing is lost.
- Home or recents: `onStop` autosave. On return, the Editor reopens the same picture with the same tool, colour and view (process-death safe, §4 of 00).
- The parent help screen covers screen pinning (§6.7 of 00).

### 5.4 Sounds & haptics (respect `common.sounds`, the kid mute, `common.haptics`)
| Action | Sound | Haptic |
|---|---|---|
| Select tool | `pop` | `SegmentTick` |
| Select colour | `blip`, pitch mapped from hue (6 pitch steps, rendered from one sample at a different `rate`) | `SegmentTick` |
| Fill | `bloop` | `Confirm` |
| Stamp | `boing` (alternating 2 variants) | light tick |
| Undo / Redo | `whoosh` / reverse `whoosh` | `SegmentTick` |
| Clear (confirmed) | `crumple` | `Confirm` |
| Done / save | `chime` + `CelebrationBurst` (confetti in the current colour + 2 neighbours, ≤ 60 particles, 700 ms) | `Confirm` |
| Blocked action (e.g. undo with nothing to undo) | soft `boop` | `Reject` |
| Strokes | silent (Q8) | none |

Under `common.calm_motion`, the celebration becomes a 300 ms fade of a ✓ badge with no confetti.

Sound rule (D12): `common.sounds` off or kid mute on silences everything above **and** automatic speech (spoken labels, colour names on long-press).

### 5.5 The 64-colour palette (Q3)
**Structure: 8 families × 8 tones** (light → dark), defined in `SketchPalette.kt` as `PaletteFamily(id, pattern, spokenName, tones: List<PaletteColor(argb, spokenName)>)`. Final hex values come from a design pass (checked for distinctness under deuteranopia/protanopia/tritanopia simulation); the structure is fixed:

| # | Family | Tones (light → dark) | Pattern overlay (colour-blind cue) |
|---|---|---|---|
| 1 | Reds & pinks | pastel pink → rose → red → crimson → maroon | horizontal stripes |
| 2 | Oranges | peach → orange → burnt orange | dots |
| 3 | Yellows | cream → lemon → gold → mustard | diagonal stripes ╱ |
| 4 | Greens | mint → lime → grass → forest → olive-dark | diagonal stripes ╲ |
| 5 | Blues | sky → cyan → blue → royal → navy | waves |
| 6 | Purples | lavender → violet → purple → plum | checks |
| 7 | **Skin & earth** | 6 skin tones (very light → deep) + 2 browns | none (plain; the skin family must never look "patterned") |
| 8 | **Neutrals** | white → 5 greys → near-black → black | small crosses on light tones only |

Each family has exactly 8 tones; the words above are naming hints, not a count.

**Interaction (two taps, no scrolling hunt):**
- **Compact & Medium windows (phones, small tablets):** a **family row** of 8 big blobs (each shows the family's mid tone). Tapping a family **immediately selects that family's last-used tone** (first time: tone 4) and slides up a **shade row** of its 8 tones above it. A second tap picks a shade. So 1 tap always gives a usable colour and 2 taps reach any of the 64. The shade row closes when drawing starts. In landscape both become columns (family column + shade column).
- **Expanded windows (≥ 840 dp):** the docked panel shows the family column + shade column. A "grid" button opens a **full 8×8 grid popover** (families as rows), with swatches at the *secondary* target size, for one-tap access to everything. The grid is never shown on phones: 8 Large swatches don't fit.
- **Sizes:** family blobs use the primary target size; shades use the secondary size (§7.3 of 00). At the Large UI size on narrow phones the shade row may scroll horizontally, but the selected shade is always scrolled into view.
- **Current colour** is shown as a big dot on the brush/size control. The selected swatch gets a ✓ and a thicker ring, never colour alone. Light swatches get a 2 dp outline so white and cream show against light themes.
- **Spoken names** on long-press (via `SpeechEngine`, D11): family + tone ("light blue", "dark green", "skin tone three"). All 64 names are string resources, localisable.
- **Recents:** with `sketch.color_picker` on, custom colours appear in the picker's recents, not in the 64 grid.
- Cost: 64 small vector swatches; negligible memory. Pattern overlays are drawn with cached `Path`s, not bitmaps.

---

## 6. Technical architecture

### 6.1 Modules & packages
```
:core:ink      studio.catdad.jr.core.ink           (built by SketchPad WP-S02a/S02b; the canonical API shared with NotePad)
  InkCanvas.kt             composable: live strokes via Ink InProgressStrokes + rendering of finished strokes
                           (world transform in, finished strokes + per-pointer events out)
  KidBrushCatalog.kt       KidBrushId -> Ink Brush (family, size, colour, epsilon); versioned stock families,
                           incl. marker, pressurePen and highlighter
  StylusInput.kt           pressure/tilt/orientation/hover/eraser-end extraction; palm-rejection state machine
  StrokeCodec.kt           versioned header (format version + brush metadata: family id/version, colour, size)
                           + ink-storage encode/decode of StrokeInputBatch; limits: 2,000 strokes and 8 MB per
                           blob by default (configurable per caller); rejects oversize/unknown-version input
  StrokeRasterizer.kt      CanvasStrokeRenderer wrapper: draws finished Strokes onto any android.graphics.Canvas
                           or Bitmap under a Matrix (vector-only users like NotePad need nothing else)
  WholeStrokeEraser.kt     hitTest(strokes, eraserPath, transform): List<StrokeId> via Stroke.shape.intersects
  InkVersionFacade.kt      the ONLY file allowed to reference Ink 1.1-alpha APIs (empty in v1)
  -- no dependency on :core:canvas (NotePad uses vector strokes alone)

:core:canvas   studio.catdad.jr.core.canvas        (built by SketchPad WPs; SketchPad-only in v1)
  document/  CanvasDocument, LayerStack, Layer(id, kind, name, visible, opacity, locked), PaperSpec
  tiles/     TiledLayer (256×256 tiles, lazy), Tile, TilePool, DirtyRegion
  view/      ViewTransform (canvas↔screen Matrix, fit/zoom/pan/rotate), CanvasView composable (Compositor)
  raster/    RasterOp (sealed), BlendOp, StrokeCommitter (scratch→layer), LayerStrokeRasterizer (wraps :core:ink StrokeRasterizer into TiledLayers)
  brush/     DabBrushEngine, DabPath (spacing/interp), ShaderBrush registry, BrushSpec, SeededRandom
  fill/      ScanlineFill, FillOptions, BarrierMask, Morphology (dilate/close), FillRevealAnimator
  symmetry/  SymmetryMode → List<Matrix>
  undo/      UndoManager, UndoEntry, TileSnapshotStore (RAM + disk spill)
  history/   HistoryLog (append-only, length-prefixed records), HistoryRecord (sealed), Replayer
  io/        BundleStore (directory working copy), OraCodec (OpenRaster ZIP read/write, hardened), PngIo
  memory/    CanvasMemoryBudget (device probe → canvas size, layer cap, undo cap)

:sketchpad     studio.catdad.jr.sketchpad
  app/       MainActivity, SketchApp (Nav3 graph), SketchTheme (Tangerine)
  features/  SketchFeatures (all FeatureKey declarations from §4.2)
  gallery/   GalleryScreen, GalleryViewModel
  newpage/   NewPageSheet, ColoringPageCatalog (asset index), PaperCatalog
  editor/    EditorScreen, EditorViewModel, EditorUiState, ToolRail, ColorStrip, BrushPicker, LayersPanel,
             SymmetryButton, ShapeTool, TextTool, Eyedropper, StampPicker, tools/Tool.kt (sealed)
  replay/    ReplayScreen, ReplayViewModel
  data/      SketchRepository (Room index + BundleStore), ExportRepository (PNG/ORA/MediaStore/share)
  parent/    SketchParentSection (export .ora, save all, show hidden layers)
```
Dependencies: `:sketchpad` → `:core:canvas` → `:core:ink`, plus `:core:designsystem`, `:core:features`, `:core:parental`, `:core:storage`, `:core:diagnostics`.

### 6.2 Ink usage (stable 1.0.0)
- **Live strokes** for Marker, Paint, Eraser preview and Highlighter-like tools: `InProgressStrokes` (ink-authoring-compose). It gives front-buffered, low-latency rendering in screen space. The `ViewTransform` matrix maps between screen and canvas coordinates so finished strokes come out in **canvas pixel space**. (Exact parameter names for the stroke-to-screen transform in 1.0's Compose API: **UNCONFIRMED**. Verify against the 1.0.0 reference in WP-S02a.)
- **On finish** (`onStrokesFinished`): hand the `Stroke` to `LayerStrokeRasterizer`, which renders it with `:core:ink`'s `StrokeRasterizer` (`CanvasStrokeRenderer`) into a **scratch TiledLayer**. `StrokeCommitter` then composites the scratch onto the target layer (§6.5). Then call Ink's "remove finished strokes" API so the overlay clears **in the same frame** as the raster update, with no flicker (sync rule: the committed tiles must be invalidated before the overlay stroke is removed).
- **Brush families:** `StockBrushes.marker()` (Marker) and `pressurePen()` (Paint, with a slightly lower alpha). Versioned families are pinned (`MarkerVersion.V1`, etc.) so replays render identically after library upgrades.
- **Motion prediction:** Ink authoring handles prediction internally (1.1 bundles `input-motionprediction`; for 1.0 verify, **UNCONFIRMED**). Our dab engine uses `MotionEventPredictor` directly (§6.5).
- **Not used in v1:** Ink partial eraser (`Stroke.subtract`, 1.1-alpha), custom `BrushFamily` textures (experimental), animated brushes. If adopted later, the calls go only through `InkVersionFacade`, behind a build flag, with a separate test lane.

### 6.3 Canvas size, view transform, rotation & resizing
- `CanvasMemoryBudget.probe()` runs at editor start: `ActivityManager.MemoryInfo.totalMem`, `isLowRamDevice`, `memoryClass`.
  - **Normal** (≥ 4 GB RAM): long side 2048, max 5 user layers, undo RAM cap 64 MB + 192 MB disk spill.
  - **Low** (< 4 GB or `isLowRamDevice`): long side 1600, max 3 layers, undo RAM cap 32 MB + 96 MB spill.
- **Document size is fixed at creation**, in the window orientation at that moment (D3), with a 4:3 aspect. Coloring pages define their own orientation. A photo background uses the photo's orientation, cropped or letterboxed to 4:3 with the paper colour.
- `ViewTransform` holds `scale`, `translation` and `rotation`, plus a **fit** state.
  - On any size or config change (rotation, fold, split-screen, freeform resize), if the view was in fit state, recompute fit (letterbox, centred, max scale that fits inside the safe drawing area). Otherwise keep the same canvas point under the viewport centre and clamp the scale to [fit, 8×].
  - The document is never resampled. Letterbox areas show `surfaceContainer` with a subtle "table" texture.
- When the document orientation differs from the window orientation, the picture simply letterboxes smaller. With `sketch.rotate_view` on, a "rotate to fit" chip appears that rotates the **view** 90°. Never automatic.
- Hit-testing: screen point → `ViewTransform.inverse` → canvas pixel. All tools work in canvas pixels.

### 6.4 Layers & compositing
- `LayerStack` (bottom → top):
  1. **Paper** (procedural: colour + optional texture shader, not a bitmap)
  2. **Photo** layer (optional, locked)
  3. **User layers 1..N** (`TiledLayer`)
  4. **Line-art** layer (coloring pages; locked, always on top of user layers)
  5. **Scratch** layer (transient, current stroke)
  6. **Overlay** (Ink in-progress strokes, shape preview, symmetry guides; screen-space)
- `TiledLayer`:
  - Grid of 256×256 `Bitmap(ARGB_8888, premultiplied)`. A 2048×1536 canvas is 8×6 = 48 tiles. Tiles are **allocated lazily**, so an empty layer costs ~0 and a full layer ≤ 12.6 MB.
  - Fully transparent tiles are returned to `TilePool` after commits (alpha scan on dirty tiles only).
- `Compositor` (`CanvasView` composable, `Modifier.drawWithCache` / `onDrawBehind`):
  - Draws paper, then each visible layer's non-null tiles with `drawImage(tile, dstOffset)` under the view matrix, with layer opacity applied via a layer `Paint`.
  - Only tiles intersecting the viewport are drawn. HWUI re-uploads a tile texture only when that bitmap's `generationId` changes, so a stroke re-uploads only its dirty tiles.
  - Filtering: `FilterQuality.Low` (bilinear) when zoom < 1×; `FilterQuality.None` at ≥ 4× (crisp pixels when zoomed in, like a real raster editor).

### 6.5 Brush pipelines
**A. Ink brushes (Marker, Paint).** Rasterising strokes into the scratch layer and then committing gives correct per-stroke opacity: overlapping parts of one stroke don't darken.

**B. Dab brushes (Crayon, Chalk, Glitter, Rainbow, Neon, Watercolor) — `DabBrushEngine`.**
- **Input:** raw `MotionEvent` via `Modifier.pointerInteropFilter`. On `ACTION_DOWN`, call `view.requestUnbufferedDispatch(ev)`. Use historical samples (`getHistoricalX/Y/Pressure`). `MotionEventPredictor.newInstance(view)` supplies predicted points, which are drawn only in the **overlay** and never committed.
- **Path:**
  - Catmull-Rom smoothing over samples.
  - Dabs placed every `spacing = 0.12–0.25 × size` (per brush).
  - Each dab gets `(x, y, size, angle, pressure, tilt, distanceAlongStroke, dabIndex)`.
  - Size and opacity from pressure only if `sketch.stylus_pressure` is on.
- **Rendering:** each dab is drawn into the **scratch layer** tiles with a `Paint` whose shader is a cached `RuntimeShader` (AGSL), with uniforms set per dab. Shaders are compiled once per editor session in `ShaderBrush` (construction compiles; reuse instances).
- **Live display:** the scratch layer is drawn by the Compositor each frame. Only dirty scratch tiles are re-uploaded. Target: ≤ 2 frames of latency (§11). If that budget is missed on the reference device, WP-S22 evaluates moving dab rendering to `CanvasFrontBufferedRenderer` (graphics-core 1.0.4) inside an `AndroidView`.
- **Seeded randomness:** `strokeSeed = SecureRandom.nextLong()` at stroke start is stored in the `HistoryRecord`. All jitter and sparkle comes from `SeededRandom(strokeSeed, dabIndex)` (a hash, not a stateful RNG), so replay is deterministic (D6).

| Brush | AGSL idea (per dab) | Commit blend |
|---|---|---|
| Crayon | coverage disc × (paper-grain value noise at canvas coords, threshold 0.35–0.6 by pressure) → waxy gaps; slight tilt widening | SRC_OVER |
| Chalk | as Crayon with coarser noise, 70 % alpha, ±4 % lightness jitter | SRC_OVER |
| Glitter | base colour at 85 % + sparkle cells `hash(cell, seed)` → white/hue-shifted 1–3 px stars | SRC_OVER |
| Rainbow | hue = `fract(distanceAlongStroke / 600px)` (HSV→RGB in shader), full saturation | SRC_OVER |
| Neon | radial profile: bright core (white-tinted) + soft colour glow out to 2× radius | SRC_OVER (on a dark paper it pops; no additive blend in v1) |
| Watercolor | dabs at 8–12 % alpha into the scratch "wet" layer; at commit, an edge pass `RuntimeShader` samples scratch alpha (3×3 and 9×9 box) to darken edges + granulation noise; composited via **`RuntimeXfermode`** (API 36) as a multiply-like pigment blend | RuntimeXfermode "pigment" |

**C. Commit (`StrokeCommitter`)** — scratch → target layer, per dirty tile:
- Normal tools: `Paint(blendMode = SRC_OVER, alpha = toolOpacity)`.
- Eraser: `BlendMode.DST_OUT` (alpha = opacity).
- Watercolor: `Paint().apply { xfermode = runtimeXfermode }` (verify the `Paint.setXfermode(RuntimeXfermode)` usage on API 36, **UNCONFIRMED** exact API).
- After commit: record undo (§6.7) and history (§6.8), clear scratch, scan dirty tiles for full transparency.

**D. Symmetry.** `SymmetryMode.transforms(canvasSize): List<Matrix>` gives 1 (none), 2 (mirror), 4 (quad) or 6 (kaleidoscope: rotations of 60° about the centre, plus a mirror for odd copies if "mirror petals" is set — v1: rotations only).
- Ink strokes: the finished `Stroke` is rasterised once per matrix.
- Live Ink preview: draw extra copies in the overlay by drawing the in-progress stroke with transformed canvases (via `StrokeRasterizer`).
- Dab brushes: each dab is emitted once per matrix.
- Fill and stamps: stamps are mirrored. Fill is **not** mirrored (a single region).

**E. Stamps / Shapes / Text.** Rendered to a bitmap (vector drawable, `Path`, or `StaticLayout` with a bundled font) and drawn into scratch, then committed (undoable, logged).

### 6.6 Flood fill (`ScanlineFill`)
1. **Reference image:**
   - Coloring page: the **barrier** = line-art layer pixels with alpha > 0.5 (128).
   - Otherwise: the reference = **composite of visible user layers + photo layer** (the paper is excluded, so a coloured paper doesn't block). Flatten it into a pooled `IntArray(w*h)` (12.6 MB; one buffer reused).
2. **Match predicate:**
   - Composite mode: pixel matches seed if `max(|ΔR|,|ΔG|,|ΔB|,|ΔA|) ≤ tolerance` on **un-premultiplied** values (tolerance default 32).
   - Barrier mode: pixel passable if not a barrier.
3. **Gap closing** (default r = 2 px at a 2048 canvas, scaled by `longSide/2048`): build the non-matching mask, **dilate by r** (separable square/diamond kernel, O(n)), then fill on the dilated mask so 1–4 px breaks in a child's outline don't leak.
4. **Scanline span fill** with an explicit stack of `(y, xLeft, xRight, dir)`; 4-connected; no recursion. Output: a `ByteArray` mask (w×h, 3 MB).
5. **Edge tuck:** dilate the filled mask by `r + 1` px, **limited to pixels that are not opaque barrier/line pixels with alpha > 0.9**. The fill then slides under anti-aliased line edges with no white halo.
6. **Write:** fill colour (at tool opacity) composited into the target layer's tiles **under** the line-art layer (coloring) or into the active layer, SRC_OVER. Undo tiles are captured for the mask's bounding box.
7. **Reveal animation:** commit immediately, but the Compositor masks the newly filled region with a growing circle from the tap point (250 ms, `FastOutSlowIn`) via a clip on a temporary "reveal" draw of the dirty tiles. Instant under calm motion.
8. **Precompute (coloring pages):** on page open, build a **region label map** (`IntArray`, connected components on the barrier mask after gap closing) on `Dispatchers.Default`. Then a fill is just a label lookup plus a mask over that label's bounding box, which makes it instant.
9. Runs on `Dispatchers.Default`; cancelled if a new fill starts. Target ≤ 80 ms p95 at 2048×1536 (§11).

### 6.7 Undo / redo (`UndoManager`)
- **Every edit is an `UndoEntry`:** `{ opId, layerId(s), boundingTiles, beforeTiles, afterTiles }` for raster ops (stroke, fill, stamp, shape, text, clear, photo import). Structural ops (layer add/delete/reorder/merge/visibility/opacity) are small command objects; a deleted layer's tiles are kept in the entry.
- **Tile snapshots:**
  - Before-images are captured **lazily on first write to each tile** during an op (copy-on-write), so cost is proportional to the dirty area.
  - After-images are captured at commit (needed for redo after later evictions).
- **`TileSnapshotStore`:**
  - Snapshots stay as `Bitmap`s up to the RAM cap (§6.3). Beyond that, the oldest entries are spilled (PNG-compressed tile, ~5–40 KB each) to `cacheDir/undo/<sessionId>/` on `Dispatchers.IO`.
  - When the disk cap or 50 steps is hit, the oldest entries are evicted.
  - The spill directory is deleted on editor close and on app start (crash leftovers).
- **Clear page:** snapshot all allocated tiles of all user layers. It counts as one entry and may spill.
- Undo/redo apply on Main via tile swaps (pointer swaps where possible), so they're instant. Then autosave is scheduled.
- New edit after undo: the redo branch is dropped.

### 6.8 Persistence (working bundle, autosave, history)
**Working bundle** `filesDir/creations/<uuid>/` (D4):
```
manifest.json            §8.2 of 00 fields + { "format":"catdad.sketch", "formatVersion":1, "minReaderVersion":1 }
doc.json                 size, orientation, paper spec, layer list (id, kind, name, visible, opacity, locked, file),
                         coloringPageId?, photoLayer?, activeLayerId, lastTool/colour/size (for resume)
layers/<layerId>.<rev>.png   one PNG per user layer per revision (content revision numbers)
photo.<rev>.webp?        photo background (lossless WebP or PNG)
history.bin              append-only HistoryLog (see below)
```
- **Autosave:** debounced 2 s after the last edit, plus on `onStop` and on leaving the editor (§8.4 of 00).
  1. For each layer dirty since the last save: encode PNG off-main into `layers/<id>.<rev+1>.png` via `AtomicFile`.
  2. Write `doc.json` (referencing the new revs) **last**, atomically. This is the commit point.
  3. Delete superseded revs.
  4. On load: read `doc.json`; if a referenced file is missing or corrupt, fall back to `doc.json.bak` (kept from the previous successful save). If that also fails, quarantine (§4 of 00).
- **Encoding cost:** PNG encode of a dense 2048×1536 layer is ~100–300 ms (UNCONFIRMED, measure in WP-S06a). Only dirty layers are written, sequentially and off-main, and a save in progress coalesces further requests.
- **`HistoryLog`** (`history.bin`):
  - Length-prefixed protobuf-like records (`kotlinx.serialization` ProtoBuf): `Stroke{tool, brushId, colour, size, opacity, symmetry, seed, inputBatch: StrokeCodec bytes or dab sample list}`, `Fill{x, y, colour, tolerance, gap}`, `Stamp{…}`, `Shape{…}`, `Text{…}`, `Clear`, `LayerOp{…}`, `Undo`, `Redo`.
  - Appended on `Dispatchers.IO` with an in-memory ring flushed on autosave.
  - **Cap 20 MB per picture.** Beyond that: stop appending and set `history.truncated = true` in `doc.json`. Replay then isn't offered for that picture (the entry point is hidden; no error).
  - Pictures imported from `.ora` have no history.
- **Replayer:** builds a fresh in-memory `CanvasDocument` at the same size and re-executes records with the same engine code (seeded, version-pinned brushes). It renders progressively at the selected speed. Memory: uses the normal budget, and the editor isn't open at the same time.
- **Thumbnails:** `filesDir/thumbs/<uuid>.webp`, long side 512, lossy q80, rendered from the flattened composite after each successful autosave (throttled to at most once per 10 s while editing, plus once on exit).
- **Room index** (shared `creations` table per §8.1 of 00) plus `sketch_meta(creationId PK, coloringPageId, layerCount, hasHistory, historyTruncated, widthPx, heightPx, paperId)`.
- **OpenRaster export/import** (`OraCodec`):
  - ZIP with first entry `mimetype` (stored, `image/openraster`), `stack.xml`, `data/<layer>.png`, `Thumbnails/thumbnail.png` (≤ 256 px), `mergedimage.png`, plus our extras under `catdad/` (`manifest.json`, `doc.json`; history is **not** exported).
  - Import of `.ora` is **not** offered to kids in v1. The codec's read path is used only for future migration and tests, and is still fully hardened (§8).

### 6.9 Coloring pages & stamps assets
- **Line art:** ship as **VectorDrawable XML** (not raw SVG, which Android can't render natively) (`res/drawable/coloring_<id>.xml`), converted at design time from SVG (Android Studio import), then reviewed (no embedded bitmaps).
  - At page open: rasterise at document resolution into the line-art `TiledLayer` (black strokes, anti-aliased, line width ≥ 6 px at 2048 so fills behave).
  - `ColoringPageCatalog` (Kotlin object): id, category, orientation, drawable res, spoken name.
- **Stamps:** ~40 VectorDrawables, catalogued with a spoken name. Kid picker: a grid of big stamp tiles.
- **Asset licences:** candidate open-source sources are listed in `docs/licenses/art-sources.md`; every shipped asset gets a provenance entry (source URL, licence, author, modifications, attribution text) in `docs/licenses/art.md` (Q5/Q6). No third-party art without a verified licence that allows commercial use, bundling in an app and modification; attribution, where required, goes on the parent-area Licences screen. No mascot (D9).

### 6.10 Colour picking
- **HSV picker:** a custom Compose hue ring + SV square (or triangle) drawn with `SweepGradient`/AGSL, plus a 56 dp+ thumb. Value/brightness slider. Hex entry is **not** shown (kids).
- **In-canvas eyedropper:** samples the composite at the canvas point. The composite pixel is computed from tiles (paper + visible layers) without a full flatten.
- **Android 17 system eye dropper ("Pick from screen"):** launch `ACTION_OPEN_EYE_DROPPER` (constant location/name **UNCONFIRMED** — verify at scaffold) via `registerForActivityResult(StartActivityForResult)`. The result carries the picked colour (extra name **UNCONFIRMED**; verify in the API 37 reference). Resolve it with a `try/catch ActivityNotFoundException`, and if the intent doesn't resolve, the button isn't composed. This is a system UI that needs no permission from us. It's in-device only and leaves no data, so it needs **no PIN gate**.

### 6.11 Memory budget & Android 17 limiter
- Worst case (normal tier): 5 full user layers (63 MB) + line art (12.6) + photo (12.6) + scratch (12.6) + fill buffers (IntArray 12.6 + masks 6) + undo RAM (64) + label map (12.6) + UI/Ink (~40) ≈ **240 MB**. Typical (1–2 layers, sparse tiles) ≈ 120 MB.
- **API 37.2+:** declare a `<memory-budget>` and use `MemoryBudgetManager` (syntax **UNCONFIRMED**; verify in WP-S22). On a budget-pressure callback or `onTrimMemory(TRIM_MEMORY_RUNNING_LOW+)`: spill undo to disk, drop the label map (recomputed lazily), drop thumbnail caches, release `TilePool`.
- On every start, log `ApplicationExitInfo` (`REASON_MEMORY_LIMITER`, `REASON_LOW_MEMORY`) to `:core:diagnostics`. If the last exit was a memory kill during editing, reopen with undo history empty and show nothing alarming to the child.
- **Never use `largeHeap`.**
- The crash-loop breaker (§8, WP-S25) protects against a picture that kills the app on every open.

---

## 7. Manifest & permissions

- **Allowed permissions:** `android.permission.VIBRATE` — **used**: SketchPad calls `Vibrator` directly for the fill/celebration envelopes (`VibrationEffect` presets/basic envelopes; `VibrationEffect.Builder` API level **UNCONFIRMED**, verify at scaffold). Compose `LocalHapticFeedback` covers the simple ticks and needs no permission. **Nothing else.** Everything in §9.1 of 00 is forbidden, and the security plugin's per-app allowlist = `{VIBRATE}`.
- **`<queries>`:**
  - None for TTS here: the `TTS_SERVICE` query lives in `:core:speech`'s library manifest and merges in (D11). No per-app TTS `<queries>`.
  - The eye-dropper action (exact action string per the API 37 reference, **UNCONFIRMED**).
  - No `market` scheme query is needed: About links just `startActivity` inside try/catch.
- **Components:**
  - `MainActivity`: `exported="true"`, MAIN/LAUNCHER only, `resizeableActivity` default (true), no `screenOrientation`.
  - `FileProvider`: `exported="false"`, `grantUriPermissions="true"`, authority `studio.catdad.jr.sketchpad.fileprovider`, paths `<cache-path name="share" path="share/"/>` only.
  - No services, receivers or other providers of our own. Known-safe AndroidX merged entries (App Startup `InitializationProvider`, `ProfileInstallReceiver`, the dynamic-receiver signature permission) are handled by the M0 security plugin's allowlist (00 §9.6).
- Manifest, backup rules and file paths are generated from the **M0 security-plugin templates (WP-C01)** and reviewed by an Opus 5.5 security pass; WP-S07 only fills in app values.
- `<application android:intentMatchingFlags="enforceIntentFilter" android:allowBackup="true" android:dataExtractionRules="@xml/data_extraction_rules">` (plus `fullBackupContent` for completeness).
- **`data_extraction_rules.xml`** (both `<cloud-backup disableIfNoEncryptionCapabilities="true">` and `<device-transfer>`):
  - include `file` domain `creations/` and `thumbs/`, `database` `creations.db`, the DataStore `features.pb` and app prefs;
  - exclude `parental.pb` (lives in `no_backup` anyway), `diagnostics/`, and everything under cache (undo spill and share are in cache by design).
- **Backup size note:** a heavy gallery can exceed the ~25 MB Auto Backup quota (quota **UNCONFIRMED** for 2026; verify). If the quota is exceeded, backup silently fails for the app. The parent area shows "Backup may not include all pictures; use Save all to Photos" when the creations directory is over 20 MB.

---

## 8. Security & privacy

| Threat | Scenario | Mitigation (refs to 00) |
|---|---|---|
| Kid reaches parent features | Taps or holds random corners, guesses a PIN | Hold-2-s parent button + PIN with persisted lockout (§6.1–6.4). `FLAG_SECURE` on parent screens. |
| Kid leaves the app via share/links | Share sheet → messaging apps; About → store; text-selection toolbar Share/Web search in the Text tool | `common.share` off by default and per-use PIN (§6.5). About only in the parent area. `.ora` export PIN-gated (D8). Text input only via `KidTextField` (restricted toolbar: Cut/Copy/Paste/Select all) (D11). |
| Malicious/corrupt file in the import path | Photo Picker returns a huge or crafted image | `ImageDecoder` with `setTargetSize` capping to the document size, `ALLOCATOR_SOFTWARE`, reject sources > 100 MB or dims > 16384 before decode (header listener), catch all `DecodeException`/OOM → friendly error (§8.3, §8.7 of 00). Copy into app storage immediately; drop the URI. |
| Crafted `.ora`/bundle (future import, restored backup) | zip-slip, zip bomb, huge PNG, bad JSON | `OraCodec`/`BundleStore` enforce §8.3 of 00: entry-name validation, ≤ 64 entries, ≤ 64 MB total uncompressed, ratio ≤ 100:1, layer PNG dims must equal doc dims ≤ 4096², JSON size ≤ 256 KB, unknown `formatVersion` major → quarantine. |
| Memory exhaustion / crash loop | Huge strokes, very many stamps, long sessions | Fixed doc size, tile laziness, undo caps + spill, history 20 MB cap, memory budget callbacks (§6.11). A crash-loop breaker (2 crashes within 60 s of opening the same picture) opens the gallery instead and marks the picture "needs a grown-up" (the parent can export or delete it). Built in WP-S25. |
| Data leaving the device | — | No `INTERNET` (§9.1 of 00), no SDKs (§9.5 of 00), no logging of content (§9.3 of 00). PNG exports carry no metadata (no EXIF; MediaStore `DATE_TAKEN` = now). Filenames contain no names. |
| Intent abuse | Another app sends an intent to `MainActivity` | Only MAIN/LAUNCHER filter, `enforceIntentFilter`, no extras consumed from launch intents, no exported provider. |
| Stale share files | Shared PNG lingers in cache | Receiving apps may read the URI later, so files are **not** deleted when the share sheet returns. Instead: on every `onStart`, delete share files older than 10 min; on cold start, clear `cacheDir/share/` entirely. |

---

## 9. Testing plan (in addition to §10 of 00)

### 9.1 Unit tests (JVM, `:core:canvas`, `:core:ink`, `:sketchpad`)
- **ScanlineFill:** golden masks for simple shapes, concentric rings, 1-px diagonal lines (4-connectivity leak checks), a gap-closing table (gaps 0–6 px × r 0–6), tolerance boundaries, transparent seed, fill on an already-filled region (no-op, no undo entry), and a 2048×1536 random-noise worst case ≤ 250 ms on the JVM (guards against accidental O(n²)).
- **Morphology:** dilate and close against brute-force references (property-based, random masks).
- **UndoManager:** randomized op sequences vs a full-snapshot oracle (undo N / redo M equals the oracle). Eviction order. Spill/unspill round-trip. Clear-page entry. Redo branch dropped on a new edit.
- **TiledLayer:** lazy allocation, transparent-tile release, dirty-region math at tile borders, out-of-bounds clipping.
- **ViewTransform:** fit math for every orientation and size combination, zoom-centre preservation across resize, rotation snapping, inverse-mapping accuracy.
- **DabPath:** spacing invariance under different sample rates. Seeded determinism (same seed gives same dabs).
- **HistoryLog / Replayer:** record → replay yields **pixel-identical** layers for a scripted session covering every tool and brush (run as an instrumented test where AGSL is needed; JVM for the non-shader paths).
- **BundleStore / OraCodec:** round-trip; crash simulation (kill between layer write and `doc.json` write → loads the previous state); every hardened-input fixture (zip-slip, bomb, oversize PNG, wrong dims, bad JSON, future version).
- **CanvasMemoryBudget:** tier selection table.

### 9.2 Compose UI / instrumented
- **Flag matrix** (§5.2 rule 7 of 00): for each `sketch.*` and relevant `common.*` key, Gallery, New page sheet, Editor and Replay are checked for the feature's test tags with the flag off and on. Gestures: with `sketch.zoom` off, a two-finger pinch changes nothing in `ViewTransform`.
- **Off-behaviour tests:** turn Layers off with 3 layers → all 3 still render (pixel check), the next stroke lands in the topmost visible layer. Turn Zoom off while zoomed → view resets to fit.
- Flows: new blank → draw → back → thumbnail appears; coloring page fill; undo/redo buttons; clear + undo; process-death restore (`ActivityScenario.recreate` + `ProcessLifecycle` kill simulation).
- Palm rejection: inject `ACTION_CANCEL` mid-stroke → no pixels committed, no undo entry.
- Parent-gate integration: `.ora` export asks for the PIN; Share from the gallery action sheet asks for the PIN by default.
- Palette: one tap on a family selects a colour; two taps reach every one of the 64 (automated over all 64); the 8×8 grid popover exists only on Expanded windows.

### 9.3 Screenshot tests
The editor in each preset (L/G/B) × UI size × {phone portrait, phone landscape, tablet landscape, left-handed} × {Signature, Night Sky}. The New page sheet. The brush picker. The layers panel. The replay player.

### 9.4 Performance & memory (Macrobenchmark, release build, reference device)
- `StrokeLatencyBenchmark`: scripted `MotionEvent` injection, frame timing via `FrameTimingMetric`; jank < 1 % during continuous drawing (Ink brushes and Crayon).
- `FillBenchmark`: p95 ≤ 80 ms (normal tier).
- `EditorOpenBenchmark`: 3-layer document open ≤ 400 ms to first canvas frame.
- `AutosaveNoJank`: drawing while an autosave runs → no frame > 32 ms caused by save.
- **Memory soak:** 30-minute scripted session (strokes, fills, undo bursts, layer churn) → PSS stays under the tier budget, no growth trend after 10 min, `onTrimMemory` path exercised.
- Baseline + startup profiles cover: Gallery → Editor open → first stroke → fill → Done.

---

## 10. Work packages

Model policy (per the owner): **Opus 5.5 at max effort** for complex or risky work; **Fable 5.2** with effort set per need for simpler UI work. Every brief includes `docs/agents/SUBAGENT-BRIEFING.md`. All WPs depend on **M0** (§11 of 00) unless stated.

| WP | Scope | Depends on | Acceptance criteria | Model / effort |
|---|---|---|---|---|
| **WP-S01** | `:core:canvas` foundations (SketchPad-only in v1): `CanvasDocument`, `LayerStack`, `TiledLayer`, `TilePool`, `DirtyRegion`, `ViewTransform`, `CanvasView` Compositor, `CanvasMemoryBudget`. | M0 | Unit tests in §9.1 (TiledLayer, ViewTransform, budget) pass. Compositor draws a 5-layer test doc at ≥ 60 fps on the reference emulator. | Opus 5.5 · max |
| **WP-S02a** | `:core:ink` part 1: `InkCanvas` (InProgressStrokes wrapper with world transform + finished-stroke rendering), `KidBrushCatalog` (marker, pressurePen, highlighter; versioned families), `StylusInput` (pressure, tilt, hover, eraser end, palm rejection), empty `InkVersionFacade`. **No dependency on `:core:canvas`.** Starts with a spike verifying the 1.0.0 Compose API names flagged UNCONFIRMED. | M0 | Sample screen draws Ink strokes under a zoom/pan transform. Palm-rejection test. Module README documents the API for NotePad. | Opus 5.5 · max |
| **WP-S02b** | `:core:ink` part 2: `StrokeCodec` (versioned header with brush metadata; 2,000-stroke / 8 MB per-blob limits, configurable; hardened decode), `StrokeRasterizer` (finished strokes → any Canvas/Bitmap), `WholeStrokeEraser.hitTest`. | S02a | Codec round-trip incl. brush metadata; oversize/truncated/unknown-version fixtures rejected without crash; rasterizer golden images; eraser hit-test tests. README updated. | Opus 5.5 · max |
| **WP-S03** | Raster commit pipeline: `LayerStrokeRasterizer` (wraps `StrokeRasterizer`), scratch layer, `StrokeCommitter` (SRC_OVER/DST_OUT/opacity), overlay-removal sync, `SymmetryMode` transforms in the engine. | S01, S02a, S02b | No flicker at stroke end (frame capture test). Eraser works. Symmetry yields N exact copies (pixel test). | Opus 5.5 · max |
| **WP-S04** | `UndoManager` + `TileSnapshotStore` (copy-on-write, RAM cap, disk spill, eviction, structural ops). | S01, S03 | Randomized oracle test (10k ops). Spill round-trip. Undo/redo ≤ 50 ms for a full-layer op. | Opus 5.5 · max |
| **WP-S05** | Flood fill: `ScanlineFill`, `Morphology`, barrier mode, composite mode, edge tuck, label-map precompute, `FillRevealAnimator`. | S01, S04 | §9.1 fill tests. p95 ≤ 80 ms benchmark. No halo on anti-aliased line art (golden image). | Opus 5.5 · max |
| **WP-S06a** | Persistence core: `BundleStore` (atomic per-layer revs, `doc.json` commit point, `.bak`, quarantine, hardened reads), thumbnails, Room `sketch_meta` + `SketchRepository`. | S01, M0 storage | Crash-consistency tests (kill between layer write and `doc.json`). Hardened-input fixtures for bundles. Autosave doesn't jank (benchmark). | Opus 5.5 · max |
| **WP-S06b** | `HistoryLog`: record types, ProtoBuf length-prefixed format, in-memory ring + flush on autosave, 20 MB cap + `truncated` flag, hardened reader. | S03, S06a | Append/flush/crash tests; cap behaviour; corrupted-log fixtures never crash. | Opus 5.5 · max |
| **WP-S06c** | `OraCodec`: OpenRaster ZIP write (export) and hardened read (tests/migration only in v1), §8.3 of 00 limits. | S06a | Round-trip with Krita-compatible structure (`mimetype` stored first); every zip-slip/bomb/oversize/bad-JSON/future-version fixture rejected safely. | Opus 5.5 · max |
| **WP-S07** | App shell: `MainActivity`, Nav3 graph, SketchTheme (Tangerine + kid themes), `SketchFeatures` declarations (all of §4.2 with tags), Gallery screen incl. `KidActionSheet` scaffold (Delete via `common.delete`), top-end cluster (theme, mute, Grown-ups), parent-area section wiring, About (tagline §1). Manifest + backup rules + FileProvider generated from the **WP-C01 security-plugin templates** (§7). | M0 | Security plugin passes with allowlist `{VIBRATE}`. **Opus 5.5 security review of manifest/backup rules signed off.** Gallery screenshot tests. First-run → gallery flow. | Fable 5.2 · medium (+ Opus 5.5 review) |
| **WP-S08** | Editor UI (Base): ToolRail, **64-colour family/shade control + Expanded 8×8 grid popover (§5.5)** with patterns and spoken names, size dots, Undo/Redo, Clear confirm, Done + celebration, mute, sounds/haptics table §5.4, back = autosave, all layouts §3.1 incl. left-handed and gesture insets. | S03–S05, S06a, S07 | Little-preset flow test. Palette two-tap test over all 64. Flag-matrix harness in place. Screenshot set §9.3 for Base. | Fable 5.2 · high |
| **WP-S08b** | Advanced sliders: `sketch.brush_size_slider`, `sketch.opacity` (incl. per-layer opacity hook), `sketch.fill_tolerance` ("Fill strength" + "Fill gaps"), each with its off-behaviour (snap to S/M/L, reset to 100 %, reset to 32/2). | S05, S08 | Flag-matrix + off-behaviour tests for all three. Sliders usable at the Large UI size. | Fable 5.2 · medium |
| **WP-S09** | `DabBrushEngine` + Crayon (Base) AGSL shader, `MotionEventPredictor` overlay, seeded randomness, `requestUnbufferedDispatch`. | S03 | Determinism test. Latency ≤ 2 frames on the reference device (§11). Crayon looks waxy (owner visual sign-off). | Opus 5.5 · max |
| **WP-S10** | Coloring pages: asset pipeline (SVG → VectorDrawable review checklist, provenance entry per page), `ColoringPageCatalog`, New page sheet, line-art layer rasterisation, label-map hook-up. Starter set of 5 placeholder pages until real art lands. | S05, S07 | Fill on every bundled page has no leaks with default settings (automated per-region test). Every page has an `art.md` entry. | Fable 5.2 · high |
| **WP-S10b** | Paper: procedural paper layer + AGSL texture shader (default grain, Q1, needed for MVP) and `sketch.paper_choices` (8 colours × 5 textures in the New page sheet), "include paper" export option. | S01, S07 | Paper never baked into layers; export with/without paper golden tests; flag-matrix entries. | Fable 5.2 · high |
| **WP-S11** | Stamps tool + picker (`sketch.stamps`), drag-trail stamping, seeded tilt, symmetry-aware; provenance entries for stamp art. | S03, S08 | Undo/replay of stamps. Flag-matrix entries. | Fable 5.2 · medium |
| **WP-S12** | Magic brushes (Glitter, Rainbow, Chalk, Neon) and Watercolor with edge pass + `RuntimeXfermode`. | S09 | Each brush deterministic under replay. Frame time within budget. Owner visual sign-off. | Opus 5.5 · max |
| **WP-S13** | Colour picker (HSV), recents, in-canvas eyedropper, Android 17 system eye dropper integration (verify API). | S08 | Picker usable at the Large UI size. Eye-dropper button absent when the intent doesn't resolve. Flag tests. | Fable 5.2 · medium |
| **WP-S14** | Zoom/pan/rotate view + gesture arbitration (§5.2 rules), fit/reset, left/right-edge `systemGestureExclusion` only, bottom padded by `mandatorySystemGestures`. | S01, S08 | Gesture arbitration tests (150 ms / 24 dp rule). No accidental strokes on pinch start. No bottom exclusion requested. | Opus 5.5 · max |
| **WP-S15** | Layers panel (`sketch.layers`): add/delete/reorder/hide/merge/opacity, off-behaviour (incl. "no editable layer → new top layer"), parent "show all hidden layers". | S04, S08 | Off-behaviour tests §9.2. Reorder works without drag (buttons). | Fable 5.2 · high |
| **WP-S16** | Shapes and Text tools (text via core `KidTextField`, bundled fonts, 40-char limit, rasterise on ✓). | S03, S08 | Undo/replay. Text never leaves the device or appears in logs. Selection toolbar shows only Cut/Copy/Paste/Select all. | Fable 5.2 · high |
| **WP-S17** | Symmetry UI (`sketch.symmetry`): mode button, guides overlay. | S03, S08 | Guides hidden in exports. Flag tests. | Fable 5.2 · medium |
| **WP-S18** | Stylus pressure/tilt mapping per brush (`sketch.stylus_pressure`), hover ring, eraser-end auto tool. | S02a, S09 | Tests with synthetic stylus events. Constant width when the flag is off. | Fable 5.2 · high |
| **WP-S19** | Replay screen + `Replayer` (speeds, progress, truncated-history handling); Replay button in the gallery action sheet. | S05, S06b, S11, S12, S15, S16, S17, S18 | Pixel-identical replay test for a scripted all-tools session. Entry points gated. | Opus 5.5 · max |
| **WP-S20** | Photo background (`common.import_photos`): Photo Picker, hardened decode/downscale, locked photo layer. | S06a, S15 | Hardened decode fixtures. No `READ_MEDIA_*` in the merged manifest. URI not retained. | Opus 5.5 · max |
| **WP-S21** | App exits: Save to Photos + Share in the gallery action sheet, parent-area `.ora` export via SAF (PIN per action), Save all to Photos, FileProvider + explicit `FLAG_GRANT_READ_URI_PERMISSION`, share-cache cleanup rule (§8). | S06a, S06c, S07, M0 parental | `MissingExplicitUriGrant` lint clean. PIN required by default for Share and `.ora`. Cleanup: nothing deleted on return; >10 min deleted on `onStart`; all cleared on cold start. | Opus 5.5 · max |
| **WP-S22** | Performance: macrobenchmarks §9.4, baseline/startup profiles, memory soak, `<memory-budget>` / `MemoryBudgetManager` integration, front-buffer evaluation for dab brushes if latency is missed. | S01–S12 | All §11 budgets met or a documented deviation with owner sign-off. | Opus 5.5 · max |
| **WP-S25** | Crash-loop breaker: per-picture open counter persisted before open, 2 crashes within 60 s → gallery + "needs a grown-up" mark, parent export/delete path, diagnostics entry (no content). | S06a, S07 | Instrumented test with a deliberately crashing fixture; picture isolated; app usable. | Opus 5.5 · max |
| **WP-S23** | Test-suite completion: full flag matrix, screenshot matrix, accessibility pass (TalkBack labels, 200 % font, switch access). | all | §10 of 00 definition of done satisfied. Zero a11y lint errors. | Fable 5.2 · high |

(WP-S24 is intentionally unused; S25 was added after review.)

**Suggested order:** S01 → S02a → S02b → S03 → (S04, S06a, S07 in parallel) → S05 → S06b → S10b → S08 → S09 → S10 → S11 → S25 = **MVP**. Then S06c, S08b, S12–S21 (advanced; mostly parallel by feature), then S22–S23.
**NotePad dependency:** NotePad's ink WPs depend on **S02a + S02b only** (merged, with the module README). `:core:canvas` is SketchPad-only in v1.

---

## 11. Performance budgets (release build, mid-range 2024 reference device, e.g. Pixel 8a-class; tablet: Galaxy Tab S9 FE-class)

| Metric | Budget |
|---|---|
| Ink brush touch-to-pixel latency | ≤ 25 ms (front-buffered via Ink; measured with high-speed camera or `FrameMetrics` approximation, method **UNCONFIRMED**) |
| Dab brush latency | ≤ 2 frames (≤ 33 ms at 60 Hz, ≤ 17 ms at 120 Hz) |
| Frame rate while drawing / pan-zoom | Display refresh (60/90/120); slow frames < 1 % |
| Fill (2048×1536) | p95 ≤ 80 ms; coloring-page label fills ≤ 16 ms |
| Undo / redo | ≤ 50 ms |
| Editor open (3 layers) | ≤ 400 ms to first canvas frame; cold start to gallery ≤ 600 ms (§10.2 of 00) |
| Autosave | Off-main; never causes a frame > 32 ms |
| Memory (PSS) | Typical ≤ 200 MB; worst case ≤ 300 MB normal tier / ≤ 180 MB low tier |
| APK size | ≤ 25 MB download (Ink native libs + assets; vectors keep art small) |
| Idle gallery | 0 running animations, 0 recompositions/s |

---

## 12. Risks & mitigations; out of scope

### 12.1 Risks
| Risk | Likelihood | Mitigation |
|---|---|---|
| Ink 1.0 Compose API differs from the research notes (transform plumbing, overlay removal sync) | Medium | WP-S02a starts with an API spike. `InkCanvas` hides the details. Fallback: `InProgressStrokesView` via `AndroidView`. |
| Dab-brush latency feels laggy vs. Ink brushes | Medium | Prediction overlay. Front-buffer fallback (WP-S22). Keep dab brushes visually forgiving (textured edges hide lag). |
| `RuntimeXfermode` usage, or performance on some GPUs | Medium | Watercolor is Big-Kid-only and behind a flag. Fallback: pre-blend in the AGSL edge pass and commit with MULTIPLY. |
| Memory kills on low-RAM tablets (Android 17 limiter) | Medium | Budget tiers, spill, trim callbacks, crash-loop breaker (§6.11). |
| PNG encode time on autosave of dense layers | Medium | Dirty-layer-only saves, coalescing. Option to switch working layers to lossless WebP or raw+deflate tiles in v1.1 (format version bump). |
| Fill leaks on kids' scribbled outlines | High (it's kids) | Gap closing by default, "Fill gaps" control for Big Kid, instant undo. |
| Auto Backup quota exceeded | High for prolific kids | Parent notice + "Save all to Photos" (§7). |
| Art asset production delays (coloring pages and stamps) | Medium | Placeholder set in WP-S10. Art is a separate track. |

### 12.2 Out of scope for v1 / future ideas
- Smudge/blur tools; real wet-paint mixing; brush editor; custom brush import.
- Animation and flipbook (that's PixelPad's territory); video export of replays.
- Kid-facing `.ora` or PSD import; Ink 1.1 vector eraser; animated brushes.
- Stylus barrel-twist; "stylus only" mode; multi-touch collaborative drawing.
- Persisting undo across sessions; cloud anything (forbidden: fully offline).
- AR, camera tracing, and AI features of any kind.

# WP-S01 brief: `:core:canvas` foundations (SketchPad)

**Spec:** `docs/specs/01-catdad-sketchpad.md`: the §10 WP-S01 row (acceptance), §6.1 (the module layout: build only the
`document/`, `tiles/`, `view/` and `memory/` packages now, plus the Compositor), §6.3 (canvas size, view transform,
rotation and resizing), §6.4 (layers and compositing), §6.11 (memory budget), §9.1 (the TiledLayer, ViewTransform and
CanvasMemoryBudget tests), §11 (performance budgets) and §12 (risks). Also read 00 §2.1, §9 and §10.

Follow `_GENERIC-WP-BRIEF.md` and `SUBAGENT-BRIEFING.md` (binding).

**Model:** Opus 5.5 · max.

## Scope
- Create a new Android library module **`:core:canvas`** (package `studio.catdad.jr.core.canvas`) using the existing convention
  plugins (`catdad.android.library` + `catdad.security` + Robolectric/Compose as the other core modules do).
- **No dependency on `:core:ink` yet**: S02a/S02b build that later, and S03 wires them together.
- **`document/`:**
  - `CanvasDocument`, fixed size at creation, 4:3, orientation chosen at creation;
  - `LayerStack` (bottom → top order per §6.4; paper is procedural);
  - `Layer(id, kind, name, visible, opacity, locked)`;
  - `PaperSpec`, a data-only placeholder (WP-S10b fills it in).
- **`tiles/`:**
  - `TiledLayer`: 256×256 ARGB_8888 premultiplied tiles, allocated lazily; transparent tiles go back to the pool after a
    commit, found by an alpha scan of dirty tiles only; out-of-bounds writes are clipped;
  - `Tile`;
  - `TilePool`, bounded, with release on trim;
  - `DirtyRegion`, with tile-border maths.
- **`view/`:**
  - `ViewTransform`:
    - canvas↔screen `Matrix` with scale, translation, rotation and the fit state;
    - fit recomputed on resize while in fit, otherwise the canvas point under the viewport centre is kept;
    - scale clamped to [fit, 8×], rotation snapping, an accurate inverse;
    - fit is computed inside a supplied safe-drawing rect.
  - `CanvasView`, the Compositor composable:
    - draws paper, then the visible layers' non-null tiles under the view matrix, with layer opacity;
    - only tiles that intersect the viewport are drawn;
    - filtering is bilinear below 1× and none at 4× or more;
    - letterbox areas show `surfaceContainer`.
- **`memory/`:**
  - `CanvasMemoryBudget` with `probe()` (inputs injected for tests) → tier Normal/Low → long side, layer cap and undo
    caps per §6.3;
  - enforce the caps: `LayerStack` refuses to add past the layer cap; a document larger than the tier's long side is
    refused.
- **Hardening:**
  - Every size, index and coordinate input is validated: there must be no way to allocate more tiles than the document
    has, and no integer overflow in tile maths for any `Int` input.
  - Bitmaps are recycled or pooled.
  - No logging of content. Diagnostics events (if any) go only through `DiagnosticsEvent.define` with constant
    arguments.

## Acceptance
- All the §9.1 TiledLayer, ViewTransform and CanvasMemoryBudget tests, and property-style tests (random inputs) for:
  - the dirty-region maths;
  - the inverse-mapping accuracy;
  - zoom-centre preservation across resize, for every orientation × size combination.
- A Robolectric pixel test: the Compositor draws a 5-layer test document (some hidden, some at partial opacity) correctly
  under fit, zoom and rotation, and draws no tiles outside the viewport (counted).
- **Frame-rate target:** "≥ 60 fps on the reference emulator" can't be measured here, because no emulator or device is
  available. Add a Macrobenchmark or instrumented frame test, or at least a microbenchmark of the Compositor draw, that
  **compiles**, and mark the fps result UNCONFIRMED. Also give a JVM-side draw-cost estimate (tiles drawn per frame for
  a 2048×1536, 5-layer document).
- `catdad.security` passes for the new module, including the R8 audit and the guard checks.
- Both CI scripts print "ci: all checks passed".
- A module README section: add `docs/build/README.md` §3.9 `:core:canvas` covering the contract, the threading rules
  (which calls are main-thread only, and the tile ownership) and the memory rules.
- Plant at least 3 regressions and show each caught (then revert byte for byte and check sha256):
  - a tile allocated for an all-transparent write;
  - the inverse transform off by the rotation;
  - the layer cap not enforced.

## Out of scope
Ink, brushes, fill, undo, persistence, the editor UI (later WPs). Do not create `:sketchpad` yet (WP-S07).

# CatDad NotePad — App Spec (`:notepad`)

**Studio:** Cat Dad Studios · **Suite:** CatDad Jr · **Spec date:** 2026-12-07 · **Status:** Draft v1
**applicationId:** `studio.catdad.jr.notepad` · **Launcher label:** NotePad · **Store title:** CatDad NotePad
**Contract:** `00-shared-platform.md` (referred to as **"00"**). This spec only states what is different or
additional. Anything not mentioned here follows 00.

---

## 1. Summary & About tagline

CatDad NotePad is a **text-first** notes app for ages 4–9. The core experience is typing (on the
system keyboard) onto big, colourful "paper", with a curated emoji row, a picture-word bank for
pre-readers, and **read-aloud** so a child can hear what they wrote. Drawing (doodle blocks),
checklists, styling, notebooks, search, photos and export are add-ons that a parent switches on as
the child grows (00 §5). Fully offline, no microphone, no ML Kit, no network.

- **About tagline (00 §7.7):** "Write it. Hear it. Keep it."
- **Signature colour (00 §7.1):** Sunshine Yellow `#FFC21A` with Ink Blue `#2F5BEA` accent.
- **Reuses:** `:core:designsystem` (incl. the core **`KidTextField`**, M0 WP-C05), `:core:features`,
  `:core:parental`, `:core:storage`, `:core:diagnostics`, `:core:testing`, **`:core:speech`** (core
  `SpeechEngine`, M0 WP-C07), and **`:core:ink`** (doodle blocks), delivered by SketchPad's WP-S02a + WP-S02b.
- **NotePad does NOT use `:core:canvas`** (doodles are pure Ink vector strokes; no fill/raster layers).
  Everything raster NotePad needs (previews, export) goes through `:core:ink`'s `StrokeRasterizer`.

---

## 2. App-specific decisions & assumptions

### 2.1 Decisions made in this spec
| # | Decision | Rationale |
|---|---|---|
| D1 | **Block-based document model** (text, checklist, doodle, image blocks), not one big rich-text field. | Mixing ink/images with text inside one `BasicTextField` is not supported (inline content can't be edited inside the field). Blocks keep each editor simple, testable, and let disabled features degrade per block (00 §5.2 rule 4). Kids rarely need selection across blocks. |
| D2 | **Room 3 is the source of truth** for notes; attachments (ink, images) are files under `filesDir/creations/<noteId>/`. Working format per **00 §8.2 (amended)**: Room rows + attachment files, with the versioned manifest carried as DB columns (`formatVersion`); the interchange ZIP container `.catnote` is reserved for a future export/import feature. The index DB is named `notes.db` (acknowledged in 00 §8.1). Atomicity of 00 §8.4 is met by Room transactions + `AtomicFile` for attachments. | Text notes are small, frequently edited, searchable → a DB fits better than rewriting a ZIP on every keystroke debounce. |
| D3 | **Styling is in-house**: our own `SpanStore` (closed set of styles) applied to `BasicTextField(state = TextFieldState)` via `OutputTransformation` (`TextFieldBuffer.addStyle`, **UNCONFIRMED** exact API — see WP-N04a spike). `compose-rich-editor` only as a fallback after a dependency audit (00 §9.5). | No third-party runtime dep; spans stay in a format we control and can validate. |
| D4 | **Doodles open in a full-screen doodle editor**; in the note they render as a static preview. | Avoids touch conflicts between drawing and vertical scroll; gives small kids a big canvas. |
| D5 | **Emoji row uses system emoji only**, restricted to a curated list supported by the API 36 system font. No `emoji2-bundled` (~9–10 MB). | minSdk 36 ships a recent emoji font; curated list is tested in screenshot tests. |
| D6 | **No custom keyboard (IME).** We rely on the system keyboard and help pre-readers with the picture-word bank, emoji row, letter echo and read-aloud. | A custom IME is a separate system service with its own privacy/policy surface — out of scope. |
| D7 | **Privacy-first text input via the core `KidTextField`** (`:core:designsystem`, M0 WP-C05): `IME_FLAG_NO_PERSONALIZED_LEARNING`, Autofill exclusion, restricted text toolbar (Cut/Copy/Paste/Select all only), plain-text paste, no `contentReceiver`. NotePad's block editors build on it and only add NotePad-specific parts (spans, letter echo, block focus rules, the Q4 "let keyboard learn" setting passed through). | Stops the keyboard/autofill services from learning or storing a child's names/addresses, and closes the selection-menu exits (Share / Web search / Translate / `PROCESS_TEXT`). Same protection in every suite app. |
| D8 | **Empty notes are discarded** on exit (no text, no blocks with content). | Prevents gallery clutter from accidental "+" taps. |
| D9 | **Soft delete** with a parent-only "Recently deleted" (30 days) on top of 00 §5.4 `common.delete` (5 s undo snackbar). | Kids delete by accident; parents can rescue. |
| D10 | **TTS only with offline voices from system engines**, via the core `SpeechEngine` (`:core:speech`, M0 WP-C07: lazy init, offline-voice filter `Voice.isNetworkConnectionRequired == false` and not `KEY_FEATURE_NOT_INSTALLED`, engine chosen among `FLAG_SYSTEM` packages; the TTS `<queries>` lives in that library's manifest). NotePad adds only `ReadAloudController` and `LetterEcho` on top. | Keeps the "nothing leaves this device" promise as far as we can control; one implementation for the whole suite. |
| D11 | Image paste / keyboard "commitContent" stickers/GIFs are **not accepted** (`KidTextField` sets no `contentReceiver`); images enter only via the Photo Picker (00 §8.7). | Keyboard GIF/sticker search is a network feature of the IME; also keeps import hardening in one path. |
| D12 | **No studio-cat mascot in in-app art** (picture words, empty states, templates, loaders). Generic cats are fine. The mascot appears only on the About screen (00 §7.7). | Owner decision (00 §1). |
| D13 | **`common.save_to_gallery` defaults to off/off/off in NotePad** (per-app default override allowed by 00 §5.4). | `Pictures/` is shared storage readable by any app holding `READ_MEDIA_IMAGES`; a picture of a note exposes a child's writing. Parents opt in. |

### 2.2 Assumptions
- A 4–5-year-old mostly **can't spell**; the system keyboard is still their main input. The app helps with: picture words (tap a picture → its word is typed and spoken), emoji, letter echo (each typed letter is spoken), read-aloud, and very large text.
- Devices may lack an installed offline TTS voice for the child's language; read-aloud must degrade gracefully (feature UI stays but explains to the parent in the parent area; kid sees a "speaker is sleeping" icon state — no error text).
- v1 ships English only (word bank and templates are English); data model is locale-agnostic.

### 2.3 Open questions for the owner — **all decided: recommended default** (owner, 2026-12-07)
The owner kept every recommended default below; build exactly these. (Review finding #27 changed the
`common.save_to_gallery` default, which isn't one of these questions — see D13.)

| # | Question | **Decided** (recommended default) |
|---|---|---|
| Q1 | Editor body font: **Andika** (SIL OFL, school-style single-storey "a"/"g", made for early literacy) vs **Nunito** (suite UI font)? | **Andika** for note text; Nunito for UI chrome. |
| Q2 | Should "Little" (4–5) see notebooks, or one flat list of big cards? | **Flat list** for Little; notebooks from Growing (6–7). |
| Q3 | Keyboard autocorrect/suggestions for young kids: keep IME suggestions (help spelling) or turn autocorrect off (avoids surprising word swaps)? | Autocorrect **off** for Little/Growing, on for Big Kid via `note.spelling`. IME suggestion strip itself is controlled by the keyboard, not us. |
| Q4 | Turn off keyboard "personalized learning" (D7)? It protects privacy but the keyboard won't learn the child's common words. | **On** (no learning). Parent can turn learning back on in NotePad settings. |
| Q5 | Include notes (which may contain a child's personal info) in Android cloud backup (00 §8.8)? | **Include** (losing a diary upsets kids; backup is encrypted, user's own account). Owner may choose exclude — static XML, decided at build time. |
| Q6 | Letter echo (speak each typed letter) on by default for Little? | **On** for Little, off for others. |
| Q7 | Share formats allowed when `common.share` is on: picture, PDF, **plain text**? Plain text is the easiest way for a child's words to leave the device. | Picture + PDF allowed; plain text **off** until the parent enables it in NotePad settings. |
| Q8 | Voice typing (on-device `SpeechRecognizer`) as a future advanced feature? It requires `RECORD_AUDIO`, which 00 §9.1 forbids, and children's audio is sensitive under COPPA/Families. | **Not in v1.** Revisit only with an explicit override of 00 §9.1 and a privacy review. |
| Q9 | Illustrated sticker packs (custom art) in addition to emoji? | **v1.1** (art cost); v1 uses emoji + picture-word art only. |
| Q10 | "Secret notes" the child can hide from siblings (kid picture-lock)? | **Out of scope** for v1; parents can always open all notes. |

---

## 3. Core kid loop & screen map

### 3.1 Kid loop
1. Open app → **My Notes** (grid of big note cards, newest first, a big "+" card first).
2. Tap "+" → new note on the default paper → cursor in the first text block, keyboard up.
3. Type (or tap picture words / emoji) → hear it (speaker button) → back → autosaved, "Saved!" burst.
4. Tap a card to continue a note.

### 3.2 Screen map (Navigation 3)
```
NotesHome (list; or Notebooks shelf if note.notebooks)
 ├─ Notebook (list of notes in a notebook)          [note.notebooks]
 ├─ Search                                         [note.search]
 ├─ NoteEditor(noteId)
 │   ├─ DoodleEditor(noteId, blockId)               [note.doodles]
 │   ├─ PictureWordsSheet                           [note.picture_words]
 │   ├─ TemplatePicker (on "+")                      [note.templates]
 │   └─ SaveShareSheet                               [common.save_to_gallery / common.share]
 ├─ ThemePicker                                     [common.kid_theme_picker]
 └─ ParentArea (00 §6.7) → NotePad settings, Recently deleted, About
```

### 3.3 Layouts
| Window | NotesHome | Editor |
|---|---|---|
| Compact (<600 dp) | 2-column card grid (Large UI size: 1 column if width < 400 dp) | Full screen; kid toolbar **docked above the keyboard** (rides `WindowInsets.ime`); paper fills width with 16 dp margins |
| Medium (600–840 dp) | 3-column grid | Full screen; toolbar as bottom bar; paper max width 720 dp, centred |
| Expanded (≥840 dp) | **List-detail**: note list pane (360 dp) + editor pane (Nav3 list-detail scene; `material3-adaptive-navigation3`, version **UNCONFIRMED** — fall back to a custom two-pane `SceneStrategy`) | Editor in detail pane; vertical tool rail on the trailing edge |

- **IME/insets:** edge-to-edge (00 §2.1). The editor root uses `Modifier.windowInsetsPadding(WindowInsets.safeDrawing)`; the toolbar uses `WindowInsets.ime.union(WindowInsets.navigationBars)` so it sits directly above the keyboard. The scrolling `Column` relies on `BringIntoViewRequester` behaviour of `BasicTextField` to keep the caret visible; add an explicit bring-into-view on block focus change. Hardware keyboard (tablets, desk mode — Android 17 no longer restarts on keyboard change): toolbar returns to the bottom bar.
- **Left-handed mirror (00 §6.7):** tool rail moves to the leading edge on Expanded; on Compact the toolbar item order is mirrored so the most-used buttons (Undo, Speaker) sit under the left thumb; the "+" card stays first in reading order.
- **Orientation:** all layouts work in portrait and landscape (00 §2.1).

---

## 4. Features

### 4.1 Base (always on — no flag)
| Feature | Details |
|---|---|
| Notes home | Card grid; card = paper colour + first ~40 chars (or first doodle preview) + tiny date; pinned (favourites) first when `note.favorites` on. Empty state: friendly illustration + big "+" (no text required). |
| Create / open / autosave | Debounced autosave 1.5 s after last change + `onStop` + on back (00 §8.4). Empty notes discarded (D8). |
| Big text editor | One text block per new note; body size from UI size (00 §7.3): Large 28 sp, Medium 24 sp, Standard 20 sp; line height 1.5×. |
| Text size (per note) | "Aa" button cycles 3 note-wide scales (1.0×, 1.25×, 1.5×). Stored per note. |
| Paper | 8 paper colours (pastel, contrast-checked against text colour), styles: plain, **lined** (default), dotted. Lines drawn aligned to text baselines (§6.8). |
| Undo / redo | Big, always visible (00 §7.4 `UndoRedoPair`), note-level coordinator (§5.4). |
| Kid mute, theme, Grown-ups button | Per 00 §5.4/§6.1/§7.6. |
| Delete | Per `common.delete` (00 §5.4) + soft delete (D9). |

### 4.2 Advanced FeatureKey table
Defaults are **Little / Growing / Big Kid** (00 §5.3). "Off-behaviour" follows 00 §5.2 rule 4 (data never deleted; UI and all entry points gone).

| id | L/G/B | What it adds | Off-behaviour | requires |
|---|---|---|---|---|
| `note.emoji_row` | on/on/on | A scrollable row of ~48 curated emoji (feelings, animals, food, weather, objects) above the keyboard; tap inserts at caret. Long-press = spoken name (if `common.spoken_labels`). | Row removed. Existing emoji in text unchanged. | — |
| `note.picture_words` | on/on/off | "Picture words" button opens a sheet: ~120 illustrated words in 8 categories (family, animals, feelings, colours, food, places, actions, things). Tap → inserts the word (+ trailing space) and speaks it (child-requested speech: governed by this flag, not by kid mute — 00 §5.4 sound rule). Art: no studio-cat mascot (D12). | Button/sheet removed. Inserted words are plain text — unaffected. | — |
| `note.letter_echo` | on/off/off | Speaks each single typed letter/digit (letter name) via TTS. It's *automatic* speech, so it's silenced by the kid mute button and unavailable when `common.sounds` is off (00 §5.4 sound rule). | No echo; TTS not initialised for it. | `common.sounds` |
| `note.read_aloud` | on/on/on | Speaker button reads the note (or the selection) aloud with **word highlighting**; tap again to stop. Speed from parent setting (default 0.85× Little, 0.9× Growing, 1.0× Big Kid). Speech the child *explicitly asks for*, so it's governed by this flag only (not by kid mute / `common.sounds`, 00 §5.4 sound rule). | Speaker button removed; TTS not initialised unless another TTS feature is on. | — |
| `note.text_style` | off/on/on | Style toolbar for the selection / typing position: **bold**, underline, *italic* (Big Kid only), text colour (12-colour kid palette, patterned swatches), highlight (6 colours), size (S/M/L/XL). Hardware-keyboard shortcuts Ctrl+B / Ctrl+I (Big Kid) / Ctrl+U. | Toolbar removed **and hardware shortcuts (Ctrl+B/I/U) do nothing**. Existing styles keep rendering and are preserved; typing inside a styled run continues it (normal span behaviour); no way to add/remove styles. | — |
| `note.checklists` | off/on/on | "List" block: items with big round checkboxes; Enter adds an item; checked items get a strike-through + pop sound. | Can't insert new list blocks; existing list blocks still render, **items can still be ticked/unticked and their text edited** (interaction, not creation), but "add item" is removed: **Enter at the end of a checklist item moves focus to the next block** (creating a text block after the list if none exists) instead of adding an item. | — |
| `note.doodles` | on/on/on | "Draw" button inserts a doodle block → full-screen DoodleEditor (12 colours, 3 sizes, marker brush, whole-stroke eraser, undo/redo, 3 heights: small/medium/tall). | Can't insert or edit doodles; existing doodles render read-only from their cached preview. | — |
| `note.stylus` | off/off/on | In DoodleEditor: pressure pen + highlighter brushes, stylus-eraser end (`TOOL_TYPE_ERASER`), palm rejection, hover preview. | Stylus-specific brushes removed; existing strokes keep their brush and render normally; stylus works as a finger with the marker. | `note.doodles` |
| (`common.import_photos`) | off/off/on (00) | "Photo" button inserts an image block via Photo Picker (00 §8.7); optional caption line. | Can't add images; existing images render. | — |
| `note.title` | off/on/on | Optional title line at the top of a note (big, bold); shown on cards. | Title field removed; existing titles still shown on cards (read-only), cards otherwise show first words. | — |
| `note.favorites` | on/on/on | Star a note; starred notes pinned at top. | Star removed; list sorted by modified date only; star data kept. | — |
| `note.notebooks` | off/on/on | Notebooks shelf (coloured covers with an icon, no text needed); move note to notebook; "All notes" virtual notebook. | Home shows one flat list of all notes; notebook assignments preserved; no create/move UI. | — |
| `note.search` | off/off/on | Search screen: type a word → matching notes with the match highlighted. | Search button removed. | — |
| `note.templates` | off/on/on | "+" opens a template picker: Blank, **Diary** (auto date header + mood emoji row), **List** (checklist), **Story** (title + doodle + text), **Letter** ("Dear …" + sign-off). | "+" creates a blank note directly. Existing notes unaffected. | — (List/Story templates hidden if `note.checklists`/`note.doodles` off) |
| `note.word_count` | off/off/on | Small "42 words" chip in the editor top bar. | Chip removed. | — |
| `note.spelling` | off/off/on | Enables `KeyboardOptions(autoCorrectEnabled = true)` and sentence capitalisation on note fields; platform spell-check underline via the IME (no network from us). | `autoCorrectEnabled = false`; capitalisation stays `Sentences`. | — |
| `note.export_pdf` | off/off/off | Adds "PDF" as a format in the Save/Share sheet (save goes to `Downloads/CatDad NotePad/` via `MediaStore.Downloads`, no permission). | PDF option removed. | — (only reachable if `common.save_to_gallery` or `common.share` on) |
| (`common.save_to_gallery`) | **off/off/off (NotePad per-app default, D13)** | "Save as picture" renders the note to PNG(s) → Photos (00 §8.5). Parent setting explains that saved pictures are visible to other apps with photo access. | Button removed. | — |
| (`common.share`) | off/off/off (00) | Share sheet with formats allowed by the parent (Q7), PIN per use by default (00 §6.5). | Button removed. | — |

**Template ↔ flag rule:** a template that would create a block type whose flag is off is not shown (00 §5.2 rule 3: no entry point to a disabled feature).

### 4.3 App-specific parent settings (00 §6.7 item 5)
- Default paper colour & style; default note font (Q1); text-size default.
- Read-aloud: voice (offline voices only, from the core `SpeechEngine`, with "Test voice"), speed slider (0.6–1.2×), "Check offline voices" status + button opening system TTS settings (`Intent("com.android.settings.TTS_SETTINGS")` — action string **UNCONFIRMED**, verify at implementation). It leaves the app, so it goes through the **per-action parent PIN gate** (00 §6.5), is resolve-checked first (`PackageManager.resolveActivity`; button hidden if nothing resolves) and launched inside `try/catch (ActivityNotFoundException, SecurityException)`.
- Keyboard: "Let the keyboard learn words" (Q4, default off).
- Share formats: picture / PDF / plain text (Q7).
- **Recently deleted** (30 days): restore / delete forever (typed confirmation for "Delete all").
- Storage used.

---

## 5. UX detail

### 5.1 Editor layout (Compact, keyboard up)
```
┌──────────────────────────────────────────┐
│ ←  [title?]        [42 words] [🔇] [Aa]  │  top bar (Back, optional title, word count, mute, note size)
│ ┌──────────────────────────────────────┐ │
│ │  paper (lined), blocks scroll here   │ │
│ │  Today I saw a 🐱 cat_               │ │
│ └──────────────────────────────────────┘ │
│ [😀 🐶 🌞 🍕 ❤️ ⭐ … emoji row →]          │  note.emoji_row
│ [↶][↷] [🔊] [🖼 words] [✏️ draw] [☑] [B] [📷] │  kid toolbar (flex, only enabled tools)
├──────────────────────────────────────────┤
│            system keyboard               │
└──────────────────────────────────────────┘
```
- Toolbar is a `FlexBox`/`Row` with `Arrangement.spacedBy` (00 §5.2 rule 2); with few tools enabled (Little) buttons grow to the "Primary" size; overflow beyond one row goes to a "more" (•••) sheet only on Compact with ≥ 7 tools.
- Insert actions (Draw / List / Photo) insert a block **after the focused block** (splitting the text block at the caret if the caret is mid-text).
- Each non-text block has a small handle with "move up / move down / delete block" (big buttons, no drag required; drag-to-reorder is an extra for Big Kid, not required).

### 5.2 Toolbar per preset (with default flags)
| Preset | Toolbar | Above keyboard |
|---|---|---|
| Little | Undo, Redo, Speaker, Picture words, Draw | Emoji row |
| Growing | Undo, Redo, Speaker, Picture words, Draw, List, Style | Emoji row |
| Big Kid | Undo, Redo, Speaker, Draw, List, Style, Photo | Emoji row; word count chip in top bar |

### 5.3 Autosave
- `NoteEditorViewModel` holds the editable model; changes push to a `MutableStateFlow<EditSession>`; a `debounce(1500)` collector writes via `NoteRepository.save(note)` in one Room transaction (note row + block rows + FTS sync via external-content triggers).
- Attachments (doodle strokes, image files) are written by their own editors **before** the block row references them (write file → then DB), so a crash can never produce a dangling DB reference; orphaned files are swept on start (§6.4).
- `onStop` → immediate flush (cancel debounce, `withContext(NonCancellable)`).

### 5.4 Undo / redo
- Text edits: each text block's `TextFieldState.undoState` (stable).
- Structural ops (insert/move/delete block, checklist tick, style apply/remove, paper change, note size): note-level `HistoryStack` (max 100 entries).
- `UndoCoordinator` keeps a global, time-ordered list of "who changed last" (block id or structural); the big Undo button undoes the most recent change across both. Coalescing: typing bursts are coalesced by `TextFieldState`; style changes coalesce within 500 ms.
- Undo history is **in-memory only** (not persisted); cleared when leaving the note.

### 5.5 Sounds & haptics (00 §7.6)
| Event | Sound | Haptic |
|---|---|---|
| Insert emoji / picture word | pop | `SegmentTick` |
| Tick checklist item | pop + sparkle | `Confirm` |
| Undo / redo | whoosh | `SegmentTick` |
| Save as picture done | save-chime + `CelebrationBurst` | `Confirm` |
| Delete (kid) | boop | `Reject` |
- Haptic types via Compose `LocalHapticFeedback` (`HapticFeedbackType.Confirm/Reject/SegmentTick` — which Compose version added these is **UNCONFIRMED**; fall back to `LongPress`/`TextHandleMove` if missing).
- No sound per keystroke (the IME has its own).
- **Sound rule (00 §5.4):** kid mute + `common.sounds` govern sound effects *and* automatic speech (letter echo, spoken labels on long-press). Speech the child explicitly asks for (read-aloud button, picture-word tap) is governed only by its own feature flag. No override of 00 needed.

### 5.6 Accidental-exit protection
- Back from editor = flush save → return to list with a small "Saved!" burst on the card (predictive back shows the list; no confirmation dialog — nothing is ever lost).
- Back from NotesHome exits the app normally (00 §2.1).
- Doodle editor back = keep strokes and return to the note (no discard prompt; "delete doodle" is an explicit block action).
- Selection handles and long-press text menu: allowed (copy/paste are useful) but the menu is the core `KidTextField` toolbar: **Cut / Copy / Paste / Select all only** — no Share, Web search, Translate or `PROCESS_TEXT` actions from other apps (those would be ungated exits, 00 §9.4). **Paste is plain-text only** (§8.2).

---

## 6. Technical architecture

### 6.1 Modules & packages
```
:notepad
  studio.catdad.jr.notepad
    app/            NotePadApp, MainActivity, nav (Nav3 keys), DI modules
    data/db/        Room 3 database, entities, DAOs, FTS, migrations
    data/repo/      NoteRepository, NotebookRepository, AttachmentStore, SearchRepository
    model/          NoteDoc, Block (sealed), StyledText, SpanStore, payload serializers
    editor/         NoteEditorScreen, BlockEditors (built on core KidTextField), UndoCoordinator, Toolbar
    doodle/         DoodleEditorScreen (uses :core:ink)
    speech/         ReadAloudController, LetterEcho (on top of :core:speech SpeechEngine)
    words/          PictureWord catalog (bundled JSON + vector drawables)
    export/         NoteRenderer (StaticLayout + CanvasStrokeRenderer), PngExporter, PdfExporter
    home/ search/ notebooks/ templates/ parent/
```

### 6.2 Room 3 schema (`notes.db`, `androidx.room3`, `BundledSQLiteDriver`, KSP)
```kotlin
@Entity(tableName = "notebook")
data class NotebookEntity(
  @PrimaryKey val id: String,          // UUID v4
  val name: String?,                   // optional; covers work without text
  val coverColor: Int,                 // palette index 0..11
  val iconId: String,                  // bundled icon key
  val sortOrder: Int,
  val createdAt: Long, val modifiedAt: Long,
)

@Entity(tableName = "note",
  foreignKeys = [ForeignKey(NotebookEntity::class, ["id"], ["notebookId"], onDelete = SET_NULL)],
  indices = [Index("notebookId"), Index("modifiedAt"), Index("deletedAt")])
data class NoteEntity(
  @PrimaryKey val id: String,
  val notebookId: String?,
  val title: String?,                  // note.title
  val bodyPlain: String,               // denormalised plain text of all text/checklist blocks, '\n'-joined (FTS + previews)
  val paperColor: Int, val paperStyle: Int, val textScale: Float, val fontKey: String,
  val isFavorite: Boolean,
  val previewPath: String?,            // cached card thumbnail (doodle-only notes)
  val formatVersion: Int,              // document model version (starts at 1)
  val createdAt: Long, val modifiedAt: Long,
  val deletedAt: Long?,                // soft delete (D9)
)

@Entity(tableName = "block",
  foreignKeys = [ForeignKey(NoteEntity::class, ["id"], ["noteId"], onDelete = CASCADE)],
  indices = [Index(value = ["noteId", "position"])])
data class BlockEntity(
  @PrimaryKey val id: String,
  val noteId: String,
  val position: Int,                   // dense 0..n-1, rewritten on reorder (notes are small)
  val type: Int,                       // 1 TEXT, 2 CHECKLIST, 3 DOODLE, 4 IMAGE
  val payload: String,                 // JSON (kotlinx.serialization), see §6.3
)

@Fts5(contentEntity = NoteEntity::class, tokenizer = "trigram")   // exact Room 3 FTS5 annotation params UNCONFIRMED
@Entity(tableName = "note_fts")
data class NoteFts(val title: String?, val bodyPlain: String)
```
- External-content FTS5 over `note(title, bodyPlain)`; Room keeps it in sync (triggers). If Room 3's `@Fts5` lacks external-content/trigram options, create the virtual table + triggers in a `RoomDatabase.Callback`/migration with raw SQL (`CREATE VIRTUAL TABLE note_fts USING fts5(title, bodyPlain, content='note', content_rowid='rowid', tokenize='trigram')`). Note: external content needs an integer rowid — `note` keeps SQLite's implicit `rowid` (do **not** declare `WITHOUT ROWID`).
- `room.schemaLocation` → `notepad/schemas/` committed; every schema change ships an auto-migration or hand migration + `MigrationTestHelper` test.
- Limits (enforced in repository, validated on load): ≤ 100 blocks/note, ≤ 20,000 chars per text block, ≤ 50,000 chars per note, ≤ 300 checklist items/note, ≤ 20 images/note, ≤ 30 doodles/note.

### 6.3 Document model & payloads
```kotlin
sealed interface Block { val id: String }
data class TextBlock(override val id: String, val text: StyledText) : Block
data class ChecklistBlock(override val id: String, val items: List<CheckItem>) : Block
data class CheckItem(val id: String, val text: StyledText, val checked: Boolean)
data class DoodleBlock(override val id: String, val strokesFile: String, val previewFile: String,
                       val height: DoodleHeight, val background: Int?) : Block
data class ImageBlock(override val id: String, val imageFile: String, val widthPx: Int,
                      val heightPx: Int, val caption: String?) : Block

data class StyledText(val text: String, val spans: List<StyleSpan>)
data class StyleSpan(val start: Int, val end: Int, val style: StyleKey)   // UTF-16 offsets, [start, end)
sealed interface StyleKey {          // CLOSED set — no arbitrary SpanStyle from disk
  data object Bold; data object Italic; data object Underline
  data class Color(val index: Int)   // 0..11 kid palette
  data class Highlight(val index: Int) // 0..5
  data class Size(val step: Int)     // 0=S,1=M,2=L,3=XL
}
```
- JSON payload via kotlinx.serialization with a `type` discriminator **we** control (sealed classes registered at compile time; no class names from input). `ignoreUnknownKeys = true`.
- **Validation on load** (corruption/restore safety, 00 §8.3): spans clamped to `0 ≤ start < end ≤ text.length`, unknown style keys dropped, palette indices clamped, files referenced must be inside `filesDir/creations/<noteId>/` (canonical-path check), limits from §6.2. A note failing validation is opened read-only with the invalid parts dropped and a diagnostics entry; never crash.
- `bodyPlain` = text blocks + checklist item texts joined by `\n`, recomputed on every save.

### 6.4 Attachment storage
- Layout: `filesDir/creations/<noteId>/ink/<blockId>.ink`, `…/ink/<blockId>.png` (preview), `…/img/<blockId>.webp`.
- Ink: `:core:ink` `StrokeCodec` (wrapping androidx.ink storage `encode`/`decode` — delta-compressed protobuf of `StrokeInputBatch` + our brush metadata header with stock brush family versions). Files written with `AtomicFile`. Stored as files, **not DB BLOBs** (keeps `notes.db` small; avoids CursorWindow limits).
- Images: imported via `:core:storage` importer (00 §8.7/§8.3) → downscaled to max 2048 px long edge → saved as lossy WebP q=85 (photos). No EXIF retained (re-encode drops it).
- Orphan sweep on app start (off main thread): delete attachment files not referenced by any block of a non-purged note; purge soft-deleted notes older than 30 days (rows + folders).

### 6.5 Editor implementation
- Each text block = the core **`KidTextField`** (`:core:designsystem`, a `BasicTextField(state = TextFieldState, …)` wrapper with the D7 protections built in), given NotePad's `inputTransformation`, `outputTransformation`, `textStyle`, `keyboardOptions`, `onTextLayout`.
- **`SpanStore`** per text block holds `List<StyleSpan>`; an `InputTransformation` observes `TextFieldBuffer.changes` (ChangeList) to shift/extend/split spans on insert/delete (standard rules: insertion at a span's end extends it when "typing style" is active; deletion shrinks; empty spans removed). The same transformation enforces per-block char limits and plain-text paste (§8.2).
- `OutputTransformation` applies `SpanStore` styles to the visual text (`TextFieldBuffer.addStyle(SpanStyle, start, end)` — **UNCONFIRMED** API; WP-N04a is a 1-day spike to confirm. Fallbacks in order: (a) Compose 1.13 TextFieldState styled-text APIs, (b) audited `compose-rich-editor` core module, (c) View `EditText` with `Spannable` via `AndroidView`).
- Read-aloud highlight is a **transient** style from `ReadAloudController` merged in the `OutputTransformation` (never saved).
- Focus moves between blocks: Enter at end of a checklist item adds an item **only when `note.checklists` is on** (otherwise it moves focus to the next block, §4.2); Backspace at start of an empty block deletes it and moves focus up; arrow keys (hardware keyboard) cross block boundaries.
- Hardware-keyboard style shortcuts (Ctrl+B/I/U) are handled in an `onPreviewKeyEvent` that is only attached when `note.text_style` is on; when off they are consumed as no-ops (never reach a platform default that could style text).
- Container: `Column(Modifier.verticalScroll())` rather than `LazyColumn` (focused text fields inside lazy lists lose focus/IME when scrolled off; notes are capped small enough, §6.2).
- `KeyboardOptions(capitalization = Sentences, autoCorrectEnabled = note.spelling, keyboardType = Text, imeAction = Default)`.
- **IME privacy (D7):** provided by `KidTextField` (its `InterceptPlatformTextInput` wrapper sets `IME_FLAG_NO_PERSONALIZED_LEARNING`; exact wrapper shape **UNCONFIRMED**, verified in M0 WP-C05). NotePad only passes the Q4 parent setting ("Let the keyboard learn words", default off) through `KidTextField`'s `allowPersonalizedLearning` parameter.
- **Autofill exclusion:** provided by `KidTextField` / the core activity base (`importantForAutofill = IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS` on the root `ComposeView`); NotePad sets no `contentType` semantics on note fields.

### 6.6 Doodle blocks (`:core:ink` contract — delivered by SketchPad WP-S02a + WP-S02b, see 01 §10)
These are the **canonical `:core:ink` API names** (SketchPad's spec uses the same names). NotePad depends
on nothing else from SketchPad and does **not** depend on `:core:canvas`.
| API | Purpose |
|---|---|
| `InkCanvas(strokes, brush, onStrokesFinished, modifier, inputMode)` composable wrapping `InProgressStrokes` + finished-stroke rendering | DoodleEditor surface |
| `KidBrushCatalog` exposing `marker` (base), `pressurePen` + `highlighter` (stylus), each with versioned stock families (e.g. `MarkerVersion.V1`) | Stable re-render across library upgrades |
| `StrokeCodec.encode(List<Stroke>): ByteArray` / `decode(ByteArray): List<Stroke>` with a versioned header carrying **brush metadata** (family id + version, colour, size per stroke) and limits enforced on decode (max 2,000 strokes, max 8 MB per blob) | Doodle file storage |
| `StrokeRasterizer.render(strokes, android.graphics.Canvas, transform)` (via `CanvasStrokeRenderer`; lives in `:core:ink`) | Preview PNG + export |
| `WholeStrokeEraser.hitTest(strokes, path)` | Eraser tool |
| Palm rejection + `TOOL_TYPE_ERASER` handling in the input layer | `note.stylus` |

- Doodle canvas logical size fixed per height: small 1024×512, medium 1024×768, tall 1024×1280 units; rendered scaled to the note width (aspect preserved).
- On DoodleEditor exit: encode strokes → `AtomicFile`; render preview PNG at 2× note width (max 2048 px) → `AtomicFile`; then update block row.

### 6.7 Speech (`speech/` on top of `:core:speech`)
- **Core (M0 WP-C07, not built here):** `SpeechEngine` interface (fakeable) over `TextToSpeech` with lazy init, engine selection among `FLAG_SYSTEM` TTS packages, the offline-voice filter (`!isNetworkConnectionRequired`, not `KEY_FEATURE_NOT_INSTALLED`, matching language; prefer highest `quality`, lowest `latency`), persisted voice choice, `LANG_MISSING_DATA` / `LANG_NOT_SUPPORTED` handling, and the TTS `<queries>` entry in the library manifest. Also used for `common.spoken_labels` in every app.
- **NotePad uses it** only when a TTS-using feature is on (`note.read_aloud`, `note.letter_echo`, `note.picture_words`, `common.spoken_labels`); `shutdown()` in `onStop`. If no offline voice: TTS features show the "sleeping speaker" state and the parent area explains how to install an offline voice.
- `ReadAloudController`: speaks block by block; text split at sentence boundaries into chunks ≤ `TextToSpeech.getMaxSpeechInputLength()` (min(that, 1,000) chars); utterance id = `"$blockId:$chunkStart"`; `UtteranceProgressListener.onRangeStart(id, start, end, frame)` maps to block offsets → highlight. `setSpeechRate` from settings. Stops on navigation away, on `onStop`, and when the child taps the speaker again.
- `LetterEcho`: from the text block's `InputTransformation`, when a change list contains exactly one inserted code point that is a letter/digit, enqueue it with `QUEUE_FLUSH` (so fast typing doesn't pile up); muted by the kid mute button.
- Sound rule (00 §5.4, no override): kid mute and `common.sounds` govern sound effects and **automatic** speech (letter echo, spoken labels). **Child-requested** speech (read-aloud button, picture-word tap) is governed only by its own flag (`note.read_aloud`, `note.picture_words`). If `common.sounds` is off, letter echo is unavailable (`requires`).

### 6.8 Paper rendering
- `Modifier.drawBehind` on each text block draws ruled lines using the block's `TextLayoutResult` (from `onTextLayout`): one line per visual line baseline + continuing at the same pitch to fill the block's height; dotted style uses `PathEffect.dashPathEffect`. Line pitch is fixed by `LineHeightStyle` + `lineHeight` so lines don't jump when emoji are inserted.
- Paper colour is the note background; text colour chosen per paper for ≥ 4.5:1 contrast (tested in screenshot tests).

### 6.9 Export pipeline (`export/`)
- `NoteRenderer` draws a note to an `android.graphics.Canvas` **without Compose** (deterministic, works off-main-thread): text/checklists via `StaticLayout` with `StyleSpan`/`UnderlineSpan`/`ForegroundColorSpan`/`BackgroundColorSpan`/`AbsoluteSizeSpan` mapped from `StyleKey`, bundled font `Typeface`s, paper background + lines, checkboxes as vector icons, doodles via `StrokeRasterizer`, images via `drawBitmap` (decoded with `ImageDecoder` at target width).
- **PNG** (`common.save_to_gallery`): width 1080 px; pages split every 4,096 px of height (≤ ~17.7 MB per bitmap); multi-page notes save as `NotePad_<yyyyMMdd_HHmmss>_1.png`, `_2.png`… (no title in file names — privacy, 00 §8.5). MediaStore `Pictures/CatDad NotePad/`.
- **PDF** (`note.export_pdf`): `android.graphics.pdf.PdfDocument`, page size from locale (A4 595×842 pt or Letter 612×792 pt), 36 pt margins, paginated by `StaticLayout` line boundaries (blocks taller than a page are split; doodles/images scaled to fit a page). No title/author metadata written. Saved to `MediaStore.Downloads` `Download/CatDad NotePad/` or shared via FileProvider.
- **Plain text** (share only, if parent allows, Q7): `bodyPlain` with checklist items prefixed "☐/☑".
- All exports run on `Dispatchers.Default`, cancellable, with a kid-friendly progress animation. Temp files in `cacheDir/share/`: **on each `onStart`, delete files older than 10 minutes; on cold start, clear the folder entirely** (never delete right after the share sheet returns — receiving apps often read the URI later).

### 6.10 Memory budget
- Steady state editing: ≤ 150 MB PSS. Images in the editor decoded at display size (`ImageDecoder.setTargetSize` to block width); doodle previews loaded at display size; LRU (≤ 24 MB) for card thumbnails on home.
- Export peak: one page bitmap at a time (≤ 18 MB) + one image decode.
- Android 17 memory limiter (00 §2.1): `onTrimMemory` clears thumbnail LRU and decoded previews.

---

## 7. Manifest & permissions

Authored from the **M0 security-plugin manifest/backup-rule templates (WP-C01)**; any deviation needs an
Opus review (see WP-N01).

```xml
<manifest>
  <!-- No <uses-permission> of our own. VIBRATE: NOT used — NotePad never calls Vibrator directly;
       haptics go through LocalHapticFeedback only. (00 §9.1 permits VIBRATE only if Vibrator is used
       directly; if a future WP does, add it here and to the allowlist.) -->
  <!-- No TTS <queries> here: it is merged from :core:speech's library manifest (M0 WP-C07). -->
  <application
      android:allowBackup="true"
      android:dataExtractionRules="@xml/data_extraction_rules"
      android:intentMatchingFlags="enforceIntentFilter"
      android:enableOnBackInvokedCallback="true"
      android:resizeableActivity="true">
    <activity android:name=".app.MainActivity" android:exported="true"
        android:windowSoftInputMode="adjustResize"> <!-- MAIN/LAUNCHER only; no other intent filters, no deep links -->
    </activity>
    <provider android:name="androidx.core.content.FileProvider"
        android:authorities="studio.catdad.jr.notepad.fileprovider"
        android:exported="false" android:grantUriPermissions="true">
      <meta-data android:name="android.support.FILE_PROVIDER_PATHS" android:resource="@xml/file_paths" />
    </provider>
  </application>
</manifest>
```
- `file_paths.xml`: only `<cache-path name="share" path="share/" />`.
- **Allowed permissions list for the 00 §9.6 check: (empty)** — beyond the known-safe merged AndroidX entries that 00 §9.6 whitelists. `VIBRATE` is not used (see comment above). Everything in 00 §9.1 forbidden; explicitly re-confirm `RECORD_AUDIO` absent (Q8).
- `data_extraction_rules.xml` (00 §8.8): include `notes.db` (+ `-wal`/`-shm` handled by Android backup of database domain), `files/creations/`, features DataStore; exclude `no_backup/` (parental), `files/diagnostics/`, `cache/`, thumbnails. (If owner picks "exclude notes" in Q5: exclude `notes.db` and `files/creations/`.)
- No ACTION_SEND/VIEW intent filters: NotePad **does not receive** shared text or files from other apps in v1 (smaller attack surface).

---

## 8. Security & privacy

### 8.1 Data sensitivity
Notes are the **most personal data in the suite**: children type names, school, address, feelings. Rules (in addition to 00 §9):
- Note text never appears in: file names, export metadata, logs (any build type — release strips logs; debug logs must not include text either), diagnostics, notifications (we have none), app shortcuts, `ApplicationExitInfo` descriptions, crash traces (no `toString()` of models containing text — model classes override `toString()` to redact).
- Search queries are not stored (no "recent searches").
- Card previews and recents thumbnails show content on-device only (acceptable).

### 8.2 Threat model
| Threat | Mitigation | 00 ref |
|---|---|---|
| Child's words leave the device | No `INTERNET`; share/save are parent-toggled; share is PIN-gated per use by default; plain-text share off by default (Q7). | §6.5, §9.1 |
| Keyboard/autofill services learn or store note text | Core `KidTextField`: `IME_FLAG_NO_PERSONALIZED_LEARNING` (D7, Q4); autofill excluded; no keyboard image/GIF content accepted (D11). | §9.4 |
| Text-selection menu as an ungated exit (Share, Web search, Translate, `PROCESS_TEXT` actions from other apps) | Core `KidTextField` restricted toolbar: Cut / Copy / Paste / Select all only (D7, §5.6). Instrumented test asserts no other menu items. | §6.5, §9.4 |
| TTS engine receives note text | Only system TTS engines (`FLAG_SYSTEM` selection in `:core:speech`); offline voices only (D10). Text goes to an on-device service; documented in privacy statement. Engine behaviour is outside our control (**UNCONFIRMED** that every engine honours offline-only for offline voices). | §9.3 |
| Child's writing in shared storage | `common.save_to_gallery` off by default in NotePad (D13); PDF to Downloads only via `note.export_pdf` (off in every preset). | §8.5 |
| FTS query injection / crash via MATCH syntax (`"`, `*`, `NEAR`, `:`) | Never concatenate SQL. Query sanitizer: normalise whitespace, strip control chars, cap 64 chars, split into tokens, each token wrapped as an FTS5 string `"…"` with internal `"` doubled, joined by space (implicit AND); bound as a parameter. Queries < 3 chars (trigram minimum) use `bodyPlain LIKE ? ESCAPE '\'` with `%`/`_`/`\` escaped. Fuzz-tested. | §8.3 |
| Malicious/corrupt data (restore from backup, disk corruption) | Payload validation & limits (§6.3); quarantine read-only open; Room migration tests; DB opened with integrity check on failure → diagnostics + recovery (Room 3.1 `allowDataLossOnRecovery()` is alpha → **not used**; instead export intact notes then rebuild). | §4, §8.3 |
| Huge paste (DoS / jank) | `InputTransformation` caps paste to remaining block capacity (max 20,000 chars); pasted rich text reduced to plain text. | §8.3 |
| Imported image attacks (huge/malformed) | Single import path through `:core:storage` importer (dimension caps, `ImageDecoder` target size, re-encode). | §8.3, §8.7 |
| Path traversal via attachment references | Block payload file names are generated by us (`<blockId>.ext`); on load, canonical path must be inside `filesDir/creations/<noteId>/`. | §8.3 |
| Kid deletes everything | Kid delete is per-note with undo (needs `common.delete`); bulk delete parent-only, typed confirmation; 30-day recently-deleted. | §5.4, §6.5 |
| Screen recording / content capture of notes | Not blocked (FLAG_SECURE only on parent screens, 00 §9.4) — parents may screenshot notes; Android 17 content capture can only be blocked by FLAG_SECURE. Accepted. | §9.4 |

### 8.3 Encryption at rest — decision: **no app-level encryption in v1** (00 §8.1)
- Android file-based encryption already protects `notes.db` and attachments when the device is locked/off.
- When the device is unlocked, the app opens without any child authentication (by design), so app-level encryption would not stop someone holding the unlocked device.
- SQLCipher would add a native library, key management (Keystore keys don't migrate → **backed-up/transferred notes would become unreadable**, contradicting Q5), and corruption/key-loss risk.
- Revisit only if a future feature adds a kid "secret notes" lock (Q10) — then encrypt only those notes with a Keystore-wrapped Tink AEAD key and exclude them from backup.

---

## 9. Testing plan (specifics on top of 00 §10)

| Area | Tests |
|---|---|
| SpanStore | Property-based fuzz: random sequences of insert/delete/replace/paste/style ops vs a reference model; invariants (sorted, non-overlapping per style type, within bounds, no empty spans). |
| Payload validation | Fixtures: out-of-range spans, unknown style keys, unknown block types, oversized texts, `../` file refs, missing files → opens read-only, no crash. |
| Room | DAO tests on JVM with bundled driver; FTS5 trigram search (substring, case-insensitive, misspelling-tolerant partial match); soft delete excluded from search; purge job; `MigrationTestHelper` for every schema version. |
| Search sanitizer | Fuzz with FTS operators, quotes, Unicode, emoji, 1–2 char queries, 10k-char input → no SQL errors, correct results. |
| Editor | Compose UI tests: typing, Enter/Backspace across blocks, insert block at caret (split), undo coordinator ordering across text + structural ops, plain-text paste, char limits, autosave debounce + `onStop` flush, empty-note discard, process-death restore (`StateRestorationTester` + saved note id). Enter at end of a checklist item with `note.checklists` off moves focus (no new item); Ctrl+B/I/U with `note.text_style` off leave spans unchanged. |
| IME / text field | Instrumented test asserting `EditorInfo.imeOptions` contains `IME_FLAG_NO_PERSONALIZED_LEARNING` when Q4 setting is off (pass-through to `KidTextField`); `autoCorrectEnabled` follows `note.spelling`; long-press text menu shows only Cut/Copy/Paste/Select all. (Core behaviour itself is tested in M0 WP-C05.) |
| Insets | Emulator screenshot tests with keyboard shown: toolbar directly above IME on phone portrait/landscape; caret never hidden behind keyboard. |
| Speech | With a `SpeechEngine` fake (voice filtering itself is tested in M0 WP-C07): chunking at sentence boundaries, `onRangeStart` → highlight offsets mapping across chunks, letter-echo debouncing, sound-rule semantics (kid mute silences letter echo/spoken labels but not read-aloud or picture-word taps). |
| Doodles | Codec round-trip (via `:core:ink` tests), limits, preview regeneration, read-only render when `note.doodles` off. |
| Export | Golden-image tests for `NoteRenderer` (all span types, checklists, doodle, image, 3 papers); pagination (PNG 4,096 px splits, PDF page breaks); no metadata in PDF; filenames contain no note text; MediaStore insert with `IS_PENDING`. |
| Flags | 00 §5.2 rule 7 matrix for every `note.*` key + common keys: no node with the feature's test tag, templates hidden when dependencies off, gestures/shortcuts inert. |
| Security | Manifest check (no permissions), FileProvider paths only `cache/share`, exported components = MainActivity only, backup rules exclude `no_backup/`. |
| Accessibility | TalkBack traversal of blocks; checklist items expose toggle state; read-aloud and TalkBack don't speak over each other (pause read-aloud when TalkBack is speaking — `AccessibilityManager.isTouchExplorationEnabled` → read-aloud uses `QUEUE_ADD` and stops on focus change). |

---

## 10. Work packages

Model policy (00 §12, `docs/agents/SUBAGENT-BRIEFING.md`): **Opus 5.5 @ max effort** for complex/risky work; **Fable 5.2** (effort as noted) for simpler UI work. Every WP brief includes the subagent briefing. All WPs depend on **M0 (00 §11)**: `:core:designsystem` (incl. `KidTextField`, WP-C05), `:core:features`, `:core:parental`, `:core:storage`, `:core:diagnostics`, `:core:testing`, `:core:speech` (WP-C07), and the security plugin + manifest/backup templates (WP-C01).

### M2 — MVP
| WP | Scope | Depends on | Acceptance criteria | Model / effort |
|---|---|---|---|---|
| **WP-N01** App scaffold | `:notepad` + `:notepad:baselineprofile` modules, manifest (§7) and backup rules **instantiated from the M0 WP-C01 templates** (no hand-written security config), FileProvider, Hilt, Nav3 keys/screens as stubs, `note.*` `FeatureKey` declarations with defaults (§4.2, incl. the D13 per-app default for `common.save_to_gallery`), parent-area hook-up, About screen params (§1). | M0 (WP-C01, C03, C05) | Builds; 00 §9.6 security checks pass with empty permission allowlist; flags appear in parent area with correct preset defaults; **manifest + backup rules reviewed by an Opus 5.5 reviewer** (review note in `docs/reviews/`). | Fable 5.2 / medium (+ Opus 5.5 review of manifest/backup rules) |
| **WP-N02** Data layer | Room 3 DB (§6.2) incl. FTS5 trigram external-content table, DAOs, `NoteRepository` (transactional save, `bodyPlain` derivation), `AttachmentStore` (AtomicFile, canonical-path checks), soft delete + 30-day purge + orphan sweep, schema export + migration test harness. | WP-N01 | All §9 Room tests pass; save of a 100-block note ≤ 30 ms on emulator; purge/sweep tested; no main-thread DB access (StrictMode). | **Opus 5.5 / max** |
| **WP-N03** Document model & SpanStore | Sealed `Block` model, `StyledText`/`StyleKey`, kotlinx payload serializers, validation & limits (§6.3), `SpanStore` with edit shifting. | WP-N01 | Property-based fuzz suite green (≥ 10k random op sequences); validation fixtures green; model `toString()` redacts text. | **Opus 5.5 / max** |
| **WP-N04a** Editor spike | ≤ 1 day: confirm the styling API (`OutputTransformation.addStyle` vs the §6.5 fallbacks) on top of `KidTextField`, and transient highlight merging for read-aloud. Throwaway prototype + decision. | WP-N03, M0 WP-C05 | Decision recorded in this spec (§6.5) with the chosen API and a minimal passing test. | **Opus 5.5 / max** |
| **WP-N04b** Block editor + focus | `NoteEditorScreen` block column on `KidTextField`, `SpanStore` wiring via Input/OutputTransformations, focus/Enter/Backspace/arrow rules (incl. flag-gated Enter for checklists, §6.5), insert-at-caret split, char caps, plain-text paste, empty-note discard. | WP-N02, WP-N03, WP-N04a | Editor focus/typing tests (§9) green; no jank typing in a 20k-char block (Macrobenchmark < 1 % slow frames). | **Opus 5.5 / max** |
| **WP-N04c** IME, insets & paper | Toolbar docking above IME (`WindowInsets.ime`), bring-into-view on focus, hardware-keyboard mode, layouts per window class (§3.3), paper lines/colours (§6.8), Q4 pass-through to `KidTextField`, `note.spelling` keyboard options. | WP-N04b | IME/insets screenshot tests (§9) green on phone portrait/landscape + tablet; IME flag instrumented test green. | Fable 5.2 / high |
| **WP-N04d** Autosave + UndoCoordinator | Debounced autosave + `onStop` flush (§5.3), attachment-before-row ordering, `HistoryStack` + `UndoCoordinator` (§5.4), process-death restore. | WP-N04b | Autosave/undo-ordering/process-death tests (§9) green; no main-thread DB access. | **Opus 5.5 / max** |
| **WP-N05** Notes home | Card grid (Compact/Medium), list-detail on Expanded (§3.3), "+" card, open/create, `note.favorites`, kid delete via `common.delete` with undo snackbar, empty state, thumbnails LRU. | WP-N02 | Screenshot tests across window sizes/UI sizes; delete+undo works; list-detail keeps editor state on rotation. | Fable 5.2 / high |
| **WP-N06** Base kid tools | Kid toolbar (flex, per preset), note text size "Aa", paper colour/style picker, `note.emoji_row` (curated emoji list + render test), mute, theme, left-handed mirror, sounds/haptics (§5.5). | WP-N04c, WP-N04d | Flag-matrix tests for these keys; emoji screenshot test shows no tofu on API 36/37 emulators; left-handed screenshots. | Fable 5.2 / medium |
| **WP-N07** Speech (NotePad layer) | `ReadAloudController` with chunking + word highlighting, `note.letter_echo`, sound-rule semantics (§6.7), parent read-aloud settings (voice, speed, test, offline-voice status, PIN-gated TTS-settings link §4.3) — all on top of the core `SpeechEngine`. | WP-N04b, **M0 WP-C07** | §9 speech tests green; read-aloud highlights the correct word on emulator with an offline voice; with no offline voice, kid UI shows sleeping speaker, no crash; TTS-settings link requires PIN. | Fable 5.2 / high |
| **WP-N08** Parent settings & recently deleted | NotePad section of parent area (§4.3): defaults, keyboard learning toggle, share formats, recently deleted (restore / delete forever with typed confirmation), storage used. | WP-N02, M0 parental | Restores bring back note + attachments; delete-forever removes files; all actions behind the parent session. | Fable 5.2 / medium |
| **WP-N09** Hardening pass (MVP) | Security review of WP-N01…N08 against §8 and 00 §9: logging audit, redaction, paste limits, path checks, backup rules test, exported components test. | WP-N01…N08 | All §9 security tests green; written review notes appended to `docs/reviews/notepad-mvp-security.md`. | **Opus 5.5 / max** |

### M3 — Advanced (parent-toggled)
| WP | Scope | Depends on | Acceptance criteria | Model / effort |
|---|---|---|---|---|
| **WP-N10** Picture words | Word catalog (bundled JSON + ~120 vector illustrations, licence/provenance noted), category sheet, insert + speak. | WP-N06, WP-N07 | Flag-matrix green; every word has art + contentDescription; insertion respects caret/selection. | Fable 5.2 / medium |
| **WP-N11** Text styling | Style toolbar (bold/underline/italic(Big Kid)/colour/highlight/size), hardware shortcuts Ctrl+B/I/U (inert when flag off), selection & typing-style semantics, structural undo of style ops. | WP-N04b, WP-N04d | Styles survive save/reload; off-behaviour per §4.2 verified incl. inert shortcuts; colour-blind patterns on swatches. | Fable 5.2 / high |
| **WP-N12** Checklists | Checklist block editor, Enter/Backspace rules, tick animation/sound, off-behaviour (tick allowed, add removed, Enter moves focus). | WP-N04b, WP-N04d | Block tests green incl. flag-off Enter; TalkBack exposes toggle state. | Fable 5.2 / high |
| **WP-N13** Doodle blocks | DoodleEditor on `:core:ink` (§6.6), heights, eraser, previews, read-only render when off; `note.stylus` brushes + palm rejection. | WP-N04b, WP-N04d, **SketchPad WP-S02a + WP-S02b** (`:core:ink` only — not WP-S01 / `:core:canvas`) | Codec round-trip; preview regenerated on edit; stylus eraser works on S-Pen device; read-only when flag off. | **Opus 5.5 / max** |
| **WP-N14** Image blocks | Photo Picker insert (`common.import_photos`) through `:core:storage` importer, display-size decode, caption, delete/move. | WP-N04b, WP-N04d, M0 storage | Import hardening fixtures (oversized, corrupt) handled; EXIF absent from stored file. | Fable 5.2 / high |
| **WP-N15** Notebooks | Shelf UI, create/rename/recolour/delete notebook (contents move to "All"), move note, flat-list off-behaviour. | WP-N05 | Flag-matrix green; notebook delete never deletes notes. | Fable 5.2 / medium |
| **WP-N16** Search | Search screen, sanitizer (§8.2), highlighted results, short-query LIKE path. | WP-N02 | Sanitizer fuzz suite green; 1,000-note search ≤ 50 ms. | **Opus 5.5 / max** |
| **WP-N17** Templates, title, word count, spelling | Template picker (hidden templates per flags), diary date header + mood row, `note.title`, `note.word_count`, `note.spelling` keyboard options. | WP-N04c, WP-N12, WP-N13 | Template visibility rule tested; diary date localised. | Fable 5.2 / medium |
| **WP-N18** Export | `NoteRenderer`, PNG pagination + MediaStore save, PDF (`note.export_pdf`), plain-text share (Q7), share sheet via FileProvider + PIN gate, temp cleanup (10-min-on-`onStart` + clear-on-cold-start rule, §6.9). | WP-N11…N14 | Golden images green; no metadata/PII in files or names; share grants explicit; temp files cleaned per rule (never deleted on share-sheet return). | **Opus 5.5 / max** |

### M4 — Polish
| WP | Scope | Depends on | Acceptance criteria | Model / effort |
|---|---|---|---|---|
| **WP-N19** Performance | Baseline + Startup Profiles, Macrobenchmarks (cold start, open 10k-char note, typing frame metrics, home scroll with 500 notes, search). | all | Budgets in §11 met on reference emulator/device; profiles committed. | Fable 5.2 / high |
| **WP-N20** Polish & a11y | Screenshot suite (00 §10.1 matrix), sounds provenance, About/licences, TalkBack/Switch Access audit, font-scale 200 %. | all | Screenshot suite green; a11y checklist in `docs/reviews/notepad-a11y.md`. | Fable 5.2 / medium |

---

## 11. Performance budgets (release build, mid-range 2024 device; adds to 00 §10.2)

| Metric | Budget |
|---|---|
| Cold start to first frame (home with 200 notes) | ≤ 600 ms |
| Open note (10,000 chars, 5 doodles, 3 images) to editable | ≤ 300 ms (previews async) |
| Typing latency | no slow frames attributable to our transformations; `InputTransformation`/`OutputTransformation` work ≤ 1 ms per edit for a 20k-char block |
| Autosave transaction | ≤ 30 ms for a 100-block note (off main thread) |
| Search (1,000 notes) | ≤ 50 ms to results |
| Home scroll (500 notes) | < 1 % slow frames |
| PNG export (single page) | ≤ 1 s; PDF 10 pages ≤ 3 s |
| Memory | ≤ 150 MB PSS steady; ≤ 200 MB peak during export |
| APK size (release, universal) | ≤ 15 MB (Ink native libs + bundled SQLite + fonts + word art) |

---

## 12. Risks & mitigations; out of scope

### 12.1 Risks
| Risk | Impact | Mitigation |
|---|---|---|
| Styling API in `TextFieldState` world is weaker than expected (**UNCONFIRMED** `addStyle`) | Text styling feature slips | WP-N04a spike + ordered fallbacks (§6.5); styling is an advanced feature, MVP doesn't need it. |
| Room 3 `@Fts5` options (trigram/external content) differ from expectation | Search work | Raw-SQL virtual table + triggers via callback/migration (§6.2). |
| No offline TTS voice on device | Read-aloud/letter echo/picture-word speech silent | Graceful sleeping-speaker state; parent guidance to install an offline voice. |
| Kids struggle with system keyboard | Core loop frustration for 4–5s | Picture words, emoji, letter echo, huge text; Q8 voice typing only as a future, separately reviewed feature. |
| `:core:ink` APIs from SketchPad not ready | Doodles slip | Doodles are M3; MVP doesn't depend on Ink. The §6.6 API table is the shared contract delivered by WP-S02a + WP-S02b. |
| Core `KidTextField` / `SpeechEngine` (M0) don't fit NotePad's editor | Editor/speech rework | WP-N04a spike validates `KidTextField` extension points early; NotePad-specific needs are requested back to M0 owners rather than forked locally. |
| Focus/IME bugs with many blocks | Lost caret, keyboard flicker | Non-lazy `Column`, block caps, dedicated insets/IME tests on emulator. |
| `createOnDeviceSpeechRecognizer` deprecation (API "10000") | Only matters for future Q8 | Not used in v1. |

### 12.2 Out of scope for v1 / future ideas
- Voice typing / audio notes (needs `RECORD_AUDIO` override of 00 §9.1 + privacy review) — Q8.
- Illustrated sticker packs — Q9 (v1.1).
- Kid "secret notes" lock + per-note encryption — Q10.
- Handwriting-to-text recognition (ML Kit Digital Ink needs network model downloads + telemetry → excluded; revisit only with an offline, bundled, telemetry-free recogniser).
- `.catnote` export/import container (D2) and receiving shared text from other apps.
- Reminders/notifications (00 forbids notifications to children).
- Localisation beyond English (word bank, templates).
- Cross-app "insert drawing from SketchPad" (today: save drawing to Photos → import via Photo Picker when `common.import_photos` is on).

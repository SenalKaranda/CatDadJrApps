# Sounds

Every sound in CatDad Jr is **original and generated in this repository**. Nothing is recorded, sampled, downloaded
or taken from a sound library, so there is no third-party licence. Copyright Cat Dad Studios.

| Clip | Category (00-shared-platform §7.6) | What it is |
|---|---|---|
| `ds_sfx_tap.wav` | tap | one short damped tone |
| `ds_sfx_tool_select.wav` | tool-select | two quick rising notes |
| `ds_sfx_pop.wav` | pop | a fast upward sweep |
| `ds_sfx_save_chime.wav` | save-chime | a three-note bell arpeggio |
| `ds_sfx_undo_whoosh.wav` | undo-whoosh | filtered noise swept downwards |
| `ds_sfx_error_boop.wav` | error-boop | two low, soft notes going down |

- Location: `core/designsystem/src/main/res/raw/`.
- Format: WAV, 16-bit mono PCM, 22 050 Hz. Six clips, about 60 KB in all (the limit is 300 KB and ten clips per app).
- Generator: `core/designsystem/src/test/kotlin/studio/catdad/jr/core/designsystem/tools/SoundGenerator.kt`. Sine
  tones, pitch sweeps and noise from a fixed-seed generator, using only `StrictMath`, so the output is the same on
  every machine.
- `GeneratedSoundsTest` checks on every test run that the committed clips are exactly the generator's output. After
  changing the generator, rewrite them with
  `./gradlew :core:designsystem:testDebugUnitTest -Pcatdad.regenerate=true` and commit the result.

Spec note: 00-shared-platform §7.6 names OGG clips; the WP-C05 brief asks for synthesized WAV (no encoder needed, so
the clips can be generated and checked in the build). `SoundPool` plays both.

## Replacing a clip

The owner may replace any clip with a recorded or licensed one. Then: keep the resource name, keep it short, list its
source and licence in this file (custom or CC0 only), remove it from the generator and from `GeneratedSoundsTest`'s
expectations, and keep the total under 300 KB.

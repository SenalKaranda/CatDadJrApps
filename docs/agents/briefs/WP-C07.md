# WP-C07 brief: `:core:speech` (offline-only system TTS)

**Spec:** `docs/specs/00-shared-platform.md` §13 WP-C07 row (acceptance), §5.4 (`common.spoken_labels` and the **sound
rule**), §9.1/§9.2 (no new permissions; `<queries>` only for the TTS service), §10. Also read how SketchPad, PixelPad,
NotePad and the Launcher specs use speech (`grep -n -i "speech\|tts\|read-aloud\|spoken" docs/specs/*.md`), so that the
API covers letter echo, spoken labels and read-aloud with word highlighting. Follow `_GENERIC-WP-BRIEF.md` and
`SUBAGENT-BRIEFING.md`. Model: Opus 5.5 · max. An Opus review follows (no network voices, no data leaving the device).

## Reuse
- `:core:features` (`common.spoken_labels` and any app speech flags; `awaitLoaded`).
- `:core:designsystem`:
  - `AutomaticSpeechGate`, which `KidSounds` implements: the kid mute and `common.sounds`. **Automatic speech** (letter
    echo, spoken labels) must ask it.
  - **Requested speech** (read-aloud, tapping a picture word) bypasses mute but obeys its own flag.
  - `KidTextField(onSpeakLabel)` and the kit's `onSpeakLabel`/`onSpeakName` hooks. README §3.4 says how WP-C07 plugs in.
- `:core:testing`.

## Scope
1. **`SpeechEngine`**
   - **Lazy:** no `TextToSpeech` is constructed until a speech feature is on *and* speech is first needed. With
     `common.spoken_labels` off (and no other speech flag on), **no TTS is ever initialised**: test that the
     constructor factory is never called.
   - Shut it down on `onStop`/when idle (it can be revived later), and when every speech flag turns off.
2. **Engine selection**
   - Only engines whose package is a system app. Get them from `TextToSpeech.getEngines()`, then check
     `ApplicationInfo.FLAG_SYSTEM` (or `FLAG_UPDATED_SYSTEM_APP`) through the TTS-service `<queries>` element declared in
     this module's manifest, and nothing else. **No `QUERY_ALL_PACKAGES`.**
   - Pass the chosen engine's package to the `TextToSpeech` constructor.
   - The security plugin must accept the `<queries>` element. If it doesn't, stop and report; never weaken the check.
3. **Offline-only voices**
   - Pick a voice with `!isNetworkConnectionRequired` and without `KEY_FEATURE_NOT_INSTALLED` in its features, matching
     the app locale or language, with sensible fallbacks.
   - Never select a network voice, and set no `KEY_FEATURE_NETWORK_SYNTHESIS`. Check `Engine.KEY_FEATURE_*` names
     against the SDK with javap.
   - If only network voices exist, stay **silent** and expose a `SpeechAvailability` state (e.g. `NoOfflineVoice`,
     `NoEngine`, `Ready`) for the parent area's hint.
4. **API**
   - `speakLabel(text)` is automatic: it is gated by `AutomaticSpeechGate` and `common.spoken_labels`.
   - `echoLetter(char)` is automatic and gated the same way; it has its own app flag later.
   - `readAloud(text, onWord: (IntRange) -> Unit, onDone)` is requested speech: it ignores mute but must be gated by the
     caller's flag. Provide a way to pass that flag in, and fail closed if it is missing.
   - It reports word ranges through `UtteranceProgressListener.onRangeStart` and supports `stop()`.
   - `setRate` is clamped to a kid-friendly range.
   - Utterance IDs are random or counter-based and carry no text. **Never log the text.**
   - Queue policy: a new label interrupts (QUEUE_FLUSH); read-aloud can be stopped. Audio attributes are USAGE_MEDIA or
     ASSISTANCE_SONIFICATION as appropriate; decide and document.
5. **Wiring helpers**
   - A `KidSounds`/`AutomaticSpeechGate` bridge, and a composable or `CompositionLocal` provider so the kit's
     `onSpeakLabel` hooks reach `speechEngine::speakLabel`.
   - Document it in README (a new §3.5), including what WP-C08 and the apps must wire.

## Acceptance (from §13, all tested with a fake engine; Robolectric's ShadowTextToSpeech if it helps)
- With `common.spoken_labels` off, no TTS is initialised (and none starts later while the flag stays off).
- With only network voices, it is silent and the availability state reports the hint.
- A non-system engine is never chosen, even if it is the default.
- Muting (or `common.sounds` off) silences `speakLabel`/`echoLetter`, but `readAloud` still plays when its flag is on.
- Word-range callbacks arrive in order, and `stop()` works.
- No new permission; the merged manifest has only the TTS-service `<queries>`. Every catdad.security check passes.
- Both CI scripts print "ci: all checks passed".
- Plant regressions for: a network voice allowed, the system-engine check removed, init happening with the flag off,
  automatic speech ignoring mute. Each must be caught, then reverted.

## Out of scope
App-specific speech features (NotePad read-aloud UI, letter echo settings) and the parent-area hint UI (WP-C08 shows
it from `SpeechAvailability`).

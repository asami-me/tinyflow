# TinyFlow Architecture

This document is the maintainer map of the Android app. For the current release snapshot,
debugging recipes, known limitations and the release checklist, see
[STATE.md](STATE.md).

## Product invariants

These are deliberate constraints. Preserve them when fixing bugs or adding features.

- **No keyboard replacement.** TinyFlow floats above whatever IME the user already uses
  (Gboard, SwiftKey, HeliBoard, etc.).
- **100% offline / no `INTERNET` permission.** The app cannot upload audio or download models.
  Language packs are downloaded in the browser and imported through the system file picker.
  `ManifestPrivacyTest` fails if `INTERNET` is ever added to the manifest.
- **Audio stays in memory.** 16 kHz mono PCM16 is queued in a bounded buffer and discarded after
  decoding/cancel. No recordings are written to disk.
- **Never read editor contents.** The accessibility service only inspects the focused app window,
  IME window bounds, and `EditorInfo` metadata (`packageName`, `inputType`, `fieldId`). It never
  requests node trees or surrounding text. Password and non-text fields are rejected. Spacing,
  undo, delete-word and insertion tracking use only text TinyFlow itself inserted.
- **Fail closed on real editor changes.** Focus loss, screen lock, a different app/field, or a
  closed foldable cover cancels rather than inserting into the wrong place.
- **Deterministic local post-processing only.** No LLM/GGUF layer and no network rewrite. Filler
  removal only touches conservative hesitation sounds; ambiguous Arabic discourse words
  (`يعني`, `طب`, `بص`, `آه`) are left untouched.
- **User defaults:** manual ✓ finish; optional 6 s long-pause auto-finish is **off**; remove
  fillers **on**; spoken commands **on**; auto-detect requires at least two ready packs.
- **Lean always-ready:** Quick Settings tile, 5-minute idle model unload, 30-minute locked
  auto-off, no audio polling at idle.

## Runtime flow

```
BubbleService (AccessibilityService)
  ├─ FloatingBubble (overlay windows: bubble, caption, cancel/snooze target)
  │    └─ BubbleGesture (tap / hold / drag)
  └─ session + target/retarget state machine
       ├─ Session (Target guard)
       └─ MicService (foreground microphone service)
            ├─ capture thread: AudioRecord → 16 kHz mono PCM16 → bounded queue
            └─ inference thread: TinyLID detection → Decoder (TinyASR) → callbacks
                 └─ TinyAsr.kt → libtinyflow.so (tinyflow.c + libtinyasr.a)
                      └─ Transcript (JSON commit/replace/partial/eou parser)
       └─ Utterance.process (terminal cleanup → replacements → fillers → commands)
            └─ AccessibilityInputConnection.commitText / commands
```

1. **`BubbleService`** is the accessibility service and owns the overlay, session, target guard,
   insertion and timers. On connect it creates the bubble, starts `MicService` if the persisted
   bubble-on flag is set, and registers screen on/off/user-present broadcasts. Accessibility
   events are coalesced on the next Choreographer frame (`schedule` → `update`).
2. **Target detection (`target()`)** checks: bubble service enabled/running, snooze not active,
   `inputMethod.currentInputStarted`, a non-null input connection, eligible `inputType`,
   unlocked/interactive screen, a focused application window, and a visible non-empty IME window.
   The returned `Target` contains `generation`, `windowId`, `app`, `inputType`, `fieldId`,
   `displayId`, `imeAction`.
3. **`FloatingBubble`** is a `TYPE_ACCESSIBILITY_OVERLAY` with a compact idle button and an
   expanded recording pill (✕ / level meter / ✓). A separate caption overlay (`214 dp` on
   phones/cover screens, `320 dp` on unfolded/landscape displays ≥520 dp wide) shows the newest
   ~2 lines of live text (committed ink + in-progress accent) plus, in Auto-detect mode, a detected
   language badge (`EN ⇄` / `AR ⇄`) that can be tapped while hands-free to flip languages and
   re-decode the current utterance. `BubbleGesture` turns a press into tap, hold (170 ms), or drag;
   prime audio starts on press so hold-to-talk is fast.
4. **`MicService`** captures 40 ms frames (640 samples at 16 kHz, matching TinyASR's native `FR`)
   into an `ArrayBlockingQueue` (capacity 250 = 10 s). Its single inference thread chooses the
   language (fixed or TinyLID), caches up to 2 loaded `Decoder` packs (LRU) in Auto-detect on
   devices with ≥6 GB RAM (trimmed on `onTrimMemory` / `onLowMemory` and closed after 5-min idle),
   runs `Decoder.transcribe`, throttles live partial updates to ~80 ms (flushing commits
   immediately), handles optional auto-finish from transcript activity, and posts the final result.
5. **`TinyAsr.kt` / `tinyflow.c`** wrap the C API. The Android build compiles the pinned TinyASR
   Rust crate (`c2e03f26442ab2e4b9e14c3919a85eede2f86d84`) with `--features c-api` for
   `aarch64-linux-android`, links `tinyflow.c` into `libtinyflow.so`, pins the inference thread to
   the phone's fastest core cluster (capacity ≥90% of max), and shares one refcounted C11/pthread
   worker pool across cached TinyASR models and TinyLID via `parallel_for` (capped at 4 threads,
   fallback 2). The library is linked with 16 KB page alignment.
6. **`Transcript`** parses the JSON event array from each push/finish:
   - `commit`: append final words, clear partial.
   - `replace`: TinyPar full-context reflow replaces all committed words at finish.
   - `partial`: `open` + `tail` words replace the previous live guess; honour each word's `join`
     flag for spacing.
   - `eou`: record end-of-turn probability (exposed but auto-finish is transcript-activity based).
7. **`Utterance.process`** turns the final transcript into a `VoiceAction` (text or command):
   - Terminal-like fields (`TYPE_CLASS_TEXT` + `TYPE_TEXT_FLAG_NO_SUGGESTIONS`) use
     `terminalText`: trim, lowercase, drop trailing sentence punctuation except dot tokens
     (`.`, `..`, `.env`).
   - Replacement rules run next (`phrase => replacement` or `re:pattern => replacement`).
   - `literal …` bypasses command/filler processing.
   - Filler removal runs for EN/AR packs only, deterministically, preserving meaning.
   - Whole-utterance commands: new line/paragraph, delete that/undo, delete word, backspace,
     clear all, select all, copy, cut, paste, press enter/send that/submit, punctuation words.
   - Returns `null` for empty/no-speech output.
8. **Insertion (`insert` → `attemptInsert`)** finalizes the session and commits text or runs a
   command. It briefly tolerates transient target/connection loss (see below), saves processed
   text in `BubbleService.recent` (Last dictation, 2 minutes) before rejecting, and logs the
   exact reason for any rejection.

## Session, editor targeting and fold/unfold continuity

`Session` (`Session.kt`) owns one single-use active `Target`. `Target.sameEditor(other)` compares
`app + inputType + fieldId + imeAction`, ignoring generation/window/display so a fold, rotation, or
IME restart can rebind the same logical field while keeping sibling fields distinct. `Session.confirm`
consumes the target exactly once.

Relevant `BubbleService` state:

- Fields: `generation`, `reconfiguring`, `pendingEditorChange`, `sessionWidth/sessionHeight`,
  `rebindUntil`, `targetLostAt`, `processing`, `pendingInsert`, `insertUntil`, `pressedEditor`.
- Timers:
  - `CONFIG_GRACE_MS = 3500` — wait for a display/configuration change to settle.
  - `EDITOR_GRACE_MS = 800` — settle a non-restarting editor change.
  - `REBIND_GRACE_MS = 2500` — grace after a same-editor rebind/IME restart.
  - `TARGET_GRACE_MS = 2000` — tolerate a momentarily missing target while recording.
  - `INSERT_GRACE_MS = 1200` — retry target/connection lookup while finalizing a transcript.
  - Other constants: `LOCK_OFF_MS = 30 min`, snooze `10 min` (`BubbleService.snooze`),
    Last dictation expiry `2 min`, recording cap `5 min`.
- On `onConfigurationChanged` with an active session: `enterReconfig()` remembers display size,
  clears timers, hides the bubble, and arms `configSettle`. If the same logical editor returns
  after the change, `finishRebind` calls `session.retarget`; otherwise the session cancels safely.
- `update()` enters reconfiguration automatically when the display size changes or a same-editor
  target moved to another display. A genuine different app/editor cancels with the toast
  “Editor changed. Nothing inserted.” unless transcription is still finalizing.
- `onConfigurationChanged` with no active session just hides the bubble.
- `onCreateInputMethod` callbacks call `editorChanged(restarting)`. Restarting input starts a
  rebind grace instead of cancelling; non-restarting input uses `editorSettle`.
- While `processing` (transcript finalizing), timers and target-loss checks defer cancellation so
  a finished transcript is not silently discarded. `attemptInsert` retries every 80 ms up to
  `INSERT_GRACE_MS` if the target or connection is transiently null, accepts a same-editor retarget
  only inside configuration/rebind grace, and otherwise rejects. On rejection it stores the
  processed text in **Last dictation** (if text) and shows a copyable toast.
- `BubbleService.recent` is the UI “Last dictation” source; `expiry` clears it after 2 minutes.
- `MainActivity` keeps the test-field draft with `rememberSaveable`.

Known fail-closed behaviour: folding a foldable closed while dictating can hide/recreate the
cover-display keyboard and lose editor focus; TinyFlow cancels with a toast instead of inserting
blindly. Unfolding outer → inner mid-dictation rebinds and inserts on the inner display.

## Audio, language detection and engine lifecycle

- **Capture:** `AudioRecord` with `VOICE_RECOGNITION`, 16 kHz mono PCM16. A prime capture starts
  on bubble press; if the press does not become dictation it is discarded after 1 s.
- **TinyLID:** bundled `tinylid.bin` + `silero_vad.onnx`, loaded lazily from the first pack root.
  It only runs when auto-detect has ≥2 ready packs. Detection cadence:
  `DETECT_FIRST = 1.5 s`, `DETECT_STEP = 0.5 s`, `DETECT_MAX = 5 s` buffering before speech,
  `DETECT_ACCEPT = 0.5` confidence, `DETECT_WAIT = 4 s` after first candidate; the newest 30 s
  tail is copied into a bounded array (`LID_MAX_SAMPLES = 480000`) before calling the JNI.
  Auto-language selection requires `Models.autoSet` + `Models.setAuto` (effective only with ≥2
  ready packs); `Models.autoLanguages` falls back to the selected ready pack.
- **Engine loading:** `MicService.engineFor` keeps an LRU cache of loaded `Decoder(Pack)` instances
  (up to 2 packs in Auto-detect on ≥6 GB RAM devices, 1 otherwise; trimmed on `onTrimMemory` /
  `onLowMemory` and closed after 5-min idle). `EngineGuard` writes an active-load marker; a process
  death during load promotes that model to the blocked set. `Reset speech engine` in
  Change → Packs calls `dictationController.unloadModels()` and clears both markers.
- **Language flip mid-dictation:** In Auto-detect hands-free mode, `MicService` retains up to 60 s
  of the current utterance's PCM in memory so tapping the caption language badge (`EN ⇄` / `AR ⇄`)
  cancels the active session and seamlessly re-decodes the same audio on the next candidate pack.
- **Streaming output:** `Decoder.transcribe` loops frames, calls `push`, parses events, invokes
  `onPartial(preview, committedLength)` when changed, and at end-of-stream calls `finish` then
  returns final text. Cancellation is checked between chunks.
- **Auto-finish:** optional (`VoicePrefs.AUTO_FINISH`, default false). It uses transcript activity
  (`preview`/committed changes), not model end-of-turn events: 6 s without transcript changes
  after speech triggers `finishDictation`. Hold-to-talk still finishes on release.
- **Lifecycle:** `MicService` is a foreground service (`microphone` type). `MicService.start`
  checks accessibility connection, microphone permission and `Models.isReady`. Idle models unload
  after 5 minutes (`IDLE_UNLOAD_MS`), canceled on new dictation; screen lock triggers auto-off after
  30 minutes locked; sensor polling is paused while the screen is off. Foreground bailout always
  calls `startForeground` before stopping.

## Models and language packs

`Language.kt` defines all supported TinyASR language entries and maps each to one of the shared
pack files (for example `en`, `ru`, `uk` → `en-ru-uk.tzf`; Arabic variants → `ar.tzf`). It pins
each pack's compressed `.gz` size and SHA-256.

`Models.kt` holds:

- Pinned Hugging Face revision: `0b8ad96c026b90e3d47e20fa2b3d7b0c87a68239`.
- Bundled runtime models unpacked from APK assets and verified against pinned hashes:
  - `silero_vad.onnx` (2,204,103 B)
  - `tinypar.tpar` (809,036 B)
  - `tinylid.bin` (4,443,098 B)
- Pack root: `context.noBackupFilesDir/models/<REV>/`.
- Import: SAF file picker stream → verify exact gzip size/SHA-256 → decompress to `.part` →
  verify extracted size/hash → rename → write `<model>.sha256` sidecar (atomic-ish `.part` first).
  `extractedHashes` provides fallback verification for older installs of `ar.tzf` and
  `en-ru-uk.tzf`. `verifyPack` returns `true`/`false` or `null` if no checksum is known.
- Delete pack removes model + sidecar, fixes selected/auto sets, and calls `EngineGuard.reset`.
- `ensureRuntime` copies any missing bundled runtime files beside the packs.

## UI and settings

- `MainActivity.kt`: Jetpack Compose UI, tabs **Main / Voice / Style / Guide**. Main has the
  floating-bubble toggle, language summary/Change, try-dictation field, Last dictation recovery
  (Copy/Dismiss), and setup guidance. Draft is `rememberSaveable`.
- `LanguagePicker.kt`: Change sheet/picker for language, Auto-detect toggles, and **Packs**
  (verify/delete/reset speech engine).
- `VoiceSettings.kt`: Voice tab switches for spoken commands, auto-finish, fillers, plus context
  words and replacement rules; preference keys in `VoicePrefs` (`voice` prefs).
- `Appearance.kt`, `BubbleStyle.kt`: Style tab bubble/control colors, opacity and haptics; dock
  position/snap/size/opacity in `FloatingBubble`'s `dock` preferences.
- `BubbleTileService.kt`: Quick Settings tile toggles `MicService` on/off via the single checked
  start path.
- `InteractionSounds.kt`: start/cancel/accept cues.
- `ShakeDetector.kt`: shake-to-wake while snoozed (sensors only registered while screen on and
  unlocked).
- `Guide.kt`: onboarding/help content.

## Preferences and files

| Store | Keys / purpose |
| :--- | :--- |
| `models` prefs | selected language (`language`), `auto`, `auto_languages` set |
| `voice` prefs | `commands`, `autoFinish`, `fillers`, `context`, `replacements` |
| `bubble_service` prefs | desired bubble-on intent (`enabled`) |
| `dock` prefs | `screenX`, `screenY`, `right`, `sideGapDp`, `snapToSide`, `bubbleSize`, `bubbleOpacity`, colors/alphas/haptics |
| `noBackupFilesDir/models/<REV>/` | runtime models, language pack `.tzf`, `.sha256` sidecars |
| `noBackupFilesDir/engine_loading`, `engine_blocked` | `EngineGuard` crash sentinel |

## Native bridge (`app/src/main/cpp/tinyflow.c`)

JNI methods exposed by `TinyAsr` (`libtinyflow.so`):

- `load(asr, vad, para) → handle`: `tinyasr_load_file` + `tinyasr_set_para_file`; attaches the
  shared big-core worker pool via `tinyasr_set_parallel_for` (or 1 thread on single-big-core SoCs).
- `start(model, language, lowCpu) → session`: `tinyasr_session_new(..., beam=4, low_cpu=lowCpu)`
  (default `lowCpu=true`: greedy live refreshes at 0.64 s, full `beam=4` on sentence-end and finish).
- `push(session, ShortArray, n) → ByteArray`: converts PCM16 to float `[-1,1]`, max 1600 samples,
  returns TinyASR JSON events.
- `finish(session) → ByteArray`, `end(session)`, `unload(model)`.
- `setContext(session, ByteArray)`: UTF-8 text passed to `tinyasr_session_set_context` (shallow
  fusion; default score 1.3 in tinyasr).
- LID: `lidLoad(model, vad)`, `lidUnload(lid)`, `lidDetect(lid, ShortArray, count, candidates)`
  returning `"lang|p"` or `""`; JNI caps input at 480,000 samples and reads model files into
  memory (`read_all`). `tinylid_set_vad` returns **0 on success**.

## Build and test layout

- `scripts/ci.sh`: local gate — JVM unit tests, lint, debug androidTest compile, debug + release
  APKs, release signature verification, 16 KB alignment check, SHA-256 print. No GitHub Actions.
- Gradle: AGP `9.0.1`, Kotlin `2.3.20`, Compose BOM `2026.03.01`, compile/target SDK 36,
  minSdk 33, arm64-v8a only, R8 + resource shrinking for release, versionCode/versionName in
  `app/build.gradle.kts`.
- `compileTinyAsr` Gradle task sparse-checks out the pinned TinyASR source into ignored
  `build/tinyasr/`, builds `libtinyasr.a`, and links `libtinyflow.so` with NDK Clang.
- JVM tests (49 at v0.17.3) in `app/src/test/java/org/tinyflow/`:
  `SessionTest`, `UtteranceTest`, `TranscriptTest`, `BubbleGestureTest`, `ShakeDetectorTest`,
  `LanguageTest`, `ManifestPrivacyTest` (zero-INTERNET manifest, bundled asset hashes, model
  checksums).
- Instrumentation tests in `app/src/androidTest/` cover offline TinyASR decode and isolated
  gesture window behaviour; they need a connected arm64 device and imported English pack.

## Extension points (not implemented)

- **Alternate ASR engines / modules:** `DictationController` already separates `BubbleService`
  from `MicService`; the engine boundary is `Decoder` + `TinyAsr` + `Pack` in `MicService`.
  An optional-engine design would add an `AsrEngine` protocol (load/unload, language list,
  stream partial/final, cancel, optional context) and engine-aware pack storage/verification.
  Post-processing (`Utterance`), filler removal, commands and overlay stay shared. This is
  intentionally not implemented yet; only revisit if real-world accuracy feedback justifies it.
- **macOS / desktop:** scope explored and parked before any code was committed. The mobile
  Android objective has priority.

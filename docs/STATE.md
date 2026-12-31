# Project State, Debugging & Maintenance

Last updated: **2026-12-31** (v0.17.3). This is the handoff document for returning to TinyFlow
later to fix a bug or add an enhancement. For code internals, see
[ARCHITECTURE.md](ARCHITECTURE.md); for build prerequisites, see [BUILDING.md](BUILDING.md).

## Current release

| Item | Value |
| :--- | :--- |
| Public repo | https://github.com/asami-me/tinyflow |
| Release | https://github.com/asami-me/tinyflow/releases/tag/v0.17.3 |
| Release tag / commit | `v0.17.3` at `a320928811a235fa173ff2b5599c41d6290e9525` |
| Version | `versionName = 0.17.3`, `versionCode = 20` |
| APK asset | `app-release.apk` (10,490,471 bytes, ~10 MB) |
| APK SHA-256 | `21e9c6704bbc036b7142bdeeae94cbe72fb14b7bb0bd33eb4951a850e4d34224` |
| License | GPL-3.0-or-later, independent unofficial fork of `apowaf/TinyFlow` |
| Signing | Own release keystore via untracked `keystore.properties` (different key from upstream; uninstall upstream first) |
| Upstream contact | Courtesy issue `apowaf/TinyFlow#8` open; no upstream PRs yet |
| Working tree | Clean on `main`, matching `origin/main` |
| Tests / CI | 49 JVM tests; local `./scripts/ci.sh` green (tests, lint, androidTest compile, debug + release, signature, 16 KB alignment) |

Housekeeping: the older private repo `asami-me/tinyflow-preclean-private` still exists; delete it
from GitHub Settings when convenient. Do not rewrite public history.

## Product focus and workstreams

- **Priority: mobile Android.** The goal is to make phone dictation — including Termius/SSH and
  working away from a desk — good enough that the Mac and foldable keyboard can stay home.
  Fine-tuning and optimizing Android remains the primary workstream and waits on real-use
  feedback.
- **macOS app: active now.** Started after the v0.17.2 release because TinyASR is getting
  traction and there is demand for a tiny native desktop companion. Plan, decisions, milestones
  and M0 technical-spike brief live in [MACOS.md](MACOS.md); no macOS code is committed yet.
  Local probe: TinyASR builds for `aarch64-apple-darwin`; Xcode 26.3 / Swift 6.2.4 available.
- **Alternate ASR engines/modules: parked.** Design idea exists under “Extension points” in
  `ARCHITECTURE.md`; only pursue if real-use accuracy evidence warrants it. Likely candidates
  studied: whisper.cpp (multilingual/accuracy mode), sherpa-onnx, Vosk. Check model/license
  terms and battery/size impact before adding anything.
- **No LLM/GGUF rewrite in TinyFlow.** ColorOS AI Writer is an optional external rephrase path
  only; it is not integrated.
- **iOS dropped.**
- **Next inputs needed:** (1) real-world Android use and feedback from the user/family;
  (2) execute the macOS M0 spike in `docs/MACOS.md` in a clean session.

## Version history

- `53a441a` — Fork 0.14.0: removed `INTERNET`, SAF pack import, bundled verified runtime models,
  live captions, voice editing commands, replacement rules, own release build, local CI.
- `7035740` — Terminal-friendly dictation (`NO_SUGGESTIONS` detection, real Enter, smart spacing),
  bubble restore, UI fixes.
- `047d1bb` — Quick Settings tile, 5-minute idle model unload, 30-minute locked auto-off.
- `b819aa9` — Auto language detection via bundled TinyLID, context words, optional auto-finish,
  pack manager with verify/delete/reset speech engine, `EngineGuard` crash sentinel.
- `f982164` — Take-your-time defaults: deterministic EN/AR filler removal, manual ✓ finish by
  default, optional 6 s long-pause auto-finish, sturdier auto-LID buffering.
- `f162c06` — **v0.17.0** QA audit hardening: FGS/auto readiness (`MicService.start` checked),
  `Models.isReady`/`autoSet`/`autoLanguages`, QS tile component fix, sidecar hashing via
  `DigestOutputStream`, safe filler regexes + dot tokens, wall-clock snooze/lock/unload, sensors
  paused when locked, per-model `EngineGuard` blocked set, caption tail via `StaticLayout`, 30 s
  LID cap, 46 (now 47) JVM tests.
- `12196c5` — **v0.17.1** fold/unfold continuity: `Target.sameEditor`, retarget/grace state
  machine, `MainActivity` `rememberSaveable` draft. Verified on a foldable.
- `e8c1d2b` — Public fork preparation: generic placeholder/docs, fork attribution, signing note,
  license hygiene; history rewritten to use the GitHub noreply identity before making the fresh
  public repo.
- `144f30c` — **v0.17.2** resilient insertion and hardening:
  - bounded TinyLID tail (newest 30 s) instead of copying the whole utterance each poll;
  - `Throwable` handling in capture/dictation with OOM/LinkageError messages; guarded LID/decoder
    cleanup; overlay add/update/remove wrapped in `runCatching` with warnings;
  - transient target/connection retry at insertion (`INSERT_GRACE_MS=1200`, 80 ms poll), accept
    same-editor retarget inside config/rebind grace, defer cancellations while `processing`,
    preserve processed transcript in **Last dictation** (2 min) on reject, explicit toast/logs;
  - README update, version bump.
- **Published release:** `v0.17.2` GitHub Release with signed APK and matching SHA-256.
- `a320928` — **v0.17.3** (QA Round 2 fixes, shared pool, 2-pack LRU cache, live language flip & foldable polish):
  - **Shared native worker pool & low-CPU streaming:** `tinyflow.c` shares one refcounted C11/pthread
    worker pool across cached TinyASR models and TinyLID via `parallel_for` (eliminating per-model
    thread pools); `TinyAsr.start` defaults `lowCpu = true` for lighter live previews while keeping
    full `beam = 4` on sentence-end and finish; capture aligned to TinyASR's native 40 ms (`640`-sample)
    frames (`capacity = 250` = 10 s).
  - **2-pack LRU cache & live language flip:** `MicService` keeps up to 2 `Decoder` packs warm in
    Auto-detect on ≥6 GB RAM devices (trimmed via `onTrimMemory` / `onLowMemory` and 5-min idle),
    passes explicit per-session language when reusing shared packs, exposes a detected-language badge
    (`EN ⇄` / `AR ⇄`) on the live caption, and retains up to 60 s of in-memory PCM in hands-free Auto
    mode so tapping the badge flips to the next language and re-decodes the same utterance.
  - **QA Round 2 correctness fixes:** fixed shared-pack decoder reuse language bug, restored
    pre-speech 5 s rolling-window trim + per-interval frame RMS gate for TinyLID, gated Auto-detect
    on ≥2 distinct language groups (`Models.canAuto` / `Language.lidKey`), scoped filler removal to
    the detected language (`EN`/`AR`), added `imeAction` to `Target.sameEditor` and tightened
    post-rebind retargeting + immediate reject in `attemptInsert`, preserved hold-to-talk layout
    across `restarting = true`, fixed `onEou()` retry after hold→hands-free lock, fixed caption
    `forceLayout()` height measurement on 1→2-line growth, and expanded live captions to `320 dp`
    on wide/unfolded displays (`≥520 dp`).
- **Published release:** `v0.17.3` GitHub Release with signed APK and matching SHA-256.

## Verification performed on v0.17.3

Tested over USB on two Android 17 devices (a 16 GB phone and a 7-core 16 GB foldable;
serials/network identifiers intentionally not recorded here or in the repo):

- Upgrade from `0.17.2` preserved packs/settings; `BubbleService` and foreground `MicService`
  reconnected automatically; reported `0.17.3` / code 20.
- **Shared native pool & big-core affinity:** `ps -T` confirmed **exactly 1** `tinyflow-asr` worker
  thread pinned on the 2-core prime cluster on both devices (including the 7-core foldable topology)
  across English, Arabic, and mid-utterance flips.
- **2-pack LRU cache & live language flip:** with English + Arabic packs and TinyLID all resident,
  total PSS was ~199–289 MB (~1.5–1.8% of RAM); tapping `EN ⇄` → `AR ⇄` → `EN ⇄` re-decoded the
  same utterance cleanly with <0.6 s cache-hit re-decode; speaking Arabic auto-detected `AR ⇄`
  instantly from cache; hold-to-talk kept the caption non-touchable (`EN` without `⇄`).
- **Foldable (outer + inner displays):** outer cover screen kept compact `214 dp` captions;
  unfolding mid-dictation seamlessly moved the active recording bar + `EN ⇄` caption to the inner
  display and inserted cleanly (~359 ms finalization); inner display expanded captions cleanly to
  `320 dp` with unclipped 2-line height (`150 px` after `forceLayout()` fix); folding closed
  cancelled fail-closed; Flex (`HALF_OPENED`) keyboard dismissal preserved the transcript safely
  in **Last dictation**.
- **Stability:** `logcat -b crash` showed zero fatal entries; `dumpsys activity exit-info
  org.tinyflow` showed only `PACKAGE UPDATED` exits (no crash/ANR/kill). Both devices cleaned back
  to Main tab with empty draft.

## Verification performed on v0.17.2

Tested over USB on two Android 17 devices (a phone and a foldable; serials/network identifiers
intentionally not recorded here or in the repo):

- Upgrade from 0.17.0/0.17.1 preserved packs/settings; accessibility service and foreground
  microphone service came back automatically; version reported 0.17.2 / code 19.
- **Termius terminal** (local terminal tab avoids touching a real SSH session): tap-to-start
  hands-free, hold-to-talk, live caption, `press enter` command, and insertion while terminal
  output was scrolling all inserted/executed correctly.
- Switching away mid-dictation cancelled fail-closed with “Editor changed. Nothing inserted.”
  and logged `editor target changed; cancelling active dictation`; no text leaked to another app.
- **Foldable:** outer display dictation inserted; unfolding mid-dictation kept recording, bubble
  and live caption and inserted on the inner display; folding closed to the cover display while
  dictating cancelled safely with the toast when keyboard/focus was lost. Returned to outer
  display and cleaned the test draft/Last dictation.
- **Stability:** `logcat -b crash` showed no TinyFlow fatal entries; `dumpsys activity exit-info
  org.tinyflow` showed only `PACKAGE UPDATED` exits from installs (no crash/ANR/kill). No
  TinyFlow warning logs on clean successful runs.
- Last known device state after testing: outer display, TinyFlow Main tab, empty draft, bubble
  On · Auto, both English and Arabic (Egypt) packs installed, accessibility enabled, foreground
  service active.

## Known limitations and quirks

- **Chrome omnibox** is not accessible as an editor target; dictation works in page/web fields
  that expose an eligible editor, not the browser URL bar. Accepted limitation.
- **`get status` → `git status`:** context biasing alone did not fix this misrecognition. Use a
  replacement rule: `get status => git status`.
- **Terminal detection** relies on `TYPE_TEXT_FLAG_NO_SUGGESTIONS` (`inputType & 0x80000`), which
  Termius and many code/terminal fields set. Fields that do not expose that flag do not get
  terminal cleanup/real-Enter treatment.
- **Fold-closed with focus loss** cancels safely (toast); this is fail-closed by design, not a
  dropped-text bug. Unfold outer→inner mid-dictation is the continuity path verified.
- **Auto-detect** needs at least two ready distinct language groups (for example English + Arabic,
  or distinct languages sharing a pack); dialects of the same language (e.g. Arabic variants)
  cannot be distinguished by TinyLID. TinyLID runs after ~1.5 s of captured speech; while
  hands-free, tapping the live caption badge (`EN ⇄` / `AR ⇄`) flips to the next candidate and
  re-decodes up to 60 s of the current utterance.
- **Jetpack Compose sibling fields:** switching focus between two identical-type Compose text
  fields inside the same `AndroidComposeView` emits `onStartInput(..., restarting = true)` with
  identical `(app, inputType, fieldId = 0, imeAction = 0)`. Because TinyFlow never reads node
  trees and `restarting = true` rebind is needed for transient OEM/IME restarts, that specific
  intra-Compose switch is indistinguishable from an IME restart by Android's `EditorInfo` alone.
- **Filler removal** is English/Arabic-only and deliberately conservative. Other language packs
  skip it; ambiguous Arabic discourse words are untouched.
- **Password/secure/non-text fields** are skipped. Chrome omnibox aside, some custom editors
  ignore `commitText`; use Last dictation/copy fallback if an app rejects insertion.
- **Last dictation** is memory-only, 2 minutes, and is cleared on screen off / new dictation /
  disconnect (or Dismiss in the UI). It is not persisted.
- **Recording cap** is 5 minutes; a timed-out transcript is copyable from Last dictation rather
  than inserted.
- **No in-app download**: language packs must be downloaded from the Hugging Face link in a
  browser and imported; import is strict about exact file size/SHA-256. Existing packs can be
  re-verified/deleted in Change → Packs.
- **OEM battery management:** OxygenOS/ColorOS may kill background services unless battery
  optimization is disabled, auto-launch allowed, and permission auto-revoke disabled (see README).
- **Appearance settings:** bubble size/colors/opacity/dock position are in `dock` prefs;
  appearance/style UI exists under Style/Main. Overlay window failures are logged, not fatal.
- **Release signing:** different key from upstream; users must uninstall upstream first. Keep the
  release keystore and `keystore.properties` safe and backed up outside the repo.

## Debugging playbook

### Fast log workflow

```bash
adb devices
adb logcat -c
# reproduce the issue on the phone
adb logcat -d -v time -s TinyFlow:W TinyFlow:I
```

TinyFlow never logs transcript text or editor contents. Warning tag is `TinyFlow`:

| Log message | Meaning |
| :--- | :--- |
| `editorChanged active restarting=… reconfig=…` | IME start/finish during an active session; arms grace/rebind timers |
| `target momentarily missing; waiting up to 2000ms` | Focus/IME window transiently unavailable while recording |
| `target lost past grace` | No target for 2 s while recording; session cancels |
| `editor target changed; cancelling active dictation` | A different app/editor became focused; fail-closed cancel |
| `insert retargeted same editor` | Same logical field survived an IME/display rebind and was accepted |
| `insert rejected: …` | Final transcript could not be inserted (`editor changed`, `target missing`, `no input connection`, `confirm failed`); recent text is kept if text |
| `insert skipped: …` | `no speech`, five-minute limit, etc. |
| `cancelDictation active processing=… reason=…` | Session cancel path and whether a transcript was finalizing |
| `insert commit failed` / `command failed` | `AccessibilityInputConnection` threw; transcript preserved/toast shown |
| `add/update/remove overlay failed` | WindowManager overlay operation failed; logged rather than crashing |
| `capture failed` / `dictate failed` / `lidLoad failed` / `lidDetect failed` | Microphone, inference, LID or model error; details/OOM/LinkageError handled |

### State/health commands

```bash
adb shell dumpsys package org.tinyflow | grep -E 'versionName|versionCode'
adb shell settings get secure enabled_accessibility_services
adb shell dumpsys activity services org.tinyflow | grep -E 'ServiceRecord|isForeground'
adb shell dumpsys notification --noredact | grep -E 'org\.tinyflow' | head
adb logcat -b crash -d -v time | grep -i -E 'tinyflow|Fatal signal|SIGSEGV|SIGABRT'
adb shell dumpsys activity exit-info org.tinyflow
```

`ApplicationExitInfo` reasons: `PACKAGE UPDATED` is normal after installing; `CRASH`, `ANR`,
`LOW_MEMORY`, or `USER_REQUESTED`/`OTHER` would indicate the actual cause of an app exit. A
disappearing bubble with a live process is usually an overlay hide/cancel (check `TinyFlow:W`
logs), not a process crash.

### Reproducing Termius issues without touching a real SSH session

Termius can open a **Local terminal** (`+` → **Local**) — a real `TerminalView` with the same
terminal input characteristics, safe for testing. Tap the test text field/Termius terminal,
then use the floating bubble. Test tap hands-free, hold-to-talk, `press enter`, and output
scrolling. Do not leave test tabs/text in a user's real session.

Useful general recipes:

- Generate English test speech with macOS `say`, or speak naturally; play near the phone mic.
- Capture screenshots with `adb exec-out screencap -p`.
- Clear a test field with Ctrl+A/Backspace keyevents or the app's Clear button.
- For a foldable, switching display via device-state emulation needs the platform's supported
  state values; outer is the closed/cover display, inner is opened. Remember screenshots can be
  per-display (`screencap -d <display-id>`).

### If “transcribing but no text went through” recurs

1. Pull `TinyFlow:W` logs immediately: check `insert rejected: <reason>`, `cancelDictation`, and
   `editorChanged`.
2. Check TinyFlow Main tab → **Last dictation**: processed text is retained for 2 minutes with
   Copy. Ask whether the toast “Editor changed…” appeared.
3. Determine whether the target genuinely changed (app switch, keyboard closed, secure field) or
   whether an IME/window event raced finalization. If transient target/connection retry needs a
   wider grace, adjust `INSERT_GRACE_MS`/`TARGET_GRACE_MS` carefully; do not weaken fail-closed
   editor checks.
4. Check `dumpsys activity exit-info org.tinyflow` if the app appeared to close. If it is a real
   crash, `logcat -b crash` and `dropbox` should have the tombstone; capture before reinstalling.

### If the bubble is missing / dictation won’t start

- Confirm accessibility service is enabled and connected; toggle it off/on if Android reports
  “Not working”.
- Confirm the bubble toggle is on, the field is eligible (text, not password/non-text), keyboard
  is visible, screen is unlocked/interactive, and the bubble is not snoozed (10 min) or locked
  off (30 min).
- Check `Settings → Apps → TinyFlow → Battery` for unrestricted background use and auto-launch.
- Check `ServiceRecord`/`isForeground` and notification; if `MicService` is absent, start from the
  bubble/tile and check permission/model readiness.

### If packs/models fail

- Confirm the exact `.tzf.gz` file from the pinned Hugging Face revision was selected; import
  checks exact size and SHA-256.
- Change → Packs → Verify reports checksum state; Delete then re-import if corrupt.
- If speech engine is paused after a crash, Change → Packs → **Reset speech engine** clears
  `EngineGuard` markers and unloads models.
- Bundled runtime models are unpacked/verified automatically; if missing, `ensureRuntime` copies
  from APK assets.

## Build, test and release checklist

Prerequisites and Gradle details are in [BUILDING.md](BUILDING.md). Pinned toolchain:
JDK 17+, AGP `9.0.1`, Kotlin `2.3.20`, Gradle wrapper, compile/target SDK 36, minSdk 33,
NDK `28.2.13676358`, cargo-ndk `4.1.2`, Rust target `aarch64-linux-android`, TinyASR
`c2e03f26442ab2e4b9e14c3919a85eede2f86d84`, HF revision
`0b8ad96c026b90e3d47e20fa2b3d7b0c87a68239`. `local.properties` and `keystore.properties` are
untracked and must stay out of git.

**For any fix/enhancement:**
1. Reproduce and capture logs/state; identify the exact code path.
2. Make the smallest focused change; preserve invariants and privacy constraints.
3. Add/adjust JVM tests for pure logic where possible; keep 16 KB/JNI/build assumptions intact.
4. Run `./scripts/ci.sh` until green (tests, lint, androidTest compile, debug + release, signature,
   alignment, SHA-256).
5. Install the release APK on a device (`adb install -r app/build/outputs/apk/release/app-release.apk`),
   verify version/services/accessibility, run the relevant device scenario and check
   `TinyFlow:W` + crash buffer.
6. Update docs (`ARCHITECTURE.md`/`STATE.md`/README) and commit. Do not commit APKs, packs,
   keystores, `local.properties`, `keystore.properties`, personal device serials/IPs or secrets.
   Commits should use the GitHub noreply identity configured for this repo.

**Release procedure (when shipping a new version):**
1. Bump `versionCode` and `versionName` in `app/build.gradle.kts`; update README heading/feature
   rows/test count if needed.
2. Run `./scripts/ci.sh`; confirm tests and lint pass; note APK SHA-256.
3. Device-verify the installed release APK (fresh install and upgrade over previous version,
   preserving packs; check services/accessibility; run key scenarios).
4. Update `docs/STATE.md` release table/version history and `docs/ARCHITECTURE.md` for behaviour
   changes.
5. Commit on `main`; ensure `git status` clean and `origin/main` matches; do not rewrite public
   history.
6. Tag + publish release without committing the APK to git:

   ```bash
   gh release create vX.Y.Z app/build/outputs/apk/release/app-release.apk \
     -R asami-me/tinyflow --target <commit-sha> \
     --title "TinyFlow vX.Y.Z" --notes-file /tmp/release-notes.md
   ```

   Notes must include the APK SHA-256, corresponding source link/commit, GPL-3.0-or-later
   attribution, and install caveats (Android 13+ arm64; uninstall upstream first; restricted
   settings). `gh` default repo is `asami-me/tinyflow`; keep `-R` explicit when in doubt because
   the repo also has an `upstream` remote. Verify asset digest matches the local SHA-256.

## Backlog / enhancement candidates (not started)

1. **Real-use feedback** from the user/family — primary input; collect app, expectation, logs and
   screenshots before changing code.
2. **Pack import onboarding friction** — clearer filenames/link flow, better import error
   messaging, possibly shareable pack file instructions (no in-app network).
3. **Replacement rule / context presets** — make useful examples (`get status => git status`)
   easier to discover without reading docs.
4. **Accuracy evaluation** — only if feedback shows consistent misses beyond rules; build a WER
   test with real voice recordings (local only) before considering an optional engine. Do not
   add engines/LLMs speculatively.
5. **Diagnostics** — optional privacy-safe diagnostics export (logs/state without text/audio) if
   supporting family/friends becomes painful.
6. **UI/UX polish** — bubble feedback, toast wording, dark/light appearance, RTL/Arabic polish
   driven by feedback.
7. **Housekeeping** — delete old private repo; monitor `apowaf/TinyFlow#8` for upstream response
   (no active PRs).

## Environment notes (this workstation)

- macOS 27.3.1, Apple M4, 16 GB; Xcode 26.3.0 / Swift 6.2.4 present (for reference; no macOS
  app code committed).
- Android SDK via `ANDROID_HOME` / untracked `local.properties`, NDK `28.2.13676358`, build-tools 36.0.0.
- Release signing keystore/config live outside git (`keystore.properties` is git-ignored);
  back them up securely — losing them means users must uninstall to update.
- Local CI is the only CI (no GitHub Actions workflows in this fork).

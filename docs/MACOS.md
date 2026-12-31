# TinyFlow for macOS — Plan & Build Log

Status: **active** (started after the Android v0.17.2 release; user wants a native macOS companion).
Android remains the primary product; macOS reuses the same offline TinyASR stack and pack format.

**Ownership & license decision:** build the macOS app from scratch in a **new public repo** with
its own git history (not a GitHub fork of the GPL Android repo), authored fresh in Swift/AppKit
and released under **GPL-3.0-or-later** for consistency with TinyFlow Android and to keep the
community/copyleft ethos. Reuse only Apache-2.0 TinyASR (engine, runtime models, packs) with its
license/NOTICE texts preserved. Public repo, public issues, simple contributions (no CLA).

## Product goal

A tiny, native, menu-bar-resident macOS dictation app that floats above whatever app has focus —
no window clutter, no cloud, no keyboard replacement:

- Native **Swift/AppKit** (not Electron, no WebView), menu-bar-only (`LSUIElement`), no Dock icon.
- Small floating **`NSPanel` bubble** (non-activating, joins all Spaces/full-screen) with live
  two-tone caption, drag, ✕ / ✓ controls, hold-to-talk and tap-to-start hands-free.
- **100% offline**: no network code/entitlements, no account, no telemetry; audio stays in memory.
  Language packs are downloaded in a browser and imported with a file picker, same as Android.
- **Manual ✓ finish by default**; optional long-pause auto-finish; model unloads after 5 minutes
  idle; no microphone polling at rest.
- **Insertion:** Accessibility API first (never reads surrounding content; skips secure fields),
  clipboard + ⌘V fallback with clipboard restore, copyable **Last dictation** (2 min) if insertion
  is rejected.
- Same language/model data as Android: pinned TinyASR revision, bundled Silero VAD / TinyPar /
  TinyLID, verified `.tzf.gz` packs, auto language detection, context words, filler removal,
  replacement rules and terminal-friendly cleanup/commands where reliable.

## Decision log (defaults, adjustable)

| Decision | Choice |
| :--- | :--- |
| Language / UI | Swift 6 + AppKit, programmatic UI (no storyboard/XIB) |
| Package layout | SwiftPM package in `macos/` + shell script that assembles/signs `TinyFlow.app` |
| Architecture | Apple Silicon `arm64` first; Intel/universal deferred |
| Deployment target | macOS 14+ (build with installed Xcode 26.3 / Swift 6.2.4) |
| ASR | Pinned TinyASR Rust crate `c2e03f26442ab2e4b9e14c3919a85eede2f86d84`, built with `--features c-api` as `aarch64-apple-darwin` static lib; C shim + Swift bridge |
| Runtime models | Reuse the verified files from `app/src/main/assets/models/` (Silero VAD, TinyPar, TinyLID), copied into app Resources at bundle time, SHA-256 checked |
| Language packs | Same `.tzf.gz` files/hashes and pinned Hugging Face revision `0b8ad96c026b90e3d47e20fa2b3d7b0c87a68239`; stored under `~/Library/Application Support/TinyFlow/Models/<REV>/`; import via `NSOpenPanel` + gunzip + SHA-256 |
| Capture | `AVAudioEngine` microphone tap → `AVAudioConverter` → 16 kHz mono float32; no mic at idle |
| Threading | Dedicated high-QoS serial queue for inference; TinyASR threads set to performance-core count (`hw.perflevel0.physicalcpu`, 4 on this Mac) or GCD `dispatch_apply_f` |
| Hotkey | Configurable global hotkey via Carbon `RegisterEventHotKey` (default `⌥⌘Space`) for hands-free toggle; bubble press-and-hold works without Input Monitoring. Keyboard hold-to-talk via event tap is optional later |
| Insertion | Accessibility API `kAXSelectedTextAttribute`/value range; fail closed on secure fields; clipboard+⌘V fallback and restore; fallback Last dictation |
| License / repo | **GPL-3.0-or-later**, new public repo (own git history; not a GitHub fork), fresh Swift code, TinyASR Apache-2.0 notices preserved |
| Distribution | Local: ad-hoc/Apple Development signed `.app`; friends/family: Developer ID Application + notarized DMG (current machine has only Apple Development cert) |
| Privacy/offline enforcement | No URLSession/Network framework; no network entitlement; local CI source scan + docs; packs only via browser/import |
| macOS parked/alternate engines | Alternate ASR engines remain parked pending accuracy evidence; engine boundary designed for future |

## Proposed code layout

```
macos/
  Package.swift
  Sources/
    CTinyASR/            # module map + tinyasr.h / tinylid.h headers (or C shim)
    TinyFlowCore/        # pure Swift: Utterance port, Session/Target, models/pack verification,
                         # transcript JSON parser, prefs/settings (unit-testable)
    TinyFlowMac/         # AppKit shell: status item, NSPanel bubble, audio, AX/clipboard insertion,
                         # hotkey, permissions onboarding, pack import UI
  Tests/TinyFlowCoreTests/
  scripts/
    build-tinyasr.sh     # fetch pinned revision into ignored build dir; cargo build aarch64-apple-darwin
    build-app.sh         # swift build, assemble .app bundle, Info.plist (LSUIElement), resources, sign
    ci.sh                # swift test + build + bundle/sign checks + no-network scan + SHA-256
  README.md
```

Build outputs and downloaded models stay git-ignored. No APKs/models/secrets/device data in git.

## Milestones

### M0 — Technical spike (next)
Goal: prove the hard parts before building full UX.
1. Create `macos/` SwiftPM skeleton + build script that builds the pinned TinyASR static lib for
   `aarch64-apple-darwin` and links it into a tiny CLI and a bare status-item `.app`.
2. Decode real speech through TinyASR:
   - generate English audio with `say` + `afconvert` to 16 kHz mono WAV/PCM (Arabic if an Arabic
     voice is available),
   - load runtime models + verified en/ar pack(s) from a local cache (browser/dev download;
     verify SHA-256),
   - confirm streaming `partial`/`commit`/`replace` events and final text; test TinyLID on the
     same audio.
3. Prove insertion path in the bare menu-bar app: Accessibility API into a focused text field
   (Notes/Safari/TextEdit) and clipboard+⌘V fallback; verify secure-field rejection.
4. Measure: final binary/app bundle size, RSS with/without model, load time, real-time factor
   (decode seconds per audio second), idle CPU. Record results in this doc.
5. Add `macos/README.md` with build/run instructions and update `docs/STATE.md`.

Acceptance: one command builds the app; CLI decodes English (and Arabic if voice/pack ready)
correctly; menu-bar test insert lands in another app; measurements recorded; no network APIs in
the app target.

### M1 — Shell & models
SwiftPM package layout; `.app` bundler + Info.plist/resources/icon; permissions onboarding
(Microphone, Accessibility; Input Monitoring only if keyboard hold added); pack import UI with
size/SHA verification and pack manager; settings/preferences; menu-bar menu; status item toggle;
last-dictation UI; local CI script.

### M2 — Dictation loop & bubble
AVAudioEngine capture/resampling; streaming decoder with partials; `NSPanel` bubble + caption;
hold/tap gestures; global hotkey; auto-language TinyLID; context biasing; optional auto-finish;
idle unload; cancellation/error handling; test with `say` and microphone.

### M3 — Insertion & post-processing
Accessibility insertion and clipboard fallback/restore; secure-field fail-closed; track only own
inserted text for spacing/delete commands; port `Utterance` (fillers, replacements, terminal
cleanup, commands where reliable) with Swift unit tests mirroring Android; multi-display/Spaces
positioning; polish.

### M4 — Hardening & distribution
Crash/edge-case checks, memory/CPU profiling, local CI green; README/install docs; sign/notarize
if Developer ID available; DMG + SHA-256; tag/release. Do not commit build artifacts.

## Known risks / open questions

- **Accessibility insertion varies by app** (native AppKit vs Electron/VS Code/Termius/Safari);
  fallback is clipboard paste. Need a small manual app matrix.
- **Global hotkey permissions:** Carbon hotkey avoids Input Monitoring for toggle; event-tap
  hold-to-talk needs Input Monitoring. Accessibility permission is required for AX insertion.
- **NSPanel across Spaces/full-screen and multiple displays:** set collectionBehavior
  `canJoinAllSpaces`, `fullScreenAuxiliary`, non-activating panel; verify positions.
- **Audio input formats / Bluetooth devices:** `AVAudioConverter` handles 44.1/48 kHz; verify
  default-device changes and input permission TCC prompt.
- **No keyboard metadata like Android's `inputType`:** terminal detection on macOS must use
  frontmost app bundle ID or an explicit setting; do not overreach.
- **Notarization:** clean sharing with family needs Apple Developer ID Application certificate;
  current machine has Apple Development only. Build/verify locally first.
- **Model/pack licensing:** TinyASR Apache-2.0; verify model pack/model licenses before bundling
  or recommending; keep `NOTICE` updated for macOS.

## Quick resume brief (for a clean session)

> Create a new public repo for TinyFlow for macOS (own git history, not a fork of the GPL
> Android repo), licensed GPL-3.0-or-later, fresh Swift/AppKit code, using only the pinned
> Apache-2.0 TinyASR engine/assets with notices preserved. Read `docs/MACOS.md` here as the
> plan (recreate plan/docs in the new repo), and reference Android `docs/ARCHITECTURE.md` /
> feature behavior as a spec (write fresh Swift; do not copy Kotlin/C source). Start M0:
> SwiftPM skeleton, TinyASR arm64 static-lib link, real `say`-audio decode test, bare
> menu-bar AX/clipboard insertion proof, measurements, then report before M1. Do not commit
> secrets, packs, APKs or personal device data.

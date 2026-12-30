<div align="center">

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/images/hero-dark.png">
  <source media="(prefers-color-scheme: light)" srcset="docs/images/hero-light.png">
  <img alt="TinyFlow — Free, open-source, 100% offline voice dictation for Android" src="docs/images/hero-dark.png" width="100%">
</picture>

<br>

**Free, open-source, 100% offline voice dictation for Android** — right alongside your existing keyboard.

<br>

[![Beta Release](https://img.shields.io/badge/beta-v0.13.0%20%C2%B7%20build%2013-dafa87?style=for-the-badge&labelColor=1a1b19)](https://github.com/apowaf/TinyFlow/releases)
[![Android 13+ ARM64](https://img.shields.io/badge/Android%2013%2B-arm64--v8a-23664d?style=for-the-badge&labelColor=1a1b19)](#download)
[![94 Languages](https://img.shields.io/badge/Languages-94%20Offline-2353ac?style=for-the-badge&labelColor=1a1b19)](#open-source-models--provenance)
[![License: GPL-3.0-or-later](https://img.shields.io/badge/License-GPL--3.0--or--later-4a4c45?style=for-the-badge&labelColor=1a1b19)](LICENSE)
[![ASR: TinyASR Apache-2.0](https://img.shields.io/badge/ASR-TinyASR%20Apache--2.0-7349ba?style=for-the-badge&labelColor=1a1b19)](https://github.com/dkaraush/tinyasr)

<p>
  <a href="#download">Download APK</a> •
  <a href="#demo">Demo</a> •
  <a href="#screenshots">Screenshots</a> •
  <a href="#why-tinyflow">Why TinyFlow</a> •
  <a href="#gestures--controls">Gestures</a> •
  <a href="#privacy--safety">Privacy</a> •
  <a href="#build-from-source">Build</a>
</p>

</div>

> [!NOTE]
> TinyFlow is currently available for **Android (64-bit ARM, Android 13+)**. **PC support (Windows, macOS, Linux) is coming very soon.**

---

## Demo

<p align="center">
  <a href="docs/media/TinyFlow-Launch-X.mp4" title="Watch the 30-second TinyFlow overview">
    <img src="docs/media/demo-poster.png" alt="Watch TinyFlow 30-second overview: offline dictation in Airplane Mode, one-handed gestures, 94 languages, and live appearance customization" width="100%" />
  </a>
</p>

<p align="center">
  <sub>
    <strong>30-second overview</strong> — live Airplane Mode dictation floating above your keyboard (<code>Silero VAD → TinyASR INT4 → TinyPar</code>), one-handed gestures (hands-free lock, drag to cancel, snooze &amp; shake), 94 offline languages, and live appearance customization.
    <br />
    Click the preview above to watch <a href="docs/media/TinyFlow-Launch-X.mp4"><code>TinyFlow-Launch-X.mp4</code></a> (1080p60, 30s).
  </sub>
</p>

---

## Screenshots

<table>
  <tr>
    <td align="center" width="25%">
      <img src="docs/images/screen-bubble.png" alt="TinyFlow floating dictation overlay above your existing Android keyboard" width="100%" />
      <br />
      <strong>Dictate Anywhere</strong>
      <br />
      <sub>Floating controls right above your own keyboard</sub>
    </td>
    <td align="center" width="25%">
      <img src="docs/images/screen-main.png" alt="TinyFlow Main screen with floating bubble toggle and offline language status" width="100%" />
      <br />
      <strong>Clean Control Center</strong>
      <br />
      <sub>One-tap toggle, offline badge &amp; live test pad</sub>
    </td>
    <td align="center" width="25%">
      <img src="docs/images/screen-appearance.png" alt="TinyFlow Appearance customization with live preview, custom hex colors, opacity and size sliders" width="100%" />
      <br />
      <strong>Make It Yours</strong>
      <br />
      <sub>Custom hex colors, opacity, size &amp; side gap</sub>
    </td>
    <td align="center" width="25%">
      <img src="docs/images/screen-languages.png" alt="TinyFlow 94 offline languages picker with compact model packs" width="100%" />
      <br />
      <strong>94 Languages</strong>
      <br />
      <sub>Compact ~30–39 MiB packs downloaded once</sub>
    </td>
  </tr>
</table>

---

## Why TinyFlow?

Tools like **Wispr Flow** proved how effortless voice-first typing can feel — but they lock dictation behind paid subscriptions, accounts, and cloud servers. **TinyFlow** brings that same fast, anywhere dictation completely **free, open source, and offline on your own device**.

| | **TinyFlow** | **Cloud Dictation Apps** |
| :--- | :--- | :--- |
| **Price & Account** | Free forever, no account required | Paid monthly subscription + sign-in |
| **Processing** | 100% on-device (TinyASR + Silero VAD + TinyPar) | Audio streamed to remote cloud servers |
| **Works Offline** | Yes — airplane mode & zero-signal friendly | No — requires active internet |
| **Your Keyboard** | Keep Gboard, HeliBoard, SwiftKey, or anything else | Often forces a separate keyboard |
| **Languages** | 94 languages, dialects & scripts (37 compact packs) | Varies by plan / cloud availability |
| **Source & License** | Open source (`GPL-3.0-or-later`) | Closed-source proprietary |

### Highlights

- **Keep your keyboard** — A lightweight floating bubble appears only when a text field is focused, instead of replacing your keyboard.
- **Automatic punctuation & formatting** — On-device voice activity detection (`Silero VAD`) and punctuation/capitalization (`TinyPar`) produce clean text ready to send.
- **Fast & fluid gestures** — Hold to talk, tap or slide inward to lock hands-free mode, drag down to cancel, or snooze for 10 minutes with shake-to-wake.
- **Deeply customizable** — Tune idle & recording colors independently (presets or any hex code), background opacity, bubble size, side gap, edge snapping, haptics, and sound cues.

---

## Download

Grab the latest **Beta APK** from [**GitHub Releases**](https://github.com/apowaf/TinyFlow/releases).

### Quick Start

1. **Install the APK** on an `arm64-v8a` device running **Android 13 or newer**.
2. **Choose a language** — Open TinyFlow, tap **Change**, search from 94 options, and download your pack once for offline use (~30–39 MiB).
3. **Grant permissions** — Allow microphone access and enable the **TinyFlow** accessibility service in Android Settings *(the accessibility shortcut isn't needed)*.
4. **Turn on bubble** — Focus any text field with your keyboard open and start dictating.

> [!TIP]
> **Sideloading on Android 13+:** Android may restrict accessibility services for sideloaded APKs. If the toggle is grayed out in Accessibility Settings, open **App info → ⋮ (top right) → Allow restricted settings** first, then return to Accessibility Settings.

---

## Gestures & Controls

| Goal | Gesture |
| :--- | :--- |
| **Hold to talk** | Press and hold (~170 ms), speak, and release to insert text at the cursor |
| **Hands-free mode** | Tap the bubble once — or slide inward toward the double arrow during a hold until you feel a tick — then tap **✓** to insert or **×** to discard |
| **Cancel while holding** | Drag down to the red **×** target and release when it snaps in |
| **Reposition bubble** | Drag right away to move anywhere on screen (auto-lifts above the keyboard on reopen and remembers its spot) |
| **10-minute snooze** | Drop the idle bubble onto the bottom-center sleep icon — **shake your phone** or tap **Resume now** in the app to wake it early |

---

## Privacy & Safety

- **Zero audio retention** — Audio is captured as 16 kHz mono PCM16 in memory only, streamed through a bounded queue to TinyASR, and immediately discarded. Touching the bubble pre-primes audio so early syllables aren't clipped; dragging immediately discards that buffer before decoding.
- **Minimal accessibility scope** — The accessibility service checks window bounds, focused editor metadata, and the active input connection strictly to position the bubble and insert text. It never requests view node trees or reads surrounding text, skips password and non-text fields, and cancels immediately if focus changes or the screen locks.
- **Fallback copy** — If a custom editor ignores `commitText`, the last transcript is kept in memory for up to 2 minutes under **Last dictation** on Main (cleared on the next dictation, dismissal, screen lock, or disconnect). Copying marks the clipboard entry as sensitive.

---

## Open-Source Models & Provenance

TinyFlow is built on top of open-source speech recognition software and publicly available model weights:

| Component | Source | Purpose | License |
| :--- | :--- | :--- | :--- |
| **TinyASR** | [dkaraush/tinyasr](https://github.com/dkaraush/tinyasr/tree/c2e03f26442ab2e4b9e14c3919a85eede2f86d84) | Lightweight Rust INT4 Zipformer ASR engine with C API | [Apache-2.0](app/src/main/assets/TinyASR-LICENSE.txt) |
| **Language Packs (`.tzf`)** | [TelegramMessenger/TinyASR](https://huggingface.co/TelegramMessenger/TinyASR/tree/0b8ad96c026b90e3d47e20fa2b3d7b0c87a68239/models) | 37 quantized multilingual acoustic/ASR model packs covering 94 options | [Apache-2.0](app/src/main/assets/TinyASR-LICENSE.txt) |
| **Silero VAD (`silero_vad.onnx`)** | Bundled in [TelegramMessenger/TinyASR](https://huggingface.co/TelegramMessenger/TinyASR/tree/0b8ad96c026b90e3d47e20fa2b3d7b0c87a68239/models) | On-device voice activity detection | [Apache-2.0](app/src/main/assets/TinyASR-LICENSE.txt) |
| **TinyPar (`tinypar.tpar`)** | Bundled in [TelegramMessenger/TinyASR](https://huggingface.co/TelegramMessenger/TinyASR/tree/0b8ad96c026b90e3d47e20fa2b3d7b0c87a68239/models) | Automatic punctuation, capitalization, and paragraph reflow | [Apache-2.0](app/src/main/assets/TinyASR-LICENSE.txt) |

- **Verified downloads:** No model weights are committed to this repository or bundled in the APK. Packs download on demand over HTTPS from the pinned Hugging Face revision and are verified against pinned byte sizes and SHA-256 checksums before decompression into private `noBackupFilesDir` storage.
- **No cloud inference:** Once a language pack is downloaded, dictation works completely offline with zero network calls.

---

## Build from Source

See [docs/BUILDING.md](docs/BUILDING.md) for full prerequisites (JDK 17+, Rust, `cargo-ndk 4.1.2`, Android SDK 36 / NDK `28.2.13676358`), architecture overview, and JVM + on-device instrumentation tests.

```powershell
rustup target add aarch64-linux-android
cargo install cargo-ndk --version 4.1.2 --locked
.\gradlew.bat :app:assembleDebug :app:testDebugUnitTest :app:lintDebug
```

### Contributing

Pull requests and bug reports are welcome — please read [CONTRIBUTING.md](CONTRIBUTING.md) before opening a PR.

<details>
<summary><strong>Updating README screenshots from a real device</strong></summary>

Use [`tools/frame_screenshots.py`](tools/frame_screenshots.py) (requires `pillow`) to wrap raw Android captures into matching device frames:

```powershell
# Frame a folder of raw phone screenshots into docs/images/
python tools/frame_screenshots.py path/to/raw_screenshots/ --out docs/images

# Or capture directly from a connected Android phone via ADB
python tools/frame_screenshots.py --adb docs/images/screen-main.png
```

</details>

---

## License

- **TinyFlow** is free software licensed under the **GNU General Public License v3.0 or later (`GPL-3.0-or-later`)** — see [LICENSE](LICENSE).
- **TinyASR** and the **TelegramMessenger/TinyASR** models are licensed under the **Apache License 2.0** — see [app/src/main/assets/TinyASR-LICENSE.txt](app/src/main/assets/TinyASR-LICENSE.txt) (also included inside the APK).
- The **Gradle Wrapper** retains its upstream Apache-2.0 license.

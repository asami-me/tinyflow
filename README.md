<p align="center">
  <img src="docs/images/hero-dark.png" alt="TinyFlow — offline voice dictation for Android" width="100%">
</p>

# TinyFlow (personal fork) · v0.14.0

Free, open-source, **100% offline voice dictation for Android** that floats above the keyboard you already use. Forked from [apowaf/TinyFlow](https://github.com/apowaf/TinyFlow) (GPL-3.0-or-later), powered by [TinyASR](https://github.com/dkaraush/tinyasr).

- **No keyboard replacement** — keep Gboard, SwiftKey, HeliBoard, anything.
- **No `INTERNET` permission** — provably offline, enforced by a unit test on the manifest.
- **No account, no telemetry, no cloud** — audio stays in memory and is discarded immediately after decoding.

## What this fork adds

| Area | Change |
| :--- | :--- |
| **Offline proof** | `android.permission.INTERNET` removed. Language packs are imported from a file you download in your browser; exact size + SHA-256 checked before use. |
| **Zero-setup runtime models** | Silero VAD and TinyPar are bundled and verified on import (~2.6 MB), so only one language pack file is needed. |
| **Live captions** | While recording, a two-tone caption above the bubble shows finalized words in normal ink and in-progress guesses in accent colour. |
| **Voice editing commands** | Whole-utterance commands: “new line”, “new paragraph”, “delete that”, “delete word”, “backspace”, “clear all”, “select all”, “copy”, “cut”, “paste”, “press enter”, “period”, “comma”, “question mark”, “exclamation mark”, and “literal …” escape. |
| **Cleanup rules** | User-editable replacements in **Voice** tab: `phrase => replacement` or `re:pattern => replacement` (regex, `$1` groups). Runs before commands. |
| **Faster inference** | Native glue pins the inference thread to the phone's fastest cores and sizes TinyASR worker threads to that cluster (up to 4), with 16 KB page alignment. |
| **Own release build** | R8 minification, resource shrinking, non-debuggable release signed with your own keystore via untracked `keystore.properties`; ~6.5 MB APK. |
| **CI + tests** | GitHub Actions build workflow, manifest privacy test, bundled asset hash test, live-preview + command/replacement unit tests. |

Inspired by ideas from [Lysan](https://github.com/jimskin03/lysan) / Kõnele (zero-INTERNET import flow, Kõnele-style voice commands, live captions). See [NOTICE](NOTICE).

---

## Install on the OnePlus 15 (or any arm64 Android 13+ phone)

1. **Install** `app-release.apk` from the build artifacts (or CI). Your own build is signed with your key.
2. **Download a language pack** in the browser: on Main tap **Change**, pick a language (English uses `en-ru-uk.tzf.gz`, ~32 MiB), tap **Open pack link**, save the `.gz` file from Hugging Face.
3. **Import it**: return to TinyFlow and tap **Import file**, choose the downloaded `.tzf.gz` from Downloads. TinyFlow checks size and SHA-256, unpacks to private storage and selects the language.
4. **Permissions**: allow microphone, then enable **TinyFlow** in Accessibility. On Android 13+ sideloaded APKs: **App info → ⋮ → Allow restricted settings** first if the toggle is greyed out.
5. **Turn on the bubble**, focus any text field with your keyboard open, and dictate.

> **OxygenOS / ColorOS tips:** disable battery optimisation for TinyFlow, allow auto-launch, lock it in recents, and turn off auto-revoke permissions for the app — otherwise the foreground microphone service can be killed in the background.

Language packs are shared across languages that use the same model (e.g. English, Russian and Ukrainian share `en-ru-uk`). The pinned Hugging Face revision and every pack hash live in `Models.kt` / `Language.kt`.

---

## Using it

| Goal | Gesture |
| :--- | :--- |
| **Hold to talk** | Press and hold (~170 ms), speak, release to insert at the cursor |
| **Hands-free** | Tap the bubble once — or slide inward toward the double arrow while holding — then tap **✓** to insert or **×** to discard |
| **Cancel while holding** | Drag down to the red **×** and release when it snaps in |
| **Reposition** | Drag right away to move it; it lifts above the keyboard and remembers its spot |
| **10-minute snooze** | Drop the idle bubble on the bottom-centre sleep icon; shake or tap **Resume now** to wake |

### Voice editing (Voice tab)

Commands work when the **entire utterance** is the command (case-insensitive, trailing punctuation ignored). Punctuation, capitalization and paragraph breaks are already produced on-device by TinyPar; commands and replacements run on the final transcript before insertion. Undo/delete commands operate only on text this service inserted in the current editor — TinyFlow never reads surrounding text.

**Replacements** examples:

```text
gonna => going to
re:\b(um|uh|erm)\b\s* =>
re:(\w+)cat => $1CAT
```

---

## Privacy & safety

- **Zero audio retention** — 16 kHz mono PCM16 in memory only, bounded queue, discarded on touch release/cancel. The last transcript stays in memory up to 2 minutes for manual copy fallback and is marked sensitive on the clipboard.
- **No `INTERNET` permission** — cannot upload anything, ever. Model packs are imported by you.
- **Minimal accessibility scope** — checks focused window/IME bounds and editor metadata only; never requests node trees or reads surrounding text; skips password/non-text fields; cancels on focus change or screen lock.
- **No analytics, ads or third-party SDKs** — dependencies are Compose/AndroidX only.

## Build

See [docs/BUILDING.md](docs/BUILDING.md). Short version:

```bash
rustup target add aarch64-linux-android
cargo install cargo-ndk --version 4.1.2 --locked
./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:assembleRelease
```

Requirements: JDK 17+, Rust, Android SDK 36, NDK `28.2.13676358`. Signing uses untracked `keystore.properties` (falls back to debug key when absent).

## Credits & license

- **TinyFlow** upstream by [apowaf](https://github.com/apowaf/TinyFlow) — GPL-3.0-or-later.
- **TinyASR** by [dkaraush](https://github.com/dkaraush/tinyasr) and **TelegramMessenger/TinyASR** model packs — Apache-2.0.
- **Kõnele** (Kaljurand/K6nele) and **Lysan** (jimskin03/lysan) for voice-editing and zero-network design inspiration — Apache-2.0 / GPL-3.0.
- This fork is licensed **GPL-3.0-or-later**. If you distribute a build, publish the source under the same license and keep the notices.

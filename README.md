<p align="center">
  <img src="docs/images/hero-dark.png" alt="TinyFlow — offline voice dictation for Android" width="100%">
</p>

# TinyFlow (independent fork) · v0.17.3

Free, open-source, **100% offline voice dictation for Android** that floats above the keyboard you already use. An independent, unofficial fork of [apowaf/TinyFlow](https://github.com/apowaf/TinyFlow) maintained by [@asami-me](https://github.com/asami-me), released under the same GPL-3.0-or-later license and powered by [TinyASR](https://github.com/dkaraush/tinyasr).

Original TinyFlow by [@apowaf](https://github.com/apowaf) and contributors. Useful changes from this fork are offered back upstream as focused issues/PRs; the upstream project remains the canonical TinyFlow.

**Docs:** [Architecture](docs/ARCHITECTURE.md) · [Project state, debugging & release checklist](docs/STATE.md) · [Building](docs/BUILDING.md) · [macOS plan](docs/MACOS.md)

- **No keyboard replacement** — keep Gboard, SwiftKey, HeliBoard, anything.
- **No `INTERNET` permission** — provably offline, enforced by a unit test on the manifest.
- **No account, no telemetry, no cloud** — audio stays in memory and is discarded immediately after decoding.

## What this fork adds

| Area | Change |
| :--- | :--- |
| **Offline proof** | `android.permission.INTERNET` removed. Language packs are imported from a file you download in your browser; exact size + SHA-256 checked before use. |
| **Zero-setup runtime models** | Silero VAD, TinyPar and TinyLID are bundled and verified on import (~7 MB), so only one language pack file is needed. |
| **Auto-detect language** | Pick languages in **Change** and turn on **Auto-detect** for English + Arabic (Egypt) or any other imported packs (requires ≥2 distinct language groups). TinyLID identifies the spoken language from the first ~1.5 s of speech; on ≥6 GB RAM devices TinyFlow caches up to 2 packs in RAM for instant switches, shows the detected language (`EN ⇄` / `AR ⇄`) on the live caption, and lets you tap the caption while hands-free to flip languages and re-decode the utterance. |
| **Context words** | Add names, commands and jargon in **Voice → Context words**; TinyASR biases its decoding toward them (e.g. `git status`, `ssh`, hostnames). |
| **Take your time** | Recording stays open while you pause to think; tap **✓** when you finish. Optional **Finish after long pause** waits 6 s of silence and is off by default. Hold-to-talk still finishes on release. |
| **Foldable-friendly** | Unfold/fold or rotate while dictating: the active session, bubble and live caption move to the new display without losing your recording, and the test-field draft survives activity recreation. |
| **Resilient insertion** | If the editor briefly loses focus or its input connection restarts while you finish, TinyFlow waits briefly and re-binds the same logical field instead of dropping the dictation; if the field truly changed, the transcript is kept in **Last dictation** for two minutes so you can copy it. |
| **Remove fillers** | Conservative on-device cleanup drops hesitation sounds (“um”, “uh”, “erm”, “اممم”, and two-meem “امم” beside a pause comma) and nearby commas/spaces without rewording; English/Arabic only, so other language packs are untouched. Ambiguous Arabic words like “يعني” stay unless you add a replacement rule. Toggle in **Voice**. |
| **Pack manager** | **Change → Packs** lists imported packs with Verify (SHA-256), Delete, and **Reset speech engine** recovery after a bad crash. |
| **Live captions** | While recording, a two-tone caption above the bubble shows finalized words in normal ink and in-progress guesses in accent colour (`320 dp` wide on unfolded foldables/landscape, compact on phones). On long dictations it follows the newest two lines instead of freezing on the first words. |
| **Voice editing commands** | Whole-utterance commands: “new line”, “new paragraph”, “delete that”, “delete word”, “backspace”, “clear all”, “select all”, “copy”, “cut”, “paste”, “press enter”, “period”, “comma”, “question mark”, “exclamation mark”, and “literal …” escape. |
| **Cleanup rules** | User-editable replacements in **Voice** tab: `phrase => replacement` or `re:pattern => replacement` (regex, `$1` groups). Runs before commands. |
| **Terminal-friendly** | Fields that disable suggestions (Termius, code editors) get lowercased text with trailing sentence punctuation dropped while preserving command dot tokens (`.`, `..`, `.env`); “press enter” sends a real Enter key. Consecutive dictations get a space when needed (without reading editor contents). |
| **Lean always-ready** | Quick Settings tile toggles the bubble from anywhere; the ASR model unloads after 5 minutes idle and the bubble turns itself off after 30 minutes with the screen locked. |
| **Faster inference** | Native glue pins inference to the phone's fastest cores with one shared C11/pthread worker pool across cached decoders and TinyLID (up to 4 threads), uses low-CPU streaming previews with full `beam=4` finalization, aligns capture to TinyASR's native 40 ms frames, and links with 16 KB page alignment. |
| **Own release build** | R8 minification, resource shrinking, non-debuggable release signed with your own keystore via untracked `keystore.properties`; ~10 MB APK. |
| **Local CI + tests** | `./scripts/ci.sh` gate (tests, lint, androidTest compile, debug + release APK verification) and 49 JVM tests: manifest privacy, bundled asset hashes, live-preview, end-of-turn, spacing, filler removal, terminal-mode, language/session and command/replacement units. |

Inspired by ideas from [Lysan](https://github.com/jimskin03/lysan) / Kõnele (zero-INTERNET import flow, Kõnele-style voice commands, live captions). See [NOTICE](NOTICE).

---

## Install on an arm64 Android 13+ phone

1. **Install** `app-release.apk` from the [Releases page](https://github.com/asami-me/tinyflow/releases) (or build locally with `./scripts/ci.sh`). Release APKs from this fork are signed with a different key than upstream TinyFlow, so uninstall the upstream app first before installing this build.
2. **Download a language pack** in the browser: on Main tap **Change**, pick a language (English uses `en-ru-uk.tzf.gz`, ~32 MiB), tap **Open pack link**, save the `.gz` file from Hugging Face.
3. **Import it**: return to TinyFlow and tap **Import file**, choose the downloaded `.tzf.gz` from Downloads. TinyFlow checks size and SHA-256, unpacks to private storage and selects the language. Add more packs the same way, then use **Change → Auto-detect** to detect between them (e.g. English and Arabic (Egypt)); **Change → Packs** can verify or delete installed packs.
4. **Permissions**: allow microphone, then enable **TinyFlow** in Accessibility. On Android 13+ sideloaded APKs: **App info → ⋮ → Allow restricted settings** first if the toggle is greyed out.
5. **Turn on the bubble**, focus any text field with your keyboard open, and dictate.

> **OxygenOS / ColorOS tips:** disable battery optimisation for TinyFlow, allow auto-launch, lock it in recents, and turn off auto-revoke permissions for the app — otherwise the foreground microphone service can be killed in the background.

Language packs are shared across languages that use the same model (e.g. English, Russian and Ukrainian share `en-ru-uk`). The pinned Hugging Face revision and every pack hash live in `Models.kt` / `Language.kt`.

---

## Using it

| Goal | Gesture |
| :--- | :--- |
| **Hold to talk** | Press and hold (~170 ms), speak, release to insert at the cursor |
| **Hands-free** | Tap the bubble once — or slide inward toward the double arrow while holding — speak at your own pace, then tap **✓** to insert or **×** to discard (optional Finish after long pause in **Voice**) |
| **Cancel while holding** | Drag down to the red **×** and release when it snaps in |
| **Reposition** | Drag right away to move it; it lifts above the keyboard and remembers its spot |
| **10-minute snooze** | Drop the idle bubble on the bottom-centre sleep icon; shake or tap **Resume now** to wake |

### Voice editing (Voice tab)

Commands work when the **entire utterance** is the command (case-insensitive, trailing punctuation ignored). Punctuation, capitalization and paragraph breaks are already produced on-device by TinyPar; commands and replacements run on the final transcript before insertion. Undo/delete commands operate only on text this service inserted in the current editor — TinyFlow never reads surrounding text.

**Terminals and code fields:** when the focused field disables keyboard suggestions (Termius does), TinyFlow lowercases the transcript, strips trailing sentence punctuation, and sends “press enter” as a hardware Enter key so commands run. Recognition itself still comes from the same offline model, and replacement rules run after the terminal cleanup so you can map misheard words (e.g. `get status => git status`).

**Take your time:** hands-free recording does not finish when you pause to think. Tap **✓** when you're done (hold-to-talk still finishes on release). **Finish after long pause** in **Voice** is off by default; when enabled it waits 6 seconds of transcript silence before inserting. **Remove fillers** (on by default) drops hesitation sounds such as “um”, “uh”, “erm”, “اممم” and two-meem “امم” beside a pause comma, with the commas/spaces around them, without rewriting the rest. Ambiguous Arabic discourse words like “يعني”, “طب” or “بص” are left alone; add them as replacement rules if you want them removed.

**Spacing:** consecutive dictations into the same field get a space when the previous inserted text did not end with whitespace and the new text starts with a letter, digit or quote; TinyFlow uses only its own insertion history, never the editor contents.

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
./scripts/ci.sh
```

Requirements: JDK 17+, Rust, Android SDK 36, NDK `28.2.13676358`. Signing uses untracked `keystore.properties` (falls back to debug key when absent).

## Credits & license

- **TinyFlow** upstream by [apowaf](https://github.com/apowaf/TinyFlow) — GPL-3.0-or-later.
- **TinyASR** by [dkaraush](https://github.com/dkaraush/tinyasr) and **TelegramMessenger/TinyASR** model packs — Apache-2.0.
- **Kõnele** (Kaljurand/K6nele) and **Lysan** (jimskin03/lysan) for voice-editing and zero-network design inspiration — Apache-2.0 / GPL-3.0.
- This fork is licensed **GPL-3.0-or-later**. If you distribute a build, publish the source under the same license and keep the notices.

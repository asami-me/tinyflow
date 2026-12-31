# Building & Verifying TinyFlow

## Prerequisites

- **JDK** 17+
- **Git**
- **Rust** stable toolchain (`rustup`) with the `aarch64-linux-android` target
- **cargo-ndk** `4.1.2`
- **Android SDK** Platform `36`, Build Tools `36.0.0`
- **Android NDK** `28.2.13676358`

Set `sdk.dir` in untracked `local.properties` (or `ANDROID_HOME`). Set `ANDROID_NDK_HOME` if your NDK is installed outside `$ANDROID_HOME/ndk/28.2.13676358`.

## Build

```bash
rustup target add aarch64-linux-android
cargo install cargo-ndk --version 4.1.2 --locked
./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:assembleRelease
```

- The **release** build enables R8 minification and resource shrinking, producing a small (~10 MB) APK at `app/build/outputs/apk/release/app-release.apk`.
- Signing is read from untracked `keystore.properties` in the repository root (see `.gitignore`):
  ```properties
  storeFile=/absolute/path/to/release.jks
  storePassword=…
  keyAlias=tinyflow
  keyPassword=…
  ```
  If `keystore.properties` is absent, release falls back to the debug keystore so forks can still build.
- **macOS:** the NDK ships its LLVM toolchain under `toolchains/llvm/prebuilt/darwin-x86_64` (universal binaries), which the Gradle task detects automatically.
- **Local CI gate:** `./scripts/ci.sh` runs unit tests, lint, debug + release builds, then verifies the release APK signature, 16 KB alignment and prints its SHA-256. No GitHub Actions minutes are needed; keep this green before every commit or release.

### How `compileTinyAsr` Works

The Gradle task `compileTinyAsr` (invoked before `preBuild`) sparse-checks out the pinned [TinyASR source](https://github.com/dkaraush/tinyasr/tree/c2e03f26442ab2e4b9e14c3919a85eede2f86d84) into the git-ignored `build/tinyasr/` directory, builds `libtinyasr.a` with `--features c-api`, and links it with `app/src/main/cpp/tinyflow.c` into `libtinyflow.so` using NDK Clang (with 16 KB page alignment and big-core pinning).

- The first build requires internet access to fetch the pinned TinyASR revision and Gradle/Cargo dependencies. The app itself declares no `INTERNET` permission.
- The debug APK is output to `app/build/outputs/apk/debug/app-debug.apk`.

## Runtime Models

- **Bundled:** `app/src/main/assets/models/silero_vad.onnx`, `tinypar.tpar` and `tinylid.bin` (~7 MB, Apache-2.0). They are unpacked to private storage on demand and verified against pinned SHA-256 values in `Models.kt` (`ManifestPrivacyTest` also checks the bundled assets). TinyLID (4.4 MB) powers automatic language detection; `tinylid_set_vad` returns 0 on success.
- **Language packs (`.tzf.gz`):** never bundled. The user opens the pinned Hugging Face URL for the selected language in a browser, downloads the pack, and imports it through the system file picker. `Models.kt` verifies exact size and SHA-256 before decompressing.

## Verification & Tests

For the current release snapshot, debugging playbook (`TinyFlow:W` logs, exit-info checks) and release checklist, see [STATE.md](STATE.md).

### JVM Unit Tests

```bash
./gradlew :app:testDebugUnitTest :app:lintDebug
```

49 JVM tests cover editor eligibility, single-use/retargeting sessions, gesture state machine, edge snapping & free placement, Unicode & paragraph replacement, live partial previews, end-of-turn event handling, filler removal, smart spacing, terminal-mode cleanup, spoken commands and replacement rules, shake detection, language catalog integrity, bundled asset hashes, model checksum verification, and a manifest privacy test that fails if `INTERNET` is ever declared.

### On-Device Instrumentation Tests (ARM64 Android 13+)

These tests run on a connected `arm64-v8a` device and verify real offline decoding and overlay touch gestures. Import the English (`en-ru-uk`) pack in the app first.

```bash
./tools/New-TestSpeech.ps1    # Windows; on Linux/macOS supply app/build/test-audio/speech.pcm
./gradlew :app:assembleDebug :app:assembleDebugAndroidTest
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb install -r -t app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb shell am instrument -w -e class 'org.tinyflow.OfflineTest#decodeOffline' org.tinyflow.test/androidx.test.runner.AndroidJUnitRunner
adb shell am instrument -w -e class 'org.tinyflow.GestureWindowTest' org.tinyflow.test/androidx.test.runner.AndroidJUnitRunner
adb uninstall org.tinyflow.test
```

- `tools/New-TestSpeech.ps1` generates a 16 kHz mono signed little-endian PCM16 fixture at `app/build/test-audio/speech.pcm` using Windows SAPI (`"The quick brown fox jumps over the lazy dog. Today is a beautiful day."`).
- `GestureWindowTest` sends touch events to an isolated `FloatingBubble` backed by a simulated `WindowManager` without touching the microphone or other apps.
- `BubbleTest` is an optional end-to-end test that requires an unlocked device, visible software keyboard, and an active TinyFlow accessibility service binding.

## Architecture Overview

See [ARCHITECTURE.md](ARCHITECTURE.md) for the full data flow, state machines, constants and extension points. Quick file map:

| Area | Files |
| :--- | :--- |
| Native JNI & ASR wrapper (big-core pinning, threads) | `app/src/main/cpp/tinyflow.c`, `TinyAsr.kt` |
| Model catalog, bundled runtime models, verified import, pack manager | `Language.kt`, `Models.kt` |
| Audio capture, live partials, auto language detection, auto-finish, inference service | `MicService.kt`, `EngineGuard.kt` |
| Transcript post-processing: commands & replacements | `Utterance.kt` |
| Accessibility overlay, session guard, editor commands | `BubbleService.kt`, `Session.kt`, `ShakeDetector.kt` |
| Floating bubble view, gestures, live caption overlay | `FloatingBubble.kt`, `BubbleGesture.kt`, `BubbleStyle.kt`, `InteractionSounds.kt` |
| App UI (Jetpack Compose) | `MainActivity.kt`, `Appearance.kt`, `VoiceSettings.kt`, `Guide.kt`, `LanguagePicker.kt` |

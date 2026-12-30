# Contributing to TinyFlow

Contributions, bug reports, and pull requests are welcome!

## Guidelines

- **Keep it offline & private:** TinyFlow never uploads audio, scrapes screen content/node trees, or reads surrounding text. Please preserve these invariants.
- **Keep it small and clean:** Favor focused, readable changes over heavy dependencies.
- **License headers:** New source files should include `// SPDX-License-Identifier: GPL-3.0-or-later` (or `# SPDX-License-Identifier: GPL-3.0-or-later` for scripts). By contributing, you agree that your contributions are licensed under **GPL-3.0-or-later**.
- **Never commit secrets or language packs:** `local.properties`, keystores, APKs and `.tzf` packs are git-ignored. The two small runtime models bundled in `app/src/main/assets/models/` (Silero VAD, TinyPar) are intentional and SHA-256 verified by tests.

## Before Opening a Pull Request

1. Build and run JVM tests and Android Lint:
   ```powershell
   .\gradlew.bat :app:testDebugUnitTest :app:lintDebug
   ```
2. If you changed gesture, overlay, audio, or ASR code, verify on an `arm64-v8a` Android 13+ device (see [docs/BUILDING.md](docs/BUILDING.md)).
3. Fill out the pull request template clearly, including screenshots or screen recordings for UI changes.

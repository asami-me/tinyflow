#!/usr/bin/env bash
# Local CI gate for TinyFlow. Runs unit tests, lint, debug + release builds and verifies the release APK.
# Usage: ./scripts/ci.sh
set -euo pipefail

cd "$(dirname "$0")/.."

if [[ -z "${ANDROID_HOME:-}" && -f local.properties ]]; then
  ANDROID_HOME=$(grep -s '^sdk.dir=' local.properties | cut -d= -f2- || true)
fi
if [[ -z "${ANDROID_HOME:-}" ]]; then
  echo "Set sdk.dir in local.properties or ANDROID_HOME" >&2
  exit 1
fi
export ANDROID_HOME

echo "==> Tests, lint, debug + release APKs"
./gradlew --console=plain :app:testDebugUnitTest :app:lintDebug :app:compileDebugAndroidTestKotlin :app:assembleDebug :app:assembleRelease

APK=app/build/outputs/apk/release/app-release.apk
if [[ ! -f "$APK" ]]; then
  echo "Release APK missing: $APK" >&2
  exit 1
fi

BUILD_TOOLS=$(ls -d "$ANDROID_HOME"/build-tools/* 2>/dev/null | sort -V | tail -n 1 || true)
if [[ -n "$BUILD_TOOLS" && -x "$BUILD_TOOLS/apksigner" ]]; then
  echo "==> Release APK signature"
  "$BUILD_TOOLS/apksigner" verify --print-certs "$APK" | grep -E "Verifies|DN"
  "$BUILD_TOOLS/zipalign" -c -P 16 4 "$APK" && echo "16 KB page alignment OK"
fi

echo "==> Release artifact"
ls -lh "$APK"
if command -v shasum >/dev/null 2>&1; then shasum -a 256 "$APK"; else sha256sum "$APK"; fi

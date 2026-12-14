#!/data/data/com.termux/files/usr/bin/bash
set -Eeuo pipefail

PROJECT_DIR="$(cd "$(dirname "$0")/.." && pwd)"
cd "$PROJECT_DIR"

GRADLE_VERSION="8.13"
GRADLE_SHA256="20f1b1176237254a6fc204d8434196fa11a4cfb387567519c61556e8710aed78"
GRADLE_HOME_DIR="$HOME/.gradle/clg-mate/gradle-$GRADLE_VERSION"
GRADLE_BIN="$GRADLE_HOME_DIR/bin/gradle"
LOG_FILE="$PROJECT_DIR/output/build-v2.4.0.log"

fail() { echo "ERROR: $*" >&2; exit 1; }

command -v java >/dev/null 2>&1 || fail "Java missing. Run: pkg install openjdk-21"
command -v aapt2 >/dev/null 2>&1 || fail "Termux-native AAPT2 missing. Run: pkg install aapt2"
command -v unzip >/dev/null 2>&1 || fail "unzip missing. Run: pkg install unzip"
command -v curl >/dev/null 2>&1 || fail "curl missing. Run: pkg install curl"
command -v sha256sum >/dev/null 2>&1 || fail "sha256sum missing. Run: pkg install coreutils"

JAVA_MAJOR="$(java -version 2>&1 | awk -F '[".]' '/version/ {print $2; exit}')"
[ -n "$JAVA_MAJOR" ] && [ "$JAVA_MAJOR" -ge 17 ] || fail "Java 17 or newer is required; Java 21 is recommended."

ANDROID_HOME="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
if [ -z "$ANDROID_HOME" ]; then
  if [ -d "$HOME/android-sdk" ]; then
    ANDROID_HOME="$HOME/android-sdk"
  elif [ -n "${PREFIX:-}" ] && [ -d "$PREFIX/opt/android-sdk" ]; then
    ANDROID_HOME="$PREFIX/opt/android-sdk"
  fi
fi
[ -n "$ANDROID_HOME" ] && [ -d "$ANDROID_HOME" ] || fail "Android SDK not found. Set ANDROID_HOME to your SDK path."
[ -f "$ANDROID_HOME/platforms/android-36/android.jar" ] || fail "Android SDK Platform 36 missing. Install platforms;android-36."
[ -d "$ANDROID_HOME/build-tools/36.0.0" ] || fail "Android Build Tools 36.0.0 missing. Install build-tools;36.0.0."
export ANDROID_HOME ANDROID_SDK_ROOT="$ANDROID_HOME"
export PATH="$ANDROID_HOME/platform-tools:$ANDROID_HOME/build-tools/36.0.0:$PATH"
export JAVA_HOME="${JAVA_HOME:-$(dirname "$(dirname "$(readlink -f "$(command -v java)")")")}" 
TERMUX_AAPT2="$(command -v aapt2)"

if [ ! -x "$GRADLE_BIN" ]; then
  mkdir -p "$(dirname "$GRADLE_HOME_DIR")"
  ARCHIVE="$HOME/.gradle/clg-mate/gradle-$GRADLE_VERSION-bin.zip"
  echo "Downloading the pinned Gradle $GRADLE_VERSION distribution (first build only)…"
  curl -fL --retry 3 --connect-timeout 20 \
    "https://services.gradle.org/distributions/gradle-$GRADLE_VERSION-bin.zip" -o "$ARCHIVE" || fail "Gradle download failed. Check internet access, then run this script again."
  ACTUAL_SHA256="$(sha256sum "$ARCHIVE" | awk '{print $1}')"
  [ "$ACTUAL_SHA256" = "$GRADLE_SHA256" ] || { rm -f "$ARCHIVE"; fail "Gradle archive checksum mismatch. Download removed; retry on a trusted network."; }
  unzip -q "$ARCHIVE" -d "$(dirname "$GRADLE_HOME_DIR")"
  rm -f "$ARCHIVE"
fi

ACTUAL_GRADLE_VERSION="$("$GRADLE_BIN" --version | awk '/^Gradle / {print $2; exit}')"
[ "$ACTUAL_GRADLE_VERSION" = "$GRADLE_VERSION" ] || fail "Expected Gradle $GRADLE_VERSION, got $ACTUAL_GRADLE_VERSION."

mkdir -p "$PROJECT_DIR/output"
rm -f "$LOG_FILE"
echo "CLG MATE 2.5.0 • Java $JAVA_MAJOR • Gradle $GRADLE_VERSION • SDK 36"
echo "Using Termux-native AAPT2: $TERMUX_AAPT2"
"$TERMUX_AAPT2" version

set +e
"$GRADLE_BIN" --no-daemon --max-workers=2 --stacktrace \
  -Pandroid.aapt2FromMavenOverride="$TERMUX_AAPT2" \
  clean assembleDebug 2>&1 | tee "$LOG_FILE"
BUILD_STATUS=${PIPESTATUS[0]}
set -e
if [ "$BUILD_STATUS" -ne 0 ]; then
  echo
  echo "BUILD FAILED. The full log is saved at: $LOG_FILE"
  echo "Important compiler/error lines:"
  grep -nE 'error:|What went wrong:|Could not|failed' "$LOG_FILE" | tail -30 || true
  exit "$BUILD_STATUS"
fi

SOURCE_APK="$PROJECT_DIR/app/build/outputs/apk/debug/app-debug.apk"
[ -s "$SOURCE_APK" ] || fail "Gradle succeeded but the expected APK is missing: $SOURCE_APK"
APK_OUT="$PROJECT_DIR/output/CLG-MATE-v2.5.0-debug.apk"
cp "$SOURCE_APK" "$APK_OUT"
if [ -d "$HOME/storage/downloads" ]; then
  cp "$APK_OUT" "$HOME/storage/downloads/CLG-MATE-v2.5.0-debug.apk"
  echo "APK copied to: $HOME/storage/downloads/CLG-MATE-v2.5.0-debug.apk"
fi
printf '\nBUILD SUCCESSFUL\nAPK: %s\n' "$APK_OUT"
sha256sum "$APK_OUT"

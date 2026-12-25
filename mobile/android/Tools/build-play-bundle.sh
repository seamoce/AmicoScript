#!/usr/bin/env bash
# Builds the signed .aab for Google Play. Needs the key from create-upload-key.sh.
set -euo pipefail
cd "$(dirname "$0")/.."
export JAVA_HOME="${JAVA_HOME:-/opt/homebrew/opt/openjdk@17}"
export ANDROID_HOME="${ANDROID_HOME:-/opt/homebrew/share/android-commandlinetools}"
export AMICO_UPLOAD_STORE="${AMICO_UPLOAD_STORE:-$HOME/.android/amicoscript-upload.p12}"
[[ -f "$AMICO_UPLOAD_STORE" ]] || { echo "No upload key: run Tools/create-upload-key.sh first." >&2; exit 1; }
AMICO_UPLOAD_PASSWORD="$(security find-generic-password -a upload -s amicoscript-upload -w)"
export AMICO_UPLOAD_PASSWORD
# No daemon: a reused one would keep the password in memory.
./gradlew --no-daemon testDebugUnitTest lintRelease bundleRelease
bundle="$PWD/app/build/outputs/bundle/release/app-release.aab"
"$JAVA_HOME/bin/jarsigner" -J-Duser.language=en -verify "$bundle" | grep -q "jar verified" || { echo "Bundle is not signed." >&2; exit 1; }
"$JAVA_HOME/bin/keytool" -J-Duser.language=en -printcert -jarfile "$bundle" | grep -E "Owner|SHA256:"
echo "$bundle"

#!/usr/bin/env bash
# Run once, in your own terminal: creates the Play upload key and stores its password in the macOS keychain.
set -euo pipefail
export JAVA_HOME="${JAVA_HOME:-/opt/homebrew/opt/openjdk@17}"
store="${AMICO_UPLOAD_STORE:-$HOME/.android/amicoscript-upload.p12}"
[[ ! -e "$store" ]] || { echo "Already exists, not overwritten: $store" >&2; exit 1; }
read -rsp "Choose the upload key password (6+ characters): " password; echo
read -rsp "Repeat it: " again; echo
[[ "$password" == "$again" && ${#password} -ge 6 ]] || { echo "Passwords differ or are too short." >&2; exit 1; }
mkdir -p "$(dirname "$store")"
umask 077
AMICO_UPLOAD_PASSWORD="$password" "$JAVA_HOME/bin/keytool" -genkeypair -storetype PKCS12 -keystore "$store" \
  -alias upload -keyalg RSA -keysize 4096 -validity 10000 -dname "CN=AmicoScript" \
  -storepass:env AMICO_UPLOAD_PASSWORD
# -w last makes security prompt, so the password never appears in the process list.
echo "Now save the same password in the keychain:"
security add-generic-password -U -a upload -s amicoscript-upload -w
echo "Created $store. Back up this file and its password somewhere safe."

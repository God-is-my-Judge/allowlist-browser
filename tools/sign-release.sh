#!/usr/bin/env bash
# Builds the public release, signed with the release key. Run it yourself, in a terminal:
#
#   allowlist-browser/tools/sign-release.sh            # the APKs for GitHub and Obtainium
#   allowlist-browser/tools/sign-release.sh --bundle   # the App Bundle (.aab) for Google Play
#
# It asks for the key's password and checks it opens the key before building (three tries), then
# shows the certificate so you can see it's the right key. The password stays in this script's
# memory and goes to Gradle through the environment for this one build; the configuration cache
# is off for it, so Gradle doesn't store it either. Nothing is written to disk or shown.
#
# Where the key is and its alias come from ~/.allowlist-release/signing.properties
# (storeFile, keyAlias), or the file named by ALLOWLIST_SIGNING.
set -euo pipefail
cd "$(dirname "$0")/.."
TASK=assemblePublicRelease; OUT=app/build/outputs/apk/public/release/
if [ "${1:-}" = "--bundle" ]; then TASK=bundlePublicRelease; OUT=app/build/outputs/bundle/publicRelease/; shift; fi
PROPS="${ALLOWLIST_SIGNING:-$HOME/.allowlist-release/signing.properties}"
[ -r "$PROPS" ] || { echo "No $PROPS: make a key first with tools/make-release-key.sh." >&2; exit 1; }
value() { sed -n "s/^[[:space:]]*$1[[:space:]]*[=:][[:space:]]*//p" "$PROPS" | tail -1; }
KEY=$(value storeFile)
ALIAS=$(value keyAlias)
[ -r "$KEY" ] || { echo "The key file named in $PROPS isn't there: $KEY" >&2; exit 1; }
KEYTOOL="${JAVA_HOME_ANDROID:-$HOME/Android/jdk-21}/bin/keytool"
[ -x "$KEYTOOL" ] || KEYTOOL=keytool
if grep -q -E '^[[:space:]]*(storePassword|keyPassword)[[:space:]]*[=:]' "$PROPS"; then
  echo "Note: $PROPS still has a password line. This script uses the one you type."
fi

for try in 1 2 3; do
  IFS= read -r -s -p "Password for the release key: " ALLOWLIST_KEY_PASSWORD; echo
  export ALLOWLIST_KEY_PASSWORD
  if out=$("$KEYTOOL" -list -v -keystore "$KEY" -storetype PKCS12 -alias "$ALIAS" \
             -storepass:env ALLOWLIST_KEY_PASSWORD 2>&1); then
    sha=$(printf '%s\n' "$out" | sed -n 's/^[[:space:]]*SHA256:[[:space:]]*//p' | head -1)
    echo "Key opened: certificate ${sha:0:11} … ${sha: -11}. Building…"
    break
  fi
  unset ALLOWLIST_KEY_PASSWORD
  left=$((3 - try))
  if [ "$left" -eq 0 ]; then echo "That password doesn't open the key. Stopping."; exit 1; fi
  echo "That password doesn't open the key. Try again ($left left)."
done

# Gradle needs the Android SDK: local.properties, ANDROID_HOME, or the usual place.
if [ ! -f local.properties ] && [ -z "${ANDROID_HOME:-}" ] && [ -d "$HOME/Android/Sdk" ]; then
  export ANDROID_HOME="$HOME/Android/Sdk"
fi

./gradlew --no-configuration-cache "$TASK" "$@"
unset ALLOWLIST_KEY_PASSWORD
echo "Signed: $OUT"; ls -1 "$OUT" | grep -E "\.(apk|aab)$" || true

#!/usr/bin/env bash
# Builds the public release, signed with the release key. Run it yourself, in a terminal:
#
#   allowlist-browser/tools/sign-release.sh            # the APKs for GitHub and Obtainium
#   allowlist-browser/tools/sign-release.sh --bundle   # the App Bundle (.aab) for Google Play
#   allowlist-browser/tools/sign-release.sh --both     # both, with one password
#   add --skip-youtube-check                              # a test build while YouTube is broken
#
# Every signed build checks the YouTube focus option against live YouTube and stops if it's broken
# or the check can't run (no Node, no Chromium, offline). --skip-youtube-check skips it for a test
# build; such a build isn't recorded as checked, so tools/release-engine-update.sh won't publish it.
#
# The APKs and the bundle are built in separate Gradle runs: while a bundle is being built the
# per-phone APK splits are off, so one run would give a single universal APK instead.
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
APKS=app/build/outputs/apk/public/release/; AAB=app/build/outputs/bundle/publicRelease/
TASKS=(assemblePublicRelease); OUTS=("$APKS"); SKIP_YOUTUBE=; GRADLE_ARGS=()
for a in "$@"; do
  case "$a" in
    --bundle) TASKS=(bundlePublicRelease); OUTS=("$AAB") ;;
    --both)   TASKS=(assemblePublicRelease bundlePublicRelease); OUTS=("$APKS" "$AAB") ;;
    --skip-youtube-check) SKIP_YOUTUBE=1 ;;
    *[Bb]undle*|*assemble*) echo "Give --bundle or --both rather than a Gradle task ($a)." >&2; exit 1 ;;
    *) GRADLE_ARGS+=("$a") ;;
  esac
done
# A pass is recorded per signing run: never keep one from an earlier build.
rm -rf app/build/youtube-check
if [ -n "$SKIP_YOUTUBE" ]; then GRADLE_ARGS+=(-PskipYouTubeCheck); else export REQUIRE_LIVE_YOUTUBE=1; fi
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

# Ubuntu blocks the sandbox a downloaded Chromium normally uses, so the YouTube check's browser
# stops at once in an ordinary terminal. An installed browser's own sandbox helper works instead.
if [ -z "${CHROME_DEVEL_SANDBOX:-}" ]; then
  for helper in /opt/google/chrome/chrome-sandbox /opt/brave.com/brave/chrome-sandbox /usr/lib/chromium/chrome-sandbox; do
    if [ -u "$helper" ] && [ -x "$helper" ]; then export CHROME_DEVEL_SANDBOX="$helper"; break; fi
  done
fi

for task in "${TASKS[@]}"; do
  if ! ./gradlew --no-configuration-cache "$task" ${GRADLE_ARGS[@]+"${GRADLE_ARGS[@]}"}; then
    unset ALLOWLIST_KEY_PASSWORD
    echo
    echo "The build stopped. If the YouTube focus check failed (see above):"
    echo "  'inconclusive': the check couldn't run (its browser didn't start, or no internet)."
    echo "  anything else: YouTube has probably changed its pages and the option needs fixing."
    echo "Either way, fix it before a release. For a test build only:"
    echo "  tools/sign-release.sh $* --skip-youtube-check"
    exit 1
  fi
done
unset ALLOWLIST_KEY_PASSWORD
for out in "${OUTS[@]}"; do echo "Signed: $out"; ls -1 "$out" | grep -E "\.(apk|aab)$" || true; done
if [ -n "$SKIP_YOUTUBE" ]; then
  echo "!! YouTube focus check SKIPPED: for testing only. The release script won't publish this build."
else
  echo "YouTube focus option checked against live YouTube: passed."
fi

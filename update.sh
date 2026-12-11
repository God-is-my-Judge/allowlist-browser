#!/usr/bin/env bash
# Keeps the browser's engine (GeckoView) up to date. Mozilla ships a new release about
# every 4 weeks, with security fixes in between; each one fixes holes that pages could use.
#
#   ./update.sh            check, and if there's a newer engine: update, test, build the phone APK
#   ./update.sh --check    only say whether there's a newer engine
#
# On success the new APK is in the release folder (see "./dev.sh release"); install it
# on the phone the same way as before (it replaces the old one and keeps the list and PIN).
# If the new engine needs other changes (a newer Android SDK or Kotlin), nothing is changed,
# and the build error is printed: that update needs a hand.
#
# Contacts maven.mozilla.org only (the same place the build downloads the engine from).
set -euo pipefail
cd "$(dirname "$0")"
eval "$(./dev.sh env)"   # Java and the Android tools, for the Gradle calls here (the timer has a bare environment)

GRADLE=app/build.gradle.kts
META=https://maven.mozilla.org/maven2/org/mozilla/geckoview/geckoview/maven-metadata.xml

have=$(sed -n 's/.*org\.mozilla\.geckoview:geckoview:\([0-9.]*\)".*/\1/p' "$GRADLE")
[ -n "$have" ] || { echo "Couldn't find the GeckoView version in $GRADLE" >&2; exit 2; }

xml=$(curl -fsS --max-time 30 "$META") || { echo "Couldn't reach maven.mozilla.org" >&2; exit 2; }
# Every <version> in the list (Mozilla sends it as one long line), newest by version order
# (major.minor.buildid), not by listing order.
versions=$(printf '%s\n' "$xml" | grep -oE '<version>[0-9][0-9.]*</version>' | sed 's/<[^>]*>//g' || true)
latest=$(printf '%s\n' "$versions" | sort -t. -k1,1n -k2,2n -k3,3n | tail -1)
count=$(printf '%s\n' "$versions" | grep -c . || true)
[ -n "$latest" ] && [ "$count" -ge 10 ] || { echo "Couldn't read the version list from maven.mozilla.org" >&2; exit 2; }

newer=$(printf '%s\n%s\n' "$have" "$latest" | sort -t. -k1,1n -k2,2n -k3,3n | tail -1)
if [ "$latest" = "$have" ]; then
  echo "Up to date: GeckoView $have (newest of $count at Mozilla)"
  exit 0
fi
# Mozilla always lists the version this app was built with, so the newest can't be older.
# If it is, the list wasn't read right: say so rather than "up to date".
if [ "$newer" = "$have" ]; then
  echo "Couldn't read the version list from maven.mozilla.org (newest found, $latest, is older than $have)" >&2
  exit 2
fi
echo "Newer engine: GeckoView $latest (this app has $have)"
[ "${1:-}" = "--check" ] && exit 10

cp "$GRADLE" "$GRADLE.before-update"
restore() {
  mv "$GRADLE.before-update" "$GRADLE"
  git checkout -- legal/runtime-inventory.json legal/RUNTIME-DEPENDENCIES.md \
    app/src/main/assets/notices/runtime-dependencies.txt app/src/main/assets/notices/geckoview.txt 2>/dev/null || true
  echo "Nothing changed: still GeckoView $have." >&2
}

code=$(sed -n 's/.*versionCode = \([0-9]*\).*/\1/p' "$GRADLE")
name=$(sed -n 's/.*versionName = "\([0-9]*\)\.\([0-9]*\)\.\([0-9]*\)".*/\1.\2.\3/p' "$GRADLE")
next="${name%.*}.$(( ${name##*.} + 1 ))"
sed -i -e "s/org\.mozilla\.geckoview:geckoview:$have/org.mozilla.geckoview:geckoview:$latest/" \
       -e "s/versionCode = $code/versionCode = $(( code + 1 ))/" \
       -e "s/versionName = \"$name\"/versionName = \"$next\"/" "$GRADLE"

# The app's licence notices must match the engine inside it: regenerate the runtime inventory
# from the real build and audit it (see legal/RUNTIME-DEPENDENCIES.md), then build.
# A new dependency or licence the audit doesn't know stops the update here for a person to review.
log=$(mktemp)
if ./dev.sh build > "$log" 2>&1 &&
   ./gradlew -q -I tools/export-runtime-licenses.gradle :app:exportRuntimeLicenseInputs --offline --no-configuration-cache \
     -Dallowlist.license.configuration=personalReleaseRuntimeClasspath >> "$log" 2>&1 &&
   python3 tools/audit-runtime-licenses.py >> "$log" 2>&1 &&
   ./dev.sh release >> "$log" 2>&1; then
  rm -f "$GRADLE.before-update"
  echo "Built version $next with GeckoView $latest:"
  grep -E '\.apk$' "$log" || true
  echo "Install it on the phone the same way as before."
  command -v notify-send > /dev/null && notify-send "Allowlist Browser $next is ready" "New engine (GeckoView $latest). Install it on the phone." || true
else
  echo "The build with GeckoView $latest failed. Last lines:" >&2
  tail -25 "$log" >&2
  restore
  exit 1
fi
rm -f "$log"

#!/usr/bin/env bash
# Checks that a build really browses with its engine, on its own headless emulator. The "smoke" build
# is the release's optimized code with test logging on; a debug build works too, but skips R8.
# The unit tests check the app's rules; this checks the engine underneath them:
#
#   1. an allowed page (read.csbible.com, on the starter list) loads,
#   2. the filter is running inside the engine (it refuses at least one off-list part of that page),
#   3. an off-list site (example.com) shows "Not on the list" and never loads,
#   4. incoming links reuse an empty tab and preserve a loaded page,
#   5. nothing crashed, and the filter never reported that it couldn't start.
#
#   tools/engine-smoke-test.sh app/build/outputs/apk/public/smoke/app-public-x86_64-smoke.apk [LOGDIR]
#
# Needs the internet (the allowed page is real). Uses its own emulator, "allowlist-engine-check",
# on port 5600 (SMOKE_PORT), created on first use, wiped each run and shut down at the end; it never
# touches any other emulator. Exit 0: passed; 1: failed; 2: couldn't run the test (emulator, network).
set -uo pipefail
APK="${1:?the smoke or debug APK to test}"
LOGDIR="${2:-$(mktemp -d)}"; mkdir -p "$LOGDIR"
SDK="${ANDROID_HOME:-$HOME/Android/Sdk}"
export JAVA_HOME="${JAVA_HOME:-${JAVA_HOME_ANDROID:-$HOME/Android/jdk-21}}"
PORT="${SMOKE_PORT:-5600}"; SERIAL="emulator-$PORT"
AVD=allowlist-engine-check
IMAGE="system-images;android-37.0;google_apis;x86_64"
PKG=io.github.god_is_my_judge.allowlist
ALLOWED=https://read.csbible.com/
OFFLIST=https://example.com/
adb() { "$SDK/platform-tools/adb" -s "$SERIAL" "$@"; }
say() { echo "$*"; echo "$*" >> "$LOGDIR/smoke.txt"; }
fail() { say "FAILED: $*"; adb logcat -d > "$LOGDIR/logcat.txt" 2>/dev/null; exit 1; }
cantrun() { say "COULDN'T RUN: $*"; exit 2; }
: > "$LOGDIR/smoke.txt"

[ -f "$APK" ] || cantrun "no APK at $APK"
if ! "$SDK/emulator/emulator" -list-avds 2>/dev/null | grep -qx "$AVD"; then
  echo no | "$SDK/cmdline-tools/latest/bin/avdmanager" create avd -n "$AVD" -k "$IMAGE" -d pixel_8 > /dev/null 2>&1 ||
    cantrun "couldn't create the emulator $AVD (is $IMAGE installed?)"
fi
if "$SDK/platform-tools/adb" devices | grep -q "^$SERIAL"; then cantrun "$SERIAL is already running"; fi

"$SDK/emulator/emulator" -avd "$AVD" -port "$PORT" -no-window -no-audio -no-boot-anim -no-snapshot \
  -wipe-data -gpu swiftshader_indirect > "$LOGDIR/emulator.txt" 2>&1 &
trap 'adb emu kill > /dev/null 2>&1' EXIT
booted=
for _ in $(seq 1 150); do
  [ "$(adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = 1 ] && { booted=1; break; }
  sleep 2
done
[ -n "$booted" ] || cantrun "the emulator didn't start within 5 minutes (see $LOGDIR/emulator.txt)"
adb install -r "$APK" > "$LOGDIR/install.txt" 2>&1 || fail "the APK didn't install (see $LOGDIR/install.txt)"
adb logcat -c

open() { adb shell am start -a android.intent.action.VIEW -d "$1" -p "$PKG" > /dev/null; }
screen() { adb exec-out uiautomator dump /dev/tty 2>/dev/null; }
app_pid() { adb shell pidof -s "$PKG" 2>/dev/null | tr -d '\r'; }
# Read the browser control, ignoring text and fields supplied by the website.
expect_tabs() {
  local count
  count=$(screen | python3 -c '
import sys, xml.etree.ElementTree as ET
tree = ET.fromstring(sys.stdin.read().split("</hierarchy>")[0] + "</hierarchy>")
print(next((e.get("text") for e in tree.iter("node") if e.get("package") == sys.argv[1]
            and e.get("content-desc") == "Tabs" and e.get("class") == "android.widget.Button"), "missing"))' "$PKG")
  [ "$count" = "$1" ] || fail "expected $1 tabs, saw $count ($2)"
}
# Taps an "OK" button if the screen shows one (the opening pages on a fresh install).
tap_ok() {
  local xy
  xy=$(screen | python3 -c '
import re, sys
for n in re.findall(r"<node [^>]*>", sys.stdin.read()):
    if re.search(r"text=\"OK\"", n) and "clickable=\"true\"" in n:
        b = list(map(int, re.findall(r"\d+", re.search(r"bounds=\"([^\"]+)\"", n).group(1))))
        print((b[0] + b[2]) // 2, (b[1] + b[3]) // 2); break')
  [ -n "$xy" ] && adb shell input tap $xy && sleep 2
  [ -n "$xy" ]
}

# 1 and 2: the allowed page loads, and the filter refuses something off-list on it.
open "$ALLOWED"
for _ in $(seq 1 30); do first_pid=$(app_pid); [ -n "$first_pid" ] && break; sleep 1; done
[ -n "$first_pid" ] || fail "the app didn't start"
loaded=
for _ in $(seq 1 45); do
  adb logcat -d | grep -F "page stop: success=true $ALLOWED" >/dev/null && { loaded=1; break; }
  [ "$(app_pid)" = "$first_pid" ] || break
  sleep 2
done
[ "$(app_pid)" = "$first_pid" ] || fail "the app closed or restarted while loading $ALLOWED"
if [ -z "$loaded" ]; then
  adb shell ping -c 1 -W 5 8.8.8.8 > /dev/null 2>&1 || cantrun "the emulator has no internet"
  fail "$ALLOWED didn't finish loading within 90 seconds"
fi
say "ok: allowed page loaded ($ALLOWED)"
sleep 3
if adb logcat -d | grep 'AllowlistBrowser: refused: .*"top":"https:\\/\\/read.csbible.com' >/dev/null; then
  say "ok: the filter refused an off-list part of that page"
else
  fail "the filter didn't refuse anything on $ALLOWED (it always loads off-list fonts); is it running?"
fi

# 3: the off-list site is stopped.
for _ in 1 2 3 4 5; do tap_ok || break; done
expect_tabs 1 "cold launch for a link"
open "$OFFLIST"
blocked=
for _ in $(seq 1 15); do
  screen | grep -F 'Not on the list' >/dev/null && { blocked=1; break; }
  tap_ok || sleep 2
done
adb logcat -d | grep -F "page stop: success=true $OFFLIST" >/dev/null && fail "$OFFLIST loaded; it should have been stopped"
[ -n "$blocked" ] || fail "$OFFLIST didn't show \"Not on the list\""
say "ok: off-list site stopped ($OFFLIST shows \"Not on the list\")"

# 4: the first page stays open. Back from the refusal leaves a reusable start page.
expect_tabs 2 "link over a loaded page"
adb shell input keyevent BACK
screen | grep -F 'Website address' >/dev/null || fail "Back from a refusal did not show New tab"
open "$ALLOWED"
expect_tabs 2 "incoming link after dismissing a refusal"
say "ok: no extra blank tabs on launch or after Back"

# 5: no crash, and the filter started.
adb logcat -d > "$LOGDIR/logcat.txt"
grep -q "guard not running" "$LOGDIR/logcat.txt" && fail "the filter reported it couldn't start"
# Gecko can report a native fatal signal as "AndroidUI". Android's crash buffer names the
# package in the tombstone, including a :suffix for a renderer that the browser replaced.
adb logcat -b crash -d > "$LOGDIR/crash.txt" || cantrun "couldn't read the crash buffer"
grep -Fq -e "Process: $PKG," -e "Process: $PKG:" -e ">>> $PKG <<<" -e ">>> $PKG:" \
    -e "pid $first_pid (" "$LOGDIR/crash.txt" && fail "the browser or its engine crashed (see $LOGDIR/crash.txt)"
[ "$(app_pid)" = "$first_pid" ] || fail "the app closed or restarted during the test"
say "ok: no crash; the filter started"
say "PASSED"

#!/usr/bin/env bash
# Everyday commands for the Allowlist Browser. Sets up the tool paths itself, so it
# works from any terminal (including VS Code's) without editing ~/.bashrc.
#
#   ./dev.sh test        run the unit tests (host matching)
#   ./dev.sh build       build the debug APK (for the emulator)
#   ./dev.sh release     build the phone APK (not debuggable) into the release folder:
#                        $ALLOWLIST_RELEASE_DIR, else the path in .release-dir, else build/phone-release
#                        (the personal edition: your phone's app ID and key; the public
#                        edition is assemblePublicRelease, signed by tools/make-release-key.sh's key)
#   ./dev.sh emulator    start the test phone emulator (creates it the first time)
#   ./dev.sh run         build, install on the emulator/phone, and open the app
#   ./dev.sh log         show the app's log (Ctrl+C to stop)
#   ./dev.sh shot [FILE] save a screenshot of the emulator/phone
#   ./dev.sh devices     list connected emulators/phones
#   ./dev.sh env         print the export lines, e.g.  eval "$(./dev.sh env)"
set -euo pipefail
cd "$(dirname "$0")"

export JAVA_HOME="${JAVA_HOME_ANDROID:-$HOME/Android/jdk-21}"
export ANDROID_HOME="${ANDROID_HOME:-$HOME/Android/Sdk}"
export PATH="$JAVA_HOME/bin:$ANDROID_HOME/platform-tools:$ANDROID_HOME/emulator:$ANDROID_HOME/cmdline-tools/latest/bin:$PATH"

APP_ID=com.example.allowlistbrowser
AVD=allowlist-test
IMAGE="system-images;android-37.0;google_apis;x86_64"

case "${1:-help}" in
  test)     shift; ./gradlew test "$@" ;;
  build)    ./gradlew assemblePersonalDebug && ls -1sh app/build/outputs/apk/personal/debug/*.apk ;;
  release)
    ./gradlew test assemblePersonalRelease
    # The first build resolves a newly selected engine; refresh its exact notices
    # and then repackage. With unchanged notices this second build is up to date.
    python3 tools/refresh-engine-notices.py
    ./gradlew assemblePersonalRelease
    v=$(sed -n 's/.*versionName = "\(.*\)".*/\1/p' app/build.gradle.kts)
    out="${ALLOWLIST_RELEASE_DIR:-$(cat .release-dir 2>/dev/null || echo build/phone-release)}"
    mkdir -p "$out"
    cp app/build/outputs/apk/personal/release/app-personal-arm64-v8a-release.apk "$out/allowlist-browser-$v.apk"
    ls -1sh "$out"/*.apk ;;
  emulator)
    if ! emulator -list-avds | grep -qx "$AVD"; then
      echo no | avdmanager create avd -n "$AVD" -k "$IMAGE" -d pixel_8
    fi
    shift; emulator -avd "$AVD" -no-boot-anim "$@" > /dev/null 2>&1 &
    echo "Starting emulator '$AVD' (takes ~30 s the first time)…"
    adb wait-for-device
    until [ "$(adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = 1 ]; do sleep 2; done
    echo "Emulator ready." ;;
  run)      ./gradlew installPersonalDebug && adb shell am start -n "$APP_ID/.MainActivity" ;;
  log)      adb logcat --pid="$(adb shell pidof -s $APP_ID | tr -d '\r')" ;;
  shot)     f="${2:-screenshot-$(date +%H%M%S).png}"; adb exec-out screencap -p > "$f"; echo "saved $f" ;;
  devices)  adb devices -l ;;
  env)      printf 'export JAVA_HOME=%q ANDROID_HOME=%q\nexport PATH=%q\n' "$JAVA_HOME" "$ANDROID_HOME" "$PATH" ;;
  *)        sed -n '2,13p' "$0" | sed 's/^# \{0,1\}//' ;;
esac

#!/usr/bin/env bash
# CI-only. No real TV, Android account, provider, or release signing material.
set -euo pipefail
[[ ${GITHUB_ACTIONS:-} == true && ${RUNNER_ENVIRONMENT:-} == github-hosted ]]
export PATH="$ANDROID_HOME/cmdline-tools/latest/bin:$ANDROID_HOME/emulator:$ANDROID_HOME/platform-tools:$PATH"
export ANDROID_SERIAL=emulator-5554
export ANDROID_USER_HOME="$RUNNER_TEMP/player-android"
export ANDROID_EMULATOR_HOME="$ANDROID_USER_HOME"
export ANDROID_AVD_HOME="$ANDROID_USER_HOME/avd"
mkdir -p "$ANDROID_AVD_HOME"
test -c /dev/kvm
sudo apt-get update -qq
sudo apt-get install -y -qq ffmpeg acl
sudo setfacl -m "u:$(id -un):rw" /dev/kvm
image='system-images;android-34;default;x86_64'
sdkmanager emulator "$image" >/dev/null
emulator -accel-check
adb start-server
avdmanager create avd -n playerTest -k "$image" -p "$ANDROID_AVD_HOME/playerTest.avd" <<<no
test -s "$ANDROID_AVD_HOME/playerTest.ini"
emulator -list-avds | grep -Fx playerTest
sh tools/pattern.sh "$RUNNER_TEMP/pattern.ts"
python3 tools/playback_lab.py "$RUNNER_TEMP/pattern.ts" &
fixture=$!
emulator -avd playerTest -port 5554 -no-window -no-audio -no-boot-anim -no-snapshot -gpu swiftshader -cores 2 -memory 2048 >"$RUNNER_TEMP/emulator.log" 2>&1 &
vm=$!
trap 'kill "$vm" "$fixture" 2>/dev/null || true' EXIT
for i in {1..90}; do
  if ! kill -0 "$vm" 2>/dev/null; then
    grep -Ei 'ERROR|FATAL|PANIC|not found|unsupported|failed' "$RUNNER_TEMP/emulator.log" | tail -12
    exit 1
  fi
  if [[ $(adb get-state 2>/dev/null || true) == device ]]; then break; fi
  sleep 2
done
adb get-state
for i in {1..120}; do
  if [[ $(adb shell getprop sys.boot_completed | tr -d '\r') == 1 ]]; then break; fi
  kill -0 "$vm" "$fixture"
  sleep 2
done
test "$(adb shell getprop sys.boot_completed | tr -d '\r')" = 1
test "$(adb shell getprop ro.kernel.qemu | tr -d '\r')" = 1
LAB_EXPECTED_SERIAL=$(adb shell getprop ro.serialno | tr -d '\r')
export LAB_EXPECTED_SERIAL
test -n "$LAB_EXPECTED_SERIAL"
adb shell input keyevent KEYCODE_WAKEUP
adb shell wm dismiss-keyguard
adb shell wm size 720x1280
adb shell wm density 240
package=tv.vanilla.live.lab
if [[ ${1:-} == published ]]; then
  package=tv.vanilla.live
  (cd signed && sha256sum -c ../tools/published.sha256)
  signer=$(find "$ANDROID_HOME/build-tools" -name apksigner | sort -V | tail -1)
  test -x "$signer" || { echo 'Missing Android signature verifier'; exit 1; }
  installed=$(adb shell pm list packages | tr -d '\r')
  if grep -Fxq "package:$package" <<<"$installed"; then
    echo 'Published package already exists on the disposable emulator'
    exit 1
  fi
  case "${2:-via-rc6}" in
    direct) releases=(5 7) ;;
    via-rc6) releases=(5 6 7) ;;
    *) echo 'Invalid upgrade route'; exit 1 ;;
  esac
  export LAB_PUBLISHED_EMULATOR=1
  for n in "${releases[@]}"; do
    apk="signed/TumbleTV-v0.2.4-rc.$n.apk"
    echo "RC$n: checking application ID and signer"
    test "$(apkanalyzer manifest application-id "$apk")" = "$package" || { echo 'Unexpected application ID'; exit 1; }
    certs=$("$signer" verify --print-certs "$apk")
    digest=$(awk '/certificate SHA-256 digest:/ {print $NF}' <<<"$certs")
    test "$digest" = b6a3ec826bbcd24aca014a4ddbe3bb700ed4a88a8ebcda0f77070121e0b4d8cf || { echo 'Unexpected signing identity'; exit 1; }
    test "$(adb shell getprop ro.serialno | tr -d '\r')" = "$LAB_EXPECTED_SERIAL" || { echo 'Emulator changed'; exit 1; }
    echo "RC$n: installing and checking version and UID"
    adb install -r "$apk"
    version=$(apkanalyzer manifest version-code "$apk")
    adb shell dumpsys package "$package" | grep -F "versionCode=$version "
    current=$(adb shell pm list packages -U "$package" | tr -d '\r' | grep -E '^package:tv\.vanilla\.live uid:[0-9]+$')
    if [[ $n == 5 ]]; then
      identity=$current
      echo 'Seed RC5 with a disposable playlist and verify motion before upgrade'
      python3 tools/check_playback.py Clean
    else
      test "$current" = "$identity"
    fi
  done
  export LAB_REUSE_PLAYLIST=1
else
  apks=(lab/*.apk)
  test "${#apks[@]}" = 1
  test "$(apkanalyzer manifest application-id "${apks[0]}")" = "$package"
  adb install "${apks[0]}"
fi
adb shell am broadcast --include-stopped-packages -a tv.vanilla.live.HOME_STYLE -n "$package/tv.vanilla.live.HomeStyleReceiver" --es palette slate --es rgb F1F2F4 --es sceneStyle ridge:dark:circle:s:left | grep -F GANDER_SCENE_OK
python3 tools/check_playback.py

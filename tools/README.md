# TumbleTV playback lab

Android checks also use an ephemeral GitHub-hosted Android 34 emulator. The workflow verifies the separate lab application ID and a Ridge dark scene acknowledgement, then runs all four interruption cases against loopback. This is a device-independent regression check, not evidence of a physical TV, VPN or provider working. The CI helper requires a disposable hosted runner and does not target a household TV.

Run the production player logic against a generated moving test pattern, without changing a saved playlist or touching an IPTV provider. This is a **separate application**, not a test of the installed release signature, a real provider, VPN routing or audible sound. The clip contains a silent audio track.

## Prepare

The separate Published player rehearsal workflow runs two disposable GitHub-hosted emulators. Each verifies the pinned APK hashes and signer, installs RC5 and plays a generated control channel. One upgrades directly to RC7; the other goes through RC6. Both retain the Android package UID and test the scene receiver and four generated-stream cases on RC7 without passing the playlist configuration again. This checks reuse of a synthetic lineup, not every preference, physical TV hardware or real channels. Keep the public APK pins in published.sha256 synchronized with the version sequence. No signing key is needed. The local procedure below remains lab-only.

1. Use a test TV with authorized Android debugging, a development machine with Android SDK, Java 17, Python 3, ADB and FFmpeg with libx264. Keep both devices on a trusted network. Never give the lab real credentials.
2. From the repository root build the isolated APK. The lab uses a local debug key, a distinct application ID and its own Glance provider. The normal release package is not a substitute. CI also retains the lab APK for one day on pull request checks.

```bash
./gradlew :livetv:assembleRelease -PplaybackLab=true
sh tools/pattern.sh /tmp/tumble-lab.ts
python3 tools/playback_lab.py /tmp/tumble-lab.ts
```

3. Leave the fixture running in that terminal. It listens only on loopback port 48631. Run ADB's server in the same network namespace as the fixture. No open LAN video port is required.
4. In another terminal choose exactly one authorized target. Set the expected hardware serial from the trusted device inventory, not by trusting whatever answered at an address. Verify the APK application ID before installation. Do not replace a pre-existing lab installation.

```bash
read -rp 'Authorized ADB target: ' ANDROID_SERIAL
read -rp 'Expected hardware serial: ' LAB_EXPECTED_SERIAL
export ANDROID_SERIAL LAB_EXPECTED_SERIAL
(
  set -eu
  test -n "$ANDROID_SERIAL" && test -n "$LAB_EXPECTED_SERIAL" || exit 1
  test "$(adb -s "$ANDROID_SERIAL" shell getprop ro.serialno | tr -d '\r')" = "$LAB_EXPECTED_SERIAL"
  apk=livetv/build/outputs/apk/release/livetv-release.apk
  test "$(apkanalyzer manifest application-id "$apk")" = tv.vanilla.live.lab
  test -z "$(adb -s "$ANDROID_SERIAL" shell pm path tv.vanilla.live.lab)"
  adb -s "$ANDROID_SERIAL" install "$apk"
  python3 tools/check_playback.py
)
```

## Interpret the result

The runner installs a temporary ADB reverse route, launches the lab with a loopback-only playlist and no sports leagues, and prints observations without raw logs. It force-stops only the lab and removes its route at exit. A custom ADB executable and port can be supplied with `LAB_ADB` and `LAB_ADB_PORT`.

| Case | What the server does | Expected observation |
|---|---|---|
| Short | Pauses for three seconds | Moving frames before and after, one request, no player reconnect. |
| Freeze | Withholds data for 22 seconds on the first request | One reconnect, then ready and advancing frames on the replacement request. |
| Ended | Ends every response after seven seconds | One initial request, three retries, then a limit event. |
| Leave | Interrupts delivery, then the runner presses Home | No new request after leaving the app. |
| Clean | Optional uninterrupted control | Advancing video and one request. |

Run individual cases with `python3 tools/check_playback.py Freeze`. Restart the fixture to reset request counters before repeating a case. Missing SurfaceFlinger data is inconclusive, not proof that a release is safe. Check Android permissions, decoder startup time and network namespace before diagnosing the player. Never disable device protections to make a check pass.

## Clean up

Stop the fixture with Ctrl+C. Recheck the serial, and remove only the disposable package you installed:

```bash
test -n "$LAB_EXPECTED_SERIAL" &&
  test "$(adb -s "$ANDROID_SERIAL" shell getprop ro.serialno | tr -d '\r')" = "$LAB_EXPECTED_SERIAL" &&
  adb -s "$ANDROID_SERIAL" uninstall tv.vanilla.live.lab
```

Delete the generated clip when finished. The normal player is `tv.vanilla.live`; never uninstall it as part of this exercise.

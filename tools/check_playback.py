"""Exercise the separately installed lab on one identity-checked Android TV."""
import base64
import json
import os
import subprocess
import sys
import time
from urllib.request import urlopen

from playback_lab import BASE, CASES, PORT

PACKAGE = "tv.vanilla.live.lab"
TARGET = os.environ["ANDROID_SERIAL"]
EXPECTED = os.environ["LAB_EXPECTED_SERIAL"]
ADB = [os.getenv("LAB_ADB", "adb"), "-P", os.getenv("LAB_ADB_PORT", "5037"), "-s", TARGET]


def adb(*args):
    result = subprocess.run(ADB + list(args), stdout=subprocess.PIPE, stderr=subprocess.DEVNULL,
                            timeout=15, text=True)
    if result.returncode:
        raise RuntimeError("ADB command failed: " + args[0])
    return result.stdout.strip()


def verify():
    if not TARGET or EXPECTED in ("", "null", "unknown") or adb("shell", "getprop", "ro.serialno") != EXPECTED:
        raise RuntimeError("TV identity mismatch")
    if not adb("shell", "pm", "path", PACKAGE).startswith("package:"):
        raise RuntimeError("Install the lab APK first")


def count(case):
    with urlopen(BASE + "/counts", timeout=2) as response:
        return json.load(response)[case]


def frame():
    # Only return presentation timestamps, never screenshots or layer names.
    script = """dumpsys SurfaceFlinger --list | grep -F SurfaceView | grep -F PACKAGE_NAME |
    while IFS= read -r layer; do
        dumpsys SurfaceFlinger --latency "$layer" | awk 'NF==3 && $2>0 && $2<9e18 {print $2}'
    done""".replace("PACKAGE_NAME", PACKAGE)
    return max((int(v) for v in adb("shell", script).split() if v.isdigit()), default=0)


def trial(case):
    verify()
    if count(case):
        raise RuntimeError("Restart the fixture before repeating a case")
    adb("shell", "am", "force-stop", PACKAGE)
    extras = []
    if PACKAGE == "tv.vanilla.live" and os.getenv("LAB_REUSE_PLAYLIST") == "1":
        print("Using saved emulator lineup without source extras", flush=True)
    else:
        config = {"livetv": {"m3u_url": BASE + "/lab.m3u", "leagues": []}}
        payload = base64.b64encode(json.dumps(config).encode()).decode()
        extras = ["--es", "config_b64", payload]
    out = adb("shell", "am", "start", "-W", "-n", PACKAGE + "/tv.vanilla.live.MainActivity",
              *extras, "--es", "tune", case)
    if "Status: ok" not in out:
        raise RuntimeError("Lab launch failed")
    deadline = time.monotonic() + 25
    while not count(case):
        if time.monotonic() >= deadline:
            raise RuntimeError("Lab did not request the test pattern")
        time.sleep(.25)
    start = time.monotonic()
    pid = adb("shell", "pidof", PACKAGE)
    if not pid.isdigit():
        raise RuntimeError("Lab process unavailable")
    def until(seconds):
        time.sleep(max(0, start + seconds - time.monotonic()))
    def read_events():
        log = adb("shell", "logcat", "-d", "--pid=" + pid, "-v", "raw", "TumbleHealth:I", "'*:S'")
        return [line.strip() for line in log.splitlines() if line.strip() in
                ("retry_started", "retry_ready", "retry_avoided", "retry_limit")]
    def moving(seconds):
        until(seconds)
        first = frame()
        until(seconds + 1.5)
        second = frame()
        return 0 < first < second
    before = moving(12) if case != "Ended" else None
    if case == "Leave":
        until(19)
        verify()
        adb("shell", "input", "keyevent", "KEYCODE_HOME")
        until(34)
        after = None
    elif case == "Ended":
        # Startup buffering is not part of the clip's nominal duration.
        # Observe the actual limit and allow another full backoff interval.
        until(35)
        while time.monotonic() < start + 85 and count(case) <= 4:
            if "retry_limit" in read_events():
                time.sleep(9)
                break
            time.sleep(2)
        after = None
    else:
        after = moving(42 if case == "Freeze" else 23)
    events = read_events()
    requests = count(case)
    starts = events.count("retry_started")
    passed = before is not False and after is not False
    if case == "Freeze":
        passed &= requests == 2 and starts == 1 and events.count("retry_ready") == 1
    elif case == "Ended":
        passed &= requests == 4 and starts == 3 and events.count("retry_limit") == 1
    else:
        passed &= requests == 1 and starts == 0
    print(json.dumps(dict(case=case, moving_before=before, moving_after=after,
                          requests=requests, events=events, passed=passed)), flush=True)
    return passed


if __name__ == "__main__":
    if os.getenv("LAB_PUBLISHED_EMULATOR") == "1":
        if (os.getenv("GITHUB_ACTIONS") != "true" or os.getenv("RUNNER_ENVIRONMENT") != "github-hosted"
                or TARGET != "emulator-5554" or adb("shell", "getprop", "ro.kernel.qemu") != "1"):
            sys.exit("Published player checks require the disposable hosted emulator")
        PACKAGE = "tv.vanilla.live"
    cases = sys.argv[1:] or ["Short", "Freeze", "Ended", "Leave"]
    if not all(case in CASES for case in cases):
        sys.exit("Unknown case")
    verify()
    endpoint = "tcp:" + str(PORT)
    adb("reverse", "--no-rebind", endpoint, endpoint)
    try:
        passed = [trial(case) for case in cases]
    finally:
        verify()
        adb("shell", "am", "force-stop", PACKAGE)
        adb("reverse", "--remove", endpoint)
    sys.exit(0 if all(passed) else 1)

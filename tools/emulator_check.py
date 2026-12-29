"""Reproducible Android checks. Operates only on a disposable, named SDK emulator."""
import argparse
from hashlib import sha256
import json
import os
from pathlib import Path
import re
import socket
import subprocess
import sys
import tempfile
import time
import zipfile
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[1]
PACKAGES = {"domestic": "com.flowbreak.app.cn", "play": "com.flowbreak.app"}
HIDDEN = getattr(subprocess, "CREATE_NO_WINDOW", 0)


def run(*args, timeout=60, stdin=None, env=None):
    result = subprocess.run(args, input=stdin, stdout=subprocess.PIPE, stderr=subprocess.PIPE,
                            timeout=timeout, env=env, creationflags=HIDDEN)
    if result.returncode:
        raise RuntimeError(f"{Path(args[0]).name} exit {result.returncode}: "
                           + (result.stdout + result.stderr).decode(errors="replace")[-350:])
    return result.stdout


def digest(path):
    return sha256(path.read_bytes()).hexdigest()


def require(ok, message):
    if not ok:
        raise RuntimeError(message)


def check_avd_locks(directory):
    # A normally stopped SDK emulator leaves an empty multiinstance.lock on disk.
    # All other locks block removal. Test the actual file lock without deleting it.
    for path in directory.glob("*.lock"):
        require(path.name == "multiinstance.lock" and path.is_file() and not path.is_symlink()
                and path.stat().st_size == 0, "AVD still locked")
        with path.open("r+b") as stream:
            if os.name == "nt":
                import msvcrt
                msvcrt.locking(stream.fileno(), msvcrt.LK_NBLCK, 1)
            else:
                import fcntl
                fcntl.lockf(stream, fcntl.LOCK_EX | fcntl.LOCK_NB)


def usage_snapshot(raw):
    """Only retain state transitions. Never store target packages, tokens or preference dumps."""
    keys = {"blockState", "sessionMs", "leftTargetsAt", "limitMinutes", "restDuration",
            "monitoringEnabled", "serviceConfigured", "serviceHeartbeatAt", "restStartedAt",
            "restSessionId", "restStartedElapsedAt", "restStartedBootCount", "restRequiredMs",
            "completedRestSessionId", "interruptedRestSessionId", "interruptedRestAt", "graceUntil",
            "checkpointElapsedMs", "checkpointWallMs", "checkpointTargetActive",
            "checkpointInteractionAvailable", "restCheatCancellationPending", "restBeginRequestStatus",
            "strongBlockingEnabled", "migrationVersion", "graceElapsedEnd", "graceBootCount",
            "graceDurationMs", "graceRestSessionId", "emergencyUnlockWallAt",
            "emergencyUnlockMonotonicAt", "emergencyUnlockBoot", "reminderEnabled", "reminderMinutes", "nativeSetup"}
    data = {}
    for element in ET.fromstring(raw):
        key = element.get("name")
        if key in keys:
            value = element.get("value", element.text or "")
            if element.tag == "boolean":
                data[key] = value == "true"
            elif element.tag in ("int", "long"):
                data[key] = int(value)
            elif value in {"IDLE", "PERCEPTION", "COGNITION", "BLOCKED", "RESTING", "GRACE",
                           "ACCEPTED", "PENDING", "REJECTED"}:
                data[key] = value
        if key in ("targetApps", "restTargetApps", "reminderTargets") and element.tag == "set":
            data[key + "Count"] = len(element)
    return data


def network_snapshot(raw, uids):
    """Count tagged rows separately (often a subset). Missing evidence fails closed."""
    require(set(uids.values()) == set(PACKAGES) and len(uids) == 2, "Expected two isolated app UIDs")
    counters = {name: [0, 0, 0, 0, 0] for name in
                ("domestic", "play", "domesticTagged", "playTagged", "other")}
    group = bucket = None
    sections = set()
    for row in raw.splitlines():
        line = row.strip()
        if line in ("UID stats:", "UID tag stats:"):
            sections.add(line)
            group = "Tagged" if "tag" in line else ""
            bucket = None
            continue
        if group is None:
            continue
        if re.match(r"^(?:[A-Za-z ]+stats:|Active |UID operations|Stats |mPersist|mPoll|mUid|Pending operations|Top )", line):
            group = bucket = None
            continue
        uid = re.search(r"\buid=(-?\d+)\b", line)
        if uid:
            channel = uids.get(int(uid[1]))
            bucket = channel + group if channel else ("other" if group == "" else None)
            continue
        if bucket and re.search(r"\b(?:st|rb|tb|rp|tp|rxBytes|txBytes)=", line):
            row = re.search(r"\brb=(\d+)\s+rp=(\d+)\s+tb=(\d+)\s+tp=(\d+)(?:\s|$)", line)
            require(row, "Unknown UID row format")
            for index, count in enumerate([*row.groups(), 1]):
                counters[bucket][index] += int(count)
    require(len(sections) == 2 and counters["other"][4] > 0, "No parseable UID control data")
    return counters


def package_uid(rows, pkg):
    matches = re.findall(r"^package:" + re.escape(pkg) + r"\s+uid:(\d+)\s*$", rows, re.M)
    require(len(matches) == 1 and int(matches[0]) >= 10000, "Cannot establish unique app UID")
    uid = int(matches[0])
    require(sum(int(number) == uid for number in re.findall(r"\buid:(\d+)\s*$", rows, re.M)) == 1,
            "Shared package UID")
    return uid


def check_network(samples, *, local_entry_only=False, native_flow_only=False):
    require(len(samples) >= 2, "Need a baseline and at least one later sample")
    require(not (local_entry_only and native_flow_only), "Choose one observation scope")
    native_screens = {"MainActivity", "LocalBreakActivity", "SetupActivity", "AppPickerActivity",
                      "HistoryActivity", "RestEntryActivity", "BlockActivity"} if native_flow_only else {"MainActivity"}
    changed = False
    exercised = set()
    require(not samples[0].get("running") and not samples[0].get("foreground"),
            "Establish the baseline before starting either app")
    previous = 0
    control = [0] * 4
    # Older saved windows lack bootCount. Do not mix the two formats.
    with_boot = "bootCount" in samples[0]
    for sample in samples:
        if local_entry_only or native_flow_only:
            require(with_boot, "Local entry comparison requires a boot counter")
            if sample.get("foreground"):
                require(sample.get("activity") in native_screens,
                        "Unexpected foreground activity in local samples")
            else:
                require(sample.get("activity") is None, "Unexpected activity without foreground app")
        if with_boot or "bootCount" in sample:
            require(with_boot and type(sample.get("bootCount")) is int
                    and sample["bootCount"] >= 0 and sample["bootCount"] == samples[0]["bootCount"],
                    "Boot changed or missing; collect a fresh baseline")
        require(type(sample.get("at")) is int and sample["at"] >= previous, "Missing or unordered sample time")
        previous = sample["at"]
        require(isinstance(sample.get("source"), str) and re.fullmatch("[0-9a-f]{40}", sample["source"])
                and sample["source"] == samples[0]["source"], "Missing or changed source")
        require(type(sample.get("api")) is int and sample["api"] == samples[0]["api"]
                and 24 <= sample["api"] <= 36, "Missing or changed Android version")
        require(isinstance(sample.get("running"), list) and set(sample["running"]) <= set(PACKAGES)
                and len(sample["running"]) == len(set(sample["running"]))
                and "foreground" in sample
                and (sample["foreground"] is None or sample["foreground"] in sample["running"]),
                "Invalid process inventory")
        require(len(sample["uids"]) == 2 and set(sample["uids"].values()) == set(PACKAGES)
                and all(str(uid).isascii() and str(uid).isdigit() and int(uid) >= 10000 for uid in sample["uids"])
                and len(set(map(int, sample["uids"]))) == 2,
                "Missing or invalid UID binding")
        require(set(sample["packages"]) == set(PACKAGES) and all(sample["packages"].values()),
                "Missing version binding")
        require(set(sample["apks"]) == set(PACKAGES)
                and all(re.fullmatch("[0-9a-f]{64}", value) for value in sample["apks"].values())
                and sample["apks"] == samples[0]["apks"], "Missing or changed APK fingerprint")
        if sample["foreground"] in sample["running"]:
            exercised.add(sample["foreground"])
        for key in ("domestic", "domesticTagged", "play", "playTagged", "other"):
            row = sample["counters"].get(key)
            require(isinstance(row, list) and len(row) == 5 and all(type(n) is int and n >= 0 for n in row),
                    "Missing or invalid counter")
        require(sample["counters"]["other"][4] > 0, "No control rows")
        current_control = sample["counters"]["other"][:4]
        require(all(now >= before for now, before in zip(current_control, control)),
                "Control counters decreased; collect a fresh baseline")
        control = current_control
        for key in ("domestic", "domesticTagged", "play", "playTagged"):
            require(not any(sample["counters"][key][:4]), f"{key} traffic present; investigate attribution")
        require(sample["uids"] == samples[0]["uids"] and sample["packages"] == samples[0]["packages"],
                "UID or package changed during observation")
        if any(current > initial for current, initial in zip(
                sample["counters"]["other"][:4], samples[0]["counters"]["other"][:4])):
            changed = True
    require(exercised == set(PACKAGES), "Need a foreground sample of both apps")
    require(changed, "No positive control movement; network observation inconclusive")
    return len(samples)


def check_timeline(samples):
    thresholds = {"IDLE": 0, "PERCEPTION": 240000, "COGNITION": 300000, "BLOCKED": 360000}
    transitions = {}
    last = -1
    for state in samples:
        name = state["blockState"]
        ms = state["sessionMs"]
        require(ms >= last and state["limitMinutes"] == 5, "Usage reset or configuration changed")
        require(name == "BLOCKED" or state["checkpointInteractionAvailable"], "Device became noninteractive")
        if ms:
            require(ms <= state["elapsed"] + 4000, "Usage exceeded observed time")
        if name not in transitions:
            require(name in thresholds and thresholds[name] <= ms <= thresholds[name] + 12000,
                    "Unexpected transition or threshold")
            transitions[name] = ms
        else:
            require(name == next(reversed(transitions)), "Phase reversal")
        last = ms
    require(list(transitions) == list(thresholds), "Missing or out-of-order phases")
    return transitions


def frame_durations(raw):
    """Bounded gfxinfo frame history, independent of am start and aggregate jank totals."""
    # Realtime includes sleep, so it is an upper bound on *duration* even
    # when the guest's graphics timestamps use a different time origin.
    uptime = re.search(r"(?m)^\s*Uptime:\s*\d+\s+Realtime:\s*(\d+)\b", raw)
    boot_ns = (int(uptime[1]) + 1) * 1_000_000 if uptime else None
    impossible = 0
    count = 0
    max_frame = max_draw = None
    columns = []
    for line in raw.splitlines():
        parts = line.strip().split(",")
        if "IntendedVsync" in parts and "FrameCompleted" in parts:
            columns = parts
            continue
        if not columns or len(parts) != len(columns) or not parts[0].isdigit():
            continue
        fields = dict(zip(columns, parts))
        try:
            start = int(fields["IntendedVsync"])
            end = int(fields["FrameCompleted"])
        except ValueError:
            continue
        if not 0 < start < end < 2**63 - 1:
            continue
        if boot_ns is not None and end - start > boot_ns:
            impossible += 1
            continue
        count += 1
        max_frame = max(max_frame or 0, end - start)
        try:
            draw = int(fields["IssueDrawCommandsStart"])
            swap = int(fields["SwapBuffers"])
        except (KeyError, ValueError):
            continue
        if start <= draw < swap <= end:
            max_draw = max(max_draw or 0, swap - draw)
    return {**({"impossibleFrames": impossible} if impossible else {}),
            "sampledFrames": count,
            "maxFrameMs": round(max_frame / 1e6, 1) if max_frame else None,
            "maxDrawToSwapMs": round(max_draw / 1e6, 1) if max_draw else None}


def live_windows(shell):
    # A full window dump can start with a stale LAST ANR snapshot, including
    # its old mCurrentFocus. Only query live sections, including on older APIs.
    windows = shell("dumpsys", "window", "displays")
    if "mCurrentFocus=" not in windows:
        windows = shell("dumpsys", "window", "windows")
    return windows


def current_focus(windows):
    rows = [row for row in windows.splitlines() if "mCurrentFocus=" in row]
    return rows[0] if len(rows) == 1 else ""


def focused(windows, pkg):
    focus = current_focus(windows)
    # System alert windows use just the owning package (no activity suffix).
    return bool(re.search(r"\bu\d+\s+" + re.escape(pkg) + r"(?=[/}\s])", focus))


def focused_screen(windows, pkg):
    """Only report known FlowBreak activities. Never record unrelated window titles."""
    focus = current_focus(windows)
    match = re.search(r"\bu\d+\s+" + re.escape(pkg)
                      + r"/(?:com\.flowbreak\.app)?\.(Main|LocalBreak|Flow|Block|AppPicker|Setup|History|RestEntry)Activity(?=[}\s])", focus)
    return match[1] + "Activity" if match else None


def controls(raw):
    """Only visible bounds, never tap on hidden WebView nodes at (0, 0)."""
    rows = []
    for element in ET.fromstring(raw).iter("node"):
        label = element.get("text") or element.get("content-desc")
        if not label or element.get("enabled") != "true":
            continue
        bounds = re.fullmatch(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]", element.get("bounds", ""))
        if bounds:
            left, top, right, bottom = map(int, bounds.groups())
            if right <= left or bottom <= top:
                continue
            # A WebView may expose a ToggleButton and a TextView child with
            # the same label. Only collapse a wholly enclosed, passive copy.
            if element.get("clickable") != "true" and any(
                text == label and x <= left and y <= top and x2 >= right and y2 >= bottom
                for text, x, y, x2, y2 in rows
            ):
                continue
            rows.append((label, left, top, right, bottom))
    return rows


class Lab:
    def __init__(self, api, port, tag):
        sdk = os.environ.get("ANDROID_HOME") or os.environ.get("ANDROID_SDK_ROOT")
        require(sdk and Path(sdk).is_dir(), "Set ANDROID_HOME to an Android SDK")
        require(5554 <= port <= 5682 and port % 2 == 0, "Invalid emulator console port")
        self.sdk = Path(sdk).resolve()
        self.api = api
        self.port = port
        self.serial = f"emulator-{port}"
        self.name = f"FlowBreakLab_{api}_{port}"
        self.home = ROOT / ".tmp" / "android-lab" / self.name
        self.home.mkdir(exist_ok=True, parents=True)
        require(self.home.resolve() == self.home, "Unexpected link to a different workspace")
        self.avd = self.home / (self.name + ".avd")
        self.ini = self.home / (self.name + ".ini")
        self.env = dict(os.environ, ANDROID_AVD_HOME=str(self.home), ANDROID_HOME=str(self.sdk))
        self.tag = tag or ("google_apis_playstore" if api == 36 else "default")
        self.image = f"system-images;android-{api};{self.tag};x86_64"
        self.receipts = self.home / "receipts"
        self.receipts.mkdir(exist_ok=True)
        require(self.receipts.resolve() == self.receipts, "Invalid receipts directory")
        ext = ".exe" if os.name == "nt" else ""
        self.bridge = self.sdk / "platform-tools" / ("adb" + ext)
        self.emulator = self.sdk / "emulator" / ("emulator" + ext)
        self.manager = self.sdk / "cmdline-tools/latest/bin" / (
            "avdmanager.bat" if os.name == "nt" else "avdmanager")

    def adb(self, *args, timeout=35):
        return run(self.bridge, "-s", self.serial, *map(str, args), timeout=timeout).decode(errors="replace").strip()

    def shell(self, *args, **kwargs):
        return self.adb("shell", *args, **kwargs)

    def assert_local(self):
        require(self.avd.resolve() == self.avd and self.ini.resolve() == self.ini, "Linked AVD")
        require(self.avd.is_dir() and self.ini.is_file(), "Create the isolated AVD with start first")
        lines = self.ini.read_text(encoding="utf-8-sig").splitlines()
        require([s for s in lines if s.startswith("path=")] == [f"path={self.avd}"],
                "Unexpected AVD directory")

    def identity(self):
        self.assert_local()
        name = self.adb("emu", "avd", "name", timeout=9).splitlines()
        require(name and name[0] == self.name, "Wrong emulator name")
        require(self.shell("getprop", "ro.kernel.qemu") == "1", "Unexpected device")
        require(self.shell("getprop", "ro.build.version.sdk") == str(self.api), "Wrong API")

    def ports_free(self):
        for port in [self.port, self.port + 1]:
            with socket.socket() as check:
                try:
                    check.bind(("127.0.0.1", port))
                except OSError:
                    return False
        return True

    def create(self):
        if self.ini.exists() or self.avd.exists():
            self.assert_local()
            return
        require((self.sdk / Path(*self.image.split(";")) / "system.img").is_file(),
                f"Missing SDK package {self.image}")
        run(self.manager, "create", "avd", "-k", self.image, "-n", self.name, "-p", self.avd,
            "--device", "pixel_2", stdin=b"no\n", env=self.env, timeout=100)
        self.assert_local()
        cfg = self.avd / "config.ini"
        # The SDK defaults to 10 GiB even for the stripped-down lab. Only
        # shrink NEW disposable data images, never resize an existing AVD.
        values = {"disk.dataPartition.size": "4G", "hw.lcd.width": 720, "hw.lcd.height": 1520, "hw.lcd.density": 293,
                  "showDeviceFrame": "no", "hw.keyboard": "yes", "hw.camera.back": "none",
                  "hw.camera.front": "none", "hw.audioInput": "no"}
        lines = [s for s in cfg.read_text().splitlines() if s.partition("=")[0].strip() not in values]
        cfg.write_text("\n".join(lines + [f"{k}={v}" for k, v in values.items()]) + "\n")

    def start(self, ram, cores):
        require(self.ports_free(), "Console/ADB port occupied, select a different even --port")
        self.create()
        log = self.home / "emulator.log"
        with log.open("ab") as stream:
            launch = subprocess.Popen([self.emulator, "-avd", self.name, "-port", str(self.port),
                                       "-no-snapshot", "-no-audio", "-no-boot-anim", "-no-window",
                                       "-gpu", "swiftshader_indirect", "-cores", str(cores),
                                       "-memory", str(ram)], env=self.env, creationflags=HIDDEN,
                                      stdin=subprocess.DEVNULL, stdout=stream, stderr=stream)
        print(f"Started {self.name} pid={launch.pid} port={self.port}", flush=True)
        self.boot()

    def boot(self):
        end = time.monotonic() + 520
        while time.monotonic() < end:
            try:
                if self.shell("getprop", "sys.boot_completed", timeout=7) == "1":
                    self.identity()
                    if "package:" in self.shell("pm", "path", "android"):
                        break
            except (RuntimeError, subprocess.TimeoutExpired):
                pass
            time.sleep(3)
        else:
            raise TimeoutError(f"{self.name} did not finish boot")
        print(f"Ready {self.name} SDK={self.api}", flush=True)
        self.shell("input", "keyevent", "KEYCODE_WAKEUP")
        self.shell("wm", "dismiss-keyguard")
        print(self.webview())

    def webview(self):
        provider = self.shell("dumpsys", "webviewupdate")
        for line in provider.splitlines():
            if "Current WebView package" in line:
                return line.strip()
        for pkg in ["com.android.webview", "com.google.android.webview"]:
            for line in self.shell("dumpsys", "package", pkg).splitlines():
                if "versionName=" in line:
                    return f"{pkg} {line.strip()}"
        return "WebView version unavailable"

    def close(self):
        self.identity()
        self.adb("emu", "kill")
        for _ in range(60):
            if self.ports_free():
                print("Stopped", self.name)
                return
            time.sleep(1)
        raise TimeoutError("Emulator is still shutting down")

    def remove(self):
        self.assert_local()
        require(self.ports_free(), "Shut down only this AVD first")
        check_avd_locks(self.avd)
        require(not any(p.is_symlink() or getattr(p, "is_junction", lambda: False)()
                        for p in self.avd.rglob("*")), "Linked AVD content")
        run(self.manager, "delete", "avd", "-n", self.name, env=self.env)
        require(not self.avd.exists() and not self.ini.exists(), "AVD was not removed")
        print("Removed disposable image only", self.name)

    def install(self, channel, apk, source):
        self.identity()
        pkg = PACKAGES[channel]
        with zipfile.ZipFile(apk) as archive:
            meta = json.loads(archive.read("assets/public/build-provenance.json"))
        require(re.fullmatch("[0-9a-f]{40}", source) and meta["sourceGitSha"] == source,
                "APK not built from expected commit")
        require("Success" in self.adb("install", "--no-streaming", "-r", apk, timeout=160),
                "Install failed")
        pulled = self.receipts / f"{source[:10]}-{channel}.apk"
        require(pulled.resolve() == pulled and not pulled.is_symlink(), "Unexpected APK receipt path")
        data = self.installed_apk(pkg, apk)
        pulled.write_bytes(data)
        data = self.shell("dumpsys", "package", pkg)
        require("android.permission.INTERNET" not in data, "Unexpected network permission")
        require("versionCode=" + str(meta["versionCode"]) + " " in data, "Unexpected version")
        print("Installed", pkg, meta["versionName"], digest(apk))

    def installed_apk(self, pkg, expected):
        name = self.shell("pm", "path", pkg).removeprefix("package:")
        require(re.fullmatch("/data/app/[^\\s]+/base.apk", name), "Unexpected installed APK path")
        if self.api <= 25:
            # Android 7 may reject the sync service's stat even on a readable APK.
            data = run(self.bridge, "-s", self.serial, "exec-out", "cat", name)
        else:
            with tempfile.TemporaryDirectory(dir=self.receipts) as tmp:
                output = Path(tmp) / "base.apk"
                self.adb("pull", name, output)
                data = output.read_bytes()
        size = expected.stat().st_size
        require(len(data) == size, f"{pkg} APK readback size {len(data)} differs from expected {size}")
        require(sha256(data).hexdigest() == digest(expected), f"{pkg} APK contents differ from expected")
        return data

    def instrument(self, channel, source):
        self.identity()
        pkg = PACKAGES[channel]
        require(re.fullmatch("[0-9a-f]{40}", source), "Invalid source")
        folder = ROOT / "app/android/app/build/outputs/apk"
        test = folder / f"androidTest/{channel}/debug/app-{channel}-debug-androidTest.apk"
        expected = self.receipts / f"{source[:10]}-{channel}.apk"
        require(expected.is_file() and expected.resolve() == expected, "Install and verify the APK first")
        self.installed_apk(pkg, expected)
        with zipfile.ZipFile(expected) as archive:
            require(json.loads(archive.read("assets/public/build-provenance.json"))["sourceGitSha"]
                    == source, "Wrong APK source")
        require("Success" in self.adb("install", "--no-streaming", "-r", test, timeout=160),
                "Test APK install failed")
        runner = f"{pkg}.test/androidx.test.runner.AndroidJUnitRunner"
        result = self.shell("am", "instrument", "-w", "-e", "class",
                            "com.flowbreak.app.ApplicationIdentityInstrumentedTest", runner, timeout=160)
        match = re.search(r"OK \((\d+) tests?\)", result)
        require(match and int(match[1]) >= 8 and "FAILURES" not in result, result[-450:])
        print("IDENTITY_TESTS", pkg, match[0])
        self.append("identity", {"channel": channel, "source": source, "artifact": digest(expected),
                                 "tests": int(match[1]), "testApk": digest(test)})

    def append(self, file, data):
        path = self.receipts / (file + ".jsonl")
        require(path.resolve().parent == self.receipts and not path.is_symlink(), "Unexpected receipt")
        with path.open("a", encoding="utf-8") as stream:
            stream.write(json.dumps(dict(api=self.api, at=int(time.time()), **data)) + "\n")

    def read_state(self, pkg):
        # A reader can catch SharedPreferences between opening and finishing
        # its XML write. Never reuse a previous sample or retry adb failures.
        for attempt in range(3):
            raw = self.shell("run-as", pkg, "cat", "shared_prefs/FlowBreakPrefs.xml")
            try:
                return usage_snapshot(raw)
            except ET.ParseError as exc:
                if attempt == 2:
                    raise RuntimeError("Preferences XML incomplete after three reads") from exc
                print("Incomplete preferences XML, reading again", file=sys.stderr, flush=True)
                time.sleep(0.2)

    def sample(self, channel, label):
        self.identity()
        state = self.read_state(PACKAGES[channel])
        state.update(label=label, channel=channel, epoch=int(self.shell("date", "+%s")))
        self.append("state", state)
        print(json.dumps(state), flush=True)
        return state

    def network(self, label, source):
        self.identity()
        require(source and re.fullmatch("[0-9a-f]{40}", source), "Supply --source for installed APKs")
        uids, packages, apks = {}, {}, {}
        running = []
        windows = live_windows(self.shell)
        foreground = next((key for key, pkg in PACKAGES.items() if focused(windows, pkg)), None)
        activity = focused_screen(windows, PACKAGES[foreground]) if foreground else None
        boot = self.shell("settings", "get", "global", "boot_count")
        require(re.fullmatch("[0-9]+", boot), "No emulator boot counter")
        rows = self.shell("pm", "list", "packages", "-U")
        processes = self.shell("ps", "-A", "-o", "NAME").splitlines()
        for channel, pkg in PACKAGES.items():
            dump = self.shell("dumpsys", "package", pkg)
            uids[package_uid(rows, pkg)] = channel
            require("android.permission.INTERNET" not in dump, "Unexpected INTERNET permission")
            version = re.search(r"versionName=(\S+)", dump)
            require(version, "No installed version")
            packages[channel] = version[1]
            if pkg in (name.strip() for name in processes):
                running.append(channel)
            receipt = self.receipts / f"{source[:10]}-{channel}.apk"
            require(receipt.is_file() and receipt.resolve() == receipt, "Missing or linked install receipt")
            apks[channel] = sha256(self.installed_apk(pkg, receipt)).hexdigest()
            with zipfile.ZipFile(receipt) as archive:
                meta = json.loads(archive.read("assets/public/build-provenance.json"))
                require(meta["sourceGitSha"] == source and meta["versionName"] == version[1],
                        "Unexpected app provenance")
        output = self.shell("dumpsys", "netstats", "--poll", timeout=80)
        require(not re.search("denied|exception|not found|unknown option", output, re.I), "Poll failed")
        raw = self.shell("dumpsys", "netstats", "detail", timeout=80)
        counters = network_snapshot(raw, uids)
        require(self.shell("settings", "get", "global", "boot_count") == boot,
                "Emulator restarted during sample")
        self.append("network", dict(label=label, bootCount=int(boot), uids=uids, packages=packages,
                                    apks=apks, source=source,
                                    running=running, foreground=foreground, activity=activity, counters=counters))
        print("UID [rxBytes, rxPackets, txBytes, txPackets, rows]", label, counters, flush=True)

    def performance(self, channel, label):
        self.identity()
        pkg = PACKAGES[channel]
        self.foreground(pkg)
        info = self.shell("dumpsys", "meminfo", pkg)
        pss = re.search(r"TOTAL PSS:\s*(\d+)", info) or re.search(r"(?m)^\s*TOTAL\s+(\d+)", info)
        require(pss, "No PSS data")
        gfx = self.shell("dumpsys", "gfxinfo", pkg, "framestats")
        frames = re.search(r"Total frames rendered:\s*(\d+)", gfx)
        jank = re.search(r"Janky frames:\s*(\d+)", gfx)
        # Restrict at the device. Dumping unrelated system events can overrun a busy buffer.
        events = self.adb("logcat", "-b", "events", "-d", "-v", "epoch",
                          "am_anr:V", "am_crash:V", "*:S", timeout=45)
        failures = [row for row in events.splitlines()
                    if re.search(r"\b(?:am_anr|am_crash)\b", row) and re.search(r"(?<![\w.])" + re.escape(pkg) + r"(?![\w.])", row)]
        summary = dict(label=label, channel=channel, pssKiB=int(pss[1]),
                       frames=int(frames[1]) if frames else None, jank=int(jank[1]) if jank else None,
                       anrCrashEvents=len(failures), **frame_durations(gfx))
        self.append("perf", summary)
        print(summary)
        require(not failures, "FlowBreak ANR/crash event found in emulator buffer")

    def controls(self, pkg):
        # A busy WebView can kill uiautomator (137) or leave no XML even when
        # the command exits successfully. Only retry reads, never the input.
        for attempt in range(3):
            self.foreground(pkg)
            path = f"/sdcard/FlowBreakLab-{os.getpid()}-{time.monotonic_ns()}.xml"
            try:
                self.shell("uiautomator", "dump", path, timeout=25)
                if self.api <= 25:
                    # On Android 7, shell cat can terminate mid-XML with exit 255.
                    with tempfile.TemporaryDirectory(dir=self.receipts) as tmp:
                        output = Path(tmp) / "controls.xml"
                        self.adb("pull", path, output)
                        return controls(output.read_text(encoding="utf-8-sig"))
                return controls(self.shell("cat", path))
            except RuntimeError as error:
                if attempt == 2 or not re.search(r"exit 137:|No such file or directory", str(error)):
                    raise
            finally:
                self.shell("rm", "-f", path)
            time.sleep(1)

    def tap(self, pkg, label, scroll=False, hold=0):
        for attempt in range(5):
            nodes = self.controls(pkg)
            targets = [n for n in nodes if n[0] == label] or [
                n for n in nodes if n[0].startswith(label + " ")]
            require(len(targets) < 2, f"Multiple controls named {label}")
            # WebView reports bounds even behind the fixed bottom navigation.
            # Scroll and re-read before clicking a covered list row.
            tabs = {"仪表盘", "统计", "我的"}
            if targets and label not in tabs:
                nav_top = next((row[2] for row in nodes if row[0] == "主导航"), None)
                # Some providers expose just the three tabs. The page heading
                # can also be called 我的, so use the bottommost matching row.
                if nav_top is None and tabs.issubset(row[0] for row in nodes):
                    nav_top = max(row[2] for row in nodes if row[0] in tabs)
                _, _, top, _, bottom = targets[0]
                if nav_top is not None and (top + bottom) // 2 >= nav_top:
                    targets = []
            if targets:
                _, left, top, right, bottom = targets[0]
                x, y = (left + right) // 2, (top + bottom) // 2
                self.foreground(pkg)
                if hold:
                    self.shell("input", "swipe", x, y, x, y, hold)
                else:
                    self.shell("input", "tap", x, y)
                time.sleep(1.3)
                return
            if scroll and attempt in (1, 3):
                self.foreground(pkg)
                self.shell("input", "swipe", "511", "1175", "511", "510", "410")
            time.sleep(.7)
        raise RuntimeError(f"Could not identify one visible button: {label}")

    def full(self, channel, label, *, accept_metered=False):
        """Open the extension on a lab image. A metered prompt needs explicit opt-in."""
        self.identity()
        pkg = PACKAGES[channel]
        require(focused_screen(live_windows(self.shell), pkg) == "MainActivity",
                "Start on the local first screen")
        if not any(row[0] == "更多功能与备份" for row in self.controls(pkg)):
            self.tap(pkg, "设置与工具", scroll=True)
        self.tap(pkg, "更多功能与备份", scroll=True)
        checked_prompt = False
        for _ in range(24):
            current = focused_screen(live_windows(self.shell), pkg)
            if current == "FlowActivity":
                break
            if current == "MainActivity" and not checked_prompt:
                checked_prompt = True
                buttons = [row[0] for row in self.controls(pkg)]
                if "打开扩展功能" in buttons:
                    require(buttons.count("打开扩展功能") == buttons.count("留在首页") == 1
                            and "仍然打开" not in buttons, "Ambiguous native extension choice")
                    require(focused_screen(live_windows(self.shell), pkg) == "MainActivity",
                            "No longer on the native extension choice")
                    self.tap(pkg, "打开扩展功能")
                elif "仍然打开" in buttons:
                    require(buttons.count("仍然打开") == buttons.count("留在首页") == 1,
                            "Ambiguous metered data confirmation")
                    require(accept_metered, "Metered data confirmation required on this emulator")
                    require(focused_screen(live_windows(self.shell), pkg) == "MainActivity",
                            "No longer on the metered data confirmation")
                    self.tap(pkg, "仍然打开")
            time.sleep(1)
        else:
            raise RuntimeError("Full activity did not appear")
        time.sleep(5)
        self.screen(label, pkg)

    def native_setup(self, channel, label, *, reminder):
        """Choose the system Clock on a fresh lab image. Never grant overlay in reminder mode."""
        self.identity()
        pkg = PACKAGES[channel]
        require(self.shell("wm", "size").splitlines()[-1].endswith("720x1520"), "Use lab display size")
        require(focused_screen(live_windows(self.shell), pkg) == "MainActivity",
                "Expected the native launcher")
        buttons = [row[0] for row in self.controls(pkg)]
        restricted = "设置自动提醒" in buttons
        entry = "设置自动提醒" if restricted else "设置使用限额"
        require(buttons.count(entry) == 1 and not (restricted and "设置使用限额" in buttons)
                and not any(key in buttons for key in ("继续休息", "查看引导休息", "继续引导休息", "去确认完成",
                                                      "调整设置", "暂停提醒", "暂停保护")),
                "Expected an unconfigured native launcher")
        require(reminder or not restricted, "Blocking is not offered on this image")
        self.tap(pkg, entry)
        if reminder and not restricted:
            self.tap(pkg, "只提醒")
        require(focused_screen(live_windows(self.shell), pkg) == "SetupActivity",
                "Setup not focused")
        self.tap(pkg, "选择应用", scroll=True)
        self.tap(pkg, "Clock", scroll=True)
        self.tap(pkg, "选好了 · 1", scroll=True)
        self.tap(pkg, "1 分" if reminder else "5 分", scroll=True)
        if not reminder:
            self.tap(pkg, "2 分钟", scroll=True)
        self.foreground(pkg)
        self.shell("input", "swipe", "511", "1180", "511", "365", "390")
        time.sleep(0.8)
        start = "开启自动提醒" if reminder else "开启保护"
        require(focused_screen(live_windows(self.shell), pkg) == "SetupActivity",
                "Unexpected foreground, no lab permissions granted")
        require([row[0] for row in self.controls(pkg)].count(start) == 1,
                "Expected the activation button for the chosen mode before AppOps")
        self.foreground(pkg)
        self.shell("appops", "set", pkg, "GET_USAGE_STATS", "allow")
        if not reminder:
            self.shell("appops", "set", pkg, "SYSTEM_ALERT_WINDOW", "allow")
        if self.api >= 33:
            self.shell("pm", "grant", pkg, "android.permission.POST_NOTIFICATIONS")
        self.tap(pkg, start, scroll=True)
        time.sleep(2)
        state = self.sample(channel, label)
        require(focused_screen(live_windows(self.shell), pkg) == "MainActivity",
                "Activation did not return home")
        if reminder:
            require(state.get("reminderEnabled") and state.get("reminderTargetsCount") == 1
                    and state.get("reminderMinutes") == 1 and state.get("monitoringEnabled") is False,
                    "Incorrect reminder selection")
        else:
            require(not state.get("reminderEnabled") and state.get("monitoringEnabled")
                    and state.get("serviceConfigured") and state.get("targetAppsCount") == 1
                    and state.get("limitMinutes") == 5 and state.get("restDuration") == 120,
                    "Incorrect protection selection")
        print("Native setup saved via lab AppOps. Check actual service and delivery separately.")

    def setup(self, channel, label):
        """For an isolated, English SDK image with no preexisting setup, no system-wide edits."""
        self.identity()
        pkg = PACKAGES[channel]
        require(self.shell("wm", "size").splitlines()[-1].endswith("720x1520"), "Use lab display size")
        for attempt in range(5):
            # Wait for the WebView control tree before changing any AppOps.
            matches = [n for n in self.controls(pkg) if n[0] == "跳过"]
            require(len(matches) <= 1, "Ambiguous onboarding controls")
            if matches:
                break
            if attempt < 4:
                time.sleep(1)
        else:
            raise RuntimeError("Start on the onboarding page")
        self.foreground(pkg)
        self.shell("appops", "set", pkg, "GET_USAGE_STATS", "allow")
        self.shell("appops", "set", pkg, "SYSTEM_ALERT_WINDOW", "allow")
        if self.api >= 33:
            self.shell("pm", "grant", pkg, "android.permission.POST_NOTIFICATIONS")
        self.tap(pkg, "跳过")
        self.tap(pkg, "继续设置保护", scroll=True)
        self.tap(pkg, "选择受限应用")
        self.tap(pkg, "Clock", scroll=True)
        self.tap(pkg, "保存更改")
        self.tap(pkg, "2分钟", scroll=True)
        self.tap(pkg, "开启保护", scroll=True)
        self.tap(pkg, "我的")
        self.tap(pkg, "阻断设置")
        sliders = [n for n in self.controls(pkg)
                   if re.fullmatch(r"(?:\d+ 分钟, )?共享连续限额", n[0])
                   and n[3] - n[1] > 390 and n[4] - n[2] < 140]
        require(len(sliders) == 1, "Could not identify the limit slider")
        _, left, top, _, bottom = sliders[0]
        self.foreground(pkg)
        self.shell("input", "tap", left + 8, (top + bottom) // 2)
        self.tap(pkg, "保存设置", scroll=True)
        time.sleep(2)
        state = self.sample(channel, label)
        require(state.get("monitoringEnabled") and state.get("serviceConfigured")
                and state.get("targetAppsCount") == 1 and state.get("limitMinutes") == 5
                and state.get("restDuration") == 120, "Settings not applied")
        print("Setup checked using AppOps grants, not manual permission acceptance")

    def interrupt(self, channel, label):
        self.identity()
        pkg = PACKAGES[channel]
        state = self.sample(channel, label + "-blocked")
        require(state.get("blockState") == "BLOCKED" and state.get("restDuration") == 120,
                "Complete the 5 minute trial before checking interruptions")
        clock = self.clock()
        time.sleep(3)
        # v18 distinguishes guided and free breaks. Keep older pairs for upgrade checks.
        # Match the enabled pair from one version, not arbitrary partial text.
        buttons = {node[0] for node in self.controls(pkg)}
        supported = [("紧急使用 5 分钟 · 长按 10 秒，每日一次", "引导休息 2 分钟"),
                     ("紧急使用 5 分钟 · 长按 10 秒，每日一次", "开始 2 分钟休息"),
                     ("长按 10 秒紧急使用 · 每日一次", "开始休息")]
        choices = [(hold, start) for hold, start in supported if {hold, start} <= buttons]
        require(len(choices) == 1, "No unique pair of blocker actions")
        hold, start = choices[0]
        self.tap(pkg, hold, hold=1750)
        state = self.sample(channel, label + "-short")
        require(state.get("blockState") == "BLOCKED" and not state.get("graceUntil"), "Granted too early")
        self.tap(pkg, start)
        time.sleep(4)
        first = self.sample(channel, label + "-first")
        require(first.get("blockState") == "RESTING" and first.get("restSessionId"), "Rest did not begin")
        self.screen(label + "-rest", pkg)
        self.clock()
        time.sleep(10)
        ended = self.sample(channel, label + "-interrupted")
        require(ended.get("blockState") == "BLOCKED" and not ended.get("graceUntil")
                and ended.get("interruptedRestSessionId") == first["restSessionId"],
                "Missing interruption of this rest")
        self.screen(label + "-interrupted", clock, pkg)
        self.tap(pkg, start)
        time.sleep(5)
        second = self.sample(channel, label + "-retry")
        require(second.get("blockState") == "RESTING" and second.get("restSessionId")
                and second["restSessionId"] != first["restSessionId"], "Retry lost or reused stale session")
        self.screen(label + "-retry", pkg)
        print("Early release, interruption and single-tap restart verified. Second rest active.")

    def clock(self, check_focus=False):
        """Use the system clock only. A lab user must explicitly select it in FlowBreak first."""
        self.identity()
        for pkg in ("com.android.deskclock", "com.google.android.deskclock"):
            try:
                found = self.shell("pm", "path", pkg)
            except RuntimeError:
                continue
            if found.startswith("package:"):
                result = self.shell("am", "start", "-W", "-a", "android.intent.action.MAIN",
                                    "-c", "android.intent.category.LAUNCHER", "-p", pkg)
                require("Status: ok" in result, "Could not start clock")
                if check_focus:
                    time.sleep(1.5)
                    # Android 13+ Clock may open a permissions activity on first use.
                    # Never time a trial behind it or act on an unrecognised dialog.
                    self.foreground(pkg)
                return pkg
        raise RuntimeError("The selected emulator has no supported system clock")

    def observe(self, channel, label):
        # Compare persisted values, without writing settings or shortening any thresholds.
        pkg = PACKAGES[channel]
        initial = self.sample(channel, label)
        require(initial.get("monitoringEnabled") and initial.get("serviceConfigured")
                and initial.get("targetAppsCount") == 1 and initial.get("limitMinutes") == 5
                and initial.get("blockState") == "IDLE" and initial.get("sessionMs") == 0,
                "Select just the clock, 5 min limit and start from zero with protection on")
        started = time.monotonic()
        clock = self.clock(check_focus=True)
        previous = "IDLE"
        samples = []
        while time.monotonic() - started < 420:
            self.identity()
            state = self.read_state(pkg)
            elapsed = round((time.monotonic() - started) * 1000)
            name = state.get("blockState")
            require(name, "Invalid persisted state")
            if name != previous or not samples or elapsed - samples[-1]["elapsed"] >= 14000:
                state.update(label=label, channel=channel, elapsed=elapsed)
                self.append("timeline", state)
                samples.append(state)
                print(elapsed, name, state.get("sessionMs"), flush=True)
                if name != previous:
                    self.screen(label + "-" + name, clock, overlay=pkg)
                    previous = name
            if name == "BLOCKED":
                break
            ms = state.get("sessionMs", 0)
            time.sleep(0.65 if ms >= 230000 and ms % 60000 >= 48000 else 3)
        print("Observed stage times (ms)", check_timeline(samples))
        print("Check presence and legibility of the two alerts and blocker in the three screenshots.")

    def verify_network(self, label, *, local_entry_only=False, native_flow_only=False):
        data = (self.receipts / "network.jsonl").read_text(encoding="utf-8").splitlines()
        samples = [row for row in map(json.loads, data) if row["label"].startswith(label + "-")]
        require(samples and samples[0]["label"] == label + "-baseline"
                and samples[-1]["label"] == label + "-end", "Missing baseline or end sample")
        require(len({s["label"] for s in samples}) == len(samples), "Use a fresh observation label")
        require(all(s.get("api") == self.api for s in samples), "Evidence for a different emulator API")
        count = check_network(samples, local_entry_only=local_entry_only, native_flow_only=native_flow_only)
        print("No app UID bytes or packets observed in", count, "samples with positive control")

    def foreground(self, pkg, overlay=None):
        windows = live_windows(self.shell)
        require(focused(windows, pkg) or (overlay and focused(windows, overlay)),
                "Not in expected app " + pkg)

    def screen(self, label, pkg, overlay=None):
        require(re.fullmatch("[A-Za-z0-9_-]+", label), "Bad screenshot name")
        self.foreground(pkg, overlay)
        data = run(self.bridge, "-s", self.serial, "exec-out", "screencap", "-p")
        require(data.startswith(b"\x89PNG\r\n\x1a\n"), "Screenshot failed")
        self.foreground(pkg, overlay)
        path = self.receipts / (label + ".png")
        require(path.resolve() == path and not path.is_symlink(), "Unexpected screenshot path")
        path.write_bytes(data)

    def launch(self, channel, label):
        self.identity()
        pkg = PACKAGES[channel]
        start = time.monotonic()
        summary = self.shell("am", "start", "-W", "-a", "android.intent.action.MAIN",
                             "-c", "android.intent.category.LAUNCHER", "-f", "0x10200000",
                             "-n", pkg + "/com.flowbreak.app.MainActivity",
                             timeout=70)
        print([s for s in summary.splitlines() if s.startswith(("Status:", "LaunchState:", "TotalTime:"))])
        total = re.search(r"TotalTime:\s*(\d+)", summary)
        self.append("launch", dict(label=label, channel=channel, webview=self.webview(),
                                   totalMs=int(total[1]) if total else None))
        require("Status: ok" in summary, "Launch failed")
        time.sleep(2)
        self.screen(label + "-first", pkg)
        time.sleep(7)
        self.screen(label, pkg)
        print("Checked foreground at", round(time.monotonic()-start, 2), "s, saved", label)


def main():
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("command", choices=["start", "boot", "stop", "remove", "install", "launch", "full", "instrument", "sample", "network", "performance", "clock", "setup", "native-setup", "reminder-setup", "observe", "interrupt", "verify-network", "status"])
    cli.add_argument("--api", type=int, required=True, choices=range(24, 37))
    cli.add_argument("--port", type=int, default=5574)
    cli.add_argument("--tag", choices=["default", "google_apis", "google_apis_playstore"])
    cli.add_argument("--ram", type=int, default=3072, choices=range(1024, 6145))
    cli.add_argument("--cores", type=int, default=3, choices=range(1, 7))
    cli.add_argument("--channel", choices=PACKAGES, default="domestic")
    cli.add_argument("--apk", type=Path)
    cli.add_argument("--source")
    cli.add_argument("--label", default="launch")
    cli.add_argument("--local-entry-only", action="store_true",
                     help="Require both channels at the native launcher during verify-network")
    cli.add_argument("--native-flow-only", action="store_true",
                     help="Require known native screens during verify-network, including setup and guided rest")
    cli.add_argument("--accept-metered", action="store_true",
                     help="Confirm potential system downloads on this disposable emulator only")
    args = cli.parse_args()
    if args.accept_metered and args.command != "full":
        cli.error("--accept-metered only applies to full")
    if args.native_flow_only and (args.local_entry_only or args.command != "verify-network"):
        cli.error("--native-flow-only requires verify-network without --local-entry-only")
    if args.local_entry_only and args.command != "verify-network":
        cli.error("--local-entry-only only applies to verify-network")
    lab = Lab(args.api, args.port, args.tag)
    if args.command == "start":
        lab.start(args.ram, args.cores)
    elif args.command == "stop":
        lab.close()
    elif args.command == "remove":
        lab.remove()
    elif args.command == "boot":
        lab.assert_local()
        lab.boot()
    elif args.command == "install":
        require(args.apk and args.source, "--apk and --source required")
        lab.install(args.channel, args.apk, args.source)
    elif args.command == "instrument":
        require(args.source, "--source required")
        lab.instrument(args.channel, args.source)
    elif args.command == "clock":
        lab.clock()
    elif args.command in ("native-setup", "reminder-setup"):
        lab.native_setup(args.channel, args.label, reminder=args.command == "reminder-setup")
    elif args.command == "setup":
        lab.setup(args.channel, args.label)
    elif args.command == "full":
        lab.full(args.channel, args.label, accept_metered=args.accept_metered)
    elif args.command == "interrupt":
        lab.interrupt(args.channel, args.label)
    elif args.command == "observe":
        lab.observe(args.channel, args.label)
    elif args.command == "verify-network":
        lab.verify_network(args.label, local_entry_only=args.local_entry_only, native_flow_only=args.native_flow_only)
    elif args.command == "sample":
        lab.sample(args.channel, args.label)
    elif args.command == "network":
        lab.network(args.label, args.source)
    elif args.command == "performance":
        lab.performance(args.channel, args.label)
    elif args.command == "launch":
        lab.launch(args.channel, args.label)
    else:
        lab.identity()
        print("Verified emulator", lab.name)


if __name__ == "__main__":
    main()

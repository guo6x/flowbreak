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


def usage_snapshot(raw):
    """Only retain state transitions. Never store target packages, tokens or preference dumps."""
    keys = {"blockState", "sessionMs", "leftTargetsAt", "limitMinutes", "restDuration",
            "monitoringEnabled", "serviceConfigured", "serviceHeartbeatAt", "restStartedAt",
            "restSessionId", "restStartedElapsedAt", "restStartedBootCount", "restRequiredMs",
            "completedRestSessionId", "interruptedRestSessionId", "interruptedRestAt", "graceUntil",
            "checkpointElapsedMs", "checkpointWallMs", "checkpointTargetActive",
            "checkpointInteractionAvailable", "restCheatCancellationPending", "restBeginRequestStatus",
            "strongBlockingEnabled", "migrationVersion"}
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
        if key in ("targetApps", "restTargetApps") and element.tag == "set":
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
        if bucket and re.search(r"\b(?:rb|tb|rp|tp)=", line):
            row = re.search(r"\brb=(\d+)\s+rp=(\d+)\s+tb=(\d+)\s+tp=(\d+)", line)
            require(row, "Unknown UID row format")
            for index, count in enumerate([*row.groups(), 1]):
                counters[bucket][index] += int(count)
    require(len(sections) == 2 and counters["other"][4] > 0, "No parseable UID control data")
    return counters


def check_network(samples):
    require(len(samples) >= 2, "Need a baseline and at least one later sample")
    changed = False
    for sample in samples:
        for key in ("domestic", "domesticTagged", "play", "playTagged"):
            require(not any(sample["counters"][key][:4]), f"{key} traffic present; investigate attribution")
        require(sample["uids"] == samples[0]["uids"] and sample["packages"] == samples[0]["packages"],
                "UID or package changed during observation")
        if any(current > initial for current, initial in zip(
                sample["counters"]["other"][:4], samples[0]["counters"]["other"][:4])):
            changed = True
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


def focused(windows, pkg):
    focus = next((row for row in windows.splitlines() if "mCurrentFocus=" in row), "")
    # System alert windows use just the owning package (no activity suffix).
    return bool(re.search(r"\bu\d+\s+" + re.escape(pkg) + r"(?=[/}\s])", focus))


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
            if right > left and bottom > top:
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
        values = {"hw.lcd.width": 720, "hw.lcd.height": 1520, "hw.lcd.density": 293,
                  "showDeviceFrame": "no", "hw.keyboard": "yes", "hw.camera.back": "none",
                  "hw.camera.front": "none"}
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
        require(not list(self.avd.glob("*.lock")), "AVD still locked")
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
        name = self.shell("pm", "path", pkg).removeprefix("package:")
        require(re.fullmatch("/data/app/[^\\s]+/base.apk", name), "Unexpected installed APK path")
        pulled = self.receipts / f"{source[:10]}-{channel}.apk"
        # Android 7 may reject the sync service's stat even on a readable APK.
        data = run(self.bridge, "-s", self.serial, "exec-out", "cat", name)
        require(digest(apk) == sha256(data).hexdigest(), "Installed file differs from input")
        pulled.write_bytes(data)
        data = self.shell("dumpsys", "package", pkg)
        require("android.permission.INTERNET" not in data, "Unexpected network permission")
        require("versionCode=" + str(meta["versionCode"]) + " " in data, "Unexpected version")
        print("Installed", pkg, meta["versionName"], digest(apk))

    def instrument(self, channel, source):
        self.identity()
        pkg = PACKAGES[channel]
        require(re.fullmatch("[0-9a-f]{40}", source), "Invalid source")
        folder = ROOT / "app/android/app/build/outputs/apk"
        test = folder / f"androidTest/{channel}/debug/app-{channel}-debug-androidTest.apk"
        expected = self.receipts / f"{source[:10]}-{channel}.apk"
        require(expected.is_file(), "Install and verify the APK before running tests")
        installed = self.shell("pm", "path", pkg).removeprefix("package:")
        require(re.fullmatch("/data/app/[^\\s]+/base.apk", installed), "Unexpected installed APK path")
        require(sha256(run(self.bridge, "-s", self.serial, "exec-out", "cat", installed)).hexdigest()
                == digest(expected), "Installed APK changed")
        with zipfile.ZipFile(expected) as archive:
            require(json.loads(archive.read("assets/public/build-provenance.json"))["sourceGitSha"]
                    == source, "Wrong APK source")
        require("Success" in self.adb("install", "--no-streaming", "-r", test, timeout=160),
                "Test APK install failed")
        runner = f"{pkg}.test/androidx.test.runner.AndroidJUnitRunner"
        result = self.shell("am", "instrument", "-w", "-e", "class",
                            "com.flowbreak.app.ApplicationIdentityInstrumentedTest", runner, timeout=160)
        match = re.search(r"OK \((\d+) tests?\)", result)
        require(match and int(match[1]) >= 6 and "FAILURES" not in result, result[-450:])
        print("IDENTITY_TESTS", pkg, match[0])
        self.append("identity", {"channel": channel, "source": source, "artifact": digest(expected),
                                 "tests": int(match[1]), "testApk": digest(test)})

    def append(self, file, data):
        path = self.receipts / (file + ".jsonl")
        require(path.resolve().parent == self.receipts and not path.is_symlink(), "Unexpected receipt")
        with path.open("a", encoding="utf-8") as stream:
            stream.write(json.dumps(dict(api=self.api, at=int(time.time()), **data)) + "\n")

    def sample(self, channel, label):
        self.identity()
        pkg = PACKAGES[channel]
        raw = self.shell("run-as", pkg, "cat", "shared_prefs/FlowBreakPrefs.xml")
        state = usage_snapshot(raw)
        state.update(label=label, channel=channel, epoch=int(self.shell("date", "+%s")))
        self.append("state", state)
        print(json.dumps(state), flush=True)
        return state

    def network(self, label):
        self.identity()
        uids = {}
        packages = {}
        for channel, pkg in PACKAGES.items():
            dump = self.shell("dumpsys", "package", pkg)
            uid = re.search(r"\b(?:userId|appId)=(\d+)", dump)
            require(uid and int(uid[1]) >= 10000, "Cannot establish package UID")
            require("android.permission.INTERNET" not in dump, "Unexpected INTERNET permission")
            uids[int(uid[1])] = channel
            version = re.search(r"versionName=(\S+)", dump)
            require(version, "No installed version")
            packages[channel] = version[1]
        output = self.shell("dumpsys", "netstats", "--poll", timeout=80)
        require(not re.search("denied|exception|not found|unknown option", output, re.I), "Poll failed")
        raw = self.shell("dumpsys", "netstats", "detail", timeout=80)
        counters = network_snapshot(raw, uids)
        self.append("network", dict(label=label, uids=uids, packages=packages, counters=counters))
        print("UID [rxBytes, rxPackets, txBytes, txPackets, rows]", label, counters, flush=True)

    def performance(self, channel, label):
        self.identity()
        pkg = PACKAGES[channel]
        self.foreground(pkg)
        info = self.shell("dumpsys", "meminfo", pkg)
        pss = re.search(r"TOTAL PSS:\s*(\d+)", info) or re.search(r"(?m)^\s*TOTAL\s+(\d+)", info)
        require(pss, "No PSS data")
        gfx = self.shell("dumpsys", "gfxinfo", pkg)
        frames = re.search(r"Total frames rendered:\s*(\d+)", gfx)
        jank = re.search(r"Janky frames:\s*(\d+)", gfx)
        events = self.adb("logcat", "-b", "events", "-d", "-v", "epoch", timeout=45)
        failures = [row for row in events.splitlines()
                    if re.search(r"\b(?:am_anr|am_crash)\b", row) and re.search(r"(?<![\w.])" + re.escape(pkg) + r"(?![\w.])", row)]
        summary = dict(label=label, channel=channel, pssKiB=int(pss[1]),
                       frames=int(frames[1]) if frames else None, jank=int(jank[1]) if jank else None,
                       anrCrashEvents=len(failures))
        self.append("perf", summary)
        print(summary)
        require(not failures, "FlowBreak ANR/crash event found in emulator buffer")

    def controls(self, pkg):
        self.foreground(pkg)
        path = "/sdcard/FlowBreakLab.xml"
        try:
            self.shell("uiautomator", "dump", path, timeout=25)
            return controls(self.shell("cat", path))
        finally:
            self.shell("rm", "-f", path)

    def tap(self, pkg, label, scroll=False, hold=0):
        for attempt in range(5):
            nodes = self.controls(pkg)
            targets = [n for n in nodes if n[0] == label] or [
                n for n in nodes if n[0].startswith(label + " ")]
            if len(targets) == 1:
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

    def setup(self, channel, label):
        """For an isolated, English SDK image with no preexisting setup, no system-wide edits."""
        self.identity()
        pkg = PACKAGES[channel]
        require(self.shell("wm", "size").splitlines()[-1].endswith("720x1520"), "Use lab display size")
        require(any(n[0] == "跳过" for n in self.controls(pkg)), "Start on the onboarding page")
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
        sliders = [n for n in self.controls(pkg) if n[0] == "共享连续限额"
                   and n[3] - n[1] > 390 and n[4] - n[2] < 140]
        require(len(sliders) == 1, "Could not identify the limit slider")
        _, left, top, _, bottom = sliders[0]
        self.shell("input", "tap", left + 4, (top + bottom) // 2)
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
        self.tap(pkg, "长按", hold=1750)
        state = self.sample(channel, label + "-short")
        require(state.get("blockState") == "BLOCKED" and not state.get("graceUntil"), "Granted too early")
        self.tap(pkg, "开始休息")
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
        self.tap(pkg, "开始休息")
        time.sleep(5)
        second = self.sample(channel, label + "-retry")
        require(second.get("blockState") == "RESTING" and second.get("restSessionId")
                and second["restSessionId"] != first["restSessionId"], "Retry lost or reused stale session")
        self.screen(label + "-retry", pkg)
        print("Early release, interruption and single-tap restart verified. Second rest active.")

    def clock(self):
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
        clock = self.clock()
        previous = "IDLE"
        samples = []
        while time.monotonic() - started < 420:
            self.identity()
            raw = self.shell("run-as", pkg, "cat", "shared_prefs/FlowBreakPrefs.xml")
            state = usage_snapshot(raw)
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

    def verify_network(self, label):
        data = (self.receipts / "network.jsonl").read_text(encoding="utf-8").splitlines()
        samples = [row for row in map(json.loads, data) if row["label"].startswith(label + "-")]
        require(samples and samples[0]["label"] == label + "-baseline"
                and samples[-1]["label"] == label + "-end", "Missing baseline or end sample")
        require(len({s["label"] for s in samples}) == len(samples), "Use a fresh observation label")
        print("No app UID bytes or packets observed in", check_network(samples), "samples with positive control")

    def foreground(self, pkg, overlay=None):
        windows = self.shell("dumpsys", "window", "windows")
        if "mCurrentFocus=" not in windows:
            windows = self.shell("dumpsys", "window")
        require(focused(windows, pkg) or (overlay and focused(windows, overlay)),
                "Not in expected app " + pkg)

    def screen(self, label, pkg, overlay=None):
        require(re.fullmatch("[A-Za-z0-9_-]+", label), "Bad screenshot name")
        self.foreground(pkg, overlay)
        data = run(self.bridge, "-s", self.serial, "exec-out", "screencap", "-p")
        require(data.startswith(b"\x89PNG\r\n\x1a\n"), "Screenshot failed")
        self.foreground(pkg, overlay)
        (self.receipts / (label + ".png")).write_bytes(data)

    def launch(self, channel, label):
        self.identity()
        pkg = PACKAGES[channel]
        start = time.monotonic()
        summary = self.shell("am", "start", "-W", "-n", pkg + "/com.flowbreak.app.MainActivity",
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
    cli.add_argument("command", choices=["start", "boot", "stop", "remove", "install", "launch", "instrument", "sample", "network", "performance", "clock", "setup", "observe", "interrupt", "verify-network", "status"])
    cli.add_argument("--api", type=int, required=True, choices=range(24, 37))
    cli.add_argument("--port", type=int, default=5574)
    cli.add_argument("--tag", choices=["default", "google_apis", "google_apis_playstore"])
    cli.add_argument("--ram", type=int, default=3072, choices=range(1024, 6145))
    cli.add_argument("--cores", type=int, default=3, choices=range(1, 7))
    cli.add_argument("--channel", choices=PACKAGES, default="domestic")
    cli.add_argument("--apk", type=Path)
    cli.add_argument("--source")
    cli.add_argument("--label", default="launch")
    args = cli.parse_args()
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
    elif args.command == "setup":
        lab.setup(args.channel, args.label)
    elif args.command == "interrupt":
        lab.interrupt(args.channel, args.label)
    elif args.command == "observe":
        lab.observe(args.channel, args.label)
    elif args.command == "verify-network":
        lab.verify_network(args.label)
    elif args.command == "sample":
        lab.sample(args.channel, args.label)
    elif args.command == "network":
        lab.network(args.label)
    elif args.command == "performance":
        lab.performance(args.channel, args.label)
    elif args.command == "launch":
        lab.launch(args.channel, args.label)
    else:
        lab.identity()
        print("Verified emulator", lab.name)


if __name__ == "__main__":
    main()

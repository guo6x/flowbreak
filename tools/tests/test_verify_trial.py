"""Synthetic archives and tool output, no SDK, network, or private key."""
import json
from pathlib import Path
import sys
import tempfile
import unittest
from unittest.mock import patch
import zipfile

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import verify_trial as trial


class TrialAudit(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.base = Path(tmp.name).resolve()
        self.dist = self.base / "dist"
        self.dist.mkdir()
        self.cert = "c" * 64
        self.sha = "d" * 40
        self.meta = dict(schemaVersion=1, workflowSha=self.sha, sourceGitSha=self.sha, versionCode="7",
                         versionName="trial-demo", runId="", runNumber="")
        self.signer = (f"Signer #1 certificate SHA-256 digest: {self.cert}\nNumber of signers: 1\n"
                       "Verified using v2 scheme (APK Signature Scheme v2): true\n")
        self.tree = ("ProcessLifecycleInitializer FlowForegroundService "
                     "android.permission.FOREGROUND_SERVICE_SPECIAL_USE "
                     "android.app.PROPERTY_SPECIAL_USE_FGS_SUBTYPE android:debuggable(0x01)=true "
                     "android:allowBackup(0x02)=false android:dataExtractionRules(0x3)=@0x7")
        (self.dist / "build-provenance.json").write_text(json.dumps(self.meta))
        (self.dist / "index.html").write_text("trial")
        self.items = []
        for channel, package in trial.PACKAGES.items():
            apk = self.base / f"FlowBreak-{channel}-trial-demo.apk"
            with zipfile.ZipFile(apk, "w") as archive:
                for asset in self.dist.iterdir():
                    archive.write(asset, trial.PUBLIC + asset.name)
                archive.writestr(trial.PUBLIC + "cordova.js", "")
                archive.writestr("assets/capacitor.config.json", json.dumps({
                    "android": {"loggingBehavior": "none", "webContentsDebuggingEnabled": False}}))
            self.items.append(dict(filename=apk.name, packageName=package, channel=channel, versionCode=7,
                                   versionName="trial-demo", size=apk.stat().st_size, sha256=trial.digest(apk),
                                   signerCertificateSha256=self.cert, minimumSdk=24, targetSdk=36,
                                   debuggable=True, internetPermission=False,
                                   accessibilityIncluded=channel == "domestic"))
        self.sums = self.base / "SHA256SUMS.txt"
        self.sums.write_text("".join(i["sha256"] + "  " + i["filename"] + "\n" for i in self.items))

    def tool(self, *args):
        if "--print-certs" in args:
            return self.signer.encode()
        domestic = "-domestic-" in args[-1].name
        if "badging" in args:
            pkg = trial.PACKAGES["domestic" if domestic else "play"]
            return (f"package: name='{pkg}' versionCode='7' versionName='trial-demo'\n"
                    "minSdkVersion:'24'\ntargetSdkVersion:'36'\n").encode()
        self.assertIn("xmltree", args)
        return (self.tree + (" FlowAccessibilityService" if domestic else "")).encode()

    def verify(self):
        (self.base / "trial-manifest.json").write_text(json.dumps(
            dict(**self.meta, artifacts=self.items, scope=trial.SCOPE)))
        with patch.object(trial, "run", side_effect=self.tool):
            trial.verify(self.base, self.sha, 7, "trial-demo", self.cert, self.base, "java", self.dist)

    def test_local_web_policy_accepts_encoded_quotes_but_no_connect_exception(self):
        meta = ('<meta http-equiv="Content-Security-Policy" '
                'content="default-src &#39;self&#39;; connect-src &#39;none&#39;; '
                'object-src &#39;none&#39;; frame-src &#39;none&#39;">')
        trial.check_local_policy(meta)
        for invalid in (meta + meta, "<!--" + meta + "-->", meta.replace("connect-src", "style-src"),
                        meta.replace("connect-src", "connect-src *; connect-src"),
                        meta.replace("default-src", "default-src *; img-src"),
                        meta.replace("frame-src", "frame-src https:; font-src")):
            with self.subTest(invalid=invalid), self.assertRaises(RuntimeError):
                trial.check_local_policy(invalid)

    def test_local_entry_manifest_requires_metrics_opt_out_and_private_webview(self):
        tree = ('E: uses-permission\n A: android:name(0x01)="android.permission.ACCESS_NETWORK_STATE"\n'
                'E: meta-data\n A: android:name(0x01)="android.webkit.WebView.MetricsOptOut"\n'
                ' A: android:value(0x02)=true\n')
        for activity, exported in (("Main", "true"), ("Flow", "false"), ("LocalBreak", "false")):
            tree += (f'E: activity\n A: android:name(0x01)="com.flowbreak.app.{activity}Activity"\n'
                     f' A: android:exported(0x03)={exported}\n')
        trial.check_local_manifest(tree)
        with self.assertRaises(RuntimeError):
            trial.check_local_manifest(tree, native_flow=True)
        native = tree
        for name in ("SetupActivity", "AppPickerActivity", "HistoryActivity", "RestEntryActivity", "FlowForegroundService", "ReminderService"):
            kind = "activity" if name.endswith("Activity") else "service"
            native += (f'E: {kind}\n A: android:name(0x01)="com.flowbreak.app.{name}"\n'
                       f' A: android:exported(0x03)=false\n')
            if kind == "service":
                native += ' A: android:foregroundServiceType(0x07)=0x40000000\n'
        trial.check_local_manifest(native, native_flow=True)
        for bad in (native.replace("ReminderService", "WrongService"),
                    native.replace("0x40000000", "0x8", 1),
                    native.replace("0x40000000", "0x8"),
                    native.replace("AppPickerActivity", "RestEntryActivity"),
                    native.replace("false", "true")):
            with self.assertRaises(RuntimeError):
                trial.check_local_manifest(bad, native_flow=True)
        for invalid in (tree.replace("uses-permission", "activity"), tree.replace("ACCESS_NETWORK_STATE", "INTERNET"),
                        tree.replace("=true", "=false"), tree.replace("FlowActivity", "MainActivity"),
                        tree.replace("=false", "=true"), tree.replace("LocalBreakActivity", "Other")):
            with self.assertRaises(RuntimeError):
                trial.check_local_manifest(invalid)

    def test_matching_pair_and_empty_cordova_padding(self):
        self.verify()

    def test_trusted_certificate_and_unique_signer(self):
        for report in (self.signer.replace(self.cert, "3" * 64), self.signer * 2,
                       self.signer.replace("true", "false"), self.signer.replace("signers: 1", "signers: 11")):
            with self.assertRaisesRegex(RuntimeError, "certificate"):
                trial.check_signer(report, self.cert)

    def test_channel_service_and_backup_flags(self):
        for change in (self.tree + " FlowAccessibilityService", self.tree + " android.permission.INTERNET",
                       self.tree.replace("=false", "=true"), self.tree.replace("=true", "=false")):
            with self.subTest(change=change), patch.object(self, "tree", change):
                with self.assertRaises(RuntimeError):
                    self.verify()

    def test_mixed_pair_and_untrusted_names(self):
        for field, obj, bad in (("sourceGitSha", self.meta, "0" * 40), ("runId", self.meta, "1"),
                                ("channel", self.items[0], "play"), ("filename", self.items[0], "../extra.apk"),
                                ("versionCode", self.items[1], 6), ("sha256", self.items[0], "a" * 64)):
            with self.subTest(field=field), patch.dict(obj, {field: bad}):
                with self.assertRaises(RuntimeError):
                    self.verify()

    def test_stale_web_assets_and_ambiguous_checksums(self):
        (self.dist / "index.html").write_text("stale")
        with self.assertRaisesRegex(RuntimeError, "Asset mismatch"):
            self.verify()
        (self.dist / "index.html").write_text("trial")
        self.sums.write_text(self.sums.read_text() * 2)
        with self.assertRaisesRegex(RuntimeError, "SHA256SUMS"):
            self.verify()

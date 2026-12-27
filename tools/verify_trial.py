"""Read-only audit of two locally generated FlowBreak trial APKs. No device or signing keys."""
import argparse
import json
import os
from pathlib import Path
import re
import zipfile

from emulator_check import digest, PACKAGES, require, run

SCOPE = "engineering trial, Android Debug certificate, no production signing"
PUBLIC = "assets/public/"


def check_signer(report, certificate):
    signers = re.findall(r"(?im)^Signer #\d+ certificate SHA-256 digest: ([0-9a-f]+)\s*$", report)
    require(re.fullmatch("[0-9a-f]{64}", certificate) and signers == [certificate]
            and "Number of signers: 1" in report.splitlines()
            and "Verified using v2 scheme (APK Signature Scheme v2): true" in report.splitlines(),
            "Expected one previously trusted Debug certificate and a valid v2 signature")


def check_manifest(channel, metadata, badging, tree):
    package = PACKAGES[channel]
    prefix = (f"package: name='{package}' versionCode='{metadata['versionCode']}' "
              f"versionName='{metadata['versionName']}'")
    require(badging.startswith(prefix) and "minSdkVersion:'24'" in badging.splitlines()
            and "targetSdkVersion:'36'" in badging.splitlines(), "Wrong package, version or SDK")
    require("android.permission.INTERNET" not in tree and "EmojiCompatInitializer" not in tree
            and "ProcessLifecycleInitializer" in tree and "FlowForegroundService" in tree
            and "android.permission.FOREGROUND_SERVICE_SPECIAL_USE" in tree
            and "android.app.PROPERTY_SPECIAL_USE_FGS_SUBTYPE" in tree
            and ("FlowAccessibilityService" in tree) == (channel == "domestic"),
            "Unexpected permissions or channel services")
    require(re.search(r"android:debuggable\(\w+\)=(true|0xffffffff)\b", tree)
            and re.search(r"android:allowBackup\(\w+\)=(false|0x0)\b", tree)
            and "android:dataExtractionRules(" in tree, "Check debug identity and backup rules")


def check_archive(apk, metadata, dist):
    with zipfile.ZipFile(apk) as archive:
        names = archive.namelist()
        require(len(names) == len(set(names)) and archive.testzip() is None, "Invalid APK contents")
        require(json.loads(archive.read(PUBLIC + "build-provenance.json")) == metadata,
                "APK provenance differs from trial manifest")
        android = json.loads(archive.read("assets/capacitor.config.json"))["android"]
        require(android["loggingBehavior"] == "none" and android["webContentsDebuggingEnabled"] is False,
                "Unexpected bridge logging or web debugging")
        if dist:
            files = {p.relative_to(dist).as_posix(): p for p in dist.rglob("*") if p.is_file()}
            actual = {k[len(PUBLIC):] for k in names if k.startswith(PUBLIC) and not k.endswith("/")}
            padding = actual - files.keys()
            require({"build-provenance.json", "index.html"} <= files.keys() <= actual
                    and padding <= {"cordova.js", "cordova_plugins.js"}
                    and all(not archive.read(PUBLIC + k) for k in padding), "Unexpected asset set")
            for name, file in files.items():
                require(archive.read(PUBLIC + name) == file.read_bytes(), "Asset mismatch: " + name)


def verify(folder, source, version, name, certificate, sdk, java, dist=None):
    folder = folder.resolve(strict=True)
    metadata = json.loads((folder / "trial-manifest.json").read_text("utf-8-sig"))
    artifacts = metadata.pop("artifacts")
    require(metadata.pop("scope") == SCOPE and len(artifacts) == len(PACKAGES)
            and {i["channel"] for i in artifacts} == PACKAGES.keys(), "Expected both trial channels")
    require(re.fullmatch("[0-9a-f]{40}", source) and metadata["schemaVersion"] == 1
            and metadata["sourceGitSha"] == metadata["workflowSha"] == source
            and not metadata["runId"] and not metadata["runNumber"]
            and version > 0 and metadata["versionCode"] == str(version)
            and metadata["versionName"] == name and re.fullmatch(r"trial-[a-z0-9.-]+", name),
            "Wrong source or local trial version")
    sums = (folder / "SHA256SUMS.txt").read_text("utf-8-sig").splitlines()
    expected = set()
    aapt = sdk / ("aapt2.exe" if os.name == "nt" else "aapt2")
    for item in artifacts:
        channel, filename = item["channel"], item["filename"]
        require(re.fullmatch(r"FlowBreak-" + channel + r"-[a-zA-Z0-9.-]+\.apk", filename),
                "Unexpected trial filename")
        apk = folder / filename
        require(apk.resolve(strict=True) == apk and not apk.is_symlink(), "Unexpected file link")
        fingerprint = digest(apk)
        expected.add(fingerprint + "  " + filename)
        require(item["sha256"] == fingerprint and item["size"] == apk.stat().st_size
                and item["packageName"] == PACKAGES[channel] and item["versionCode"] == version
                and item["versionName"] == name and item["signerCertificateSha256"] == certificate
                and item["debuggable"] is True and item["internetPermission"] is False
                and item["accessibilityIncluded"] is (channel == "domestic")
                and item["minimumSdk"] == 24 and item["targetSdk"] == 36, "Inconsistent trial manifest")
        report = run(java, "-jar", sdk / "lib/apksigner.jar", "verify", "--verbose", "--print-certs", apk)
        check_signer(report.decode(errors="replace"), certificate)
        check_archive(apk, metadata, dist)
        badging = run(aapt, "dump", "badging", apk).decode(errors="replace")
        tree = run(aapt, "dump", "xmltree", "--file", "AndroidManifest.xml", apk).decode(errors="replace")
        check_manifest(channel, metadata, badging, tree)
        require(digest(apk) == fingerprint, "APK changed during verification")
    require(len(sums) == len(expected) == 2 and set(sums) == expected, "Invalid SHA256SUMS.txt")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("folder", type=Path)
    parser.add_argument("--source", required=True)
    parser.add_argument("--code", type=int, required=True)
    parser.add_argument("--name", required=True)
    parser.add_argument("--certificate", required=True, help="Trusted Debug SHA-256 in lowercase hex")
    parser.add_argument("--dist", type=Path, help="Check the original Web build byte for byte")
    args = parser.parse_args()
    tools = Path(os.environ["ANDROID_HOME"]) / "build-tools/36.0.0"
    executable = Path(os.environ["JAVA_HOME"]) / "bin" / ("java.exe" if os.name == "nt" else "java")
    verify(args.folder, args.source, args.code, args.name, args.certificate, tools, executable, args.dist)
    print("Verified both Debug APKs and checksums:", args.source, args.name,
          "(including local dist)" if args.dist else "(no local dist comparison)")

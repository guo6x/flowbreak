"""No emulator, SDK or network access. These tests validate the evidence tool only."""
import copy
import os
from pathlib import Path
import sys
import tempfile
import unittest
from unittest.mock import patch

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import emulator_check as lab


class LabTest(unittest.TestCase):
    def test_only_the_exact_activity_or_overlay_owner_counts(self):
        window = "mCurrentFocus=Window{aaa u0 com.flowbreak.app.cn}"
        self.assertTrue(lab.focused(window, "com.flowbreak.app.cn"))
        self.assertFalse(lab.focused(window, "com.flowbreak.app"))
        self.assertFalse(lab.focused("mFocusedApp=Window{bbb u0 com.flowbreak.app}", "com.flowbreak.app"))
        self.assertTrue(lab.focused("mCurrentFocus=Window{x u0 com.flowbreak.app/.MainActivity}",
                                    "com.flowbreak.app"))

    def test_wrong_device_is_not_stopped_and_only_named_emulator_is_queried(self):
        with tempfile.TemporaryDirectory() as temporary, patch.object(lab, "ROOT", Path(temporary).resolve()), \
                patch.dict(os.environ, {"ANDROID_HOME": temporary}):
            device = lab.Lab(33, 5568, None)
            device.avd.mkdir()
            device.ini.write_text("path=" + str(device.avd), encoding="utf-8")
            for answers in ([b"other\nOK"], [device.name.encode(), b"0"],
                            [device.name.encode(), b"1", b"24"]):
                with patch.object(lab, "run", side_effect=answers) as commands:
                    with self.assertRaises(RuntimeError):
                        device.close()
                    for call in commands.call_args_list:
                        self.assertEqual(("-s", "emulator-5568"), call.args[1:3])
                        self.assertNotIn("kill", call.args)
            device.ini.write_text("path=" + str(device.home), encoding="utf-8")
            with patch.object(lab, "run") as commands, self.assertRaises(RuntimeError):
                device.remove()
            commands.assert_not_called()
            with self.assertRaises(RuntimeError):
                lab.Lab(33, 5569, None)

    def test_avoid_taps_on_hidden_or_disabled_controls(self):
        tree = """<hierarchy>
            <node enabled="true" text="Clock" bounds="[0,0][0,0]"/>
            <node enabled="false" text="Clock" bounds="[10,15][20,40]"/>
            <node enabled="true" content-desc="Clock" bounds="[21,32][50,60]"/>
            </hierarchy>"""
        self.assertEqual([("Clock", 21, 32, 50, 60)], lab.controls(tree))

    def test_only_sanitized_session_evidence_leaves_the_emulator(self):
        raw = """<map><string name="blockState">RESTING</string>
           <long name="sessionMs" value="14000"/>
           <boolean name="monitoringEnabled" value="false"/>
           <string name="restBeginRequestToken">do-not-copy</string>
           <set name="targetApps"><string>do.not.copy</string></set>
           <string name="blockedPackage">do.not.copy</string></map>"""
        self.assertEqual({"blockState": "RESTING", "sessionMs": 14000,
                          "monitoringEnabled": False, "targetAppsCount": 1}, lab.usage_snapshot(raw))

    def test_all_three_thresholds_must_be_seen_in_order(self):
        data = [dict(blockState=name, sessionMs=ms, elapsed=ms + 2000, limitMinutes=5,
                     checkpointInteractionAvailable=True) for name, ms in
                (("IDLE", 0), ("PERCEPTION", 240900), ("COGNITION", 300500), ("BLOCKED", 361149))]
        self.assertEqual(361149, lab.check_timeline(data)["BLOCKED"])
        for invalid in (data[:-1], data[1:], data[:1] + data[2:], data + data[1:],
                        data[:2] + [dict(data[2], elapsed=240000)] + data[3:],
                        data[:2] + [dict(data[2], sessionMs=290000)] + data[3:]):
            with self.assertRaises(RuntimeError):
                lab.check_timeline(invalid)

    UID = {10345: "play", 10456: "domestic"}
    STATS = """Dev stats:
      st=1 rb=999 rp=50 tb=100 tp=12
    UID stats:
      ident=... uid=1000 set=DEFAULT tag=0x0
        st=1 rb=120 rp=4 tb=64 tp=2
      uid=10456
        st=1 rb=0 rp=0 tb=0 tp=0
    UID tag stats:
      uid=10345
        st=1 rb=0 rp=0 tb=0 tp=0
    Active UID interfaces:
      uid=10345
        st=1 rb=100 rp=10 tb=50 tp=10
    """

    def evidence(self):
        sample = dict(counters=lab.network_snapshot(self.STATS, self.UID), uids=self.UID,
                      packages={"play": "trial", "domestic": "trial"})
        final = copy.deepcopy(sample)
        final["counters"]["other"][2] += 200
        return sample, final

    def test_distinguishes_tagged_and_untagged_data(self):
        sample, final = self.evidence()
        self.assertEqual([0, 0, 0, 0, 1], sample["counters"]["playTagged"])
        self.assertEqual([0, 0, 0, 0, 1], sample["counters"]["domestic"])
        self.assertEqual([120, 4, 64, 2, 1], sample["counters"]["other"])
        self.assertEqual(2, lab.check_network([sample, final]))

    def test_missing_control_or_bad_format_cannot_be_reported_as_zero(self):
        for raw in ("", "Permission denied", self.STATS.replace("UID tag stats:", "unknown"),
                    self.STATS.replace("rp=0", "rx=0"), self.STATS.replace("uid=1000", "uid=10345")):
            with self.assertRaises(RuntimeError):
                lab.network_snapshot(raw, self.UID)
        start, end = self.evidence()
        for samples in ([start], [start, start], [start, dict(end, uids={})], [start, dict(end, packages={})]):
            with self.assertRaises(RuntimeError):
                lab.check_network(samples)

    def test_any_app_bytes_or_packets_in_any_sample_prevent_success(self):
        for channel in ("play", "domestic", "playTagged", "domesticTagged"):
            for counter in range(4):
                start, end = self.evidence()
                middle = copy.deepcopy(start)
                middle["counters"][channel][counter] = 1
                with self.assertRaises(RuntimeError):
                    lab.check_network([start, middle, end])


if __name__ == "__main__":
    unittest.main()

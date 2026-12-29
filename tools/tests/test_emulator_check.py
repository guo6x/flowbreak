"""No emulator, SDK or network access. These tests validate the evidence tool only."""
import copy
import os
from pathlib import Path
import sys
import tempfile
import unittest
from unittest.mock import Mock, patch

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import emulator_check as lab


class LabTest(unittest.TestCase):
    @patch("emulator_check.time.sleep")
    def test_interruption_uses_only_the_matching_blocker_actions(self, _sleep):
        for hold, start in [("紧急使用 5 分钟 · 长按 10 秒，每日一次", "引导休息 2 分钟"),
                            ("紧急使用 5 分钟 · 长按 10 秒，每日一次", "开始 2 分钟休息"),
                            ("长按 10 秒紧急使用 · 每日一次", "开始休息")]:
            device = Mock()
            blocked = dict(blockState="BLOCKED", restDuration=120)
            device.sample.side_effect = [blocked, blocked, dict(blockState="RESTING", restSessionId=7),
                                         dict(blocked, interruptedRestSessionId=7),
                                         dict(blockState="RESTING", restSessionId=8)]
            device.controls.return_value = [(hold, 1, 1, 2, 2), (start, 1, 3, 2, 4)]
            lab.Lab.interrupt(device, "domestic", "steps")
            self.assertEqual([(hold, {"hold": 1750}), (start, {}), (start, {})],
                             [(call.args[1], call.kwargs) for call in device.tap.call_args_list])

    @patch("emulator_check.time.sleep")
    def test_interruption_rejects_a_stale_or_incomplete_blocker(self, _sleep):
        for labels in [("引导休息 2 分钟",), ("长按 10 秒紧急使用 · 每日一次", "引导休息 2 分钟"),
                       ("紧急使用 5 分钟 · 长按 10 秒，每日一次", "引导休息 2 分钟", "开始 2 分钟休息"),
                       ("紧急使用 5 分钟 · 长按 10 秒，每日一次", "自由休息 2 分钟"),
                       ("开始 2 分钟休息",), ("长按 10 秒紧急使用 · 每日一次", "开始 2 分钟休息"),
                       ("紧急使用 5 分钟 · 长按 10 秒，每日一次", "开始 3 分钟休息")]:
            device = Mock()
            device.sample.return_value = dict(blockState="BLOCKED", restDuration=120)
            device.controls.return_value = [(label, 1, 2, 3, 4) for label in labels]
            with self.assertRaisesRegex(RuntimeError, "blocker actions"):
                lab.Lab.interrupt(device, "play", "steps")
            device.tap.assert_not_called()


    def test_reminder_evidence_never_retains_package_names_or_tokens(self):
        self.assertEqual({"nativeSetup": True, "reminderTargetsCount": 1, "reminderEnabled": True,
                          "reminderMinutes": 1}, lab.usage_snapshot(
            '<map><set name="reminderTargets"><string>hidden.pkg</string></set>'
            '<boolean name="reminderEnabled" value="true"/><string name="token">private</string>'
            '<int name="reminderMinutes" value="1"/><boolean name="nativeSetup" value="true"/></map>'))

    @patch("emulator_check.time.sleep")
    def test_native_setup_never_grants_overlay_for_a_reminder_or_anything_to_an_unknown_screen(self, _sleep):
        device = Mock(api=33)
        device.shell.return_value = "Physical size: 720x1520"
        device.controls.side_effect = [[("设置自动提醒",)], [], [("设置自动提醒",)], [("开启自动提醒",)]]
        device.sample.return_value = dict(reminderEnabled=True, reminderTargetsCount=1,
                                          reminderMinutes=1, monitoringEnabled=False)
        with patch.object(lab, "focused_screen", return_value="MainActivity"):
            for reminder in (False, True):
                with self.assertRaises(RuntimeError):
                    lab.Lab.native_setup(device, "domestic", "test", reminder=reminder)
        self.assertFalse(device.tap.called)
        self.assertNotIn("appops", str(device.shell.call_args_list))
        with patch.object(lab, "focused_screen", side_effect=["MainActivity", "SetupActivity",
                                                            "SetupActivity", "MainActivity"]):
            lab.Lab.native_setup(device, "domestic", "test", reminder=True)
        self.assertIn("GET_USAGE_STATS", str(device.shell.call_args_list))
        self.assertNotIn("SYSTEM_ALERT_WINDOW", str(device.shell.call_args_list))

    @patch("emulator_check.time.sleep")
    def test_web_setup_waits_for_onboarding_before_any_permission_change(self, _sleep):
        skip = ("跳过", 1, 2, 40, 60)
        for inventories in ([[]] * 5, [[skip, skip]]):
            device = Mock(api=36)
            device.shell.return_value = "Physical size: 720x1520"
            device.controls.side_effect = inventories
            with self.assertRaises(RuntimeError):
                lab.Lab.setup(device, "domestic", "test")
            device.shell.assert_called_once_with("wm", "size")
            device.tap.assert_not_called()

        device = Mock(api=36)
        device.shell.return_value = "Physical size: 720x1520"
        device.controls.side_effect = [[], [], [skip]]
        device.tap.side_effect = RuntimeError("stop after first tap")
        with self.assertRaisesRegex(RuntimeError, "stop after first tap"):
            lab.Lab.setup(device, "domestic", "test")
        device.foreground.assert_called_once_with(lab.PACKAGES["domestic"])
        device.tap.assert_called_once_with(lab.PACKAGES["domestic"], "跳过")
        self.assertEqual(device.controls.call_count, 3)

    def test_activity_binding_keeps_fresh_launch_separate_from_webview(self):
        pkg = lab.PACKAGES["domestic"]
        for name in ("MainActivity", "FlowActivity", "LocalBreakActivity", "SetupActivity", "AppPickerActivity", "HistoryActivity", "RestEntryActivity"):
            window = f"mCurrentFocus=Window{{aaa u0 {pkg}/com.flowbreak.app.{name}}}"
            self.assertEqual(lab.focused_screen(window, pkg), name)
            self.assertIsNone(lab.focused_screen(window, lab.PACKAGES["play"]))
        self.assertIsNone(lab.focused_screen(f"mCurrentFocus=Window{{aaa u0 {pkg}/.Private}}", pkg))
        self.assertIsNone(lab.focused_screen(f"mCurrentFocus=Window{{aaa u0 {pkg}}}", pkg))
        self.assertEqual("MainActivity", lab.focused_screen(
            "mCurrentFocus=Window{aaa u0 com.flowbreak.app/.MainActivity}", lab.PACKAGES["play"]))

    @patch("emulator_check.time.sleep")
    def test_full_entry_only_accepts_a_complete_metered_prompt_once_when_requested(self, _sleep):
        pkg = lab.PACKAGES["play"]
        native = f"mCurrentFocus=Window{{aaa u0 {pkg}/com.flowbreak.app.MainActivity}}"
        full = native.replace("MainActivity", "FlowActivity")
        accept = ("仍然打开", 1, 2, 3, 4)
        cancel = ("留在首页", 1, 4, 3, 6)
        for opt_in, controls, screen in ((False, [accept, cancel], native),
                                         (True, [accept], native), (True, [accept, cancel], full)):
            device = Mock()
            device.shell.side_effect = [native, native, screen]
            device.controls.side_effect = [[("更多功能与备份", 1, 2, 3, 4)], controls]
            with self.assertRaisesRegex(RuntimeError, "metered|Metered"):
                lab.Lab.full(device, "play", "test", accept_metered=opt_in)
            device.tap.assert_called_once_with(pkg, "更多功能与备份", scroll=True)
        device = Mock()
        device.controls.side_effect = [[("设置与工具", 1, 2, 3, 4)], [accept, cancel]]
        device.shell.side_effect = [native, native, native, native, full]
        lab.Lab.full(device, "play", "test", accept_metered=True)
        self.assertEqual([(pkg, "设置与工具"), (pkg, "更多功能与备份"), (pkg, "仍然打开")],
                         [call.args for call in device.tap.call_args_list])
        device.screen.assert_called_once_with("test", pkg)

    @patch("emulator_check.time.sleep")
    def test_full_entry_checks_the_unmetered_choice_before_opening(self, _sleep):
        pkg = lab.PACKAGES["play"]
        native = f"mCurrentFocus=Window{{aaa u0 {pkg}/com.flowbreak.app.MainActivity}}"
        full = native.replace("MainActivity", "FlowActivity")
        open_button = ("打开扩展功能", 1, 2, 3, 4)
        cancel = ("留在首页", 1, 4, 3, 6)
        for items in ([open_button], [open_button, cancel, ("仍然打开", 5, 6, 7, 8)]):
            device = Mock()
            device.shell.return_value = native
            device.controls.side_effect = [[("更多功能与备份", 1, 2, 3, 4)], items]
            with self.assertRaisesRegex(RuntimeError, "Ambiguous"):
                lab.Lab.full(device, "play", "test")
            device.tap.assert_called_once_with(pkg, "更多功能与备份", scroll=True)
        device = Mock()
        device.shell.side_effect = [native, native, native, full]
        device.controls.side_effect = [[("设置与工具", 1, 2, 3, 4)], [open_button, cancel]]
        lab.Lab.full(device, "play", "test")
        self.assertEqual([(pkg, "设置与工具"), (pkg, "更多功能与备份"), (pkg, "打开扩展功能")],
                         [call.args for call in device.tap.call_args_list])
        device.screen.assert_called_once_with("test", pkg)

    @patch("emulator_check.time.sleep")
    def test_full_entry_is_explicit_and_must_not_grant_permissions(self, _sleep):
        pkg = lab.PACKAGES["domestic"]
        native = f"mCurrentFocus=Window{{aaa u0 {pkg}/com.flowbreak.app.MainActivity}}"
        full = native.replace("MainActivity", "FlowActivity")
        device = Mock()
        device.shell.return_value = full
        with self.assertRaisesRegex(RuntimeError, "local first"):
            lab.Lab.full(device, "domestic", "check")
        device.tap.assert_not_called()
        device.controls.side_effect = [[("设置与工具", 1, 2, 3, 4)], [("留在首页", 1, 2, 3, 4)]]
        device.shell.side_effect = [native, native, full]
        lab.Lab.full(device, "domestic", "check")
        self.assertEqual([(pkg, "设置与工具"), (pkg, "更多功能与备份")],
                         [call.args for call in device.tap.call_args_list])
        device.screen.assert_called_once_with("check", pkg)
        self.assertTrue(all(c.args == ("dumpsys", "window", "displays") for c in device.shell.call_args_list))

    def test_anr_snapshot_cannot_authorize_a_tap_on_a_different_screen(self):
        pkg = lab.PACKAGES["domestic"]
        stale = f"mCurrentFocus=Window{{old u0 {pkg}/.HistoryActivity}}"
        fresh = "mCurrentFocus=Window{live u0 com.android.launcher3/.Launcher}"
        combined = ("WINDOW MANAGER LAST ANR (dumpsys window lastanr)\n" + stale
                    + "\nWINDOW MANAGER DISPLAY CONTENTS (dumpsys window displays)\n" + fresh)
        device = Mock()
        device.shell.side_effect = lambda *args: {
            ("dumpsys", "window"): combined,
            ("dumpsys", "window", "windows"): "",
            ("dumpsys", "window", "displays"): fresh,
        }[args]
        with self.assertRaisesRegex(RuntimeError, "Not in expected app"):
            lab.Lab.foreground(device, pkg)
        self.assertFalse(lab.focused(combined, pkg))
        self.assertIsNone(lab.focused_screen(combined, pkg))

    def test_legacy_window_fallback_and_ambiguous_focus(self):
        pkg = lab.PACKAGES["play"]
        main = f"mCurrentFocus=Window{{a u0 {pkg}/.MainActivity}}"
        device = Mock()
        device.shell.side_effect = ["no focus in display section", main]
        lab.Lab.foreground(device, pkg)
        self.assertEqual([c.args for c in device.shell.call_args_list],
                         [("dumpsys", "window", "displays"), ("dumpsys", "window", "windows")])
        mixed = main + "\nmCurrentFocus=null"
        self.assertFalse(lab.focused(mixed, pkg))
        self.assertIsNone(lab.focused_screen(mixed, pkg))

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

    @patch("emulator_check.time.sleep")
    def test_transient_dump_failures_never_replay_a_tap_or_use_an_old_tree(self, _sleep):
        pkg = lab.PACKAGES["domestic"]
        valid = '<hierarchy><node text="完成休息" enabled="true" bounds="[42,1351][679,1448]"/></hierarchy>'
        device = lab.Lab.__new__(lab.Lab)
        device.foreground = Mock()
        device.api = 33
        device.shell = Mock(side_effect=[
            RuntimeError("adb.exe exit 137: Killed"), "",
            "", RuntimeError("cat: FlowBreakLab.xml: No such file or directory"), "",
            "", valid, "", "",
        ])
        device.tap(pkg, "完成休息")
        calls = [call.args for call in device.shell.call_args_list]
        paths = [row[2] for row in calls if row[:2] == ("uiautomator", "dump")]
        self.assertEqual(3, len(set(paths)))
        self.assertEqual(paths, [row[2] for row in calls if row[:2] == ("rm", "-f")])
        self.assertEqual([("input", "tap", 360, 1399)], [row for row in calls if row[0] == "input"])
        self.assertGreaterEqual(device.foreground.call_count, 4)

    @patch("emulator_check.time.sleep")
    def test_dump_retry_fails_closed_on_focus_change_or_permanent_failure(self, _sleep):
        for changed in (True, False):
            device = lab.Lab.__new__(lab.Lab)
            device.foreground = Mock(side_effect=[None, RuntimeError("focus")] if changed else None)
            device.shell = Mock(side_effect=[RuntimeError("adb.exe exit 137: Killed"), ""] * 3)
            with self.assertRaisesRegex(RuntimeError, "focus" if changed else "exit 137"):
                device.tap(lab.PACKAGES["play"], "完成休息")
            self.assertEqual(device.shell.call_count, 2 if changed else 6)
            self.assertFalse(any(call.args[0] == "input" for call in device.shell.call_args_list))

    @patch("emulator_check.time.sleep")
    def test_android_7_taps_only_after_pulling_a_complete_control_tree(self, _sleep):
        pkg = lab.PACKAGES["domestic"]
        tree = '<hierarchy><node text="检查后台计时" enabled="true" bounds="[10,20][40,60]"/></hierarchy>'
        with tempfile.TemporaryDirectory() as tmp:
            device = lab.Lab.__new__(lab.Lab)
            device.api = 24
            device.receipts = Path(tmp)
            device.foreground = Mock()
            device.shell = Mock(return_value="")
            device.adb = Mock(side_effect=lambda action, src, dest: Path(dest).write_text(tree, encoding="utf-8"))
            device.tap(pkg, "检查后台计时")
            dump = device.shell.call_args_list[0].args[2]
            self.assertEqual(("pull", dump), device.adb.call_args.args[:2])
            self.assertEqual([("rm", "-f", dump), ("input", "tap", 25, 40)],
                             [c.args for c in device.shell.call_args_list[1:]])
            self.assertFalse(list(device.receipts.iterdir()))
            device.shell.reset_mock()
            device.adb.side_effect = RuntimeError("transport")
            with self.assertRaisesRegex(RuntimeError, "transport"):
                device.tap(pkg, "检查后台计时")
            self.assertEqual(["uiautomator", "rm"], [c.args[0] for c in device.shell.call_args_list])
            self.assertFalse(list(device.receipts.iterdir()))

    def test_avoid_taps_on_hidden_or_disabled_controls(self):
        tree = """<hierarchy>
            <node enabled="true" text="Clock" bounds="[0,0][0,0]"/>
            <node enabled="false" text="Clock" bounds="[10,15][20,40]"/>
            <node enabled="true" content-desc="Clock" bounds="[21,32][50,60]"/>
            </hierarchy>"""
        self.assertEqual([("Clock", 21, 32, 50, 60)], lab.controls(tree))

    def test_same_label_within_a_clock_button_is_one_choice_but_two_buttons_are_ambiguous(self):
        tree = """<hierarchy>
          <node text="Clock" clickable="true" enabled="true" bounds="[34,609][686,741]">
              <node text="Clock" clickable="false" enabled="true" bounds="[159,631][591,675]"/>
          </node>
        </hierarchy>"""
        self.assertEqual([("Clock", 34, 609, 686, 741)], lab.controls(tree))
        other = '<node text="Clock" clickable="true" enabled="true" bounds="[34,750][686,881]"/>'
        self.assertEqual(2, len(lab.controls(tree.replace("</hierarchy>", other + "</hierarchy>"))))

    @patch("emulator_check.time.sleep")
    def test_fixed_tabs_must_not_catch_a_tap_on_a_scrolled_profile_button(self, _sleep):
        target = "效果验证与运行诊断"
        tabs = [("仪表盘", 0, 1332, 240, 1460), ("统计", 240, 1332, 480, 1460),
                ("我的", 480, 1332, 720, 1460)]
        hidden = [(target, 36, 1324, 684, 1444), *tabs]
        visible = [(target, 36, 524, 684, 644), *tabs]
        device = Mock()
        device.controls.return_value = hidden
        with self.assertRaisesRegex(RuntimeError, "visible button"):
            lab.Lab.tap(device, "example", target)
        device.shell.assert_not_called()
        device.controls.side_effect = [hidden, hidden, visible]
        lab.Lab.tap(device, "example", target, scroll=True)
        self.assertEqual(device.shell.call_count, 2)
        self.assertEqual(device.shell.call_args_list[0].args[:2], ("input", "swipe"))
        device.shell.assert_called_with("input", "tap", 360, 584)
        device.controls.side_effect = [hidden]
        lab.Lab.tap(device, "example", "我的")
        device.shell.assert_called_with("input", "tap", 600, 1396)

    @patch("emulator_check.time.sleep")
    def test_page_title_matching_my_tab_does_not_obscure_settings(self, _sleep):
        device = Mock()
        device.controls.return_value = [
            ("我的", 34, 91, 137, 163), ("阻断设置", 34, 849, 686, 968),
            ("主导航", 0, 1335, 720, 1477), ("仪表盘", 27, 1336, 252, 1463),
            ("统计", 249, 1336, 472, 1463), ("我的", 470, 1336, 694, 1463),
        ]
        lab.Lab.tap(device, "example", "阻断设置")
        device.shell.assert_called_once_with("input", "tap", 360, 908)

    def test_only_sanitized_session_evidence_leaves_the_emulator(self):
        raw = """<map><string name="blockState">RESTING</string>
           <long name="sessionMs" value="14000"/>
           <boolean name="monitoringEnabled" value="false"/>
           <string name="restBeginRequestToken">do-not-copy</string>
           <set name="targetApps"><string>do.not.copy</string></set>
           <string name="blockedPackage">do.not.copy</string></map>"""
        self.assertEqual({"blockState": "RESTING", "sessionMs": 14000,
                          "monitoringEnabled": False, "targetAppsCount": 1}, lab.usage_snapshot(raw))

    @patch("emulator_check.time.sleep")
    def test_sample_retries_a_partial_xml_read_without_saving_the_incomplete_attempt(self, _sleep):
        device = lab.Lab.__new__(lab.Lab)
        device.identity = Mock()
        device.append = Mock()
        xml = '<map><long name="sessionMs" value="12"/><string name="private">x</string></map>'
        device.shell = Mock(side_effect=["", "<map>", xml, "123"])
        state = device.sample("domestic", "recovered")
        self.assertEqual({"sessionMs": 12, "label": "recovered", "channel": "domestic",
                          "epoch": 123}, state)
        device.append.assert_called_once_with("state", state)
        self.assertEqual(2, _sleep.call_count)

    @patch("emulator_check.time.sleep")
    def test_broken_preferences_and_transport_errors_cannot_produce_a_state(self, _sleep):
        device = lab.Lab.__new__(lab.Lab)
        device.identity = Mock()
        device.append = Mock()
        device.shell = Mock(return_value="<map>")
        with self.assertRaisesRegex(RuntimeError, "incomplete"):
            device.sample("play", "broken")
        self.assertEqual(3, device.shell.call_count)
        device.shell = Mock(side_effect=RuntimeError("transport"))
        with self.assertRaisesRegex(RuntimeError, "transport"):
            device.sample("play", "transport")
        device.shell.assert_called_once()
        device.append.assert_not_called()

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
    def test_only_idle_emulator_lock_is_accepted(self):
        with tempfile.TemporaryDirectory() as temporary:
            directory = Path(temporary)
            lock = directory / "multiinstance.lock"
            lock.touch()
            lab.check_avd_locks(directory)
            (directory / "hardware-qemu.ini.lock").touch()
            with self.assertRaisesRegex(RuntimeError, "AVD still locked"):
                lab.check_avd_locks(directory)

    def test_exact_package_uid_only(self):
        rows = "package:com.flowbreak.app.cn uid:10456\npackage:com.flowbreak.app uid:10345"
        self.assertEqual(10345, lab.package_uid(rows, lab.PACKAGES["play"]))
        self.assertEqual(10456, lab.package_uid(rows, lab.PACKAGES["domestic"]))
        for broken in ("", rows.replace("10345", "999"), rows + "\n" + rows):
            with self.assertRaises(RuntimeError):
                lab.package_uid(broken, lab.PACKAGES["play"])

    def test_uid_must_have_only_one_package_even_outside_flowbreak(self):
        pkg = lab.PACKAGES["play"]
        rows = f"package:{pkg} uid:10345"
        for unrelated in ("package:unrelated.app uid:10345", "package:com.flowbreak.app.test uid:10345"):
            with self.assertRaises(RuntimeError):
                lab.package_uid(rows + "\n" + unrelated, pkg)

    def test_distinct_uid_and_consistent_time_required_for_observation(self):
        first, last = self.evidence()
        play = dict(first, running=["play"], foreground="play")
        domestic = dict(first, running=["domestic"], foreground="domestic")
        for uids, times in (({"10345": "play", "010345": "domestic"}, (1, 2, 3, 4)),
                            (self.UID, (1, 3, 2, 4)), (self.UID, (1, 2, 3, None))):
            rows = [dict(r, uids=uids, at=t) for r, t in zip((first, play, domestic, last), times)]
            with self.assertRaises(RuntimeError):
                lab.check_network(rows)

    def test_foreground_with_missing_process_is_not_a_valid_extra_sample(self):
        first, last = self.evidence()
        play = dict(first, running=["play"], foreground="play")
        domestic = dict(first, running=["domestic"], foreground="domestic")
        for invalid in (dict(play, running=[]), dict(play, running=["play", "play"])):
            with self.assertRaises(RuntimeError):
                lab.check_network([first, play, invalid, domestic, last])

    def test_local_entry_observation_requires_the_native_launcher_on_both_channels(self):
        first, last = self.evidence()
        play = dict(first, running=["play"], foreground="play", activity="MainActivity")
        domestic = dict(first, running=["domestic"], foreground="domestic", activity="MainActivity")
        rows = [first, play, domestic, last]
        self.assertEqual(4, lab.check_network(rows, local_entry_only=True))
        for activity in ("SetupActivity", "AppPickerActivity", "HistoryActivity", "RestEntryActivity", "BlockActivity"):
            self.assertEqual(4, lab.check_network([first, play, dict(domestic, activity=activity), last],
                                                  native_flow_only=True))
        for activity in ("FlowActivity", "UnknownActivity", None):
            with self.subTest(activity=activity), self.assertRaises(RuntimeError):
                lab.check_network([first, play, dict(domestic, activity=activity), last], native_flow_only=True)
        for activity in ("FlowActivity", "LocalBreakActivity", "BlockActivity", "RestEntryActivity", None):
            with self.subTest(activity=activity), self.assertRaises(RuntimeError):
                lab.check_network([first, play, dict(domestic, activity=activity), last],
                                  local_entry_only=True)
        for item in rows:
            del item["bootCount"]
        with self.assertRaises(RuntimeError):
            lab.check_network(rows, local_entry_only=True)

    def test_network_reboot_or_counter_reset_requires_a_new_baseline(self):
        first, last = self.evidence()
        play = dict(first, running=["play"], foreground="play")
        domestic = dict(first, running=["domestic"], foreground="domestic")
        reset = copy.deepcopy(domestic)
        reset["counters"]["other"][0] = 0
        old = [dict(t) for t in (first, play, domestic, last)]
        for row in old:
            del row["bootCount"]
        self.assertEqual(4, lab.check_network(old))
        with self.assertRaises(RuntimeError):
            lab.check_network([old[0], play, domestic, last])
        for invalid in (reset, old[2], dict(domestic, bootCount=2), dict(domestic, bootCount=None)):
            with self.assertRaises(RuntimeError):
                lab.check_network([first, play, invalid, last])

    def evidence(self):
        sample = dict(source="1" * 40, api=36, bootCount=1, at=100, uids=self.UID,
                      counters=lab.network_snapshot(self.STATS, self.UID),
                      packages={"play": "trial", "domestic": "trial"},
                      apks={"play": "a" * 64, "domestic": "b" * 64}, running=[], foreground=None)
        final = copy.deepcopy(sample)
        final["counters"]["other"][2] += 200
        return sample, final

    def test_reject_mixed_network_windows_or_invalid_running_lists(self):
        first, last = self.evidence()
        play = dict(first, running=["play"], foreground="play")
        domestic = dict(first, running=["domestic"], foreground="domestic")
        for invalid in (dict(first, source=""), dict(first, source="2" * 40), dict(first, api=33),
                        dict(first, running="play"), dict(first, foreground="unknown")):
            with self.subTest(invalid=invalid), self.assertRaises(RuntimeError):
                lab.check_network([first, play, invalid, domestic, last])

    def test_distinguishes_tagged_and_untagged_data(self):
        sample, final = self.evidence()
        self.assertEqual([0, 0, 0, 0, 1], sample["counters"]["playTagged"])
        self.assertEqual([0, 0, 0, 0, 1], sample["counters"]["domestic"])
        self.assertEqual([120, 4, 64, 2, 1], sample["counters"]["other"])
        play = dict(sample, running=["play"], foreground="play")
        domestic = dict(sample, running=["domestic"], foreground="domestic")
        self.assertEqual(4, lab.check_network([sample, play, domestic, final]))
        for invalid in ([sample, final], [sample, play, final], [play, domestic, final],
                        [sample, play, dict(domestic, running=[]), final],
                        [sample, play, domestic, dict(final, apks=dict(final["apks"], play="c"*64))],
                        [sample, play, domestic, sample]):
            with self.assertRaises(RuntimeError):
                lab.check_network(invalid)

    def test_missing_control_or_bad_format_cannot_be_reported_as_zero(self):
        for raw in ("", "Permission denied", self.STATS.replace("UID tag stats:", "unknown"),
                    self.STATS.replace("rp=0", "rx=0"), self.STATS.replace("uid=1000", "uid=10345")):
            with self.assertRaises(RuntimeError):
                lab.network_snapshot(raw, self.UID)
        start, end = self.evidence()
        for samples in ([start], [start, start], [start, dict(end, uids={})], [start, dict(end, packages={})]):
            with self.assertRaises(RuntimeError):
                lab.check_network(samples)

    def test_incomplete_or_malformed_netstats_cannot_be_mistaken_for_zero(self):
        for row in ("st=1 rxBytes=10 txBytes=20", "st=1 rb=0 rp=0 tb=0 tp=1x"):
            with self.assertRaises(RuntimeError):
                lab.network_snapshot(self.STATS.replace("st=1 rb=0 rp=0 tb=0 tp=0", row), self.UID)
        for remove in ("uids", "packages"):
            start, end = self.evidence()
            start[remove] = end[remove] = {}
            with self.assertRaises(RuntimeError):
                lab.check_network([start, end])
        for malformed in ([], [0, 0, 0, 0], [0, 0, 0, 0, -1], [False, 0, 0, 0, 0]):
            start, end = self.evidence()
            end["counters"]["play"] = malformed
            with self.assertRaises(RuntimeError):
                lab.check_network([start, end])

    def test_apk_readback_never_accepts_partial_or_different_output(self):
        device = lab.Lab.__new__(lab.Lab)
        device.api = 36
        pkg = lab.PACKAGES["domestic"]
        with tempfile.TemporaryDirectory() as tmp:
            device.receipts = Path(tmp)
            expected = device.receipts / "trial.apk"
            expected.write_bytes(b"local-binary")
            device.shell = Mock(return_value="package:/data/app/example/base.apk")
            for payload, error in ((b"local-", "size"), (b"other-binary", "contents"),
                                   (b"local-binary", None)):
                def pull(command, source, dest):
                    self.assertEqual(command, "pull")
                    self.assertEqual(source, "/data/app/example/base.apk")
                    Path(dest).write_bytes(payload)

                device.adb = Mock(side_effect=pull)
                if error:
                    with self.assertRaisesRegex(RuntimeError, error):
                        device.installed_apk(pkg, expected)
                else:
                    self.assertEqual(device.installed_apk(pkg, expected), expected.read_bytes())
                device.adb.assert_called_once()
                self.assertEqual(list(device.receipts.iterdir()), [expected])

            device.api = 24
            device.bridge, device.serial = "adb", "emulator-5564"
            with patch.object(lab, "run", return_value=b"local-binary") as execute:
                self.assertEqual(device.installed_apk(pkg, expected), expected.read_bytes())
                execute.assert_called_once_with("adb", "-s", device.serial, "exec-out", "cat",
                                                "/data/app/example/base.apk")
            device.shell.return_value = "package:/unknown/base.apk"
            with self.assertRaisesRegex(RuntimeError, "Unexpected installed APK path"):
                device.installed_apk(pkg, expected)

    def test_profile_distinguishes_activity_start_from_a_slow_webview_frame(self):
        raw = ("---PROFILEDATA---\nFlags,IntendedVsync,Vsync,IssueDrawCommandsStart,SwapBuffers,FrameCompleted,\n"
               "1,100,200,400,500,1000100,\n"
               "0,148970392878,149487059524,149524407212,155462092336,155471154006,\n"
               "---PROFILEDATA---")
        self.assertEqual({"sampledFrames": 2, "maxFrameMs": 6500.8, "maxDrawToSwapMs": 5937.7},
                         lab.frame_durations(raw))

    def test_frame_duration_cannot_exceed_time_since_boot_but_real_stalls_count(self):
        header = ("Uptime: 618577 Realtime: 618577\n"
                  "Flags,IntendedVsync,IssueDrawCommandsStart,SwapBuffers,FrameCompleted,\n")
        # API 33 returned a bogus 83-hour completion timestamp after a rapid Home press.
        corrupt = "0,605575817775,607142860110,607154431609,299552494129264,\n"
        slow = "0,580000000000,580300000000,599146000000,599731000000,\n"
        self.assertEqual(dict(sampledFrames=1, maxFrameMs=19731.0, maxDrawToSwapMs=18846.0,
                              impossibleFrames=1), lab.frame_durations(header + corrupt + slow))
        self.assertIsNone(lab.frame_durations(header + corrupt)["maxFrameMs"])

    def test_incomplete_or_unavailable_frame_timings_are_not_reported_as_zero(self):
        empty = {"sampledFrames": 0, "maxFrameMs": None, "maxDrawToSwapMs": None}
        self.assertEqual(empty, lab.frame_durations("Janky frames: 3"))
        self.assertEqual(empty, lab.frame_durations(
            "Flags,IntendedVsync,FrameCompleted,\n0,100,0,\n0,100,9223372036854775807,\n"
            "0,120,1234\n0,300,x,\n0,200,150,\n"))
        self.assertEqual(dict(empty, sampledFrames=1, maxFrameMs=8.0),
                         lab.frame_durations("Flags,FrameCompleted,IntendedVsync,\n0,8000100,100,"))

    def test_performance_limits_the_event_read_and_rejects_app_crashes(self):
        device = Mock()
        device.shell.side_effect = ["TOTAL PSS: 90000", "Total frames rendered: 42"] * 4
        device.adb.side_effect = [
            "I am_crash: [0,314,com.flowbreak.app.cn,1,other]",
            "I am_crash: [0,314,com.flowbreak.app,1,error]",
            "I am_anr: [0,271,com.flowbreak.app:service,1,timeout]",
            RuntimeError("event buffer unavailable"),
        ]
        lab.Lab.performance(device, "play", "unrelated")
        device.adb.assert_called_once_with("logcat", "-b", "events", "-d", "-v", "epoch",
                                           "am_anr:V", "am_crash:V", "*:S", timeout=45)
        self.assertEqual(device.append.call_args.args[1]["anrCrashEvents"], 0)
        for label in ("crash", "anr"):
            with self.assertRaisesRegex(RuntimeError, "ANR/crash"):
                lab.Lab.performance(device, "play", label)
            self.assertEqual(device.append.call_args.args[1]["anrCrashEvents"], 1)
        with self.assertRaisesRegex(RuntimeError, "buffer unavailable"):
            lab.Lab.performance(device, "play", "truncated")
        self.assertEqual(device.append.call_count, 3)

    def test_clock_must_be_in_foreground_before_observation(self):
        device = lab.Lab.__new__(lab.Lab)
        with patch.object(device, "identity"), patch.object(device, "shell", side_effect=[
                "package:/system/Clock.apk", "Status: ok"]), patch.object(lab.time, "sleep"), \
                patch.object(device, "foreground", side_effect=RuntimeError("permission dialog")):
            with self.assertRaisesRegex(RuntimeError, "permission dialog"):
                device.clock(check_focus=True)

    def test_any_app_bytes_or_packets_in_any_sample_prevent_success(self):
        for channel in ("play", "domestic", "playTagged", "domesticTagged"):
            for counter in range(4):
                start, end = self.evidence()
                middle = copy.deepcopy(start)
                middle["counters"][channel][counter] = 1
                with self.assertRaisesRegex(RuntimeError, "traffic present"):
                    lab.check_network([start, middle, end])


if __name__ == "__main__":
    unittest.main()

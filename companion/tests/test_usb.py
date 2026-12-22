"""Recognising the tablet on the USB cable, and what to open."""

import os
import tempfile
import unittest

from . import helpers  # noqa: F401  (sets the import path)
from drawing_bridge import launcher
from drawing_bridge.settings import Settings
from drawing_bridge.usb import Device, PlugWatcher, is_whole_device, same_device

TABLET = "USB\\VID_0B05&PID_7770\\E5OKCY123456"
TABLET_DEBUGGING = "USB\\VID_0B05&PID_7772\\E5OKCY123456"
ASUS_KEYBOARD = "USB\\VID_0B05&PID_1866\\6&1A2B3C&0&5"


class IdentityTest(unittest.TestCase):
    def test_same_tablet_in_another_usb_mode(self):
        self.assertTrue(same_device(TABLET, TABLET_DEBUGGING))
        self.assertTrue(same_device(TABLET.lower(), TABLET))

    def test_other_asus_parts_do_not_count(self):
        self.assertFalse(same_device(TABLET, ASUS_KEYBOARD))
        self.assertFalse(same_device(TABLET, "USB\\VID_0B05&PID_7770\\OTHERTABLET"))

    def test_without_serial_the_socket_does_not_matter(self):
        self.assertTrue(same_device("USB\\VID_0B05&PID_7770\\6&AA&0&1", "USB\\VID_0B05&PID_7770\\6&AA&0&3"))
        self.assertFalse(same_device("USB\\VID_0B05&PID_7770\\6&AA&0&1", ASUS_KEYBOARD))

    def test_only_whole_devices(self):
        self.assertTrue(is_whole_device(TABLET))
        self.assertFalse(is_whole_device("USB\\VID_0B05&PID_7772&MI_01\\6&1&0&0001"))
        self.assertFalse(is_whole_device("USB\\ROOT_HUB30\\4&1&0"))


class PlugWatcherTest(unittest.TestCase):
    def run_looks(self, looks, wanted=TABLET):
        """looks: (seconds, plugged in?). Returns the times at which it fired."""
        watcher = PlugWatcher()
        return [t for t, there in looks
                if watcher.look([Device(TABLET, "x")] if there else [Device(ASUS_KEYBOARD, "k")], wanted, t)]

    def test_fires_once_per_plug(self):
        looks = [(t, 10 <= t < 20 or t >= 40) for t in range(0, 60, 2)]
        self.assertEqual(self.run_looks(looks), [10, 40])

    def test_already_plugged_in_at_start(self):
        self.assertEqual(self.run_looks([(t, True) for t in range(0, 20, 2)]), [])

    def test_changing_usb_mode_is_not_a_new_plug(self):
        self.assertEqual(self.run_looks([(t, t >= 4 and t not in (10, 12)) for t in range(0, 30, 2)]), [4])

    def test_waking_from_sleep_opens_nothing(self):
        looks = [(0, True), (2, True), (4, False), (3600, True), (3602, True)]
        self.assertEqual(self.run_looks(looks), [])

    def test_windows_giving_no_list_changes_nothing(self):
        watcher = PlugWatcher()
        tablet = [Device(TABLET, "x")]
        self.assertFalse(watcher.look([], TABLET, 0))
        self.assertTrue(watcher.look(tablet, TABLET, 2))
        self.assertFalse(watcher.look(None, TABLET, 4))
        self.assertTrue(watcher.present)
        self.assertFalse(watcher.look(tablet, TABLET, 6))


class ProgramTest(unittest.TestCase):
    def test_settings_keep_the_choice(self):
        with tempfile.TemporaryDirectory() as folder:
            path = os.path.join(folder, "s.json")
            s = Settings(path)
            self.assertFalse(s.open_on_plug)
            s.program = {"name": "Krita", "target": "C:\\Krita\\krita.exe", "exe": "krita.exe"}
            s.usb_tablet = {"id": TABLET, "name": "MeMO Pad 8"}
            s.open_on_plug = True
            s.save()
            again = Settings(path)
            self.assertEqual((again.program, again.usb_tablet, again.open_on_plug),
                             (s.program, s.usb_tablet, True))

    def test_bad_programs(self):
        for bad in (None, {}, {"name": "x", "target": "", "exe": ""}, {"name": 1, "target": "a", "exe": ""}):
            self.assertFalse(launcher.is_good(bad))

    def test_missing_program_is_explained(self):
        with self.assertRaisesRegex(OSError, "Choose it again"):
            launcher.open_program({"name": "Gone", "target": "/nowhere/gone.exe", "exe": ""})


if __name__ == "__main__":
    unittest.main()

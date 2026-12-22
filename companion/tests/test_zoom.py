"""Pinching on the tablet turns the PC's mouse wheel, and no key is ever left down."""

import random
import time
import unittest
from unittest import mock

from drawing_bridge import protocol as p, winapi
from drawing_bridge.injector import Injector, RecordingMouse
from drawing_bridge.settings import Settings, usual_zoom
from .helpers import Rig, split_strokes, wait


class PinchTest(unittest.TestCase):
    def setUp(self):
        self.rig = Rig()
        self.addCleanup(self.rig.close)
        self.tablet = self.rig.tablet()
        self.addCleanup(self.tablet.close)
        self.tablet.wait_for("STATE")
        self.events = self.rig.mouse.events

    def zoom(self, *scales, x=0.25, y=0.5):
        t = self.tablet
        for scale in scales:
            t.seq += 1
            t.raw(p.encode("Z", t.seq, t.ms(), "%.5f" % x, "%.5f" % y, round(scale * 10000)))

    def steps(self):
        return sum(e[1] for e in self.events if e[0] == "wheel")

    def key_is_up(self):
        keys = [e for e in self.events if e[0] == "key"]
        return bool(keys) and not keys[-1][2]

    def test_zoom_in_around_the_fingers(self):
        self.zoom(1, *[1.1] * 8)            # 2.14 times: four steps of 1.2
        self.assertTrue(wait(self.key_is_up))
        self.assertEqual(self.steps(), 4)
        self.assertEqual(self.events[0][0], "hover")
        self.assertAlmostEqual(self.events[0][1], 100 + 1280 // 4, delta=1)
        self.assertEqual(self.events[1], ("key", "ctrl", True))
        self.assertEqual([e[0] for e in self.events].count("key"), 2, "held all the time")
        self.assertEqual(split_strokes(self.events), [])

    def test_out_and_back_ends_where_it_began(self):
        self.zoom(1, *[0.95] * 30, *[1 / 0.95] * 30)
        self.assertTrue(wait(self.key_is_up))
        self.assertLessEqual(abs(self.steps()), 1)
        self.assertGreater(sum(e[0] == "wheel" for e in self.events), 10)

    def test_a_stroke_right_after_has_no_key_held(self):
        self.zoom(1, 1.5)
        self.tablet.raw(self.tablet.event("D", 0.2, 0.2) + self.tablet.event("U", 0.3, 0.3))
        self.assertTrue(wait(lambda: self.rig.bridge.injector.releases == 1))
        kinds = [e[0] if e[0] != "key" else "down" if e[2] else "up" for e in self.events]
        self.assertLess(kinds.index("up"), kinds.index("press"))

    def test_pinch_during_a_stroke_ends_the_stroke(self):
        self.tablet.raw(self.tablet.event("D", 0.2, 0.2))
        self.zoom(1, 2)
        self.assertTrue(wait(self.key_is_up))
        self.assertEqual(len(split_strokes(self.events)), 1)

    def test_key_goes_up_when_the_connection_or_drawing_stops(self):
        for stop in (self.rig.bridge.stop_drawing, self.tablet.close):
            self.zoom(1, 2)
            self.assertTrue(wait(lambda: self.steps() >= 3))
            stop()
            self.assertTrue(wait(self.key_is_up))
            self.rig.bridge.start_drawing()

    def test_does_nothing_when_stopped_or_not_begun(self):
        self.zoom(2)
        self.rig.bridge.stop_drawing()
        self.zoom(1, 2)
        time.sleep(0.2)
        self.assertEqual(self.events, [])

    def test_ways_and_speeds(self):
        profile = self.rig.settings.profile
        for way, speed, exe, key, steps in (
                ("auto", "normal", "PhotoCraft.exe", "alt", 3), ("auto", "fast", "krita.exe", None, 7),
                ("auto", "slow", "mspaint.exe", "ctrl", 2), ("alt", "normal", "krita.exe", "alt", 3)):
            profile.update(zoom=way, zoom_speed=speed)
            del self.events[:]
            with mock.patch.object(winapi, "program_at", lambda x, y: exe):
                self.zoom(1, 2)
                self.assertTrue(wait(lambda: self.steps() == steps), (exe, self.events))
            wait(self.key_is_up, 0.5)
            self.assertEqual({e[1] for e in self.events if e[0] == "key"}, {key} - {None})

    def test_settings_survive_and_nonsense_does_not(self):
        s = self.rig.settings
        s.profile.update(zoom="alt", zoom_speed="fast")
        s.save()
        self.assertEqual(Settings(s.path).profile["zoom"], "alt")
        s.profile.update(zoom="x", zoom_speed=7)
        s.save()
        again = Settings(s.path).profile
        self.assertEqual((again["zoom"], again["zoom_speed"]), ("auto", "normal"))
        self.assertEqual(usual_zoom(""), "ctrl")

    def test_damaged(self):
        for line in (b"Z 1 1 0.5 0.5", b"Z 1 1 0.5 0.5 0", b"Z 1 1 0.5 9 10000", b"Z 1 1 0.5 0.5 1.5"):
            with self.assertRaises(p.ProtocolError):
                p.parse(line)


class StuckKeyTest(unittest.TestCase):
    def test_key_is_released_even_when_windows_refuses_now_and_then(self):
        rng = random.Random(3)

        class Moody(RecordingMouse):
            def key(self, name, down):
                if rng.random() < 0.4:
                    raise OSError("refused")
                super().key(name, down)
        mouse = Moody()
        injector = Injector(mouse)
        injector.KEY_TIME = 0.01
        for _ in range(60):
            injector.wheel(rng.choice(["alt", "ctrl"]), 1)
            if rng.random() < 0.3:
                injector.down(1, 1)
                injector.up(2, 2)
            time.sleep(0.004)
        self.assertTrue(wait(lambda: not injector._key and not injector.is_held))
        held = set()
        for e in mouse.events:
            if e[0] == "key":
                (held.add if e[2] else held.discard)(e[1])
        self.assertEqual(held, set())
        injector.close()

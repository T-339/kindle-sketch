"""Parsing, stroke tracking, pacing, mapping and settings."""

import json
import os
import random
import tempfile
import threading
import time
import unittest

from .helpers import Rect, RecordingMouse, split_strokes
from drawing_bridge import mapping, protocol as p
from drawing_bridge.injector import Injector
from drawing_bridge.settings import Settings, WHOLE_SCREEN, new_profile
from drawing_bridge.tracker import StrokeTracker
from drawing_bridge.winapi import to_absolute


class Output:
    def __init__(self):
        self.events = []
        self.accept = True

    def down(self, x, y, pressure):
        if self.accept:
            self.events.append(("press", x, y))
        return self.accept

    def move(self, x, y, pressure):
        self.events.append(("drag", x, y))

    def up(self, x, y, reason):
        self.events.append(("release", reason))

    def hover(self, x, y):
        self.events.append(("hover", x, y))

    def click(self, x, y):
        self.events.append(("click", x, y))


def touch(kind, seq, stroke, x=0.5, y=0.5):
    return p.Touch(kind, seq, stroke, seq * 10, x, y, 0.5)


class ProtocolTest(unittest.TestCase):
    def test_messages(self):
        self.assertEqual(p.parse(b"D 1 2 3 0.25 1 0.5"), p.Touch("D", 1, 2, 3, 0.25, 1.0, 0.5))
        self.assertEqual(p.parse(b"C 4 2 9").kind, "C")
        self.assertEqual(p.parse(b"P 5 100 2 1\r"), p.Ping(5, 100, 2, 1))
        self.assertEqual(p.parse(b"HELLO 1 abc 1280 800 ASUS%20K011").name, "ASUS K011")

    def test_bad_messages(self):
        for line in (b"", b"D", b"D 1 1 1 0.5 0.5", b"D x 1 1 0.5 0.5 1", b"D -1 1 1 0.5 0.5 1",
                     b"D 1 1 1 nan 0.5 1", b"M 1 1 1 inf 0.5 1", b"M 1 1 1 7 0.5 1",
                     b"\xff\xfe", b"D 1_0 1 1 0.5 0.5 1", b"HELLO 1 a 0 800 x", b"0.5,0.5,down"):
            with self.assertRaises(p.ProtocolError, msg=line):
                p.parse(line)

    def test_reader_any_split(self):
        data = b"".join(b"M %d 1 1 0.5 0.5 1\n" % i for i in range(50))
        for size in (1, 2, 7, 19, 20, 21, 5000):
            reader, lines = p.LineReader(), []
            for i in range(0, len(data), size):
                lines += reader.feed(data[i:i + size])
            self.assertEqual(b"\n".join(lines) + b"\n", data)

    def test_reader_recovers_from_long_line(self):
        for size in (100, 3000):
            reader, lines = p.LineReader(), []
            data = b"x" * 2000 + b"\nBYE\n"
            for i in range(0, len(data), size):
                lines += reader.feed(data[i:i + size])
            self.assertEqual(lines, [None, b"BYE"])


class TrackerTest(unittest.TestCase):
    def setUp(self):
        self.out = Output()
        self.tracker = StrokeTracker(self.out)

    def play(self, *events):
        for event in events:
            self.tracker.touch(event)
        return [e[0] for e in self.out.events]

    def test_two_strokes(self):
        self.assertEqual(
            self.play(touch("D", 1, 1), touch("M", 2, 1), touch("U", 3, 1),
                      touch("D", 4, 2), touch("M", 5, 2), touch("U", 6, 2)),
            ["press", "drag", "release"] * 2)

    def test_lost_up_still_separates(self):
        self.play(touch("D", 1, 1), touch("M", 2, 1), touch("D", 4, 2), touch("U", 5, 2))
        self.assertEqual(len(split_strokes(self.out.events)), 2)

    def test_move_never_presses(self):
        self.assertEqual(self.play(touch("M", 1, 1), touch("M", 2, 1)), [])

    def test_stroke_is_dead_after_gap(self):
        self.assertEqual(self.play(touch("D", 1, 1), touch("M", 3, 1), touch("M", 4, 1)),
                         ["press", "release"])

    def test_duplicates_ignored(self):
        self.play(touch("D", 1, 1), touch("D", 1, 1), touch("M", 2, 1), touch("M", 2, 1),
                  touch("U", 3, 1), touch("U", 3, 1))
        self.assertEqual([e[0] for e in self.out.events], ["press", "drag", "release"])

    def test_cancel_and_mismatch(self):
        self.play(touch("D", 1, 1), touch("C", 2, 1), touch("D", 3, 2), touch("U", 4, 9))
        self.assertEqual(len(split_strokes(self.out.events)), 2)

    def test_blocked_stroke_stays_blocked(self):
        self.out.accept = False
        self.play(touch("D", 1, 1))
        self.out.accept = True
        self.assertEqual(self.play(touch("M", 2, 1), touch("U", 3, 1)), [])

    def test_random_input_keeps_order(self):
        rng = random.Random(7)
        for _ in range(300):
            out = Output()
            tracker = StrokeTracker(out)
            for _ in range(120):
                roll = rng.random()
                if roll < 0.05:
                    tracker.malformed()
                elif roll < 0.08:
                    tracker.release("test")
                elif roll < 0.10:
                    tracker.new_connection()
                else:
                    out.accept = rng.random() < 0.9
                    tracker.touch(touch(rng.choice("DMMMUC"), rng.randint(1, 60), rng.randint(1, 8)))
            tracker.release("end")
            split_strokes(out.events)


class InjectorTest(unittest.TestCase):
    def test_gap_between_strokes(self):
        times = []

        class Timed(RecordingMouse):
            def press(self, x, y):
                times.append(("press", time.perf_counter()))
                super().press(x, y)

            def release(self, x, y):
                super().release(x, y)
                times.append(("release", time.perf_counter()))
        mouse = Timed()
        injector = Injector(mouse)
        for n in range(20):
            injector.down(n, 0)
            injector.move(n, 1)
            injector.up(n, 2)
        self.assertTrue(injector.wait_idle())
        injector.close()
        self.assertEqual(len(split_strokes(mouse.events)), 20)
        gaps = [b[1] - a[1] for a, b in zip(times[1::2], times[2::2])]
        self.assertGreaterEqual(min(gaps), Injector.MIN_UP * 0.95)

    def test_abort_releases_at_once(self):
        mouse = RecordingMouse()
        injector = Injector(mouse)
        injector.down(1, 1)
        injector.wait_idle()
        for i in range(150):
            injector.move(i, i)
        injector.abort()
        self.assertFalse(injector.is_held)
        count = len(mouse.events)
        time.sleep(0.05)
        self.assertEqual(len(mouse.events), count)
        split_strokes(mouse.events)
        injector.close()

    def test_backend_failure_releases(self):
        class Bad(RecordingMouse):
            def drag(self, x, y):
                raise OSError("refused")
        mouse, errors = Bad(), []
        injector = Injector(mouse, errors.append)
        injector.down(1, 1)
        injector.move(2, 2)
        injector.move(3, 3)
        injector.up(3, 3)
        injector.wait_idle()
        self.assertEqual([e[0] for e in mouse.events], ["press", "release"])
        self.assertEqual(errors, ["refused"])
        injector.close()

    def test_release_failure_is_retried(self):
        class Flaky(RecordingMouse):
            broken = True

            def release(self, x, y):
                if self.broken:
                    raise OSError("no")
                super().release(x, y)
        mouse = Flaky()
        injector = Injector(mouse)
        injector.down(1, 1)
        injector.up(1, 1)
        injector.wait_idle()
        self.assertTrue(injector.is_held)
        mouse.broken = False
        injector.abort()
        self.assertFalse(injector.is_held)
        injector.close()

    def test_overload_thins_moves_only(self):
        gate = threading.Event()

        class Slow(RecordingMouse):
            def press(self, x, y):
                gate.wait(2)
                super().press(x, y)
        mouse = Slow()
        injector = Injector(mouse)
        for n in range(3):
            injector.down(n, 0)
            for i in range(300):
                injector.move(n, i)
            injector.up(n, 300)
        gate.set()
        injector.wait_idle(5)
        injector.close()
        strokes = split_strokes(mouse.events)
        self.assertEqual([s[-1] for s in strokes], [("release", n, 300) for n in range(3)])


class MappingTest(unittest.TestCase):
    def test_corners(self):
        target = Rect(-1920, 100, 1920, 1080)
        full = (0, 0, 1, 1)
        self.assertEqual(mapping.to_screen(0, 0, full, target), (-1920, 100))
        self.assertEqual(mapping.to_screen(1, 1, full, target), (-1, 1179))

    def test_keeps_shape(self):
        for target in (Rect(0, 0, 1920, 1080), Rect(5, 5, 600, 900), Rect(0, 0, 1280, 800)):
            l, t, r, b = mapping.active_part(1280, 800, target, True)
            used = (r - l) * 1280 / ((b - t) * 800)
            self.assertAlmostEqual(used, target.width / target.height, places=6)
            self.assertAlmostEqual(max(r - l, b - t), 1.0)
            x0, y0 = mapping.to_screen(l, t, (l, t, r, b), target)
            self.assertEqual((x0, y0), (target.left, target.top))

    def test_absolute_units_hit_every_pixel(self):
        for start, size in ((0, 1280), (0, 1920), (-1920, 4480), (0, 3840), (-1080, 7680)):
            for pixel in range(start, start + size):
                self.assertEqual(to_absolute(pixel, start, size) * size // 65536 + start, pixel)


class SettingsTest(unittest.TestCase):
    def setUp(self):
        self.folder = tempfile.TemporaryDirectory()
        self.path = os.path.join(self.folder.name, "settings.json")

    def tearDown(self):
        self.folder.cleanup()

    def test_round_trip(self):
        s = Settings(self.path)
        profile = new_profile("window")
        profile.update(rect=[10, 20, 300, 400], exe="krita.exe")
        s.profiles["Krita"] = profile
        s.current = "Krita"
        s.allowed["id"] = "ASUS"
        s.save()
        again = Settings(self.path)
        self.assertEqual((again.profile, again.allowed), (profile, {"id": "ASUS"}))

    def test_damaged_files(self):
        for content in ("{", "[]", '{"profiles": 3}', "\x00"):
            with open(self.path, "w") as f:
                f.write(content)
            self.assertEqual(Settings(self.path).current, WHOLE_SCREEN)
        with open(self.path, "w") as f:
            json.dump({"profiles": {"bad": {"kind": "area", "rect": [1, 2]}}, "current": "bad"}, f)
        self.assertEqual(Settings(self.path).current, WHOLE_SCREEN)


if __name__ == "__main__":
    unittest.main()

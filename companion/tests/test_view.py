"""The live picture, and moving the cursor without drawing."""

import random
import socket
import struct
import threading
import time
import unittest
import zlib

from .helpers import Rect, Rig, split_strokes, wait
from drawing_bridge import protocol as p
from drawing_bridge import view, winapi


class Screen:
    """A pretend PC screen of 16-bit pixels that tests can paint on."""

    def __init__(self, width=1280, height=800):
        self.width, self.height = width, height
        self.pixels = bytearray(b"\xff" * (width * height * 2))
        self.closed = 0

    def paint(self, x, y, w, h, value):
        for row in range(y, y + h):
            at = (row * self.width + x) * 2
            self.pixels[at:at + w * 2] = value * w

    def grab(self, rect, width, height):
        assert (width, height) == (self.width, self.height), (width, height)
        return bytes(self.pixels)

    def close(self):
        self.closed += 1


class Viewer:
    """What the tablet does with the picture connection."""

    def __init__(self, port, token, answer=True):
        self.socket = socket.create_connection(("127.0.0.1", port), 5)
        self.socket.sendall(b"PICTURE 1 %s\n" % token.encode())
        self.answer, self.pictures, self.pixels, self.head = answer, 0, None, None
        self.largest, self.ended = 0, False
        threading.Thread(target=self._run, daemon=True).start()

    def _exactly(self, n):
        data = b""
        while len(data) < n:
            more = self.socket.recv(n - len(data))
            if not more:
                raise EOFError
            data += more
        return data

    def _run(self):
        try:
            while True:
                head = view.HEADER.unpack(self._exactly(view.HEADER.size))
                fresh, number, w, h = head[:4]
                if fresh:
                    self.pixels = bytearray(w * h * 2)
                total = 0
                for _ in range(head[-1]):
                    x, y, pw, ph, size = view.PIECE.unpack(self._exactly(view.PIECE.size))
                    data = zlib.decompress(self._exactly(size))
                    assert len(data) == pw * ph * 2
                    total += size
                    for r in range(ph):
                        at = ((y + r) * w + x) * 2
                        self.pixels[at:at + pw * 2] = data[r * pw * 2:(r + 1) * pw * 2]
                self.largest = max(self.largest, total)
                self.head = head
                self.pictures += 1
                if self.answer:
                    self.socket.sendall(b"%d\n" % number)
        except (OSError, EOFError):
            self.ended = True

    def close(self):
        try:
            self.socket.shutdown(socket.SHUT_RDWR)
        except OSError:
            pass
        self.socket.close()


class ChangesTest(unittest.TestCase):
    def test_random_changes_always_end_up_the_same(self):
        rng = random.Random(8)
        for width, height in ((640, 400), (130, 70), (2, 33)):
            screen = Screen(width, height)
            changes, copy = view.Changes(width, height), bytearray(width * height * 2)
            for turn in range(40):
                for _ in range(rng.randrange(3)):
                    w, h = rng.randint(1, width), rng.randint(1, min(60, height))
                    screen.paint(rng.randint(0, width - w), rng.randint(0, height - h), w, h, rng.randbytes(2))
                for x, y, w, h, data in changes.find(bytes(screen.pixels), rng.randrange(height), 2000):
                    data = zlib.decompress(data)
                    for r in range(h):
                        at = ((y + r) * width + x) * 2
                        copy[at:at + w * 2] = data[r * w * 2:(r + 1) * w * 2]
            while True:
                left = changes.find(bytes(screen.pixels), 0, 2000)
                if not left:
                    break
                for x, y, w, h, data in left:
                    data = zlib.decompress(data)
                    for r in range(h):
                        at = ((y + r) * width + x) * 2
                        copy[at:at + w * 2] = data[r * w * 2:(r + 1) * w * 2]
            self.assertEqual(copy, screen.pixels)

    def test_a_small_change_is_a_small_piece_near_the_pen_first(self):
        screen = Screen()
        changes = view.Changes(1280, 800)
        changes.find(bytes(screen.pixels), budget=10 ** 9)
        self.assertEqual(changes.find(bytes(screen.pixels)), [])
        screen.paint(100, 40, 5, 5, b"\0\0")
        screen.paint(650, 710, 5, 5, b"\0\0")
        found = changes.find(bytes(screen.pixels), near=710)
        self.assertEqual([piece[:4] for piece in found], [(640, 704, 64, 32), (64, 32, 64, 32)])


class PictureTest(unittest.TestCase):
    def setUp(self):
        self.screen = Screen()
        self.rig = Rig(grabber=lambda: self.screen)
        self.addCleanup(self.rig.close)
        self.tablet = self.rig.tablet()
        self.addCleanup(self.tablet.close)
        self.token = self.tablet.wait_for("CAN").split()[1]

    def viewer(self, **options):
        v = Viewer(self.rig.bridge.server.port, options.pop("token", self.token), **options)
        self.addCleanup(v.close)
        return v

    def test_arrives_and_follows_changes(self):
        v = self.viewer()
        self.assertTrue(wait(lambda: v.pixels == self.screen.pixels))
        self.assertEqual(v.head[4:8], (0.0, 0.0, 1.0, 1.0))
        self.screen.paint(300, 300, 200, 90, b"\x12\x34")
        self.assertTrue(wait(lambda: v.pixels == self.screen.pixels))
        count = v.pictures
        time.sleep(0.5)
        self.assertEqual(v.pictures, count, "nothing is sent while nothing changes")

    def test_noisy_screen_comes_in_portions(self):
        self.screen.pixels[:] = random.Random(1).randbytes(len(self.screen.pixels))
        v = self.viewer()
        self.assertTrue(wait(lambda: v.pixels == self.screen.pixels, 6))
        self.assertGreater(v.pictures, 5)
        self.assertLess(v.largest, view.BUDGET * 1.6)

    def test_wrong_code_shows_nothing(self):
        for token in ("0" * 32, "x"):
            v = self.viewer(token=token)
            self.assertTrue(wait(lambda: v.ended))
            self.assertEqual(v.pictures, 0)
        self.assertTrue(self.rig.bridge.server.is_connected)

    def test_nothing_while_stopped_or_switched_off_or_not_allowed(self):
        v = self.viewer()
        self.assertTrue(wait(lambda: v.pictures))
        self.rig.bridge.stop_drawing()
        self.assertTrue(wait(lambda: v.head[0] == view.NOTHING), "the tablet is told to clear it")
        v.close()
        v = self.viewer()
        time.sleep(0.4)
        self.assertEqual(v.pictures, 0)
        self.rig.settings.live_picture = False
        self.rig.bridge.start_drawing()
        time.sleep(0.4)
        self.assertEqual(v.pictures, 0)
        self.rig.settings.live_picture = True
        self.assertTrue(wait(lambda: v.pictures))
        self.rig.settings.allowed.clear()
        self.assertTrue(wait(lambda: v.head[0] == view.NOTHING))
        count = v.pictures
        self.screen.paint(0, 0, 50, 50, b"\0\0")
        time.sleep(0.4)
        self.assertEqual(v.pictures, count)

    def test_ends_with_the_tablet_and_frees_the_screen(self):
        v = self.viewer()
        self.assertTrue(wait(lambda: v.pictures))
        self.tablet.close()
        self.assertTrue(wait(lambda: v.ended))
        self.assertTrue(wait(lambda: self.screen.closed == 1))

    def test_slow_tablet_gets_no_backlog_and_strokes_go_on(self):
        v = self.viewer(answer=False)
        for n in range(20):
            self.screen.paint(0, n * 10, 100, 10, b"\0\0")
            self.tablet.raw(self.tablet.event("D") + self.tablet.event("U"))
            time.sleep(0.05)
        self.assertEqual(v.pictures, view.IN_FLIGHT)
        self.assertTrue(wait(lambda: self.rig.bridge.injector.releases == 20))

    def test_says_how_far_the_pen_was(self):
        v = self.viewer()
        self.assertTrue(wait(lambda: v.pictures))
        self.tablet.raw(self.tablet.event("D"))
        time.sleep(0.03)
        line = self.tablet.event("M", 0.6, 0.6)
        self.tablet.raw(line)
        self.assertTrue(wait(lambda: v.head[-2] == int(line.split()[3])))


class MoveModeTest(unittest.TestCase):
    def setUp(self):
        self.rig = Rig()
        self.addCleanup(self.rig.close)
        self.tablet = self.rig.tablet()
        self.addCleanup(self.tablet.close)
        self.tablet.wait_for("STATE")

    def send(self, kind, *rest):
        t = self.tablet
        t.seq += 1
        t.raw(p.encode(kind, t.seq, t.ms(), *rest))

    def test_hover_never_presses_and_click_does_once(self):
        for n in range(10):
            self.send("H", "%.5f" % (n / 10), "0.50000")
        self.send("K", "0.50000", "0.50000")
        self.send("K", "0.50000", "0.50000")
        self.assertTrue(wait(lambda: self.rig.bridge.injector.releases == 2))
        events = self.rig.mouse.events
        self.assertEqual([e[0] for e in events], ["hover"] * 10 + ["press", "release"] * 2)
        self.assertEqual(events[-1][1:], events[-4][1:])
        self.assertEqual(self.rig.bridge.tracker.stats["gaps"], 0)

    def test_hold_then_let_go(self):
        self.send("H", "0.20000", "0.20000")
        self.tablet.raw(self.tablet.event("D", 0.2, 0.2) + self.tablet.event("M", 0.3, 0.3)
                        + self.tablet.event("U", 0.3, 0.3))
        self.send("H", "0.40000", "0.40000")
        self.assertTrue(wait(lambda: self.rig.mouse.events[-1:] and self.rig.mouse.events[-1][0] == "hover"
                             and len(self.rig.mouse.events) == 5))
        self.assertEqual(len(split_strokes(self.rig.mouse.events)), 1)

    def test_hover_during_a_stroke_lets_go_first(self):
        self.tablet.raw(self.tablet.event("D", 0.2, 0.2))
        self.send("H", "0.40000", "0.40000")
        self.assertTrue(wait(lambda: len(self.rig.mouse.events) == 3))
        self.assertEqual([e[0] for e in self.rig.mouse.events], ["press", "release", "hover"])

    def test_stopped_means_nothing_moves(self):
        self.send("H", "0.20000", "0.20000")
        self.assertTrue(wait(lambda: len(self.rig.mouse.events) == 1))
        self.rig.bridge.stop_drawing()
        self.send("H", "0.30000", "0.20000")
        self.send("K", "0.30000", "0.20000")
        time.sleep(0.2)
        self.assertEqual(len(self.rig.mouse.events), 1)

    def test_view_switches_what_the_surface_means(self):
        bridge = self.rig.bridge
        bridge.use_test_target(None)
        self.rig.settings.profile.update(kind="area", rect=[100, 100, 400, 250])
        bridge.profile_changed()
        self.send("K", "0.50000", "0.50000")
        self.send("V", "window")
        self.send("K", "0.50000", "0.50000")
        self.send("V", "page")
        self.send("K", "0.50000", "0.50000")
        self.assertTrue(wait(lambda: bridge.injector.releases == 3))
        presses = [e[1:] for e in self.rig.mouse.events if e[0] == "press"]
        self.assertEqual(presses[0], presses[2])
        self.assertAlmostEqual(presses[0][0], 300, delta=1)
        self.assertAlmostEqual(presses[1][0], 640, delta=1)
        self.send("V", "nonsense")
        self.assertTrue(wait(lambda: bridge.tracker.stats["malformed"] == 1))


if __name__ == "__main__":
    unittest.main()

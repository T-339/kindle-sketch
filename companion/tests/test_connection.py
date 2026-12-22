"""The whole PC side over real sockets, with a pretend tablet."""

import random
import socket
import time
import unittest

from .helpers import Rect, Rig, split_strokes, wait
from drawing_bridge import protocol as p
from drawing_bridge.selftest import draw_test_strokes
from drawing_bridge.server import STALL_SECONDS


class ConnectionTest(unittest.TestCase):
    def setUp(self):
        self.rig = Rig()
        self.addCleanup(self.rig.close)

    def connect(self, **options):
        tablet = self.rig.tablet(**options)
        self.addCleanup(tablet.close)
        self.assertTrue(tablet.wait_for("STATE"), tablet.replies)
        return tablet

    def held(self):
        return self.rig.bridge.injector.is_held

    def start_stroke(self, tablet):
        tablet.raw(tablet.event("D", 0.2, 0.2) + tablet.event("M", 0.3, 0.3))
        self.assertTrue(wait(self.held))

    def test_many_strokes_stay_separate(self):
        tablet = self.connect()
        draw_test_strokes(tablet, 60, pause=0.001)
        self.assertTrue(wait(lambda: self.rig.bridge.injector.releases == 60, 10))
        strokes = split_strokes(self.rig.mouse.events)
        self.assertEqual(len(strokes), 60)
        self.assertTrue(all(len(s) == 14 for s in strokes))
        self.assertTrue(wait(lambda: self.rig.bridge.server.tablet_counts == (60, 60)))

    def test_split_packets(self):
        tablet = self.connect()
        rng = random.Random(3)
        data = b""
        for n in range(30):
            data += tablet.event("D", 0.1, 0.1) + tablet.event("M", 0.2, 0.2) + tablet.event("U", 0.2, 0.2)
        while data:
            n = rng.randint(1, 90)
            tablet.raw(data[:n])
            data = data[n:]
        self.assertTrue(wait(lambda: self.rig.bridge.injector.releases == 30))
        self.assertEqual(len(split_strokes(self.rig.mouse.events)), 30)

    def test_disconnect_releases(self):
        tablet = self.connect()
        self.start_stroke(tablet)
        tablet.close()
        self.assertTrue(wait(lambda: not self.held()))

    def test_goodbye_releases(self):
        tablet = self.connect()
        self.start_stroke(tablet)
        tablet.raw(b"BYE\n")
        self.assertTrue(wait(lambda: not self.held()))
        self.assertTrue(tablet.wait_for("CLOSED"))

    def test_silence_releases_and_stroke_stays_dead(self):
        tablet = self.connect()
        self.start_stroke(tablet)
        self.assertTrue(wait(lambda: not self.held(), STALL_SECONDS + 1))
        tablet.raw(tablet.event("M", 0.9, 0.9) + tablet.event("U", 0.9, 0.9)
                   + tablet.event("D", 0.5, 0.5) + tablet.event("U", 0.5, 0.5))
        self.assertTrue(wait(lambda: self.rig.bridge.injector.releases == 2))
        first = split_strokes(self.rig.mouse.events)[0]
        self.assertLess(max(e[1] for e in first if e[1] is not None), 600)

    def test_held_finger_with_heartbeat_is_not_released(self):
        tablet = self.connect()
        self.start_stroke(tablet)
        end = time.monotonic() + STALL_SECONDS * 1.6
        while time.monotonic() < end:
            tablet.ping()
            time.sleep(0.2)
            self.assertTrue(self.held())

    def test_garbage_releases_then_recovers(self):
        tablet = self.connect()
        self.start_stroke(tablet)
        tablet.raw(b"\xff\x00 rubbish\n" + b"z" * 5000 + b"\n")
        self.assertTrue(wait(lambda: not self.held()))
        tablet.raw(tablet.event("D") + tablet.event("U"))
        self.assertTrue(wait(lambda: self.rig.bridge.injector.releases == 2))
        split_strokes(self.rig.mouse.events)

    def test_reconnect_replaces_stale_connection(self):
        old = self.connect()
        self.start_stroke(old)
        new = self.connect()
        self.assertFalse(self.rig.bridge.tracker.is_down)
        new.raw(new.event("D") + new.event("U"))
        self.assertTrue(wait(lambda: len(self.rig.mouse.events) >= 5))
        self.assertEqual(len(split_strokes(self.rig.mouse.events)), 2)

    def test_many_reconnects(self):
        for n in range(1, 16):
            tablet = self.connect()
            self.start_stroke(tablet)
            tablet.close()
            self.assertTrue(wait(lambda: not self.rig.bridge.server.is_connected))
            # The mouse has a thread of its own, which may be a moment behind.
            self.assertTrue(wait(lambda: not self.held()))
            self.assertEqual(len(split_strokes(self.rig.mouse.events)), n)

    def test_second_tablet_refused(self):
        self.connect()
        other = self.rig.tablet(device="other")
        self.addCleanup(other.close)
        self.assertTrue(other.wait_for("REFUSE"))
        self.assertTrue(self.rig.bridge.server.is_connected)

    def test_old_app_refused(self):
        s = socket.create_connection(("127.0.0.1", self.rig.bridge.server.port))
        s.sendall(b"0.5,0.5,1\n")
        self.assertTrue(s.recv(200).startswith(b"REFUSE"))
        s.close()
        self.assertIn("old Sketchpad", self.rig.bridge.server.last_error)

    def test_stop_releases_and_blocks(self):
        tablet = self.connect()
        self.start_stroke(tablet)
        self.rig.bridge.stop_drawing()
        self.assertFalse(self.held())
        tablet.raw(tablet.event("M") + tablet.event("U") + tablet.event("D") + tablet.event("U"))
        self.assertTrue(tablet.wait_for("STATE paused"))
        self.assertTrue(wait(lambda: self.rig.bridge.tracker.stats["blocked"] == 1))
        self.assertEqual(len(split_strokes(self.rig.mouse.events)), 1)

    def test_close_releases(self):
        self.start_stroke(self.connect())
        self.rig.bridge.close()
        self.assertFalse(self.held())
        split_strokes(self.rig.mouse.events)


class PermissionTest(unittest.TestCase):
    def test_new_tablet_must_be_allowed(self):
        rig = Rig(allow=False)
        self.addCleanup(rig.close)
        tablet = rig.tablet()
        self.addCleanup(tablet.close)
        self.assertTrue(tablet.wait_for("STATE pending"))
        tablet.raw(tablet.event("D") + tablet.event("U"))
        self.assertTrue(wait(lambda: rig.bridge.tracker.stats["blocked"] == 1))
        self.assertEqual(rig.mouse.events, [])
        rig.bridge.allow_tablet()
        self.assertTrue(tablet.wait_for("STATE drawing"))
        tablet.raw(tablet.event("D") + tablet.event("U"))
        self.assertTrue(wait(lambda: rig.bridge.injector.releases == 1))

    def test_outside_active_part_ignored(self):
        rig = Rig(target=None)
        self.addCleanup(rig.close)
        profile = rig.settings.profile
        profile.update(kind="area", rect=[0, 0, 400, 800])
        rig.bridge.profile_changed()
        tablet = rig.tablet()
        self.addCleanup(tablet.close)
        area = [float(v) for v in tablet.wait_for("AREA").split()[1:]]
        self.assertAlmostEqual((area[2] - area[0]) * 1280, 400, delta=0.1)
        tablet.raw(tablet.event("D", 0.05, 0.5) + tablet.event("U", 0.05, 0.5)
                   + tablet.event("D", 0.5, 0.5) + tablet.event("U", 0.99, 0.5))
        self.assertTrue(wait(lambda: rig.bridge.injector.releases == 1))
        self.assertEqual([e[1] for e in rig.mouse.events], [200, 399])


class DiscoveryTest(unittest.TestCase):
    def test_answers(self):
        from drawing_bridge.server import BridgeServer
        from drawing_bridge.tracker import StrokeTracker
        server = BridgeServer(StrokeTracker(None), None, "127.0.0.1", 0, 0, "My PC")
        s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
        s.settimeout(2)
        s.sendto(b"ASDB? 1\n", server._udp.getsockname())
        self.assertEqual(s.recv(200), b"ASDB! 1 %d My%%20PC\n" % server.port)
        s.close()
        server.close()


if __name__ == "__main__":
    unittest.main()

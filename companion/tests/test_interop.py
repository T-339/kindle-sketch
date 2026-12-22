"""The tablet app's own network code against the companion.

Needs compiled app classes: set SKETCHBOOK_CLASSES to their folder.
"""

import os
import random
import subprocess
import unittest
import zlib

from .helpers import Rig, split_strokes, wait
from .test_view import Screen

CLASSES = os.environ.get("SKETCHBOOK_CLASSES")
ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))


@unittest.skipUnless(CLASSES, "SKETCHBOOK_CLASSES is not set")
class InteropTest(unittest.TestCase):
    def test_app_draws_separate_strokes(self):
        screen = Screen()
        screen.pixels[:] = random.Random(5).randbytes(len(screen.pixels))
        rig = Rig(grabber=lambda: screen)
        self.addCleanup(rig.close)
        result = subprocess.run(
            ["java", "-cp", CLASSES, os.path.join(ROOT, "tools", "InteropStrokes.java"),
             str(rig.bridge.server.port), "200"], capture_output=True, text=True, timeout=60)
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertTrue(wait(lambda: not rig.bridge.server.is_connected))
        rig.bridge.injector.wait_idle()
        strokes = split_strokes(rig.mouse.events)
        self.assertEqual(len(strokes), 202)     # the click, and one cut short, come last
        for n, stroke in enumerate(strokes[:200]):
            xs = [e[1] for e in stroke]
            self.assertLess(max(xs) - min(xs), 40, "stroke %d reached into another" % n)
        self.assertEqual(rig.bridge.server.tablet_counts, (200, 200))
        self.assertIn("picture crc: %d " % zlib.crc32(screen.pixels), result.stdout)
        stats = rig.bridge.tracker.stats
        self.assertEqual((stats["gaps"], stats["duplicates"], stats["malformed"]), (0, 0, 0))
        print(result.stdout.strip())


if __name__ == "__main__":
    unittest.main()

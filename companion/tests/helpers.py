import os
import sys
import tempfile
import time

sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.abspath(__file__))))

from drawing_bridge.bridge import Bridge
from drawing_bridge.injector import RecordingMouse
from drawing_bridge.mapping import Rect
from drawing_bridge.selftest import DEVICE, FakeTablet
from drawing_bridge.settings import Settings


def split_strokes(events):
    """Cut recorded mouse events into strokes. Fails on any illegal order."""
    strokes, current = [], None
    for event in events:
        kind = event[0]
        if kind == "press":
            assert current is None, "pressed while already pressed"
            current = [event]
        elif kind == "drag":
            assert current is not None, "moved while the button was up"
            current.append(event)
        elif kind == "hover":
            assert current is None, "hovered with the button down"
        elif kind in ("wheel", "sideways", "key"):
            assert current is None, "%s during a stroke" % kind
        else:
            assert current is not None, "released twice"
            current.append(event)
            strokes.append(current)
            current = None
    assert current is None, "button left held down"
    return strokes


def wait(condition, timeout=3.0):
    end = time.monotonic() + timeout
    while time.monotonic() < end:
        if condition():
            return True
        time.sleep(0.005)
    return False


class Rig:
    """A complete bridge with a recording mouse, on free ports."""

    def __init__(self, allow=True, drawing=True, target=Rect(100, 50, 1280, 800), grabber=None):
        self.folder = tempfile.TemporaryDirectory()
        self.settings = Settings(os.path.join(self.folder.name, "settings.json"))
        if allow:
            self.settings.allowed[DEVICE] = "Self-test"
        self.mouse = RecordingMouse()
        self.bridge = Bridge(self.settings, self.mouse, grabber=grabber, host="127.0.0.1", port=0,
                             udp_port=None)
        if target:
            self.bridge.use_test_target(target)
        if drawing:
            self.bridge.start_drawing()

    def tablet(self, **options):
        return FakeTablet(self.bridge.server.port, **options)

    def close(self):
        self.bridge.close()
        self.folder.cleanup()

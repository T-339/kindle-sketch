"""Joins the parts together. No user interface in here."""

import logging
import threading

from . import mapping, winapi
from .injector import Injector, RecordingMouse
from .mapping import Rect
from .server import BridgeServer
from .tracker import StrokeTracker

log = logging.getLogger("bridge")


class Bridge:
    def __init__(self, settings, backend=None, **server_options):
        self.settings = settings
        self.drawing = False
        self.problem = ""            # why the last stroke was not drawn
        self.last_disconnect = ""
        self._override = None        # target Rect used by the self-test
        self._target = None          # Rect the current stroke is drawn into
        self._part = (0.0, 0.0, 1.0, 1.0)
        self._sent_part = None
        self._lock = threading.RLock()
        if backend is None:
            backend = winapi.WindowsMouse() if winapi.IS_WINDOWS else RecordingMouse()
        self.injector = Injector(backend, self._input_failed)
        self.tracker = StrokeTracker(self)
        try:
            self.server = BridgeServer(self.tracker, self, **server_options)
        except OSError:
            self.injector.close()
            raise

    # ----- controls used by the window -----

    def start_drawing(self):
        self.problem = ""
        self.drawing = True
        self.server.push_state()

    def stop_drawing(self, reason="stopped on the PC"):
        self.drawing = False
        self.tracker.release(reason)
        self.injector.abort()
        self.server.push_state()

    def close(self):
        self.drawing = False
        try:
            self.server.close()
        finally:
            self.tracker.release("companion closed")
            self.injector.close()

    def allow_tablet(self):
        hello = self.server.hello
        if hello:
            self.settings.allowed[hello.device] = hello.name
            self.settings.save()
            self.server.push_state()

    def use_test_target(self, rect):
        """Draw into rect whatever the profile says. None goes back to the profile."""
        self.tracker.release("target changed")
        self._override = rect
        self.server.push_state()

    def profile_changed(self):
        self.tracker.release("drawing area changed")
        self.problem = ""
        self.server.push_state()

    # ----- where to draw -----

    def find_target(self):
        """Returns (Rect or None, window handle or None, problem text)."""
        if self._override is not None:
            return self._override, None, ""
        profile = self.settings.profile
        dx, dy = profile["nudge"]
        if profile["kind"] == "screen":
            screens = winapi.monitors()
            index = profile["monitor"]
            if index >= len(screens):
                return None, None, "That monitor is not connected"
            return screens[index], None, ""
        rect = Rect(*profile["rect"]).moved(dx, dy)
        if profile["kind"] == "area":
            return rect, None, ""
        window = winapi.find_window(profile["exe"], profile["class"])
        if window is None:
            return None, None, "%s is not open" % (profile["exe"] or "The program")
        client = winapi.client_rect(window.handle)
        if client is None:
            return None, window.handle, "%s is minimised" % profile["exe"]
        visible = rect.moved(client.left, client.top).intersect(client)
        if visible.width < 10 or visible.height < 10:
            return None, window.handle, "The window is too small. Set the drawing area again."
        # Not the visible part: shrinking the target would distort the drawing.
        return rect.moved(client.left, client.top), window.handle, ""

    # ----- called by the server -----

    def is_allowed(self, hello):
        return hello is not None and hello.device in self.settings.allowed

    def state(self):
        if not self.is_allowed(self.server.hello):
            return "pending", "Press Allow on the PC"
        if not self.drawing:
            return "paused", "Press Start drawing on the PC"
        if self.problem:
            return "blocked", self.problem
        return "drawing", ""

    def area(self, hello):
        target, _, _ = self.find_target()
        if target is None:
            return (0.0, 0.0, 1.0, 1.0)
        self._sent_part = mapping.active_part(hello.width, hello.height, target,
                                              self._keep_shape())
        return self._sent_part

    def _keep_shape(self):
        return self._override is None and bool(self.settings.profile["keep_shape"])

    def connected(self, hello):
        self.last_disconnect = ""
        self.injector.presses = self.injector.releases = self.injector.errors = 0

    def disconnected(self, reason):
        self.last_disconnect = reason

    # ----- called by the tracker -----

    def down(self, x, y, pressure):
        hello = self.server.hello
        if not self.drawing or not self.is_allowed(hello):
            return False
        target, handle, problem = self.find_target()
        if not problem:
            part = mapping.active_part(hello.width, hello.height, target, self._keep_shape())
            if part != self._sent_part:
                self.server.push_state()     # the window was resized
            if not mapping.inside(x, y, part):
                return False
            px, py = mapping.to_screen(x, y, part, target)
            if handle is not None and not winapi.owns_point(handle, px, py):
                problem = "Another window is in front of the drawing"
        if problem != self.problem:
            self.problem = problem
            if problem:
                log.warning("Not drawing: %s", problem)
            self.server.push_state()
        if problem:
            return False
        self._target, self._part = target, part
        self.injector.down(px, py)
        return True

    def move(self, x, y, pressure):
        self.injector.move(*mapping.to_screen(x, y, self._part, self._target))

    def up(self, x, y, reason):
        if reason != "up":
            log.info("Stroke ended early: %s", reason)
        if x is None:
            self.injector.up()
        else:
            self.injector.up(*mapping.to_screen(x, y, self._part, self._target))

    def _input_failed(self, message):
        log.error("Input error: %s", message)
        self.problem = message
        # Runs on the injector thread, which must not wait for the tracker.
        threading.Thread(target=self._after_failure, daemon=True).start()

    def _after_failure(self):
        self.tracker.release("Windows refused the input")
        self.server.push_state()

    def report(self):
        """Numbers that show in which link of the chain a stroke went wrong."""
        s = self.tracker.stats
        started, ended = self.server.tablet_counts
        return [
            ("Tablet: strokes started", started),
            ("Tablet: strokes ended", ended),
            ("PC received: finger down", s["downs"]),
            ("PC received: finger up", s["ups"]),
            ("PC received: cancelled", s["cancels"]),
            ("PC received: moves", s["moves"]),
            ("Mouse pressed", self.injector.presses),
            ("Mouse released", self.injector.releases),
            ("Strokes not drawn (paused, outside, covered)", s["blocked"]),
            ("Releases forced by a fault", s["forced_releases"]),
            ("Missing messages", s["gaps"]),
            ("Repeated messages", s["duplicates"]),
            ("Damaged messages", s["malformed"]),
            ("Windows input errors", self.injector.errors),
        ]

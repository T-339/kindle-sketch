"""Joins the parts together. No user interface in here."""

import logging
import math
import threading
import time

from . import mapping, winapi
from .injector import Injector, RecordingMouse
from .mapping import Rect
from .server import BridgeServer
from .settings import ZOOM_KEYS, ZOOM_SPEEDS, usual_drag, usual_zoom
from .tracker import StrokeTracker

log = logging.getLogger("bridge")

USUAL_TABLET = (1196, 800)      # until one has connected
SCROLL_STEP = 50                # pixels that programs usually move for one step of the wheel
NOT_MARKED = "No drawing area marked yet"


class Bridge:
    def __init__(self, settings, backend=None, grabber=None, **server_options):
        self.settings = settings
        self.drawing = False
        self.problem = ""            # why the last stroke was not drawn
        self.last_disconnect = ""
        self.showing = "page"        # what the tablet looks at: the page or the whole window
        self._new_grabber = grabber or (winapi.ScreenGrabber if winapi.IS_WINDOWS else None)
        self.pictures, self.picture_cost = 0, (0.0, 0)
        self._override = None        # target Rect used by the self-test
        self._target = None          # Rect the current stroke is drawn into
        self._part = (0.0, 0.0, 1.0, 1.0)
        self._sent_part = None
        self._tablet = USUAL_TABLET
        self._hover_at, self._hover_aim = -1.0, None
        self._zoom_key, self._zoom_sum = None, 0.0
        self.zoom_steps = self.pans = 0
        self._pan_from = None        # where the wheel has brought the page; None: middle button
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
        self._hover_at = -1.0
        self._override = rect
        self.server.push_state()

    def profile_changed(self):
        self.tracker.release("drawing area changed")
        self._hover_at = -1.0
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
        rect = Rect(*profile["rect"])
        if profile["kind"] == "area":
            return self._filling(rect, profile).moved(dx, dy), None, ""
        window = winapi.find_window(profile["exe"], profile["class"])
        if window is None:
            return None, None, "%s is not open" % (profile["exe"] or "The program")
        client = winapi.client_rect(window.handle)
        if client is None:
            return None, window.handle, "%s is minimised" % profile["exe"]
        if profile["fill"]:
            rect = mapping.between_edges(client, rect, profile["client"])
            if rect.width < 40 or rect.height < 40:
                return None, window.handle, "The window is too small. Make it larger."
            return self._filling(rect, profile).moved(dx, dy), window.handle, ""
        rect = rect.moved(dx, dy)
        visible = rect.moved(client.left, client.top).intersect(client)
        if visible.width < 10 or visible.height < 10:
            return None, window.handle, "The window is too small. Set the drawing area again."
        # Not the visible part: shrinking the target would distort the drawing.
        return rect.moved(client.left, client.top), window.handle, ""

    @property
    def tablet_ratio(self):
        return self._tablet[0] / self._tablet[1]

    def _filling(self, rect, profile):
        """The part of a marked area that fills the tablet."""
        if not profile["fill"] or not profile["keep_shape"]:
            return rect
        return mapping.fitted(rect, self.tablet_ratio)

    def fit_window(self):
        """Makes the program's window narrower or lower, so that the space for the page
        has the tablet's shape and the tablet shows exactly what the window shows."""
        profile = self.settings.profile
        if not (self.settings.fit_window and profile["kind"] == "window" and profile["fill"]
                and profile["keep_shape"]):
            return
        window = winapi.find_window(profile["exe"], profile["class"])
        if window is None or winapi.client_rect(window.handle) is None:
            return
        for attempt in range(2):        # leaving full size can change more than the size
            client = winapi.client_rect(window.handle)
            space = mapping.between_edges(client, Rect(*profile["rect"]), profile["client"])
            if space.width < 40 or space.height < 40:
                return
            wanted = mapping.fitted(space, self.tablet_ratio)
            narrower, lower = space.width - wanted.width, space.height - wanted.height
            if narrower <= 2 and lower <= 2:
                return
            if winapi.unmaximise(window.handle):
                continue
            winapi.resize_client(window.handle, client.width - narrower, client.height - lower)
            return

    def find_window_target(self):
        """Like find_target(), but the whole program with its menus and tools."""
        if self._override is not None:
            return self.find_target()
        profile = self.settings.profile
        if profile["kind"] != "window":
            page, handle, problem = self.find_target()
            if page is None or profile["kind"] == "screen":
                return page, handle, problem
            return max(winapi.monitors(), key=lambda m: m.intersect(page).width
                       * m.intersect(page).height), None, ""
        window = winapi.find_window(profile["exe"], profile["class"])
        if window is None:
            return None, None, "%s is not open" % (profile["exe"] or "The program")
        bounds = winapi.program_bounds(window.handle)
        if bounds is None:
            return None, window.handle, "%s is minimised" % profile["exe"]
        return bounds, window.handle, ""

    def _aim(self):
        """What the tablet's surface stands for now."""
        return self.find_target() if self.showing == "page" else self.find_window_target()

    # ----- called by the server -----

    def show(self, what):
        self.showing = what
        self.problem = ""
        self._hover_at = -1.0

    def view(self):
        """What the live picture should show; see view.stream()."""
        hello = self.server.hello
        if (not self.drawing or not self.settings.live_picture or self._new_grabber is None
                or not self.is_allowed(hello)):
            return None
        target, _, _ = self._aim()
        if target is None:
            return None
        part = mapping.active_part(hello.width, hello.height, target, self._keep_shape())
        # Never larger than the original: enlarging is left to the tablet.
        width = min(target.width, round((part[2] - part[0]) * hello.width)) & ~1
        height = min(target.height, round((part[3] - part[1]) * hello.height))
        return (target, part, (width, height)) if width >= 2 and height >= 2 else None

    def new_grabber(self):
        return self._new_grabber()

    def cursor(self):
        return winapi.cursor_position()

    def picture_sent(self, copying, size):
        self.pictures += 1
        self.picture_cost = (copying, size)

    def touch_ms(self):
        return self.tracker.last_ms

    def is_allowed(self, hello):
        return hello is not None and hello.device in self.settings.allowed

    def state(self):
        if not self.is_allowed(self.server.hello):
            return "pending", "Press Allow on the PC"
        if not self.drawing:
            return "paused", "Press Start drawing on the PC"
        if self.problem:
            return "blocked", self.problem
        if (self._override is None and self.showing == "page"
                and self.settings.profile["kind"] == "screen"):
            return "drawing", NOT_MARKED
        return "drawing", ""

    def area(self, hello):
        target, _, _ = self._aim()
        if target is None:
            return (0.0, 0.0, 1.0, 1.0)
        self._sent_part = mapping.active_part(hello.width, hello.height, target,
                                              self._keep_shape())
        return self._sent_part

    def _keep_shape(self):
        if self.showing == "window":
            return True
        return self._override is None and bool(self.settings.profile["keep_shape"])

    def connected(self, hello):
        self.last_disconnect = ""
        self._tablet = (hello.width, hello.height)
        self.showing = "page"
        self.pictures, self.picture_cost = 0, (0.0, 0)
        self._zoom_key, self.zoom_steps, self.pans = None, 0, 0
        self.injector.presses = self.injector.releases = self.injector.errors = 0

    def disconnected(self, reason):
        self.last_disconnect = reason

    # ----- called by the tracker -----

    def down(self, x, y, pressure):
        spot = self._locate(x, y)
        if spot is None:
            return False
        px, py, self._part, self._target = spot
        self.injector.down(px, py)
        return True

    def click(self, x, y):
        spot = self._locate(x, y)
        if spot is not None:
            self.injector.down(*spot[:2])
            self.injector.up(*spot[:2])

    def zoom(self, x, y, scale):
        """Two fingers on the tablet, turned into steps of the mouse wheel."""
        if scale == 1:                  # the start of a pinch
            self._zoom_key, self._zoom_sum = None, 0.0
            spot = self._locate(x, y)
            if spot is not None:
                self.injector.hover(*spot[:2])      # programs zoom around the cursor
                way = self.settings.profile["zoom"]
                if way == "auto":
                    way = usual_zoom(winapi.program_at(*spot[:2]))
                self._zoom_key = ZOOM_KEYS[way]
        elif self._zoom_key is not None and self.drawing:
            self._zoom_sum += math.log(scale)
            step = math.log(ZOOM_SPEEDS[self.settings.profile["zoom_speed"]])
            steps = int(self._zoom_sum / step + math.copysign(1e-6, self._zoom_sum))
            if steps:
                self._zoom_sum -= steps * step
                self.zoom_steps += abs(steps)
                self.injector.wheel(self._zoom_key, steps)

    def pan_start(self, x, y):
        """Two fingers take hold of the page."""
        spot = self._locate(x, y)
        if spot is None:
            return False
        px, py, self._part, self._target = spot
        way = self.settings.profile["drag"]
        if way == "auto":
            way = usual_drag(winapi.program_at(px, py))
        self.pans += 1
        if way == "middle":
            self._pan_from = None
            self.injector.grab(px, py)
        else:
            self._pan_from = [px, py]
            self.injector.hover(px, py)
        return True

    def pan_move(self, x, y):
        px, py = mapping.to_screen(x, y, self._part, self._target)
        if self._pan_from is None:
            self.injector.move(px, py)
            return
        right = int((px - self._pan_from[0]) / SCROLL_STEP)
        down = int((py - self._pan_from[1]) / SCROLL_STEP)
        if right or down:
            self._pan_from[0] += right * SCROLL_STEP
            self._pan_from[1] += down * SCROLL_STEP
            self.injector.scroll(-right, down)      # the page follows the fingers

    def pan_end(self):
        if self._pan_from is None:
            self.injector.up()

    def hover(self, x, y):
        now = time.monotonic()
        if now - self._hover_at > 0.3:          # finding the window for every step is slow
            self._hover_aim, self._hover_at = self._locate(x, y, press=False), now
        if self._hover_aim is not None and self.drawing:
            _, _, part, target = self._hover_aim
            self.injector.hover(*mapping.to_screen(x, y, part, target))

    def _locate(self, x, y, press=True):
        """Where a touch lands: (x, y, part, target), or None if it must do nothing."""
        hello = self.server.hello
        if not self.drawing or not self.is_allowed(hello):
            return None
        target, handle, problem = self._aim()
        if not problem:
            part = mapping.active_part(hello.width, hello.height, target, self._keep_shape())
            if part != self._sent_part:
                self.server.push_state()     # the window was resized
            if not mapping.inside(x, y, part) and press:
                return None
            px, py = mapping.to_screen(x, y, part, target)
            if press and handle is not None and not winapi.owns_point(handle, px, py):
                problem = "Another window is in front of the drawing"
        if problem != self.problem:
            self.problem = problem
            if problem:
                log.warning("Not drawing: %s", problem)
            self.server.push_state()
        return None if problem else (px, py, part, target)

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
            ("Clicks in Move mode", s["clicks"]),
            ("Pinch: steps of the mouse wheel", self.zoom_steps),
            ("Page moved with two fingers", self.pans),
            ("Mouse pressed", self.injector.presses),
            ("Mouse released", self.injector.releases),
            ("Strokes not drawn (paused, outside, covered)", s["blocked"]),
            ("Releases forced by a fault", s["forced_releases"]),
            ("Missing messages", s["gaps"]),
            ("Repeated messages", s["duplicates"]),
            ("Damaged messages", s["malformed"]),
            ("Windows input errors", self.injector.errors),
            ("Live pictures sent", self.pictures),
            ("Last picture: time to copy the screen", "%.0f ms" % (self.picture_cost[0] * 1000)),
            ("Last picture: size", "%.1f KB" % (self.picture_cost[1] / 1024)),
        ]

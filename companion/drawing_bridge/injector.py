"""Plays strokes into Windows from one thread, and never leaves a button held."""

import threading
import time
from collections import deque


class Injector:
    """Feeds a mouse backend: press(x, y), drag(x, y), release(x, y or None), hover(x, y),
    wheel(steps, sideways) and key(name, down). press() has an option for the middle button.

    MIN_UP keeps the button up for a moment between strokes. Two strokes can
    arrive in one network packet; without the pause a program that samples the
    button rather than reading every event would see one long stroke.
    """

    MIN_UP = 0.012
    MOVE_GAP = 0.001
    CATCH_UP = 12
    MAX_BACKLOG = 200
    KEY_TIME = 0.3      # programs glide after a wheel step, and the key must be down for that

    def __init__(self, backend, on_error=None, clock=time.perf_counter, sleep=time.sleep):
        self._backend = backend
        self._on_error = on_error or (lambda message: None)
        self._clock = clock
        self._sleep = sleep
        self._queue = deque()
        self._wake = threading.Condition()
        self._device = threading.RLock()   # held while touching the real mouse
        self._generation = 0
        self._held = False
        self._grabbing = False     # held is the middle button
        self._key = ""             # key held for the wheel
        self._key_until = 0.0
        self._released_at = -1.0
        self._running = True
        self.presses = 0
        self.releases = 0
        self.errors = 0
        self._thread = threading.Thread(target=self._run, name="injector", daemon=True)
        self._thread.start()

    @property
    def is_held(self):
        return self._held

    def down(self, x, y):
        self._put(("down", x, y))

    def move(self, x, y):
        self._put(("move", x, y))

    def up(self, x=None, y=None):
        self._put(("up", x, y))

    def hover(self, x, y):
        """Move the cursor without a button."""
        self._put(("hover", x, y))

    def grab(self, x, y):
        """Press the middle button. move() and up() work as in a stroke."""
        self._put(("grab", x, y))

    def scroll(self, right, up):
        self._put(("scroll", right, up))

    def wheel(self, key, steps):
        """Turn the wheel where the cursor is, with "ctrl", "alt" or no key ("") held."""
        self._put(("wheel", key, steps))

    def _put(self, action):
        with self._wake:
            if (action[0] in ("move", "hover") and len(self._queue) >= self.MAX_BACKLOG
                    and self._queue[-1][0] == action[0]):
                self._queue[-1] = action   # falling behind: thin out moves only
            else:
                self._queue.append(action)
            self._wake.notify()

    def abort(self):
        """Forget everything waiting and release the button before returning."""
        with self._wake:
            self._queue.clear()
            self._generation += 1
        with self._device:
            self._release(None, None)
            self._release_key()

    def close(self):
        with self._wake:
            self._running = False
            self._wake.notify()
        self.abort()
        if threading.current_thread() is not self._thread:
            self._thread.join(1.0)
        self.abort()

    def wait_idle(self, timeout=2.0):
        end = time.monotonic() + timeout
        while time.monotonic() < end:
            with self._wake:
                empty = not self._queue
            if empty:
                with self._device:
                    if not self._queue:
                        return True
            time.sleep(0.002)
        return False

    def _run(self):
        while True:
            with self._wake:
                while self._running and not self._queue:
                    left = self._key_until - self._clock() if self._key else None
                    if left is not None and left <= 0:
                        break
                    self._wake.wait(left)
                if not self._running:
                    return
                generation = self._generation
                action = self._queue[0] if self._queue else None
            if action is None:
                with self._device:
                    self._release_key()
                continue
            if action[0] in ("down", "grab"):
                pause = self._released_at + self.MIN_UP - self._clock()
                if pause > 0:
                    self._sleep(pause)
            with self._device:
                with self._wake:
                    if generation != self._generation or not self._queue:
                        continue
                    action = self._queue.popleft()
                try:
                    self._play(*action)
                except Exception as error:   # any failure must end in a release
                    self.errors += 1
                    self._release(None, None)
                    self._release_key()
                    self._on_error(str(error))
            # Spread out moves that arrived together, but never fall behind for it.
            if action[0] == "move" and len(self._queue) < self.CATCH_UP:
                self._sleep(self.MOVE_GAP)

    def _play(self, kind, x, y):
        if kind == "wheel":
            if not self._held:
                self._turn(x, y)
            return
        if kind != "hover":
            self._release_key()   # a stroke with Alt or Ctrl held means something else
        if kind in ("down", "grab"):
            if self._held:
                self._release(None, None)
            self._held = True      # set first: if press() half-fails we still release
            self._grabbing = kind == "grab"
            if self._grabbing:
                self._backend.press(x, y, middle=True)
            else:
                self._backend.press(x, y)
                self.presses += 1
        elif kind == "scroll":
            for steps, sideways in ((x, True), (y, False)):
                for _ in range(0 if self._held else abs(steps)):
                    self._backend.wheel(1 if steps > 0 else -1, sideways)
        elif kind == "move":
            if self._held:
                self._backend.drag(x, y)
        elif kind == "hover":
            if not self._held:
                self._backend.hover(x, y)
        else:
            self._release(x, y)

    def _turn(self, key, steps):
        if key != self._key:
            self._release_key()
        if key and not self._key:
            self._key = key       # set first, like _held
            self._backend.key(key, True)
        self._key_until = self._clock() + self.KEY_TIME
        for _ in range(abs(steps)):     # one by one: some programs only look at the direction
            self._backend.wheel(1 if steps > 0 else -1)

    def _release_key(self):
        if not self._key:
            return
        for attempt in range(2):
            try:
                self._backend.key(self._key, False)
                self._key = ""
                return
            except Exception as error:
                self.errors += 1
                problem = "Could not release the %s key: %s" % (self._key, error)
        self._key_until = self._clock() + self.KEY_TIME       # try again a little later
        self._on_error(problem)

    def _release(self, x, y):
        if not self._held:
            return
        try:
            self._backend.release(x, y)
        except Exception as error:
            self.errors += 1
            self._on_error("Could not release the mouse button: %s" % error)
            try:
                self._backend.release(None, None)
            except Exception:
                return             # still held: the next abort() tries again
        self._held = False
        self._released_at = self._clock()
        self.releases += not self._grabbing


class RecordingMouse:
    """Backend for tests and for computers that are not running Windows."""

    def __init__(self):
        self.events = []

    def press(self, x, y, middle=False):
        self.events.append(("press", x, y) + (("middle",) if middle else ()))

    def drag(self, x, y):
        self.events.append(("drag", x, y))

    def release(self, x, y):
        self.events.append(("release", x, y))

    def hover(self, x, y):
        self.events.append(("hover", x, y))

    def wheel(self, steps, sideways=False):
        self.events.append(("sideways" if sideways else "wheel", steps))

    def key(self, name, down):
        self.events.append(("key", name, down))

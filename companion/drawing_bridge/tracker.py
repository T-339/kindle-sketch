"""Turns the tablet's messages into clean, separate strokes."""

import threading
from collections import Counter


class StrokeTracker:
    """Owns the question "is a stroke in progress?".

    The output needs down(x, y, pressure) -> bool, move(x, y, pressure) and
    up(x, y, reason). x and y may be None in up() when no position is known.
    It is guaranteed to see DOWN, MOVE*, UP and nothing else, whatever arrives.
    hover(x, y), click(x, y) and zoom(x, y, scale) only ever come between strokes.
    So does pan_start(x, y) -> bool, pan_move(x, y)*, pan_end(); it always gets its end.
    """

    def __init__(self, output):
        self._output = output
        self._lock = threading.RLock()
        self._active = None      # stroke id with the button held
        self._panning = False
        self._last_seq = 0
        self._last_stroke = -1   # highest stroke id seen in a D
        self.last_ms = 0         # tablet's time stamp of the newest touch
        self.stats = Counter()

    @property
    def is_down(self):
        return self._active is not None

    def new_connection(self):
        with self._lock:
            self.release("new connection")
            self._last_seq = 0
            self._last_stroke = -1
            self.last_ms = 0
            self.stats.clear()

    def release(self, reason, x=None, y=None):
        """Let go of the button if it is held. Safe to call at any time."""
        with self._lock:
            if self._panning:
                self._panning = False
                self._output.pan_end()
                return True
            if self._active is None:
                return False
            self._active = None
            self.stats["released"] += 1
            if reason != "up":
                self.stats["forced_releases"] += 1
            self._output.up(x, y, reason)
            return True

    def malformed(self):
        with self._lock:
            self.stats["malformed"] += 1
            # The damaged line may have been a touch-up, and it used up a
            # sequence number that cannot be read.
            self.release("damaged message")

    def sequence(self, seq):
        """Check message order. Returns False if the message must be ignored."""
        with self._lock:
            if seq <= self._last_seq:
                self.stats["duplicates"] += 1
                return False
            if seq != self._last_seq + 1:
                self.stats["gaps"] += 1
                self.release("missing message")
            self._last_seq = seq
            return True

    def touch(self, event):
        with self._lock:
            if not self.sequence(event.seq):
                return
            if event.kind in "HK":
                self.release("the pen was lifted without a word")
                if event.kind == "H":
                    self._output.hover(event.x, event.y)
                else:
                    self.stats["clicks"] += 1
                    self._output.click(event.x, event.y)
            elif event.kind == "D":
                self._down(event)
            elif event.kind == "M":
                if event.stroke == self._active:
                    self.stats["moves"] += 1
                    self._output.move(event.x, event.y, event.pressure)
                else:
                    self.stats["ignored_moves"] += 1
            elif event.kind == "U":
                self.stats["ups"] += 1
                if event.stroke == self._active:
                    self.release("up", event.x, event.y)
                else:
                    self.release("stroke mismatch")
            else:
                self.stats["cancels"] += 1
                self.release("cancelled on tablet")
            self.last_ms = event.ms

    def zoom(self, event):
        with self._lock:
            if self.sequence(event.seq):
                self.release("two fingers")
                self._output.zoom(event.x, event.y, event.scale)
                self.last_ms = event.ms

    def pan(self, event):
        with self._lock:
            if not self.sequence(event.seq):
                return
            if event.phase == "start":
                self.release("two fingers")
                self._panning = self._output.pan_start(event.x, event.y)
            elif self._panning:
                self._output.pan_move(event.x, event.y)
                if event.phase == "end":
                    self.release("up")
            self.last_ms = event.ms

    def _down(self, event):
        self.stats["downs"] += 1
        self.release("new stroke before the last one ended")
        if event.stroke <= self._last_stroke:
            self.stats["duplicates"] += 1
            return
        self._last_stroke = event.stroke
        if self._output.down(event.x, event.y, event.pressure):
            self._active = event.stroke
            self.stats["pressed"] += 1
        else:
            self.stats["blocked"] += 1

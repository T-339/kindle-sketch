"""Sends the tablet a live picture of the drawing area.

It runs on a connection of its own, so that a busy picture cannot hold up the
strokes. See "The picture" in docs/PROTOCOL.md.
"""

import select
import struct
import time
import zlib
from collections import deque

STRIP, TILE = 32, 64        # pixels: height of a strip, and what its changed part is rounded to
FRESH, NOTHING = 1, 2       # first byte: forget the old picture / there is no picture now
IN_FLIGHT = 2               # pictures on their way; more would only add delay
BUDGET = 180_000            # bytes per picture; the rest follows in the next one
FAST, SLOW = 1 / 30, 0.2    # seconds between looks while something happens / while idle
PAINT_TIME = 0.08           # what a drawing program may take to show a stroke
PATIENCE = 10.0             # seconds without an answer before giving up
HEADER = struct.Struct(">BIHH4fhhqH")
PIECE = struct.Struct(">HHHHI")
OPPOSITE = bytes(255 - n for n in range(256))


class Changes:
    """Finds what differs from what the tablet already has. Pixels are 2 bytes each."""

    def __init__(self, width, height):
        self.width, self.height = width, height
        self._sent = None

    def find(self, pixels, near=0, budget=BUDGET):
        """Returns [(x, y, w, h, compressed)], nearest to the given row first."""
        stride = self.width * 2
        first = self._sent is None
        if first:
            self._sent = bytearray(len(pixels))
        sent, pieces, size = self._sent, [], 0
        strips = sorted(range(0, self.height, STRIP), key=lambda y: abs(y + STRIP // 2 - near))
        for y in strips:
            rows = range(y * stride, min(self.height, y + STRIP) * stride, stride)
            start, end = rows[0], rows[-1] + stride
            if first:
                left, right = 0, self.width
            elif pixels[start:end] == sent[start:end]:
                continue
            else:
                left, right = self._extent(pixels, sent, rows)
            if size > budget:
                # Marked as different from anything, so that it is sent next time.
                if first:
                    sent[start:end] = pixels[start:end].translate(OPPOSITE)
                continue
            a, b = left * 2, right * 2
            data = zlib.compress(b"".join([pixels[r + a:r + b] for r in rows]), 1)
            for r in rows:
                sent[r + a:r + b] = pixels[r + a:r + b]
            pieces.append((left, y, right - left, len(rows), data))
            size += len(data)
        return pieces

    def _extent(self, pixels, sent, rows):
        """The columns of a strip that changed, widened to whole tiles."""
        stride, step = self.width * 2, TILE * 2

        def differs(a):
            b = min(stride, a + step)
            return any(pixels[r + a:r + b] != sent[r + a:r + b] for r in rows)
        columns = range(0, stride, step)
        left = next(a for a in columns if differs(a))
        right = next(a for a in reversed(columns) if differs(a))
        return left // 2, min(self.width, right // 2 + TILE)


def stream(connection, owner, alive, clock=time.monotonic):
    """Send pictures until alive() is false or the tablet is gone.

    owner.view() -> (target Rect, part of the tablet, (width, height)) or None
    owner.new_grabber() -> grab(rect, width, height) -> bytes or None, close()
    owner.cursor() -> (x, y) on the PC screen or None
    owner.showing        changes when the tablet wants another view
    owner.picture_sent(seconds to copy the screen, bytes)
    owner.touch_ms() -> time stamp of the newest touch that was carried out
    """
    connection.settimeout(PATIENCE)
    grabber = owner.new_grabber()
    changes = source = shown = showing = None
    number = waiting = 0
    touches = deque([(clock(), 0)], maxlen=64)
    checked = active = answered = clock()
    checked -= 1
    pause, unread = 0.0, b""
    try:
        while alive():
            readable, _, _ = select.select([connection], [], [], pause)
            if readable:
                data = connection.recv(4096)
                if not data:
                    return "closed by the tablet"
                unread = (unread + data)[-4096:]
                answers = unread.count(b"\n")
                unread = unread[unread.rfind(b"\n") + 1:]
                waiting = max(0, waiting - answers)
                answered = clock()
            now = clock()
            if waiting >= IN_FLIGHT:
                if now - answered > PATIENCE:
                    return "the tablet stopped answering"
                pause = 0.25
                continue
            began = now
            if now - checked > 0.2 or showing != owner.showing:    # finding windows takes a while
                checked, showing = now, owner.showing
                fresh = owner.view()
                if fresh != source:
                    source, changes = fresh, None
            if source is None:
                if shown is not None:
                    shown = None
                    number += 1
                    waiting += 1
                    connection.sendall(HEADER.pack(NOTHING, number, 0, 0, 0, 0, 1, 1, -1, -1, 0, 0))
                pause = SLOW
                continue
            target, part, (width, height) = source
            ms = owner.touch_ms()
            if ms != touches[-1][1]:
                touches.append((now, ms))
                active = now
            pixels = grabber.grab(target, width, height)
            copying = clock() - began
            if pixels is None:                              # locked screen, for example
                pause = SLOW
                continue
            cursor = _in_picture(owner.cursor(), target, width, height)
            new = changes is None
            if new:
                changes = Changes(width, height)
            pieces = changes.find(pixels, cursor[1] if cursor[1] >= 0 else 0)
            drawn = max((m for t, m in touches if t <= began - PAINT_TIME), default=touches[0][1])
            if pieces or (cursor, drawn) != shown:
                number += 1
                shown = (cursor, drawn)
                head = HEADER.pack(FRESH if new else 0, number, width, height, *part, *cursor, drawn, len(pieces))
                body = [PIECE.pack(x, y, w, h, len(data)) + data for x, y, w, h, data in pieces]
                if waiting == 0:
                    answered = now
                message = head + b"".join(body)
                connection.sendall(message)
                owner.picture_sent(copying, len(message))
                waiting += 1
                active = now
            rhythm = FAST if now - active < 2 else SLOW
            pause = max(0.0, began + rhythm - clock())
        return "finished"
    finally:
        grabber.close()


def _in_picture(position, target, width, height):
    if position is None or not target.contains(*position):
        return -1, -1
    return ((position[0] - target.left) * width // target.width,
            (position[1] - target.top) * height // target.height)

"""Wire format shared with the tablet. See docs/PROTOCOL.md."""

import math
from collections import namedtuple
from urllib.parse import quote, unquote

VERSION = 1
TCP_PORT = 50515
UDP_PORT = 50516
MAX_LINE = 512

Hello = namedtuple("Hello", "version device width height name")
Touch = namedtuple("Touch", "kind seq stroke ms x y pressure")
Ping = namedtuple("Ping", "seq ms started ended")
Bye = namedtuple("Bye", "")
Show = namedtuple("Show", "seq ms what")          # which part of the PC the tablet looks at
Zoom = namedtuple("Zoom", "seq ms x y scale")      # two fingers; scale 1 begins a new pinch
Pan = namedtuple("Pan", "seq ms x y phase")         # two fingers that move together
Picture = namedtuple("Picture", "version token")   # first line of the picture connection


class ProtocolError(ValueError):
    pass


def _int(text):
    # int() also accepts "+1", "1_000" and spaces, which the tablet never sends.
    if not (text.isascii() and text.isdigit()) or len(text) > 18:
        raise ProtocolError("bad number %r" % text[:20])
    return int(text)


def _unit(text, slack):
    try:
        value = float(text)
    except ValueError:
        raise ProtocolError("bad value %r" % text[:20])
    if not math.isfinite(value) or value < -slack or value > 1 + slack:
        raise ProtocolError("value out of range %r" % text[:20])
    return min(1.0, max(0.0, value))


def parse(line):
    """Turn one line (bytes, no newline) into a message, or raise ProtocolError."""
    try:
        parts = line.decode("ascii").rstrip("\r").split(" ")
    except UnicodeDecodeError:
        raise ProtocolError("not text")
    kind, args = parts[0], parts[1:]
    if kind in ("D", "M", "U") and len(args) == 6:
        # Pressure above 1 is legal on Android, so it is clamped, not refused.
        return Touch(kind, _int(args[0]), _int(args[1]), _int(args[2]),
                     _unit(args[3], 0.01), _unit(args[4], 0.01), _unit(args[5], 100))
    if kind in ("H", "K") and len(args) == 4:
        return Touch(kind, _int(args[0]), 0, _int(args[1]),
                     _unit(args[2], 0.01), _unit(args[3], 0.01), 0.0)
    if kind == "Z" and len(args) == 5:
        scale = _int(args[4])
        if not 100 <= scale <= 1000000:
            raise ProtocolError("bad scale")
        return Zoom(_int(args[0]), _int(args[1]), _unit(args[2], 0.01), _unit(args[3], 0.01),
                    scale / 10000)
    if kind == "G" and len(args) == 5 and args[4] in ("start", "move", "end"):
        return Pan(_int(args[0]), _int(args[1]), _unit(args[2], 0.01), _unit(args[3], 0.01), args[4])
    if kind == "V" and len(args) == 3 and args[2] in ("page", "window"):
        return Show(_int(args[0]), _int(args[1]), args[2])
    if kind == "PICTURE" and len(args) == 2:
        return Picture(_int(args[0]), args[1])
    if kind == "C" and len(args) == 3:
        return Touch("C", _int(args[0]), _int(args[1]), _int(args[2]), 0.0, 0.0, 0.0)
    if kind == "P" and len(args) == 4:
        return Ping(*[_int(a) for a in args])
    if kind == "BYE" and not args:
        return Bye()
    if kind == "HELLO" and len(args) == 5:
        width, height = _int(args[2]), _int(args[3])
        if not (0 < width < 20000 and 0 < height < 20000 and args[1]):
            raise ProtocolError("bad hello")
        return Hello(_int(args[0]), args[1][:64], width, height, unquote(args[4])[:60])
    raise ProtocolError("unknown message %r" % line[:40])


def encode(*fields):
    return (" ".join(str(f) for f in fields) + "\n").encode("ascii")


def text(value):
    return quote(value, safe="") or "-"


class LineReader:
    """Cuts a TCP byte stream into lines.

    One recv() can hold half a message or twenty of them. Treating a recv() as
    one message loses touch-ups, which is how strokes end up joined together.
    """

    def __init__(self):
        self._buffer = b""
        self._skipping = False

    def feed(self, data):
        """Return complete lines. None stands for a line that was too long."""
        self._buffer += data
        lines = []
        while True:
            end = self._buffer.find(b"\n")
            if end < 0:
                break
            line, self._buffer = self._buffer[:end], self._buffer[end + 1:]
            if self._skipping:
                self._skipping = False
            elif len(line) > MAX_LINE:
                lines.append(None)
            else:
                lines.append(line)
        if len(self._buffer) > MAX_LINE:
            if not self._skipping:
                lines.append(None)
            self._skipping = True
            self._buffer = b""
        return lines

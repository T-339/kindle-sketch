"""A pretend tablet, used by the Test page and by the automated tests."""

import math
import socket
import threading
import time

from . import protocol as p

DEVICE = "self-test"


class FakeTablet:
    def __init__(self, port, host="127.0.0.1", device=DEVICE, size=(1280, 800)):
        self.socket = socket.create_connection((host, port), 5)
        self.socket.setsockopt(socket.IPPROTO_TCP, socket.TCP_NODELAY, 1)
        self.seq = self.stroke = self.started = self.ended = 0
        self.start = time.monotonic()
        self.replies = []
        self._send_lock = threading.Lock()
        self.raw(p.encode("HELLO", p.VERSION, device, size[0], size[1], "Self-test"))
        threading.Thread(target=self._read, daemon=True).start()

    def _read(self):
        reader = p.LineReader()
        try:
            while True:
                data = self.socket.recv(4096)
                if not data:
                    break
                self.replies += [line.decode() for line in reader.feed(data) if line]
        except OSError:
            pass
        self.replies.append("CLOSED")

    def wait_for(self, prefix, timeout=3.0):
        end = time.monotonic() + timeout
        while time.monotonic() < end:
            for reply in list(self.replies):
                if reply.startswith(prefix):
                    return reply
            time.sleep(0.005)
        return None

    def raw(self, data):
        with self._send_lock:
            self.socket.sendall(data)

    def ms(self):
        return int((time.monotonic() - self.start) * 1000)

    def event(self, kind, x=0.5, y=0.5, pressure=0.5):
        """Build one touch message without sending it."""
        self.seq += 1
        if kind == "D":
            self.stroke += 1
            self.started += 1
        if kind in "UC":
            self.ended += 1
        if kind == "C":
            return p.encode("C", self.seq, self.stroke, self.ms())
        return p.encode(kind, self.seq, self.stroke, self.ms(),
                        "%.5f" % x, "%.5f" % y, "%.3f" % pressure)

    def ping(self):
        self.seq += 1
        self.raw(p.encode("P", self.seq, self.ms(), self.started, self.ended))

    def close(self):
        # Without shutdown() the reading thread keeps the socket open.
        try:
            self.socket.shutdown(socket.SHUT_RDWR)
        except OSError:
            pass
        self.socket.close()


def draw_test_strokes(tablet, count=24, moves=12, pause=0.004):
    """Short separate dashes in rows, some of them sent as a single packet."""
    columns = 6
    rows = math.ceil(count / columns)
    for n in range(count):
        x = (n % columns + 0.2) / columns
        y = (n // columns + 0.5) / rows
        step = 0.6 / columns / moves
        messages = [tablet.event("D", x, y)]
        messages += [tablet.event("M", x + step * i, y) for i in range(1, moves + 1)]
        messages.append(tablet.event("U", x + step * moves, y))
        if n % 3 == 0:
            tablet.raw(b"".join(messages))        # no gap at all before the next stroke
        else:
            for message in messages:
                tablet.raw(message)
                time.sleep(pause)
    tablet.ping()

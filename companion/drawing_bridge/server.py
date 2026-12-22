"""Listens for the tablet, checks who it is and passes touches to the tracker."""

import logging
import hmac
import secrets
import select
import socket
import threading
import time

from . import protocol as p
from . import view

log = logging.getLogger("bridge.server")

STALL_SECONDS = 1.2      # no message for this long: let go of the button
DEAD_SECONDS = 5.0       # no message for this long: close the connection


class BridgeServer:
    """One tablet at a time.

    owner supplies the decisions:
      is_allowed(hello) -> bool         may this tablet draw?
      state() -> (state, detail)        what to tell the tablet
      area(hello) -> 4 floats           part of the tablet in use
      connected(hello), disconnected(reason)
      show(what)                        the tablet wants to see "page" or "window"
    and what view.stream() needs for the live picture.
    """

    def __init__(self, tracker, owner, host="", port=p.TCP_PORT, udp_port=p.UDP_PORT,
                 pc_name=None):
        self.tracker = tracker
        self.owner = owner
        self.pc_name = pc_name or socket.gethostname()
        self.hello = None
        self.peer = ""
        self.tablet_counts = (0, 0)
        self.last_error = ""
        self._session = None
        self._lock = threading.RLock()
        self._running = True
        self._listener = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
        exclusive = getattr(socket, "SO_EXCLUSIVEADDRUSE", None)
        if exclusive is not None:
            # On Windows this stops two copies of the program sharing the port.
            self._listener.setsockopt(socket.SOL_SOCKET, exclusive, 1)
        else:
            self._listener.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
        try:
            self._listener.bind((host, port))
            self._listener.listen(4)
        except OSError:
            self._listener.close()
            raise
        self.port = self._listener.getsockname()[1]
        self._udp = None
        if udp_port is not None:
            try:
                self._udp = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
                self._udp.bind((host, udp_port))
                threading.Thread(target=self._discovery, name="discovery", daemon=True).start()
            except OSError as error:
                log.warning("Automatic discovery is off: %s", error)
                self._udp = None
        threading.Thread(target=self._accept, name="accept", daemon=True).start()

    @property
    def is_connected(self):
        return self.hello is not None

    def close(self):
        self._running = False
        for s in (self._listener, self._udp):
            if s is not None:
                s.close()
        self.disconnect("companion closed")

    def disconnect(self, reason="disconnected on the PC"):
        with self._lock:
            session = self._session
        if session:
            session.stop(reason)
            if threading.current_thread() is not session.thread:
                session.thread.join(2.0)

    def push_state(self):
        """Tell the tablet about a change of state or drawing area."""
        with self._lock:
            session = self._session
        if session and self.hello:
            session.send_state()

    def _discovery(self):
        while self._running:
            try:
                data, address = self._udp.recvfrom(256)
            except ConnectionResetError:
                continue          # Windows reports an earlier reply nobody heard
            except OSError:
                return
            if data.strip() == b"ASDB? 1":
                try:
                    self._udp.sendto(p.encode("ASDB!", p.VERSION, self.port,
                                              p.text(self.pc_name)), address)
                except OSError:
                    pass

    def _accept(self):
        while self._running:
            try:
                connection, address = self._listener.accept()
            except OSError:
                if self._running:
                    time.sleep(0.1)
                    continue
                return
            session = _Session(self, connection, address[0])
            session.thread.start()


class _Session:
    def __init__(self, server, connection, peer):
        self.server = server
        self.socket = connection
        self.peer = peer
        self.reason = ""
        self.token = secrets.token_hex(16)      # opens the picture connection
        self._send_lock = threading.Lock()
        self._stopping = False
        self.thread = threading.Thread(target=self._run, name="tablet", daemon=True)

    def stop(self, reason):
        self.reason = self.reason or reason
        self._stopping = True

    def send(self, *fields):
        with self._send_lock:
            try:
                self.socket.sendall(p.encode(*fields))
            except OSError:
                self.stop("connection lost")

    def send_state(self):
        owner = self.server.owner
        hello = self.server.hello
        if hello is None:
            return
        self.send("AREA", *["%.5f" % v for v in owner.area(hello)])
        state, detail = owner.state()
        self.send("STATE", state, p.text(detail))

    def _run(self):
        server = self.server
        try:
            self.socket.setsockopt(socket.IPPROTO_TCP, socket.TCP_NODELAY, 1)
            self.socket.settimeout(1.0)     # limits how long a send can hang
            self._loop()
        except Exception as error:          # never die with the button held
            log.exception("Tablet connection failed")
            self.reason = self.reason or "error: %s" % error
            server.last_error = str(error)
        finally:
            mine = server._session is self
            if mine:
                # The tracker is never called while holding the server's lock,
                # because the tracker calls back into the server.
                server.tracker.release(self.reason or "disconnected")
                with server._lock:
                    server.hello = None
                    server._session = None
            self.socket.close()
            if mine:
                log.info("Tablet disconnected: %s", self.reason)
                server.owner.disconnected(self.reason)

    def _loop(self):
        server, tracker = self.server, self.server.tracker
        reader = p.LineReader()
        greeted = False
        last = time.monotonic()
        while not self._stopping:
            readable, _, _ = select.select([self.socket], [], [], 0.1)
            quiet = time.monotonic() - last
            if not readable:
                if greeted and quiet > STALL_SECONDS:
                    if tracker.release("tablet went quiet"):
                        log.warning("Tablet went quiet during a stroke; button released")
                if quiet > DEAD_SECONDS:
                    self.stop("tablet stopped answering")
                continue
            try:
                data = self.socket.recv(8192)
            except OSError as error:
                self.stop("connection lost (%s)" % error)
                break
            if not data:
                self.stop("tablet closed the connection")
                break
            if greeted and quiet > STALL_SECONDS:
                tracker.release("tablet went quiet")
            last = time.monotonic()
            for line in reader.feed(data):
                if self._stopping:
                    break
                if not greeted:
                    greeted = self._greet(line)
                    if not greeted:
                        return
                    continue
                self._message(line)

    def _greet(self, line):
        server = self.server
        try:
            hello = p.parse(line) if line is not None else None
        except p.ProtocolError:
            hello = None
        if isinstance(hello, p.Picture):
            self._show_picture(hello)
            return False
        if not isinstance(hello, p.Hello):
            log.warning("%s is not using this version's protocol: %r", self.peer, line and line[:60])
            server.last_error = ("Something connected that does not speak this version's "
                                 "language. Is the old Sketchpad app still in use?")
            self.send("REFUSE", p.text("unknown protocol"))
            return False
        if hello.version != p.VERSION:
            self.send("REFUSE", p.text("Update the app: versions do not match"))
            server.last_error = "The tablet app and this program are different versions."
            return False
        with server._lock:
            old = server._session
            old_hello = server.hello
        if old is not None:
            if old_hello and old_hello.device != hello.device:
                self.send("REFUSE", p.text("Another tablet is already connected"))
                return False
            # Same tablet again: its Wi-Fi dropped and the old socket is stale.
            old.stop("replaced by a new connection")
            old.thread.join(3.0)
        with server._lock:
            if server._session is not None:
                self.send("REFUSE", p.text("Busy, try again"))
                return False
            server._session = self
        server.tracker.new_connection()
        server.tablet_counts = (0, 0)
        server.last_error = ""
        server.peer = self.peer
        server.owner.connected(hello)
        server.hello = hello
        log.info("Tablet connected: %s at %s (%dx%d)", hello.name, self.peer,
                 hello.width, hello.height)
        self.send("WELCOME", p.VERSION, p.text(server.pc_name))
        self.send("CAN", self.token, "move", "picture", "zoom", "pan")
        self.send_state()
        return True

    def _show_picture(self, request):
        """This connection carries pictures for the tablet that is already connected."""
        server = self.server
        with server._lock:
            main = server._session
        if (main is None or main.peer != self.peer or server.hello is None
                or not hmac.compare_digest(main.token.encode(), request.token.encode())):
            log.warning("%s asked for the picture without permission", self.peer)
            return
        try:
            reason = view.stream(self.socket, server.owner, lambda: (
                server._running and server._session is main and not main._stopping))
        except OSError as error:
            reason = str(error)
        log.info("Picture connection: %s", reason)

    def _message(self, line):
        tracker = self.server.tracker
        try:
            if line is None:
                raise p.ProtocolError("line too long")
            message = p.parse(line)
        except p.ProtocolError as error:
            log.warning("Damaged message: %s", error)
            tracker.malformed()
            return
        if isinstance(message, p.Touch):
            if message.kind != "M":
                log.debug("%s stroke=%d seq=%d t=%d %.4f %.4f", message.kind, message.stroke,
                          message.seq, message.ms, message.x, message.y)
            tracker.touch(message)
        elif isinstance(message, p.Zoom):
            tracker.zoom(message)
        elif isinstance(message, p.Pan):
            tracker.pan(message)
        elif isinstance(message, p.Ping):
            if tracker.sequence(message.seq):
                self.server.tablet_counts = (message.started, message.ended)
            self.send("A", message.seq)
        elif isinstance(message, p.Show):
            if tracker.sequence(message.seq):
                tracker.release("the tablet changed its view")
                self.server.owner.show(message.what)
                self.send_state()
        elif isinstance(message, p.Bye):
            self.stop("tablet disconnected")

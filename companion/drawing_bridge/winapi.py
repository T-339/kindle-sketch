"""The few Windows functions this program needs, through ctypes only."""

import ctypes
import os
import sys
from collections import namedtuple
from contextlib import contextmanager

from .mapping import Rect

IS_WINDOWS = sys.platform == "win32"
Window = namedtuple("Window", "handle title exe klass")

if IS_WINDOWS:
    from ctypes import wintypes as w

    user32 = ctypes.WinDLL("user32", use_last_error=True)
    kernel32 = ctypes.WinDLL("kernel32", use_last_error=True)
    ULONG_PTR = ctypes.c_size_t

    class MOUSEINPUT(ctypes.Structure):
        _fields_ = [("dx", w.LONG), ("dy", w.LONG), ("mouseData", w.DWORD),
                    ("dwFlags", w.DWORD), ("time", w.DWORD), ("dwExtraInfo", ULONG_PTR)]

    class INPUT(ctypes.Structure):
        class _U(ctypes.Union):
            _fields_ = [("mi", MOUSEINPUT)]
        _anonymous_ = ("u",)
        _fields_ = [("type", w.DWORD), ("u", _U)]

    MONITORENUMPROC = ctypes.WINFUNCTYPE(w.BOOL, w.HMONITOR, w.HDC, ctypes.POINTER(w.RECT), w.LPARAM)
    WNDENUMPROC = ctypes.WINFUNCTYPE(w.BOOL, w.HWND, w.LPARAM)

    def _declare(function, result, *arguments):
        function.restype = result
        function.argtypes = arguments

    # Without these, ctypes cuts 64-bit handles down to 32 bits.
    _declare(user32.SendInput, w.UINT, w.UINT, ctypes.POINTER(INPUT), ctypes.c_int)
    _declare(user32.GetSystemMetrics, ctypes.c_int, ctypes.c_int)
    _declare(user32.EnumDisplayMonitors, w.BOOL, w.HDC, ctypes.POINTER(w.RECT), MONITORENUMPROC, w.LPARAM)
    _declare(user32.EnumWindows, w.BOOL, WNDENUMPROC, w.LPARAM)
    _declare(user32.IsWindow, w.BOOL, w.HWND)
    _declare(user32.IsWindowVisible, w.BOOL, w.HWND)
    _declare(user32.IsIconic, w.BOOL, w.HWND)
    _declare(user32.GetWindowTextW, ctypes.c_int, w.HWND, w.LPWSTR, ctypes.c_int)
    _declare(user32.GetClassNameW, ctypes.c_int, w.HWND, w.LPWSTR, ctypes.c_int)
    _declare(user32.GetClientRect, w.BOOL, w.HWND, ctypes.POINTER(w.RECT))
    _declare(user32.ClientToScreen, w.BOOL, w.HWND, ctypes.POINTER(w.POINT))
    _declare(user32.WindowFromPoint, w.HWND, w.POINT)
    _declare(user32.GetWindowThreadProcessId, w.DWORD, w.HWND, ctypes.POINTER(w.DWORD))
    _declare(user32.SetForegroundWindow, w.BOOL, w.HWND)
    _declare(user32.ShowWindow, w.BOOL, w.HWND, ctypes.c_int)
    _declare(kernel32.OpenProcess, w.HANDLE, w.DWORD, w.BOOL, w.DWORD)
    _declare(kernel32.CloseHandle, w.BOOL, w.HANDLE)
    _declare(kernel32.QueryFullProcessImageNameW, w.BOOL, w.HANDLE, w.DWORD, w.LPWSTR,
             ctypes.POINTER(w.DWORD))

MOVE, ABSOLUTE, VIRTUALDESK = 0x0001, 0x8000, 0x4000
LEFT_DOWN, LEFT_UP, RIGHT_DOWN, RIGHT_UP = 0x0002, 0x0004, 0x0008, 0x0010


def prepare_process():
    """Use real pixels on scaled displays, and 1 ms timing. Call before Tk starts."""
    if not IS_WINDOWS:
        return
    try:
        user32.SetProcessDpiAwarenessContext.argtypes = [ctypes.c_void_p]
        done = user32.SetProcessDpiAwarenessContext(ctypes.c_void_p(-4))
    except AttributeError:          # before Windows 10 1703
        done = False
    if not done:
        try:
            ctypes.WinDLL("shcore").SetProcessDpiAwareness(2)
        except (OSError, AttributeError):
            user32.SetProcessDPIAware()
    ctypes.WinDLL("winmm").timeBeginPeriod(1)


def to_absolute(pixel, start, size):
    """Pixel to the 0..65535 scale SendInput uses, aimed at the pixel's centre."""
    return (2 * (pixel - start) + 1) * 65536 // (2 * size)


class WindowsMouse:
    def __init__(self):
        # With left-handed buttons Windows swaps what it is sent, so swap first.
        self._down, self._up = LEFT_DOWN, LEFT_UP

    def _position(self, x, y):
        metric = user32.GetSystemMetrics
        left, top, width, height = metric(76), metric(77), metric(78), metric(79)
        return to_absolute(x, left, width), to_absolute(y, top, height)

    def _send(self, *events):
        inputs = (INPUT * len(events))()
        for item, (dx, dy, flags) in zip(inputs, events):
            item.type = 0
            item.mi = MOUSEINPUT(dx, dy, 0, flags, 0, 0)
        sent = user32.SendInput(len(events), inputs, ctypes.sizeof(INPUT))
        if sent != len(events):
            raise OSError("Windows refused the drawing input. If the drawing program runs "
                          "as administrator, run this program as administrator too.")

    def press(self, x, y):
        swapped = user32.GetSystemMetrics(23)
        self._down, self._up = (RIGHT_DOWN, RIGHT_UP) if swapped else (LEFT_DOWN, LEFT_UP)
        ax, ay = self._position(x, y)
        self._send((ax, ay, MOVE | ABSOLUTE | VIRTUALDESK), (0, 0, self._down))

    def drag(self, x, y):
        ax, ay = self._position(x, y)
        self._send((ax, ay, MOVE | ABSOLUTE | VIRTUALDESK))

    def release(self, x, y):
        if x is None:
            self._send((0, 0, self._up))
        else:
            ax, ay = self._position(x, y)
            self._send((ax, ay, MOVE | ABSOLUTE | VIRTUALDESK), (0, 0, self._up))


def monitors(fallback=(1280, 800)):
    """Every monitor as a Rect, main one first."""
    if not IS_WINDOWS:
        return [Rect(0, 0, *fallback)]
    found = []

    def add(handle, dc, rect, data):
        r = rect.contents
        found.append(Rect(r.left, r.top, r.right - r.left, r.bottom - r.top))
        return True
    user32.EnumDisplayMonitors(None, None, MONITORENUMPROC(add), 0)
    found.sort(key=lambda r: (r.left != 0 or r.top != 0, r.left, r.top))
    return found or [Rect(0, 0, *fallback)]


def _text(function, handle):
    buffer = ctypes.create_unicode_buffer(512)
    function(handle, buffer, 512)
    return buffer.value


def _pid(handle):
    pid = w.DWORD()
    user32.GetWindowThreadProcessId(handle, ctypes.byref(pid))
    return pid.value


def program_path(handle):
    """Full path of the program a window belongs to, or "" if Windows won't say."""
    process = kernel32.OpenProcess(0x1000, False, _pid(handle))
    if not process:
        return ""
    try:
        buffer, size = ctypes.create_unicode_buffer(1024), w.DWORD(1024)
        if kernel32.QueryFullProcessImageNameW(process, 0, buffer, ctypes.byref(size)):
            return buffer.value
        return ""
    finally:
        kernel32.CloseHandle(process)


def _exe(handle):
    return os.path.basename(program_path(handle)).lower()


def store_app_id(handle):
    """The ID of a Store app such as Paint, or "" for an ordinary program."""
    process = kernel32.OpenProcess(0x1000, False, _pid(handle))
    if not process:
        return ""
    try:
        buffer, size = ctypes.create_unicode_buffer(256), w.UINT(256)
        try:
            result = kernel32.GetApplicationUserModelId(w.HANDLE(process), ctypes.byref(size), buffer)
        except AttributeError:
            return ""
        return buffer.value if result == 0 else ""
    finally:
        kernel32.CloseHandle(process)


def _is_hidden_by_windows(handle):
    """Suspended Store apps have windows that look visible but are not."""
    value = w.DWORD()
    try:
        ctypes.WinDLL("dwmapi").DwmGetWindowAttribute(w.HWND(handle), 14, ctypes.byref(value), 4)
    except OSError:
        return False
    return bool(value.value)


def windows():
    """Open program windows, front to back, without our own."""
    if not IS_WINDOWS:
        return []
    found = []

    def add(handle, data):
        if user32.IsWindowVisible(handle) and _pid(handle) != os.getpid():
            title = _text(user32.GetWindowTextW, handle)
            klass = _text(user32.GetClassNameW, handle)
            if (title and klass not in ("Progman", "Shell_TrayWnd")
                    and not _is_hidden_by_windows(handle)):
                found.append(Window(handle, title, _exe(handle), klass))
        return True
    user32.EnumWindows(WNDENUMPROC(add), 0)
    return found


def find_window(exe, klass):
    """The frontmost window of a program, preferring the same kind of window."""
    same = [x for x in windows() if x.exe == exe]
    exact = [x for x in same if x.klass == klass]
    return (exact or same or [None])[0]


def client_rect(handle):
    """Inside of a window in screen pixels, or None if closed or minimised."""
    if not IS_WINDOWS or not user32.IsWindow(handle) or user32.IsIconic(handle):
        return None
    rect, corner = w.RECT(), w.POINT(0, 0)
    if not (user32.GetClientRect(handle, ctypes.byref(rect))
            and user32.ClientToScreen(handle, ctypes.byref(corner))):
        return None
    if rect.right <= 0 or rect.bottom <= 0:
        return None
    return Rect(corner.x, corner.y, rect.right, rect.bottom)


def owns_point(handle, x, y):
    """Is the given window's program what you would hit by clicking here?"""
    if not IS_WINDOWS:
        return True
    top = user32.WindowFromPoint(w.POINT(x, y))
    return bool(top) and _pid(top) == _pid(handle)


def bring_to_front(handle):
    if IS_WINDOWS:
        if user32.IsIconic(handle):
            user32.ShowWindow(handle, 9)
        user32.SetForegroundWindow(handle)


@contextmanager
def single_instance():
    """Yields False when the program is already running."""
    if not IS_WINDOWS:
        yield True
        return
    kernel32.CreateMutexW.restype = w.HANDLE
    ctypes.set_last_error(0)
    handle = kernel32.CreateMutexW(None, False, "AsusDrawingBridge")
    already = ctypes.get_last_error() == 183
    try:
        yield not already
    finally:
        if handle:
            kernel32.CloseHandle(w.HANDLE(handle))

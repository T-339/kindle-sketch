"""The few Windows functions this program needs, through ctypes only."""

import ctypes
import os
import sys
import time
from collections import namedtuple
from contextlib import contextmanager

from .mapping import Rect

IS_WINDOWS = sys.platform == "win32"
Window = namedtuple("Window", "handle title exe klass")

if IS_WINDOWS:
    from ctypes import wintypes as w

    user32 = ctypes.WinDLL("user32", use_last_error=True)
    kernel32 = ctypes.WinDLL("kernel32", use_last_error=True)
    gdi32 = ctypes.WinDLL("gdi32", use_last_error=True)
    ULONG_PTR = ctypes.c_size_t

    class BITMAPINFO(ctypes.Structure):
        _fields_ = [("size", w.DWORD), ("width", w.LONG), ("height", w.LONG), ("planes", w.WORD),
                    ("bits", w.WORD), ("compression", w.DWORD), ("image", w.DWORD),
                    ("xppm", w.LONG), ("yppm", w.LONG), ("used", w.DWORD), ("important", w.DWORD),
                    ("masks", w.DWORD * 3)]

    class MOUSEINPUT(ctypes.Structure):
        _fields_ = [("dx", w.LONG), ("dy", w.LONG), ("mouseData", w.DWORD),
                    ("dwFlags", w.DWORD), ("time", w.DWORD), ("dwExtraInfo", ULONG_PTR)]

    class KEYBDINPUT(ctypes.Structure):
        _fields_ = [("vk", w.WORD), ("scan", w.WORD), ("flags", w.DWORD), ("time", w.DWORD),
                    ("extra", ULONG_PTR)]

    class INPUT(ctypes.Structure):
        class _U(ctypes.Union):
            _fields_ = [("mi", MOUSEINPUT), ("ki", KEYBDINPUT)]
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
    _declare(user32.IsZoomed, w.BOOL, w.HWND)
    _declare(user32.SetWindowPos, w.BOOL, w.HWND, w.HWND, ctypes.c_int, ctypes.c_int, ctypes.c_int,
             ctypes.c_int, w.UINT)
    _declare(user32.GetWindowTextW, ctypes.c_int, w.HWND, w.LPWSTR, ctypes.c_int)
    _declare(user32.GetClassNameW, ctypes.c_int, w.HWND, w.LPWSTR, ctypes.c_int)
    _declare(user32.GetClientRect, w.BOOL, w.HWND, ctypes.POINTER(w.RECT))
    _declare(user32.ClientToScreen, w.BOOL, w.HWND, ctypes.POINTER(w.POINT))
    _declare(user32.WindowFromPoint, w.HWND, w.POINT)
    _declare(user32.GetWindowThreadProcessId, w.DWORD, w.HWND, ctypes.POINTER(w.DWORD))
    _declare(user32.SetForegroundWindow, w.BOOL, w.HWND)
    _declare(user32.ShowWindow, w.BOOL, w.HWND, ctypes.c_int)
    _declare(user32.GetWindowRect, w.BOOL, w.HWND, ctypes.POINTER(w.RECT))
    _declare(user32.GetCursorPos, w.BOOL, ctypes.POINTER(w.POINT))
    _declare(user32.GetDC, w.HDC, w.HWND)
    _declare(user32.ReleaseDC, ctypes.c_int, w.HWND, w.HDC)
    _declare(gdi32.CreateCompatibleDC, w.HDC, w.HDC)
    _declare(gdi32.DeleteDC, w.BOOL, w.HDC)
    _declare(gdi32.CreateDIBSection, w.HBITMAP, w.HDC, ctypes.POINTER(BITMAPINFO), w.UINT,
             ctypes.POINTER(ctypes.c_void_p), w.HANDLE, w.DWORD)
    _declare(gdi32.SelectObject, w.HGDIOBJ, w.HDC, w.HGDIOBJ)
    _declare(gdi32.DeleteObject, w.BOOL, w.HGDIOBJ)
    _declare(gdi32.SetStretchBltMode, ctypes.c_int, w.HDC, ctypes.c_int)
    _declare(gdi32.SetBrushOrgEx, w.BOOL, w.HDC, ctypes.c_int, ctypes.c_int, ctypes.c_void_p)
    _declare(gdi32.GdiFlush, w.BOOL)
    _declare(gdi32.StretchBlt, w.BOOL, w.HDC, ctypes.c_int, ctypes.c_int, ctypes.c_int, ctypes.c_int,
             w.HDC, ctypes.c_int, ctypes.c_int, ctypes.c_int, ctypes.c_int, w.DWORD)
    _declare(kernel32.OpenProcess, w.HANDLE, w.DWORD, w.BOOL, w.DWORD)
    _declare(kernel32.CloseHandle, w.BOOL, w.HANDLE)
    _declare(kernel32.QueryFullProcessImageNameW, w.BOOL, w.HANDLE, w.DWORD, w.LPWSTR,
             ctypes.POINTER(w.DWORD))

MOVE, ABSOLUTE, VIRTUALDESK = 0x0001, 0x8000, 0x4000
WHEEL, SIDEWAYS_WHEEL = 0x0800, 0x1000
MIDDLE_DOWN, MIDDLE_UP = 0x0020, 0x0040
KEYS = {"ctrl": (0xA2, 0x1D), "alt": (0xA4, 0x38)}     # the left ones: virtual key, scan code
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
        self._put_in(inputs)

    @staticmethod
    def _put_in(inputs):
        if user32.SendInput(len(inputs), inputs, ctypes.sizeof(INPUT)) != len(inputs):
            raise OSError("Windows refused the drawing input. If the drawing program runs "
                          "as administrator, run this program as administrator too.")

    def press(self, x, y, middle=False):
        swapped = user32.GetSystemMetrics(23)
        self._down, self._up = ((MIDDLE_DOWN, MIDDLE_UP) if middle else
                                (RIGHT_DOWN, RIGHT_UP) if swapped else (LEFT_DOWN, LEFT_UP))
        ax, ay = self._position(x, y)
        # One event, not a move followed by a press: under load something else could move the
        # cursor in between, and the stroke would start in the wrong place.
        self._send((ax, ay, MOVE | ABSOLUTE | VIRTUALDESK | self._down))

    def drag(self, x, y):
        ax, ay = self._position(x, y)
        self._send((ax, ay, MOVE | ABSOLUTE | VIRTUALDESK))

    hover = drag        # the same movement; only the button differs

    def release(self, x, y):
        if x is None:
            self._send((0, 0, self._up))
        else:
            ax, ay = self._position(x, y)
            self._send((ax, ay, MOVE | ABSOLUTE | VIRTUALDESK | self._up))


    def wheel(self, steps, sideways=False):
        inputs = (INPUT * 1)()
        inputs[0].type = 0
        inputs[0].mi = MOUSEINPUT(0, 0, (120 * steps) & 0xFFFFFFFF,
                                  SIDEWAYS_WHEEL if sideways else WHEEL, 0, 0)
        self._put_in(inputs)

    def key(self, name, down):
        vk, scan = KEYS[name]
        keys = [(vk, scan, 0)] if down else [(vk, scan, 2)]
        if name == "alt" and not down:
            # Alt on its own opens the menu bar. A key that does nothing in between prevents that.
            keys = [(0xE8, 0, 0), (0xE8, 0, 2)] + keys
        inputs = (INPUT * len(keys))()
        for item, (code, scan, flags) in zip(inputs, keys):
            item.type = 1
            item.ki = KEYBDINPUT(code, scan, flags, 0, 0)
        self._put_in(inputs)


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


def _visible_bounds(handle):
    """A window with its title bar and menus, without the invisible border around it."""
    rect = w.RECT()
    try:
        failed = ctypes.WinDLL("dwmapi").DwmGetWindowAttribute(
            w.HWND(handle), 9, ctypes.byref(rect), ctypes.sizeof(rect))
    except OSError:
        failed = True
    if failed and not user32.GetWindowRect(handle, ctypes.byref(rect)):
        return None
    return Rect(rect.left, rect.top, rect.right - rect.left, rect.bottom - rect.top)


def program_bounds(handle):
    """A program's window and its dialogs in front of it, as far as they are on the screen."""
    if not IS_WINDOWS or not user32.IsWindow(handle) or user32.IsIconic(handle):
        return None
    found, pid = [_visible_bounds(handle)], _pid(handle)
    for window in windows():
        if window.handle == handle:
            break
        if _pid(window.handle) == pid and not user32.IsIconic(window.handle):
            found.append(_visible_bounds(window.handle))
    found = [r for r in found if r is not None]
    if not found:
        return None
    metric = user32.GetSystemMetrics
    left, top = min(r.left for r in found), min(r.top for r in found)
    whole = Rect(left, top, max(r.right for r in found) - left, max(r.bottom for r in found) - top)
    whole = whole.intersect(Rect(metric(76), metric(77), metric(78), metric(79)))
    return whole if whole.width >= 10 and whole.height >= 10 else None


def cursor_position():
    point = w.POINT() if IS_WINDOWS else None
    if point is None or not user32.GetCursorPos(ctypes.byref(point)):
        return None
    return point.x, point.y


class ScreenGrabber:
    """Copies a part of the screen, scaled, as 16-bit pixels (565)."""

    def __init__(self):
        self._screen = user32.GetDC(None)
        self._memory = gdi32.CreateCompatibleDC(self._screen)
        self._bitmap = self._before = None
        self._size = None
        self._bits = ctypes.c_void_p()

    def _prepare(self, width, height):
        self._drop_bitmap()
        info = BITMAPINFO(40, width, -height, 1, 16, 3, 0, 0, 0, 0, 0, (0xF800, 0x07E0, 0x001F))
        self._bitmap = gdi32.CreateDIBSection(self._screen, ctypes.byref(info), 0,
                                              ctypes.byref(self._bits), None, 0)
        if not self._bitmap:
            raise OSError("Windows gave no memory for the picture")
        self._before = gdi32.SelectObject(self._memory, self._bitmap)
        gdi32.SetStretchBltMode(self._memory, 4)        # HALFTONE: averages, so text stays readable
        gdi32.SetBrushOrgEx(self._memory, 0, 0, None)
        self._size = (width, height)

    def grab(self, rect, width, height):
        """width must be even. Returns bytes, or None when Windows does not allow it now."""
        if self._size != (width, height):
            self._prepare(width, height)
        if not gdi32.StretchBlt(self._memory, 0, 0, width, height, self._screen,
                                rect.left, rect.top, rect.width, rect.height, 0x00CC0020):
            return None
        gdi32.GdiFlush()
        return ctypes.string_at(self._bits, width * height * 2)

    def _drop_bitmap(self):
        if self._bitmap:
            gdi32.SelectObject(self._memory, self._before)
            gdi32.DeleteObject(self._bitmap)
            self._bitmap = None

    def close(self):
        self._drop_bitmap()
        gdi32.DeleteDC(self._memory)
        user32.ReleaseDC(None, self._screen)


def owns_point(handle, x, y):
    """Is the given window's program what you would hit by clicking here?"""
    if not IS_WINDOWS:
        return True
    top = user32.WindowFromPoint(w.POINT(x, y))
    return bool(top) and _pid(top) == _pid(handle)


def program_at(x, y):
    """Name of the program under a point of the screen, like "krita.exe"."""
    top = user32.WindowFromPoint(w.POINT(x, y)) if IS_WINDOWS else None
    return _exe(top) if top else ""


def bring_to_front(handle):
    if IS_WINDOWS:
        if user32.IsIconic(handle):
            user32.ShowWindow(handle, 9)
        user32.SetForegroundWindow(handle)


def _place(handle, rect):
    # Keeps the order of the windows, does not activate, and does not wait for a busy program.
    user32.SetWindowPos(handle, None, *rect, 0x0004 | 0x0010 | 0x4000)
    end, last = time.monotonic() + 0.6, None
    while time.monotonic() < end:           # until it has settled
        time.sleep(0.1)
        now = client_rect(handle)
        if now == last:
            break
        last = now


def unmaximise(handle):
    """Turns a full-size window into an ordinary one in the same place. False if it was one."""
    if not IS_WINDOWS or not user32.IsZoomed(handle):
        return False
    bounds = _visible_bounds(handle)
    user32.ShowWindow(handle, 9)
    end = time.monotonic() + 0.6
    while user32.IsZoomed(handle) and time.monotonic() < end:
        time.sleep(0.02)
    if user32.IsZoomed(handle) or bounds is None:
        return False
    screen = max(monitors(), key=lambda m: m.intersect(bounds).width * m.intersect(bounds).height)
    _place(handle, bounds.intersect(screen))
    return True


def resize_client(handle, width, height):
    """Changes the size of a window by the size of its inside. Its corner stays where it is."""
    if not IS_WINDOWS:
        return
    client, rect = client_rect(handle), w.RECT()
    if client is None or not user32.GetWindowRect(handle, ctypes.byref(rect)):
        return
    _place(handle, Rect(rect.left, rect.top, rect.right - rect.left - client.width + width,
                        rect.bottom - rect.top - client.height + height))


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

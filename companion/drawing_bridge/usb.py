"""Notices when the tablet is plugged into this PC. Nothing is sent over USB."""

import sys
from collections import namedtuple

Device = namedtuple("Device", "id name")     # id: USB\VID_0B05&PID_1234\SERIAL

if sys.platform == "win32":
    import ctypes
    from ctypes import wintypes as w

    class _DevInfo(ctypes.Structure):
        _fields_ = [("cbSize", w.DWORD), ("guid", ctypes.c_byte * 16),
                    ("DevInst", w.DWORD), ("Reserved", ctypes.c_size_t)]

    _api = ctypes.WinDLL("setupapi", use_last_error=True)
    _api.SetupDiGetClassDevsW.restype = ctypes.c_void_p
    _api.SetupDiGetClassDevsW.argtypes = [ctypes.c_void_p, w.LPCWSTR, w.HWND, w.DWORD]
    _api.SetupDiEnumDeviceInfo.argtypes = [ctypes.c_void_p, w.DWORD, ctypes.POINTER(_DevInfo)]
    _api.SetupDiGetDeviceInstanceIdW.argtypes = [
        ctypes.c_void_p, ctypes.POINTER(_DevInfo), w.LPWSTR, w.DWORD, ctypes.c_void_p]
    _api.SetupDiGetDeviceRegistryPropertyW.argtypes = [
        ctypes.c_void_p, ctypes.POINTER(_DevInfo), w.DWORD, ctypes.c_void_p, ctypes.c_void_p,
        w.DWORD, ctypes.c_void_p]
    _api.SetupDiDestroyDeviceInfoList.argtypes = [ctypes.c_void_p]


def connected():
    """USB devices plugged in right now, or None if Windows cannot say."""
    if sys.platform != "win32":
        return []
    present_all_classes = 0x02 | 0x04
    handle = _api.SetupDiGetClassDevsW(None, "USB", None, present_all_classes)
    if handle in (None, ctypes.c_void_p(-1).value):
        return None
    found = []
    try:
        info = _DevInfo()
        info.cbSize = ctypes.sizeof(info)
        index = 0
        while _api.SetupDiEnumDeviceInfo(handle, index, ctypes.byref(info)):
            index += 1
            text = ctypes.create_unicode_buffer(400)
            if not _api.SetupDiGetDeviceInstanceIdW(handle, ctypes.byref(info), text, 400, None):
                continue
            identity, name = text.value.upper(), ""
            for wanted in (12, 0):          # friendly name, then description
                label = ctypes.create_unicode_buffer(400)
                if not name and _api.SetupDiGetDeviceRegistryPropertyW(
                        handle, ctypes.byref(info), wanted, None, label, 798, None):
                    name = label.value
            found.append(Device(identity, name))
    finally:
        _api.SetupDiDestroyDeviceInfoList(handle)
    return [d for d in found if is_whole_device(d.id)]


def is_whole_device(identity):
    """Leaves out hubs and the separate functions of one device (MI_00, MI_01...)."""
    return identity.startswith("USB\\VID_") and "&MI_" not in identity


def same_device(a, b):
    """Is this the same gadget, whatever USB mode it is in?

    A tablet changes its product number when USB debugging or file transfer is
    switched, but keeps its maker and serial number. Without a real serial
    number Windows makes one up, containing "&", that depends on the socket.
    """
    maker_a, serial_a = _split(a)
    maker_b, serial_b = _split(b)
    if "&" not in serial_a and "&" not in serial_b:
        return maker_a[:12] == maker_b[:12] and serial_a == serial_b     # VID_xxxx
    return maker_a == maker_b


def _split(identity):
    parts = identity.upper().split("\\")
    return (parts[1], parts[2]) if len(parts) == 3 else (identity, "")


class PlugWatcher:
    """Turns repeated looks at the USB list into one "it was plugged in" event."""

    SETTLE = 8.0       # shorter absences are the tablet changing USB mode
    SLEPT = 15.0       # a longer pause between looks means the PC was asleep

    def __init__(self):
        self.forget()

    def forget(self):
        """Treat whatever is plugged in at the next look as old news."""
        self._last_look = None
        self._last_seen = None
        self.present = False

    def look(self, devices, wanted, now):
        """Returns True once each time the wanted device is plugged in."""
        if devices is None:
            return False
        first = self._last_look is None or now - self._last_look > self.SLEPT
        self._last_look = now
        self.present = bool(wanted) and any(same_device(d.id, wanted) for d in devices)
        if not self.present:
            return False
        absent_for = None if self._last_seen is None else now - self._last_seen
        self._last_seen = now
        return not first and (absent_for is None or absent_for > self.SETTLE)

"""Saved settings and calibration profiles."""

import json
import os
import sys

from .launcher import is_good

WHOLE_SCREEN = "Whole screen"

# What makes programs zoom: the key held while the mouse wheel turns ("" for none).
ZOOM_KEYS = {"ctrl": "ctrl", "alt": "alt", "wheel": ""}
ZOOM_SPEEDS = {"slow": 1.4, "normal": 1.2, "fast": 1.1}     # pinch this far for one wheel step
_KNOWN = (("photocraft", "alt"), ("photoshop", "alt"), ("illustrator", "alt"), ("krita", "wheel"))


# How programs move the page: dragging with the middle button, or the wheel in both directions.
DRAGS = ("middle", "scroll")
_MIDDLE = ("photocraft", "krita", "gimp", "inkscape", "paintdotnet")


def usual_drag(exe):
    return "middle" if any(name in exe.lower() for name in _MIDDLE) else "scroll"


def usual_zoom(exe):
    return next((zoom for name, zoom in _KNOWN if name in exe.lower()), "ctrl")


def folder():
    if sys.platform == "win32":
        base = os.environ.get("APPDATA") or os.path.expanduser("~")
    else:
        base = os.environ.get("XDG_CONFIG_HOME") or os.path.expanduser("~/.config")
    path = os.path.join(base, "AsusDrawingBridge")
    os.makedirs(path, exist_ok=True)
    return path


def new_profile(kind="screen"):
    """A profile says where to draw.

    kind "screen": all of one monitor (number in "monitor").
    kind "area":   a fixed rectangle on the desktop.
    kind "window": a rectangle measured from the corner of a program's window,
                   so it follows the window when it is moved.
    "fill": the rectangle also follows the size of the window ("client" is the
    size it was marked in), and as much of it as has the tablet's shape is used.
    """
    return {"kind": kind, "monitor": 0, "rect": None, "exe": "", "class": "",
            "client": None, "fill": False, "keep_shape": True, "nudge": [0, 0],
            "zoom": "auto", "zoom_speed": "normal", "drag": "auto"}


def _good_profile(p):
    def numbers(value, count):
        return (isinstance(value, list) and len(value) == count
                and all(isinstance(n, int) for n in value))
    if not isinstance(p, dict) or p.get("kind") not in ("screen", "area", "window"):
        return None
    clean = new_profile()
    clean.update({k: p[k] for k in clean if k in p})
    if not isinstance(clean["monitor"], int) or not numbers(clean["nudge"], 2):
        return None
    if clean["kind"] != "screen":
        if not numbers(clean["rect"], 4) or clean["rect"][2] < 10 or clean["rect"][3] < 10:
            return None
    if clean["client"] is not None and not numbers(clean["client"], 2):
        return None
    if clean["zoom"] not in ZOOM_KEYS:
        clean["zoom"] = "auto"
    if clean["zoom_speed"] not in ZOOM_SPEEDS:
        clean["zoom_speed"] = "normal"
    if clean["drag"] not in DRAGS:
        clean["drag"] = "auto"
    clean["fill"] = clean["fill"] is True and (clean["kind"] == "area" or bool(clean["client"]))
    return clean


class Settings:
    def __init__(self, path=None):
        self.path = path or os.path.join(folder(), "settings.json")
        self.profiles = {WHOLE_SCREEN: new_profile()}
        self.current = WHOLE_SCREEN
        self.allowed = {}          # device id -> name
        self.live_picture = True
        self.fit_window = True     # shape the program's window like the tablet
        self.open_on_plug = False
        self.program = None        # see launcher.describe_window
        self.usb_tablet = None     # {"id", "name"} of the tablet on the USB cable
        self._load()

    def _load(self):
        try:
            with open(self.path, encoding="utf-8") as f:
                data = json.load(f)
            for name, raw in data.get("profiles", {}).items():
                profile = _good_profile(raw)
                if profile:
                    self.profiles[name] = profile
            if data.get("current") in self.profiles:
                self.current = data["current"]
            self.allowed = {str(k): str(v) for k, v in data.get("allowed", {}).items()}
            if is_good(data.get("program")):
                self.program = data["program"]
            tablet = data.get("usb_tablet")
            if isinstance(tablet, dict) and isinstance(tablet.get("id"), str):
                self.usb_tablet = {"id": tablet["id"], "name": str(tablet.get("name", ""))}
            self.open_on_plug = data.get("open_on_plug") is True
            self.live_picture = data.get("live_picture") is not False
            self.fit_window = data.get("fit_window") is not False
        except FileNotFoundError:
            pass
        except (ValueError, AttributeError, OSError):
            try:                    # keep the unreadable file, start fresh
                os.replace(self.path, self.path + ".broken")
            except OSError:
                pass

    def save(self):
        data = {"profiles": self.profiles, "current": self.current, "allowed": self.allowed,
                "open_on_plug": self.open_on_plug, "program": self.program,
                "usb_tablet": self.usb_tablet, "live_picture": self.live_picture,
                "fit_window": self.fit_window}
        temporary = self.path + ".tmp"
        with open(temporary, "w", encoding="utf-8") as f:
            json.dump(data, f, indent=2)
        os.replace(temporary, self.path)

    @property
    def profile(self):
        return self.profiles[self.current]

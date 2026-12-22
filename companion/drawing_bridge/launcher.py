"""Opens the chosen drawing program, and starts this program with Windows."""

import os
import sys

from . import winapi

RUN_KEY = r"Software\Microsoft\Windows\CurrentVersion\Run"
RUN_NAME = "AsusDrawingBridge"
BACKGROUND = "--background"
SHELL_APP = "shell:AppsFolder\\"


def describe_window(window):
    """What to remember so that this window's program can be opened later."""
    name = window.title.split(" - ")[-1].strip() or window.exe
    app_id = winapi.store_app_id(window.handle)
    if app_id:
        # Paint and other Store apps move to a new folder with every update,
        # so they are opened by their ID and not by their file.
        return {"name": name[:60], "target": SHELL_APP + app_id, "exe": window.exe}
    return {"name": name[:60], "target": winapi.program_path(window.handle), "exe": window.exe}


def describe_file(path):
    path = os.path.normpath(path)
    base, extension = os.path.splitext(os.path.basename(path))
    exe = os.path.basename(path).lower() if extension.lower() == ".exe" else ""
    return {"name": (base[:1].upper() + base[1:])[:60], "target": path, "exe": exe}


def is_good(program):
    return (isinstance(program, dict)
            and all(isinstance(program.get(k), str) for k in ("name", "target", "exe"))
            and bool(program["target"]))


def open_program(program):
    """Opens the program, or brings it to the front if it is already open.

    Returns a sentence saying what happened. Raises OSError with a readable
    message if it cannot be opened.
    """
    if program["exe"]:
        window = winapi.find_window(program["exe"], "")
        if window:
            winapi.bring_to_front(window.handle)
            return "%s was already open." % program["name"]
    target = program["target"]
    if not target.startswith(SHELL_APP) and not os.path.exists(target):
        raise OSError("%s is no longer at %s. Choose it again." % (program["name"], target))
    try:
        os.startfile(target)
    except OSError as error:
        raise OSError("Windows could not open %s: %s" % (program["name"], error.strerror or error))
    return "Opened %s." % program["name"]


def _start_command():
    script = os.path.join(os.path.dirname(os.path.dirname(os.path.abspath(__file__))),
                          "Start Drawing Bridge.pyw")
    python = os.path.join(os.path.dirname(sys.executable), "pythonw.exe")
    if not os.path.exists(python):
        python = sys.executable
    return '"%s" "%s" %s' % (python, script, BACKGROUND)


def starts_with_windows():
    """True when set for this Windows user, wherever this folder was at the time."""
    import winreg
    try:
        with winreg.OpenKey(winreg.HKEY_CURRENT_USER, RUN_KEY) as key:
            return bool(winreg.QueryValueEx(key, RUN_NAME)[0])
    except OSError:
        return False


def start_with_windows(on):
    """Only for this Windows user; needs no administrator rights."""
    import winreg
    with winreg.CreateKey(winreg.HKEY_CURRENT_USER, RUN_KEY) as key:
        if on:
            winreg.SetValueEx(key, RUN_NAME, 0, winreg.REG_SZ, _start_command())
        else:
            try:
                winreg.DeleteValue(key, RUN_NAME)
            except FileNotFoundError:
                pass

"""The companion's window."""

import logging
import logging.handlers
import os
import platform
import socket
import sys
import threading
import time
import tkinter as tk
from collections import deque
from tkinter import filedialog, messagebox, simpledialog, ttk

from . import APP_NAME, APP_VERSION, launcher, protocol, selftest, settings as store, usb, winapi
from .bridge import Bridge
from .mapping import Rect
from .overlay import AreaOverlay

log = logging.getLogger("bridge.app")

BACK, CARD, LINE = "#151a21", "#1e2630", "#31404f"
TEXT, SOFT = "#e8edf2", "#9fb0c0"
GOOD, WARN, BAD, PLAIN = "#2f9e78", "#c98a1b", "#c2503f", "#3a4858"


def local_addresses():
    """This PC's network addresses, the most likely one first."""
    found = []
    try:
        s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
        s.connect(("192.0.2.1", 9))      # sends nothing, only picks a route
        found.append(s.getsockname()[0])
        s.close()
    except OSError:
        pass
    try:
        found += socket.gethostbyname_ex(socket.gethostname())[2]
    except OSError:
        pass
    unique = [a for a in dict.fromkeys(found) if not a.startswith(("127.", "169.254.", "0."))]
    return unique or ["no network found"]


class RecentLog(logging.Handler):
    def __init__(self):
        super().__init__(logging.INFO)
        self.lines = deque(maxlen=200)
        self.count = 0
        self.setFormatter(logging.Formatter("%(asctime)s  %(message)s", "%H:%M:%S"))

    def emit(self, record):
        self.lines.append(self.format(record))
        self.count += 1


class App:
    def __init__(self, root, bridge, recent):
        self.root, self.bridge, self.recent = root, bridge, recent
        self.settings = bridge.settings
        self.shown_log = -1
        self.overlay = None
        self.testing = False
        root.title(APP_NAME)
        root.configure(bg=BACK)
        root.minsize(760, 640)
        root.protocol("WM_DELETE_WINDOW", self.quit)
        root.report_callback_exception = self.callback_error
        self._style()
        self._header()
        tabs = ttk.Notebook(root)
        tabs.pack(fill="both", expand=True, padx=16, pady=(0, 16))
        self.tabs = tabs
        self.setup_page = self._page("Set up")
        self.test_page = self._page("Test")
        self.usb_page = self._page("USB")
        self.numbers_page = self._page("Diagnostics")
        self._build_setup()
        self._build_test()
        self._build_usb()
        self._build_numbers()
        self.refresh_profiles()
        self.watcher = usb.PlugWatcher()
        self.learning = None            # USB list from before the tablet was plugged in
        self.next_look = 0
        self.refresh_usb()
        self.tick()

    # ----- building blocks -----

    def _style(self):
        style = ttk.Style()
        style.theme_use("clam")
        style.configure(".", background=CARD, foreground=TEXT, font=("Segoe UI", 10),
                        bordercolor=LINE, lightcolor=CARD, darkcolor=CARD, fieldbackground=BACK)
        style.configure("TNotebook", background=BACK, borderwidth=0)
        style.configure("TNotebook.Tab", background=BACK, foreground=SOFT, padding=(18, 8))
        style.map("TNotebook.Tab", background=[("selected", CARD)], foreground=[("selected", TEXT)],
                  padding=[("selected", (18, 8))], expand=[("selected", (0, 0, 0, 0))])
        style.configure("Head.TLabel", font=("Segoe UI", 13, "bold"))
        style.configure("Soft.TLabel", foreground=SOFT)
        style.configure("Address.TLabel", font=("Consolas", 18, "bold"), foreground="#5fe0b0")
        style.map("TCheckbutton", background=[("active", CARD)])
        style.map("TCombobox", fieldbackground=[("readonly", BACK)], foreground=[("readonly", TEXT)],
                  selectbackground=[("readonly", BACK)], selectforeground=[("readonly", TEXT)])
        self.root.option_add("*TCombobox*Listbox.background", BACK)
        self.root.option_add("*TCombobox*Listbox.foreground", TEXT)
        style.configure("Treeview", background=BACK, fieldbackground=BACK, foreground=TEXT, rowheight=24)

    def _page(self, title):
        page = ttk.Frame(self.tabs, padding=20)
        self.tabs.add(page, text=title)
        return page

    def _button(self, parent, text, command, colour=PLAIN, big=False):
        return tk.Button(parent, text=text, command=command, bg=colour, fg="white", relief="flat",
                         activebackground=colour, activeforeground="white", cursor="hand2",
                         disabledforeground="#8896a4", padx=22 if big else 14, pady=12 if big else 6,
                         font=("Segoe UI", 13 if big else 10, "bold"), borderwidth=0)

    def _header(self):
        head = tk.Frame(self.root, bg=BACK)
        head.pack(fill="x", padx=20, pady=16)
        self.dot = tk.Canvas(head, width=18, height=18, bg=BACK, highlightthickness=0)
        self.dot.pack(side="left", padx=(0, 12))
        self.dot_shape = self.dot.create_oval(2, 2, 16, 16, fill=BAD, outline="")
        self.start_button = self._button(head, "Start drawing", self.toggle, GOOD, big=True)
        self.start_button.pack(side="right")
        words = tk.Frame(head, bg=BACK)
        words.pack(side="left", fill="x", expand=True)
        self.status = tk.Label(words, bg=BACK, fg=TEXT, anchor="w", font=("Segoe UI", 14, "bold"))
        self.status.pack(fill="x")
        self.detail = tk.Label(words, bg=BACK, fg=SOFT, anchor="w", justify="left",
                               font=("Segoe UI", 10), wraplength=480)
        self.detail.pack(fill="x")

    def _build_setup(self):
        page = self.setup_page
        ttk.Label(page, text="1.  Connect the tablet", style="Head.TLabel").pack(anchor="w")
        ttk.Label(page, style="Soft.TLabel", justify="left", text=(
            "On the tablet open Tablet mode and press Find my PC. "
            "If it finds nothing, type this address:")).pack(anchor="w", pady=(4, 0))
        self.address = ttk.Label(page, style="Address.TLabel")
        self.address.pack(anchor="w", pady=(4, 6))
        self.allow_row = tk.Frame(page, bg=WARN)
        self.allow_text = tk.Label(self.allow_row, bg=WARN, fg="white", font=("Segoe UI", 11, "bold"))
        self.allow_text.pack(side="left", padx=12, pady=10)
        self._button(self.allow_row, "Allow", self.bridge.allow_tablet, GOOD).pack(
            side="right", padx=10, pady=8)
        self.after_allow = ttk.Label(page, text="2.  Choose where to draw", style="Head.TLabel")
        self.after_allow.pack(anchor="w", pady=(18, 0))
        row = ttk.Frame(page)
        row.pack(fill="x", pady=8)
        self.profile_box = ttk.Combobox(row, state="readonly", width=32, font=("Segoe UI", 11))
        self.profile_box.pack(side="left")
        self.profile_box.bind("<<ComboboxSelected>>", self.choose_profile)
        self.delete_button = self._button(row, "Delete", self.delete_profile)
        self.delete_button.pack(side="left", padx=8)
        row = ttk.Frame(page)
        row.pack(fill="x", pady=4)
        self._button(row, "Set up a drawing program...", self.pick_window, GOOD).pack(side="left")
        self._button(row, "Mark an area of the screen...", self.pick_area).pack(side="left", padx=8)
        self.where = ttk.Label(page, style="Soft.TLabel", wraplength=680, justify="left")
        self.where.pack(anchor="w", pady=(6, 10))

        options = ttk.Frame(page)
        options.pack(fill="x")
        self.keep = tk.BooleanVar()
        ttk.Checkbutton(options, text="Keep shapes true (a circle stays a circle)",
                        variable=self.keep, command=self.change_keep).grid(
                            row=0, column=0, columnspan=6, sticky="w", pady=4)
        self.live = tk.BooleanVar(value=self.settings.live_picture)
        ttk.Checkbutton(options, text="Show a live picture on the tablet (while drawing is started)",
                        variable=self.live, command=self.change_live).grid(
                            row=2, column=0, columnspan=6, sticky="w", pady=4)
        self.fit = tk.BooleanVar(value=self.settings.fit_window)
        self.fit_box = ttk.Checkbutton(
            options, text="Fit the program's window to the tablet when I press Start drawing",
            variable=self.fit, command=self.change_fit)
        self.monitor_label = ttk.Label(options, text="Monitor")
        self.monitor_box = ttk.Combobox(options, state="readonly", width=26, font=("Segoe UI", 11))
        self.monitor_box.bind("<<ComboboxSelected>>", self.change_monitor)
        self.nudge_label = ttk.Label(options, text="Fine adjustment")
        self.nudge_buttons = ttk.Frame(options)
        for text, dx, dy in (("Left", -1, 0), ("Right", 1, 0), ("Up", 0, -1), ("Down", 0, 1)):
            self._button(self.nudge_buttons, text,
                         lambda dx=dx, dy=dy: self.nudge(dx, dy)).pack(side="left", padx=(0, 6))
        self.nudge_value = ttk.Label(self.nudge_buttons, style="Soft.TLabel")
        self.nudge_value.pack(side="left", padx=6)

        ttk.Label(options, text="Pinch to zoom").grid(row=4, column=0, sticky="w", pady=4)
        row = ttk.Frame(options)
        row.grid(row=4, column=1, sticky="w", padx=10)
        self.zoom_box = ttk.Combobox(row, state="readonly", width=28, font=("Segoe UI", 11))
        self.zoom_box.pack(side="left")
        self.zoom_box.bind("<<ComboboxSelected>>", self.change_zoom)
        self.speed_box = ttk.Combobox(row, state="readonly", width=9, font=("Segoe UI", 11),
                                      values=[s.capitalize() for s in store.ZOOM_SPEEDS])
        self.speed_box.pack(side="left", padx=8)
        self.speed_box.bind("<<ComboboxSelected>>", self.change_zoom)

        ttk.Label(options, text="Two-finger drag").grid(row=5, column=0, sticky="w", pady=4)
        self.drag_box = ttk.Combobox(options, state="readonly", width=28, font=("Segoe UI", 11))
        self.drag_box.grid(row=5, column=1, sticky="w", padx=10)
        self.drag_box.bind("<<ComboboxSelected>>", self.change_zoom)

        ttk.Label(page, text="3.  Press Start drawing", style="Head.TLabel").pack(
            anchor="w", pady=(18, 0))
        ttk.Label(page, style="Soft.TLabel", wraplength=680, justify="left", text=(
            "Pick a brush in the drawing program with the mouse as usual, then draw on the tablet. "
            "The mouse keeps working. Touches do nothing after you press Stop.")).pack(anchor="w")

    def _build_test(self):
        page = self.test_page
        ttk.Label(page, text="Practice page", style="Head.TLabel").pack(anchor="w")
        ttk.Label(page, style="Soft.TLabel", wraplength=680, justify="left", text=(
            "While this page is open and drawing is started, the tablet draws here. Every stroke "
            "gets its own colour, so joined strokes are easy to spot. The automatic check sends 24 "
            "separate strokes through every step, including Windows itself, and counts what "
            "arrives. Keep your hand off the mouse while it runs.")).pack(anchor="w", pady=(2, 8))
        row = ttk.Frame(page)
        row.pack(fill="x", pady=(0, 8))
        self.test_button = self._button(row, "Run automatic check", self.run_test, GOOD)
        self.test_button.pack(side="left")
        self._button(row, "Clear", self.clear_practice).pack(side="left", padx=8)
        self.test_result = ttk.Label(row, wraplength=420, justify="left")
        self.test_result.pack(side="left", padx=8)
        self.practice = tk.Canvas(page, bg="white", highlightthickness=1, highlightbackground=LINE,
                                  cursor="crosshair", height=200)
        self.practice.pack(fill="both", expand=True)
        self.practice.bind("<Button-1>", self.practice_down)
        self.practice.bind("<B1-Motion>", self.practice_move)
        self.practice.bind("<ButtonRelease-1>", self.practice_up)
        self.practice.bind("<Configure>", lambda e: self.aim_at_practice())
        self.tabs.bind("<<NotebookTabChanged>>", lambda e: self.aim_at_practice())
        self.root.bind("<Configure>", self.window_moved)
        self.clear_practice()

    def _build_usb(self):
        page = self.usb_page
        ttk.Label(page, text="Open a drawing program when the tablet is plugged in",
                  style="Head.TLabel").pack(anchor="w")
        ttk.Label(page, style="Soft.TLabel", wraplength=680, justify="left", text=(
            "The USB cable is the signal, and charges the tablet. Drawing itself still goes "
            "over Wi-Fi.")).pack(anchor="w", pady=(2, 14))

        ttk.Label(page, text="1.  Your tablet", style="Head.TLabel").pack(anchor="w")
        self.usb_tablet_text = ttk.Label(page, style="Soft.TLabel", wraplength=680, justify="left")
        self.usb_tablet_text.pack(anchor="w", pady=4)
        self.learn_button = self._button(page, "Recognise my tablet...", self.learn_tablet)
        self.learn_button.pack(anchor="w")

        ttk.Label(page, text="2.  The program to open", style="Head.TLabel").pack(
            anchor="w", pady=(18, 0))
        self.program_text = ttk.Label(page, style="Soft.TLabel", wraplength=680, justify="left")
        self.program_text.pack(anchor="w", pady=4)
        row = ttk.Frame(page)
        row.pack(anchor="w")
        self._button(row, "Choose from open programs...", self.pick_program).pack(side="left")
        self._button(row, "Browse...", self.browse_program).pack(side="left", padx=8)
        self.try_button = self._button(row, "Try it now", self.open_program)
        self.try_button.pack(side="left")

        ttk.Label(page, text="3.  Switch it on", style="Head.TLabel").pack(anchor="w", pady=(18, 0))
        self.open_on_plug = tk.BooleanVar()
        self.plug_check = ttk.Checkbutton(page, variable=self.open_on_plug, command=self.change_plug,
                                          text="Open the program when I plug in the tablet")
        self.plug_check.pack(anchor="w", pady=4)
        self.with_windows = tk.BooleanVar(value=winapi.IS_WINDOWS and launcher.starts_with_windows())
        ttk.Checkbutton(page, variable=self.with_windows, command=self.change_with_windows,
                        text="Start Drawing Bridge with Windows, minimised").pack(anchor="w", pady=4)
        ttk.Label(page, style="Soft.TLabel", wraplength=680, justify="left", text=(
            "Drawing Bridge has to be running to notice the cable, so switch on both.")).pack(anchor="w")
        self.usb_result = ttk.Label(page, wraplength=680, justify="left")
        self.usb_result.pack(anchor="w", pady=(16, 0))

    def _build_numbers(self):
        page = self.numbers_page
        ttk.Label(page, text="Where a stroke goes wrong", style="Head.TLabel").pack(anchor="w")
        ttk.Label(page, style="Soft.TLabel", wraplength=680, justify="left", text=(
            "Between strokes, these should match: tablet started and ended, finger down and up, "
            "mouse pressed and released. The first pair that differs shows where the fault is."
        )).pack(anchor="w", pady=(2, 8))
        self.table = ttk.Treeview(page, columns=("value",), show="tree", height=12, selectmode="none")
        self.table.column("#0", width=420)
        self.table.column("value", width=120, anchor="e")
        self.table.pack(fill="x")
        for name, value in self.bridge.report():
            self.table.insert("", "end", iid=name, text=name, values=(value,))
        self.log_box = tk.Text(page, height=7, bg=BACK, fg=SOFT, relief="flat", state="disabled",
                               font=("Consolas", 9), wrap="word")
        self.log_box.pack(fill="both", expand=True, pady=10)
        self._button(page, "Save a report...", self.save_report).pack(anchor="w")

    # ----- status -----

    def tick(self):
        try:
            self.update_status()
            self.look_at_usb(time.monotonic())
        finally:
            self.root.after(200, self.tick)

    def update_status(self):
        bridge, server = self.bridge, self.bridge.server
        hello = server.hello
        colour, title, detail = BAD, "No tablet connected", bridge.last_disconnect and (
            "Last connection: %s." % bridge.last_disconnect)
        if hello:
            state, note = bridge.state()
            colour, title, detail = {
                "pending": (WARN, "New tablet waiting", "Press Allow below if this is your tablet."),
                "paused": (WARN, "Tablet connected", "Press Start drawing when you are ready."),
                "blocked": (WARN, "Not drawing", note),
                "drawing": (GOOD, "Drawing", "%s at %s" % (hello.name, server.peer)),
            }[state]
        elif server.last_error:
            detail = server.last_error
        self.dot.itemconfigure(self.dot_shape, fill=colour)
        self.status.configure(text=title)
        self.detail.configure(text=detail or "Waiting for the tablet to connect.")
        self.start_button.configure(text="Stop" if bridge.drawing else "Start drawing",
                                    bg=BAD if bridge.drawing else GOOD,
                                    activebackground=BAD if bridge.drawing else GOOD,
                                    state="disabled" if self.testing else "normal")
        waiting = bool(hello) and not self.testing and not bridge.is_allowed(hello)
        if waiting:
            self.allow_text.configure(text="Let \"%s\" at %s control the mouse and see the picture?"
                                      % (hello.name, server.peer))
            if not self.allow_row.winfo_ismapped():
                self.allow_row.pack(fill="x", before=self.after_allow)
        elif self.allow_row.winfo_ismapped():
            self.allow_row.pack_forget()
        now = time.monotonic()
        if now - getattr(self, "addresses_at", -100) > 10:
            self.addresses_at = now
            self.address.configure(text="   or   ".join(local_addresses()[:3]))
        if self.tabs.select() == str(self.numbers_page):
            for name, value in bridge.report():
                self.table.item(name, values=(value,))
            if self.recent.count != self.shown_log:
                self.shown_log = self.recent.count
                self.log_box.configure(state="normal")
                self.log_box.delete("1.0", "end")
                self.log_box.insert("end", "\n".join(self.recent.lines))
                self.log_box.see("end")
                self.log_box.configure(state="disabled")

    def toggle(self):
        if self.bridge.drawing:
            self.bridge.stop_drawing()
            return
        _, handle, problem = self.bridge.find_target()
        if problem:
            messagebox.showwarning(APP_NAME, problem + ".", parent=self.root)
            return
        if self.bridge._override is None:
            self.bridge.fit_window()
        self.bridge.start_drawing()
        if handle:
            winapi.bring_to_front(handle)
            target = self.bridge.find_target()[0]
            ours = Rect(self.root.winfo_rootx(), self.root.winfo_rooty(),
                        self.root.winfo_width(), self.root.winfo_height())
            if target and target.intersect(ours).width and target.intersect(ours).height:
                self.root.iconify()         # it would be in the way of the page
        self.update_status()

    # ----- profiles -----

    def refresh_profiles(self):
        s = self.settings
        self.profile_box.configure(values=list(s.profiles))
        self.profile_box.set(s.current)
        profile = s.profile
        self.keep.set(profile["keep_shape"])
        self.delete_button.configure(
            state="disabled" if s.current == store.WHOLE_SCREEN else "normal")
        for widget in (self.monitor_label, self.monitor_box, self.nudge_label, self.nudge_buttons,
                       self.fit_box):
            widget.grid_forget()
        if profile["kind"] == "screen":
            screens = winapi.monitors()
            self.monitor_box.configure(values=[
                "%d:  %d x %d%s" % (i + 1, r.width, r.height, "  (main)" if i == 0 else "")
                for i, r in enumerate(screens)])
            if profile["monitor"] < len(screens):
                self.monitor_box.current(profile["monitor"])
            self.monitor_label.grid(row=1, column=0, sticky="w", pady=4)
            self.monitor_box.grid(row=1, column=1, sticky="w", padx=10)
            text = ("The tablet covers one whole monitor, so everything on it is small. To make your "
                    "page fill the tablet, press \"Set up a drawing program...\".")
        else:
            self.nudge_label.grid(row=1, column=0, sticky="w", pady=4)
            self.nudge_buttons.grid(row=1, column=1, sticky="w", padx=10)
            self.nudge_value.configure(text="%+d, %+d pixels" % tuple(profile["nudge"]))
            size = "%d x %d pixels" % tuple(profile["rect"][2:])
            if profile["kind"] == "area":
                text = "A fixed area of the screen, %s." % size
            elif profile["fill"]:
                self.fit_box.grid(row=3, column=0, columnspan=6, sticky="w", pady=4)
                text = ("The space for the page in %s. The tablet shows what the window shows, also "
                        "after zooming, scrolling, moving or resizing it." % profile["exe"])
            else:
                text = ("An area of %s inside %s, marked with an older version. Set it up again and it "
                        "will fill the tablet and follow the window's size." % (size, profile["exe"]))
        self.where.configure(text=text)
        automatic = drag = "Automatic"
        if profile["kind"] == "window":
            automatic += " (%s)" % self.ZOOMS[store.usual_zoom(profile["exe"])]
            drag += " (%s)" % self.DRAGS[store.usual_drag(profile["exe"])].lower()
        self.drag_box.configure(values=[drag] + list(self.DRAGS.values()))
        self.drag_box.current(0 if profile["drag"] == "auto"
                              else 1 + list(self.DRAGS).index(profile["drag"]))
        self.zoom_box.configure(values=[automatic] + list(self.ZOOMS.values()))
        self.zoom_box.current(0 if profile["zoom"] == "auto"
                              else 1 + list(self.ZOOMS).index(profile["zoom"]))
        self.speed_box.set(profile["zoom_speed"].capitalize())

    def _changed(self):
        self.settings.save()
        self.bridge.profile_changed()
        self.refresh_profiles()

    def choose_profile(self, event=None):
        self.settings.current = self.profile_box.get()
        self.profile_box.selection_clear()
        self._changed()

    def delete_profile(self):
        name = self.settings.current
        if name != store.WHOLE_SCREEN and messagebox.askyesno(
                APP_NAME, "Delete the setup \"%s\"?" % name, parent=self.root):
            del self.settings.profiles[name]
            self.settings.current = store.WHOLE_SCREEN
            self._changed()

    def change_keep(self):
        self.settings.profile["keep_shape"] = self.keep.get()
        self._changed()

    def change_live(self):
        self.settings.live_picture = self.live.get()
        self.settings.save()

    ZOOMS = {"ctrl": "Ctrl + wheel", "alt": "Alt + wheel", "wheel": "Wheel"}
    DRAGS = {"middle": "Middle mouse button", "scroll": "Scrolling"}

    def change_zoom(self, event=None):
        self.settings.profile["zoom"] = (["auto"] + list(self.ZOOMS))[self.zoom_box.current()]
        self.settings.profile["zoom_speed"] = self.speed_box.get().lower()
        self.settings.profile["drag"] = (["auto"] + list(self.DRAGS))[self.drag_box.current()]
        for box in (self.zoom_box, self.speed_box, self.drag_box):
            box.selection_clear()
        self.settings.save()

    def change_fit(self):
        self.settings.fit_window = self.fit.get()
        self.settings.save()

    def change_monitor(self, event=None):
        self.settings.profile["monitor"] = self.monitor_box.current()
        self._changed()

    def nudge(self, dx, dy):
        n = self.settings.profile["nudge"]
        self.settings.profile["nudge"] = [n[0] + dx, n[1] + dy]
        self._changed()

    def pick_area(self):
        self.mark_area(None)

    def pick_window(self):
        self.choose_window("Choose the drawing program", "Open a picture or a new page in it first.",
                           "Next: mark the drawing space", self.mark_area)

    def choose_window(self, title, advice, button, chosen):
        found = winapi.windows()
        if not found:
            messagebox.showinfo(APP_NAME, "Open your drawing program first, then try again.",
                                parent=self.root)
            return
        dialog = tk.Toplevel(self.root, bg=CARD, padx=18, pady=18)
        dialog.title(title)
        dialog.transient(self.root)
        dialog.geometry("+%d+%d" % (self.root.winfo_rootx() + 60, self.root.winfo_rooty() + 80))
        tk.Label(dialog, text=advice, bg=CARD, fg=TEXT,
                 font=("Segoe UI", 11)).pack(anchor="w", pady=(0, 8))
        box = tk.Listbox(dialog, width=70, height=min(12, len(found)), bg=BACK, fg=TEXT,
                         font=("Segoe UI", 11), selectbackground=GOOD, relief="flat",
                         highlightthickness=0, activestyle="none")
        for window in found:
            box.insert("end", "  %s" % window.title[:80])
        box.selection_set(0)
        box.pack()

        def choose(event=None):
            if box.curselection():
                window = found[box.curselection()[0]]
                dialog.destroy()
                chosen(window)
        box.bind("<Double-Button-1>", choose)
        self._button(dialog, button, choose, GOOD).pack(anchor="e", pady=(12, 0))
        dialog.grab_set()

    def mark_area(self, window):
        if self.overlay:
            return
        if self.bridge.drawing:
            self.bridge.stop_drawing()
        if window:
            winapi.bring_to_front(window.handle)
            if self.settings.fit_window:
                winapi.unmaximise(window.handle)    # its edges change, so do that before marking
        self.root.iconify()
        # Give Windows time to redraw the drawing program before covering it.
        self.root.after(500, lambda: self._open_overlay(window))

    def _open_overlay(self, window):
        client = winapi.client_rect(window.handle) if window else None
        if window and client is None:
            self.root.deiconify()
            messagebox.showwarning(APP_NAME, "That window has closed or is minimised.", parent=self.root)
            return
        screens = winapi.monitors()
        left, top = min(r.left for r in screens), min(r.top for r in screens)
        desktop = Rect(left, top, max(r.right for r in screens) - left,
                       max(r.bottom for r in screens) - top)
        base = client or screens[0]
        guess = Rect(base.left + base.width // 5, base.top + base.height // 5,
                     base.width * 3 // 5, base.height * 3 // 5)
        if window:
            text = ("Drag a box over ALL the space where your page can appear, right up to the\n"
                    "toolbars and scroll bars, not only the page. Drag its edges to adjust it.")
        else:
            text = ("Drag a box over the part of the screen to draw in. It keeps the\n"
                    "shape of the tablet. Drag its edges to adjust it.")
        self.overlay = AreaOverlay(self.root, desktop, guess,
                                   lambda rect: self._area_marked(window, client, rect),
                                   text, None if window else self.bridge.tablet_ratio)

    def _area_marked(self, window, client, rect):
        self.overlay = None
        self.root.deiconify()
        self.root.lift()
        if rect is None:
            return
        profile = store.new_profile("window" if window else "area")
        profile["fill"] = True
        suggestion = "Screen area"
        if window:
            rect = rect.moved(-client.left, -client.top)
            profile.update(exe=window.exe, client=[client.width, client.height])
            profile["class"] = window.klass
            suggestion = os.path.splitext(window.exe)[0].capitalize() or "Drawing program"
        profile["rect"] = [int(v) for v in rect]
        name = simpledialog.askstring(APP_NAME, "Name for this setup:", initialvalue=suggestion,
                                      parent=self.root)
        name = (name or suggestion).strip()[:40] or suggestion
        if name == store.WHOLE_SCREEN:
            name = suggestion
        self.settings.profiles[name] = profile
        self.settings.current = name
        self._changed()

    # ----- practice page and automatic check -----

    def aim_at_practice(self):
        """The practice page is the target for as long as it is on show."""
        if self.testing:
            return
        showing = self.tabs.select() == str(self.test_page)
        rect = self.practice_rect() if showing else None
        if rect != self.bridge._override:
            self.bridge.use_test_target(rect)

    def window_moved(self, event):
        if event.widget is self.root:
            self.aim_at_practice()

    def practice_rect(self):
        c = self.practice
        if c.winfo_width() < 50 or c.winfo_height() < 50:
            return None
        return Rect(c.winfo_rootx() + 2, c.winfo_rooty() + 2, c.winfo_width() - 4,
                    c.winfo_height() - 4)

    def clear_practice(self):
        self.practice.delete("all")
        self.practice_last = None
        self.practice_log = []

    def practice_down(self, event):
        self.practice_log.append(["down", event.x, event.y])
        self.practice_last = (event.x, event.y)
        colours = ("#1a6fd1", "#d1481a", "#2b9348", "#8a35c2", "#c21f6b", "#8a6d00")
        self.practice_colour = colours[sum(e[0] == "down" for e in self.practice_log) % len(colours)]
        self.practice.create_oval(event.x - 3, event.y - 3, event.x + 3, event.y + 3,
                                  fill=self.practice_colour, outline="")

    def practice_move(self, event):
        self.practice_log.append(["move", event.x, event.y])
        if self.practice_last:
            self.practice.create_line(*self.practice_last, event.x, event.y, width=3,
                                      fill=self.practice_colour, capstyle="round")
            self.practice_last = (event.x, event.y)

    def practice_up(self, event):
        self.practice_log.append(["up", event.x, event.y])
        self.practice_last = None

    def run_test(self):
        bridge = self.bridge
        if bridge.server.is_connected:
            self.test_result.configure(text="Disconnect the tablet first, then run the check.")
            return
        rect = self.practice_rect()
        self.clear_practice()
        self.testing = True
        self.test_button.configure(state="disabled")
        self.test_result.configure(text="Checking...")
        self.root.lift()
        self.root.attributes("-topmost", True)
        self.was_allowed = selftest.DEVICE in self.settings.allowed
        self.settings.allowed[selftest.DEVICE] = "Self-test"     # never saved
        bridge.use_test_target(rect)
        bridge.start_drawing()
        self.root.after(300, self._test_connect)

    def _test_connect(self):
        try:
            self.test_tablet = selftest.FakeTablet(self.bridge.server.port)
        except OSError as error:
            self._test_done("The check could not connect: %s" % error)
            return
        self.root.after(300, self._test_draw)

    def _test_draw(self):
        self.test_thread = threading.Thread(
            target=selftest.draw_test_strokes, args=(self.test_tablet,), daemon=True)
        self.test_thread.start()
        self.test_deadline = time.monotonic() + 15
        self._test_wait()

    def _test_wait(self):
        ups = sum(e[0] == "up" for e in self.practice_log)
        if (self.test_thread.is_alive() or ups < 24) and time.monotonic() < self.test_deadline:
            self.root.after(50, self._test_wait)
            return
        self.root.after(200, lambda: self._test_done(self.judge_test()))

    def judge_test(self, count=24):
        """Check what Windows really delivered, not what was sent."""
        strokes, current, longest = [], None, 0
        for kind, x, y in self.practice_log:
            if kind == "down":
                if current is not None:
                    return "FAILED: two strokes were joined."
                current = [(x, y)]
            elif current is not None:
                current.append((x, y))
                if kind == "up":
                    strokes.append(current)
                    current = None
        if current is not None:
            return "FAILED: the mouse button stayed down."
        for stroke in strokes:
            xs = [p[0] for p in stroke]
            longest = max(longest, max(xs) - min(xs))
        if len(strokes) != count:
            return "FAILED: sent %d strokes, %d arrived." % (count, len(strokes))
        if longest > self.practice.winfo_width() / 6:
            return "FAILED: a stroke reached into the next one."
        return "PASSED: %d strokes sent, %d arrived, all separate." % (count, len(strokes))

    def _test_done(self, result):
        tablet = getattr(self, "test_tablet", None)
        if tablet:
            tablet.close()
            self.test_tablet = None
        self.bridge.stop_drawing("self-test finished")
        self.bridge.server.disconnect("self-test finished")
        self.root.after(500, lambda: setattr(self.bridge, "last_disconnect", ""))
        if not self.was_allowed:
            self.settings.allowed.pop(selftest.DEVICE, None)
        self.root.attributes("-topmost", False)
        self.testing = False
        self.test_button.configure(state="normal")
        self.test_result.configure(text=result)
        log.info("Automatic check: %s", result)
        self.aim_at_practice()

    # ----- opening a program when the tablet is plugged in -----

    def refresh_usb(self):
        s = self.settings
        self.usb_tablet_text.configure(text=(
            "%s, %s." % (s.usb_tablet["name"] or "Tablet",
                         "plugged in now" if self.watcher.present else "not plugged in")
            if s.usb_tablet else "Not set yet."))
        self.program_text.configure(text=s.program["name"] if s.program else "Not chosen yet.")
        ready = bool(s.program and s.usb_tablet)
        self.try_button.configure(state="normal" if s.program else "disabled")
        self.plug_check.configure(state="normal" if ready else "disabled")
        self.open_on_plug.set(s.open_on_plug and ready)

    def look_at_usb(self, now):
        s = self.settings
        waiting = self.learning is not None
        if now < self.next_look or not (waiting or s.usb_tablet):
            return
        self.next_look = now + (0.5 if waiting else 1.5)
        devices = usb.connected()
        if waiting:
            self._learn_from(devices, now)
            return
        was = self.watcher.present
        plugged_in = self.watcher.look(devices, s.usb_tablet["id"], now)
        if self.watcher.present != was:
            self.refresh_usb()
        if plugged_in and s.open_on_plug and s.program:
            log.info("Tablet plugged in")
            self.open_program()

    def learn_tablet(self):
        if self.learning is not None:
            self._stop_learning("Stopped.")
            return
        devices = usb.connected()
        if devices is None:
            self.usb_result.configure(text="Windows did not list the USB devices. Try again.")
            return
        self.learning = {d.id for d in devices}
        self.learn_until = time.monotonic() + 60
        self.learn_button.configure(text="Stop looking")
        self.usb_result.configure(text=(
            "Plug the tablet in now. If it is plugged in already, unplug it, wait a moment, "
            "and plug it in again."))

    def _learn_from(self, devices, now):
        if devices is None:
            return
        fresh = [d for d in devices if d.id not in self.learning]
        self.learning &= {d.id for d in devices}     # unplugged ones count as new next time
        if len(fresh) == 1:
            device = fresh[0]
            self.settings.usb_tablet = {"id": device.id, "name": device.name}
            self.settings.save()
            self.watcher.forget()                    # do not open anything for this one
            log.info("Tablet recognised on USB: %s (%s)", device.name, device.id)
            self._stop_learning("Recognised: %s." % (device.name or "a USB device"))
        elif fresh:
            self._stop_learning("Several devices appeared at once. Plug in only the tablet.")
        elif now > self.learn_until:
            self._stop_learning("Nothing new was plugged in. Try another cable: some only charge.")

    def _stop_learning(self, message):
        self.learning = None
        self.learn_button.configure(text="Recognise my tablet...")
        self.usb_result.configure(text=message)
        self.refresh_usb()

    def _use_program(self, program):
        if not launcher.is_good(program):
            self.usb_result.configure(text="Windows does not say where that program is. Use Browse.")
            return
        self.settings.program = program
        self.settings.save()
        self.usb_result.configure(text="")
        self.refresh_usb()

    def pick_program(self):
        self.choose_window("Choose the program to open", "Open the drawing program first, "
                           "so that it is in this list.", "Use this program",
                           lambda window: self._use_program(launcher.describe_window(window)))

    def browse_program(self):
        path = filedialog.askopenfilename(parent=self.root, title="Choose the program to open",
                                          filetypes=[("Programs and shortcuts", "*.exe *.lnk")])
        if path:
            self._use_program(launcher.describe_file(path))

    def open_program(self):
        try:
            message = launcher.open_program(self.settings.program)
        except OSError as error:
            message = str(error)
        log.info("%s", message)
        self.usb_result.configure(text=message)

    def change_plug(self):
        self.settings.open_on_plug = self.open_on_plug.get()
        self.settings.save()

    def change_with_windows(self):
        try:
            launcher.start_with_windows(self.with_windows.get())
        except OSError as error:
            self.with_windows.set(not self.with_windows.get())
            self.usb_result.configure(text="Windows did not allow that: %s" % error)

    # ----- the rest -----

    def save_report(self):
        path = filedialog.asksaveasfilename(parent=self.root, defaultextension=".txt",
                                            initialfile="drawing-bridge-report.txt")
        if not path:
            return
        lines = ["%s %s" % (APP_NAME, APP_VERSION), platform.platform(),
                 "Python %s" % sys.version, "Monitors: %s" % winapi.monitors(),
                 "Setup: %s %s" % (self.settings.current, self.settings.profile), ""]
        lines += ["%-46s %s" % row for row in self.bridge.report()] + [""] + list(self.recent.lines)
        try:
            with open(path, "w", encoding="utf-8") as f:
                f.write("\n".join(lines) + "\n")
        except OSError as error:
            messagebox.showerror(APP_NAME, "The report could not be saved: %s" % error, parent=self.root)

    def callback_error(self, kind, value, trace):
        log.error("Unexpected error", exc_info=(kind, value, trace))
        self.bridge.stop_drawing("error in the companion")
        messagebox.showerror(APP_NAME, "Something went wrong, so drawing was stopped.\n\n%s" % value,
                             parent=self.root)

    def quit(self):
        self.bridge.close()
        self.root.destroy()


def set_up_logging():
    recent = RecentLog()
    top = logging.getLogger("bridge")
    top.setLevel(logging.DEBUG)
    top.addHandler(recent)
    file = logging.handlers.RotatingFileHandler(
        os.path.join(store.folder(), "bridge.log"), maxBytes=500_000, backupCount=2, encoding="utf-8")
    file.setFormatter(logging.Formatter("%(asctime)s %(levelname)s %(name)s %(message)s"))
    top.addHandler(file)
    return recent


def main():
    winapi.prepare_process()
    recent = set_up_logging()
    root = tk.Tk()
    root.withdraw()
    with winapi.single_instance() as first:
        if not first:
            messagebox.showinfo(APP_NAME, "It is already running. Look for it on the taskbar.")
            return
        try:
            bridge = Bridge(store.Settings())
        except OSError as error:
            log.error("Could not start: %s", error)
            messagebox.showerror(APP_NAME, (
                "Port %d is in use by another program, so the tablet cannot connect.\n\n"
                "Close the old sketchpad receiver if it is running, then try again.\n\n%s")
                % (protocol.TCP_PORT, error))
            return
        try:
            log.info("%s %s started", APP_NAME, APP_VERSION)
            App(root, bridge, recent)
            if launcher.BACKGROUND in sys.argv:
                root.iconify()
            else:
                root.deiconify()
            if winapi.IS_WINDOWS and launcher.starts_with_windows():
                launcher.start_with_windows(True)     # this folder may have been moved
            root.mainloop()
        finally:
            bridge.close()       # whatever happens, the button is released


if __name__ == "__main__":
    main()

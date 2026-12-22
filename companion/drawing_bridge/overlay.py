"""Full-desktop overlay for marking the drawing area with the mouse."""

import tkinter as tk

from .mapping import Rect, fitted, snapped

EDGE = 14
SMALLEST = 40


class AreaOverlay:
    """Drag to mark a rectangle, drag its edges or middle to adjust, then Save."""

    def __init__(self, root, desktop, start, done, text, ratio=None):
        """With ratio (width / height) the box always keeps those proportions."""
        self.desktop, self.done, self.ratio = desktop, done, ratio
        self.rect = fitted(start, ratio) if ratio else start
        self.mode = None
        self.top = tk.Toplevel(root)
        self.top.withdraw()
        self.top.overrideredirect(True)
        self.top.attributes("-topmost", True)
        self.top.attributes("-alpha", 0.45)
        self.top.geometry("%dx%d%+d%+d" % (desktop.width, desktop.height,
                                          desktop.left, desktop.top))
        self.canvas = tk.Canvas(self.top, bg="#10151c", highlightthickness=0, cursor="crosshair")
        self.canvas.pack(fill="both", expand=True)
        # A separate window, because the overlay itself is see-through.
        self.bar = tk.Toplevel(root, bg="#1d2530")
        self.bar.overrideredirect(True)
        # Owned by the overlay, so Windows keeps it in front when the overlay is clicked.
        self.bar.transient(self.top)
        self.bar.attributes("-topmost", True)
        tk.Label(self.bar, text=text, bg="#1d2530", fg="#e8edf2", justify="left",
                 font=("Segoe UI", 11), padx=14, pady=10).pack(side="left")
        for label, command, colour in (("Save area", self.save, "#2f9e78"),
                                       ("Cancel", self.cancel, "#465364")):
            tk.Button(self.bar, text=label, command=command, bg=colour, fg="white", relief="flat",
                      font=("Segoe UI", 11, "bold"), padx=16, pady=8,
                      activebackground=colour).pack(side="left", padx=(0, 10), pady=10)
        self.bar.update_idletasks()
        width = self.bar.winfo_reqwidth()
        self.bar.geometry("%+d%+d" % (root.winfo_screenwidth() // 2 - width // 2, 24))
        self.canvas.bind("<Button-1>", self.press)
        self.canvas.bind("<B1-Motion>", self.drag)
        self.canvas.bind("<ButtonRelease-1>", self.drop)
        for window in (self.top, self.bar):
            window.bind("<Escape>", lambda e: self.cancel())
            window.bind("<Return>", lambda e: self.save())
        self.top.deiconify()
        self.bar.lift(self.top)
        self.top.focus_force()
        self.draw()

    def press(self, event):
        x, y, r = event.x_root, event.y_root, self.rect
        self.origin = (x, y, r)
        self.mode = "new"
        if r and r.left - EDGE <= x <= r.right + EDGE and r.top - EDGE <= y <= r.bottom + EDGE:
            sides = (("l" if abs(x - r.left) <= EDGE else "r" if abs(x - r.right) <= EDGE else "")
                     + ("t" if abs(y - r.top) <= EDGE else "b" if abs(y - r.bottom) <= EDGE else ""))
            self.mode = sides or "move"

    def drag(self, event):
        x0, y0, r = self.origin
        d = self.desktop
        x = min(d.right, max(d.left, event.x_root))
        y = min(d.bottom, max(d.top, event.y_root))
        if self.mode == "new":
            self.rect = Rect(min(x0, x), min(y0, y), abs(x - x0), abs(y - y0))
            if self.ratio:
                sides = ("l" if x < x0 else "r") + ("t" if y < y0 else "b")
                self.rect = snapped(self.rect, sides, self.ratio, d)
        elif self.mode == "move":
            dx = min(d.right - r.right, max(d.left - r.left, x - x0))
            dy = min(d.bottom - r.bottom, max(d.top - r.top, y - y0))
            self.rect = r.moved(dx, dy)
        elif self.mode:
            left, top, right, bottom = r.left, r.top, r.right, r.bottom
            if "l" in self.mode:
                left = min(x, right - SMALLEST)
            if "r" in self.mode:
                right = max(x, left + SMALLEST)
            if "t" in self.mode:
                top = min(y, bottom - SMALLEST)
            if "b" in self.mode:
                bottom = max(y, top + SMALLEST)
            self.rect = Rect(left, top, right - left, bottom - top)
            if self.ratio:
                self.rect = snapped(self.rect, self.mode, self.ratio, d)
        self.draw()

    def drop(self, event):
        self.mode = None
        self.bar.lift()

    def draw(self):
        self.canvas.delete("all")
        if not self.rect:
            return
        r = self.rect.moved(-self.desktop.left, -self.desktop.top)
        self.canvas.create_rectangle(r.left, r.top, r.right, r.bottom, outline="#5fe0b0",
                                     width=4, fill="#dff7ee")
        self.canvas.create_text(r.left + r.width // 2, r.top + r.height // 2,
                                text="%d x %d" % (r.width, r.height), fill="#10151c",
                                font=("Segoe UI", 20, "bold"))

    def close(self):
        self.top.destroy()
        self.bar.destroy()

    def cancel(self):
        self.close()
        self.done(None)

    def save(self):
        if not self.rect or self.rect.width < SMALLEST or self.rect.height < SMALLEST:
            return
        self.close()
        self.done(self.rect)

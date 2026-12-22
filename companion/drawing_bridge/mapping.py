"""Where on the PC screen the tablet's surface lands."""

from collections import namedtuple


class Rect(namedtuple("Rect", "left top width height")):
    @property
    def right(self):
        return self.left + self.width

    @property
    def bottom(self):
        return self.top + self.height

    def moved(self, dx, dy):
        return Rect(self.left + dx, self.top + dy, self.width, self.height)

    def contains(self, x, y):
        return self.left <= x < self.right and self.top <= y < self.bottom

    def intersect(self, other):
        left, top = max(self.left, other.left), max(self.top, other.top)
        right, bottom = min(self.right, other.right), min(self.bottom, other.bottom)
        return Rect(left, top, max(0, right - left), max(0, bottom - top))


def fitted(rect, ratio):
    """The largest centred part of rect that is ratio times as wide as it is high."""
    width = min(rect.width, round(rect.height * ratio))
    height = min(rect.height, round(rect.width / ratio))
    return Rect(rect.left + (rect.width - width) // 2, rect.top + (rect.height - height) // 2,
                width, height)


def snapped(rect, sides, ratio, desktop):
    """rect with the given proportions. The sides that are not being dragged stay put."""
    width, height = rect.width, rect.height
    if sides in ("l", "r"):
        height = width / ratio
    elif sides in ("t", "b"):
        width = height * ratio
    else:
        width, height = max(width, height * ratio), max(height, width / ratio)
    room_x = rect.right - desktop.left if "l" in sides else desktop.right - rect.left
    room_y = rect.bottom - desktop.top if "t" in sides else desktop.bottom - rect.top
    scale = min(1.0, room_x / max(1, width), room_y / max(1, height))
    width, height = round(width * scale), round(height * scale)
    return Rect(rect.right - width if "l" in sides else rect.left,
                rect.bottom - height if "t" in sides else rect.top, width, height)


def between_edges(client, marked, marked_client):
    """Where a marked area is after the window changed size: as far from every edge as before.

    marked is measured from the corner of the window, marked_client is (width, height) then.
    """
    return Rect(client.left + marked.left, client.top + marked.top,
                client.width - (marked_client[0] - marked.width),
                client.height - (marked_client[1] - marked.height))


def active_part(tablet_width, tablet_height, target, keep_shape):
    """The part of the tablet in use, as (left, top, right, bottom) in 0..1.

    With keep_shape a circle on the tablet is a circle on the PC: the largest
    centred part of the tablet with the same proportions as the target is used.
    """
    if not keep_shape or target.width <= 0 or target.height <= 0:
        return (0.0, 0.0, 1.0, 1.0)
    tablet = tablet_width / tablet_height
    wanted = target.width / target.height
    if wanted >= tablet:
        half = tablet / wanted / 2
        return (0.0, 0.5 - half, 1.0, 0.5 + half)
    half = wanted / tablet / 2
    return (0.5 - half, 0.0, 0.5 + half, 1.0)


def to_screen(x, y, part, target):
    """Map 0..1 tablet coordinates to a pixel inside target (clamped)."""
    left, top, right, bottom = part
    u = min(1.0, max(0.0, (x - left) / (right - left)))
    v = min(1.0, max(0.0, (y - top) / (bottom - top)))
    return (target.left + int(round(u * (target.width - 1))),
            target.top + int(round(v * (target.height - 1))))


def inside(x, y, part, margin=0.01):
    left, top, right, bottom = part
    return left - margin <= x <= right + margin and top - margin <= y <= bottom + margin

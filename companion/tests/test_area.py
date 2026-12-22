"""Where the drawing space is when the program's window or its zoom changes."""

import unittest
from unittest import mock

from drawing_bridge import bridge as bridge_module, mapping
from drawing_bridge.settings import Settings, new_profile
from .helpers import Rect, Rig, wait

DESKTOP = Rect(0, 0, 1920, 1080)


class FakeWindow:
    """A drawing program: 60 pixels of tools on the left, 100 on top, 20 right and 30 below."""
    handle, exe, klass, title = 7, "paint.exe", "Paint", "Paint"

    def __init__(self, client, maximised=False, frozen=False):
        self.client, self.maximised, self.frozen = client, maximised, frozen

    def find(self, exe, klass):
        return self

    def client_rect(self, handle):
        return self.client

    def unmaximise(self, handle):
        was, self.maximised = self.maximised, False
        if was:         # an ordinary window has a frame
            self.client = Rect(self.client.left + 4, self.client.top + 6,
                               self.client.width - 8, self.client.height - 10)
        return was

    def resize_client(self, handle, width, height):
        if not self.frozen:
            self.client = Rect(self.client.left, self.client.top, width, height)

    @property
    def space(self):
        c = self.client
        return Rect(c.left + 60, c.top + 100, c.width - 80, c.height - 130)


class DrawingSpaceTest(unittest.TestCase):
    def setUp(self):
        self.rig = Rig(target=None, drawing=False)
        self.addCleanup(self.rig.close)

    def use(self, window, **profile):
        p = new_profile("window")
        p.update(exe=window.exe, client=[window.client.width, window.client.height], fill=True,
                 rect=[60, 100, window.space.width, window.space.height], **profile)
        p["class"] = window.klass
        self.rig.settings.profiles["P"], self.rig.settings.current = p, "P"
        patch = mock.patch.multiple(
            bridge_module.winapi, find_window=window.find, client_rect=window.client_rect,
            unmaximise=window.unmaximise, resize_client=window.resize_client)
        patch.start()
        self.addCleanup(patch.stop)
        return self.rig.bridge

    def assert_fills_tablet(self, target):
        self.assertAlmostEqual(target.width / target.height, 1196 / 800, delta=0.004)

    def test_the_window_is_shaped_so_that_the_tablet_shows_all_of_the_space(self):
        for client in (Rect(10, 30, 1800, 900), Rect(10, 30, 700, 1000)):
            for maximised in (False, True):
                window = FakeWindow(client, maximised)
                bridge = self.use(window)
                bridge.fit_window()
                target = bridge.find_target()[0]
                self.assert_fills_tablet(target)
                for a, b in zip(target, window.space):
                    self.assertLessEqual(abs(a - b), 2)
                size = window.client
                for _ in range(5):
                    bridge.fit_window()
                self.assertEqual(window.client, size, "must not shrink again and again")

    def test_follows_the_size_of_the_window(self):
        window = FakeWindow(Rect(10, 30, 1280, 930))
        bridge = self.use(window)
        for client in (Rect(0, 0, 1900, 1000), Rect(300, 200, 700, 500), Rect(5, 5, 500, 1000)):
            window.client = client
            target = bridge.find_target()[0]
            self.assert_fills_tablet(target)
            self.assertEqual(target.intersect(window.space), target, "never over the tools")
            self.assertTrue(target.width >= window.space.width - 1
                            or target.height >= window.space.height - 1)
        window.client = Rect(0, 0, 100, 100)
        self.assertIn("too small", bridge.find_target()[2])

    def test_a_window_that_cannot_be_resized_still_works(self):
        window = FakeWindow(Rect(10, 30, 1800, 900), frozen=True)
        bridge = self.use(window)
        bridge.fit_window()
        self.assert_fills_tablet(bridge.find_target()[0])

    def test_window_is_left_alone_when_asked(self):
        window = FakeWindow(Rect(10, 30, 1800, 900), maximised=True)
        bridge = self.use(window)
        self.rig.settings.fit_window = False
        bridge.fit_window()
        self.assertTrue(window.maximised)
        self.rig.settings.fit_window = True
        self.rig.settings.profile["keep_shape"] = False
        bridge.fit_window()
        self.assertEqual(bridge.find_target()[0], window.space)     # stretched over the tablet

    def test_older_setups_stay_as_they_were(self):
        window = FakeWindow(Rect(10, 30, 1800, 900))
        bridge = self.use(window)
        self.rig.settings.profile["fill"] = False
        bridge.fit_window()
        self.assertEqual(window.client, Rect(10, 30, 1800, 900))
        self.assertEqual(bridge.find_target()[0], window.space)

    def test_tablet_hears_that_nothing_was_marked(self):
        tablet = self.rig.tablet()
        self.addCleanup(tablet.close)
        self.rig.bridge.start_drawing()
        self.assertTrue(wait(lambda: self.rig.bridge.state()[0] == "drawing"))
        self.assertIn("No drawing area", self.rig.bridge.state()[1])
        self.rig.bridge.show("window")
        self.assertEqual(self.rig.bridge.state(), ("drawing", ""))
        self.rig.bridge.show("page")
        self.use(FakeWindow(Rect(10, 30, 1800, 900)))
        self.assertEqual(self.rig.bridge.state(), ("drawing", ""))

    def test_settings_survive(self):
        self.use(FakeWindow(Rect(10, 30, 1800, 900)))
        self.rig.settings.fit_window = False
        self.rig.settings.save()
        again = Settings(self.rig.settings.path)
        self.assertEqual(again.profiles["P"], self.rig.settings.profiles["P"])
        self.assertFalse(again.fit_window)


class BoxTest(unittest.TestCase):
    def test_box_keeps_the_tablets_shape_and_stays_on_the_screen(self):
        r = Rect(400, 300, 500, 400)
        for sides in ("l", "r", "t", "b", "lt", "lb", "rt", "rb"):
            for rect in (r, Rect(5, 5, 1900, 60), Rect(1700, 900, 200, 170)):
                box = mapping.snapped(rect, sides, 1.495, DESKTOP)
                self.assertAlmostEqual(box.width / box.height, 1.495, delta=0.05)
                self.assertEqual(box.intersect(DESKTOP), box)
                self.assertEqual(box.right if "l" in sides else box.left,
                                 rect.right if "l" in sides else rect.left)
                self.assertEqual(box.bottom if "t" in sides else box.top,
                                 rect.bottom if "t" in sides else rect.top)

    def test_fitted(self):
        self.assertEqual(mapping.fitted(Rect(0, 0, 300, 100), 1.5), Rect(75, 0, 150, 100))
        self.assertEqual(mapping.fitted(Rect(10, 0, 150, 300), 1.5), Rect(10, 100, 150, 100))

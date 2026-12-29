"""Rotate a dedicated offline AVD while a demo card is open in the other task."""
import argparse
import sys
import time

import verify_return as device
import verify_sources as ui
from verify_navigation import snapshot
from verify_journeys import launch, DENSITY


def display():
    return next((row for row in device.adb("shell", "dumpsys", "display").splitlines()
                 if "mOverrideDisplayInfo=DisplayInfo" in row), "")


def portrait():
    device.identify()
    device.check(device.adb("shell", "wm", "user-rotation").strip() == "free",
                 "Only run from the default automatic rotation setting")
    device.check(device.adb("shell", "settings", "get", "system", "user_rotation").strip() == "0",
                 "Unexpected original rotation")
    device.check("real 720 x 1560" in display(), "The AVD must start in portrait")


def rotate(turns):
    device.identify()
    device.adb("shell", "wm", "user-rotation", "lock", str(turns))
    time.sleep(1.6)
    expected = "real 1560 x 720" if turns else "real 720 x 1560"
    device.check(expected in display(), "Display did not rotate")


def restore():
    device.identify()
    try:
        device.adb("shell", "wm", "user-rotation", "lock", "0")
        time.sleep(1)
    finally:
        device.identify()
        device.adb("shell", "wm", "user-rotation", "free")
    time.sleep(1)
    portrait()


def visible_title(rows, title, width, height):
    matching = [box for text, _, box in rows if text == title]
    device.check(len(matching) == 1, "Expected the selected title to be visible after rotation")
    x, y, right, bottom = matching[0]
    device.check(0 <= x < right <= width and 0 <= y < bottom <= height and bottom - y > 34,
                 "The selected title is clipped after rotation")
    return matching[0]


def run(in_landscape):
    ui.offline()
    portrait()
    device.check("300" in device.adb("shell", "wm", "density"), "Use the default AVD density")
    device.check("allow" in device.adb("shell", "cmd", "appops", "get", device.APP, "SYSTEM_ALERT_WINDOW"),
                 "Missing overlay permission")
    title = device.DEFAULT
    base = snapshot("演示选集", title, "博客 · 生活", "推荐理由")
    device.report("start", title=title, rect=visible_title(base, title, 720, 1560), landscape=in_landscape)
    url = device.WORKS[title]
    launch(base, title, url)
    try:
        rotate(1)
        ui.offline()
        rect = device.wait_for(lambda: device.focus("viewer", True))
        device.viewer_tree(device.read_tree(), url)
        device.check(0 <= rect[0] < rect[2] <= 1560 and 0 <= rect[1] < rect[3] <= 720, "Overlay off screen")
        device.report("rotated", overlay=rect, viewer_address_checked=True)
        if not in_landscape:
            rotate(0)
        rect = device.focus("viewer", True)
        device.input_event("tap", *device.overlay_point(rect, DENSITY))
        device.wait_for(lambda: device.focus("island"))
        time.sleep(.8)
        after = snapshot()
        viewport = (1560, 720) if in_landscape else (720, 1560)
        device.report("returned", overlay_removed=True, target=visible_title(after, title, *viewport))
    finally:
        restore()
    final = snapshot(title, "博客 · 生活")
    device.report("complete", restored_rotation=True, max_delta_dp=device.compare(base, final, DENSITY))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--run", action="store_true")
    parser.add_argument("--landscape", action="store_true", help="Return before rotating upright")
    args = parser.parse_args()
    if args.run:
        run(args.landscape)
    else:
        rect = (415, 261, 825, 315)
        assert visible_title([("work", "", rect)], "work", 1560, 720) == rect
        for rows in ([], [("work", "", (0, 700, 490, 720))], [("work", "", (0, 665, 430, 750))]):
            try:
                visible_title(rows, "work", 1560, 720)
            except device.CheckError:
                continue
            raise AssertionError("Accepted a missing or clipped title")
        device.report("self_test_passed", device=False)


if __name__ == "__main__":
    sys.stdout.reconfigure(encoding="utf-8")
    try:
        main()
    except device.CheckError as error:
        device.report("failed", reason=str(error))
        sys.exit(1)

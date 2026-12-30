"""Read-only by default. UI input is available only with --run on Island_AOSP35."""
from __future__ import annotations

import argparse
from dataclasses import dataclass
import hashlib
import json
import re
import subprocess
import sys
import time
import xml.etree.ElementTree as ET

ADB = r"E:\IslandTools\sdk\platform-tools\adb.exe"
SERIAL = "emulator-5576"
AVD = "Island_AOSP35"
APP = "app.island.plus"
OVERLAY = "孤岛返回伙伴"
DEFAULT = "重新认识读书这件小事"
# These are public demonstration links, not arbitrary user input.
WORKS = {
    DEFAULT: "https://sspai.com/post/90963",
    "从产品经理到独立开发者": "https://sspai.com/post/86358",
    "风光摄影指北：在不同焦段里跋涉": "https://sspai.com/post/79795",
    "和别人一起写代码时，如何选择 Git 工作流？": "https://www.ruanyifeng.com/blog/2015/12/git-workflow.html",
    "在京郊，走一段北灵山的草甸": "https://sspai.com/post/89929",
    "当我在拍照时，我在思考什么？": "https://sspai.com/post/74083",
    "一个 App 是怎样诞生的：「事线」背后的故事": "https://sspai.com/post/77993",
}
BOX = r"\[(-?\d+),\s*(-?\d+)\]\[(-?\d+),\s*(-?\d+)\]"
HEADER = re.compile(r"(?m)^[ \t]*Window #\d+\s+Window\{([^}\n]+)\}[^\n]*")
FRAME = re.compile(r"(?:\bmFrame|\bframe)\s*=\s*" + BOX)
Rect = tuple[int, int, int, int]


class CheckError(Exception):
    """A short, sanitized diagnostic. Never emit raw dumps to the report."""


def check(condition, message):
    if not condition:
        raise CheckError(message)


def report(event, **fields):
    print(json.dumps({"event": event, **fields}, ensure_ascii=False), flush=True)


def adb(*args: str) -> str:
    try:
        result = subprocess.run([ADB, "-s", SERIAL, *args], capture_output=True,
                                stdin=subprocess.DEVNULL, timeout=24, check=False)
    except (OSError, subprocess.TimeoutExpired):
        raise CheckError("ADB 命令无法执行或超时") from None
    check(result.returncode == 0, "ADB 返回失败")
    return result.stdout.decode("utf-8", errors="replace").replace("\r", "")


def identify():
    check(adb("shell", "getprop", "ro.boot.qemu.avd_name").strip() == AVD,
          "模拟器名称不匹配，停止操作")


def airplane() -> bool:
    state = adb("shell", "cmd", "connectivity", "airplane-mode").strip()
    check(state in ("enabled", "disabled"), "无法确认飞行模式")
    return state == "enabled"


def input_event(action, *values):
    identify()
    adb("shell", "input", action, *map(str, values))


def xml_tree(data):
    start = data.find("<hierarchy")
    end = data.rfind("</hierarchy>")
    check(0 <= start < end, "未读到完整的 UI 树")
    try:
        return ET.fromstring(data[start:end + len("</hierarchy>")])
    except ET.ParseError:
        raise CheckError("UI 树解析失败") from None


def read_tree():
    # No /sdcard dump or persistent device artifact. A forced PTY supplies /dev/tty.
    return xml_tree(adb("shell", "-tt", "uiautomator", "dump", "/dev/tty"))


def bounds(node) -> Rect:
    match = re.fullmatch(BOX, node.get("bounds", ""))
    check(match, "缺少控件边界")
    return tuple(map(int, match.groups()))


def center(rect: Rect):
    x, y, right, bottom = rect
    check(0 <= x < right and 0 <= y < bottom, "无效控件边界")
    return (x + right) // 2, (y + bottom) // 2


def label(node):
    return (node.get("text") or node.get("content-desc") or "").strip()


def is_visible(node):
    return node.get("visible-to-user") != "false" and node.get("enabled") != "false"


@dataclass(frozen=True)
class WindowState:
    focus: str
    overlays: tuple[Rect, ...]


def parse_windows(dump: str) -> WindowState:
    focus = re.search(r"(?m)^\s*mCurrentFocus\s*=\s*Window\{([^}\n]+)\}", dump)
    headers = list(HEADER.finditer(dump))
    check(focus and headers, "系统窗口清单或当前焦点不可用")
    who = focus.group(1)
    if APP + "/" in who and "MainActivity" in who:
        active = "island"
    elif "webview" in who.lower():
        active = "viewer"
    elif any(x in who.lower() for x in ("launcher", "recents", "overview")):
        active = "recents"
    else:
        active = "other"
    found = []
    for i, item in enumerate(headers):
        if OVERLAY not in item.group(1):
            continue
        end = headers[i + 1].start() if i + 1 < len(headers) else len(dump)
        section = dump[item.end():end]
        check("mHasSurface=false" not in section and "isVisible=false" not in section,
              "伙伴窗口尚未显示或仍在撤销")
        frame = FRAME.search(section)
        check(frame, "伙伴窗口没有可读的 frame")
        found.append(tuple(map(int, frame.groups())))
    return WindowState(active, tuple(found))


def focus(expected, overlay=False):
    # On API 35 the default dump has focus but omits the window's frame.
    display = adb("shell", "dumpsys", "window", "displays")
    state = parse_windows(display + "\n" + adb("shell", "dumpsys", "window", "windows"))
    check(state.focus == expected, f"期望焦点 {expected}，实际 {state.focus}")
    check(len(state.overlays) == int(overlay), f"伙伴浮窗数量异常，实测 {len(state.overlays)}")
    return state.overlays[0] if overlay else None


def wait_for(probe, seconds=10):
    deadline = time.monotonic() + seconds
    while True:
        try:
            return probe()
        except CheckError:
            if time.monotonic() >= deadline:
                raise
            time.sleep(.3)


def card(tree, title):
    rows = tuple((n.get("text", "").strip(), n.get("content-desc", "").strip(), bounds(n))
                 for n in tree.iter("node") if n.get("package") == APP and is_visible(n) and label(n))
    labels = {s for text, desc, _ in rows for s in (text, desc)}
    check({"演示选集", "博客", "推荐理由"} <= labels, "请先定位到演示选集的博客卡片，保持标题和推荐理由可见")
    candidates = [rect for text, _, rect in rows if text == title]
    check(len(candidates) == 1, "没有唯一可见的目标博客标题")
    target = candidates[0]
    x, y = center(target)
    check(not any("聊天" in desc and l <= x < r and t <= y < b
                  for _, desc, (l, t, r, b) in rows), "伙伴挡住标题，请移动后再测")
    return target, rows


def read_card(title):
    focus("island")
    result = card(read_tree(), title)
    focus("island")
    return result


def fingerprint(rows):
    return hashlib.sha256(json.dumps(rows, ensure_ascii=False).encode()).hexdigest()[:16]


def compare(before, after, density):
    check([(t, d) for t, d, _ in before] == [(t, d) for t, d, _ in after],
          "回岛后可见文案、控件或次序改变")
    delta = max(abs(a - b) for old, new in zip(before, after)
                for a, b in zip(old[2], new[2]))
    check(delta <= 8 * density, f"回岛后可见边界最大位移 {delta / density:.1f} dp，超过 8 dp")
    return round(delta / density, 2)


def viewer_tree(tree, expected):
    # The AOSP WebView Browser Tester exposes its address field, even on the offline error page.
    check(any("webview" in n.get("package", "").lower() and
              n.get("text", "").strip().rstrip("/") == expected.rstrip("/")
              for n in tree.iter("node")), "未能在 WebView Browser Tester 中确认目标原文地址")


def overlay_point(rect, density, close=False):
    x, y, right, bottom = rect
    width, height = right - x, bottom - y
    check(abs(width / density - 68) <= 2 and abs(height / density - 80) <= 2,
          "浮窗尺寸与当前布局不符，停止点击")
    # IslandOverlayService: 56dp pet bottom-center, 30dp close button top-end (LTR).
    if close:
        return right - round(15 * density), y + round(15 * density)
    return (x + right) // 2, bottom - round(28 * density)


def recent_target(tree):
    # Only select an identifiable Island task thumbnail. Never choose a neighboring task by index.
    parents = {child: parent for parent in tree.iter() for child in parent}
    matches = set()
    for node in tree.iter("node"):
        if "launcher" not in node.get("package", "").lower() or not is_visible(node):
            continue
        if label(node) != "孤岛":
            continue
        candidate = node
        while candidate.tag == "node":
            snaps = [n for n in candidate.iter("node")
                     if n.get("resource-id", "").endswith("/snapshot") and is_visible(n)]
            if snaps:
                if len(snaps) == 1 and ("task" in candidate.get("resource-id", "")
                                        or candidate is node):
                    matches.add(center(bounds(snaps[0])))
                break
            candidate = parents[candidate]
    check(len(matches) == 1, "最近任务未提供唯一的孤岛缩略图，未点击其他任务")
    return next(iter(matches))


def execute(args):
    identify()
    total = args.count + int(args.close_recents)
    offline = airplane()
    check(offline and "Wifi is disabled" in adb("shell", "cmd", "wifi", "status"),
          "先在专用模拟器打开飞行模式并关闭无线网络，再运行离线测试")
    check("allow" in adb("shell", "cmd", "appops", "get", APP, "SYSTEM_ALERT_WINDOW"),
          "没有检测到悬浮窗授权，请先确认演示机状态")
    displays = re.findall(r"(?:Physical|Override) size:\s*(\d+)x(\d+)", adb("shell", "wm", "size"))
    dpi = re.findall(r"(?:Physical|Override) density:\s*(\d+)", adb("shell", "wm", "density"))
    check(displays and dpi, "无法确认分辨率或屏幕密度")
    width, height = map(int, displays[-1])
    density = int(dpi[-1]) / 160
    check(width < height and 1 <= density <= 6, "请使用竖屏测试")
    target, baseline = wait_for(lambda: read_card(args.title))
    report("start", count=args.count, airplane=offline, title=args.title,
           resolution=[width, height], dpi=int(dpi[-1]), visible=fingerprint(baseline), target=target)
    for number in range(1, total + 1):
        close = number > args.count
        drag = args.drag and number == 1
        report("attempt", n=number, method="close-recents" if close else "overlay", drag=drag)
        before, rows = wait_for(lambda: read_card(args.title))
        compare(baseline, rows, density)
        check(airplane() and "Wifi is disabled" in adb("shell", "cmd", "wifi", "status"),
              "设备已非离线状态，拒绝继续循环")
        focus("island")
        input_event("tap", *center(before))
        wait_for(lambda: focus("viewer", True))
        wait_for(lambda: viewer_tree(read_tree(), WORKS[args.title]))
        rect = focus("viewer", True)
        if drag:
            x, y = overlay_point(rect, density)
            opposite = width // 5 if x > width // 2 else 4 * width // 5
            input_event("swipe", x, y, opposite, height // 2, 650)

            def snapped():
                now = focus("viewer", True)
                check((now[0] <= 12 * density if x > width // 2 else width - now[2] <= 12 * density),
                      "拖动后未吸附到另一侧")
                return now

            rect = wait_for(snapped)
        point = overlay_point(rect, density, close)
        check(0 < point[0] < width and 0 < point[1] < height, "浮窗位置超出屏幕")
        input_event("tap", *point)
        if close:
            wait_for(lambda: focus("viewer"))
            report("close", n=number, overlay_removed=True, viewer_retained=True)
            input_event("keyevent", "KEYCODE_APP_SWITCH")
            wait_for(lambda: focus("recents"))
            recent = wait_for(lambda: recent_target(read_tree()))
            focus("recents")
            input_event("tap", *recent)
        wait_for(lambda: focus("island"))
        after, result = wait_for(lambda: read_card(args.title))
        error = compare(baseline, result, density)
        report("pass", n=number, method="close-recents" if close else "overlay",
               target_before=before, target_after=after, visible=fingerprint(result),
               max_delta_dp=error, overlay_removed=True, viewer_address_checked=True, dragged=drag)
    report("complete", overlay_returns=args.count, close_recents=int(args.close_recents))


def self_test():
    # Synthetic fixtures only. No calls to adb or the host network.
    layout = """mCurrentFocus=Window{e53 u0 org.chromium.webview_shell/.WebViewBrowserActivity}
    Window #0 Window{df1 u0 孤岛返回伙伴}:
      mHasSurface=true
      Frames: parent=[0,0][720,1560] display=[0,0][720,1560] frame=[592,582][720,732]
    Window #1 Window{e53 u0 org.chromium.webview_shell/.WebViewBrowserActivity}:
      mFrame=[0,0][720,1560]"""
    overlay = parse_windows(layout)
    check(overlay == WindowState("viewer", ((592, 582, 720, 732),)), "窗口夹具失败")
    check(overlay_point(overlay.overlays[0], 1.875) == (656, 680), "伙伴中心夹具失败")
    check(overlay_point(overlay.overlays[0], 1.875, True) == (692, 610), "关闭夹具失败")
    app = "Window{123 u0 app.island.plus/.MainActivity}"
    check(parse_windows(f"mCurrentFocus={app}\n Window #1 {app}:\n") == WindowState("island", ()),
          "回岛窗口夹具失败")
    nodes = "".join(f'<node package="{APP}" text="{value}" bounds="[60,1110][400,1159]"/>'
                    for value in ("演示选集", "博客", DEFAULT, "推荐理由"))
    tree = xml_tree("<?xml version='1.0'?><hierarchy>" + nodes + "</hierarchy>\nUI dumped")
    target, rows = card(tree, DEFAULT)
    check(center(target) == (230, 1134) and compare(rows, rows, 1.875) == 0, "卡片夹具失败")
    external = xml_tree(f'<hierarchy><node package="org.chromium.webview_shell" '
                        f'text="{WORKS[DEFAULT]}"/></hierarchy>')
    viewer_tree(external, WORKS[DEFAULT])
    recents = xml_tree('<hierarchy><node package="com.android.launcher3" resource-id="launcher:id/task_view" '
                       'content-desc="孤岛"><node resource-id="launcher:id/snapshot" '
                       'bounds="[10,20][110,220]"/></node></hierarchy>')
    check(recent_target(recents) == (60, 120), "最近任务夹具失败")
    for rejected in (lambda: compare(rows, rows[::-1], 1.875),
                     lambda: compare(rows, tuple((a, b, (60, 1110, 400, 1175)) for a, b, _ in rows), 1.875),
                     lambda: viewer_tree(external, "wrong"), lambda: recent_target(tree),
                     lambda: card(tree, "wrong"), lambda: overlay_point((0, 0, 1, 1), 1.875),
                     lambda: parse_windows(layout.replace("mHasSurface=true", "mHasSurface=false")),
                     lambda: xml_tree("no data")):
        try:
            rejected()
        except CheckError:
            continue
        raise CheckError("异常夹具未被拦截")
    report("self_test_passed", device=False, fixtures="synthetic")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--run", action="store_true", help="允许在指定专用模拟器执行界面输入")
    parser.add_argument("--count", type=int, choices=range(1, 21), default=1)
    parser.add_argument("--title", choices=list(WORKS), default=DEFAULT)
    parser.add_argument("--drag", action="store_true", help="首次外跳先验证拖动与吸边")
    parser.add_argument("--close-recents", action="store_true", help="额外测试关闭浮窗与最近任务恢复")
    args = parser.parse_args()
    if args.run:
        execute(args)
    else:
        self_test()


if __name__ == "__main__":
    if hasattr(sys.stdout, "reconfigure"):
        sys.stdout.reconfigure(encoding="utf-8")
    try:
        main()
    except CheckError as error:
        report("failed", reason=str(error))
        sys.exit(1)

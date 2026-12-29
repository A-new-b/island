"""Five common journeys in one offline profile and companion. Requires a dedicated demo AVD."""
import argparse
from pathlib import Path
import re
import sys
import time

import verify_return as device
import verify_sources as ui
from verify_navigation import snapshot, tap

PROFILES = ("自己掌舵", "自动学习")
PETS = ("守塔猫", "远航海鸥")
CONTEXTS = ("home", "deep", "filter", "chat", "saved")
SAVED = ui.CASES[8][2]
DENSITY = 1.875
DWELL = 610


def demo_links():
    # Only fixed local samples may be logged or tapped. Cross-check the independent
    # two-per-platform table so a changed or partial parse fails before any input.
    source = Path(__file__).resolve().parents[1] / "app/src/main/java/app/island/plus/Demo.kt"
    pairs = re.findall(r'Work\(\s*"(https://[^"]+)",\s*"([^"]+)"', source.read_text(encoding="utf-8"))
    links = {title: url for url, title in pairs}
    device.check(len(links) == len(pairs) == 23 and
                 all(links.get(title) == url for _, _, title, url in ui.CASES), "请核对演示选集与样例清单")
    return links


def labels(rows):
    return {label for text, desc, _ in rows for label in (text, desc) if label}


def selected(rows, links):
    # Choose the closest fully visible title, never a clipped or off-screen target.
    titles = [(name, rect) for name, _, rect in rows if name in links and rect[1] > 162
              and rect[3] < 1341 and rect[3] - rect[1] >= 43]
    device.check(titles, "当前屏幕没有完整的演示作品标题")
    return min(titles, key=lambda item: abs((item[1][1] + item[1][3]) / 2 - 788))[0]


def launch(rows, title, url):
    ui.offline()
    device.focus("island")
    x, y = ui.pick(rows, title)
    device.check(not any("聊天" in d and a <= x <= c and b <= y <= e for _, d, (a, b, c, e) in rows),
                 "伙伴挡住作品标题")
    ui.act(rows, title)
    if not url.startswith(("https://sspai.com/", "https://www.ruanyifeng.com/")):
        tap("预览原文", "换种方式打开", title)
    device.wait_for(lambda: device.focus("viewer", True))
    device.wait_for(lambda: device.viewer_tree(device.read_tree(), url))


def visit(context, rows, links, title=None, long_visit=False):
    title = title or selected(rows, links)
    device.report("attempt", context=context, card=title, viewport=device.fingerprint(rows))
    launch(rows, title, links[title])
    start = time.monotonic()
    rect = device.focus("viewer", True)
    if context == "home":
        x, y = device.overlay_point(rect, DENSITY)
        opposite = 93 if x > 360 else 628
        device.input_event("swipe", x, y, opposite, 790, 760)
        time.sleep(.6)
        rect = device.focus("viewer", True)
        device.check(rect[0] <= 22 if opposite < 360 else abs(rect[2] - 720) <= 22, "浮窗未吸附至另一侧")
    if long_visit:
        device.report("waiting", duration=DWELL)
        while (left := DWELL - (time.monotonic() - start)) > 0:
            time.sleep(min(left, 90))
            ui.offline()
            device.focus("viewer", True)
        device.viewer_tree(device.read_tree(), links[title])
    rect = device.focus("viewer", True)
    elapsed = round(time.monotonic() - start, 1)
    device.input_event("tap", *device.overlay_point(rect, DENSITY))
    device.wait_for(lambda: device.focus("island"))
    restored = device.wait_for(lambda: snapshot(title))
    drift = device.compare(rows, restored, DENSITY)
    device.report("pass", context=context, card=title, viewport=device.fingerprint(restored), max_delta_dp=drift,
                  viewer_address_checked=True, overlay_removed=True, dragged=context == "home", dwell_sec=elapsed)


def run(profile, pet, links):
    ui.offline()
    device.check("300" in device.adb("shell", "wm", "density")
                 and "720x1560" in device.adb("shell", "wm", "size"), "请恢复标准显示设置")
    device.check("allow" in device.adb("shell", "cmd", "appops", "get", device.APP, "SYSTEM_ALERT_WINDOW"),
                 "请先为试用包允许浮窗")
    rows = snapshot("演示选集", profile, f"与{pet}聊天", "筛选")
    if "清除" in labels(rows):
        ui.act(rows, "清除")
        time.sleep(.75)
    home = snapshot("演示选集", profile, f"与{pet}聊天", "筛选")
    first = selected(home, links)
    device.report("start", profile=profile, pet=pet, offline=True, initial=first)
    visit("home", home, links, first)
    for _ in range(3):
        ui.offline()
        device.focus("island")
        device.input_event("swipe", 334, 1170, 334, 375, 450)
        time.sleep(1.05)
    deep = snapshot("回到顶部")
    device.check(first not in labels(deep), "未滚过首张作品")
    visit("deep", deep, links)
    tap("回到顶部")
    time.sleep(.75)
    tap("筛选", profile, "演示选集")
    tap("博客", "筛选作品")
    tap("生活", "筛选作品")
    tap("应用", "筛选作品")
    time.sleep(.75)
    filtered = snapshot(profile, "博客 · 生活", device.DEFAULT)
    visit("filter", filtered, links, device.DEFAULT, long_visit=(profile, pet) == (PROFILES[1], PETS[0]))

    tap("找作品", profile, "博客 · 生活", "演示选集")
    tap("忽略一次", "闲聊", "想找什么作品？")
    tap("想找什么作品？", "保留筛选")
    time.sleep(.75)
    device.focus("island")
    device.input_event("text", "GitHub")
    time.sleep(.75)
    tap("仅本次忽略筛选并找作品", "保留筛选")
    time.sleep(1)
    result = snapshot("回到原列表", "演示选集", profile)
    title = selected(result, links)
    device.check(links[title].startswith("https://github.com/"), "临时查找未定位到 GitHub 项目")
    visit("chat", result, links, title)
    tap("回到原列表", profile)
    time.sleep(.75)
    restored = snapshot(profile, "博客 · 生活", device.DEFAULT)
    ui.act(restored, "收藏")
    time.sleep(.75)
    saved = snapshot("我的收藏", "取消收藏", SAVED, f"与{pet}聊天")
    visit("saved", saved, links, SAVED)
    tap("发现", "我的收藏")
    time.sleep(.75)
    final = snapshot("博客 · 生活", profile)
    drift = device.compare(restored, final, DENSITY)
    device.report("complete", profile=profile, pet=pet, restored_filter=True, max_delta_dp=drift)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--run", action="store_true")
    parser.add_argument("--profile", choices=PROFILES)
    parser.add_argument("--pet", choices=PETS)
    args = parser.parse_args()
    links = demo_links()
    if args.run:
        if not args.profile or not args.pet:
            parser.error("--run requires both --profile and --pet")
        run(args.profile, args.pet, links)
    else:
        assert selected(((SAVED, "", (60, 100, 560, 121)), (device.DEFAULT, "", (60, 790, 550, 840))),
                        links) == device.DEFAULT
        assert labels((("演示选集", "找作品", (1, 1, 2, 2)),)) == {"演示选集", "找作品"}
        device.report("self_test_passed", device=False, contexts=len(CONTEXTS), samples=len(links))


if __name__ == "__main__":
    sys.stdout.reconfigure(encoding="utf-8")
    try:
        main()
    except device.CheckError as error:
        device.report("failed", reason=str(error))
        sys.exit(1)

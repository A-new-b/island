"""Offline AOSP 35 smoke test for two demonstration items per platform. No public pages are loaded."""
import argparse
import sys
import time

import verify_return as trip

CASES = [
    ("B站", "摄影", "徒步阿尔卑斯山，寻找光与构图", "https://www.bilibili.com/video/BV1ncLw6LEiD/"),
    ("B站", "手作", "从木料开始，亲手做一条小板凳", "https://www.bilibili.com/video/BV19i4y1G7J6/"),
    ("GitHub", "编程", "用 Kotlin 和 Compose 构建一款资讯应用", "https://github.com/android/nowinandroid"),
    ("GitHub", "AI", "在手机上试跑本地模型，比较推理速度", "https://github.com/google-ai-edge/gallery"),
    ("小红书", "创作", "看一味冬虫夏草如何走进动画", "https://www.xiaohongshu.com/discovery/item/68c3e15a000000001b022342?type=video"),
    ("小红书", "生活", "杭州新开了一所音乐剧学院", "https://www.xiaohongshu.com/explore/685517e5000000000b01ef5c?type=video"),
    ("微信公众号", "自然", "给鸟留一片落叶，广西大学的校园观察", "https://mp.weixin.qq.com/s/sYilAfmnP29AQ9Z3ZShCUg"),
    ("微信公众号", "手作", "云南陶艺，建水紫陶如何落笔", "https://mp.weixin.qq.com/s/HfoInBfd5yYM9IWaAnX_Tw"),
    ("YouTube", "生活", "一个人的手冲：用 V60 冲好一杯咖啡", "https://www.youtube.com/watch?v=1oB1oDrDkHM"),
    ("YouTube", "手作", "用日式榫卯做一张长凳", "https://www.youtube.com/watch?v=kAwEMHwjIck"),
    ("博客", "编程", "从产品经理到独立开发者", "https://sspai.com/post/86358"),
    ("博客", "生活", "重新认识读书这件小事", "https://sspai.com/post/90963"),
]

# Regression for a previous visit matching the viewer task's root URL. This
# only exposes the original bug if A was the first URL of that viewer task.
REOPEN = (CASES[0], CASES[-1], CASES[0])


def offline():
    trip.identify()
    trip.check(trip.airplane() and "Wifi is disabled" in trip.adb("shell", "cmd", "wifi", "status"),
               "请先在专用测试机打开飞行模式并关闭无线网络")


def screen():
    tree = trip.read_tree()
    return tuple((n.get("text", "").strip(), n.get("content-desc", "").strip(), trip.bounds(n))
                 for n in tree.iter("node") if n.get("package") == trip.APP and trip.is_visible(n) and trip.label(n))


def pick(rows, name):
    candidates = [box for text, desc, box in rows if text == name or desc == name]
    trip.check(len(candidates) == 1, "缺少唯一可见控件 " + name)
    return trip.center(candidates[0])


def act(rows, label):
    x, y = pick(rows, label)
    trip.input_event("tap", x, y)
    time.sleep(.4)


def current_feed():
    trip.focus("island")
    rows = screen()
    pick(rows, "演示选集")
    pick(rows, "自己掌舵")
    pick(rows, "筛选")
    return rows


def run_one(site, topic, title, url):
    offline()
    trip.report("attempt", source=site, topic=topic)
    act(current_feed(), "筛选")
    dialog = screen()
    pick(dialog, "筛选作品")
    act(dialog, site)
    act(screen(), topic)
    act(screen(), "应用")
    time.sleep(.4)
    before = current_feed()
    pick(before, f"{site} · {topic}")
    pick(before, title)
    offline()
    act(before, title)
    if site != "博客":
        options = screen()
        pick(options, "换种方式打开")
        expected = {"B站": "复制 BV 号", "GitHub": "复制仓库名"}.get(site)
        if expected:
            pick(options, expected)
        offline()
        act(options, "预览原文")
    trip.wait_for(lambda: trip.focus("viewer", True))
    trip.wait_for(lambda: trip.viewer_tree(trip.read_tree(), url))
    rect = trip.focus("viewer", True)
    trip.input_event("tap", *trip.overlay_point(rect, 1.875))
    trip.wait_for(lambda: trip.focus("island"))
    after = trip.wait_for(current_feed)
    error = trip.compare(before, after, 1.875)
    trip.report("pass", source=site, topic=topic, viewer_address_checked=True, max_delta_dp=error,
                overlay_removed=True, method="direct" if site == "博客" else "preview")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--run", action="store_true")
    subset = parser.add_mutually_exclusive_group()
    subset.add_argument("--source", choices=sorted({item[0] for item in CASES}))
    subset.add_argument("--reopen", action="store_true", help="依次打开 B 站、博客，再回访相同 B 站作品")
    args = parser.parse_args()
    if not args.run:
        assert len({url for _, _, _, url in CASES}) == len(CASES) == 12
        assert len({site for site, _, _, _ in CASES}) == 6
        assert REOPEN[0][0] == "B站" and REOPEN[1][0] == "博客" and REOPEN[0] == REOPEN[2]
        assert pick((("筛选", "", (10, 20, 50, 80)),), "筛选") == (30, 50)
        trip.report("self_test_passed", device=False, cases=len(CASES))
        return
    offline()
    trip.check("300" in trip.adb("shell", "wm", "density") and
               "720x1560" in trip.adb("shell", "wm", "size"), "请恢复标准显示设置")
    trip.check("allow" in trip.adb("shell", "cmd", "appops", "get", trip.APP, "SYSTEM_ALERT_WINDOW"),
               "请先为试用包允许浮窗")
    relevant = REOPEN if args.reopen else [item for item in CASES if not args.source or args.source == item[0]]
    for item in relevant:
        run_one(*item)
    trip.report("complete", items=len(relevant), offline=True)


if __name__ == "__main__":
    sys.stdout.reconfigure(encoding="utf-8")
    try:
        main()
    except trip.CheckError as error:
        trip.report("failed", reason=str(error))
        sys.exit(1)

"""Check in-app Back navigation on a fresh offline demo. No changes to preferences or bookmarks."""
import argparse
import sys
import time

import verify_return as device
import verify_sources as ui

CARD = ui.CASES[0][2]
RESULT = "风光摄影指北：在不同焦段里跋涉"
EMPTY = "演示选集里没找到不同的同类作品。可以换个范围，或返回原列表。"


def snapshot(*labels):
    ui.offline()
    device.focus("island")
    rows = ui.screen()
    for label in labels:
        ui.pick(rows, label)
    return rows


def tap(label, *markers):
    ui.act(snapshot(label, *markers), label)


def system_back(*markers):
    snapshot(*markers)
    device.input_event("keyevent", "KEYCODE_BACK")
    time.sleep(.5)


def again(before, *markers):
    after = snapshot(*markers)
    return device.compare(before, after, 1.875)


def run():
    start = snapshot("演示选集", "自己掌舵", CARD, "找相似")
    tap("找相似", CARD)
    tap("在演示选集里找", "跨平台", "只看B站")
    initial = snapshot("相似作品", RESULT, "调整范围")
    device.check("720x1560" in device.adb("shell", "wm", "size") and
                 "300" in device.adb("shell", "wm", "density"), "需要标准模拟器尺寸")
    device.input_event("swipe", 380, 1100, 380, 805, 700)
    time.sleep(1)
    results = snapshot("相似作品", RESULT, "调整范围")
    change = ui.pick(initial, RESULT)[1] - ui.pick(results, RESULT)[1]
    device.check(change > 80, "相似列表没有滚动")
    device.report("scroll", delta_px=change)
    for method in ("icon", "system"):
        device.report("attempt", scenario="previous-related", method=method)
        tap("调整范围", RESULT)
        tap("只看B站", "查看原有结果")
        tap("在演示选集里找", "回到结果")
        if method == "icon":
            tap("回到结果", EMPTY)
        else:
            system_back(EMPTY, "回到结果")
        delta = again(results, "相似作品", RESULT)
        device.report("pass", scenario="previous-related", method=method, max_delta_dp=delta)
    system_back("相似作品", RESULT)
    device.report("pass", scenario="original-list", max_delta_dp=again(start, CARD))
    tap("聊一聊", CARD)
    system_back("闲聊", "找作品")
    device.report("pass", scenario="chat", max_delta_dp=again(start, CARD))
    tap("收藏", CARD)
    library = snapshot("我的收藏", "导入兴趣")
    tap("导入兴趣", "我的收藏")
    system_back("粘贴文本", "已导入")
    device.report("pass", scenario="library", max_delta_dp=again(library, "我的收藏"))
    system_back("我的收藏")
    device.report("pass", scenario="discover", max_delta_dp=again(start, CARD))
    device.report("complete", offline=True, cases=6)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--run", action="store_true")
    if parser.parse_args().run:
        run()
    else:
        assert CARD == "徒步阿尔卑斯山，寻找光与构图" and RESULT in device.WORKS
        device.report("self_test_passed", device=False)


if __name__ == "__main__":
    sys.stdout.reconfigure(encoding="utf-8")
    try:
        main()
    except device.CheckError as error:
        device.report("failed", reason=str(error))
        sys.exit(1)

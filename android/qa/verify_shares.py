"""Regression for repeated Android shares. Only for a disposable offline Island_AOSP35 pilot."""
import argparse
import shlex
import sys
import time

import verify_return as device
import verify_sources as ui
from verify_journeys import labels
from verify_navigation import snapshot, system_back, tap

# On this AVD a separate two-item, synthetic batch demonstrates that undo leaves other data alone.
PRIOR = "2 条 · 摄影、AI"
PHOTO = ("徒步摄影的构图过程", ui.CASES[0][-1], "1 条 · 摄影、徒步")
CRAFT = ("木工手作", ui.CASES[1][-1], "1 条 · 手作")
HOME = ("演示选集", "自动学习", "博客 · 生活", device.DEFAULT)


def deliver(item, suffix="first"):
    ui.offline()
    device.focus("island")
    title, link, _ = item
    text = f"【{title}-哔哩哔哩】 {link}?spm_id_from=island_demo_{suffix}"
    status = device.adb("shell", "am", "start", "-W", "-n", device.APP + "/.MainActivity",
                        "-a", "android.intent.action.SEND", "-t", "text/plain",
                        "--es", "android.intent.extra.TEXT", shlex.quote(text))
    device.check("Status: ok" in status, "无法送达模拟分享")
    time.sleep(.8)


def preview(item, duplicate=False):
    expected = "相同兴趣已导入" if duplicate else "确认导入 1 条"
    rows = snapshot("预览兴趣", item[0], "B站", expected)
    values = labels(rows)
    device.check(not any("spm_id_from" in text or "island_demo_" in text for text in values),
                 "预览泄露了跟踪标记")
    device.check(not duplicate or "确认导入 1 条" not in values, "重复导入仍可提交")
    return rows


def batches(*added):
    rows = snapshot("已导入", "导入兴趣", PRIOR, *(x[2] for x in added))
    actual = [name for name, _, _ in rows if name.startswith(("1 条 · ", "2 条 · "))]
    device.check(actual == [item[2] for item in added] + [PRIOR], "已导入的批次顺序不符")
    buttons = [box for text, _, box in rows if text == "整批撤销"]
    device.check(len(buttons) == len(actual), "未找到对应批次的操作")
    return rows, buttons


def undo_newest(*added):
    # Only the synthetic top row just confirmed by this run may be undone.
    rows, buttons = batches(*added)
    _, y = ui.pick(rows, added[0][2])
    x, button_y = device.center(buttons[0])
    device.check(abs(button_y - y) < 60 and device.center(buttons[1])[1] > button_y + 95,
                 "撤销按钮与预期行不一致")
    device.input_event("tap", x, button_y)
    time.sleep(.5)
    tap("确认撤销", "撤销这批导入？", "移除这 1 条导入记录。其他批次、已有偏好和收藏都会保留。")
    batches(*added[1:])


def run():
    start = snapshot(*HOME)
    device.check("300" in device.adb("shell", "wm", "density") and
                 "720x1560" in device.adb("shell", "wm", "size"), "需要标准模拟器尺寸")
    device.report("start", offline=True, viewport=device.fingerprint(start))
    tap("收藏", *HOME)
    tap("导入兴趣", "我的收藏")
    tap("已导入", "粘贴文本")
    batches()
    system_back("已导入", PRIOR)
    tap("发现", "我的收藏")
    device.compare(start, snapshot(*HOME), 1.875)
    deliver(PHOTO)
    ui.act(preview(PHOTO), "确认导入 1 条")
    batches(PHOTO)
    device.report("pass", case="first-confirmed")
    deliver(CRAFT)
    before = preview(CRAFT)
    device.report("pass", case="next-preview")
    deliver(PHOTO, "conflict")
    drift = device.compare(before, preview(CRAFT), 1.875)
    device.report("pass", case="pending-protected", max_delta_dp=drift)
    tap("确认导入 1 条", CRAFT[0])
    batches(CRAFT, PHOTO)
    deliver(CRAFT, "duplicate")
    preview(CRAFT, duplicate=True)
    device.report("pass", case="same-work-different-parameters")
    system_back("预览兴趣", "相同兴趣已导入")
    tap("已导入", "粘贴文本")
    undo_newest(CRAFT, PHOTO)
    undo_newest(PHOTO)
    device.report("pass", case="both-undone-prior-preserved")
    system_back("已导入", PRIOR)
    end = snapshot(*HOME)
    drift = device.compare(start, end, 1.875)
    device.report("complete", cases=5, max_delta_dp=drift, viewport=device.fingerprint(end))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--run", action="store_true")
    if parser.parse_args().run:
        run()
    else:
        assert PHOTO[1] != CRAFT[1] and all(item[1].startswith("https://www.bilibili.com/video/BV")
                                             for item in (PHOTO, CRAFT))
        device.report("self_test_passed", device=False, shares=2)


if __name__ == "__main__":
    sys.stdout.reconfigure(encoding="utf-8")
    try:
        main()
    except device.CheckError as exc:
        device.report("failure", detail=str(exc))
        sys.exit(1)

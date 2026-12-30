"""Check a *complete* offline run. Never calls ADB or creates a report by combining partial tests."""
import argparse
import json
import math
import re
from pathlib import Path

from verify_return import check, CheckError, WORKS
from verify_sources import CASES, REOPEN


def load_rows(path):
    return [json.loads(line) for line in path.read_text(encoding="utf-8-sig").splitlines() if line.strip()]


def delta(row):
    d = row["max_delta_dp"]
    check(type(d) in (int, float) and math.isfinite(d) and 0 <= d <= 8, "Invalid viewport delta")
    return d


def valid_pass(row):
    check(row["event"] == "pass" and row["viewer_address_checked"] is True
          and row["overlay_removed"] is True, "Unverified address or overlay")
    return delta(row)


def navigation(rows):
    check(len(rows) == 10 and rows[0]["event"] == "scroll" and type(rows[0]["delta_px"]) is int
          and rows[0]["delta_px"] > 80, "Missing navigation or actual scroll")
    for n, method in enumerate(("icon", "system")):
        for row, event in zip(rows[1 + 2*n:3 + 2*n], ("attempt", "pass")):
            check(row["event"] == event and row["method"] == method and row["scenario"] == "previous-related",
                  "Missing Back method")
    for row, step in zip(rows[5:9], ("original-list", "chat", "library", "discover")):
        check(row["event"] == "pass" and row["scenario"] == step, "Navigation step missing")
    check(rows[-1] == dict(event="complete", offline=True, cases=6), "Missing navigation completion")
    return dict(cases=6, scroll_px=rows[0]["delta_px"], max_delta_dp=max(delta(rows[i]) for i in (2, 4, 5, 6, 7, 8)))


def sources(rows, cases=CASES):
    check(len(rows) == 2 * len(cases) + 1, "Incomplete or repeated source run")
    peak = 0
    for i, (source, topic, _, _) in enumerate(cases):
        before, after = rows[2 * i:2 * i + 2]
        check(before["event"] == "attempt", "Missing source attempt")
        for event in (before, after):
            check((event["source"], event["topic"]) == (source, topic), "Mismatched source or topic")
        check(after["method"] == ("direct" if source == "博客" else "preview"), "Wrong launch path")
        peak = max(peak, valid_pass(after))
    last = rows[-1]
    check(last["event"] == "complete" and last["items"] == len(cases) and last["offline"] is True,
          "Missing offline completion marker")
    return dict(sources=len({case[0] for case in cases}), items=len(cases), max_delta_dp=peak)


def trips(rows):
    check(len(rows) == 45 and rows[0]["event"] == "start" and rows[0]["count"] == 20
          and rows[0]["airplane"] is True, "Expected one offline run of 20 plus one recents check")
    start = rows[0]
    check(start["title"] in WORKS and re.fullmatch("[0-9a-f]{16}", start["visible"]),
          "Missing initial demonstration target or viewport")
    check(start["resolution"] == [720, 1560] and start["dpi"] == 300, "Unexpected display configuration")
    width, height = start["resolution"]

    def box(value):
        check(isinstance(value, list) and len(value) == 4 and all(type(c) is int for c in value)
              and 0 <= value[0] < value[2] <= width and 0 <= value[1] < value[3] <= height,
              "Target outside visible screen")
        return value

    peak = 0
    # Earlier reports did not include the initial rectangle. Compare the first returned
    # rectangle only when that round verified an exact match to the start viewport.
    baseline = box(start["target"]) if "target" in start else None
    if baseline is None and rows[2]["max_delta_dp"] == 0:
        baseline = box(rows[2]["target_after"])
    for n in range(1, 22):
        method = "overlay" if n <= 20 else "close-recents"
        before = rows[2 * n - 1]
        after = rows[2 * n + int(n == 21)]
        check(before["event"] == "attempt", "Missing trip attempt")
        for event in (before, after):
            check(event["n"] == n and event["method"] == method, "Out-of-order trip or method")
        check(after["dragged"] is (n == 1) and before["drag"] is (n == 1), "Missing drag verification")
        delta = valid_pass(after)
        for key in ("target_before", "target_after"):
            rect = box(after[key])
            if baseline is None:
                continue
            offset = max(abs(a - b) for a, b in zip(baseline, rect)) * 160 / start["dpi"]
            check(offset <= 8, "Target moved outside tolerance")
            if key == "target_after":
                check(round(offset, 2) <= delta, "Reported drift is smaller than the target displacement")
        check(re.fullmatch("[0-9a-f]{16}", after["visible"]) and
              (delta > 0 or after["visible"] == start["visible"]), "Inconsistent viewport fingerprint")
        if n == 21:
            closed = rows[42]
            check(closed["event"] == "close" and closed["n"] == 21 and closed["overlay_removed"] is True
                  and closed["viewer_retained"] is True, "Recents check did not preserve viewer")
        peak = max(peak, delta)
    check(rows[-1] == dict(event="complete", overlay_returns=20, close_recents=1), "Wrong final marker")
    return dict(overlay_returns=20, close_recents=1, max_delta_dp=peak)


def journeys(paths):
    from verify_journeys import CONTEXTS, DWELL, PETS, PROFILES, SAVED, demo_links
    from verify_return import DEFAULT

    links = demo_links()
    pending = {(profile, pet) for profile in PROFILES for pet in PETS}
    peak = dwell = 0
    for path in paths:
        rows = load_rows(path)
        start = rows[0]
        pair = (start["profile"], start["pet"])
        check(pair in pending and start["event"] == "start" and start["offline"] is True,
              "Expected an independent offline journey for each profile and companion")
        pending.remove(pair)
        long_visit = pair == (PROFILES[1], PETS[0])
        check(len(rows) == 2 * len(CONTEXTS) + 2 + int(long_visit), "Incomplete or extended journey")
        cursor = 1
        for context in CONTEXTS:
            before = rows[cursor]
            cursor += 1
            measure = long_visit and context == "filter"
            if measure:
                check(rows[cursor] == dict(event="waiting", duration=DWELL), "Missing extended visit")
                cursor += 1
            after = rows[cursor]
            cursor += 1
            drift = valid_pass(after)
            peak = max(peak, drift)
            title = before["card"]
            check(before["event"] == "attempt" and before["context"] == context == after["context"]
                  and title in links and title == after["card"], "Mismatched journey item")
            check(after["dragged"] is (context == "home"), "Unexpected journey drag status")
            check(all(re.fullmatch("[0-9a-f]{16}", row["viewport"]) for row in (before, after))
                  and (drift > 0 or before["viewport"] == after["viewport"]), "Mismatched journey viewport")
            seconds = after["dwell_sec"]
            check(type(seconds) in (int, float) and math.isfinite(seconds) and seconds >= 0, "Invalid dwell")
            if measure:
                check(seconds >= DWELL, "Extended visit ended early")
                dwell = seconds
            check({"home": title == start["initial"], "deep": title != start["initial"],
                   "filter": title == DEFAULT, "chat": links[title].startswith("https://github.com/"),
                   "saved": title == SAVED}[context], "Unexpected work for journey")
        last = rows[cursor]
        check(last["event"] == "complete" and last["restored_filter"] is True
              and (last["profile"], last["pet"]) == pair, "Did not restore the filtered feed")
        peak = max(peak, delta(last))
    check(not pending, "Not all four combinations were verified")
    return dict(groups=len(paths), returns=len(paths) * len(CONTEXTS), long_visit_sec=dwell, max_delta_dp=peak)


def shares(rows):
    cases = ("first-confirmed", "next-preview", "pending-protected",
             "same-work-different-parameters", "both-undone-prior-preserved")
    check(len(rows) == len(cases) + 2 and rows[0]["event"] == "start" and rows[0]["offline"] is True,
          "Incomplete or repeated sharing run")
    for row, name in zip(rows[1:-1], cases):
        check(row["event"] == "pass" and row["case"] == name, "Missing consecutive share step")
    end = rows[-1]
    check(end["event"] == "complete" and end["cases"] == len(cases), "No share completion")
    check(all(re.fullmatch("[0-9a-f]{16}", row["viewport"]) for row in (rows[0], end))
          and (delta(end) > 0 or rows[0]["viewport"] == end["viewport"]), "Wrong feed after shares")
    return dict(cases=len(cases), max_delta_dp=max(delta(rows[3]), delta(end)))


def cache(rows):
    # A separate offline debug package exercises the full gesture and draw callback.
    sizes = (2, 6, 60, 294)
    check(len(rows) % len(sizes) == 0, "Incomplete cache run")
    width = len(rows) // len(sizes)
    check(width - 1 in (1, 3, 5), "Unexpected cache sample count")
    medians = {}
    for i, size in enumerate(sizes):
        group = rows[i * width:(i + 1) * width]
        check(all(x == dict(mode="cache", size=size, fixture="pass") for x in group[:-1]),
              "Missing successful cache sample")
        row = group[-1]
        values = row["release_to_draw_ms"]
        check(row["size"] == size and row["after"] == size + 6 and type(row["extra_usage"]) is int
              and row["extra_usage"] == 0, "Wrong cache result or charge")
        check(isinstance(values, list) and len(values) == width - 1
              and all(type(ms) is int and ms >= 0 for ms in values), "Invalid gesture timing")
        median = sorted(values)[len(values) // 2]
        check(type(row["median_ms"]) is int and row["median_ms"] == median, "Incorrect cache median")
        medians[size] = median
    return dict(gestures=(width - 1) * len(sizes), median_ms=medians, extra_usage=0)


def rotation(rows, landscape):
    from verify_return import DEFAULT
    check(len(rows) == 4, "Incomplete rotation run")
    start, external, returned, end = rows
    check(start["event"] == "start" and start["title"] == DEFAULT and start["landscape"] is landscape,
          "Wrong rotation case")
    check(external["event"] == "rotated" and external["viewer_address_checked"] is True
          and returned["event"] == "returned" and returned["overlay_removed"] is True,
          "Incomplete rotated return")
    width, height = (1560, 720) if landscape else (720, 1560)
    for bounds, w, h, minimum in ((start["rect"], 720, 1560, 34), (external["overlay"], 1560, 720, 0),
                                  (returned["target"], width, height, 34)):
        left, top, right, bottom = bounds
        check(all(type(x) is int for x in bounds) and 0 <= left < right <= w and 0 <= top < bottom <= h
              and bottom - top > minimum, "Clipped or missing rotation target")
    check(end["event"] == "complete" and end["restored_rotation"] is True, "Rotation not restored")
    return dict(landscape=landscape, max_delta_dp=delta(end))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("sources", type=Path)
    parser.add_argument("returns", type=Path)
    parser.add_argument("--reopen", type=Path, help="Additional A–B–A revisit log")
    parser.add_argument("--navigation", type=Path, help="Additional in-app Back log")
    parser.add_argument("--journeys", type=Path, nargs=4, help="Four five-journey logs, one per combination")
    parser.add_argument("--shares", type=Path, help="Consecutive synthetic Android shares")
    parser.add_argument("--cache", type=Path, help="Offline debug fixture cache gesture log")
    parser.add_argument("--rotation", type=Path, nargs=2, metavar=("PORTRAIT", "LANDSCAPE"),
                        help="Rotated viewer, returning in portrait then in landscape")
    args = parser.parse_args()
    try:
        verified = {
            "cases": sources(load_rows(args.sources)),
            "trips": trips(load_rows(args.returns)),
        }
        if args.reopen:
            verified["reopen"] = sources(load_rows(args.reopen), REOPEN)
        if args.navigation:
            verified["navigation"] = navigation(load_rows(args.navigation))
        if args.journeys:
            verified["journeys"] = journeys(args.journeys)
        if args.shares:
            verified["shares"] = shares(load_rows(args.shares))
        if args.cache:
            verified["fixture_cache"] = cache(load_rows(args.cache))
        if args.rotation:
            verified["rotation"] = [rotation(load_rows(path), case)
                                    for path, case in zip(args.rotation, (False, True))]
    except (CheckError, OSError, ValueError, KeyError, TypeError, IndexError) as exc:
        parser.error(f"Invalid device reports: {exc}")
    print(json.dumps(verified, sort_keys=True))


if __name__ == "__main__":
    main()

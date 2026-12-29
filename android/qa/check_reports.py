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


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("sources", type=Path)
    parser.add_argument("returns", type=Path)
    parser.add_argument("--reopen", type=Path, help="Additional A–B–A revisit log")
    parser.add_argument("--navigation", type=Path, help="Additional in-app Back log")
    parser.add_argument("--journeys", type=Path, nargs=4, help="Four five-journey logs, one per combination")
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
    except (CheckError, OSError, ValueError, KeyError, TypeError, IndexError) as exc:
        parser.error(f"Invalid device reports: {exc}")
    print(json.dumps(verified, sort_keys=True))


if __name__ == "__main__":
    main()

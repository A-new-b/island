"""Rank public metadata, never a user's browsing history."""
from collections import defaultdict, deque
import math
import re
import unicodedata
from datetime import datetime, timezone

from catalog import tags_for

NOISE = ("不看后悔", "不学就", "你就落后", "最后机会", "限时抢", "一夜暴富", "月入十万")
PRACTICE = ("实测", "实践", "记录", "复盘", "实拍", "实验", "源码", "教程", "步骤", "亲历")


def normalized(text):
    return unicodedata.normalize("NFKC", text).casefold()


def tokens(text):
    """Index Chinese bigrams and separate Latin words for inexpensive offline matching."""
    result = set()
    for term in re.findall(r"[a-z0-9+#.]+|[\u3400-\u9fff]+", normalized(text)):
        if "\u3400" <= term[0] <= "\u9fff" and len(term) > 1:
            result.update(term[i:i+2] for i in range(len(term)-1))
        elif len(term) > 1:
            result.add(term)
    return result


def title_key(item):
    return re.sub(r"\W", "", normalized(item["title"]))


def unique(items):
    ids, titles = set(), set()
    for item in items:
        title = title_key(item)
        if item["id"] in ids or len(title) >= 9 and title in titles:
            continue
        titles.add(title)
        ids.add(item["id"])
        yield item


def overlap(left, right):
    return len(left & right) / math.sqrt(len(left) * len(right)) if left and right else 0


def quality(item):
    title = item["title"]
    score = int(any(word in title for word in PRACTICE))
    if any(word in title for word in NOISE):
        score -= 5
    if len(title) < 5:
        score -= 1
    return score


def freshness(date):
    if not date:
        return 0
    days = (datetime.now(timezone.utc) - datetime.fromisoformat(date)).days
    return max(0, 1 - max(days, 0)/30)

def rank(items, mode, query, related=None, vectors=None):
    q = normalized(query.q.strip())
    terms = tokens(q)
    tags = set(tags_for(q))
    wants = [normalized(t.strip()) for t in query.topics if t.strip()]
    if related:
        terms = tokens(related["title"] + " " + related["reason"])
        tags = set(related["tags"])
    scores = []
    for item in unique(items):
        if query.kind != "all" and item["kind"] != query.kind:
            continue
        if query.site and item["site"] != query.site:
            continue
        title = normalized(item["title"])
        text = title + " " + normalized(item["reason"]) + " " + " ".join(item["tags"]).casefold()
        hit = int(bool(q) and q in text)
        common = len(tags.intersection(item["tags"]))
        similar = overlap(terms, tokens(text)) if terms else 0
        preferred = any(term in text for term in wants)
        base = quality(item) + freshness(item["published"])
        if mode == "similar":
            if item["id"] == related["id"] or title_key(item) == title_key(related):
                continue
            semantic = (vectors or {}).get(item["id"], 0)
            if not common and similar < .06 and semantic < .5:
                continue
            score = common * 3 + similar * 12 + semantic * 6 + base * .3
            match = "主题相近" if common else "语义相近" if semantic >= .5 else "关键词相近"
        elif mode == "search":
            if not hit and not common and not similar and item["origin"] != "web":
                continue
            score = hit * 8 + 3 * (q in title) + common + similar * 10 + base
            match = "标题匹配" if q in title else "联网结果" if item["origin"] == "web" else "相关内容"
        else:
            score = base + 4 * preferred + 4 * hit + similar * 6
            match = "兴趣匹配" if preferred or hit else "实践分享" if quality(item) > 0 else "来源推荐"
        scores.append((score, dict(item, match=match)))
    ordered = sorted(scores, key=lambda pair: -pair[0])
    if mode != "discover":
        return [item for _, item in ordered]
    # A small penalty after each pick keeps prolific publishers from filling a page.
    result, counts = [], {}
    groups = defaultdict(deque)
    for pair in ordered:
        groups[pair[1]["site"]].append(pair)
    while groups and len(result) <= query.offset + query.limit:
        site = max(groups, key=lambda key: groups[key][0][0] - 1.5 * counts.get(key, 0))
        _, item = groups[site].popleft()
        if not groups[site]:
            del groups[site]
        result.append(item)
        counts[site] = counts.get(site, 0) + 1
    return result

"""Dual Bilibili crawlers (Recent vertical expansion + Tiered Historical backfill) and Astra curation."""
import asyncio
import logging
import time
from pathlib import Path

import httpx

from enrich import BILI_HEADERS, canonical_url, enrich_url, extract_bvid
from search import curate_candidates, has_llm
from storage import (
    aggregate_preferences,
    approve_to_curated,
    drop_raw_item,
    get_crawler_config,
    get_raw,
    get_user_state,
    list_pending_raw,
    list_unreviewed_for_user,
    now_iso,
    sample_bvid_seeds,
    save_crawler_config,
    save_user_curation,
)

BILIBILI_REGIONS = {
    36: "知识",
    188: "科技",
    160: "生活",
    95: "数码",
    161: "手工",
    231: "计算机技术",
    212: "美食制作",
    181: "影视",
    177: "纪录片",
    250: "出行",
    1: "动画",
    3: "音乐",
}


def _parse_duration(val) -> int:
    if isinstance(val, (int, float)):
        return int(val)
    if isinstance(val, str) and ":" in val:
        parts = [int(p) for p in val.split(":") if p.isdigit()]
        if len(parts) == 2:
            return parts[0] * 60 + parts[1]
        if len(parts) == 3:
            return parts[0] * 3600 + parts[1] * 60 + parts[2]
    try:
        return int(val or 0)
    except (ValueError, TypeError):
        return 0


def _passes_threshold(entry: dict, *, min_views: int, min_duration: int, min_like_rate: float) -> tuple[bool, str]:
    views = int(entry.get("views") or 0)
    likes = int(entry.get("likes") or 0)
    duration = int(entry.get("duration") or 0)

    if views < min_views:
        return False, f"views<{min_views}"
    if min_duration > 0 and duration > 0 and duration < min_duration:
        return False, f"dur<{min_duration}s"
    if min_like_rate > 0 and views > 0 and likes > 0:
        if (likes / views) < min_like_rate:
            return False, f"like_rate<{min_like_rate:.3f}"
    return True, "ok"


def _record_bili_item(found: dict[str, dict], raw: dict, source_tag: str) -> None:
    bvid = raw.get("bvid") or extract_bvid(str(raw.get("short_link_v2") or ""))
    if not bvid:
        return
    url = canonical_url(bvid)
    stat = raw.get("stat") if isinstance(raw.get("stat"), dict) else {}
    views = int(stat.get("view") or raw.get("play") or 0)
    likes = int(stat.get("like") or raw.get("like") or 0)
    coins = int(stat.get("coin") or 0)
    favs = int(stat.get("favorite") or 0)
    duration = _parse_duration(raw.get("duration"))
    existing = found.get(url)
    if not existing or views > existing["views"]:
        found[url] = {
            "url": url,
            "bvid": bvid,
            "title": str(raw.get("title") or "").strip(),
            "views": views,
            "likes": likes,
            "coins": coins,
            "favs": favs,
            "duration": duration,
            "pubdate": int(raw.get("pubdate") or 0),
            "source": source_tag,
        }


def _engagement_rank(x: dict) -> float:
    views = max(1, int(x.get("views") or 0))
    likes = int(x.get("likes") or 0)
    favs = int(x.get("favs") or 0)
    coins = int(x.get("coins") or 0)
    # Soft engagement signal (like/fav/coin ratio boosts ranking without hard-dropping low-like tutorials)
    soft_ratio = (likes + favs * 2 + coins * 2) / views
    return soft_ratio * 8000.0 + min(views, 1_500_000) / 80000.0


async def _fetch_recent_candidates(client: httpx.AsyncClient, cfg: dict) -> list[dict]:
    """Recent pool: selected vertical regions (3-day) + recent (<=30d) related expansion + optional popular."""
    found: dict[str, dict] = {}
    regional_bvids: list[str] = []

    # 1. Vertical regional 3-day rankings (avoids site-wide entertainment popular noise)
    for rid in cfg.get("bilibili_rids") or []:
        try:
            r = await client.get(
                "https://api.bilibili.com/x/web-interface/ranking/region",
                params={"rid": int(rid), "day": 3},
                headers=BILI_HEADERS,
                timeout=15,
            )
            r.raise_for_status()
            payload = r.json()
            if payload.get("code") == 0 and isinstance(payload.get("data"), list):
                for idx, item in enumerate(payload["data"]):
                    if isinstance(item, dict):
                        _record_bili_item(found, item, f"crawl:bili:rid{rid}")
                        if idx == 0 and item.get("bvid"):
                            regional_bvids.append(item["bvid"])
        except (httpx.HTTPError, ValueError) as exc:
            logging.warning("Bilibili region rid=%s failed: %s", rid, type(exc).__name__)
        await asyncio.sleep(0.3)

    # 2. Expand recent videos (published within last 30 days) via related graph on regional leaders
    recent_cutoff = int(time.time()) - 30 * 86400
    for bvid in regional_bvids[:5]:
        try:
            r = await client.get(
                "https://api.bilibili.com/x/web-interface/archive/related",
                params={"bvid": bvid},
                headers=BILI_HEADERS,
                timeout=15,
            )
            r.raise_for_status()
            payload = r.json()
            if payload.get("code") == 0 and isinstance(payload.get("data"), list):
                for item in payload["data"]:
                    if isinstance(item, dict) and int(item.get("pubdate") or 0) >= recent_cutoff:
                        _record_bili_item(found, item, f"crawl:bili:recent_rel:{bvid}")
        except (httpx.HTTPError, ValueError) as exc:
            logging.warning("Bilibili recent related (%s) failed: %s", bvid, type(exc).__name__)
        await asyncio.sleep(0.35)

    # 3. Optional site-wide popular pages (default 0 so recent feed stays focused on chosen regions)
    popular_pages = int(cfg.get("popular_pages") or 0)
    for pn in range(1, popular_pages + 1):
        try:
            r = await client.get(
                "https://api.bilibili.com/x/web-interface/popular",
                params={"ps": 20, "pn": pn},
                headers=BILI_HEADERS,
                timeout=15,
            )
            r.raise_for_status()
            payload = r.json()
            if payload.get("code") == 0:
                for item in (payload.get("data") or {}).get("list") or []:
                    if isinstance(item, dict):
                        _record_bili_item(found, item, f"crawl:bili:popular:p{pn}")
        except (httpx.HTTPError, ValueError) as exc:
            logging.warning("Bilibili popular p%d failed: %s", pn, type(exc).__name__)
        await asyncio.sleep(0.35)

    items = list(found.values())
    items.sort(key=_engagement_rank, reverse=True)
    return items


async def _fetch_archive_candidates(db, client: httpx.AsyncClient, cfg: dict) -> list[dict]:
    """Broad historical pool: multi-seed related graph walk (300-400 candidates/round) + 7d regions + precious."""
    found: dict[str, dict] = {}
    archive_days = int(cfg.get("archive_days") or 365)
    min_pubdate = (int(time.time()) - archive_days * 86400) if archive_days > 0 else 0

    def maybe_record(item: dict, tag: str) -> None:
        pub = int(item.get("pubdate") or 0)
        if min_pubdate > 0 and pub > 0 and pub < min_pubdate:
            return
        _record_bili_item(found, item, tag)

    # 1. Broad related-video graph walk across 9 random Bilibili videos already in DB
    seed_urls = sample_bvid_seeds(db, limit=9)
    for su in seed_urls:
        bvid = extract_bvid(su)
        if not bvid:
            continue
        try:
            r = await client.get(
                "https://api.bilibili.com/x/web-interface/archive/related",
                params={"bvid": bvid},
                headers=BILI_HEADERS,
                timeout=15,
            )
            r.raise_for_status()
            payload = r.json()
            if payload.get("code") == 0 and isinstance(payload.get("data"), list):
                for item in payload["data"]:
                    if isinstance(item, dict):
                        maybe_record(item, f"archive:bili:related:{bvid}")
        except (httpx.HTTPError, ValueError) as exc:
            logging.warning("Bilibili related (%s) failed: %s", bvid, type(exc).__name__)
        await asyncio.sleep(0.35)

    # 2. 7-day regional rankings for breadth across all configured regions
    for rid in (cfg.get("bilibili_rids") or [])[:6]:
        try:
            r = await client.get(
                "https://api.bilibili.com/x/web-interface/ranking/region",
                params={"rid": int(rid), "day": 7},
                headers=BILI_HEADERS,
                timeout=15,
            )
            r.raise_for_status()
            payload = r.json()
            if payload.get("code") == 0 and isinstance(payload.get("data"), list):
                for item in payload["data"]:
                    if isinstance(item, dict):
                        maybe_record(item, f"archive:bili:d7:rid{rid}")
        except (httpx.HTTPError, ValueError) as exc:
            logging.warning("Bilibili d7 region rid=%s failed: %s", rid, type(exc).__name__)
        await asyncio.sleep(0.3)

    # 3. Official all-time classics as extra seeds (only included if within window or window=0)
    try:
        r = await client.get(
            "https://api.bilibili.com/x/web-interface/popular/precious",
            params={"page_size": 50, "page": 1},
            headers=BILI_HEADERS,
            timeout=15,
        )
        r.raise_for_status()
        payload = r.json()
        if payload.get("code") == 0:
            for item in (payload.get("data") or {}).get("list") or []:
                if isinstance(item, dict):
                    maybe_record(item, "archive:bili:precious")
    except (httpx.HTTPError, ValueError) as exc:
        logging.warning("Bilibili precious failed: %s", type(exc).__name__)

    items = list(found.values())
    items.sort(key=_engagement_rank, reverse=True)
    return items


async def run_crawl_cycle(
    db,
    client: httpx.AsyncClient,
    media_dir: Path,
    enrich_delay: float = 2.5,
) -> dict:
    """Recent Crawler: captures broader fresh vertical videos with low view bar and soft like-rate ranking."""
    cfg = get_crawler_config(db)
    candidates = await _fetch_recent_candidates(client, cfg)

    min_views = int(cfg.get("min_views") or 1000)
    min_duration = int(cfg.get("min_duration") or 60)
    min_like_rate = float(cfg.get("min_like_rate") or 0.0)
    batch_limit = int(cfg.get("crawl_batch") or 18)

    scanned = len(candidates)
    passed = 0
    skipped_existing = 0
    filtered_out = 0
    added = 0

    for entry in candidates:
        if get_raw(db, entry["url"]):
            skipped_existing += 1
            continue
        ok, _ = _passes_threshold(
            entry, min_views=min_views, min_duration=min_duration, min_like_rate=min_like_rate
        )
        if not ok:
            filtered_out += 1
            continue
        passed += 1
        if added >= batch_limit:
            continue
        item = await enrich_url(
            db, client, entry["url"], media_dir, force=False, source=entry["source"]
        )
        if item:
            added += 1
        if added < batch_limit and enrich_delay > 0:
            await asyncio.sleep(enrich_delay)

    summary = f"近期扫描 {scanned} 条 · 通过 {passed} · 过滤 {filtered_out} · 已存在 {skipped_existing} · 新入库 {added} 条"
    save_crawler_config(db, {"last_crawl_at": now_iso(), "last_crawl_summary": summary})
    return {
        "mode": "recent",
        "scanned": scanned,
        "passed": passed,
        "filtered_out": filtered_out,
        "skipped_existing": skipped_existing,
        "added": added,
        "summary": summary,
    }


async def run_archive_crawl_cycle(
    db,
    client: httpx.AsyncClient,
    media_dir: Path,
    enrich_delay: float = 2.5,
) -> dict:
    """Tiered Historical Backfill: fills high-bar classics first, then smoothly falls back to low-bar archive gems."""
    cfg = get_crawler_config(db)
    candidates = await _fetch_archive_candidates(db, client, cfg)

    high_views = int(cfg.get("archive_min_views") or 50000)
    low_views = min(high_views, int(cfg.get("archive_low_min_views") or 5000))
    min_duration = int(cfg.get("archive_min_duration") or 120)
    low_duration = max(60, min_duration - 30)
    min_like_rate = float(cfg.get("archive_min_like_rate") or 0.0)
    batch_limit = int(cfg.get("archive_batch") or 10)

    scanned = len(candidates)
    skipped_existing = 0
    high_pool: list[dict] = []
    low_pool: list[dict] = []
    filtered_out = 0

    for entry in candidates:
        if get_raw(db, entry["url"]):
            skipped_existing += 1
            continue
        ok_high, _ = _passes_threshold(
            entry, min_views=high_views, min_duration=min_duration, min_like_rate=min_like_rate
        )
        if ok_high:
            high_pool.append(entry)
            continue
        ok_low, _ = _passes_threshold(
            entry, min_views=low_views, min_duration=low_duration, min_like_rate=min_like_rate
        )
        if ok_low:
            low_pool.append(entry)
        else:
            filtered_out += 1

    # Prioritize Tier 1 (high bar), then auto-fallback to Tier 2 (lower bar) to fill remaining batch quota.
    selected = [(e, "high") for e in high_pool[:batch_limit]]
    if len(selected) < batch_limit:
        rem = batch_limit - len(selected)
        selected.extend((e, "low") for e in low_pool[:rem])

    added_high = 0
    added_low = 0
    for idx, (entry, tier) in enumerate(selected):
        item = await enrich_url(
            db, client, entry["url"], media_dir, force=False, source=f"{entry['source']}:{tier}"
        )
        if item:
            if tier == "high":
                added_high += 1
            else:
                added_low += 1
        if idx + 1 < len(selected) and enrich_delay > 0:
            await asyncio.sleep(enrich_delay)

    added = added_high + added_low
    win = f"近{int(cfg.get('archive_days') or 0)}天" if int(cfg.get("archive_days") or 0) > 0 else "全历史"
    summary = (
        f"历史({win})扫描 {scanned} 条 · 已存在 {skipped_existing} · "
        f"高档入库 {added_high} + 降档入库 {added_low}（共 {added} 条，过滤 {filtered_out}）"
    )
    save_crawler_config(db, {"last_archive_at": now_iso(), "last_archive_summary": summary})
    return {
        "mode": "archive",
        "scanned": scanned,
        "skipped_existing": skipped_existing,
        "filtered_out": filtered_out,
        "added_high": added_high,
        "added_low": added_low,
        "added": added,
        "summary": summary,
    }


async def run_astra_curation(
    db,
    client: httpx.AsyncClient,
    limit: int = 10,
    llm_override: dict | None = None,
    media_dir: Path | None = None,
) -> dict:
    """Admin-triggered global Astra holistic curation (default or custom LLM)."""
    cfg = get_crawler_config(db)
    pending = list_pending_raw(db, limit=limit)
    if not pending:
        return {"reviewed": 0, "approved": 0, "dropped": 0, "summary": "暂无待评审内容"}

    min_score = float(cfg.get("astra_min_score") or 6.0)
    use_vision = bool(cfg.get("astra_vision", True))
    approved = 0
    dropped = 0
    use_custom = isinstance(llm_override, dict) and llm_override.get("mode") == "custom" and bool((llm_override.get("api_key") or "").strip())

    if (not cfg.get("astra_enabled", True) and not use_custom) or not has_llm(llm_override):
        for item in pending:
            approve_to_curated(
                db, item["url"],
                topic=item.get("topic", ""),
                style=item.get("style", ""),
                reason=item.get("reason", ""),
                quality_score=7.0,
            )
            approved += 1
        summary = f"未启用 Astra，直接放行 {approved} 条进精选库"
        save_crawler_config(db, {"last_curate_at": now_iso(), "last_curate_summary": summary})
        return {"reviewed": approved, "approved": approved, "dropped": 0, "summary": summary}

    prefs = aggregate_preferences(db)
    decisions = await curate_candidates(
        client, pending, prefs, llm_override=llm_override,
        media_dir=media_dir, use_vision=use_vision,
    )
    by_url = {d["url"]: d for d in decisions if isinstance(d, dict) and d.get("url")}

    for item in pending:
        verdict = by_url.get(item["url"])
        if not verdict:
            continue
        score = float(verdict.get("score") or 0)
        keep = str(verdict.get("verdict") or "").lower() == "keep" and score >= min_score
        if keep:
            approve_to_curated(
                db, item["url"],
                topic=verdict.get("topic") or item.get("topic", ""),
                style=verdict.get("style") or item.get("style", ""),
                reason=verdict.get("reason") or item.get("reason", ""),
                quality_score=score,
            )
            approved += 1
        else:
            reason = verdict.get("reject_reason") or f"Astra 评分 {score:.1f} 低于阈值 {min_score:.1f}"
            drop_raw_item(db, item["url"], reject_reason=reason)
            dropped += 1

    reviewed = approved + dropped
    tag = "自定义模型" if use_custom else "默认 Astra"
    summary = f"{tag}评审 {reviewed} 条 · 入精选库 {approved} 条 · 淘汰 {dropped} 条"
    save_crawler_config(db, {"last_curate_at": now_iso(), "last_curate_summary": summary})
    return {"reviewed": reviewed, "approved": approved, "dropped": dropped, "summary": summary}


async def curate_for_user_on_demand(
    db,
    client: httpx.AsyncClient,
    user_id: int,
    limit: int = 8,
    llm_override: dict | None = None,
    media_dir: Path | None = None,
) -> dict:
    """Async background output-stage curation: 1ms local recall Top-8 -> multimodal Astra filter."""
    pending = list_unreviewed_for_user(db, user_id, limit=limit)
    if not pending:
        return {"reviewed": 0, "approved": 0, "dropped": 0, "summary": "暂无未精筛的新候选"}

    cfg = get_crawler_config(db)
    min_score = float(cfg.get("astra_min_score") or 6.0)
    use_vision = bool(cfg.get("astra_vision", True))
    if not has_llm(llm_override):
        for item in pending:
            save_user_curation(
                db, user_id, item["url"], verdict="keep",
                topic=item.get("topic", ""), style=item.get("style", ""),
                reason=item.get("reason", ""), quality_score=7.0,
            )
        return {"reviewed": len(pending), "approved": len(pending), "dropped": 0, "summary": f"直接展示 {len(pending)} 条"}

    prefs = get_user_state(db, user_id)
    decisions = await curate_candidates(
        client, pending, prefs, llm_override=llm_override,
        media_dir=media_dir, use_vision=use_vision,
    )
    by_url = {d["url"]: d for d in decisions if isinstance(d, dict) and d.get("url")}
    approved = 0
    dropped = 0
    for item in pending:
        verdict = by_url.get(item["url"])
        if not verdict:
            continue
        score = float(verdict.get("score") or 0)
        keep = str(verdict.get("verdict") or "").lower() == "keep" and score >= min_score
        if keep:
            save_user_curation(
                db, user_id, item["url"], verdict="keep",
                topic=verdict.get("topic") or item.get("topic", ""),
                style=verdict.get("style") or item.get("style", ""),
                reason=verdict.get("reason") or item.get("reason", ""),
                quality_score=score,
            )
            approved += 1
        else:
            save_user_curation(
                db, user_id, item["url"], verdict="drop",
                reject_reason=verdict.get("reject_reason") or f"Astra 评分 {score:.1f} 低于阈值 {min_score:.1f}",
                quality_score=score,
            )
            dropped += 1
    return {
        "reviewed": approved + dropped,
        "approved": approved,
        "dropped": dropped,
        "summary": f"Astra 为你精筛 {approved + dropped} 条 · 推荐 {approved} 条 · 滤掉 {dropped} 条",
    }


async def recent_crawler_loop(
    db,
    client: httpx.AsyncClient,
    media_dir: Path,
    lock: asyncio.Lock,
    on_new_items=None,
    enrich_delay: float = 2.5,
) -> None:
    """Periodic Recent Crawler loop (default every 30 min, vertical regions + recent expansion)."""
    await asyncio.sleep(15)
    while True:
        cfg = get_crawler_config(db)
        if cfg.get("crawl_enabled", True):
            try:
                async with lock:
                    res = await run_crawl_cycle(db, client, media_dir, enrich_delay=enrich_delay)
                    if cfg.get("astra_enabled", False):
                        await run_astra_curation(db, client, limit=10, media_dir=media_dir)
                if on_new_items and res.get("added", 0) > 0:
                    on_new_items()
            except Exception as exc:
                logging.warning("Recent crawl cycle failed: %s", exc)
        interval_sec = max(300, int(get_crawler_config(db).get("crawl_interval_min") or 30) * 60)
        await asyncio.sleep(interval_sec)


async def archive_crawler_loop(
    db,
    client: httpx.AsyncClient,
    media_dir: Path,
    lock: asyncio.Lock,
    on_new_items=None,
    enrich_delay: float = 2.5,
) -> None:
    """Independent Tiered Historical Backfill loop (default every 10 min, high bar -> low bar fallback)."""
    await asyncio.sleep(35)
    while True:
        cfg = get_crawler_config(db)
        if cfg.get("archive_enabled", True):
            try:
                async with lock:
                    res = await run_archive_crawl_cycle(db, client, media_dir, enrich_delay=enrich_delay)
                if on_new_items and res.get("added", 0) > 0:
                    on_new_items()
            except Exception as exc:
                logging.warning("Archive crawl cycle failed: %s", exc)
        interval_sec = max(180, int(get_crawler_config(db).get("archive_interval_min") or 10) * 60)
        await asyncio.sleep(interval_sec)

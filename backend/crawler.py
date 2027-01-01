"""Scheduled Bilibili collector with configurable quality pre-filter and Astra curation."""
import asyncio
import logging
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


def _passes_prefilter(entry: dict, cfg: dict) -> tuple[bool, str]:
    views = int(entry.get("views") or 0)
    likes = int(entry.get("likes") or 0)
    duration = int(entry.get("duration") or 0)

    min_views = int(cfg.get("min_views") or 0)
    min_duration = int(cfg.get("min_duration") or 0)
    min_like_rate = float(cfg.get("min_like_rate") or 0.0)

    if views < min_views:
        return False, f"views<{min_views}"
    if min_duration > 0 and duration > 0 and duration < min_duration:
        return False, f"dur<{min_duration}s"
    if min_like_rate > 0 and views > 0 and likes > 0:
        if (likes / views) < min_like_rate:
            return False, f"like_rate<{min_like_rate:.3f}"
    return True, "ok"


async def _fetch_bilibili_candidates(client: httpx.AsyncClient, cfg: dict) -> list[dict]:
    found: dict[str, dict] = {}

    def record(raw: dict, source_tag: str):
        bvid = raw.get("bvid") or extract_bvid(str(raw.get("short_link_v2") or ""))
        if not bvid:
            return
        url = canonical_url(bvid)
        stat = raw.get("stat") if isinstance(raw.get("stat"), dict) else {}
        views = int(stat.get("view") or raw.get("play") or 0)
        likes = int(stat.get("like") or raw.get("like") or 0)
        duration = _parse_duration(raw.get("duration"))
        existing = found.get(url)
        if not existing or views > existing["views"]:
            found[url] = {
                "url": url,
                "bvid": bvid,
                "title": str(raw.get("title") or "").strip(),
                "views": views,
                "likes": likes,
                "duration": duration,
                "source": source_tag,
            }

    # 1. Popular pages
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
                        record(item, f"crawl:bili:popular:p{pn}")
        except (httpx.HTTPError, ValueError) as exc:
            logging.warning("Bilibili popular p%d failed: %s", pn, type(exc).__name__)
        await asyncio.sleep(0.4)

    # 2. Configured regions (3-day regional ranking)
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
                for item in payload["data"]:
                    if isinstance(item, dict):
                        record(item, f"crawl:bili:rid{rid}")
        except (httpx.HTTPError, ValueError) as exc:
            logging.warning("Bilibili region rid=%s failed: %s", rid, type(exc).__name__)
        await asyncio.sleep(0.4)

    # Sort newest/highest engagement mix: favor diverse regions while prioritizing good like ratio
    items = list(found.values())
    items.sort(key=lambda x: ((x["likes"] / max(1, x["views"])) * 10000 + min(x["views"], 500_000) / 50000), reverse=True)
    return items


async def run_crawl_cycle(
    db,
    client: httpx.AsyncClient,
    media_dir: Path,
    enrich_delay: float = 2.5,
) -> dict:
    """Crawl Bilibili sources, apply threshold pre-filter, and enrich new items into raw_items."""
    cfg = get_crawler_config(db)
    candidates = await _fetch_bilibili_candidates(client, cfg)

    scanned = len(candidates)
    passed = 0
    skipped_existing = 0
    filtered_out = 0
    added = 0
    batch_limit = int(cfg.get("crawl_batch") or 12)

    for entry in candidates:
        if get_raw(db, entry["url"]):
            skipped_existing += 1
            continue
        ok, _ = _passes_prefilter(entry, cfg)
        if not ok:
            filtered_out += 1
            continue
        passed += 1
        if added >= batch_limit:
            continue
        item = await enrich_url(
            db, client, entry["url"], media_dir,
            force=False, source=entry["source"],
        )
        if item:
            added += 1
        if added < batch_limit and enrich_delay > 0:
            await asyncio.sleep(enrich_delay)

    summary = f"扫描 {scanned} 条 · 初筛通过 {passed} · 过滤 {filtered_out} · 已存在 {skipped_existing} · 新入原始库 {added} 条"
    save_crawler_config(db, {"last_crawl_at": now_iso(), "last_crawl_summary": summary})
    return {
        "scanned": scanned,
        "passed": passed,
        "filtered_out": filtered_out,
        "skipped_existing": skipped_existing,
        "added": added,
        "summary": summary,
    }


async def run_astra_curation(
    db,
    client: httpx.AsyncClient,
    limit: int = 12,
    llm_override: dict | None = None,
    media_dir: Path | None = None,
) -> dict:
    """Run Astra holistic curation on pending raw_items -> curated_items (default or custom LLM)."""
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
        # Graceful fallback when Astra is disabled or unconfigured: promote raw items directly.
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
    limit: int = 10,
    llm_override: dict | None = None,
    media_dir: Path | None = None,
) -> dict:
    """Output-stage Astra curation: filter shared raw_items using THIS user's preferences + 2x2 video frames."""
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


async def crawler_loop(
    db,
    client: httpx.AsyncClient,
    media_dir: Path,
    lock: asyncio.Lock,
    enrich_delay: float = 2.5,
) -> None:
    """Periodic background scheduler: coarse-only Bilibili crawl into shared raw_items (no Astra on ingest)."""
    await asyncio.sleep(10)
    while True:
        cfg = get_crawler_config(db)
        if cfg.get("crawl_enabled", True):
            try:
                async with lock:
                    await run_crawl_cycle(db, client, media_dir, enrich_delay=enrich_delay)
                    # Only run global Astra on ingest if explicitly turned on in Admin Console.
                    if cfg.get("astra_enabled", False):
                        await run_astra_curation(db, client, limit=10, media_dir=media_dir)
            except Exception as exc:
                logging.warning("Scheduled crawl cycle failed: %s", exc)
        interval_sec = max(300, int(get_crawler_config(db).get("crawl_interval_min") or 30) * 60)
        await asyncio.sleep(interval_sec)

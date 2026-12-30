"""Lightweight metadata & media enrichment for Bilibili videos and articles."""
import asyncio
import html
import logging
import re
from datetime import datetime, timezone
from pathlib import Path
from urllib.parse import urljoin, urlsplit

import httpx

from media import USER_AGENT, extract_videoshot_frames, normalize_url, save_image
from storage import get_item, serialize_row, upsert_item

BVID_RE = re.compile(r"\b(BV[0-9A-Za-z]{10})\b")
BILI_HEADERS = {
    "User-Agent": USER_AGENT,
    "Referer": "https://www.bilibili.com/",
    "Accept-Language": "zh-CN,zh;q=0.9",
}


def extract_bvid(value: str) -> str | None:
    match = BVID_RE.search(value or "")
    return match.group(1) if match else None


def canonical_url(value: str) -> str:
    raw = (value or "").strip()
    bvid = extract_bvid(raw)
    if bvid and (raw == bvid or "bilibili.com/video/" in raw):
        return f"https://www.bilibili.com/video/{bvid}/"
    parsed = urlsplit(raw)
    if parsed.scheme in ("http", "https") and parsed.hostname:
        return raw
    return ""


def _clean_text(text: str) -> str:
    return " ".join(html.unescape(re.sub(r"<[^>]*>", " ", text or "")).split())


def _meta_content(page_html: str, name: str) -> str:
    patterns = [
        rf'<meta[^>]+(?:property|name)=["\']{re.escape(name)}["\'][^>]+content=["\']([^"\']*)["\']',
        rf'<meta[^>]+content=["\']([^"\']*)["\'][^>]+(?:property|name)=["\']{re.escape(name)}["\']',
    ]
    for pat in patterns:
        m = re.search(pat, page_html, re.IGNORECASE)
        if m:
            return html.unescape(m.group(1)).strip()
    return ""


def _extract_html_images(page_html: str, base_url: str, limit: int = 4) -> list[str]:
    urls: list[str] = []
    seen: set[str] = set()
    for m in re.finditer(r'<img[^>]+(?:data-src|src)=["\']([^"\']+)["\']', page_html, re.IGNORECASE):
        src = html.unescape(m.group(1)).strip()
        if not src or src.startswith("data:"):
            continue
        full = normalize_url(urljoin(base_url, src))
        low = full.lower()
        if any(skip in low for skip in ("avatar", "face/", "emoji", "icon", "logo", "badge", ".svg", "pixel")):
            continue
        if full not in seen:
            seen.add(full)
            urls.append(full)
        if len(urls) >= limit:
            break
    return urls


async def fetch_bilibili_video(
    client: httpx.AsyncClient,
    bvid: str,
    media_dir: Path,
    frame_count: int = 4,
) -> dict | None:
    url = f"https://www.bilibili.com/video/{bvid}/"
    item: dict | None = None

    try:
        r = await client.get(
            "https://api.bilibili.com/x/web-interface/view",
            params={"bvid": bvid},
            headers=BILI_HEADERS,
            timeout=15,
        )
        r.raise_for_status()
        payload = r.json()
        if payload.get("code") == 0 and isinstance(payload.get("data"), dict):
            data = payload["data"]
            desc = (data.get("desc") or "").strip()
            if not desc and isinstance(data.get("desc_v2"), list):
                desc = " ".join(part.get("raw_text", "") for part in data["desc_v2"] if isinstance(part, dict)).strip()
            pubdate = data.get("pubdate")
            published = (
                datetime.fromtimestamp(pubdate, tz=timezone.utc).isoformat()
                if isinstance(pubdate, (int, float)) and pubdate > 0
                else ""
            )
            cover_remote = normalize_url(data.get("pic") or "")
            cover_local = await save_image(
                client, cover_remote, media_dir, f"{bvid.lower()}_cover",
                referer="https://www.bilibili.com/", max_width=720,
            ) if cover_remote else ""

            frames: list[str] = []
            try:
                sr = await client.get(
                    "https://api.bilibili.com/x/player/videoshot",
                    params={"bvid": bvid, "index": 1},
                    headers=BILI_HEADERS,
                    timeout=15,
                )
                sr.raise_for_status()
                shot_payload = sr.json()
                if shot_payload.get("code") == 0 and isinstance(shot_payload.get("data"), dict):
                    frames = await extract_videoshot_frames(
                        client, shot_payload["data"], media_dir, bvid, count=frame_count
                    )
            except (httpx.HTTPError, ValueError) as exc:
                logging.warning("Bilibili videoshot failed (%s): %s", bvid, type(exc).__name__)

            owner = data.get("owner") if isinstance(data.get("owner"), dict) else {}
            stat = data.get("stat") if isinstance(data.get("stat"), dict) else {}
            pages = data.get("pages") if isinstance(data.get("pages"), list) else []
            extra = {
                "bvid": bvid,
                "aid": data.get("aid"),
                "mid": owner.get("mid"),
                "tname": _clean_text(data.get("tname") or ""),
                "dynamic": _clean_text(data.get("dynamic") or "")[:300],
                "stat": {
                    k: int(stat.get(k) or 0)
                    for k in ("view", "like", "coin", "favorite", "reply", "danmaku", "share")
                    if k in stat
                },
                "pages": [
                    {"page": p.get("page"), "part": _clean_text(p.get("part") or "")[:80], "duration": int(p.get("duration") or 0)}
                    for p in pages[:12] if isinstance(p, dict)
                ],
            }
            item = {
                "url": url,
                "title": _clean_text(data.get("title") or "")[:200],
                "description": _clean_text(desc)[:2000],
                "summary": _clean_text(desc)[:220],
                "author": _clean_text(owner.get("name") or "")[:80],
                "duration": int(data.get("duration") or 0),
                "topic": _clean_text(data.get("tname") or "视频")[:24],
                "style": "视频作品",
                "published": published,
                "origin": "bilibili",
                "cover": cover_local,
                "images": frames,
                "extra": extra,
            }
    except (httpx.HTTPError, ValueError) as exc:
        logging.warning("Bilibili view API failed (%s): %s", bvid, type(exc).__name__)

    if not item or not item.get("title"):
        # Graceful fallback to OpenGraph metadata on the public video page.
        fallback = await fetch_webpage_meta(client, url, media_dir, referer="https://www.bilibili.com/")
        if fallback:
            fallback["origin"] = "bilibili"
            fallback["style"] = "视频作品"
            item = fallback

    return item


async def fetch_webpage_meta(
    client: httpx.AsyncClient,
    url: str,
    media_dir: Path,
    referer: str = "",
    max_images: int = 4,
) -> dict | None:
    parsed = urlsplit(url)
    if parsed.scheme not in ("http", "https") or not parsed.hostname:
        return None
    headers = {"User-Agent": USER_AGENT, "Accept-Language": "zh-CN,zh;q=0.9"}
    if referer:
        headers["Referer"] = referer
    try:
        async with client.stream("GET", url, headers=headers, follow_redirects=True, timeout=18) as r:
            r.raise_for_status()
            ctype = (r.headers.get("content-type") or "").lower()
            if "html" not in ctype and "xml" not in ctype:
                return None
            buf = bytearray()
            async for chunk in r.aiter_bytes():
                buf.extend(chunk)
                if len(buf) > 2_000_000:
                    break
        page_html = buf.decode("utf-8", errors="ignore")
    except httpx.HTTPError as exc:
        logging.warning("Webpage fetch failed (%s): %s", parsed.hostname, type(exc).__name__)
        return None

    title = _meta_content(page_html, "og:title")
    if not title:
        m = re.search(r"<title[^>]*>(.*?)</title>", page_html, re.IGNORECASE | re.DOTALL)
        title = _clean_text(m.group(1)) if m else ""
    title = re.sub(r"_哔哩哔哩_bilibili$", "", title).strip()
    if not title:
        return None

    desc = (
        _meta_content(page_html, "og:description")
        or _meta_content(page_html, "description")
    )
    author = _meta_content(page_html, "author")
    og_img = normalize_url(_meta_content(page_html, "og:image"))
    if og_img:
        og_img = urljoin(url, og_img)

    req_referer = referer or f"{parsed.scheme}://{parsed.hostname}/"
    prefix = f"web_{parsed.hostname.split('.')[-2] if '.' in parsed.hostname else 'site'}"
    cover_local = await save_image(client, og_img, media_dir, prefix, referer=req_referer, max_width=720) if og_img else ""

    images: list[str] = []
    for idx, img_url in enumerate(_extract_html_images(page_html, url, limit=max_images)):
        if img_url == og_img:
            continue
        local = await save_image(client, img_url, media_dir, f"{prefix}_{idx}", referer=req_referer, max_width=480)
        if local:
            images.append(local)
        if len(images) >= max_images:
            break

    return {
        "url": url,
        "title": _clean_text(title)[:200],
        "description": _clean_text(desc)[:2000],
        "summary": _clean_text(desc)[:220],
        "author": _clean_text(author)[:80],
        "duration": 0,
        "topic": "",
        "style": "图文作品",
        "published": "",
        "origin": "bilibili" if "bilibili.com" in parsed.hostname else "rss",
        "cover": cover_local,
        "images": images,
    }


async def enrich_url(
    db,
    client: httpx.AsyncClient,
    raw_url: str,
    media_dir: Path,
    llm_fn=None,
    force: bool = False,
    source: str = "ingest",
) -> dict | None:
    url = canonical_url(raw_url)
    if not url:
        return None

    existing = get_item(db, url)
    if existing and existing["enriched_at"] and not force:
        if llm_fn and not existing["ai_processed"]:
            ai = await llm_fn(serialize_row(existing))
            if ai:
                upsert_item(db, {
                    "url": url,
                    "title": existing["title"],
                    "summary": ai.get("reason") or existing["summary"],
                    "topic": ai.get("topic") or existing["topic"],
                    "style": ai.get("style") or existing["style"],
                    "ai_processed": 1,
                })
                existing = get_item(db, url)
        return serialize_row(existing)

    bvid = extract_bvid(url)
    if bvid and "bilibili.com/video/" in url:
        fetched = await fetch_bilibili_video(client, bvid, media_dir)
    else:
        fetched = await fetch_webpage_meta(client, url, media_dir)

    if not fetched:
        return serialize_row(existing) if existing else None

    fetched["source"] = source
    fetched["enriched_at"] = datetime.now(timezone.utc).isoformat()
    if llm_fn:
        ai = await llm_fn(fetched)
        if ai:
            fetched["summary"] = ai.get("reason") or fetched.get("summary", "")
            fetched["topic"] = ai.get("topic") or fetched.get("topic", "")
            fetched["style"] = ai.get("style") or fetched.get("style", "")
            fetched["ai_processed"] = 1

    upsert_item(db, fetched)
    row = get_item(db, url)
    return serialize_row(row) if row else None


async def enrich_batch(
    db,
    client: httpx.AsyncClient,
    urls: list[str],
    media_dir: Path,
    llm_fn=None,
    delay: float = 2.5,
    force: bool = False,
    source: str = "ingest",
) -> list[dict]:
    results: list[dict] = []
    for idx, raw in enumerate(urls):
        item = await enrich_url(db, client, raw, media_dir, llm_fn=llm_fn, force=force, source=source)
        if item:
            results.append(item)
        if idx + 1 < len(urls) and delay > 0:
            await asyncio.sleep(delay)
    return results

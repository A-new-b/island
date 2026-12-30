"""Operator-configured RSS/Atom feeds. No client-controlled fetch URLs."""
import asyncio
import html
import logging
import re
from email.utils import parsedate_to_datetime
from pathlib import Path
from urllib.parse import urljoin, urlsplit

import httpx
from defusedxml import ElementTree as ET

from enrich import canonical_url, enrich_url, extract_bvid
from media import normalize_url, save_image
from storage import get_item, upsert_item


def clean(value: str | None) -> str:
    return " ".join(html.unescape(re.sub("<[^>]*>", " ", value or "")).split())


def _first_img(raw_html: str | None, base_url: str) -> str:
    if not raw_html:
        return ""
    m = re.search(r'<img[^>]+src=["\']([^"\']+)["\']', raw_html, re.IGNORECASE)
    if not m:
        return ""
    return normalize_url(urljoin(base_url, html.unescape(m.group(1)).strip()))


def parse_feed(data: bytes, source: str):
    root = ET.fromstring(data)
    for item in root.iter():
        item.tag = item.tag.rsplit("}", 1)[-1]
    for item in [*root.iter("entry"), *root.iter("item")][:80]:
        link = next(
            (x.get("href") or x.text for x in item.findall("link")
             if x.get("rel", "alternate") == "alternate"),
            None,
        )
        title = clean(item.findtext("title"))
        raw_url = urljoin(source, link.strip()) if link else ""
        url = canonical_url(raw_url) or raw_url
        if not title or urlsplit(url).scheme not in ("http", "https"):
            continue
        date = item.findtext("published") or item.findtext("updated") or ""
        if item.findtext("pubDate"):
            try:
                date = parsedate_to_datetime(item.findtext("pubDate")).isoformat()
            except (ValueError, TypeError):
                pass
        raw_body = (
            item.findtext("content")
            or item.findtext("description")
            or item.findtext("summary")
            or ""
        )
        full_desc = clean(raw_body)
        author = clean(item.findtext("author") or item.findtext("creator"))
        if not author:
            author_el = item.find("author")
            if author_el is not None:
                author = clean(author_el.findtext("name"))

        cover_url = ""
        for enc in item.findall("enclosure"):
            if (enc.get("type") or "").startswith("image/") and enc.get("url"):
                cover_url = normalize_url(urljoin(url, enc.get("url")))
                break
        if not cover_url:
            thumb = item.find("thumbnail")
            if thumb is not None and thumb.get("url"):
                cover_url = normalize_url(urljoin(url, thumb.get("url")))
        if not cover_url:
            cover_url = _first_img(raw_body, url)

        yield {
            "url": url,
            "title": title[:200],
            "summary": full_desc[:240],
            "description": full_desc[:2000],
            "published": date[:32],
            "source": source,
            "origin": "bilibili" if extract_bvid(url) else "rss",
            "author": author[:80],
            "cover_remote": cover_url,
        }


async def refresh(
    db,
    client: httpx.AsyncClient,
    source: str,
    media_dir: Path | None = None,
    llm_fn=None,
    enrich_delay: float = 2.5,
) -> None:
    try:
        async with client.stream("GET", source, follow_redirects=True) as response:
            response.raise_for_status()
            data = bytearray()
            async for part in response.aiter_bytes():
                data.extend(part)
                if len(data) > 4_000_000:
                    raise ValueError("Feed exceeds 4 MB")
        entries = list(parse_feed(bytes(data), source))
        if not entries:
            return

        bili_to_enrich: list[str] = []
        for entry in entries:
            cover_remote = entry.pop("cover_remote", "")
            existing = get_item(db, entry["url"])
            if media_dir and cover_remote and (not existing or not existing["cover"]):
                host = (urlsplit(entry["url"]).hostname or "feed").split(".")[-2] if "." in (urlsplit(entry["url"]).hostname or "") else "feed"
                entry["cover"] = await save_image(
                    client, cover_remote, media_dir, f"rss_{host}",
                    referer=entry["url"], max_width=720,
                )
            upsert_item(db, entry)
            if extract_bvid(entry["url"]) and (not existing or not existing["enriched_at"]):
                bili_to_enrich.append(entry["url"])

        # Gently enrich up to 8 new Bilibili links discovered in feeds per cycle.
        if media_dir and bili_to_enrich:
            for idx, b_url in enumerate(bili_to_enrich[:8]):
                await enrich_url(db, client, b_url, media_dir, llm_fn=llm_fn, source=source)
                if idx + 1 < min(len(bili_to_enrich), 8) and enrich_delay > 0:
                    await asyncio.sleep(enrich_delay)
    except (httpx.HTTPError, ET.ParseError, ValueError) as exc:
        logging.warning("Feed %s: %s", urlsplit(source).hostname, type(exc).__name__)


async def collect(
    db,
    client: httpx.AsyncClient,
    sources: list[str],
    interval: int,
    media_dir: Path | None = None,
    llm_fn=None,
    enrich_delay: float = 2.5,
) -> None:
    while True:
        for url in sources:
            await refresh(db, client, url, media_dir=media_dir, llm_fn=llm_fn, enrich_delay=enrich_delay)
        await asyncio.sleep(interval)

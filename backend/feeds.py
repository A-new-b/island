"""Operator-configured RSS/Atom feeds. No client-controlled fetch URLs."""
import asyncio
import html
import logging
import re
from datetime import datetime, timezone
from email.utils import parsedate_to_datetime
from urllib.parse import urljoin, urlsplit

from catalog import make_item, store_batch, record_failure

import httpx
from defusedxml import ElementTree as ET


def clean(value):
    return " ".join(html.unescape(re.sub("<[^>]*>", " ", value or "")).split())


def parse_feed(data, source):
    root = ET.fromstring(data)
    for item in root.iter():
        item.tag = item.tag.rsplit("}", 1)[-1]
    for item in [*root.iter("entry"), *root.iter("item")][:80]:
        link = next((x.get("href") or x.text for x in item.findall("link")
                     if x.get("rel", "alternate") == "alternate"), None)
        title = clean(item.findtext("title"))
        url = urljoin(source, link.strip()) if link else ""
        if not title or urlsplit(url).scheme not in ("http", "https"):
            continue
        date = item.findtext("published") or item.findtext("updated") or ""
        if item.findtext("pubDate"):
            try:
                date = parsedate_to_datetime(item.findtext("pubDate")).isoformat()
            except (ValueError, TypeError):
                pass
        summary = clean(item.findtext("summary") or item.findtext("description")
                        or item.findtext("content"))
        try:
            when = datetime.fromisoformat(date.replace("Z", "+00:00"))
            date = when.replace(tzinfo=when.tzinfo or timezone.utc).astimezone(timezone.utc).isoformat()
        except ValueError:
            date = ""
        entry = make_item(url, title, summary, date)
        if entry:
            yield entry


async def refresh(db, client, source, limit):
    try:
        async with client.stream("GET", source, follow_redirects=True) as response:
            response.raise_for_status()
            data = bytearray()
            async for part in response.aiter_bytes():
                data.extend(part)
                if len(data) > 4_000_000:
                    raise ValueError("Feed exceeds 4 MB")
        entries = list(parse_feed(data, source))
        if not entries:
            record_failure(db, source, "empty")
            return
        store_batch(db, source, entries, limit)
    except (httpx.HTTPError, ET.ParseError, ValueError, LookupError) as exc:
        record_failure(db, source, "unavailable")
        logging.warning("Feed %s: %s", urlsplit(source).hostname, type(exc).__name__)


async def collect(db, client, sources, interval, limit, index):
    while True:
        await asyncio.gather(*(refresh(db, client, url, limit) for url in sources))
        if index.endpoint:
            await index.refresh(db, client)
        await asyncio.sleep(interval)

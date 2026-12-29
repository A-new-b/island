"""Operator-configured RSS/Atom feeds. No client-controlled fetch URLs."""
import asyncio
import html
import logging
import re
import sqlite3
from email.utils import parsedate_to_datetime
from urllib.parse import urljoin, urlsplit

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
        yield (url, title[:200], summary[:240], date[:32], source)


def connect(path):
    db = sqlite3.connect(path)
    db.row_factory = sqlite3.Row
    db.executescript("""
        CREATE TABLE IF NOT EXISTS items (
            url TEXT PRIMARY KEY, title TEXT, summary TEXT, published TEXT, source TEXT);
        CREATE TABLE IF NOT EXISTS usage (
            user INTEGER, day TEXT, spent INTEGER, PRIMARY KEY(user,day));
    """)
    return db


async def refresh(db, client, source):
    try:
        async with client.stream("GET", source, follow_redirects=True) as response:
            response.raise_for_status()
            data = bytearray()
            async for part in response.aiter_bytes():
                data.extend(part)
                if len(data) > 4_000_000:
                    raise ValueError("Feed exceeds 4 MB")
        entries = list(parse_feed(data, source))
        if entries:
            with db:
                db.execute("DELETE FROM items WHERE source = ?", (source,))
                db.executemany("INSERT OR REPLACE INTO items VALUES(?,?,?,?,?)", entries)
    except (httpx.HTTPError, ET.ParseError, ValueError) as exc:
        logging.warning("Feed %s: %s", urlsplit(source).hostname, type(exc).__name__)


async def collect(db, client, sources, interval):
    while True:
        await asyncio.gather(*(refresh(db, client, url) for url in sources))
        await asyncio.sleep(interval)


def candidates(db, terms, topics):
    ranked = []
    for row in db.execute("SELECT * FROM items ORDER BY published DESC"):
        text = (row["title"] + row["summary"]).lower()
        matches = [term for term in terms if term.lower() in text]
        if terms and not matches:
            continue
        topic = next((tag for tag in topics if tag.lower() in text), "订阅")
        ranked.append((len(matches), dict(url=row["url"], title=row["title"],
                       reason=row["summary"] or "来自订阅源，点击阅读原文。", topic=topic,
                       style="订阅文章", published=row["published"], origin="rss")))
    return [item for _, item in sorted(ranked, key=lambda pair: -pair[0])[:24]]

"""SQLite persistence and query helpers for Island Server."""
import json
import sqlite3

EXTRA_COLUMNS = {
    "description": "TEXT DEFAULT ''",
    "origin": "TEXT DEFAULT 'rss'",
    "topic": "TEXT DEFAULT ''",
    "style": "TEXT DEFAULT ''",
    "author": "TEXT DEFAULT ''",
    "duration": "INTEGER DEFAULT 0",
    "cover": "TEXT DEFAULT ''",
    "images": "TEXT DEFAULT '[]'",
    "enriched_at": "TEXT DEFAULT ''",
    "ai_processed": "INTEGER DEFAULT 0",
    "extra": "TEXT DEFAULT '{}'",
}


def connect(path: str) -> sqlite3.Connection:
    db = sqlite3.connect(path, check_same_thread=False)
    db.row_factory = sqlite3.Row
    db.executescript("""
        CREATE TABLE IF NOT EXISTS items (
            url TEXT PRIMARY KEY,
            title TEXT,
            summary TEXT,
            published TEXT,
            source TEXT
        );
        CREATE TABLE IF NOT EXISTS usage (
            user INTEGER,
            day TEXT,
            spent INTEGER,
            PRIMARY KEY(user, day)
        );
    """)
    existing = {row["name"] for row in db.execute("PRAGMA table_info(items)")}
    with db:
        for col, spec in EXTRA_COLUMNS.items():
            if col not in existing:
                db.execute(f"ALTER TABLE items ADD COLUMN {col} {spec}")
    return db


def parse_images(raw) -> list[str]:
    if isinstance(raw, list):
        return [str(x) for x in raw if x]
    if not raw:
        return []
    try:
        data = json.loads(raw)
        return [str(x) for x in data if x] if isinstance(data, list) else []
    except (ValueError, TypeError):
        return []


def parse_extra(raw) -> dict:
    if isinstance(raw, dict):
        return raw
    if not raw:
        return {}
    try:
        data = json.loads(raw)
        return data if isinstance(data, dict) else {}
    except (ValueError, TypeError):
        return {}


def serialize_row(row: sqlite3.Row, topics: list[str] | None = None) -> dict:
    title = row["title"] or ""
    summary = row["summary"] or ""
    description = row["description"] or ""
    origin = row["origin"] or "rss"
    topic = row["topic"] or ""
    if not topic and topics:
        haystack = (title + " " + summary + " " + description).lower()
        topic = next((tag for tag in topics if tag.lower() in haystack), "")
    if not topic:
        topic = "视频" if origin == "bilibili" else "订阅"
    style = row["style"] or ("视频作品" if origin == "bilibili" else "订阅文章")
    reason = summary or (description[:180] if description else "来自后端内容库，点击阅读原文。")
    return {
        "url": row["url"],
        "title": title,
        "reason": reason,
        "description": description,
        "topic": topic,
        "style": style,
        "published": row["published"] or "",
        "origin": origin,
        "author": row["author"] or "",
        "duration": int(row["duration"] or 0),
        "cover": row["cover"] or "",
        "images": parse_images(row["images"]),
        "extra": parse_extra(row["extra"]),
    }


def get_item(db: sqlite3.Connection, url: str) -> sqlite3.Row | None:
    return db.execute("SELECT * FROM items WHERE url = ?", (url,)).fetchone()


def upsert_item(db: sqlite3.Connection, item: dict) -> None:
    existing = get_item(db, item["url"])
    images = parse_images(item.get("images"))
    extra = parse_extra(item.get("extra"))
    if existing:
        cover = item.get("cover") or existing["cover"] or ""
        if not images:
            images = parse_images(existing["images"])
        merged_extra = parse_extra(existing["extra"])
        merged_extra.update(extra)
        extra = merged_extra
        description = item.get("description") or existing["description"] or ""
        summary = item.get("summary") or existing["summary"] or ""
        topic = item.get("topic") or existing["topic"] or ""
        style = item.get("style") or existing["style"] or ""
        author = item.get("author") or existing["author"] or ""
        duration = int(item.get("duration") or existing["duration"] or 0)
        published = item.get("published") or existing["published"] or ""
        source = item.get("source") or existing["source"] or ""
        origin = item.get("origin") or existing["origin"] or "rss"
        enriched_at = item.get("enriched_at") or existing["enriched_at"] or ""
        ai_processed = int(bool(item.get("ai_processed")) or bool(existing["ai_processed"]))
    else:
        cover = item.get("cover") or ""
        description = item.get("description") or ""
        summary = item.get("summary") or ""
        topic = item.get("topic") or ""
        style = item.get("style") or ""
        author = item.get("author") or ""
        duration = int(item.get("duration") or 0)
        published = item.get("published") or ""
        source = item.get("source") or ""
        origin = item.get("origin") or "rss"
        enriched_at = item.get("enriched_at") or ""
        ai_processed = int(bool(item.get("ai_processed")))

    with db:
        db.execute(
            """
            INSERT OR REPLACE INTO items (
                url, title, summary, published, source,
                description, origin, topic, style, author,
                duration, cover, images, enriched_at, ai_processed, extra
            ) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
            """,
            (
                item["url"],
                (item.get("title") or "")[:200],
                summary[:260],
                published[:32],
                source[:240],
                description[:2000],
                origin[:24],
                topic[:24],
                style[:24],
                author[:80],
                duration,
                cover[:240],
                json.dumps(images[:6], ensure_ascii=False),
                enriched_at[:32],
                ai_processed,
                json.dumps(extra, ensure_ascii=False)[:8000],
            ),
        )


def list_items(db: sqlite3.Connection, limit: int = 48, topics: list[str] | None = None) -> list[dict]:
    limit = max(1, min(int(limit), 100))
    rows = db.execute(
        """
        SELECT * FROM items
        ORDER BY
            CASE WHEN cover != '' THEN 0 ELSE 1 END,
            CASE WHEN enriched_at != '' THEN enriched_at ELSE published END DESC,
            published DESC
        LIMIT ?
        """,
        (limit,),
    ).fetchall()
    return [serialize_row(row, topics) for row in rows]


def candidates(db: sqlite3.Connection, terms: list[str], topics: list[str], limit: int = 24) -> list[dict]:
    ranked = []
    for row in db.execute("SELECT * FROM items ORDER BY published DESC, enriched_at DESC"):
        text = " ".join([
            row["title"] or "",
            row["summary"] or "",
            row["description"] or "",
            row["topic"] or "",
            row["author"] or "",
        ]).lower()
        matches = [term for term in terms if term.lower() in text]
        if terms and not matches:
            continue
        bonus = 1 if row["cover"] else 0
        ranked.append((len(matches) * 10 + bonus, serialize_row(row, topics)))
    ranked.sort(key=lambda pair: -pair[0])
    return [item for _, item in ranked[:limit]]

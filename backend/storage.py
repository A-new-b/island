"""Two-stage SQLite storage (raw_items -> curated_items) and user state persistence."""
import json
import random
import sqlite3
from datetime import datetime, timezone

DEFAULT_USER_STATE = {
    "interests": [],
    "wish": "喜欢真实的创作过程、亲身实践和有用的生活经验。",
    "avoid": ["贩卖焦虑", "营销软文", "标题党", "AI 流水文"],
    "blocked": [],
    "less": [],
    "saved": [],
    "positive": [],
    "seen": [],
    "customTopics": False,
}


def now_iso() -> str:
    return datetime.now(timezone.utc).isoformat()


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


def connect(path: str) -> sqlite3.Connection:
    db = sqlite3.connect(path, check_same_thread=False)
    db.row_factory = sqlite3.Row
    db.execute("PRAGMA journal_mode=WAL")
    db.executescript("""
        CREATE TABLE IF NOT EXISTS raw_items (
            url TEXT PRIMARY KEY,
            title TEXT DEFAULT '',
            summary TEXT DEFAULT '',
            description TEXT DEFAULT '',
            published TEXT DEFAULT '',
            source TEXT DEFAULT '',
            origin TEXT DEFAULT 'rss',
            topic TEXT DEFAULT '',
            style TEXT DEFAULT '',
            author TEXT DEFAULT '',
            duration INTEGER DEFAULT 0,
            cover TEXT DEFAULT '',
            images TEXT DEFAULT '[]',
            extra TEXT DEFAULT '{}',
            enriched_at TEXT DEFAULT '',
            review_status TEXT DEFAULT 'pending',
            reject_reason TEXT DEFAULT '',
            created_at TEXT DEFAULT ''
        );

        CREATE TABLE IF NOT EXISTS curated_items (
            url TEXT PRIMARY KEY,
            title TEXT DEFAULT '',
            reason TEXT DEFAULT '',
            description TEXT DEFAULT '',
            topic TEXT DEFAULT '',
            style TEXT DEFAULT '',
            author TEXT DEFAULT '',
            duration INTEGER DEFAULT 0,
            published TEXT DEFAULT '',
            origin TEXT DEFAULT 'rss',
            source TEXT DEFAULT '',
            cover TEXT DEFAULT '',
            images TEXT DEFAULT '[]',
            extra TEXT DEFAULT '{}',
            quality_score REAL DEFAULT 7.0,
            curated_at TEXT DEFAULT ''
        );

        CREATE TABLE IF NOT EXISTS users (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            username TEXT UNIQUE NOT NULL,
            password_hash TEXT NOT NULL,
            role TEXT NOT NULL DEFAULT 'user',
            created_at TEXT NOT NULL
        );

        CREATE TABLE IF NOT EXISTS sessions (
            token TEXT PRIMARY KEY,
            user_id INTEGER NOT NULL,
            created_at TEXT NOT NULL,
            last_used_at TEXT NOT NULL
        );

        CREATE TABLE IF NOT EXISTS user_state (
            user_id INTEGER PRIMARY KEY,
            state_json TEXT NOT NULL,
            updated_at TEXT NOT NULL
        );

        CREATE TABLE IF NOT EXISTS user_curated (
            user_id INTEGER NOT NULL,
            url TEXT NOT NULL,
            verdict TEXT NOT NULL DEFAULT 'keep',
            reason TEXT DEFAULT '',
            reject_reason TEXT DEFAULT '',
            topic TEXT DEFAULT '',
            style TEXT DEFAULT '',
            quality_score REAL DEFAULT 7.0,
            curated_at TEXT DEFAULT '',
            PRIMARY KEY(user_id, url)
        );

        CREATE TABLE IF NOT EXISTS usage (
            user TEXT,
            day TEXT,
            spent INTEGER,
            PRIMARY KEY(user, day)
        );

        CREATE TABLE IF NOT EXISTS settings (
            key TEXT PRIMARY KEY,
            value_json TEXT NOT NULL,
            updated_at TEXT NOT NULL
        );
    """)

    # Ensure `role` column exists on older users tables.
    user_cols = {row["name"] for row in db.execute("PRAGMA table_info(users)")}
    if "role" not in user_cols:
        with db:
            db.execute("ALTER TABLE users ADD COLUMN role TEXT NOT NULL DEFAULT 'user'")

    # One-time seamless migration from legacy single `items` table if present.
    legacy = db.execute(
        "SELECT name FROM sqlite_master WHERE type='table' AND name='items'"
    ).fetchone()
    if legacy:
        cols = {row["name"] for row in db.execute("PRAGMA table_info(items)")}
        raw_count = db.execute("SELECT COUNT(*) FROM raw_items").fetchone()[0]
        if raw_count == 0:
            rows = db.execute("SELECT * FROM items").fetchall()
            ts = now_iso()
            with db:
                for r in rows:
                    d = dict(r)
                    ai_done = bool(d.get("ai_processed")) if "ai_processed" in cols else False
                    status = "approved" if ai_done else "pending"
                    db.execute(
                        """
                        INSERT OR IGNORE INTO raw_items (
                            url, title, summary, description, published, source,
                            origin, topic, style, author, duration, cover, images,
                            extra, enriched_at, review_status, reject_reason, created_at
                        ) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
                        """,
                        (
                            d.get("url", ""),
                            d.get("title", ""),
                            d.get("summary", ""),
                            d.get("description", ""),
                            d.get("published", ""),
                            d.get("source", ""),
                            d.get("origin", "rss"),
                            d.get("topic", ""),
                            d.get("style", ""),
                            d.get("author", ""),
                            int(d.get("duration") or 0),
                            d.get("cover", ""),
                            d.get("images", "[]"),
                            d.get("extra", "{}"),
                            d.get("enriched_at", ""),
                            status,
                            "",
                            ts,
                        ),
                    )
                    if ai_done:
                        db.execute(
                            """
                            INSERT OR IGNORE INTO curated_items (
                                url, title, reason, description, topic, style,
                                author, duration, published, origin, source,
                                cover, images, extra, quality_score, curated_at
                            ) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
                            """,
                            (
                                d.get("url", ""),
                                d.get("title", ""),
                                d.get("summary", "") or d.get("description", "")[:180],
                                d.get("description", ""),
                                d.get("topic", "") or "精选",
                                d.get("style", "") or "作品",
                                d.get("author", ""),
                                int(d.get("duration") or 0),
                                d.get("published", ""),
                                d.get("origin", "rss"),
                                d.get("source", ""),
                                d.get("cover", ""),
                                d.get("images", "[]"),
                                d.get("extra", "{}"),
                                7.5,
                                ts,
                            ),
                        )
    return db


def serialize_item(row: sqlite3.Row, topics: list[str] | None = None) -> dict:
    d = dict(row)
    title = d.get("title") or ""
    reason = d.get("reason") or d.get("summary") or ""
    description = d.get("description") or ""
    origin = d.get("origin") or "rss"
    topic = d.get("topic") or ""
    if not topic and topics:
        haystack = (title + " " + reason + " " + description).lower()
        topic = next((tag for tag in topics if tag.lower() in haystack), "")
    if not topic:
        topic = "视频" if origin == "bilibili" else "订阅"
    style = d.get("style") or ("视频作品" if origin == "bilibili" else "订阅文章")
    if not reason:
        reason = description[:180] if description else "来自精选内容库，点击阅读原文。"
    return {
        "url": d["url"],
        "title": title,
        "reason": reason,
        "description": description,
        "topic": topic,
        "style": style,
        "published": d.get("published") or "",
        "origin": origin,
        "source": d.get("source") or "",
        "author": d.get("author") or "",
        "duration": int(d.get("duration") or 0),
        "cover": d.get("cover") or "",
        "images": parse_images(d.get("images")),
        "extra": parse_extra(d.get("extra")),
        "quality_score": float(d.get("quality_score") or 0),
        "curated_at": d.get("curated_at") or "",
    }


def get_raw(db: sqlite3.Connection, url: str) -> sqlite3.Row | None:
    return db.execute("SELECT * FROM raw_items WHERE url = ?", (url,)).fetchone()


def get_curated(db: sqlite3.Connection, url: str) -> sqlite3.Row | None:
    return db.execute("SELECT * FROM curated_items WHERE url = ?", (url,)).fetchone()


def upsert_raw(db: sqlite3.Connection, item: dict) -> None:
    existing = get_raw(db, item["url"])
    images = parse_images(item.get("images"))
    extra = parse_extra(item.get("extra"))
    ts = now_iso()

    if existing:
        cover = item.get("cover") or existing["cover"] or ""
        if not images:
            images = parse_images(existing["images"])
        merged_extra = parse_extra(existing["extra"])
        merged_extra.update(extra)
        extra = merged_extra
        title = item.get("title") or existing["title"] or ""
        summary = item.get("summary") or existing["summary"] or ""
        description = item.get("description") or existing["description"] or ""
        published = item.get("published") or existing["published"] or ""
        source = item.get("source") or existing["source"] or ""
        origin = item.get("origin") or existing["origin"] or "rss"
        topic = item.get("topic") or existing["topic"] or ""
        style = item.get("style") or existing["style"] or ""
        author = item.get("author") or existing["author"] or ""
        duration = int(item.get("duration") or existing["duration"] or 0)
        enriched_at = item.get("enriched_at") or existing["enriched_at"] or ""
        review_status = item.get("review_status") or existing["review_status"] or "pending"
        reject_reason = item.get("reject_reason") if "reject_reason" in item else (existing["reject_reason"] or "")
        created_at = existing["created_at"] or ts
    else:
        cover = item.get("cover") or ""
        title = item.get("title") or ""
        summary = item.get("summary") or ""
        description = item.get("description") or ""
        published = item.get("published") or ""
        source = item.get("source") or ""
        origin = item.get("origin") or "rss"
        topic = item.get("topic") or ""
        style = item.get("style") or ""
        author = item.get("author") or ""
        duration = int(item.get("duration") or 0)
        enriched_at = item.get("enriched_at") or ""
        review_status = item.get("review_status") or "pending"
        reject_reason = item.get("reject_reason") or ""
        created_at = ts

    with db:
        db.execute(
            """
            INSERT OR REPLACE INTO raw_items (
                url, title, summary, description, published, source,
                origin, topic, style, author, duration, cover, images,
                extra, enriched_at, review_status, reject_reason, created_at
            ) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
            """,
            (
                item["url"],
                title[:200],
                summary[:260],
                description[:2000],
                published[:32],
                source[:240],
                origin[:24],
                topic[:24],
                style[:24],
                author[:80],
                duration,
                cover[:240],
                json.dumps(images[:6], ensure_ascii=False),
                json.dumps(extra, ensure_ascii=False)[:8000],
                enriched_at[:32],
                review_status[:16],
                reject_reason[:200],
                created_at[:32],
            ),
        )


def approve_to_curated(
    db: sqlite3.Connection,
    url: str,
    *,
    topic: str = "",
    style: str = "",
    reason: str = "",
    quality_score: float = 7.5,
) -> dict | None:
    raw = get_raw(db, url)
    if not raw:
        return None
    ts = now_iso()
    final_topic = (topic or raw["topic"] or ("视频" if raw["origin"] == "bilibili" else "订阅"))[:24]
    final_style = (style or raw["style"] or ("视频作品" if raw["origin"] == "bilibili" else "订阅文章"))[:24]
    final_reason = (reason or raw["summary"] or raw["description"][:180] or "来自精选内容库，点击查看原文。")[:260]
    score = max(1.0, min(10.0, float(quality_score)))
    with db:
        db.execute(
            "UPDATE raw_items SET review_status='approved', reject_reason='', topic=?, style=?, summary=? WHERE url=?",
            (final_topic, final_style, final_reason, url),
        )
        db.execute(
            """
            INSERT OR REPLACE INTO curated_items (
                url, title, reason, description, topic, style,
                author, duration, published, origin, source,
                cover, images, extra, quality_score, curated_at
            ) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
            """,
            (
                raw["url"],
                raw["title"],
                final_reason,
                raw["description"],
                final_topic,
                final_style,
                raw["author"],
                raw["duration"],
                raw["published"],
                raw["origin"],
                raw["source"],
                raw["cover"],
                raw["images"],
                raw["extra"],
                score,
                ts,
            ),
        )
    row = get_curated(db, url)
    return serialize_item(row) if row else None


def drop_raw_item(db: sqlite3.Connection, url: str, reject_reason: str = "未通过质量筛选") -> None:
    with db:
        db.execute(
            "UPDATE raw_items SET review_status='dropped', reject_reason=? WHERE url=?",
            (reject_reason[:200], url),
        )
        db.execute("DELETE FROM curated_items WHERE url=?", (url,))


def list_pending_raw(db: sqlite3.Connection, limit: int = 12) -> list[dict]:
    rows = db.execute(
        """
        SELECT * FROM raw_items
        WHERE review_status = 'pending'
        ORDER BY CASE WHEN cover != '' THEN 0 ELSE 1 END, created_at DESC
        LIMIT ?
        """,
        (max(1, min(limit, 30)),),
    ).fetchall()
    return [serialize_item(r) for r in rows]


def library_stats(db: sqlite3.Connection) -> dict:
    raw_total = db.execute("SELECT COUNT(*) FROM raw_items").fetchone()[0]
    curated_total = db.execute("SELECT COUNT(*) FROM curated_items").fetchone()[0]
    pending_total = db.execute("SELECT COUNT(*) FROM raw_items WHERE review_status='pending'").fetchone()[0]
    dropped_total = db.execute("SELECT COUNT(*) FROM raw_items WHERE review_status='dropped'").fetchone()[0]
    return {
        "raw_count": raw_total,
        "curated_count": curated_total,
        "pending_count": pending_total,
        "dropped_count": dropped_total,
    }


def list_feed(
    db: sqlite3.Connection,
    limit: int = 24,
    refresh: bool = False,
    seen_urls: list[str] | None = None,
    blocked_urls: list[str] | None = None,
    topics: list[str] | None = None,
) -> list[dict]:
    """Return curated items (falling back to non-dropped raw items only if curated is empty)."""
    limit = max(1, min(int(limit), 60))
    seen = set(seen_urls or [])
    blocked = set(blocked_urls or [])
    interest_low = [t.lower() for t in (topics or []) if t]

    rows = db.execute(
        """
        SELECT * FROM curated_items
        ORDER BY curated_at DESC, quality_score DESC
        LIMIT 200
        """
    ).fetchall()

    if not rows:
        # Before first Astra curation finishes, gracefully show non-dropped raw items.
        rows = db.execute(
            """
            SELECT * FROM raw_items
            WHERE review_status != 'dropped'
            ORDER BY CASE WHEN cover != '' THEN 0 ELSE 1 END, created_at DESC
            LIMIT 100
            """
        ).fetchall()

    unseen: list[tuple[float, dict]] = []
    already_seen: list[tuple[float, dict]] = []
    for row in rows:
        item = serialize_item(row, topics)
        if item["url"] in blocked:
            continue
        score = float(item.get("quality_score") or 6.5)
        if item["cover"]:
            score += 1.2
        if interest_low:
            hay = (item["title"] + " " + item["topic"] + " " + item["reason"]).lower()
            if any(t in hay for t in interest_low):
                score += 2.0
        if refresh:
            # Add controlled jitter so every refresh surfaces fresh ordering.
            score += random.uniform(0.0, 3.0)
        if item["url"] in seen:
            already_seen.append((score, item))
        else:
            unseen.append((score, item))

    unseen.sort(key=lambda pair: -pair[0])
    already_seen.sort(key=lambda pair: -pair[0])
    ordered = [item for _, item in unseen] + [item for _, item in already_seen]
    return ordered[:limit]


def search_library(db: sqlite3.Connection, terms: list[str], topics: list[str], limit: int = 24) -> list[dict]:
    """Search curated_items first, supplemented by non-dropped raw_items."""
    ranked: dict[str, tuple[float, dict]] = {}
    for table, base_bonus in (("curated_items", 5.0), ("raw_items", 0.0)):
        where = "" if table == "curated_items" else "WHERE review_status != 'dropped'"
        for row in db.execute(f"SELECT * FROM {table} {where} ORDER BY published DESC"):
            item = serialize_item(row, topics)
            if item["url"] in ranked:
                continue
            text = " ".join([
                item["title"], item["reason"], item["description"], item["topic"], item["author"]
            ]).lower()
            matches = [term for term in terms if term.lower() in text]
            if terms and not matches:
                continue
            score = len(matches) * 10.0 + base_bonus + float(item.get("quality_score") or 0) * 0.4 + (1.0 if item["cover"] else 0.0)
            ranked[item["url"]] = (score, item)
    ordered = sorted(ranked.values(), key=lambda pair: -pair[0])
    return [item for _, item in ordered[:limit]]


def get_user_state(db: sqlite3.Connection, user_id: int) -> dict:
    row = db.execute("SELECT state_json FROM user_state WHERE user_id = ?", (user_id,)).fetchone()
    merged = dict(DEFAULT_USER_STATE)
    if row:
        try:
            saved = json.loads(row["state_json"])
            if isinstance(saved, dict):
                merged.update(saved)
        except (ValueError, TypeError):
            pass
    return merged


def save_user_state(db: sqlite3.Connection, user_id: int, patch: dict) -> dict:
    current = get_user_state(db, user_id)
    list_limits = {
        "interests": 30,
        "avoid": 30,
        "less": 60,
        "blocked": 300,
        "saved": 300,
        "positive": 200,
        "seen": 400,
    }
    for key, max_len in list_limits.items():
        if key in patch and isinstance(patch[key], list):
            cleaned = []
            seen_k = set()
            for v in patch[key]:
                s = str(v).strip()[:300]
                if s and s not in seen_k:
                    seen_k.add(s)
                    cleaned.append(s)
                if len(cleaned) >= max_len:
                    break
            current[key] = cleaned
    if "wish" in patch and isinstance(patch["wish"], str):
        current["wish"] = patch["wish"].strip()[:500]
    if "customTopics" in patch:
        current["customTopics"] = bool(patch["customTopics"])

    with db:
        db.execute(
            "INSERT OR REPLACE INTO user_state (user_id, state_json, updated_at) VALUES (?,?,?)",
            (user_id, json.dumps(current, ensure_ascii=False), now_iso()),
        )
    return current


DEFAULT_CRAWLER_CONFIG = {
    # Recent crawler: focuses on vertical regions + recent related videos (less site-wide popular noise)
    "crawl_enabled": True,
    "crawl_interval_min": 30,
    "crawl_batch": 18,
    "min_views": 1000,
    "min_duration": 60,
    "min_like_rate": 0.0,
    "popular_pages": 0,
    "bilibili_rids": [36, 188, 160, 95, 161, 231, 212, 181, 177, 250],
    # Historical backfill crawler: 1-year window by default, high-tier first then auto-fallback to low-tier
    "archive_enabled": True,
    "archive_interval_min": 10,
    "archive_batch": 10,
    "archive_days": 365,
    "archive_min_views": 50000,
    "archive_low_min_views": 5000,
    "archive_min_duration": 120,
    "archive_min_like_rate": 0.0,
    # Astra curation settings
    "astra_enabled": False,
    "astra_vision": True,
    "astra_min_score": 6.0,
    "last_crawl_at": "",
    "last_crawl_summary": "",
    "last_archive_at": "",
    "last_archive_summary": "",
    "last_curate_at": "",
    "last_curate_summary": "",
}


def get_crawler_config(db: sqlite3.Connection) -> dict:
    cfg = dict(DEFAULT_CRAWLER_CONFIG)
    row = db.execute("SELECT value_json FROM settings WHERE key = 'crawler'").fetchone()
    if row:
        try:
            saved = json.loads(row["value_json"])
            if isinstance(saved, dict):
                cfg.update(saved)
        except (ValueError, TypeError):
            pass
    return cfg


def save_crawler_config(db: sqlite3.Connection, patch: dict) -> dict:
    cfg = get_crawler_config(db)
    for bkey in ("crawl_enabled", "archive_enabled", "astra_enabled", "astra_vision"):
        if bkey in patch:
            cfg[bkey] = bool(patch[bkey])
    int_bounds = {
        "crawl_interval_min": (5, 1440),
        "crawl_batch": (1, 50),
        "min_views": (0, 10_000_000),
        "min_duration": (0, 7200),
        "popular_pages": (0, 8),
        "archive_interval_min": (3, 1440),
        "archive_batch": (1, 50),
        "archive_days": (0, 3650),
        "archive_min_views": (0, 50_000_000),
        "archive_low_min_views": (0, 10_000_000),
        "archive_min_duration": (0, 7200),
    }
    for ikey, (lo, hi) in int_bounds.items():
        if ikey in patch:
            cfg[ikey] = max(lo, min(hi, int(patch[ikey])))
    if "min_like_rate" in patch:
        cfg["min_like_rate"] = max(0.0, min(0.5, float(patch["min_like_rate"])))
    if "archive_min_like_rate" in patch:
        cfg["archive_min_like_rate"] = max(0.0, min(0.5, float(patch["archive_min_like_rate"])))
    if "astra_min_score" in patch:
        cfg["astra_min_score"] = max(1.0, min(10.0, float(patch["astra_min_score"])))
    if "bilibili_rids" in patch and isinstance(patch["bilibili_rids"], list):
        rids = []
        for r in patch["bilibili_rids"]:
            try:
                val = int(r)
                if val > 0 and val not in rids:
                    rids.append(val)
            except (ValueError, TypeError):
                pass
        cfg["bilibili_rids"] = rids[:20]
    for status_key in (
        "last_crawl_at", "last_crawl_summary",
        "last_archive_at", "last_archive_summary",
        "last_curate_at", "last_curate_summary",
    ):
        if status_key in patch:
            cfg[status_key] = str(patch[status_key] or "")[:300]

    with db:
        db.execute(
            "INSERT OR REPLACE INTO settings (key, value_json, updated_at) VALUES ('crawler', ?, ?)",
            (json.dumps(cfg, ensure_ascii=False), now_iso()),
        )
    return cfg


def list_unreviewed_for_user(db: sqlite3.Connection, user_id: int, limit: int = 8) -> list[dict]:
    """1ms local recall pre-ranker: pick the Top-K highest-potential unreviewed raw_items for this user."""
    rows = db.execute(
        """
        SELECT r.* FROM raw_items r
        LEFT JOIN user_curated uc ON uc.url = r.url AND uc.user_id = ?
        WHERE r.review_status != 'dropped' AND uc.url IS NULL
        ORDER BY CASE WHEN r.cover != '' THEN 0 ELSE 1 END, r.created_at DESC
        LIMIT 160
        """,
        (user_id,),
    ).fetchall()
    if not rows:
        return []

    prefs = get_user_state(db, user_id)
    interests = [t.lower() for t in (prefs.get("interests") or []) if t]
    avoid = [a.lower() for a in (prefs.get("avoid") or []) if a]
    blocked = set(prefs.get("blocked") or [])
    positive_urls = set(prefs.get("positive") or [])

    # Learn liked topics from user's positive items in DB
    liked_topics: set[str] = set()
    if positive_urls:
        for pr in db.execute(
            "SELECT topic FROM raw_items WHERE url IN (SELECT value FROM json_each(?))",
            (json.dumps(list(positive_urls)),),
        ):
            if pr["topic"]:
                liked_topics.add(pr["topic"].lower())

    scored: list[tuple[float, dict]] = []
    for r in rows:
        item = serialize_item(r)
        if item["url"] in blocked:
            continue
        title_low = item["title"].lower()
        hay = (title_low + " " + item["description"].lower() + " " + item["topic"].lower() + " " + item["author"].lower())

        # Hard penalty for explicit avoid words in title
        score = 0.0
        if any(w in title_low for w in avoid):
            score -= 15.0

        # Interest & liked-topic matching
        for tag in interests:
            if tag in hay:
                score += 4.5
        if item["topic"].lower() in liked_topics:
            score += 2.5

        # Bilibili engagement quality signals (favorite + coin ratio is a strong signal for depth)
        stat = (item.get("extra") or {}).get("stat") or {}
        views = max(1, int(stat.get("view") or 0))
        likes = int(stat.get("like") or 0)
        favs = int(stat.get("favorite") or 0)
        coins = int(stat.get("coin") or 0)
        if stat.get("view"):
            like_rate = likes / views
            depth_rate = (favs + coins) / views
            score += min(3.0, like_rate * 40.0)
            score += min(4.5, depth_rate * 75.0)

        if item["cover"]:
            score += 1.0
        if item["images"]:
            score += 0.8
        # Small exploration jitter to prevent tunnel vision
        score += random.uniform(0.0, 1.4)
        scored.append((score, item))

    scored.sort(key=lambda pair: -pair[0])
    return [it for _, it in scored[:max(1, min(int(limit), 20))]]


def count_unseen_user_curated(
    db: sqlite3.Connection,
    user_id: int,
    seen_urls: list[str] | None = None,
    blocked_urls: list[str] | None = None,
) -> int:
    seen = set(seen_urls or [])
    blocked = set(blocked_urls or [])
    rows = db.execute(
        """
        SELECT uc.url FROM user_curated uc
        JOIN raw_items r ON r.url = uc.url
        WHERE uc.user_id = ? AND uc.verdict = 'keep' AND r.review_status != 'dropped'
        """,
        (user_id,),
    ).fetchall()
    return sum(1 for r in rows if r["url"] not in seen and r["url"] not in blocked)


def list_recently_active_user_ids(db: sqlite3.Connection, hours: int = 24) -> list[int]:
    from datetime import timedelta
    cutoff = (datetime.now(timezone.utc) - timedelta(hours=hours)).isoformat()
    rows = db.execute(
        "SELECT DISTINCT user_id FROM sessions WHERE last_used_at >= ?",
        (cutoff,),
    ).fetchall()
    return [int(r["user_id"]) for r in rows]


def sample_bvid_seeds(db: sqlite3.Connection, limit: int = 6) -> list[str]:
    """Pick existing high-quality Bilibili videos in DB to expand via archive/related graph."""
    rows = db.execute(
        """
        SELECT url FROM raw_items
        WHERE origin = 'bilibili' AND review_status != 'dropped'
        ORDER BY RANDOM()
        LIMIT ?
        """,
        (max(1, min(int(limit), 15)),),
    ).fetchall()
    return [r["url"] for r in rows]


def save_user_curation(
    db: sqlite3.Connection,
    user_id: int,
    url: str,
    *,
    verdict: str,
    topic: str = "",
    style: str = "",
    reason: str = "",
    reject_reason: str = "",
    quality_score: float = 7.0,
) -> None:
    with db:
        db.execute(
            """
            INSERT OR REPLACE INTO user_curated (
                user_id, url, verdict, reason, reject_reason,
                topic, style, quality_score, curated_at
            ) VALUES (?,?,?,?,?,?,?,?,?)
            """,
            (
                user_id,
                url,
                "keep" if verdict == "keep" else "drop",
                reason[:260],
                reject_reason[:200],
                topic[:24],
                style[:24],
                max(1.0, min(10.0, float(quality_score))),
                now_iso(),
            ),
        )


def user_library_stats(db: sqlite3.Connection, user_id: int) -> dict:
    base = library_stats(db)
    if not user_id:
        return base
    kept = db.execute(
        "SELECT COUNT(*) FROM user_curated WHERE user_id = ? AND verdict = 'keep'",
        (user_id,),
    ).fetchone()[0]
    dropped = db.execute(
        "SELECT COUNT(*) FROM user_curated WHERE user_id = ? AND verdict = 'drop'",
        (user_id,),
    ).fetchone()[0]
    unreviewed = db.execute(
        """
        SELECT COUNT(*) FROM raw_items r
        LEFT JOIN user_curated uc ON uc.url = r.url AND uc.user_id = ?
        WHERE r.review_status != 'dropped' AND uc.url IS NULL
        """,
        (user_id,),
    ).fetchone()[0]
    return {
        **base,
        "user_curated_count": kept,
        "user_dropped_count": dropped,
        "user_pending_count": unreviewed,
    }


def list_user_feed(
    db: sqlite3.Connection,
    user_id: int,
    limit: int = 24,
    refresh: bool = False,
    seen_urls: list[str] | None = None,
    blocked_urls: list[str] | None = None,
    topics: list[str] | None = None,
) -> list[dict]:
    """Return personalized Astra-curated items for this user, with fresh raw pool fallback if empty."""
    limit = max(1, min(int(limit), 60))
    seen = set(seen_urls or [])
    blocked = set(blocked_urls or [])
    interest_low = [t.lower() for t in (topics or []) if t]

    rows = db.execute(
        """
        SELECT r.*, uc.reason AS uc_reason, uc.topic AS uc_topic, uc.style AS uc_style,
               uc.quality_score AS uc_score, uc.curated_at AS uc_curated_at
        FROM user_curated uc
        JOIN raw_items r ON r.url = uc.url
        WHERE uc.user_id = ? AND uc.verdict = 'keep' AND r.review_status != 'dropped'
        ORDER BY uc.curated_at DESC, uc.quality_score DESC
        LIMIT 200
        """,
        (user_id,),
    ).fetchall()

    items_pool: list[dict] = []
    if rows:
        for row in rows:
            item = serialize_item(row, topics)
            if row["uc_reason"]:
                item["reason"] = row["uc_reason"]
            if row["uc_topic"]:
                item["topic"] = row["uc_topic"]
            if row["uc_style"]:
                item["style"] = row["uc_style"]
            item["quality_score"] = float(row["uc_score"] or 7.0)
            item["curated_at"] = row["uc_curated_at"] or ""
            items_pool.append(item)
    else:
        # Before this user's first Astra output curation runs, show latest coarse-filtered raw items.
        raw_rows = db.execute(
            """
            SELECT * FROM raw_items
            WHERE review_status != 'dropped'
            ORDER BY CASE WHEN cover != '' THEN 0 ELSE 1 END, created_at DESC
            LIMIT 80
            """
        ).fetchall()
        items_pool = [serialize_item(r, topics) for r in raw_rows]

    unseen: list[tuple[float, dict]] = []
    already_seen: list[tuple[float, dict]] = []
    for item in items_pool:
        if item["url"] in blocked:
            continue
        score = float(item.get("quality_score") or 6.5)
        if item["cover"]:
            score += 1.2
        if interest_low:
            hay = (item["title"] + " " + item["topic"] + " " + item["reason"]).lower()
            if any(t in hay for t in interest_low):
                score += 2.0
        if refresh:
            score += random.uniform(0.0, 3.0)
        if item["url"] in seen:
            already_seen.append((score, item))
        else:
            unseen.append((score, item))

    unseen.sort(key=lambda pair: -pair[0])
    already_seen.sort(key=lambda pair: -pair[0])
    return ([it for _, it in unseen] + [it for _, it in already_seen])[:limit]


def list_public_feed(db: sqlite3.Connection, limit: int = 24) -> list[dict]:
    """Read-only preview of latest real items in the shared DB for unauthenticated visitors."""
    rows = db.execute(
        """
        SELECT * FROM raw_items
        WHERE review_status != 'dropped'
        ORDER BY CASE WHEN cover != '' THEN 0 ELSE 1 END, created_at DESC
        LIMIT ?
        """,
        (max(1, min(int(limit), 48)),),
    ).fetchall()
    return [serialize_item(r) for r in rows]


def list_raw_admin(db: sqlite3.Connection, status: str = "all", limit: int = 60) -> list[dict]:
    limit = max(1, min(int(limit), 200))
    if status in ("pending", "approved", "dropped"):
        rows = db.execute(
            "SELECT * FROM raw_items WHERE review_status = ? ORDER BY created_at DESC LIMIT ?",
            (status, limit),
        ).fetchall()
    else:
        rows = db.execute(
            "SELECT * FROM raw_items ORDER BY created_at DESC LIMIT ?",
            (limit,),
        ).fetchall()
    curated_scores = {
        r["url"]: float(r["quality_score"] or 0)
        for r in db.execute("SELECT url, quality_score FROM curated_items").fetchall()
    }
    out = []
    for r in rows:
        item = serialize_item(r)
        item["review_status"] = r["review_status"]
        item["reject_reason"] = r["reject_reason"] or ""
        item["created_at"] = r["created_at"] or ""
        item["quality_score"] = curated_scores.get(r["url"], 0.0)
        out.append(item)
    return out


def aggregate_preferences(db: sqlite3.Connection) -> dict:
    """Aggregate preferences across registered users so background Astra curation aligns with user taste."""
    rows = db.execute("SELECT state_json FROM user_state ORDER BY updated_at DESC LIMIT 5").fetchall()
    if not rows:
        return dict(DEFAULT_USER_STATE)
    interests: list[str] = []
    avoid: list[str] = []
    less: list[str] = []
    wishes: list[str] = []
    for row in rows:
        try:
            st = json.loads(row["state_json"])
        except (ValueError, TypeError):
            continue
        for t in st.get("interests") or []:
            if t and t not in interests:
                interests.append(str(t))
        for a in st.get("avoid") or []:
            if a and a not in avoid:
                avoid.append(str(a))
        for l in st.get("less") or []:
            if l and l not in less:
                less.append(str(l))
        if st.get("wish"):
            wishes.append(str(st["wish"]))
    return {
        "interests": interests[:20],
        "wish": "；".join(wishes[:3])[:400] or DEFAULT_USER_STATE["wish"],
        "avoid": avoid[:20] or list(DEFAULT_USER_STATE["avoid"]),
        "less": less[:20],
    }

"""Normalize sources into the public candidate pool. Original links stay intact."""
import html
import json
import re
import sqlite3
from datetime import datetime, timezone
from urllib.parse import parse_qsl, urlencode, urlsplit, urlunsplit

TRACKING = {"spm", "fbclid", "gclid", "spm_id_from", "share_medium", "share_source"}
CHANNELS = {
    "bilibili.com": "bilibili", "youtube.com": "youtube", "youtu.be": "youtube",
    "github.com": "github", "sspai.com": "sspai", "zhihu.com": "zhihu",
    "ruanyifeng.com": "ruanyifeng",
}
# Public, explainable topic hints, not preset interests. Unknown topics remain searchable.
HINTS = {
    "摄影": ("摄影", "抓拍", "街拍", "机位", "取景", "photography"),
    "咖啡": ("咖啡", "手冲", "v60", "coffee"),
    "编程": ("编程", "开源", "独立开发", "程序员", "代码", "python", "javascript", "kotlin", "rust"),
    "徒步": ("徒步", "远足", "登山", "hiking"),
    "木工": ("木工", "榫卯", "木作", "woodworking"),
    "阅读": ("阅读", "读书", "书评", "书单"),
}


def identify(url):
    try:
        u = urlsplit(url)
        host = (u.hostname or "").removeprefix("www.")
        port = u.port
    except ValueError:
        return None
    if (u.scheme not in ("https", "http") or not host or u.username is not None
            or "\\" in url or re.search(r"\s", url)):
        return None
    site = next((tag for suffix, tag in CHANNELS.items()
                 if host == suffix or host.endswith("." + suffix)), host)
    path = u.path.rstrip("/")
    params = [(k, v) for k, v in parse_qsl(u.query, keep_blank_values=True)
              if not k.lower().startswith("utm_") and k.lower() not in TRACKING]
    if site == "youtube":
        key = (path[1:] if host == "youtu.be" else dict(params).get("v", "")
               if path == "/watch" else path.split("/")[-1] if path.startswith(("/shorts/", "/live/")) else "")
        if not re.fullmatch(r"[\w-]{11}", key):
            return None
        return "youtube:" + key, site, "video"
    if site == "bilibili" and path.startswith("/video/"):
        key = path.split("/")[2]
        if not re.fullmatch(r"BV[a-zA-Z0-9]{10}|av\d+", key):
            return None
        return "bilibili:" + key, site, "video"
    if not path or path.lower().split("/")[1] in {"search", "results", "login", "signin", "redirect"}:
        return None
    if port and (u.scheme, port) not in {("https", 443), ("http", 80)}:
        host += ":" + str(port)
    return urlunsplit((u.scheme, host, path, urlencode(sorted(params)), "")), site, "article"


def tags_for(text):
    lowered = text.casefold()
    return [topic for topic, hints in HINTS.items() if any(x in lowered for x in hints)]


def make_item(url, title, summary="", published="", origin="rss", topic="", style=""):
    identity = identify(url)
    if not title.strip() or not identity:
        return None
    uid, site, kind = identity
    text = html.unescape(title).strip()[:200]
    tags = list(dict.fromkeys(([topic] if topic else []) + tags_for(text + " " + summary)))
    return dict(id=uid, site=site, kind=kind, url=url, title=text, published=published,
                topic=tags[0] if tags else "订阅", tags=tags[:6], origin=origin,
                style=style or ("视频" if kind == "video" else "订阅文章"),
                reason=summary[:240])


def now():
    return datetime.now(timezone.utc).isoformat(timespec="microseconds")


def store_batch(db, source, items, limit):
    stamp = now()
    with db:
        db.executemany("""
            INSERT INTO pool(source,id,payload,updated) VALUES(?,?,?,?)
            ON CONFLICT(source,id) DO UPDATE SET payload=excluded.payload, updated=excluded.updated
        """, [(source, x["id"], json.dumps(x, ensure_ascii=False), stamp) for x in items if x])
        db.execute("""DELETE FROM pool WHERE rowid IN
            (SELECT rowid FROM pool WHERE source=? ORDER BY updated DESC, rowid ASC LIMIT -1 OFFSET ?)""",
                   (source, limit))
        db.execute("""INSERT OR REPLACE INTO sources VALUES (?,?,?,NULL)""", (source, stamp, stamp))


def record_failure(db, source, error):
    with db:
        db.execute("""INSERT INTO sources VALUES (?,?,NULL,?)
            ON CONFLICT(source) DO UPDATE SET attempted=excluded.attempted,error=excluded.error""",
                   (source, now(), error))


def read_pool(db):
    return [json.loads(row[0]) for row in db.execute(
        "SELECT payload FROM pool ORDER BY updated DESC, rowid ASC")]


def connect(path, sources, limit):
    db = sqlite3.connect(path)
    db.row_factory = sqlite3.Row
    db.executescript("""
        CREATE TABLE IF NOT EXISTS pool (
            source TEXT, id TEXT, payload TEXT NOT NULL, updated TEXT, PRIMARY KEY(source,id));
        CREATE TABLE IF NOT EXISTS sources (
            source TEXT PRIMARY KEY, attempted TEXT, success TEXT, error TEXT);
        CREATE TABLE IF NOT EXISTS usage (
            user INTEGER, day TEXT, spent INTEGER, PRIMARY KEY(user,day));
    """)
    # One-time import from v0.3. Leave the original table intact for rollback.
    if db.execute("PRAGMA user_version").fetchone()[0] == 0:
        if db.execute("PRAGMA table_info(items)").fetchone():
            for source in sources:
                old = db.execute("SELECT url,title,summary,published FROM items WHERE source=?", (source,))
                batch = [make_item(*row) for row in old]
                if batch:
                    store_batch(db, source, batch, limit)
        db.execute("PRAGMA user_version=1")
    with db:
        for table in ("pool", "sources"):
            db.execute(f"DELETE FROM {table} WHERE source NOT IN (SELECT value FROM json_each(?))",
                       (json.dumps(sources),))
    return db

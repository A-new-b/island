import asyncio
import json
import os
import re
import secrets
from contextlib import asynccontextmanager, suppress
from datetime import datetime, timezone
from pathlib import Path

import httpx
from fastapi import Depends, FastAPI, HTTPException, Request
from fastapi.middleware.cors import CORSMiddleware
from fastapi.staticfiles import StaticFiles
from pydantic import BaseModel, Field

from enrich import canonical_url, enrich_batch, extract_bvid
from feeds import collect
from search import has_llm, summarize_item, web_provider, web_search
from storage import candidates, connect, get_item, list_items, serialize_row


def values(name: str, default: str = "") -> list[str]:
    return [v.strip() for v in os.getenv(name, default).split(",") if v.strip()]


TOKENS = values("ISLAND_TOKENS")
SOURCES = values("ISLAND_FEEDS", "https://sspai.com/feed")
SEEDS = values("ISLAND_SEEDS", "")
LIMIT = int(os.getenv("ISLAND_DAILY_LIMIT", "30"))
ENRICH_DELAY = max(0.5, float(os.getenv("ISLAND_ENRICH_DELAY", "2.5")))
MEDIA_DIR = Path(os.getenv("ISLAND_MEDIA_DIR", "media")).resolve()
MEDIA_DIR.mkdir(parents=True, exist_ok=True)
VERSION = "0.4.0"


@asynccontextmanager
async def lifespan(app: FastAPI):
    if not TOKENS:
        raise RuntimeError("Set ISLAND_TOKENS to at least one private access token.")
    MEDIA_DIR.mkdir(parents=True, exist_ok=True)
    db = connect(os.getenv("ISLAND_DB", "island.db"))
    app.state.db = db
    app.state.enrich_lock = asyncio.Lock()
    app.state.bg_tasks = set()

    keep_sources = [*SOURCES, "seed", "ingest", "web"]
    with db:
        db.execute(
            "DELETE FROM items WHERE source NOT IN (SELECT value FROM json_each(?))",
            (json.dumps(keep_sources),),
        )

    async with httpx.AsyncClient(timeout=20) as client:
        app.state.client = client

        async def llm_fn(item: dict):
            return await summarize_item(client, item) if has_llm() else None

        app.state.llm_fn = llm_fn

        async def run_seeds():
            if not SEEDS:
                return
            async with app.state.enrich_lock:
                await enrich_batch(
                    db, client, SEEDS, MEDIA_DIR,
                    llm_fn=llm_fn, delay=ENRICH_DELAY, source="seed",
                )

        feed_job = asyncio.create_task(
            collect(
                db, client, SOURCES,
                max(900, int(os.getenv("ISLAND_INTERVAL", "3600"))),
                media_dir=MEDIA_DIR, llm_fn=llm_fn, enrich_delay=ENRICH_DELAY,
            )
        )
        seed_job = asyncio.create_task(run_seeds())
        try:
            yield
        finally:
            for task in (feed_job, seed_job, *list(app.state.bg_tasks)):
                task.cancel()
            for task in (feed_job, seed_job, *list(app.state.bg_tasks)):
                with suppress(asyncio.CancelledError):
                    await task
            db.close()


app = FastAPI(title="Island Server", version=VERSION, lifespan=lifespan)
app.add_middleware(
    CORSMiddleware,
    allow_methods=["POST", "GET"],
    allow_headers=["Authorization", "Content-Type"],
    allow_origins=values("ISLAND_ORIGINS", "http://localhost:4173,http://127.0.0.1:4173")
    + ["https://appassets.androidplatform.net", "island://app"],
)


async def authorize(request: Request) -> int:
    auth = request.headers.get("authorization", "")
    for i, token in enumerate(TOKENS):
        if secrets.compare_digest(auth.encode(), ("Bearer " + token).encode()):
            return i
    raise HTTPException(401, "访问令牌无效")


class Query(BaseModel):
    q: str = Field(default="", max_length=240)
    topics: list[str] = Field(default_factory=list, max_length=20)
    web: bool = False


class IngestRequest(BaseModel):
    urls: list[str] = Field(default_factory=list, min_length=1, max_length=20)
    enrich_ai: bool = True
    force: bool = False


def usage(user: int, charge: bool = False) -> dict:
    today = datetime.now(timezone.utc).date().isoformat()
    db = app.state.db
    args = (user, today)
    with db:
        row = db.execute("SELECT spent FROM usage WHERE user=? AND day=?", args).fetchone()
        spent = row[0] if row else 0
        if charge:
            if spent >= LIMIT:
                raise HTTPException(429, "今日联网搜索额度已用完，仍可搜索订阅")
            spent += 1
            db.execute("INSERT OR REPLACE INTO usage VALUES(?,?,?)", (*args, spent))
    return {"used": spent, "daily_limit": LIMIT}


def _schedule_bg_enrich(urls: list[str]) -> None:
    targets = [u for u in urls if extract_bvid(u)][:6]
    if not targets:
        return

    async def worker():
        async with app.state.enrich_lock:
            await enrich_batch(
                app.state.db, app.state.client, targets, MEDIA_DIR,
                llm_fn=app.state.llm_fn, delay=ENRICH_DELAY, source="web",
            )

    task = asyncio.create_task(worker())
    app.state.bg_tasks.add(task)
    task.add_done_callback(app.state.bg_tasks.discard)


@app.get("/health")
async def health():
    return {"version": VERSION}


@app.get("/v1/capabilities")
async def capabilities(user: int = Depends(authorize)):
    count = app.state.db.execute("SELECT COUNT(*) FROM items").fetchone()[0]
    provider = web_provider()
    return {
        "version": VERSION,
        "web": bool(provider),
        "web_provider": provider,
        "llm": has_llm(),
        "feeds": len(SOURCES),
        "items": count,
        **usage(user),
    }


@app.get("/v1/usage")
async def get_usage(user: int = Depends(authorize)):
    return usage(user)


@app.get("/v1/items")
async def get_items(limit: int = 48, user: int = Depends(authorize)):
    return {"items": list_items(app.state.db, limit=limit)}


@app.post("/v1/ingest")
async def ingest(req: IngestRequest, user: int = Depends(authorize)):
    llm_fn = app.state.llm_fn if req.enrich_ai else None
    async with app.state.enrich_lock:
        items = await enrich_batch(
            app.state.db, app.state.client, req.urls, MEDIA_DIR,
            llm_fn=llm_fn, delay=ENRICH_DELAY, force=req.force, source="ingest",
        )
    return {"count": len(items), "items": items}


@app.post("/v1/search")
@app.post("/v1/discover")
async def discover(query: Query, user: int = Depends(authorize)):
    topics = [t.strip()[:30] for t in query.topics if t.strip()]
    terms = re.findall(r"[\w+#.-]+", query.q)[:12] or topics
    local = candidates(app.state.db, terms, topics)
    if not local and not query.q.strip():
        local = candidates(app.state.db, [], topics)

    online: list[dict] = []
    if query.web:
        if not web_provider():
            raise HTTPException(400, "服务器未配置联网搜索")
        usage(user, charge=True)
        online = await web_search(app.state.client, query.q, topics)
        new_bili: list[str] = []
        for entry in online:
            canon = canonical_url(entry["url"]) or entry["url"]
            entry["url"] = canon
            cached = get_item(app.state.db, canon)
            if cached and cached["enriched_at"]:
                enriched = serialize_row(cached, topics)
                entry.setdefault("cover", enriched["cover"])
                entry.setdefault("images", enriched["images"])
                entry.setdefault("description", enriched["description"])
                entry.setdefault("author", enriched["author"])
                entry.setdefault("duration", enriched["duration"])
            elif extract_bvid(canon):
                new_bili.append(canon)
        if new_bili:
            _schedule_bg_enrich(new_bili)

    items = {item["url"]: item for item in online}
    for item in local:
        items.setdefault(item["url"], item)
    return {"items": list(items.values())[:24], **usage(user)}


app.mount("/media", StaticFiles(directory=MEDIA_DIR), name="media")

frontend = Path(__file__).resolve().parents[1] / "frontend"
if frontend.is_dir():
    app.mount("/", StaticFiles(directory=frontend, html=True), name="web")

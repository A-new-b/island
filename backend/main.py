import asyncio
import os
import secrets
from contextlib import asynccontextmanager, suppress
from datetime import datetime, timezone
from pathlib import Path
from typing import Annotated, Literal
from urllib.parse import urlsplit

import httpx
from fastapi import Depends, FastAPI, HTTPException, Request
from fastapi.middleware.cors import CORSMiddleware
from fastapi.staticfiles import StaticFiles
from pydantic import BaseModel, Field

from catalog import connect, read_pool
from feeds import collect
from ranking import rank
from search import WEB_SITES, web_search
from vectors import PublicIndex


def values(name, default=""):
    return list(dict.fromkeys(v.strip() for v in os.getenv(name, default).split(",") if v.strip()))


TOKENS = values("ISLAND_TOKENS")
SOURCES = values("ISLAND_FEEDS", "https://sspai.com/feed")
KEY = os.getenv("DASHSCOPE_API_KEY")
LIMIT = int(os.getenv("ISLAND_DAILY_LIMIT", "30"))
PER_SOURCE = max(1, int(os.getenv("ISLAND_PER_SOURCE", "500")))
INTERVAL = max(900, int(os.getenv("ISLAND_INTERVAL", "3600")))
VERSION = "0.4.0"


@asynccontextmanager
async def lifespan(app):
    if not TOKENS:
        raise RuntimeError("Set ISLAND_TOKENS to at least one private access token.")
    db = connect(os.getenv("ISLAND_DB", "island.db"), SOURCES, PER_SOURCE)
    app.state.db = db
    index = PublicIndex(os.getenv("ISLAND_EMBEDDINGS_URL"), os.getenv("ISLAND_EMBEDDINGS_MODEL", "local"))
    app.state.index = index
    async with httpx.AsyncClient(timeout=15) as client:
        app.state.client = client
        job = asyncio.create_task(collect(db, client, SOURCES, INTERVAL, PER_SOURCE, index))
        try:
            yield
        finally:
            job.cancel()
            with suppress(asyncio.CancelledError):
                await job
            db.close()


app = FastAPI(title="Island Server", version=VERSION, lifespan=lifespan)
app.add_middleware(
    CORSMiddleware, allow_methods=["POST", "GET"],
    allow_headers=["Authorization", "Content-Type"],
    allow_origins=values("ISLAND_ORIGINS", "http://localhost:4173,http://127.0.0.1:4173")
    + ["https://appassets.androidplatform.net", "island://app"])


async def authorize(request: Request):
    auth = request.headers.get("authorization", "")
    for i, token in enumerate(TOKENS):
        if secrets.compare_digest(auth.encode(), ("Bearer " + token).encode()):
            return i
    raise HTTPException(401, "访问令牌无效")


class Query(BaseModel):
    q: str = Field(default="", max_length=240)
    topics: list[Annotated[str, Field(max_length=40)]] = Field(default_factory=list, max_length=20)
    web: bool = False
    kind: Literal["all", "article", "video"] = "all"
    site: str = Field(default="", max_length=128)
    limit: int = Field(default=24, ge=1, le=48)
    offset: int = Field(default=0, ge=0, le=1000)


class Candidate(BaseModel):
    id: str
    url: str
    title: str
    site: str
    origin: Literal["rss", "web"]
    kind: Literal["article", "video"]
    topic: str
    tags: list[str]
    style: str
    published: str
    reason: str
    match: str


class Batch(BaseModel):
    items: list[Candidate]
    mode: Literal["search", "discover", "similar"]
    next_offset: int | None
    warning: str | None
    used: int
    daily_limit: int


class Similar(Query):
    id: str = Field(default="", max_length=2048)


def usage(user, charge=False):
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


@app.get("/health")
async def health():
    return {"version": VERSION}


@app.get("/v1/capabilities")
async def capabilities(user=Depends(authorize)):
    count = app.state.db.execute("SELECT COUNT(DISTINCT id) FROM pool").fetchone()[0]
    return {"version": VERSION, "web": bool(KEY), "feeds": len(SOURCES), "items": count,
            "similar": True, "vectors": len(app.state.index.vectors), "max_limit": 48, **usage(user)}


@app.get("/v1/sources")
async def sources(user=Depends(authorize)):
    db = app.state.db
    status = {r["source"]: r for r in db.execute("SELECT * FROM sources")}
    sizes = dict(db.execute("SELECT source,count(*) FROM pool GROUP BY source"))
    feeds = []
    for url in SOURCES:
        row = status.get(url)
        feeds.append({"host": urlsplit(url).hostname, "count": sizes.get(url, 0),
                      "last_success": row["success"] if row else None,
                      "status": (row["error"] or "ok") if row else "pending"})
    return {"feeds": feeds, "web_sites": WEB_SITES if KEY else [], "interval": INTERVAL}


@app.get("/v1/usage")
async def get_usage(user=Depends(authorize)):
    return usage(user)


async def results(mode, query, user):
    query.q = query.q.strip()
    query.topics = [t.strip() for t in query.topics if t.strip()]
    items = read_pool(app.state.db)
    seed = None
    similarities = {}
    warning = None
    if mode == "similar":
        if query.web or not (query.id or query.q):
            raise HTTPException(422, "请提供 id 或 q，相似查找仅使用候选库")
        seed = next((x for x in items if x["id"] == query.id), None)
        if not seed and query.q:
            seed = next((x for x in items if x["title"] == query.q), None)
        if seed:
            similarities = app.state.index.similarities(seed["id"])
        elif query.q:
            seed = {"id": query.id, "title": query.q, "tags": query.topics, "reason": ""}
        else:
            raise HTTPException(404, "作品不在候选库中，可提供标题和话题")
    elif query.web:
        if query.offset:
            raise HTTPException(422, "联网检索不支持翻页")
        if not KEY:
            raise HTTPException(400, "服务器未配置联网搜索")
        usage(user, charge=True)
        try:
            # Do not save user-triggered search terms or results to the shared pool.
            items = await web_search(app.state.client, KEY, query.q, query.topics) + items
        except HTTPException as error:
            if error.status_code != 502:
                raise
            warning = "web_unavailable"
    ranked = rank(items, mode, query, seed, similarities)
    end = query.offset + query.limit
    return {"items": ranked[query.offset:end], "mode": mode,
            "next_offset": end if not query.web and end < len(ranked) and end <= 1000 else None,
            "warning": warning, **usage(user)}


@app.post("/v1/search", response_model=Batch)
async def search(query: Query, user=Depends(authorize)):
    if not query.q.strip():
        raise HTTPException(422, "请填写搜索词，或用 discover 获取推荐")
    return await results("search", query, user)


@app.post("/v1/discover", response_model=Batch)
async def discover(query: Query, user=Depends(authorize)):
    return await results("discover", query, user)


@app.post("/v1/similar", response_model=Batch)
async def similar(query: Similar, user=Depends(authorize)):
    return await results("similar", query, user)


frontend = Path(__file__).resolve().parents[1] / "frontend"
if frontend.is_dir():
    app.mount("/", StaticFiles(directory=frontend, html=True), name="web")

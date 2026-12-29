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

from feeds import candidates, collect, connect
from search import web_search


def values(name, default=""):
    return [v.strip() for v in os.getenv(name, default).split(",") if v.strip()]


TOKENS = values("ISLAND_TOKENS")
SOURCES = values("ISLAND_FEEDS", "https://sspai.com/feed")
KEY = os.getenv("DASHSCOPE_API_KEY")
LIMIT = int(os.getenv("ISLAND_DAILY_LIMIT", "30"))
VERSION = "0.3.0"


@asynccontextmanager
async def lifespan(app):
    if not TOKENS:
        raise RuntimeError("Set ISLAND_TOKENS to at least one private access token.")
    db = connect(os.getenv("ISLAND_DB", "island.db"))
    app.state.db = db
    with db:
        db.execute("DELETE FROM items WHERE source NOT IN (SELECT value FROM json_each(?))",
                   (json.dumps(SOURCES),))
    async with httpx.AsyncClient(timeout=15) as client:
        app.state.client = client
        job = asyncio.create_task(collect(db, client, SOURCES,
                                  max(900, int(os.getenv("ISLAND_INTERVAL", "3600")))))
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
    topics: list[str] = Field(default_factory=list, max_length=20)
    web: bool = False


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
    count = app.state.db.execute("SELECT COUNT(*) FROM items").fetchone()[0]
    return {"version": VERSION, "web": bool(KEY), "feeds": len(SOURCES),
            "items": count, **usage(user)}


@app.get("/v1/usage")
async def get_usage(user=Depends(authorize)):
    return usage(user)


@app.post("/v1/search")
@app.post("/v1/discover")
async def discover(query: Query, user=Depends(authorize)):
    topics = [t.strip()[:30] for t in query.topics if t.strip()]
    terms = re.findall(r"[\w+#.-]+", query.q)[:12] or topics
    rss = candidates(app.state.db, terms, topics)
    if not rss and not query.q.strip():
        rss = candidates(app.state.db, [], topics)
    online = []
    if query.web:
        if not KEY:
            raise HTTPException(400, "服务器未配置联网搜索")
        usage(user, charge=True)
        online = await web_search(app.state.client, KEY, query.q, topics)
    items = {item["url"]: item for item in online}
    for item in rss:
        items.setdefault(item["url"], item)
    return {"items": list(items.values())[:24], **usage(user)}


frontend = Path(__file__).resolve().parents[1] / "frontend"
if frontend.is_dir():
    app.mount("/", StaticFiles(directory=frontend, html=True), name="web")

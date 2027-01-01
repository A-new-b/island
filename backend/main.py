import asyncio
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

from auth import login_user, logout_session, register_user, resolve_session
from crawler import BILIBILI_REGIONS, crawler_loop, curate_for_user_on_demand, run_astra_curation, run_crawl_cycle
from enrich import canonical_url, enrich_batch, extract_bvid
from feeds import collect
from search import analyze_watch_history, has_llm, llm_settings, web_provider, web_search
from storage import (
    approve_to_curated,
    connect,
    drop_raw_item,
    get_crawler_config,
    get_raw,
    get_user_state,
    library_stats,
    list_feed,
    list_public_feed,
    list_raw_admin,
    list_user_feed,
    now_iso,
    save_crawler_config,
    save_user_state,
    search_library,
    serialize_item,
    upsert_raw,
    user_library_stats,
)


def values(name: str, default: str = "") -> list[str]:
    return [v.strip() for v in os.getenv(name, default).split(",") if v.strip()]


TOKENS = values("ISLAND_TOKENS")
SOURCES = values("ISLAND_FEEDS", "https://sspai.com/feed")
SEEDS = values("ISLAND_SEEDS", "")
LIMIT = int(os.getenv("ISLAND_DAILY_LIMIT", "30"))
ENRICH_DELAY = max(0.5, float(os.getenv("ISLAND_ENRICH_DELAY", "2.5")))
MEDIA_DIR = Path(os.getenv("ISLAND_MEDIA_DIR", "media")).resolve()
MEDIA_DIR.mkdir(parents=True, exist_ok=True)
VERSION = "0.5.0"


@asynccontextmanager
async def lifespan(app: FastAPI):
    MEDIA_DIR.mkdir(parents=True, exist_ok=True)
    db = connect(os.getenv("ISLAND_DB", "island.db"))
    app.state.db = db
    app.state.enrich_lock = asyncio.Lock()
    app.state.bg_tasks = set()

    async with httpx.AsyncClient(timeout=20) as client:
        app.state.client = client

        async def run_seeds():
            if not SEEDS:
                return
            async with app.state.enrich_lock:
                # Coarse ingest only; Astra runs on output per user.
                await enrich_batch(
                    db, client, SEEDS, MEDIA_DIR,
                    delay=ENRICH_DELAY, source="seed",
                )

        feed_job = asyncio.create_task(
            collect(
                db, client, SOURCES,
                max(900, int(os.getenv("ISLAND_INTERVAL", "3600"))),
                media_dir=MEDIA_DIR, enrich_delay=ENRICH_DELAY,
            )
        )
        seed_job = asyncio.create_task(run_seeds())
        crawl_job = asyncio.create_task(
            crawler_loop(db, client, MEDIA_DIR, app.state.enrich_lock, enrich_delay=ENRICH_DELAY)
        )
        try:
            yield
        finally:
            for task in (feed_job, seed_job, crawl_job, *list(app.state.bg_tasks)):
                task.cancel()
            for task in (feed_job, seed_job, crawl_job, *list(app.state.bg_tasks)):
                with suppress(asyncio.CancelledError):
                    await task
            db.close()


app = FastAPI(title="Island Server", version=VERSION, lifespan=lifespan)


@app.middleware("http")
async def no_cache_frontend(request: Request, call_next):
    response = await call_next(request)
    p = request.url.path
    if p == "/" or p.endswith((".html", ".js", ".css")):
        response.headers["Cache-Control"] = "no-cache"
    return response
app.add_middleware(
    CORSMiddleware,
    allow_methods=["POST", "GET", "PUT"],
    allow_headers=["Authorization", "Content-Type"],
    allow_origins=values("ISLAND_ORIGINS", "http://localhost:4173,http://127.0.0.1:4173")
    + ["https://appassets.androidplatform.net", "island://app"],
)


def _extract_bearer(request: Request) -> str:
    auth = request.headers.get("authorization", "")
    if auth.startswith("Bearer "):
        return auth[7:].strip()
    return ""


async def authorize(request: Request) -> dict:
    raw_token = _extract_bearer(request)
    if not raw_token:
        raise HTTPException(401, "请先登录或提供访问令牌")

    sess = resolve_session(app.state.db, raw_token)
    if sess:
        return {
            "kind": "user",
            "id": sess["id"],
            "username": sess["username"],
            "role": sess["role"],
            "token": sess["token"],
            "usage_key": f"u:{sess['id']}",
        }

    for i, token in enumerate(TOKENS):
        if secrets.compare_digest(raw_token.encode(), token.encode()):
            return {
                "kind": "static",
                "id": 0,
                "username": "admin-token",
                "role": "admin",
                "token": raw_token,
                "usage_key": f"t:{i}",
            }
    raise HTTPException(401, "登录已失效或访问令牌无效，请重新登录")


async def require_admin(actor: dict = Depends(authorize)) -> dict:
    if actor.get("role") != "admin":
        raise HTTPException(403, "需要管理员权限")
    return actor


class AuthRequest(BaseModel):
    username: str = Field(min_length=2, max_length=24)
    password: str = Field(min_length=6, max_length=128)
    invite_code: str = Field(default="", max_length=64)


class Query(BaseModel):
    q: str = Field(default="", max_length=240)
    topics: list[str] = Field(default_factory=list, max_length=20)
    web: bool = False


class IngestRequest(BaseModel):
    urls: list[str] = Field(default_factory=list, min_length=1, max_length=20)
    curate: bool = True
    force: bool = False


class LLMOverride(BaseModel):
    mode: str = Field(default="default", max_length=16)  # default | custom
    base_url: str = Field(default="", max_length=240)
    api_key: str = Field(default="", max_length=240)
    model: str = Field(default="", max_length=80)
    api_style: str = Field(default="auto", max_length=16)
    reasoning_effort: str = Field(default="", max_length=16)


class CurateRequest(BaseModel):
    limit: int = Field(default=12, ge=1, le=30)
    llm: LLMOverride | None = None


class ReviewOverrideRequest(BaseModel):
    url: str = Field(min_length=8, max_length=400)
    action: str = Field(pattern="^(approve|drop)$")
    reason: str = Field(default="", max_length=240)


class HistoryAnalyzeRequest(BaseModel):
    raw: str = Field(min_length=2, max_length=40000)
    platform: str = Field(default="auto", max_length=24)
    apply: bool = False


def usage(usage_key: str, charge: bool = False) -> dict:
    today = datetime.now(timezone.utc).date().isoformat()
    db = app.state.db
    args = (str(usage_key), today)
    with db:
        row = db.execute("SELECT spent FROM usage WHERE user=? AND day=?", args).fetchone()
        spent = row[0] if row else 0
        if charge:
            if spent >= LIMIT:
                raise HTTPException(429, "今日联网搜索额度已用完，仍可搜索精选库")
            spent += 1
            db.execute("INSERT OR REPLACE INTO usage VALUES(?,?,?)", (*args, spent))
    return {"used": spent, "daily_limit": LIMIT}


def _schedule_bg_enrich_only(urls: list[str]) -> None:
    targets = [u for u in urls if u][:10]
    if not targets:
        return

    async def worker():
        async with app.state.enrich_lock:
            await enrich_batch(
                app.state.db, app.state.client, targets, MEDIA_DIR,
                delay=ENRICH_DELAY, source="web",
            )

    task = asyncio.create_task(worker())
    app.state.bg_tasks.add(task)
    task.add_done_callback(app.state.bg_tasks.discard)


@app.get("/health")
async def health():
    return {"version": VERSION}


@app.get("/v1/public/feed")
async def public_feed(limit: int = 24):
    """Unauthenticated read-only preview of latest real items from the shared raw pool."""
    return {
        "items": list_public_feed(app.state.db, limit=limit),
        "stats": library_stats(app.state.db),
    }


# --- Auth & Cloud State Sync ---

@app.post("/v1/auth/register")
async def api_register(req: AuthRequest):
    data = register_user(app.state.db, req.username, req.password, req.invite_code)
    return {**data, "stats": library_stats(app.state.db)}


@app.post("/v1/auth/login")
async def api_login(req: AuthRequest):
    data = login_user(app.state.db, req.username, req.password)
    return {**data, "stats": library_stats(app.state.db)}


@app.post("/v1/auth/logout")
async def api_logout(actor: dict = Depends(authorize)):
    if actor["kind"] == "user":
        logout_session(app.state.db, actor["token"])
    return {"ok": True}


@app.get("/v1/auth/me")
async def api_me(actor: dict = Depends(authorize)):
    state = get_user_state(app.state.db, actor["id"]) if actor["kind"] == "user" else None
    return {
        "user": {"id": actor["id"], "username": actor["username"], "role": actor["role"]},
        "state": state,
        "stats": library_stats(app.state.db),
    }


@app.get("/v1/user/state")
async def api_get_state(actor: dict = Depends(authorize)):
    if actor["kind"] != "user":
        return {"state": None}
    return {"state": get_user_state(app.state.db, actor["id"])}


@app.put("/v1/user/state")
async def api_put_state(request: Request, actor: dict = Depends(authorize)):
    if actor["kind"] != "user":
        raise HTTPException(400, "静态令牌不支持云端偏好保存，请使用账号登录")
    patch = await request.json()
    if not isinstance(patch, dict):
        raise HTTPException(400, "无效的偏好数据")
    return {"state": save_user_state(app.state.db, actor["id"], patch)}


def _parse_history_payload(raw_text: str, default_platform: str = "auto") -> list[dict]:
    import json as _json

    txt = (raw_text or "").strip()
    entries: list[dict] = []
    # 1. Try JSON array (from the read-only browser console script)
    try:
        parsed = _json.loads(txt)
        if isinstance(parsed, str):
            parsed = _json.loads(parsed)
        if isinstance(parsed, list):
            for item in parsed[:100]:
                if isinstance(item, dict) and (item.get("title") or "").strip():
                    entries.append({
                        "title": str(item.get("title", "")).strip()[:120],
                        "author": str(item.get("author", "")).strip()[:40],
                        "platform": str(item.get("platform") or default_platform).strip()[:16],
                    })
                elif isinstance(item, str) and item.strip():
                    entries.append({"title": item.strip()[:120], "author": "", "platform": default_platform})
            if entries:
                return entries
    except (ValueError, TypeError):
        pass

    # 2. Fallback: newline-separated video titles pasted directly by user
    seen = set()
    for line in txt.splitlines():
        clean_line = re.sub(r"https?://\S+", "", line).strip(" -•*\t")
        if len(clean_line) >= 3 and clean_line not in seen:
            seen.add(clean_line)
            entries.append({"title": clean_line[:120], "author": "", "platform": default_platform})
        if len(entries) >= 80:
            break
    return entries


@app.post("/v1/profile/analyze")
async def api_analyze_history(req: HistoryAnalyzeRequest, actor: dict = Depends(authorize)):
    entries = _parse_history_payload(req.raw, req.platform)
    if len(entries) < 2:
        raise HTTPException(400, "至少需要粘贴 2 条视频标题或导出的 JSON 数组")
    profile = await analyze_watch_history(app.state.client, entries)
    applied_state = None
    if req.apply and actor["kind"] == "user":
        applied_state = save_user_state(app.state.db, actor["id"], {
            "interests": profile["interests"],
            "wish": profile["wish"],
            "avoid": profile["avoid"],
            "customTopics": True,
        })
    return {"profile": profile, "state": applied_state}


# --- Capabilities, Feed & Discovery ---

@app.get("/v1/capabilities")
async def capabilities(actor: dict = Depends(authorize)):
    stats = user_library_stats(app.state.db, actor["id"]) if actor["kind"] == "user" else library_stats(app.state.db)
    provider = web_provider()
    return {
        "version": VERSION,
        "web": bool(provider),
        "web_provider": provider,
        "llm": has_llm(),
        "feeds": len(SOURCES),
        "items": stats.get("user_curated_count") or stats["raw_count"],
        "role": actor["role"],
        "username": actor["username"],
        **stats,
        **usage(actor["usage_key"]),
    }


@app.get("/v1/usage")
async def get_usage(actor: dict = Depends(authorize)):
    return usage(actor["usage_key"])


@app.get("/v1/feed")
@app.get("/v1/items")
async def get_feed(limit: int = 24, refresh: int = 0, astra: int = 0, actor: dict = Depends(authorize)):
    user_state = get_user_state(app.state.db, actor["id"]) if actor["kind"] == "user" else {}
    seen = user_state.get("seen") or []
    blocked = user_state.get("blocked") or []
    topics = user_state.get("interests") or []
    curation_info = None

    if actor["kind"] == "user":
        # Output-stage Astra curation: when user clicks Refresh (refresh=1) or explicitly requests astra=1,
        # filter a fresh batch of unreviewed raw_items using THIS user's personal preferences.
        if refresh or astra:
            curation_info = await curate_for_user_on_demand(
                app.state.db, app.state.client, actor["id"], limit=10, media_dir=MEDIA_DIR
            )
        items = list_user_feed(
            app.state.db,
            actor["id"],
            limit=limit,
            refresh=bool(refresh),
            seen_urls=seen if refresh else [],
            blocked_urls=blocked,
            topics=topics,
        )
        if refresh and items:
            new_seen = [it["url"] for it in items] + [u for u in seen if u not in {it["url"] for it in items}]
            if len(new_seen) > 120:
                new_seen = new_seen[:80]
            save_user_state(app.state.db, actor["id"], {"seen": new_seen})
        stats = user_library_stats(app.state.db, actor["id"])
    else:
        items = list_feed(
            app.state.db,
            limit=limit,
            refresh=bool(refresh),
            seen_urls=[],
            blocked_urls=[],
            topics=[],
        )
        stats = library_stats(app.state.db)

    return {
        "items": items,
        "stats": stats,
        "curation": curation_info,
        "crawler": {
            "last_crawl_at": get_crawler_config(app.state.db).get("last_crawl_at", ""),
            "last_curate_at": get_crawler_config(app.state.db).get("last_curate_at", ""),
        },
        "refreshed_at": now_iso(),
    }


@app.post("/v1/search")
@app.post("/v1/discover")
async def discover(query: Query, actor: dict = Depends(authorize)):
    topics = [t.strip()[:30] for t in query.topics if t.strip()]
    terms = re.findall(r"[\w+#.-]+", query.q)[:12] or topics
    local = search_library(app.state.db, terms, topics)
    if not local and not query.q.strip():
        local = search_library(app.state.db, [], topics)

    online: list[dict] = []
    if query.web:
        if not web_provider():
            raise HTTPException(400, "服务器未配置联网搜索")
        usage(actor["usage_key"], charge=True)
        online = await web_search(app.state.client, query.q, topics)
        to_enrich: list[str] = []
        for entry in online:
            canon = canonical_url(entry["url"]) or entry["url"]
            entry["url"] = canon
            cached = get_raw(app.state.db, canon)
            if cached and cached["enriched_at"]:
                enriched = serialize_item(cached, topics)
                entry.setdefault("cover", enriched["cover"])
                entry.setdefault("images", enriched["images"])
                entry.setdefault("description", enriched["description"])
                entry.setdefault("author", enriched["author"])
                entry.setdefault("duration", enriched["duration"])
            else:
                # Persist EVERY discovered web item into raw_items immediately so nothing is lost.
                upsert_raw(app.state.db, {
                    "url": canon,
                    "title": entry.get("title", ""),
                    "summary": entry.get("reason", ""),
                    "description": entry.get("reason", ""),
                    "topic": entry.get("topic", ""),
                    "style": entry.get("style", ""),
                    "origin": "bilibili" if extract_bvid(canon) else "web",
                    "source": f"web:{web_provider()}",
                    "review_status": "pending",
                })
                to_enrich.append(canon)
        if to_enrich:
            _schedule_bg_enrich_only(to_enrich)

    items = {item["url"]: item for item in online}
    for item in local:
        items.setdefault(item["url"], item)
    return {
        "items": list(items.values())[:24],
        "stats": library_stats(app.state.db),
        **usage(actor["usage_key"]),
    }


# --- Admin Control Panel APIs ---

@app.get("/v1/admin/config")
async def admin_get_config(actor: dict = Depends(require_admin)):
    cfg = llm_settings()
    return {
        "config": get_crawler_config(app.state.db),
        "stats": library_stats(app.state.db),
        "regions": BILIBILI_REGIONS,
        "default_llm": {
            "configured": has_llm(),
            "base_url": cfg["base_url"],
            "model": cfg["model"],
            "api_style": cfg["api_style"],
            "reasoning_effort": cfg["reasoning_effort"],
            "web_provider": web_provider(),
        },
    }


@app.put("/v1/admin/config")
async def admin_put_config(request: Request, actor: dict = Depends(require_admin)):
    patch = await request.json()
    if not isinstance(patch, dict):
        raise HTTPException(400, "无效的配置参数")
    updated = save_crawler_config(app.state.db, patch)
    return {"config": updated, "stats": library_stats(app.state.db)}


@app.get("/v1/admin/raw")
async def admin_list_raw(status: str = "all", limit: int = 60, actor: dict = Depends(require_admin)):
    return {
        "items": list_raw_admin(app.state.db, status=status, limit=limit),
        "stats": library_stats(app.state.db),
    }


@app.post("/v1/admin/crawl")
async def admin_crawl_now(actor: dict = Depends(require_admin)):
    async with app.state.enrich_lock:
        result = await run_crawl_cycle(
            app.state.db, app.state.client, MEDIA_DIR, enrich_delay=ENRICH_DELAY
        )
    return {"result": result, "stats": library_stats(app.state.db)}


@app.post("/v1/admin/curate")
async def admin_curate_now(req: CurateRequest | None = None, actor: dict = Depends(require_admin)):
    req = req or CurateRequest()
    override = req.llm.model_dump() if req.llm else None
    async with app.state.enrich_lock:
        result = await run_astra_curation(
            app.state.db, app.state.client, limit=req.limit, llm_override=override, media_dir=MEDIA_DIR
        )
    return {"result": result, "stats": library_stats(app.state.db)}


@app.post("/v1/admin/review")
async def admin_manual_review(req: ReviewOverrideRequest, actor: dict = Depends(require_admin)):
    if req.action == "approve":
        item = approve_to_curated(app.state.db, req.url, reason=req.reason, quality_score=8.0)
        if not item:
            raise HTTPException(404, "未找到该原始条目")
    else:
        drop_raw_item(app.state.db, req.url, reject_reason=req.reason or "管理员手动移出")
    return {"ok": True, "stats": library_stats(app.state.db)}


@app.post("/v1/ingest")
async def ingest(req: IngestRequest, actor: dict = Depends(require_admin)):
    async with app.state.enrich_lock:
        items = await enrich_batch(
            app.state.db, app.state.client, req.urls, MEDIA_DIR,
            delay=ENRICH_DELAY, force=req.force, source="ingest",
        )
    return {
        "count": len(items),
        "items": items,
        "stats": library_stats(app.state.db),
    }


app.mount("/media", StaticFiles(directory=MEDIA_DIR), name="media")

frontend = Path(__file__).resolve().parents[1] / "frontend"
if frontend.is_dir():
    app.mount("/", StaticFiles(directory=frontend, html=True), name="web")

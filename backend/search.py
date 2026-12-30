"""OpenAI-compatible LLM enrichment and optional web search (OpenAI / DashScope)."""
import json
import logging
import os
import re
from urllib.parse import urlsplit

import httpx
from fastapi import HTTPException

DASHSCOPE_ENDPOINT = "https://dashscope.aliyuncs.com/api/v1/services/aigc/text-generation/generation"
WEB_SITES = ("bilibili.com", "youtube.com", "sspai.com", "zhihu.com", "ruanyifeng.com")


def llm_settings() -> dict:
    api_key = (os.getenv("LLM_API_KEY") or os.getenv("OPENAI_API_KEY") or "").strip()
    base_url = (os.getenv("LLM_BASE_URL") or "https://api.openai.com/v1").strip().rstrip("/")
    model = (os.getenv("LLM_MODEL") or "gpt-4o-mini").strip()
    web_mode = (os.getenv("LLM_WEB_SEARCH") or "auto").strip().lower()
    dashscope_key = (os.getenv("DASHSCOPE_API_KEY") or "").strip()
    return {
        "api_key": api_key,
        "base_url": base_url,
        "model": model,
        "web_mode": web_mode,
        "dashscope_key": dashscope_key,
    }


def has_llm() -> bool:
    cfg = llm_settings()
    return bool(cfg["api_key"] or cfg["dashscope_key"])


def web_provider() -> str:
    cfg = llm_settings()
    mode = cfg["web_mode"]
    if mode == "off":
        return ""
    if mode == "openai":
        return "openai" if cfg["api_key"] else ""
    if mode == "dashscope":
        return "dashscope" if cfg["dashscope_key"] else ""
    # auto
    if cfg["api_key"] and ("openai.com" in cfg["base_url"] or not cfg["dashscope_key"]):
        return "openai"
    if cfg["dashscope_key"]:
        return "dashscope"
    return ""


def _allowed_url(url: str) -> bool:
    parsed = urlsplit(url or "")
    host = (parsed.hostname or "").lower()
    return parsed.scheme in ("http", "https") and any(
        host == site or host.endswith("." + site) for site in WEB_SITES
    )


def _extract_json_object(text: str) -> dict | None:
    if not text:
        return None
    try:
        start = text.index("{")
        end = text.rindex("}") + 1
        obj = json.loads(text[start:end])
        return obj if isinstance(obj, dict) else None
    except (ValueError, TypeError):
        return None


def _extract_json_array(text: str) -> list:
    if not text:
        return []
    try:
        start = text.index("[")
        end = text.rindex("]") + 1
        rows = json.loads(text[start:end])
        return rows if isinstance(rows, list) else []
    except (ValueError, TypeError):
        return []


async def summarize_item(client: httpx.AsyncClient, item: dict) -> dict | None:
    """Use OpenAI-compatible LLM (or DashScope) to turn raw metadata into topic/style/reason."""
    cfg = llm_settings()
    if not cfg["api_key"] and not cfg["dashscope_key"]:
        return None

    system_prompt = (
        "你是内容策展编辑。根据提供的作品标题、作者、分区与简介，提炼真实克制的中文推荐元数据，"
        "不要夸大、不要虚构未提及的内容。只返回一个 JSON 对象，包含三个字段："
        "topic（2到6字短话题，如摄影、编程、咖啡、手作、自然、效率），"
        "style（4到8字内容形式，如实拍记录、操作教程、经验分享、亲历故事、沉浸体验、深度拆解），"
        "reason（一句40到90字的中文简介导语，说明这条作品具体讲了什么、为什么值得看）。"
    )
    extra = item.get("extra") if isinstance(item.get("extra"), dict) else {}
    user_payload = json.dumps(
        {
            "title": (item.get("title") or "")[:200],
            "author": (item.get("author") or "")[:80],
            "raw_topic": (item.get("topic") or "")[:30],
            "duration_sec": int(item.get("duration") or 0),
            "description": (item.get("description") or item.get("summary") or "")[:1200],
            "dynamic": (extra.get("dynamic") or "")[:240],
            "stat": extra.get("stat") or {},
            "url": item.get("url") or "",
        },
        ensure_ascii=False,
    )

    try:
        if cfg["api_key"]:
            r = await client.post(
                f"{cfg['base_url']}/chat/completions",
                headers={"Authorization": f"Bearer {cfg['api_key']}"},
                json={
                    "model": cfg["model"],
                    "temperature": 0.3,
                    "max_tokens": 260,
                    "messages": [
                        {"role": "system", "content": system_prompt},
                        {"role": "user", "content": user_payload},
                    ],
                },
                timeout=35,
            )
            r.raise_for_status()
            content = r.json()["choices"][0]["message"]["content"]
        else:
            r = await client.post(
                DASHSCOPE_ENDPOINT,
                headers={"Authorization": f"Bearer {cfg['dashscope_key']}"},
                json={
                    "model": "qwen-flash",
                    "input": {
                        "messages": [
                            {"role": "system", "content": system_prompt},
                            {"role": "user", "content": user_payload},
                        ]
                    },
                    "parameters": {
                        "enable_search": False,
                        "enable_thinking": False,
                        "result_format": "message",
                        "max_tokens": 260,
                    },
                },
                timeout=35,
            )
            r.raise_for_status()
            content = r.json()["output"]["choices"][0]["message"]["content"]

        parsed = _extract_json_object(content)
        if not parsed:
            return None
        return {
            "topic": str(parsed.get("topic") or "").strip()[:22],
            "style": str(parsed.get("style") or "").strip()[:20],
            "reason": str(parsed.get("reason") or "").strip()[:220],
        }
    except (httpx.HTTPError, ValueError, KeyError, IndexError, TypeError) as exc:
        logging.warning("LLM summarize failed: %s", type(exc).__name__)
        return None


def _extract_dashscope(output: dict) -> list[dict]:
    sources = output["search_info"]["search_results"]
    by_id = {str(x["index"]): x for x in sources}
    answer = output["choices"][0]["message"]["content"]
    rows = _extract_json_array(answer)
    results = []
    for rec in rows:
        if not isinstance(rec, dict):
            continue
        ref = re.search(r"\d+", str(rec.get("ref")))
        hit = by_id.get(ref.group()) if ref else None
        if not hit or not hit.get("title"):
            continue
        url = hit["url"]
        if not _allowed_url(url):
            continue
        results.append(dict(
            url=url,
            title=hit["title"][:200],
            origin="web",
            topic=str(rec.get("topic") or "探索")[:22],
            style=str(rec.get("style") or "作品")[:16],
            reason=str(rec.get("reason") or "点击阅读原文")[:220],
        ))
    return results[:12]


def _extract_openai_responses(payload: dict) -> list[dict]:
    text_parts: list[str] = []
    cited: dict[str, str] = {}

    if isinstance(payload.get("output_text"), str):
        text_parts.append(payload["output_text"])

    for block in payload.get("output") or []:
        if not isinstance(block, dict):
            continue
        for content in block.get("content") or []:
            if not isinstance(content, dict):
                continue
            if content.get("type") in ("output_text", "text") and content.get("text"):
                text_parts.append(str(content["text"]))
            for ann in content.get("annotations") or []:
                if isinstance(ann, dict) and ann.get("url"):
                    u = str(ann["url"]).strip()
                    if _allowed_url(u):
                        cited[u] = str(ann.get("title") or "").strip()

    rows = _extract_json_array("\n".join(text_parts))
    results: list[dict] = []
    seen: set[str] = set()
    for rec in rows:
        if not isinstance(rec, dict):
            continue
        url = str(rec.get("url") or "").strip()
        if not _allowed_url(url) or url in seen:
            continue
        if cited and url not in cited:
            # Prefer verified cited URLs when the API provided citations.
            matched = next((cu for cu in cited if cu.rstrip("/") == url.rstrip("/")), "")
            if not matched:
                continue
            url = matched
        title = str(rec.get("title") or cited.get(url) or "").strip()
        if not title:
            continue
        seen.add(url)
        results.append(dict(
            url=url,
            title=title[:200],
            origin="web",
            topic=str(rec.get("topic") or "探索")[:22],
            style=str(rec.get("style") or "作品")[:16],
            reason=str(rec.get("reason") or "点击阅读原文")[:220],
        ))
    return results[:12]


async def _web_search_openai(client: httpx.AsyncClient, cfg: dict, query: str, topics: list[str]) -> list[dict]:
    sites = ", ".join(WEB_SITES)
    instructions = (
        f"使用联网搜索，仅在以下站点中查找具体的视频或文章作品：{sites}。"
        "优先有一手经验的中文原创作品，不要搜索结果页、主页、目录、广告或煽动性内容。"
        "只返回一个 JSON 数组，最多 8 条。每条必须包含："
        "url（真实搜索到的具体作品链接）、title（作品标题）、topic（短话题）、"
        "style（内容形式）、reason（基于搜索摘要的简短中文介绍，不臆测）。"
    )
    user_input = json.dumps({"query": query, "topics": topics}, ensure_ascii=False)
    try:
        r = await client.post(
            f"{cfg['base_url']}/responses",
            headers={"Authorization": f"Bearer {cfg['api_key']}"},
            json={
                "model": cfg["model"],
                "tools": [{"type": "web_search_preview"}],
                "instructions": instructions,
                "input": user_input,
                "max_output_tokens": 1800,
            },
            timeout=55,
        )
        r.raise_for_status()
        return _extract_openai_responses(r.json())
    except (httpx.HTTPError, ValueError, KeyError, IndexError, TypeError) as error:
        raise HTTPException(502, "联网服务未返回可用结果，可改用订阅搜索") from error


async def _web_search_dashscope(client: httpx.AsyncClient, key: str, query: str, topics: list[str]) -> list[dict]:
    body = {
        "model": "qwen-flash",
        "input": {"messages": [
            {"role": "system", "content": (
                "联网找具体视频和文章，优先有一手经验的中文原创作品，不要目录、广告或煽动性内容。"
                "只返回 JSON 数组，最多 10 条。每条包含 ref（搜索来源编号，如 [ref_1] 填 1），"
                "topic（短话题），style（内容形式），reason（基于来源的简短介绍，不臆测）。")},
            {"role": "user", "content": json.dumps({"query": query, "topics": topics}, ensure_ascii=False)}
        ]},
        "parameters": {"enable_search": True, "enable_thinking": False,
                       "result_format": "message", "max_tokens": 1800,
                       "search_options": {"assigned_site_list": WEB_SITES,
                                          "forced_search": True, "enable_source": True,
                                          "enable_citation": True}},
    }
    try:
        r = await client.post(DASHSCOPE_ENDPOINT, headers={"Authorization": "Bearer " + key},
                              json=body, timeout=55)
        r.raise_for_status()
        return _extract_dashscope(r.json()["output"])
    except (httpx.HTTPError, ValueError, KeyError, IndexError, TypeError, AttributeError) as error:
        raise HTTPException(502, "联网服务未返回可用结果，可改用订阅搜索") from error


async def web_search(client: httpx.AsyncClient, query: str, topics: list[str]) -> list[dict]:
    cfg = llm_settings()
    provider = web_provider()
    if provider == "openai":
        return await _web_search_openai(client, cfg, query, topics)
    if provider == "dashscope":
        return await _web_search_dashscope(client, cfg["dashscope_key"], query, topics)
    raise HTTPException(400, "服务器未配置联网搜索")

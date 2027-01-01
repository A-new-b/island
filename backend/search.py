"""OpenAI-compatible LLM enrichment and optional web search (Responses API / Chat / DashScope)."""
import json
import logging
import os
import re
from pathlib import Path
from urllib.parse import urlsplit

import httpx
from fastapi import HTTPException

from media import build_contact_sheet_b64

DASHSCOPE_ENDPOINT = "https://dashscope.aliyuncs.com/api/v1/services/aigc/text-generation/generation"
WEB_SITES = ("bilibili.com", "youtube.com", "sspai.com", "zhihu.com", "ruanyifeng.com")


def llm_settings(override: dict | None = None) -> dict:
    api_key = (os.getenv("LLM_API_KEY") or os.getenv("OPENAI_API_KEY") or "").strip()
    base_url = (os.getenv("LLM_BASE_URL") or "https://api.openai.com/v1").strip().rstrip("/")
    model = (os.getenv("LLM_MODEL") or "gpt-4o-mini").strip()
    api_style = (os.getenv("LLM_API_STYLE") or "auto").strip().lower()
    reasoning_effort = (os.getenv("LLM_REASONING_EFFORT") or "").strip().lower()
    web_mode = (os.getenv("LLM_WEB_SEARCH") or "auto").strip().lower()
    dashscope_key = (os.getenv("DASHSCOPE_API_KEY") or "").strip()
    cfg = {
        "api_key": api_key,
        "base_url": base_url,
        "model": model,
        "api_style": api_style,
        "reasoning_effort": reasoning_effort,
        "web_mode": web_mode,
        "dashscope_key": dashscope_key,
    }
    if isinstance(override, dict) and override.get("mode") == "custom" and (override.get("api_key") or "").strip():
        cfg["api_key"] = str(override["api_key"]).strip()
        if (override.get("base_url") or "").strip():
            cfg["base_url"] = str(override["base_url"]).strip().rstrip("/")
        if (override.get("model") or "").strip():
            cfg["model"] = str(override["model"]).strip()
        if (override.get("api_style") or "").strip():
            cfg["api_style"] = str(override["api_style"]).strip().lower()
        if "reasoning_effort" in override:
            cfg["reasoning_effort"] = str(override.get("reasoning_effort") or "").strip().lower()
    return cfg


def has_llm(override: dict | None = None) -> bool:
    cfg = llm_settings(override)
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
    if cfg["api_key"] and (cfg["api_style"] == "responses" or "openai.com" in cfg["base_url"] or not cfg["dashscope_key"]):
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


def _collect_citations_from_response(obj: dict, cited: dict[str, str]) -> None:
    if not isinstance(obj, dict):
        return
    for block in obj.get("output") or []:
        if not isinstance(block, dict):
            continue
        for content in block.get("content") or []:
            if not isinstance(content, dict):
                continue
            for ann in content.get("annotations") or []:
                if isinstance(ann, dict) and ann.get("url"):
                    u = str(ann["url"]).strip()
                    if _allowed_url(u):
                        cited[u] = str(ann.get("title") or "").strip()


async def _call_openai_responses_stream(
    client: httpx.AsyncClient,
    cfg: dict,
    instructions: str,
    user_content: str | list[dict],
    tools: list[dict] | None = None,
    timeout: float = 55,
) -> tuple[str, dict[str, str]]:
    """Call OpenAI-compatible /v1/responses using SSE streaming (supports text & multimodal input_image)."""
    body: dict = {
        "model": cfg["model"],
        "instructions": instructions,
        "input": [{"role": "user", "content": user_content}],
        "stream": True,
    }
    if cfg.get("reasoning_effort") in ("minimal", "low", "medium", "high"):
        body["reasoning"] = {"effort": cfg["reasoning_effort"]}
    if tools:
        body["tools"] = tools

    deltas: list[str] = []
    done_texts: list[str] = []
    cited: dict[str, str] = {}

    async with client.stream(
        "POST",
        f"{cfg['base_url']}/responses",
        headers={"Authorization": f"Bearer {cfg['api_key']}"},
        json=body,
        timeout=timeout,
    ) as r:
        r.raise_for_status()
        ctype = (r.headers.get("content-type") or "").lower()
        if "text/event-stream" not in ctype:
            raw = await r.aread()
            payload = json.loads(raw.decode("utf-8", errors="ignore"))
            _collect_citations_from_response(payload, cited)
            text = payload.get("output_text") or ""
            if not text:
                for block in payload.get("output") or []:
                    for c in (block.get("content") or []) if isinstance(block, dict) else []:
                        if isinstance(c, dict) and c.get("text"):
                            done_texts.append(str(c["text"]))
                text = "\n".join(done_texts)
            return text, cited

        async for raw_line in r.aiter_lines():
            line = raw_line.strip()
            if not line.startswith("data:"):
                continue
            data_s = line[5:].strip()
            if not data_s or data_s == "[DONE]":
                continue
            try:
                ev = json.loads(data_s)
            except ValueError:
                continue
            etype = ev.get("type") or ""
            if etype == "response.output_text.delta" and ev.get("delta"):
                deltas.append(str(ev["delta"]))
            elif etype == "response.output_text.done" and ev.get("text"):
                done_texts.append(str(ev["text"]))
            elif etype == "response.output_text.annotation.added":
                ann = ev.get("annotation") if isinstance(ev.get("annotation"), dict) else ev
                u = str(ann.get("url") or "").strip()
                if u and _allowed_url(u):
                    cited[u] = str(ann.get("title") or "").strip()
            elif etype == "response.output_item.done":
                item_obj = ev.get("item")
                if isinstance(item_obj, dict):
                    _collect_citations_from_response({"output": [item_obj]}, cited)
            elif etype == "response.completed":
                resp_obj = ev.get("response")
                if isinstance(resp_obj, dict):
                    _collect_citations_from_response(resp_obj, cited)

    text = "".join(deltas).strip() or "\n".join(done_texts).strip()
    return text, cited


async def _call_openai_chat(
    client: httpx.AsyncClient,
    cfg: dict,
    system_prompt: str,
    user_content: str | list[dict],
    timeout: float = 35,
) -> str:
    if isinstance(user_content, list):
        chat_content = []
        for part in user_content:
            if part.get("type") == "input_text":
                chat_content.append({"type": "text", "text": part.get("text", "")})
            elif part.get("type") == "input_image":
                chat_content.append({"type": "image_url", "image_url": {"url": part.get("image_url", ""), "detail": "low"}})
        msg_content: str | list[dict] = chat_content
    else:
        msg_content = user_content

    r = await client.post(
        f"{cfg['base_url']}/chat/completions",
        headers={"Authorization": f"Bearer {cfg['api_key']}"},
        json={
            "model": cfg["model"],
            "temperature": 0.3,
            "max_tokens": 1800,
            "messages": [
                {"role": "system", "content": system_prompt},
                {"role": "user", "content": msg_content},
            ],
        },
        timeout=timeout,
    )
    r.raise_for_status()
    return r.json()["choices"][0]["message"]["content"]


async def summarize_item(client: httpx.AsyncClient, item: dict) -> dict | None:
    """Use OpenAI-compatible LLM (Responses or Chat) or DashScope to produce topic/style/reason."""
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
        content = ""
        if cfg["api_key"]:
            style = cfg["api_style"]
            if style == "responses":
                content, _ = await _call_openai_responses_stream(
                    client, cfg, system_prompt, user_payload, timeout=40
                )
            elif style == "chat":
                content = await _call_openai_chat(client, cfg, system_prompt, user_payload)
            else:
                try:
                    content = await _call_openai_chat(client, cfg, system_prompt, user_payload)
                except httpx.HTTPError:
                    content, _ = await _call_openai_responses_stream(
                        client, cfg, system_prompt, user_payload, timeout=40
                    )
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


def _parse_openai_search_rows(text: str, cited: dict[str, str]) -> list[dict]:
    rows = _extract_json_array(text)
    results: list[dict] = []
    seen: set[str] = set()
    for rec in rows:
        if not isinstance(rec, dict):
            continue
        url = str(rec.get("url") or "").strip()
        if not _allowed_url(url) or url in seen:
            continue
        if cited and url not in cited:
            matched = next((cu for cu in cited if cu.rstrip("/") == url.rstrip("/")), "")
            if matched:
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
    last_err: Exception | None = None
    for tool_type in ("web_search", "web_search_preview"):
        try:
            text, cited = await _call_openai_responses_stream(
                client, cfg, instructions, user_input,
                tools=[{"type": tool_type}], timeout=55,
            )
            return _parse_openai_search_rows(text, cited)
        except (httpx.HTTPError, ValueError, KeyError, IndexError, TypeError) as error:
            last_err = error
            continue
    raise HTTPException(502, "联网服务未返回可用结果，可改用订阅搜索") from last_err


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


async def curate_candidates(
    client: httpx.AsyncClient,
    items: list[dict],
    prefs: dict,
    llm_override: dict | None = None,
    media_dir: Path | None = None,
    use_vision: bool = True,
) -> list[dict]:
    """Batch holistic curation via Astra (text + optional 2x2 internal video keyframe contact sheets)."""
    cfg = llm_settings(llm_override)
    if not items or (not cfg["api_key"] and not cfg["dashscope_key"]):
        return []

    instructions = (
        "你是孤岛 Island 的内容总编，负责把原始候选池精筛进高质量推荐库。"
        "结合用户偏好（想看、感兴趣的话题、希望少看/避开的内容），以及每条作品的标题、作者、简介、时长、互动数据，"
        "如果附带了该作品的 2x2 视频内部关键帧画面图，请结合真实画面质量一起判断："
        "严格识别并淘汰封面党、廉价营销号录屏/AI 混剪、纯带货口播广告、贩卖焦虑、标题党和低质水视频；"
        "优先保留真实实拍、清晰实操演示、高质量制作、一手经验、深度拆解或生活美学的作品。"
        "只返回一个 JSON 数组，数组中每条对应输入的一条候选，包含字段："
        "url（原样返回）、verdict（\"keep\" 或 \"drop\"）、score（1到10的数字质量分）、"
        "topic（2到6字精炼话题）、style（4到8字内容形式）、"
        "reason（若 keep，写一句40到85字真实克制的中文推荐导语，可提及真实画面特点，不虚构未提及内容）、"
        "reject_reason（若 drop，用15字内说明淘汰原因）。"
    )
    compact = []
    image_parts: list[tuple[str, str, str]] = []
    batch = items[:10 if use_vision else 15]
    for idx, it in enumerate(batch):
        extra = it.get("extra") if isinstance(it.get("extra"), dict) else {}
        ref = ""
        if use_vision and media_dir and cfg["api_key"]:
            b64_uri = build_contact_sheet_b64(media_dir, it.get("images"), it.get("cover", ""))
            if b64_uri:
                ref = f"图{idx + 1}"
                image_parts.append((ref, it.get("url", ""), b64_uri))
        compact.append({
            "url": it.get("url", ""),
            "title": (it.get("title") or "")[:160],
            "author": (it.get("author") or "")[:60],
            "origin": it.get("origin") or "rss",
            "raw_topic": (it.get("topic") or "")[:24],
            "duration_sec": int(it.get("duration") or 0),
            "description": (it.get("description") or it.get("reason") or "")[:450],
            "stat": extra.get("stat") or {},
            **({"frame_image": ref} if ref else {}),
        })

    text_payload = json.dumps({"user_preferences": prefs, "candidates": compact}, ensure_ascii=False)
    mm_content: str | list[dict] = text_payload
    if image_parts:
        parts: list[dict] = [{"type": "input_text", "text": text_payload}]
        for ref, u, data_uri in image_parts:
            parts.append({"type": "input_text", "text": f"{ref} 为 {u} 的视频内部关键帧 2x2 拼图："})
            parts.append({"type": "input_image", "image_url": data_uri})
        mm_content = parts

    async def invoke(user_body: str | list[dict]) -> str:
        if cfg["api_key"]:
            if cfg["api_style"] == "chat":
                return await _call_openai_chat(client, cfg, instructions, user_body, timeout=70)
            try:
                out, _ = await _call_openai_responses_stream(
                    client, cfg, instructions, user_body, timeout=75
                )
                return out
            except httpx.HTTPError:
                return await _call_openai_chat(client, cfg, instructions, user_body, timeout=70)
        r = await client.post(
            DASHSCOPE_ENDPOINT,
            headers={"Authorization": f"Bearer {cfg['dashscope_key']}"},
            json={
                "model": "qwen-flash",
                "input": {
                    "messages": [
                        {"role": "system", "content": instructions},
                        {"role": "user", "content": text_payload},
                    ]
                },
                "parameters": {
                    "enable_search": False,
                    "enable_thinking": False,
                    "result_format": "message",
                    "max_tokens": 2400,
                },
            },
            timeout=60,
        )
        r.raise_for_status()
        return r.json()["output"]["choices"][0]["message"]["content"]

    try:
        try:
            content = await invoke(mm_content)
        except httpx.HTTPError:
            # Graceful downgrade to text-only if a custom model does not accept vision inputs.
            if image_parts:
                logging.warning("Multimodal curation failed; falling back to text-only")
                content = await invoke(text_payload)
            else:
                raise

        rows = _extract_json_array(content)
        valid_urls = {it.get("url") for it in batch}
        results = []
        for rec in rows:
            if not isinstance(rec, dict):
                continue
            url = str(rec.get("url") or "").strip()
            if url not in valid_urls:
                continue
            try:
                score = float(rec.get("score") or 0)
            except (ValueError, TypeError):
                score = 0.0
            results.append({
                "url": url,
                "verdict": str(rec.get("verdict") or "drop").strip().lower(),
                "score": score,
                "topic": str(rec.get("topic") or "").strip()[:22],
                "style": str(rec.get("style") or "").strip()[:20],
                "reason": str(rec.get("reason") or "").strip()[:220],
                "reject_reason": str(rec.get("reject_reason") or "").strip()[:120],
            })
        return results
    except (httpx.HTTPError, ValueError, KeyError, IndexError, TypeError) as exc:
        logging.warning("Astra curation batch failed: %s", type(exc).__name__)
        return []


async def analyze_watch_history(
    client: httpx.AsyncClient,
    entries: list[dict],
    llm_override: dict | None = None,
) -> dict:
    """Analyze pasted Bilibili/YouTube watch history titles and produce structured user preferences."""
    cfg = llm_settings(llm_override)
    if not cfg["api_key"] and not cfg["dashscope_key"]:
        raise HTTPException(400, "服务器未配置 LLM，无法分析观看历史")

    instructions = (
        "你是孤岛 Island 的个性化内容顾问。用户提供了一批自己近期在 B 站或 YouTube 看过的视频标题与创作者名单。"
        "请基于这些真实记录做克制、敏锐的兴趣画像分析，不要编造没出现过的兴趣。"
        "只返回一个 JSON 对象，包含以下字段："
        "summary（2到3句精准中文画像点评，总结用户的核心兴趣与偏好的内容节奏/讲法），"
        "interests（4到8个简短中文话题标签数组，每个2到6字，适合做推荐筛选），"
        "wish（一段60到140字的「我想看什么」自然语言规则，可直接写入孤岛偏好），"
        "avoid（3到6个建议「希望少看」的内容类型标签，如贩卖焦虑、标题党、营销软文等），"
        "top_authors（最多6个在历史中高频出现或具代表性的创作者名称数组）。"
    )
    compact = [
        {
            "title": str(e.get("title") or "")[:100],
            "author": str(e.get("author") or "")[:40],
            "platform": str(e.get("platform") or "")[:16],
        }
        for e in entries[:80]
        if (e.get("title") or "").strip()
    ]
    user_payload = json.dumps({"count": len(compact), "history": compact}, ensure_ascii=False)

    try:
        if cfg["api_key"]:
            if cfg["api_style"] == "chat":
                content = await _call_openai_chat(client, cfg, instructions, user_payload, timeout=45)
            else:
                try:
                    content, _ = await _call_openai_responses_stream(
                        client, cfg, instructions, user_payload, timeout=50
                    )
                except httpx.HTTPError:
                    content = await _call_openai_chat(client, cfg, instructions, user_payload, timeout=45)
        else:
            r = await client.post(
                DASHSCOPE_ENDPOINT,
                headers={"Authorization": f"Bearer {cfg['dashscope_key']}"},
                json={
                    "model": "qwen-flash",
                    "input": {
                        "messages": [
                            {"role": "system", "content": instructions},
                            {"role": "user", "content": user_payload},
                        ]
                    },
                    "parameters": {
                        "enable_search": False,
                        "enable_thinking": False,
                        "result_format": "message",
                        "max_tokens": 900,
                    },
                },
                timeout=45,
            )
            r.raise_for_status()
            content = r.json()["output"]["choices"][0]["message"]["content"]

        parsed = _extract_json_object(content)
        if not parsed:
            raise HTTPException(502, "模型未能返回规范的画像 JSON，请重试")
        return {
            "summary": str(parsed.get("summary") or "").strip()[:400],
            "interests": [str(x).strip()[:20] for x in (parsed.get("interests") or []) if str(x).strip()][:10],
            "wish": str(parsed.get("wish") or "").strip()[:420],
            "avoid": [str(x).strip()[:20] for x in (parsed.get("avoid") or []) if str(x).strip()][:10],
            "top_authors": [str(x).strip()[:40] for x in (parsed.get("top_authors") or []) if str(x).strip()][:8],
            "analyzed_count": len(compact),
        }
    except HTTPException:
        raise
    except (httpx.HTTPError, ValueError, KeyError, IndexError, TypeError) as exc:
        raise HTTPException(502, "观看历史分析暂时失败，请稍后重试") from exc


async def web_search(client: httpx.AsyncClient, query: str, topics: list[str]) -> list[dict]:
    cfg = llm_settings()
    provider = web_provider()
    if provider == "openai":
        return await _web_search_openai(client, cfg, query, topics)
    if provider == "dashscope":
        return await _web_search_dashscope(client, cfg["dashscope_key"], query, topics)
    raise HTTPException(400, "服务器未配置联网搜索")

import json
import re
from urllib.parse import urlsplit

from catalog import make_item

import httpx
from fastapi import HTTPException

ENDPOINT = "https://dashscope.aliyuncs.com/api/v1/services/aigc/text-generation/generation"
WEB_SITES = ("bilibili.com", "youtube.com", "sspai.com", "zhihu.com", "ruanyifeng.com", "github.com")


def extract(output):
    sources = output["search_info"]["search_results"]
    by_id = {str(x["index"]): x for x in sources}
    answer = output["choices"][0]["message"]["content"]
    rows = json.loads(answer[answer.index("["):answer.rindex("]")+1])
    results = []
    for rec in rows:
        ref = re.search(r"\d+", str(rec.get("ref")))
        hit = by_id.get(ref.group()) if ref else None
        if not hit or not hit.get("title"):
            continue
        url = hit["url"]
        parsed = urlsplit(url)
        host = parsed.hostname or ""
        if parsed.scheme not in ("http", "https") or not any(
                host == site or host.endswith("." + site) for site in WEB_SITES):
            continue
        item = make_item(url, hit["title"], str(rec.get("reason") or ""),
                         origin="web", topic=str(rec.get("topic") or "")[:22],
                         style=str(rec.get("style") or "作品")[:16])
        if item:
            results.append(item)
    return results[:12]


async def web_search(client, key, query, topics):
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
        r = await client.post(ENDPOINT, headers={"Authorization": "Bearer "+key},
                              json=body, timeout=55)
        r.raise_for_status()
        return extract(r.json()["output"])
    except (httpx.HTTPError, ValueError, KeyError, IndexError, TypeError, AttributeError) as error:
        raise HTTPException(502, "联网服务未返回可用结果，可改用订阅搜索") from error

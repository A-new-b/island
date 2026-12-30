# 孤岛 Island · 后端采集、素材补全与 LLM 架构方案

[返回构建与自托管指南](development.md) · [返回需求文档](requirements.md)

本文档说明自托管后端的内容获取、B 站简介与多图素材补全、本地媒体缓存，以及 OpenAI 兼容 LLM 接入的整体流程与设计取舍。

## 1. 为什么采用“三层解耦”架构

孤岛的核心体验是：**在孤岛看清内容再决定，跳回原 App 消费，看完回到孤岛**。

如果只依赖单一联网搜索接口（如阿里云百炼 `enable_search`）：
- 搜索索引通常只提供 `title`、`url` 和极短摘要，**无法稳定获取视频完整简介、真实封面图或内容预览帧**；
- 强绑定单一模型服务商，无法自由切换 GPT、DeepSeek 或本地模型。

而如果从零编写全站通用爬虫（高频扫描知乎/B 站搜索页）：
- 单机 IP 极易触发风控与验证码，长期维护成本远高于产品收益。

因此后端采用 **发现层 → 轻量素材补全层 → LLM 加工层** 三层解耦设计：

```mermaid
flowchart TD
    subgraph S1["① 发现层（拿到候选链接 / BV 号）"]
        A1["RSS / Atom 订阅源（含 RSSHub）"]
        A2["种子列表 / 管理接口导入（ISLAND_SEEDS / POST /v1/ingest）"]
        A3["按需联网探索（OpenAI web_search / 百炼搜索）"]
    end

    subgraph S2["② 轻量素材补全层（低频串行 + 永久缓存）"]
        B1["B 站视频：公开 view 接口拉完整简介、UP 主、时长、封面"]
        B2["B 站视频：videoshot 雪碧图接口裁出 3~4 张关键帧（无需下视频）"]
        B3["图文 / 博客：提取 og:image、正文摘要与代表配图"]
        B4["Pillow 压缩转存 WebP 至 /data/media（同源输出，避开防盗链 403）"]
    end

    subgraph S3["③ LLM 离线加工层（OpenAI 兼容接口）"]
        C1["读取标题 + 完整简介 + UP 主，生成克制的中文导语、话题与风格标签"]
        C2["未配置 Key 或接口异常时自动降级为清洗后的原站简介"]
    end

    S1 --> S2 --> S3 --> DB["SQLite 内容库（items + usage）"]
    DB --> API["FastAPI：/v1/items · /v1/search · /v1/discover · /media/*"]
    API --> UI["Web / Android / 桌面端瀑布流与详情预览"]
```

## 2. 各层职责与风控边界

### ① 发现层（Discovery）
- **订阅源（`ISLAND_FEEDS`）**：支持少数派、阮一峰博客、YouTube 频道官方 Atom Feed，以及自建 RSSHub 转换的 B 站 UP 主/分区订阅。
- **种子与手动入库（`ISLAND_SEEDS` / `POST /v1/ingest`）**：可直接输入 `BV` 号、B 站视频链接或图文链接，按需入库。
- **按需联网搜索（可选）**：当用户在前端勾选「同时联网搜索」时触发，搜出新的 B 站视频链接后会在后台低频补齐简介与预览图。

### ② 轻量素材补全层（Enrichment & Media Cache）
只针对已选中的少量候选链接做单条元数据补全，不扫描平台全站搜索页：
1. **B 站视频（`backend/enrich.py`）**
   - 元数据：请求 `https://api.bilibili.com/x/web-interface/view?bvid=<BV>`，获取标题、完整简介（`desc`）、UP 主、时长、分区与封面图地址；接口异常时回退解析页面 `og:*` 元标签。
   - 预览关键帧：请求 `https://api.bilibili.com/x/player/videoshot?bvid=<BV>&index=1`，下载进度条预览雪碧图（几十 KB），按时间均匀避开片头片尾（约 15%、38%、62%、85%）裁出最多 **4 张** 预览帧，无需下载视频流或调用 ffmpeg。
2. **图文与文章页面**
   - 请求目标网页（限 2 MB），提取 `og:title`、`og:description`、`og:image` 及正文前几张代表图。
3. **本地媒体缓存（`backend/media.py`）**
   - 带规范 `User-Agent` 与 `Referer` 下载图片，使用 Pillow 等比缩放（封面最大宽 720px，预览帧最大宽 480px）并转为 WebP 保存到 `ISLAND_MEDIA_DIR`（Docker 中持久化在 `/data/media`）。
   - 由后端 `/media/<filename>` 同源提供给前端，彻底规避外链图床防盗链（403）和第三方追踪。
4. **礼貌抓取与降级原则**
   - 单进程串行补全，批量入库每条之间间隔 `ISLAND_ENRICH_DELAY` 秒（默认 `2.5` 秒）。
   - 同一 URL 补全成功后永久写入 SQLite，不再重复抓取（除非显式传 `force=true`）。
   - 任意步骤失败均逐级降级：**完整多图 → 仅封面 → 仅文字 + 前端主题配图**，不影响主服务可用性。

### ③ LLM 加工与检索层（`backend/search.py`）
统一采用 **OpenAI 兼容协议**，兼顾 GPT、第三方中转、DeepSeek、本地 Ollama 以及原有的阿里云百炼：
- **离线入库加工（`POST {LLM_BASE_URL}/chat/completions`）**
  - 仅在新内容入库时调用一次，根据「标题 + 完整简介 + UP 主 + 原分区」输出结构化 JSON：`topic`（短话题）、`style`（内容形式）、`reason`（一句话克制导语）。
  - 用户刷瀑布流与搜索本地库时 **0 次模型调用、毫秒级响应**。
- **在线联网搜索（可选）**
  - `LLM_WEB_SEARCH=openai`（或 `auto` 且使用 OpenAI 官方地址）：调用 OpenAI Responses API（`/responses` + `web_search_preview`）在指定站点内检索。
  - `LLM_WEB_SEARCH=dashscope`（或仅配置 `DASHSCOPE_API_KEY`）：继续兼容阿里云百炼北京地域 `qwen-flash` 联网搜索。
  - 所有联网返回链接均经过白名单域名校验，避免模型编造链接。

## 3. SQLite 数据结构

表 `items`（自动兼容并平滑迁移旧版表结构）：

| 字段 | 类型 | 说明 |
| --- | --- | --- |
| `url` | `TEXT PRIMARY KEY` | 规范化原站链接（B 站统一为 `https://www.bilibili.com/video/BV.../`） |
| `title` | `TEXT` | 作品标题 |
| `summary` | `TEXT` | 卡片展示的简短导语 / AI 推荐理由 |
| `description` | `TEXT` | 原站完整简介或文章摘录 |
| `published` | `TEXT` | ISO 8601 发布时间 |
| `source` | `TEXT` | 所属订阅源或导入来源标记（`seed` / `ingest` / `web` / feed URL） |
| `origin` | `TEXT` | 来源类型（`bilibili` / `rss` / `web`） |
| `topic` | `TEXT` | 话题标签 |
| `style` | `TEXT` | 内容形式标签（如实拍记录、操作教程、订阅文章） |
| `author` | `TEXT` | 作者 / UP 主 |
| `duration` | `INTEGER` | 视频时长（秒，图文为 0） |
| `cover` | `TEXT` | 本地缓存封面路径（如 `/media/xxx_cover.webp`） |
| `images` | `TEXT` | JSON 数组，本地缓存的多张预览图路径 |
| `enriched_at` | `TEXT` | 完成素材补全的时间（为空表示尚未补全） |
| `ai_processed` | `INTEGER` | 是否已完成 LLM 导语加工（`0` / `1`） |
| `extra` | `TEXT` | JSON 扩展字段，保留各平台异构元数据（如 B 站 `bvid`/`aid`/`mid`/`stat` 互动数据/`pages` 分 P/`dynamic`） |

> 存储选型说明：图片实体统一落盘在 `/data/media/` 而非入库；半结构化异构元数据放入 SQLite 的 `extra` JSON 列，兼顾零运维成本与文档灵活性。所有数据读写均收口在 `backend/storage.py`，未来如需多机并发写或大规模向量检索，可平滑替换为 PostgreSQL（`JSONB` + `pgvector`）或 MongoDB。

## 4. 新增与扩展 API

除原有 `/health`、`/v1/capabilities`、`/v1/usage`、`/v1/search`、`/v1/discover` 外：

- **`GET /v1/items?limit=48`**（需 Bearer 令牌）
  - 返回后端 SQLite 中已沉淀的最新作品列表（含 `cover`、`images`、`description`、`author`、`duration`），前端连接服务后可直接加载真实封面与简介。
- **`POST /v1/ingest`**（需 Bearer 令牌）
  - 请求体：`{"urls": ["BV1ncLw6LEiD", "https://www.bilibili.com/video/BV1aL41187Ah/"], "enrich_ai": true, "force": false}`
  - 串行低频抓取简介、封面与预览帧，调用 LLM 生成导语并落库，返回本次入库结果。
- **`GET /media/{filename}`**（静态资源）
  - 提供本地缓存的 WebP 封面与预览帧。

## 5. 环境变量一览

| 变量 | 必填 | 默认值 | 说明 |
| --- | --- | --- | --- |
| `ISLAND_TOKENS` | 是 | 无 | 客户端访问令牌，逗号分隔 |
| `ISLAND_FEEDS` | 否 | `https://sspai.com/feed` | RSS/Atom 订阅列表，逗号分隔 |
| `ISLAND_SEEDS` | 否 | 空 | 启动后自动低频补全入库的初始 BV 号或链接，逗号分隔 |
| `ISLAND_DB` | 否 | `island.db`（Docker 为 `/data/island.db`） | SQLite 数据库路径 |
| `ISLAND_MEDIA_DIR` | 否 | `media`（Docker 为 `/data/media`） | 本地图片缓存目录 |
| `ISLAND_INTERVAL` | 否 | `3600` | RSS 定时刷新间隔（秒，最低 900） |
| `ISLAND_ENRICH_DELAY` | 否 | `2.5` | 批量补全单条链接间的礼貌间隔（秒） |
| `ISLAND_DAILY_LIMIT` | 否 | `30` | 每个令牌每日 UTC 联网搜索次数上限 |
| `LLM_API_KEY` | 否 | 空 | OpenAI / GPT 或兼容接口 API Key（也兼容读取 `OPENAI_API_KEY`） |
| `LLM_BASE_URL` | 否 | `https://api.openai.com/v1` | OpenAI 兼容接口地址（可填中转站、DeepSeek、Ollama 等） |
| `LLM_MODEL` | 否 | `gpt-4o-mini` | 加工与搜索所使用的模型名 |
| `LLM_WEB_SEARCH` | 否 | `auto` | 联网搜索模式：`auto` / `openai` / `dashscope` / `off` |
| `DASHSCOPE_API_KEY` | 否 | 空 | 可选，阿里云百炼北京地域 Key（向后兼容） |
| `ISLAND_ORIGINS` | 否 | `http://localhost:4173,http://127.0.0.1:4173` | 独立部署 Web 前端允许的跨域来源 |

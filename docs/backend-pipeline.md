# 孤岛 Island · 后端采集、双库精筛与账号同步架构（v0.5）

[返回构建与自托管指南](development.md) · [返回需求文档](requirements.md)

本文档说明孤岛自托管后端的完整工作流：**高播放量定时采集 + 联网粗筛入原始库 → `gpt-6.3-astra (low)` 整体精筛入精选库 → 账号登录与偏好同步 → 刷新轮换**。

## 1. 整体架构（双库 + 精筛解耦）

```mermaid
flowchart TD
    subgraph S1["① 定时采集与粗筛入口"]
        A1["每 30 分钟高播爬虫：B 站热门高播放视频（>= 最低播放阈值）"]
        A2["RSS / Atom 订阅源（少数派、阮一峰博客、RSSHub 等）"]
        A3["联网搜索粗筛（百炼 / OpenAI web_search 搜回结果全量留存）"]
        A4["种子 / 手动导入（ISLAND_SEEDS / POST /v1/ingest）"]
    end

    subgraph S2["② 轻量素材补全与本地媒体缓存"]
        B1["补全完整简介、UP 主、时长、播放/点赞/收藏等 extra 统计"]
        B2["B 站 videoshot 雪碧图裁出 4 张预览帧（无需下载视频）"]
        B3["Pillow 压成 WebP 存入 ./data/media（同源输出，避开防盗链）"]
    end

    subgraph DB1["库 1：原始候选库（raw_items）"]
        R1["保留所有抓取与搜索到的候选内容（pending / approved / dropped）"]
    end

    subgraph S3["③ Astra 精筛过滤层（gpt-6.3-astra · low）"]
        C1["结合标题、完整简介、互动比与用户云端偏好（想看 / 避开）整体把关"]
        C2["判定 keep / drop、打 1-10 质量分、生成话题/风格/中文导语"]
    end

    subgraph DB2["库 2：精选推荐库（curated_items）"]
        K1["仅存放通过 Astra 精筛的高质量内容（附质量分与推荐理由）"]
    end

    subgraph AUTH["④ 账号体系与刷新分发"]
        U1["注册 / 登录（scrypt 密码哈希 + 多端 Session）"]
        U2["云端偏好同步（关注话题、想看、少看、收藏、值得看、已看记录）"]
        U3["GET /v1/feed?refresh=1：优先未看高分精选，每次刷新轮换新内容"]
    end

    S1 --> S2 --> DB1 --> S3 --> DB2 --> U3
    U2 -.提供偏好与避开规则.-> S3
    U1 --> U2 --> U3
```

## 2. 两套库的设计与职责

所有数据存储在宿主机共享目录 `./data/`（Docker 通过 `./data:/data` 挂载，本机与容器完全共享同一个 `island.db` 和 `media/`）：

1. **库 1：`raw_items`（原始候选库）**
   - 所有渠道拿到的候选都会先落入 `raw_items` 永久留存（包含定时高播爬虫、RSS、百炼/GPT 联网搜索结果、手动导入）：
   - 记录状态 `review_status`：`pending`（待 Astra 评审）、`approved`（已通过进精选库）、`dropped`（已被 Astra 淘汰，记录 `reject_reason` 便于追溯且不再重复抓/评审）。
   - 保存完整 `description`、`cover`、`images`（4 张预览帧）、`author`、`duration`、`extra`（B 站 `bvid`/`aid`/`stat` 互动数据/`pages` 分 P 等）。
2. **库 2：`curated_items`（精选推荐库）**
   - 仅收录通过 `gpt-6.3-astra (low)` 整体过滤的作品；
   - 包含 `quality_score`（1–10 质量分）、精炼 `topic`、`style`、`reason`（克制真实的中文推荐导语）、`curated_at`（入精选库时间）；
   - 前端默认只从精选库取内容展示，用户也可以在状态栏看到两套库的实时数量（如“精选 28 条 · 原始候选 64 条 · 已过滤 21 条”）。

## 3. 双轨粗筛采集 + 本地召回 + 水位线异步多模态精筛

- **① 双轨入库（零模型消耗，参数均可在 `/admin.html` 实时调整）**：
  - **近期爬虫（低门槛，默认每 30 分钟）**：拉取 B 站全站热门 + 勾选分区 3 日榜，默认门槛 **播放量 ≥ 1000、时长 ≥ 60s、点赞率 ≥ 1.5%**，专门捕获新鲜小众潜力视频；
  - **历史经典补全器（高门槛，默认每 10 分钟快补全）**：独立循环，拉取 B 站 **入站必刷（`popular/precious`）+ 已有高质视频的相关视频图谱回溯（`archive/related`，覆盖 2019–2026）+ 分区 7 日榜**，默认采用更严格的 **播放量 ≥ 50000、时长 ≥ 120s、点赞率 ≥ 3.0%**，严选经得起时间检验的老作品；
  - 合格作品由轻量补全器抓取完整简介、封面图、**4 张 `videoshot` 视频内部关键帧**与 `extra.stat`（播放/点赞/投币/收藏/分 P），全部写入共享原始库 `raw_items`。
- **② 出库体验优化（前台永远 < 100ms 秒换 + 后台水位线异步预精筛）**：
  - **「换一批」零等待**：`GET /v1/feed?refresh=1` 永远只读用户已精筛好的个人缓冲池 `user_curated`，50ms 内秒返，彻底消除点击刷新干等 25 秒的卡顿；
  - **1ms 本地召回初排**：触发后台补货时，先在本地按兴趣关键词、已点赞话题、收藏/投币含金量比、避开词惩罚快速筛出 **Top 8** 高潜力候选；
  - **水位线异步多模态预精筛**：当用户的未看精选库存低于水位线（默认 15 条），或刚登录、刚改偏好、刚应用观看历史画像、以及定时爬虫新入库（仅针对 24 小时内活跃用户）时，后台静默把 Top 8 候选 + 2×2 内部关键帧拼图发给 **`gpt-6.3-astra (low)`**，筛完后前端弹出不打断阅读的「✨ Astra 刚为你筛好 X 条新推荐 · 点击载入」提示条。
- **观看历史一键冷启动画像（`POST /v1/profile/analyze`）**：
  - 前端「我的偏好 → 从观看历史一键生成偏好画像」提供透明的**纯只读控制台 JS**（仅读 B 站/YouTube 历史页已渲染的视频标题与 UP 主/频道名，绝不读取 Cookie 或凭据）；
  - 用户粘贴导出的 JSON（或纯标题列表）回来后，由 Astra 生成结构化的 `summary`、`interests`、`wish`、`avoid` 与高频创作者，一键同步写入云端偏好。

## 4. 账号登录、偏好同步与刷新机制

- **轻量账号体系**：
  - `users`（`id`, `username`, `password_hash`, `created_at`）：采用 Python 标准库 `hashlib.scrypt` 加随机盐哈希存储密码；
  - `sessions`（`token`, `user_id`, `created_at`, `last_used_at`）：登录后签发高熵随机令牌，刷新页面自动保持登录状态，支持多端同时登录与退出注销；
  - `user_state`（`user_id`, `state_json`, `updated_at`）：云端持久化 `interests`、`wish`、`avoid`、`less`、`saved`、`positive`、`blocked`、`seen`（已看记录），跨设备同步，且为 Astra 过滤提供真实的个性化偏好依据；
  - 保留原有 `ISLAND_TOKENS` 管理员静态令牌鉴权以兼容脚本与自动化调用。
- **显式刷新与轮换（`GET /v1/feed`）**：
  - 页面加载自动同步精选库，不再退回 15 条静态演示数据；
  - 点击顶部 **「刷新 / 换一批」** 时传递 `refresh=1`，后端结合用户 `seen` 记录优先推出最新入库和未看过的 Astra 高分作品，并对候选做可控轮换，同时返回两套库统计与刷新时间戳。

## 5. 主要 API 端点

- `GET /health`：健康检查与服务版本。
- `POST /v1/auth/register` / `POST /v1/auth/login` / `POST /v1/auth/logout` / `GET /v1/auth/me`：账号注册、登录、注销与会话校验。
- `GET /v1/user/state` / `PUT /v1/user/state`：拉取与保存用户云端偏好、收藏、反馈及已看记录。
- `GET /v1/capabilities`：服务能力、双库统计（`raw_count` / `curated_count` / `dropped_count` / `pending_count`）与额度。
- `GET /v1/feed?refresh=0|1&limit=24`：获取精选推荐流（支持换一批轮换与刷新状态）。
- `POST /v1/crawl`：手动触发一次高播爬虫 + Astra 精筛（不等待 30 分钟定时）。
- `POST /v1/search` / `POST /v1/discover`：本地精选库检索 + 可选联网搜索（搜索结果全量落入 `raw_items` 并异步补图精筛）。
- `POST /v1/ingest`：手动批量导入指定 BV 号或文章链接，补图并经 Astra 精筛入库。
- `GET /media/{filename}`：本地 WebP 封面与预览帧静态资源。

## 6. 关键环境变量

| 变量 | 默认值 | 说明 |
| --- | --- | --- |
| `ISLAND_TOKENS` | 必填（或用账号登录） | 管理员静态访问令牌，逗号分隔 |
| `ISLAND_ALLOW_REGISTER` | `true` | 是否开放新账号注册（首个账号注册完成后可改为 `false` 锁死公网注册） |
| `ISLAND_INVITE_CODE` | 空 | 可选，若设置则注册时需填写邀请码 |
| `ISLAND_CRAWL_INTERVAL` | `1800` | 高播放量爬虫定时周期（秒，默认 30 分钟） |
| `ISLAND_CRAWL_BATCH` | `8` | 每轮高播爬虫最多新抓取视频条数 |
| `ISLAND_MIN_VIEWS` | `50000` | 高播放量爬取门槛（默认 5 万播放） |
| `ISLAND_ENRICH_DELAY` | `2.5` | 单条详情补全间隔（秒） |
| `LLM_API_KEY` / `LLM_BASE_URL` / `LLM_MODEL` / `LLM_REASONING_EFFORT` | — | Astra 精筛模型配置（如 `gpt-6.3-astra` + `low`） |
| `LLM_API_STYLE` | `auto` | `responses` / `chat` / `auto` |
| `LLM_WEB_SEARCH` | `auto` | 联网搜索来源：`dashscope` / `openai` / `auto` / `off`（若填了百炼 Key 且设 `dashscope`，则百炼粗搜 + Astra 精筛） |
| `DASHSCOPE_API_KEY` | 空 | 可选，阿里云百炼北京地域 Key（用于粗筛联网搜索） |

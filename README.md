# <img src="frontend/assets/logo.svg" width="40" align="center" alt=""> 孤岛 Island

> 世界自有它的节奏，你也有你的。

我喜欢摄影，不代表我想天天被劝着换相机。我关心 AI 的进展，也不想每天被提醒「再不学就晚了」。

孤岛想做一个开源的跨平台推荐 App。你告诉它想看什么、想避开什么，AI 替你去不同平台找视频和图文。**在孤岛选内容，去原 App 看，看完回到孤岛。**

## 选择客户端

| 版本 | 适用场景 | 入口 |
| --- | --- | --- |
| v0.3 跨平台版 | 双栏选集、反馈排序，可连接自托管服务。Web、桌面端和 Android WebView 共用前端。 | [构建与自托管](docs/development.md) |
| V23 原生 Android 试用版 | 单列推荐、AI 伙伴、分档历史、AI 收藏夹、字幕翻译。 | [手机上手](project-memory/phases/android-v23/current-handoff.md) · [原生构建](android/README.md) |

两个 Android 客户端可同时安装，应用数据和设置各自保存在本机。已装 V23 的用户请继续使用同签名的 `app.island.plus` 更新。

## 在 v0.3 里，怎么决定看什么？

**打开就看。** 不用先选兴趣或填 Key。手机首页直接展示双栏选集，点心形表示「值得看」，下次本地排序就会多考虑类似作品。点「…」可收藏、查看推荐理由或调整推荐。

**用自己的话定规则。** 想主动寻找新内容，再使用自己的模型 API Key 或连接自建服务。比如：「最近想练街头摄影，多找些摄影师现场取景的过程。器材测评先不看。」

**让 AI 找作品。** 孤岛会按你的偏好，从 B 站、少数派、YouTube、知乎和阮一峰博客的公开内容中寻找作品。推荐卡片标明出处，也说清楚为什么值得看。比起刚发布的热门讨论，一篇几年前的实拍笔记也许更合适。

**看完一条，就能回来。** 点开感兴趣的卡片，直接去原 App 看视频或读文章。在支持悬浮窗的设备上，看完点一下小岛，回到刚才那张卡片，接着往下看。

**保留话题，换种讲法。** 如果一条视频又在劝你买镜头，你可以减少这类推荐，继续看摄影。偶尔点开一条热点，也不会自动变成长期兴趣。

## v0.3 · 在哪里使用

共用一套偏好、收藏和推荐逻辑，数据分别保存在各端，不自动同步。

- **Web**：在浏览器打开原文，返回原标签页继续看。
- **Android**：在「偏好 → 连接与设置」里开启悬浮窗并授权，点开作品后轻触小岛返回，拖动移位，长按收起。
- **桌面**：Windows 和 Linux 客户端通过系统打开链接，用置顶小窗回到原位置。
- **自托管**：用服务地址和令牌连接自己的 Island Server。可搜索订阅库，也能选择启用百炼联网搜索。独立模式无需部署后端。

[构建与自托管指南](docs/development.md) · [前端](frontend/) · [后端](backend/) · [Android WebView](android/mobile/) · [桌面](desktop/)

## Android 个人试用 · V23（0.1.22）

[上手与验证范围](project-memory/phases/android-v23/current-handoff.md) · [构建和功能入口](android/README.md) · [复测工具](android/qa/README.md)

新安装可以先走中文教程。点「收藏」可以搜索手动收藏夹、查看本档历史，或让 AI 按主题整理作品，再用自己的话找回原作。历史默认保留 30 天，已整理的 AI 收藏长期保留。自动整理需在各档案单独开启。

常用模型可选百炼、DeepSeek、OpenAI 官方或火雨。顶部「字幕」可预览双语、提取文字轨、添加 SRT / VTT 及导出。文字翻译和总结使用所选模型，语音识别及跨应用实时字幕需另有北京百炼凭据。安装包与图文教程在本机交付。仓库不存密钥和安装包。[V1 到 V23 逐版记录](project-memory/phases/android-v23/version-history.md)

V23 支持 B 站、小红书、微信公众号、YouTube、GitHub 和博客。它与 v0.3 共用前端目录中的本地配图，使用独立的原生界面与模型配置。

## v0.3 界面预览

[手机预览](previews/Island-mobile.jpg) · [桌面预览](previews/Island-desktop.jpg)

<img src="previews/Island-mobile.jpg" width="23%" alt="手机端发现页"> <img src="previews/Island-desktop.jpg" width="72%" alt="桌面端发现页">

[查看需求与整体框架 →](docs/requirements.md)

[Android 首版开发计划与验收标准 →](project-memory/phases/android-mvp/stage-01-preparation.md)

## 开发记录

V23 · [需求定稿](project-memory/phases/android-v23/stage-01-preparation.md) · [开发与复测](project-memory/phases/android-v23/stage-02-development.md) · [手机上手与交付](project-memory/phases/android-v23/current-handoff.md)

个人试用周 · [Stage 1 定稿](project-memory/phases/android-personal-pilot/stage-01-preparation.md) · [技术调研](project-memory/phases/android-personal-pilot/research.md) · [Stage 2 迭代](project-memory/phases/android-personal-pilot/stage-02-development.md) · [Stage 3 交付](project-memory/phases/android-personal-pilot/current-handoff.md)

历史基线 · [V1–V4 记录](project-memory/phases/android-mvp/current-handoff.md) · [Redmi 与六来源验收表](project-memory/phases/android-mvp/acceptance.md)

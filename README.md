# <img src="frontend/assets/logo.svg" width="40" align="center" alt=""> 孤岛 Island

> 世界自有它的节奏，你也有你的。

我喜欢摄影，不代表我想天天被劝着换相机。我关心 AI 的进展，也不想每天被提醒「再不学就晚了」。

孤岛想做一个开源的跨平台推荐 App。你告诉它想看什么、想避开什么，AI 替你去不同平台找视频和图文。**在孤岛选内容，去原 App 看，看完回到孤岛。**

## 在孤岛，怎么决定看什么？

**打开就看。** 不用先选兴趣或填 Key。手机首页直接展示双栏选集，点心形表示「值得看」，下次本地排序就会多考虑类似作品。点「…」可收藏、查看推荐理由或调整推荐。

**用自己的话定规则。** 想主动寻找新内容，再使用自己的模型 API Key 或连接自建服务。比如：「最近想练街头摄影，多找些摄影师现场取景的过程。器材测评先不看。」

**让 AI 找作品。** 孤岛会按你的偏好，从 B 站、少数派、YouTube、知乎、GitHub 和阮一峰博客的公开内容中寻找作品。推荐卡片标明出处，也说清楚为什么值得看。比起刚发布的热门讨论，一篇几年前的实拍笔记也许更合适。

**看完一条，就能回来。** 点开感兴趣的卡片，直接去原 App 看视频或读文章。在支持悬浮窗的设备上，看完点一下小岛，回到刚才那张卡片，接着往下看。

**保留话题，换种讲法。** 如果一条视频又在劝你买镜头，你可以减少这类推荐，继续看摄影。偶尔点开一条热点，也不会自动变成长期兴趣。

## v0.4 · 发现与找相似

从一条作品点「找相似」，先看本机结果，也能再查订阅库。主动搜索单独显示，关掉结果回到原来的位置。数据保存在各端，不自动同步。

- **Web**：在浏览器打开原文，返回原标签页继续看。
- **Android WebView**：v0.3 兼容外壳加载 v0.4 前端。在「偏好 → 连接与设置」里开启悬浮窗并授权，点开作品后轻触小岛返回，拖动移位，长按收起。
- **桌面**：Windows 和 Linux 客户端通过系统打开链接，点置顶窗的星号收藏原作，点「返回」继续浏览。
- **自托管**：连接 Island Server 即可加载订阅库，查看来源是否更新。可选择启用向量服务与百炼联网搜索。独立模式无需部署后端。

[构建与自托管指南](docs/development.md) · [前端](frontend/) · [后端](backend/) · [WebView](android/mobile/) · [桌面](desktop/)

## Android 原生试用版 V23

集成分支同时保留 [Kotlin / Compose 客户端](android/README.md)。它有独立的单列界面、模型设置、兴趣档案和 AI 收藏夹，尚未接入 v0.4 服务。V23 的播放器与字幕属于该试用版，不是 Web 或桌面版的功能。

原生版 `app.island.plus` 和 WebView 版 `app.island.mobile` 可并存，数据不互通。更新前请核对包名与签名。

[上手说明](project-memory/phases/android-v23/current-handoff.md) · [版本记录](project-memory/phases/android-v23/version-history.md) · [复测工具](android/qa/README.md)

## v0.4 界面预览

[手机预览](previews/Island-mobile.jpg) · [桌面预览](previews/Island-desktop.jpg)

<img src="previews/Island-mobile.jpg" width="23%" alt="手机端发现页"> <img src="previews/Island-desktop.jpg" width="72%" alt="桌面端发现页">

[查看需求与整体框架 →](docs/requirements.md)

**正在开发**

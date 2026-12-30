# 孤岛 Island

> 世界自有它的节奏，你也有你的。

我喜欢摄影，不代表我想天天被劝着换相机。我关心 AI 的进展，也不想每天被提醒「再不学就晚了」。

孤岛想做一个开源的跨平台推荐 App。你告诉它想看什么、想避开什么，AI 替你去不同平台找视频和图文。**在孤岛选内容，去原 App 看，看完回到孤岛。**

## 在孤岛，怎么决定看什么？

**用自己的话定规则。** 填入自己的模型 API Key，像和朋友聊天一样描述兴趣。比如：「最近想练街头摄影，多找些摄影师现场取景的过程。器材测评先不看。」

**让 AI 找作品。** Android 版按你的偏好查找 B 站、小红书、微信公众号、YouTube、GitHub 和博客上的公开作品。推荐卡片标明出处，也说明为什么值得看。比起刚发布的热门讨论，一篇几年前的实拍笔记也许更合适。

**看完一条，就能回来。** 点开感兴趣的卡片，直接去原 App 看视频或读文章。看完点一下孤岛悬浮窗，回到刚才那张卡片，接着往下看。

**保留话题，换种讲法。** 如果一条视频又在劝你买镜头，你可以减少这类推荐，继续看摄影。偶尔点开一条热点，也不会自动变成长期兴趣。

## Android 个人试用 · V23（0.1.22）

[上手与验证范围](project-memory/phases/android-v23/current-handoff.md) · [构建和功能入口](android/README.md) · [复测工具](android/qa/README.md)

新安装可以先走中文教程。点「收藏」可以搜索手动收藏夹、查看本档历史，或让 AI 按主题整理作品，再用自己的话找回原作。历史默认保留 30 天，已整理的 AI 收藏长期保留。自动整理需在各档案单独开启。

常用模型可选百炼、DeepSeek、OpenAI 官方或火雨。顶部「字幕」可预览双语、提取文字轨、添加 SRT / VTT 及导出。文字翻译和总结使用所选模型，语音识别及跨应用实时字幕需另有北京百炼凭据。安装包与图文教程在本机交付。仓库不存密钥和安装包。[V1 到 V23 逐版记录](project-memory/phases/android-v23/version-history.md)

## 网页原型

[手机预览](previews/Island-mobile.jpg) · [桌面预览](previews/Island-desktop.jpg)

<img src="previews/Island-mobile.jpg" width="23%" alt="手机端发现页"> <img src="previews/Island-desktop.jpg" width="72%" alt="桌面端发现页">

[查看需求与整体框架 →](docs/requirements.md)

[Android 首版开发计划与验收标准 →](project-memory/phases/android-mvp/stage-01-preparation.md)

## 开发记录

V23 · [需求定稿](project-memory/phases/android-v23/stage-01-preparation.md) · [开发与复测](project-memory/phases/android-v23/stage-02-development.md) · [手机上手与交付](project-memory/phases/android-v23/current-handoff.md)

个人试用周 · [Stage 1 定稿](project-memory/phases/android-personal-pilot/stage-01-preparation.md) · [技术调研](project-memory/phases/android-personal-pilot/research.md) · [Stage 2 迭代](project-memory/phases/android-personal-pilot/stage-02-development.md) · [Stage 3 交付](project-memory/phases/android-personal-pilot/current-handoff.md)

历史基线 · [V1–V4 记录](project-memory/phases/android-mvp/current-handoff.md) · [Redmi 与六来源验收表](project-memory/phases/android-mvp/acceptance.md)

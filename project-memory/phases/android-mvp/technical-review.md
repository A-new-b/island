# 孤岛 · 首版技术复核与复用取舍

2026-12-29　·　[回到开发计划](stage-01-preparation.md)　·　[原型实测](baseline-d7e4cd7.md)　·　[验收样例](acceptance.md)

## 复核改变了四个决定

1. **建议直接做原生 Android。** 最初只需给现有页面补悬浮窗，Kotlin + WebView 有明显复用价值。现在页面还要承载两套独立记录、连续追加、对话和角色主题。原型的 `app.js` 只有 264 行，核心是一个全局状态、整页重绘和每次六张的轮换。保留它做正式界面，需要同时维护网页消息协议、原生存储和恢复顺序。首版更适合用 Kotlin + Jetpack Compose + Room 维护一份状态，保留原网页、灯塔视觉、素材、交互措辞和回归样例。这个判断基于当前范围，尚无性能实测。
2. **真机返回和真实检索并行验证。** 只做好悬浮窗可能仍然找不到小红书和公众号原作。只做检索也不能证明能返回。先用两批固定内容测往返，同时验证百炼引用返回和六源命中。把两组证据放在一起，再投入完整界面与角色动效。
3. **连续列表与模型请求分开。** 排序、列表预取和恢复都只读本机。每次用户意图至多发起一次模型调用。缓存耗尽并满足触发条件时才补充。资料引用出错、返回空批、连续触底都不会触发无限调用。
4. **悬浮窗优先验证系统 API。** 首版只有一个小窗口。候选 FloatingX 3.0.0 的[源码许可](https://github.com/Petterpx/FloatingX/blob/3.0.0/LICENSE)标 MIT，[发布包 POM](https://repo.maven.apache.org/maven2/io/github/petterpx/floatingx-system/3.0.0/floatingx-system-3.0.0.pom)标 Apache-2.0。本次直接读取了这两个文件。先用 WindowManager 验证外跳和返回，若后续手势和位置维护复杂，再确认分发许可并比较引入收益。

## 哪些轮子值得用

| 环节 | 首版选择 | 备选与取舍 |
| --- | --- | --- |
| 页面与状态 | [Compose 单列列表](https://developer.android.com/develop/ui/compose/lists)按稳定 ID 渲染，[Room](https://developer.android.com/training/data-storage/room)持久化，参考 [Now in Android](https://github.com/android/nowinandroid) 和 [JetNews、Jetchat](https://github.com/android/compose-samples) 的列表与对话。 | 先用有限的本地批次。数据增长后可加 [Paging 3](https://developer.android.com/topic/libraries/architecture/paging/v3-network-db) 分页读库。不能把付费请求直接接到自动加载的 RemoteMediator。 |
| 网页复用 | 将当前网页作为验收参照。若以最快速度展示旧页面为唯一目的，可用 [WebViewAssetLoader](https://developer.android.com/develop/ui/views/layout/webapps/load-local-content)。 | 默认[新窗口行为](https://developer.android.com/develop/ui/views/layout/webapps/webview)和[保存显示状态的限制](https://developer.android.com/reference/android/webkit/WebView#saveState(android.os.Bundle))都要重做。[Capacitor](https://capacitorjs.com/docs/android/custom-code) 需要原生插件，暂时没有多端同步交付收益。 |
| 模型与图片 | 沿用百炼 DashScope HTTP。优先评估 [OkHttp 及 MockWebServer](https://github.com/square/okhttp) 做真实请求和模拟响应。先用原有主题配图。 | 若有可展示的真实封面，再评估 [Coil](https://github.com/coil-kt/coil) 缓存。公开 URL 不自动代表封面或正文可以重新分发。 |
| 角色与动效 | 参考 [AIRI](https://github.com/moeru-ai/airi) 的角色与模型分离、[Shijima](https://getshijima.app/) 的移动端互动。用[原生短动画](https://developer.android.com/develop/ui/views/animations/drawable-animation)配原创矢量或序列帧。 | 若美术需要复杂动作可用 [Lottie](https://github.com/airbnb/lottie-android)。[RikkaHub](https://github.com/rikkahub/rikkahub) 适合参考 Android 助手设置，其代码标 AGPL-3.0。首版不导入整套应用或第三方角色素材。 |
| 系统浮窗 | 原生[应用覆盖窗口](https://developer.android.com/reference/android/view/WindowManager.LayoutParams#TYPE_APPLICATION_OVERLAY)配拖动、吸边和关闭。 | [FloatingX](https://github.com/Petterpx/FloatingX/releases/tag/3.0.0) 有现成手势，待核实上述差异。[EasyFloat](https://github.com/princekin-f/EasyFloat) 仓库本次查看的最后推送在 2022 年。二者都不能代替 HyperOS 权限和回岛实测。 |
| 公开订阅 | 若某来源检索不足，已知作者或频道可先试 [RSS-Parser 6.2.0](https://github.com/prof18/RSS-Parser/tree/6.2.0)，其 [Android 发布包](https://repo.maven.apache.org/maven2/com/prof18/rssparser/rssparser-android/6.2.0/rssparser-android-6.2.0.pom) 标 Apache-2.0。 | [RSSHub](https://github.com/DIYgod/RSSHub) 是独立服务。[B 站搜索](https://github.com/DIYgod/RSSHub/blob/master/lib/routes/bilibili/vsearch.ts)、[小红书作者](https://github.com/DIYgod/RSSHub/blob/master/lib/routes/xiaohongshu/user.ts)、[微信栏目](https://github.com/DIYgod/RSSHub/blob/master/lib/routes/wechat/mp.ts)的范围和依赖各异。首版不依赖公共实例、额外账号或统一服务器。 |

以上均为选型建议。已检查公开文档、仓库与部分包元数据，尚未安装或验证组合兼容性。真正接入时核对所选版本、传递依赖、代码与素材许可。

## 六类来源怎么验收

建议沿用百炼 Qwen Flash 的 DashScope 联网检索。使用来源编号匹配真实返回的标题和链接，拒绝无对应来源的推荐。区分「混合推荐」与「指定来源」两种请求，避免一个动作默认并发六次。限定站点可能返回空结果，需要用真实样本测覆盖率。[百炼联网搜索参数](https://help.aliyun.com/zh/model-studio/web-search/)

| 来源 | 首版认可的内容 | 验证重点 |
| --- | --- | --- |
| B 站 | 具体视频、专栏或图文动态 | 首个端到端样例用视频。按作品 ID 去重，保留分集。验证能否从 HTTPS 进入详情。 |
| 小红书 | 可访问的具体笔记 | 保留打开所需的原始参数，区分登录提示、失效链接和详情页。官方列出的部分读笔记能力仍属内测，不能假定已有全站搜索权限。[开放范围](https://openaccount.xiaohongshu.com/docs/scope) |
| 微信公众号 | 具体公开文章 | 实测原文能否打开，微信内打开和浏览器打开分别记。公众号侧[消息列表](https://developers.weixin.qq.com/doc/subscription/api/public/api_freepublish_batchget.html)与[小程序跳转](https://developers.weixin.qq.com/miniprogram/dev/api/navigate/wx.openOfficialAccountArticle.html)都有各自的调用条件。 |
| YouTube | 视频详情、Shorts | 识别同一视频的短链和长链。记录网络是否可达。若搜索覆盖不足，另评估需配置凭证和配额的 [YouTube Data API](https://developers.google.com/youtube/v3/docs/search/list)。 |
| GitHub | 具体仓库、版本发布页、技术讨论 | 仓库主页可作为作品，用户主页和搜索列表排除。实测 GitHub App 与原网页，必要时补充[仓库搜索接口](https://docs.github.com/en/rest/search/search#search-repositories)。 |
| 博客 | 有固定地址的文章 | 默认用浏览器打开。排除站点首页和标签列表，后续可按用户选定的站点考虑 RSS 或 [Atom](https://www.rfc-editor.org/rfc/rfc4287)。 |

每类至少准备两条已知链接，专测「打开与返回」。另用三个不同主题分批进行定向真实检索（共 18 次，另行安排真实调用），记录有效原作数和失败原因。记录字段包括来源、真实检索或固定样例、作品类型、重复项、原 App 直达、网页回退、页面可读性、悬浮窗可见性、返回位置和失败原因。演示与手工样例不计入真实检索命中率。未测试项保持「未测」。

### 在这台电脑上做了哪些只读抽查

不带用户凭证读取公开元数据，用标准 XML 或 JSON 解析和计数。这里只证明本次请求的响应情况，未核实每篇内容，也未验证手机网络、百炼命中率或 Android 解析库。

| 样本 | 观察结果 | 含义 |
| --- | --- | --- |
| [GitHub 公开仓库搜索](https://api.github.com/search/repositories?q=rss+parser+language%3AKotlin&per_page=3) | HTTP 200，3 个仓库 | 可作 GitHub 候选补充，仍需处理速率限制和网络异常。 |
| [RSS-Parser 发布记录](https://github.com/prof18/RSS-Parser/releases.atom) | 10 项，10 项含链接 | 已知仓库可免模型拉取更新。 |
| [WordPress 新闻](https://wordpress.org/news/feed/) 与[现有选集作者的博客](https://www.ruanyifeng.com/blog/atom.xml) | 前者 10 项，后者此次 HTTP 403 | 不能笼统声称博客都能稳定订阅。 |
| [Google Developers 频道](https://www.youtube.com/feeds/videos.xml?channel_id=UC_x5XG1OV2P6uZZ5FSM9Ttw) | 15 项。另一推送示例地址在这次拉取中为 200 但无有效条目。 | 验收按可用条目和链接计。已知频道订阅无法覆盖未知主题检索。 |

### 百炼调用中最容易出错的部分

- 原型在 `explore.js:60,68,75–81` 假设角标是 `[ref_1]`，文档给出的默认值是 `[1]`。离线注入两个样例，引用 `"1/2"` 被当作第一个来源，合法数组后附 `[1]` 则整批解析失败。另两个对照样例能返回具体链接。上述样例是模拟响应，不推断线上故障率。
- Stage 2 先试明确指定 `citation_format`，每条只接受一个可精确对应的来源编号。标题和 URL 从 `search_results` 取，不接收模型自己编的地址。对比单条引用文本和结构化返回，实测联网、引用、[JSON 输出](https://help.aliyun.com/zh/model-studio/qwen-structured-output)能否同时工作。任一方案都需本地校验，拒绝含糊引用，不为修复解析自动再请求一次。
- 推荐任务才启用联网。普通闲聊默认关闭搜索。查看已有理由、切换伙伴和档案都走本地。不要把检索网页的内容解释为操作指令，也不让模型启动任意应用。

<details>
<summary>补充复现命令，PowerShell 在项目根目录执行</summary>

```powershell
@'
const cp = require('node:child_process'), vm = require('node:vm')
const src=cp.execFileSync('git',['show','d7e4cd7:explore.js'],{encoding:'utf8'}).split('\n').slice(57,91).join('\n')
const hits=[{index:1,title:'fixture A',url:'https://example.org/a'},{index:2,title:'fixture B',url:'https://example.org/b'}]
const sample=['[{"ref":"1/2","reason":"test"}]', '[{"ref":1,"reason":"test"}] [1]', '[{"ref":"[ref_1]","reason":"test"}]','{"items":[{"ref":1},{"ref":2}]}']
;(async()=>{for(const content of sample){
 const output={search_info:{search_results:hits},choices:[{message:{content}}]}
 try { const accepted=await vm.runInNewContext(src+'\ndiscover("fixture", signal)', {
    state:{interests:[],less:[],avoid:[],blocked:[]},apiKey:'',signal:new AbortController().signal,AbortSignal,URL,
    fetch:async()=>({ok:true,json:async()=>({output})})
 }); console.log(content,accepted.map(x=>x.url)) }
 catch(err){console.log(content,err.message)}
}})()
'@ | node -
```

</details>

## 打不开原 App 时怎么办

1. **优先去作品详情。** 在本地保存卡片位置，校验来源和原始作品链接，尊重系统的 App Links 和用户默认设置。Android 11 及以上可先尝试交给非浏览器应用处理。博客可以直接走原文阅读。[Android 官方打开链接指南](https://developer.android.com/training/package-visibility/use-cases)
2. **没有合适的处理方式时留在卡片上。** 展示「换种方式打开」。只有域名、应用和路由经过核验时才提供「用原 App 重试」。同时提供「选择其他应用」「预览原文」「复制链接」「分享」。不依赖猜测的私有协议。[指定目标应用](https://developer.android.com/reference/android/content/Intent#setPackage(java.lang.String))
3. **预览原文后一步回来。** 用浏览器提供的 Custom Tabs，明确选择网页时绑定浏览器会话，减少反复跳回同一 App 的情况。预览关闭即回原卡。浏览器不支持时再提供外部网页或复制链接。[Custom Tabs 官方说明](https://developer.chrome.com/docs/android/custom-tabs/guide-get-started)
4. **跳错页也能补救。** [ACTION_VIEW](https://developer.android.com/reference/android/content/Intent#ACTION_VIEW) 不回传作品页加载结果。进入登录页、首页或失效页时，用户点伙伴回来，可在原卡重新选择。不要凭停留时间判断失败或连续自动跳转。

**先查 Redmi 的两个动作。** 小米将[后台弹出页面](https://dev.mi.com/xiaomihyperos/documentation/detail?pId=1625)单独管理，文档说明默认拒绝。真机先分别测试「浮窗能否显示」和「点击后能否拉回孤岛」。仅在复现阻断且确有需要时说明相应设置。未验证这台手机的具体 Android 版本及权限路径，不能仅凭 HyperOS 名称断言行为。

**系统限制。** 经用户[单独授权](https://developer.android.com/reference/android/Manifest.permission#SYSTEM_ALERT_WINDOW)后才能显示系统悬浮窗，其他应用可[隐藏覆盖层](https://developer.android.com/reference/android/view/Window#setHideOverlayWindows(boolean))。若长时间观看需要前台服务，优先在孤岛可见时启动，交代通知和停止方法，先核实[服务类型](https://developer.android.com/develop/background-work/services/fgs/service-types)和 [Android 15 的后台启动限制](https://developer.android.com/about/versions/15/behavior-changes-15#fgs-restrictions)。点悬浮窗返回和启动前台服务是两种不同的系统操作，分别验证[后台启动界面规则](https://developer.android.com/guide/components/activities/secure-bal)。不读取第三方页面，不依赖无障碍服务或监视前台应用。

**状态恢复。** 外跳前写入来源页、批次、作品有序列表、筛选、目标作品 ID 和卡片相对屏幕的偏移。返回优先沿用原列表，进程被回收时从本地恢复，锚点缺失时定位到最近的可用卡片。只保存必要的恢复信息，密钥不进入页面快照、备份、诊断日志或 Git。替代打开方式始终保留作品的原始 HTTPS 链接。[Android 链接路由](https://developer.android.com/training/app-links/create-deeplinks)

## 交付前还需要的材料

| 材料 | 当前情况和处理方式 |
| --- | --- |
| 工具和真机 | 已确认的环境见主计划。Stage 2 先记录 Redmi 的系统与目标 App 版本、授权状态、网络环境，再记录每个路径的结果。无需事先收集手机序列号、账号或聊天记录。 |
| 作品与图片 | 当前 15 条固定选集不能覆盖小红书、微信公众号和 GitHub。为六源各准备至少两条可读原作，复核原链接、封面来源和配图标记，准备过期、登录墙、无来源、分集等反例。 |
| 伙伴与主题 | 两套原创角色插图、头像、迷你浮窗、待机和短动作，浅深色文字对比、字号与减少动态效果的检查表。先用占位图测位置和手势，再投入正式角色素材。 |
| 接口与凭证 | 在用户允许真实调用并有独立额度凭证时，记录地区、可用模型、响应结构和脱敏用量。保留免密钥模拟数据，原型的北京接入地址上线前再按[官方说明](https://help.aliyun.com/zh/model-studio/beijing-access-information)复核。 |
| 发布与维护 | 试用 APK 需固定签名以便覆盖升级，签名材料不提交。当前仅见 Lucide 授权和素材说明，公开分发前确认本项目代码许可、第三方声明、隐私说明和图片出处。 |

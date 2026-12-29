# 从 V4 到个人试用周 · 技术调研与离线复查

[返回 Stage 1 定稿](stage-01-preparation.md)　·　[旧版 V4 试用卡](first-run.html)　·　[V22 个人试用交接](current-handoff.md)

## 字幕与翻译的能力边界

- [YouTube 字幕下载 API](https://developers.google.com/youtube/data/reference/rest/v3/captions/download?hl=zh-cn)要求编辑权限。不能假设拿到作品链接就有权限读取字幕。V22 不登录第三方账户，也不抓取受限字幕。原播放器提供字幕时，可先试[原生字幕设置](https://support.google.com/youtube/answer/100078?co=GENIE.Platform%3DAndroid&hl=zh-Hans)。
- [Android 播放音频采集](https://developer.android.com/media/platform/av-capture)受系统、来源应用、播放用途和用户授权约束。V22 限定已核验包签名的目标应用 UID 的媒体音频。每次经过提示、本机录音许可与系统投影授权。没有创建虚拟屏幕。不能保证某个播放器允许共享，也不能读取原播放器时间轴或判断用户是否看完。
- [百炼 Qwen ASR](https://help.aliyun.com/zh/model-studio/qwen-asr-api-reference)用于本地音频分段转写。[实时翻译 WebSocket](https://help.aliyun.com/zh/model-studio/livetranslate-realtime-websocket-access)仅配置音频输入和文字输出。模型权限、费用和相应语言质量需用本人账户评估。录音权限不是本机文件提取的前提。

## 对计划影响最大的四项发现

| 已有事实 | 对下一版的影响 |
| --- | --- |
| 原有 63 项单元测试复跑通过。新样例里，同样搜「手冲咖啡」，首页首批连续文字匹配为 0，整个演示选集的伙伴匹配为 2。 | 让用户知道搜索范围，空结果提供一次扩展。优先修这个入口，保留单列大卡。 |
| 真实推荐的本地排序会按字面为「不看编程」中的编程加分。近期上下文组装也可能包含失败的消息。 | 在导入更多个人兴趣前，先解决明确排除、无关历史和错误文案进入新请求的问题。 |
| GitHub 公开 Star 有正式的匿名读取路径。B 站目前能确认的用户统计或授权信息不足以证明可以读取完整收藏清单。 | 两种平台使用不同的入口，归入同一套本地预览。用户不必提供平台密码、Cookie 或个人令牌。 |
| 上轮 20 次往返都发生在一个模拟器、一篇博客和一套条件下。 | 保留这个回归场景。Redmi 先分开看原作直达、浮窗可见、点击能否返回、位置是否一致。 |

## 1　可追溯的本地基线

- 根目录 `E:\island`，应用代码 `db12c24`，开始本次准备时 HEAD 为 `a61cb01008b6820536c041138258471eb099eb3c`。对照该应用提交，`android/app` 无差异。V4 APK 的 SHA-256 经复核为 `C745CD749A8B7BC7812B09D4B0F1B951CA5FC5AE2269C48527A85719657BEB75`。
- 本机检查到 JDK 17、Gradle 8.11.1、Android SDK Platform 35 和 V4 编译缓存。E 盘检查时可用约 125.5 GiB。应用使用 Room 2.7.2，已导出 schema 1，表为 `snapshots(slot,payload)`。未改工具链；本轮无应用构建、安装或设备操作。
- 沿用 `project-work/android-mvp/results/v4/` 下原始 JUnit、`trips.txt`、Lint、签名与界面证据。三份独立复核覆盖 7 张历史截图、交互流程、来源样例、隐私和配额代码。截图观察不代表本轮执行了用户测试。
- 本轮直接用缓存的 `trial` 与 `trialUnitTest` 类、JUnit 4.13.2 及对应本地依赖调用 `org.junit.runner.JUnitCore`。7 个测试类共 **63/63，通过，退出码 0**。HTTP 用例使用本机 MockWebServer。未访问用户账号或向百炼发请求。
- 两个额外的本地 Java 探针只调用现成 JVM 类或重放小段界面条件。它们帮助定位问题，不是对最终压缩 APK、第三方 App 或模型质量的端到端认证。证据在本次会话的 `work/stage1-pilot/`，含 `V4Probe.java`、`ContextProbe.java`、`v4-results.txt`、`v4-context.txt`、`junit-rerun.txt`、`test-card.cjs`。输入均为演示或虚构材料。

### 额外检查结果

| 用例与层级 | 观察结果 | 还需要验证什么 |
| --- | --- | --- |
| 现有类与界面匹配公式重放 | 23 条样例，首批 6 条。手冲咖啡 0 对 2、摄影 1 对 3、AI 0 对 2、编程 2 对 5、V60 1 对 1。前一列是首批连续匹配，后一列是全选集 DemoMatch。 | 真机用户能否区分两个入口，放宽范围是否只需一步。 |
| 博客筛选下查 AI | 2 条 AI 样例都属于 GitHub，博客下为 0。 | 聊天中明确显示筛选，放宽本次条件后不永久改掉原偏好。 |
| 真实模式候选本地回放 | 将首批摄影、编程两条标为非演示，兴趣分分别为 1、4。输入「想看摄影，不看编程」。`Profile.rank` 加 `accepts` 得到编程在前、摄影在后，演示的额外匹配只留摄影。 | 未请求真实模型。测试前提是模型同时给了这两个候选。保留开放词汇，只把明确排除和冲突单独处理，不能把有限演示词表强套到实搜。 |
| 当前对话上下文辅助函数 | 合成一条未成功发送的输入、错误提示和本地解释。按现有条件过滤后调用 `BailianClient.recent`，未发送标记与错误提示都被保留，本地解释被排除。 | 没有实际外发。下一轮用本机模拟服务器断言后继请求体里两者都不存在，已成功的同题追问仍能接续。 |
| URL 离线结构识别 | 虚构的 b23.tv 和 xhslink.com 短链均被拒。形如 /2025/12/ 的博客归档地址可能通过。 | 格式识别不证明可读。实际分享文案、短链跳转和原作落点需分别实测。 |
| 代码推断，尚未动态复现 | `Discover.kt:91–100` 在滚动停止时按末项索引触发续看，没有检查方向。两卡列表回滚时仍可能符合条件。 | 仅在已启用自动、可续看、联网且有余额时存在请求风险。用假账本测试恢复、反向和向下越界。 |

定位入口均相对于 `android/app/src/main/java/app/island/plus/`。重点查看 `IslandData.kt:53–81,93–110,147–156`、`Discover.kt:57–59,91–100`、`IslandViewModel.kt:225–229,244–260,285–300,319–327`、`Bailian.kt:78–84,110–115` 和 `Sources.kt`。清除状态与学习记录时还需核对 Preferences 和 Room 的写入顺序。

## 2　导入路径与现成工具

### GitHub 优先用官方 Star 列表

- 由用户输入公开用户名并主动发起，查询 `GET /users/{username}/starred?sort=created&direction=desc&per_page=100`。官方说明公开资源可匿名读取，私密个人资料也可能返回空列表。按加星顺序排列，不把仓库创建日期当成用户收藏时间。可用名称、简介、语言和 topics 做本地预览，缺失时允许用户补充。见 [GitHub Star 列表接口](https://docs.github.com/en/rest/activity/starring#list-repositories-starred-by-a-user)。
- 每页最多 100。建议初次 1 页，主动继续才读后续页，按响应中的下一页链接翻页。匿名的常规上限是同一出口 IP 每小时 60 次，其他请求也会占用。遇到限制暂停并显示可重试时间，保存已取得的预览。见 [GitHub 分页](https://docs.github.com/en/rest/using-the-rest-api/using-pagination-in-the-rest-api)和[请求限制](https://docs.github.com/en/rest/using-the-rest-api/rate-limits-for-the-rest-api)。
- 账号只用于向 GitHub 发公开读取请求。预览页披露这一步联网，允许取消。既不自动使用本项目仓库所有者的账号，也不把 GitHub 授权作为导入前提。按仓库 ID 与作品规范地址去重。限制条数是项目建议，具体可依据第一轮实测调整。

### B 站先解决用户主动带回作品

- [官方开放平台说明](https://openhome.bilibili.com/agreement/privacy-policy)的相关条目提到账号、稿件统计，[用户基础信息接口](https://open.bilibili.com/doc/4/feb66f99-7d87-c206-00e7-d84164cd701c)涉及授权后的公开信息。这些信息无法证明可取当前用户收藏夹内的作品和完整关注名单。未检索到能用于本项目的正式批量读取依据，不能据此断定所有接入方式均不存在。
- [官方位置链接说明](https://www.bilibili.com/blackboard/cmmnty-appeal.html)提及复制 BV 号或链接。[个人信息副本指引](https://www.bilibili.com/blackboard/activity-ML2shIHycf.html)未证明导出包含哪些收藏、何种格式或当前版本入口。部分 B 站页面仅能读取官方索引文本，实际菜单和样本仍待用户端核实。
- 如果原应用提供系统分享，优先接收 `ACTION_SEND` 的 `text/plain` 和 `EXTRA_TEXT`。另提供明确的粘贴入口。分享入口须支持冷启动和应用已打开两种情况，旋转或重新进入不重复导入。检查取消、空文本、多 URL、超长文本、纯 BV、重复行、收藏夹链接及平台短链。见 [Android 接收分享](https://developer.android.com/develop/ui/compose/sharing/receive)。
- 原始分享文本不参与模型提示。解析前不自动加载任意页面。建议只在用户选择解析后尝试已知平台短链，按跳检查 HTTPS 与可信目标，设置超时和跳转上限，失败时保留标题供确认。无标题、无主题的链接不凭编号推断兴趣。[Android URI 校验说明](https://developer.android.com/privacy-and-security/risks/unsafe-uri-loading)支持先解析并检查协议与主机的做法。

### 开源实现的取舍

| 候选 | 适用部分 | 本轮取舍 |
| --- | --- | --- |
| [Linkora](https://github.com/LinkoraApp/Linkora) | MIT，支持 Android 分享接收、整理链接、导入导出。 | 参考收件预览与重复项处理。沿用孤岛的作品 ID、档案和界面，不引入整套客户端或同步服务。 |
| [AndroidX Paging](https://developer.android.com/topic/libraries/architecture/paging/v3-overview) | 支持分页缓存和请求去重。 | V4 已有单列列表、Room 和每批 6 条逻辑。先分离预取触发与计费，长列表实测有瓶颈再小范围比较 Paging。由应用明确授权模型调用，避免滚动加载器自行消耗次数。 |
| [RSS Parser](https://github.com/prof18/RSS-Parser) | Apache 2.0，解析订阅内容，缓存由调用端负责。 | 以后有持续订阅需求再评估。订阅更新与已有收藏导入分开，不能用 RSS 替代私有收藏授权。 |
| [AndroidX UI Automator](https://developer.android.com/training/testing/other-components/ui-automator) | 可跨进程验证用户应用和系统窗口。 | 保留已有坐标脚本作专用模拟器回归。新增用例优先按控件语义和状态等待，避免固定坐标套用 Redmi。[稳定版记录](https://developer.android.com/jetpack/androidx/releases/test-uiautomator)与教程示例的版本可能不同，接入前核对编译要求。 |

本轮没有引入依赖或复制第三方源码。后续如采用文件输入，优先使用[系统文件选择器](https://developer.android.com/training/data-storage/shared/documents-files)，仅访问用户主动选择的文件。同步与后台轮询不属于本次开发承诺。

## 3　连续流、隐私和回岛

**缓存与升级。** 采用[离线优先的 Android 数据层](https://developer.android.com/topic/architecture/data-layer/offline-first)思路，界面优先读本地状态。先比较 V4 快照在 6、60、300 条时的位置写入耗时，再决定是否拆表。新增兴趣批次应可追溯、可撤销。若改表，保留 schema 1，使用现有 Room 主版本对应的 [MigrationTestHelper](https://developer.android.com/reference/androidx/room/testing/MigrationTestHelper) 验证 1 → 新版升级，检查书签、位置、聊天、暂停状态和空档案。禁止丢弃数据库重建来掩盖迁移问题。

**滚动与计费。** 将缓存消耗、预取、主动刷新、回岛恢复分开。建议按档案、来源和筛选、请求代次、当前尾部作品建立一次预取标记。同一尾部再次滚动、自动滚回、切换伙伴和页面恢复不得重复派发。空批和失败后等待用户决定。测试 29/30 时触底与主动请求碰撞，实际新增派发最多 1 次，优先处理尚未发出的主动需求。

**模型输入。** 保留百炼 Qwen Flash 与现有联网引用校验。限定站点可能返回空，只有来源编号可唯一匹配、平台和作品地址符合条件才能成为卡片。模型与搜索工具分别计费，应用次数不代表金额。详见[百炼联网搜索](https://help.aliyun.com/zh/model-studio/web-search/)与[凭证防护建议](https://help.aliyun.com/zh/model-studio/api-key-leak-prevention)。不内置开发者密钥。用户 Key 仅在手机设置输入。已有的本机加密是降低静态暴露风险的一项措施，无法消除使用时风险。

**本地兴趣与主动相似。** 规则先从标题和公开标签抽出可编辑主题、用途和作者。缺失时不编造。预览只保留用户选中的例子。确认批次的贡献与行为学习分开，重复项不累加。发送前对字段做白名单检查，用测试标记验证原始文本、账号、链接查询参数、未确认主题和错误提示均未进请求。相似搜索固定选中的一条，过滤同作多链。回到旧列表后不复用该摘要作为普通对话历史。

**平台与系统。** Android 的网页链接能否直达取决于应用是否能接管目标域名。见[外部链接处理](https://developer.android.com/training/app-links/create-deeplinks)。小米将[后台弹出页面](https://dev.mi.com/xiaomihyperos/documentation/detail?pId=1625)单独管理。即使浮窗可见，点击返回仍应单独观察。先测试实际表现，再按需解释设置。拒绝通知时，通知栏备用入口可能不可用，保留最近任务返回。参考 [Android 后台拉起限制](https://developer.android.com/guide/components/activities/secure-bal)和[通知权限](https://developer.android.com/develop/ui/compose/notifications/notification-permission)。

## 4　下次开发的最小验证清单

| 编号 | 固定输入和动作 | 通过条件 |
| --- | --- | --- |
| T01 | 一条请求在派发前失败或被取消，然后开启新任务。加一个成功的同题追问对照。 | 后续请求体无失败标记与错误文案，同题成功对话可接续。 |
| T02 | 同一组摄影与编程候选，历史偏爱编程，当前明确排除编程。 | 手动与自动均排除编程。全被排除时显示可解释的空结果。 |
| T03 | 双卡列表重开、反向滚动、向下到底、反复触底。 | 自动关闭全程 0 次。开启后恢复和反向为 0 次，向下触底至多 1 次。 |
| T04 | 第一批查手冲咖啡，博客条件下查 AI。 | 可见搜索范围、一次扩展找到两条咖啡，冲突条件可仅本次放宽。 |
| T05 | 重复长短链接、纯 BV、无标题、无可见 Star、限流。 | 分类明确，失败不改变现有兴趣，不冒充已读取整夹，导入不调用百炼。 |
| T06 | 两批有共同作品，取消、确认、撤销其中一批，重启并切档。 | 不重复加权，只撤本批贡献，手动档与共用收藏不变。 |
| T07 | 主动找相似，跨平台与同平台各一次。 | 平时只有确认词，主动时仅多出选中摘要。结果不含原作，退出恢复来源页，错误不自动重试。 |
| T08 | 从 V4 覆盖升级，飞行模式打开，选择第二批、筛选、收藏，再模拟进程重建。 | 旧数据可用，位置不漂移，同屏同字号按原约定误差不超过 8 dp。 |
| T09 | 同机同数据对比 V4 与候选版。 | 先测冷启动中位数、滚动长帧、到尾等待和额外派发数。使用可用的真机指标评估，任何明显退步都记录原因并复测。 |

T01–T09 是候选版验收设计，尚未运行。测性能可用 [Macrobenchmark 的启动和帧时指标](https://developer.android.com/topic/performance/benchmarking/macrobenchmark-metrics)。首帧与首张可操作卡分开计时。设备不支持某项指标时记录未测，模拟器数据不能替代真机。正式 20 次回岛、推荐盲测和六源分项验证仍按原表执行。

# 孤岛 Android 客户端

| 客户端 | 应用 ID | 源码 | 在仓库根目录构建 |
| --- | --- | --- | --- |
| v0.3 WebView | `app.island.mobile` | [mobile/src/main](mobile/src/main/) | [bash android/build.sh](../docs/development.md) |
| V23 原生版 | `app.island.plus` | [app/src/main](app/src/main/) | [PowerShell 复测脚本](qa/README.md) 或在 `android` 目录运行 Gradle |

两者最低支持 Android 8.0，各有独立的清单、包名及应用数据。WebView 版打包 [frontend](../frontend/)，原生版从 [frontend/assets](../frontend/assets/) 读取共用配图。下文介绍 V23 原生试用版，安装 APK 后无需启动网页或电脑服务。

## 先体验

安装 V23 手机试用包即可，电脑只用于开发和复测。[本次上手卡与版本记录](../project-memory/phases/android-v23/current-handoff.md)中列出了实测范围。保留同签名旧版本的数据请直接覆盖安装。

- 首次安装有四步中文练习，升级或跳过后可在「偏好 → 新手教程」重开。顶部「字幕」提供本机双语练习、选视频、添加或提取字幕、播放、位置与时间调节、导出。字幕页内容仅留在当前进程，切档不会另建字幕副本。
- 翻译、语音识别、视频总结与实时字幕要逐次确认，共用原有额度。翻译和总结跟随常用文字模型，语音识别用北京百炼的 qwen3-asr-flash。实时播放使用 qwen3.8-livetranslate-flash-realtime，单次连接计一次，费用可能随时长变化。Android 10 以上需用户本次授权，只采集所选客户端允许共享的媒体声音。应用无画面捕获或麦克风录制路径。

- 演示选集收录 23 条手选作品，闲聊使用固定回复。演示不发起模型请求。开原作时需要外部 App 或网页可用。卡片用本地主题图。新增 AI 项目选自 [Google AI Edge Gallery](https://github.com/google-ai-edge/gallery) 和 [llama.cpp](https://github.com/ggml-org/llama.cpp)。
- 在顶部「AI 设置与用量」选择北京百炼、DeepSeek、OpenAI 官方或第三方火雨，分别填写对应密钥。默认仅保存在当前进程，可选用 Android Keystore 保护的密钥加密保存。手机直连所选服务，默认关闭自动推荐，每日 30 次可调。连接成功、即将派发时预留一次，派发前取消且确认未发出时退回，已派发的超时或取消仍计次。服务商账单独立于此计数。
- 首页「找作品」发起查找，放大镜只搜当前列表。指定单一平台时，当前筛选和要求冲突会先提示。「忽略一次」保留原列表和位置。续看先用本档未见缓存。滑到尽头后若系统不再报告方向，只有确实向后推进时才尝试补本地作品，这个动作不会联网。主动开启自动推荐后，首开和真实向后滚动接近末尾才可能发起自动请求，最多提前一批。
- 往下滑后，点底部「发现」的向上箭头回到顶部，再点向下箭头可回到刚才位置。切页和回岛继续保留当前列表。卡片点开原作，无法直达时可选预览、其他应用、复制链接、分享。可识别的 B 站视频及 GitHub 项目还可复制编号或仓库名。
- 「回岛悬浮窗」默认关，需系统授权。主动外跳后轻点伙伴回岛，可选回岛通知。关闭、回岛或限时结束后收起。浮窗不可用时从最近任务切回。当前不读取外部 App 屏幕或观看时长。
- 竖屏保留单列大卡。手机横屏时封面和标题并排，伙伴出现在「聊一聊」按钮里。横屏回岛会优先定位刚才点开的作品。未继续滑动时，转回竖屏还能恢复原来的位置。

## 三种找回方式

- 「收藏夹」共用。作品卡轻点收藏，再次点可取消，长按可分配至多个文件夹。外出浮窗和从作品发起的实时字幕栏只收藏孤岛送出的那一条。删除文件夹保留其中的作品。
- 「历史」按推荐档案保存系统接收的直接打开操作，选择器不算。支持本机搜索、暂停、单删、清空。历史默认保留 30 天，按最近打开时间去重计次，可设 1 至 3650 天。应用加载、回到前台和前台运行期间清理到期记录。旧版的少量去重编号无法还原为历史。
- 「AI 收藏夹」按档保存。取本档历史与共用收藏的去重并集，手动一次最多 10 件。每个真实档案明确同意后可在前台每满 5 件自动整理。服务或模型更换后会检查授权，替换密钥会撤销该服务的自动整理。移出 AI 收藏夹后会排除该作品，直到用户允许重新归档。历史到期或取消手动收藏不会删除已归档资料。
- 常用模型为每条资料生成 1 至 3 个主题及 2 至 6 个标签，利用近批主题名辅助合并。回答时本地按标题、标签、主题、来源和简介检索，最多发 8 条候选的必要信息。没有直接匹配时抽取最多 4 条不同主题的候选。模型返回的引用编号须在本次候选之内，链接由客户端从原始记录取回。这是基于标签与文本检索的 RAG，不包含整段视频、字幕全文或远程向量库。

## 兴趣和档案

- 「自己掌舵」和「自动学习」各自保存推荐、聊天、反馈和位置。收藏共用原作基本信息。演示和真实列表隔离，守塔猫与远航海鸥共享当前档案的对话。自动档允许暂停、纠正和清空。
- 从系统文本分享、收藏或偏好进入「导入兴趣」。支持标题、链接、BV 号和多行文本。完成一批后可以直接分享下一条。仍在预览、填写资料或读取 Star 时先保留当前操作，完成后需重新分享。点「读取公开 Star」才向 GitHub 查询指定的用户名，每页最多 100 项，最多三页。无需登录或提供令牌。不自动同步其他平台账户。
- 在本机挑选、逐条改词或批量选词。一次最多确认 100 条，本机可保留 240 条。每条最多 6 个兴趣词，汇总后最近的 24 个去重词参与真实自动推荐。即使从演示或手动档导入，也只写入真实自动档。确认和撤销都不调用模型。撤销移除该批的贡献，保留其他批次和收藏。
- 点「找相似」可先改主题或限定同平台。使用真实模型时只提供选定条目清洗后的主题、标题和必要用途说明，不携带整批收藏和历史聊天。普通推荐另使用当前要求、偏好摘要和相关查找历史。闲聊默认仅带近期有效对话，以「新话题」开头跳过，明确以「按我的偏好」开头才附加本档近四条记忆的摘要。聊天、收藏与偏好存放在应用私有空间，请勿输入敏感资料。
- 已确认兴趣并有真实自动档内容时，打开「偏好 → 学习记录 → 对比兴趣排序」。它在本地用同一批作品比较兴趣词的影响，选择后才揭晓分组，不保存答案。兴趣词和理由的交集仅说明内容相关，不能证明模型的推理过程。

## 在 Windows 构建

推荐先用 [Build-Pilot.ps1 和复测说明](qa/README.md)，自动核对签名、版本和测试并留存映射。以下命令用于单独调试构建。

使用 JDK 17、Android SDK Platform 35 和 Build-Tools 35.0.0。在本项目的这台开发机上执行以下 PowerShell 命令，环境变量仅影响当前会话。

```powershell
# 从当前仓库根目录进入原生工程
Set-Location -LiteralPath .\android
$env:JAVA_HOME = 'E:\IslandTools\jdk17'
$env:ANDROID_HOME = 'E:\IslandTools\sdk'
$env:ANDROID_SDK_ROOT = $env:ANDROID_HOME
$env:ANDROID_USER_HOME = 'E:\IslandTools\android-home'
$env:ANDROID_AVD_HOME = 'E:\IslandTools\avd'
$env:GRADLE_USER_HOME = 'E:\IslandTools\gradle'
$env:GRADLE_OPTS = '-Dfile.encoding=UTF-8 -Duser.home=E:/IslandTools/android-home'
$env:Path = "$env:JAVA_HOME\bin;$env:ANDROID_HOME\platform-tools;E:\IslandTools\gradle-8.11.1\bin;$env:Path"
gradle :app:testTrialUnitTest :app:assembleTrial :app:lintTrial --max-workers 2 --offline
& "$env:ANDROID_HOME\build-tools\35.0.0\apksigner.bat" verify --verbose .\app\build\outputs\apk\trial\app-trial.apk
```

其他开发机可设置自己的 JDK 和 SDK 路径，在本目录运行 `.\gradlew.bat :app:testTrialUnitTest :app:assembleTrial :app:lintTrial --max-workers 2`。首次构建需要联网获取 Gradle 和依赖。当前试用构建启用 R8、资源缩减，禁用调试，使用本机调试证书签名。覆盖安装需同一签名。公开分发前应使用单独的正式签名并复核权限和素材许可。不要提交本机签名文件或任何 API Key。

## 验证

`app/src/test` 的 JVM 回归使用本机模拟服务器检查四种模型接入和 GitHub 请求。模拟器上的 UI 脚本与专用测试包见 [QA 说明](qa/README.md)。真实内容质量、HyperOS 兼容和外部客户端交接需单独验收。请从[本轮交接](../project-memory/phases/android-v23/current-handoff.md)查阅证据和限制。

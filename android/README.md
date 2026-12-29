# 孤岛 + AI · Android 试用版

应用 ID 为 `app.island.plus`，最低 Android 8.0。工程与根目录的网页原型共用 `assets` 中的本地配图。安装 APK 后不用启动网页或电脑服务。

## 在 Windows 构建

使用 JDK 17、Android SDK Platform 35 和 Build-Tools 35.0.0。在本项目的这台开发机上执行以下 PowerShell 命令，环境变量仅影响当前会话。

```powershell
Set-Location -LiteralPath E:\island\android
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

## 功能入口

- 发现页提供单列卡片、来源与形式筛选、列表内搜索、刷新和续看。点卡片到外部看作品，点省略号可换打开方式。
- 「自己掌舵」和「自动学习」各有独立推荐、聊天、反馈和阅读位置。收藏只共享原作基本信息。守塔猫和远航海鸥共用当前档案的对话。演示与联网档案分别保存。
- 「回岛悬浮窗」默认关闭，授权后只由用户外跳触发。可选回岛通知。浮窗关闭、回岛或本次服务到期时结束。无法浮窗返回时可从最近任务切回。
- 初始为 23 条本地演示作品。免 Key 搜索使用有限的关键词规则，闲聊使用固定回复。打开原文仍由外部应用处理。卡片使用主题配图。新增 AI 示例来自 [Google AI Edge Gallery](https://github.com/google-ai-edge/gallery) 和 [llama.cpp](https://github.com/ggml-org/llama.cpp)。
- 真实模式在手机上配置北京地域百炼 Key。请求直接发往百炼，默认关闭自动推荐，每日 30 次可调。连接成功、即将派发时记一次，之后取消或超时仍计入。服务商计费与应用计次分开。默认仅内存，勾选记住后用 Android Keystore 保护加密保存的凭证。聊天和偏好保存在应用私有数据库，避免输入敏感资料。

## 验证

`app/src/test` 提供本地 JVM 回归测试，百炼网络路径使用本地模拟服务器。版本、未验收项和证据位置见[交接记录](../project-memory/phases/android-mvp/current-handoff.md)。

`qa/verify-emulator-return.ps1` 仅适用于本次专用 AOSP 35 模拟器。其桌面为 720 × 1560、300 dpi，WebView Browser Tester 负责打开网页。先打开浮窗并允许在其他应用上层显示，选择「演示选集 → 筛选 → 博客」，确认第一张图文卡片和推荐理由可见。脚本在该模拟器上临时切换飞行模式，完成后恢复。它检查外部浏览窗口、系统浮窗、返回后的焦点、浮窗撤销以及应用内可见文字和边界，无法代表 HyperOS 或任何外部客户端的实际播放结果。

```powershell
.\qa\verify-emulator-return.ps1 -Adb "$env:ANDROID_HOME\platform-tools\adb.exe" -Report '..\project-work\android-mvp\results\v4\rerun.txt'
```

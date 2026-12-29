# 孤岛 Android 试用包复核

试用者直接用 APK。以下供复测人员使用，命令从项目根目录运行。

## 生成一个可追溯的包

本机使用 PowerShell 7.2 以上、E:\IslandTools 下的 JDK 17、Android SDK 35、Build-Tools 35.0.0 和 Gradle 8.11.1。可传入相同目录结构的 `-ToolRoot`。其他环境见 [Android 构建说明](../README.md)。

```powershell
Set-Location -LiteralPath E:\island
$baseline = (Resolve-Path -LiteralPath '.\project-work\android-mvp\results\v4\Island-v4.apk').Path
.\android\qa\Build-Pilot.ps1 -BaselineApk $baseline
```

- 默认离线。第一次准备依赖时可以加 `-AllowDownloads`。不传基线会略过升级比对，不能据此宣称可以覆盖安装。
- 顺序执行试用版单元测试、压缩打包与 Android Lint。检查没有失败、错误或跳过项，只有一个不可调试的正式试用变体，包名、构建号、版本、API 26/35 与 APK v2 签名符合预期。指定基线时强制同证书和更高构建号。
- 结果位于 `project-work/android-personal-pilot/results/v构建号-版本-时间/`。包含 APK、checks.json、测试 XML、签名报告、R8 映射、Lint 和构建日志。每次分目录留存，包复制后复算哈希。仅恢复本进程环境，不执行安装、联网检索、Git 提交或发布。
- 签名密钥与构建日志留在本机。面向商店前必须另行评估正式签名、素材、权限与隐私要求。

## 复现离线试用卡

在专用机复核截图后，才使用 `New-PilotGuide.ps1`。它校验构建报告、APK 散列、版本与图片规格，嵌入原始截图和本地配图。生成的 HTML 可以单独复制，不会覆盖已有文件。模板为 `pilot-guide.html.in`。更换版本时须先人工核对示例内容、界面文案、权限和路径。

以下示例使用本机 V20 的独立构建目录。五张 720 × 1560 的 PNG 文件位于该版本的测试目录，依次是 `v20-home`、`v20-fallback`、`v20-import`、`v20-batch` 与 `v20-similar`。第六张是 1560 × 720 的横屏回岛截图 `v20-rotate-landscape-at-return.png`。截图须仅含演示数据，不允许包含密钥、个人账号或私人收藏。

```powershell
$results = '.\project-work\android-personal-pilot\results'
$report = Join-Path $results 'v20-0.1.19-20261230-054121-776\checks.json'
$captures = Join-Path $results 'v20'
$out = New-Item -ItemType Directory -Path (Join-Path $results ('guide-' + (Get-Date -Format 'yyyyMMdd-HHmmss-fff')))
.\android\qa\New-PilotGuide.ps1 -Checks $report -Screenshots $captures -Destination $out.FullName
```

## 离线设备回归

使用 Python 3.11 及标准库。以下六条自检只使用本机代码和合成数据，不访问 ADB。

```powershell
$python = 'E:\mini\python.exe'
& $python -B -X utf8 .\android\qa\verify_return.py
& $python -B -X utf8 .\android\qa\verify_sources.py
& $python -B -X utf8 .\android\qa\verify_navigation.py
& $python -B -X utf8 .\android\qa\verify_journeys.py
& $python -B -X utf8 .\android\qa\verify_rotation.py
& $python -B -X utf8 .\android\qa\fixtures\probe.py
```

带 `--run` 才操作设备。目标是无私人数据的专用 `Island_AOSP35`、`emulator-5576`、AOSP 35、竖屏 720 × 1560、300 dpi、默认字号。五个界面检查脚本使用固定 SDK 目录下的 ADB，每次点击前重查 AVD 名称。它们不安装、不清空应用、不改权限或网络，要求飞行模式开启且 Wi-Fi 关闭。旋转测试会临时改变专用虚拟机朝向并在结束后还原。完成后自行把专用机网络恢复至测试前状态。旧 `verify-emulator-return.ps1` 仅保留作 V4 历史说明。

1. 安装刚核验的试用包，进入演示选集的自己掌舵档。保留默认列表，清除查询、临时查找和筛选，无隐藏作品。手工允许「回岛悬浮窗」，回到发现页顶部。此镜像未装六源客户端，只有 WebView Browser Tester。
2. 为了复现回访旧页面的问题，先在没有浏览器任务的专用虚拟机上以 B 站摄影作为第一次外跳。用 `--reopen` 从同一条 B 站作品跳到博客再回访 B 站。每次都检查浏览器地址。若已有其他页面作为浏览任务起点，可能无法暴露老版本的问题。无需改变真实设备或清除浏览器数据。
3. 运行六源检查，逐次选择平台与话题。每站两件作品，验证标题、外部浏览器地址、浮窗、回岛后的可见文字顺序和位置。失败后先确认环境与界面，不能跳过失败项。仅排查单站可加 `--source GitHub`。
4. 完整六源脚本最后停在「博客 · 生活」。也可手动筛到该页，确保「重新认识读书这件小事」「推荐理由」和「演示选集」同时可见。连续循环不换卡，另测一次关闭伙伴后从最近任务点孤岛缩略图。只统计完整一轮，未完成的日志分开保存。

```powershell
$reports = '.\project-work\android-personal-pilot\results'
$null = New-Item -ItemType Directory -Force -Path $reports
& $python -B -X utf8 .\android\qa\verify_navigation.py --run | Tee-Object -FilePath "$reports\navigation.jsonl"
if ($LASTEXITCODE -ne 0) { throw 'Inspect the in-app Back navigation' }
& $python -B -X utf8 .\android\qa\verify_sources.py --run --reopen | Tee-Object -FilePath "$reports\reopen.jsonl"
if ($LASTEXITCODE -ne 0) { throw 'Inspect the return visit to the first URL' }
& $python -B -X utf8 .\android\qa\verify_sources.py --run | Tee-Object -FilePath "$reports\sources.jsonl"
if ($LASTEXITCODE -ne 0) { throw 'Inspect the source failure first' }
& $python -B -X utf8 .\android\qa\verify_return.py --run --count 20 --drag --close-recents | Tee-Object -FilePath "$reports\return.jsonl"
if ($LASTEXITCODE -ne 0) { throw 'Inspect the return failure first' }
& $python -B -X utf8 .\android\qa\check_reports.py "$reports\sources.jsonl" "$reports\return.jsonl" --reopen "$reports\reopen.jsonl" --navigation "$reports\navigation.jsonl"
if ($LASTEXITCODE -ne 0) { throw 'Incomplete, out-of-order or unverified reports' }
```

合格日志应以 complete 结束。每次跨应用 pass 要求外部窗口地址正确，伙伴恰好一个且回岛后消失，孤岛重获焦点，可见文字与控件顺序一致，四边最大偏差 ≤ 8 dp。拖动检查吸附到对侧。最近任务仅选择名称为孤岛且缩略图唯一的卡片。报告不记录第三方页面正文。最后一条命令离线检查四份日志的条数、顺序、通过条件、位移阈值和原位时的界面指纹。地址相符无法证明原站内容可读、已登录、能用原 App 打开或推荐合口味。Redmi 验收仍独立保留。

应用内返回另存 `navigation.jsonl`。在全新演示选集里用第一张徒步摄影卡找相似，向下滑动，在「只看 B 站」没有结果后分别验证左上角和系统返回。必须回到同一组跨平台结果及同一位置。再检查从结果页、聊天页、导入和收藏返回。设备上不应打开收费模式。所有脚本都只面向专用模拟器。

## 两档、两位伙伴与五种浏览场景

在上述设备上另做四组检查。先在手动档将演示作品「一个人的手冲：用 V60 冲好一杯咖啡」加为唯一收藏，可用筛选「YouTube · 生活」。回到发现页的列表顶部，清除临时查找与历史查询，可保留站点与话题筛选。保持伙伴在默认位置。脚本会清除当前筛选、滑动、筛选「博客 · 生活」、用「忽略一次」发起演示 GitHub 查找，然后查看共享收藏。会改变该测试档案的浏览和演示聊天记录。勿在私人档案运行。

每次手动选好档案和伙伴，回到发现顶部后运行对应的一行。每组必须依次完成首页、往下三屏、筛选结果、对话临时查找和收藏五次外跳。首张按实际显示选择，不能假设清除筛选后的排序总和初装相同。每次检查作品地址、浮窗、回岛位置和可见顺序。首张额外拖动吸边。「自动学习」搭配「守塔猫」时，第三条会在外部浏览器停留 610 秒，期间保持专用设备唤醒，不操作它。

```powershell
function Invoke-IslandJourney([string]$Profile, [string]$Pet, [string]$Log) {
    & $python -B -X utf8 .\android\qa\verify_journeys.py --run --profile $Profile --pet $Pet | Tee-Object -FilePath (Join-Path $reports $Log)
    if ($LASTEXITCODE -ne 0) { throw 'Inspect this complete group before proceeding' }
}
# 选好每组对应的档案与伙伴，逐条执行
Invoke-IslandJourney '自己掌舵' '守塔猫'   'manual-cat.jsonl'
Invoke-IslandJourney '自己掌舵' '远航海鸥' 'manual-gull.jsonl'
Invoke-IslandJourney '自动学习' '远航海鸥' 'learn-gull.jsonl'
Invoke-IslandJourney '自动学习' '守塔猫'   'learn-cat.jsonl'
& $python -B -X utf8 .\android\qa\check_reports.py "$reports\sources.jsonl" "$reports\return.jsonl" --reopen "$reports\reopen.jsonl" --navigation "$reports\navigation.jsonl" --journeys "$reports\manual-cat.jsonl" "$reports\manual-gull.jsonl" "$reports\learn-gull.jsonl" "$reports\learn-cat.jsonl"
if ($LASTEXITCODE -ne 0) { throw 'Incomplete, duplicated or mismatched journeys' }
```

脚本按当前工作树的 Demo.kt 核对 23 个已知地址，需用与试用包一致的演示清单。以上为四组独立的离线复测。长时间停留只检查前台页面和伙伴状态，不含视频播放、第三方 App、锁屏或真实推荐。

## 外出时转屏

仍在「博客 · 生活」的读书卡顶部。只在专用机处于正常竖屏、自动旋转开启、默认方向为 0 时执行。第一条在外部浏览器横屏后先转回竖屏，再点伙伴。第二条在横屏直接点伙伴。要求能读到所选标题，旋转后浮窗仍在屏内，恢复原方向后回到原视口。脚本用 `finally` 恢复方向，若强行终止进程应单独核对专用设备的方向设置。

```powershell
& $python -B -X utf8 .\android\qa\verify_rotation.py --run | Tee-Object -FilePath "$reports\rotate-portrait.jsonl"
if ($LASTEXITCODE -ne 0) { throw 'Inspect the portrait return first' }
& $python -B -X utf8 .\android\qa\verify_rotation.py --run --landscape | Tee-Object -FilePath "$reports\rotate-landscape.jsonl"
if ($LASTEXITCODE -ne 0) { throw 'Inspect the landscape return' }
```

## 连续分享与草稿保护

使用上述专用机的全新演示数据。先在「导入兴趣」用三行文本创建唯一一批合成记录，三行分别为 `Night photography`、`Kotlin project` 和 `AI Kotlin tools`。在批量选词中取消 Kotlin，仅确认「2 条 · 摄影、AI」。不要带入任何其他记录或使用个人设备。切到「自动学习」的演示选集，保留「博客 · 生活」筛选、读书卡和默认守塔猫。

```powershell
& $python -B -X utf8 .\android\qa\verify_shares.py --run | Tee-Object -FilePath "$reports\shares.jsonl"
if ($LASTEXITCODE -ne 0) { throw 'Inspect incoming shares, drafts and batch undo' }
```

脚本只在离线 AVD 内，把两条固定的 B 站演示链接作为文本发给孤岛。完成第一条后直接分享第二条，在第二条预览里再送入另一条，检查草稿仍然保留。第二条确认后更换分享参数，检查重复识别。最后只撤销脚本刚确认的两批，检查既有两条兴趣和发现页位置。脚本中断后，先看屏幕与日志再处理测试数据，不能直接重复执行。此项没有测试 B 站客户端自身的分享菜单。

## 独立测试包和旧版升级

`-PislandFixture` 仅为调试构建增加 `.fixture` 应用 ID 和测试运行器。运行器会清空或覆盖专用测试包里的合成数据。它拒绝普通包名。试用包不包含测试运行器。两包图标相同，回岛复测前只保留要测的那一个。

按照 Android 构建说明设置当前进程的 JDK、SDK、Gradle 环境，然后从项目根目录执行。

```powershell
$adb = Join-Path $env:ANDROID_HOME 'platform-tools\adb.exe'
$testDevice = 'emulator-5576'
if ((& $adb -s $testDevice shell getprop ro.boot.qemu.avd_name).Trim() -ne 'Island_AOSP35') { throw 'Wrong device' }
gradle -p .\android :app:assembleDebug :app:assembleDebugAndroidTest -PislandFixture --offline --max-workers 1
if ($LASTEXITCODE -ne 0) { throw 'Fixture build failed' }
$folder = '.\android\app\build\outputs\apk'
$meta = Get-Content "$folder\debug\output-metadata.json" -Raw | ConvertFrom-Json
if ($meta.applicationId -ne 'app.island.plus.fixture') { throw 'Wrong target package' }
& $adb -s $testDevice install -r -t "$folder\debug\app-debug.apk"
if ($LASTEXITCODE -ne 0) { throw 'Fixture installation failed' }
& $adb -s $testDevice install -r -t "$folder\androidTest\debug\app-debug-androidTest.apk"
if ($LASTEXITCODE -ne 0) { throw 'Runner installation failed' }
& $python -B -X utf8 .\android\qa\fixtures\probe.py --run --mode feed --samples 3
```

| probe.py 的 mode | 目的与顺序 |
| --- | --- |
| baseline | 只在全新 V4 隔离包写四个合成档案、60 条作品、收藏、历史、用量和一段虚构凭据。 |
| verify | 覆盖安装新隔离包和运行器后立即读回上述数据。与 baseline 在设备的同一天执行，期间不要启动其他写入模式。 |
| feed | 覆盖合成数据并清掉之前的测试凭据。分 6、60、300 条记录 am start -W 的启动时间。每组滑动三次取得 gfxinfo 帧分位，强停冷启核对可见标题。 |
| cache | 飞行模式、Wi-Fi 关闭后，要求没有测试凭据。分别从 2、6、60、294 条作品起步，另有本地缓存 6 条。只向专用测试包自己的 Activity 发送滑动事件，检查放手前不追加、放手后按序追加 6 条且无计次。 |
| oversize | 创建超过 2 MiB 的旧格式快照，验证成功迁移、再次读取与损坏快照原样保留。 |
| comparison | 写入六件合成作品和一个摄影兴趣。进入测试包的偏好 → 学习记录 → 对比兴趣排序，观察揭晓前后的差异。 |
| capacity | 写入 239 条合成兴趣。新预览至少两条，修改第二条，先确认第一条，再管理旧批次。取消或腾出空间后检查草稿。 |

cache、comparison 和 capacity 需要测试凭据为空，可在 feed 后运行。cache 在设备竖屏 720 × 1560、300 dpi、默认字号下测量。每次先等待列表静止，用固定手势上滑后停顿再松手。用设备时钟记录从松手到首个观察到新列表长度的绘制回调。这个指标不含图片全部解码、联网取新批次和显示屏实际呈现的时间。

```powershell
& $python -B -X utf8 .\android\qa\fixtures\probe.py --run --mode cache --samples 3
if ($LASTEXITCODE -ne 0) { throw 'Review the cache gesture and usage' }
```

打开专用测试界面可用以下命令。

```powershell
& $adb -s $testDevice shell am start -W -n app.island.plus.fixture/app.island.plus.MainActivity
```

### 隔离复现 V4

在新目录中用 git archive 导出 V4 的 Android 源码和配图。只给它追加调试构建的独立包名与运行器。不要把新版本的业务文件复制回去。新运行器依赖更多数据结构，旧版使用 V9 留下的基础测试代码。以下命令不切换分支。

```powershell
$source = Join-Path (Get-Location) 'project-work\android-personal-pilot\results'
$work = Join-Path $source ('old-fixture-' + (Get-Date -Format 'yyyyMMdd-HHmmss-fff'))
$null = New-Item -ItemType Directory -Path $work
git archive --format=zip --output="$work\v4.zip" db12c24 -- android assets
if ($LASTEXITCODE -ne 0) { throw 'V4 sources unavailable' }
Expand-Archive -LiteralPath "$work\v4.zip" -DestinationPath $work
git archive --format=zip --output="$work\runner.zip" b57f724 -- android/qa/fixtures
if ($LASTEXITCODE -ne 0) { throw 'Fixture runner unavailable' }
Expand-Archive -LiteralPath "$work\runner.zip" -DestinationPath $work
Add-Content -LiteralPath "$work\android\app\build.gradle" -Value @'

if (providers.gradleProperty("islandFixture").isPresent()) {
    apply from: '../qa/fixtures/fixture.gradle'
}
'@
gradle -p "$work\android" :app:assembleDebug :app:assembleDebugAndroidTest -PislandFixture --offline --max-workers 1
```

用该目录的构建输出重复上方检查和安装步骤。运行器的 baseline 和 verify 分别在原版和新版执行。每次做独立基线时均从空的专用设备或空的测试包开始。性能数据是调试包在该模拟器上的相对观测，启动时间不等于首屏所有图片完成时间。不要将调试包交给试用者。

## 合并核对同一版的完整记录

`check_reports.py` 只读取指定文件。各类选项独立可选，汇总时使用完整的同次成功记录。不要拼接失败与重试。以下示例使用本机保留的 V19 目录。V20 仅重跑了部分场景，连续分享和缓存测试结果保存在 v20 目录，不能与 V19 拼为同一批。旋转两份记录的顺序为先转回竖屏、直接在横屏回岛。

```powershell
$r = '.\project-work\android-personal-pilot\results\v19'
& $python -B -X utf8 .\android\qa\check_reports.py "$r\v19-sources.jsonl" "$r\v19-trips.jsonl" `
    --reopen "$r\v19-reopen.jsonl" --navigation "$r\v19-navigation.jsonl" `
    --journeys "$r\v19-mixed-manual-cat.jsonl" "$r\v19-mixed-manual-gull.jsonl" "$r\v19-mixed-learn-gull.jsonl" "$r\v19-mixed-learn-cat.jsonl" `
    --rotation "$r\v19-rotation-portrait.jsonl" "$r\v19-rotation-landscape.jsonl"
if ($LASTEXITCODE -ne 0) { throw 'Incomplete or inconsistent run' }
```

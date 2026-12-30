# Island v0.3.0 · 构建与自托管

四个目录：`frontend/` 是静态网页，`backend/` 是可选的 FastAPI 服务，`android/` 和 `desktop/` 分别提供原生外链与悬浮返回。以下命令从仓库根目录运行。

## Web

用浏览器直接打开 `frontend/index.html` 可查看选集。用 `node frontend/bundle.mjs`（Node 18+）生成可分享的 `frontend/Island.html`。建议联网时通过本地服务访问：

```sh
python3 -m http.server 4173 --directory frontend --bind 127.0.0.1
```

打开 http://127.0.0.1:4173 。文件预览器可能不执行 JavaScript；直接打开文件也不能默认跨域连接自建服务。

## Android 8.0+ · v0.3 WebView

此命令构建 `android/mobile/src/main` 下的 `app.island.mobile`，内嵌当前 `frontend/`。如需构建 Kotlin 原生试用版 V23（`app.island.plus`），请参阅 [Android 构建说明](../android/README.md)。两个应用的数据各自独立。

Linux 或 macOS，准备 JDK 17+、zip、Android SDK Platform 35 和 Build Tools 35.0.0。设置 ANDROID_HOME，或分别指定 ANDROID_JAR 和 BUILD_TOOLS。

```sh
bash android/build.sh
```

输出 `android/build/Island-debug.apk`，仅用于测试。首次构建自动生成本地调试签名；使用同一签名才能覆盖安装。不要将调试包作为商店发布包。

在「偏好 → 连接与设置 → 返回孤岛 · 悬浮窗」点开启，在系统的“显示在其他应用上层”列表中选孤岛授权，返回后点一条作品。悬浮球可拖动，轻触返回，长按仅关闭本次；在设置里可长期关闭。采用前台服务，仅在打开外部内容时运行。不需要无障碍或录屏权限。系统或目标 App 禁止覆盖时，用系统返回或切换任务。保留位置依赖当前页面会话；进程被系统清除时无法保证恢复。

## Windows / Linux 桌面

准备 Node 22.12+，在普通用户会话运行：

```sh
cd desktop
npm ci
npx install-electron
npm start
npm run pack
```

便携目录在 `desktop/dist/`，解压后运行 Island 或 Island.exe。打包会复制 Electron 运行库。也可用 `npm run pack -- /absolute/path/to/extracted-electron` 指定目标系统的官方 Electron 45.8.2 解压目录。外链交由系统打开；置顶窗左侧手柄可拖动，点「返回」切回孤岛。设置里可关闭。

## 自托管

复制 `.env.example` 为 `.env`，填入 ISLAND_TOKENS（自备随机令牌，多个以逗号分隔）。没有模型 Key 仍能搜索 RSS/Atom。

```sh
docker compose up -d --build
```

默认仅监听 http://127.0.0.1:8000 ，同时提供 Web 和 API。也可在不使用 Docker 时运行：

```sh
cd backend
python3 -m venv .venv
. .venv/bin/activate
pip install -r requirements.txt
# 将 .env 中的配置导出为环境变量，至少设置 ISLAND_TOKENS
uvicorn main:app --host 127.0.0.1 --port 8000 --no-access-log
```

首次启动即拉取 ISLAND_FEEDS（管理员指定的可信订阅链接，以逗号分隔）。每个来源保留最近一次成功读取的最多 80 条。默认每小时更新，最低间隔 900 秒。单进程运行，避免重复采集。订阅库不收录用户反馈。

手机和远程设备连接时，自行设置 HTTPS 域名与反向代理。独立部署的 Web 域名需列入 ISLAND_ORIGINS。在客户端「偏好 → 连接与设置 → 连接服务」输入地址和令牌。查询使用 `Authorization: Bearer <token>`。首次采集需要一点时间。

- `GET /health`：无需鉴权，仅服务版本。
- `GET /v1/capabilities`、`GET /v1/usage`：内容数量、功能和额度。
- `POST /v1/search` 和 `POST /v1/discover`：相同检索入口。示例请求 `{"q":"摄影","topics":["摄影"],"web":false}`。订阅查询按关键词匹配，空查询按话题找，未命中则返回最新内容。

仅服务端配置 DASHSCOPE_API_KEY 且请求中 web=true 时才调用付费联网搜索；ISLAND_DAILY_LIMIT 限制每个令牌位置每天 UTC 的联网请求次数（包含失败尝试）。保持令牌顺序稳定，调整顺序会改变额度归属。公开运行还应在反向代理上配置限流，在模型服务商处设置预算，并核对订阅授权；不要把令牌放在 URL 中。

## 数据边界

独立模式使用个人百炼 Key，主动探索时向模型提供商提交搜索词、兴趣、偏好和少看类型。连接服务模式只提交搜索词与所选话题；服务端不接收个人模型 Key、收藏或完整反馈记录。两种凭证只留在当前页面内存。偏好、收藏、历史结果与服务地址保存在当前设备当前来源，切换来源不会自动迁移。建议使用独立受限 Key。选集为编辑导语和主题配图，不是原视频封面。

- [联网搜索文档及计费](https://help.aliyun.com/zh/model-studio/web-search/)
- [百炼密钥安全](https://help.aliyun.com/zh/model-studio/api-key-leak-prevention)
- [Lucide](https://lucide.dev/) 图标授权见 [LICENSE-lucide](../frontend/LICENSE-lucide)。
- 横幅及岛屿标识为本项目绘制；文章和视频版权归原作者，链接见 [library.js](../frontend/library.js)。
- 主题摄影来自 [Unsplash](https://unsplash.com/license)，原图如下：

- lake — https://images.unsplash.com/photo-1470770841072-f978cf4d019e
- mac — https://images.unsplash.com/photo-1499951360447-b19be8fe80f5
- coffee2 — https://images.unsplash.com/photo-1442512595331-e89e73853f31
- forest — https://images.unsplash.com/photo-1441974231531-c6227db76b6e
- wood — https://images.unsplash.com/photo-1530124566582-a618bc2615dc
- ice — https://images.unsplash.com/photo-1506905925346-21bda4d32df4
- pc — https://images.unsplash.com/photo-1498050108023-c5249f4df085
- book — https://images.unsplash.com/photo-1519682337058-a94d519337bc
- alps — https://images.unsplash.com/photo-1464822759023-fed622ff2c3b
- camera — https://images.unsplash.com/photo-1516035069371-29a1b244cc32
- coffee — https://images.unsplash.com/photo-1447933601403-0c6688de566e
- work — https://images.unsplash.com/photo-1497366811353-6870744d04b2
- city — https://images.unsplash.com/photo-1519501025264-65ba15a82390
- peak — https://images.unsplash.com/photo-1519681393784-d120267933ba
- desk — https://images.unsplash.com/photo-1497366216548-37526070297c

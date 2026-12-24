# 本地开发与素材来源

## 运行

用现代浏览器打开 index.html 就可以体验。推荐用本地静态站点（例如在项目目录执行 `python3 -m http.server 4173 --bind 127.0.0.1`，打开 http://127.0.0.1:4173）。使用 Node 18+ 执行 `node bundle.mjs` 可生成独立的 Island.html 分享给朋友，无需安装依赖。

## 边界

只在点击「开始探索」后调用付费服务，搜索词、偏好及少看类型会发给百炼。仅在自己信任的环境输入独立限额 Key，不在公共演示站输入长期 Key。Key 不写入磁盘，刷新后清除。收藏、反馈、偏好与探索记录存在当前浏览器 localStorage，清除站点数据会一并清除。文件地址下存储行为随浏览器而异。无统计、无后台请求、无账号同步。

- [联网搜索文档及计费](https://help.aliyun.com/zh/model-studio/web-search/)
- [百炼密钥安全](https://help.aliyun.com/zh/model-studio/api-key-leak-prevention)
- [Lucide](https://lucide.dev/) 图标授权见 LICENSE-lucide。
- 横幅及岛屿标识为本项目绘制；文章和视频版权归原作者，链接见 library.js。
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

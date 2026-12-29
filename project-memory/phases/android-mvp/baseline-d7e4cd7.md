# 孤岛 · Android 首版的原型基线

核对日期为 2026-12-29。这里记录现有 Web 体验版的行为，供后续做对照。下列离线样例不代表真实检索质量或 Android 运行结果。

## 来源与一致性

- 工作目录为 `E:\island`，本地分支 `qinyizhu` 跟踪 `origin/qinyizhu`。核对时 [qinyizhu](https://github.com/A-new-b/island/tree/qinyizhu) 和默认分支 main 都在 [d7e4cd79e6b4fa88bd17689ef9b131061bd9d2ed](https://github.com/A-new-b/island/tree/d7e4cd79e6b4fa88bd17689ef9b131061bd9d2ed)。本地取回完整的两次提交历史。
- 原始 `island-qinyizhu.zip` 保留在工作目录，SHA-256 为 `99c135c3fcf73696e746cf58d970eb54e09ee87edb74a85b6e93fc2e82a970de`。ZIP 注释与提交号一致。CRC 检查通过，去掉顶层文件夹后逐项比较 34 个文件的路径和 Git 对象 ID，差异为 0。原包只通过本地 `.git/info/exclude` 排除。
- GitHub MCP 读取分支和提交超时，改用 Git 和 GitHub CLI 核实。检查时公开仓库没有打开的 Issue 或 PR。仓库含 `LICENSE-lucide` 和素材出处，未见整个应用的授权声明，公开分发前需单独确认。
- 入口为 [README](https://github.com/A-new-b/island/blob/d7e4cd79e6b4fa88bd17689ef9b131061bd9d2ed/README.md)、[产品需求](https://github.com/A-new-b/island/blob/d7e4cd79e6b4fa88bd17689ef9b131061bd9d2ed/docs/requirements.md) 和 [本地开发说明](https://github.com/A-new-b/island/blob/d7e4cd79e6b4fa88bd17689ef9b131061bd9d2ed/docs/development.md)。已查看手机与桌面两张预览。保留灯塔岛屿、绿色主色、卡片来源和「发现 / 收藏 / 偏好」作为首版设计参照。

## 从现有代码能确认什么

| 功能 | 已有行为 | 首版需要验证或补齐 |
| --- | --- | --- |
| 发现与探索 | [选集](https://github.com/A-new-b/island/blob/d7e4cd79e6b4fa88bd17689ef9b131061bd9d2ed/library.js#L1-L18) 有 15 条作品。发现页每批最多 6 条，换批只轮换。 | 当次请求、历史结果和演示选集能否分清，当前需求能否压过旧兴趣。 |
| 联网推荐 | [explore.js](https://github.com/A-new-b/island/blob/d7e4cd79e6b4fa88bd17689ef9b131061bd9d2ed/explore.js#L58-L90) 调用百炼 qwen-flash，按来源编号取标题和链接，最多返回 6 条。 | 标题和来源能匹配，不等于链接一定是作品。主页、无效引用、带跟踪参数的重复项都要覆盖。 |
| 原站往返 | [卡片链接](https://github.com/A-new-b/island/blob/d7e4cd79e6b4fa88bd17689ef9b131061bd9d2ed/app.js#L36-L46) 和搜索结果通过外部链接打开。[路由切换](https://github.com/A-new-b/island/blob/d7e4cd79e6b4fa88bd17689ef9b131061bd9d2ed/app.js#L186-L194) 会清除筛选和位置。 | 没有 Android 工程、悬浮窗或卡片锚点恢复。原页未被销毁时可能自然保留位置。 |
| 反馈与收藏 | [排序](https://github.com/A-new-b/island/blob/d7e4cd79e6b4fa88bd17689ef9b131061bd9d2ed/app.js#L58-L63) 使用兴趣、是否来自 AI 和表达类型。[少看](https://github.com/A-new-b/island/blob/d7e4cd79e6b4fa88bd17689ef9b131061bd9d2ed/app.js#L151-L164) 同时隐藏当前链接、全局降低同类型权重，可撤销。 | 确认「少看」适用范围。打开一条作品不改写长期兴趣。隐藏与收藏要能按作品识别。 |
| 数据与凭证 | `island-v1` 保存偏好、收藏、反馈、探索结果及结果中的查询词。Key 在页面内存中。 | 转到 Android 时明确查询记录、清除方式与 Key 生命周期。不能假定新应用能直接取得浏览器数据。 |
| 构建 | HTML、CSS、原生 JS、manifest 和本地素材。[bundle.mjs](https://github.com/A-new-b/island/blob/d7e4cd79e6b4fa88bd17689ef9b131061bd9d2ed/bundle.mjs) 依靠字符串匹配内联资源。 | 仅能生成独立 HTML。若仍维护网页，修改加载方式后需检查打包结果。 |

## 已执行的检查

Git 2.51.2.windows.1、GitHub CLI 2.97.0、Node v24.18.0、Python 3.12.12。以下命令在项目根目录执行。

```powershell
git ls-remote --symref https://github.com/A-new-b/island.git HEAD 'refs/heads/*'
git status --short --branch
git log -8 --pretty=format:'%h %cs %s'
Get-FileHash -LiteralPath 'island-qinyizhu.zip' -Algorithm SHA256
foreach ($file in 'app.js','explore.js','library.js','icons.js','bundle.mjs') { node --check $file }
```

5 个脚本语法检查通过。下列两个样例使用固定提交中的相关函数，`fetch` 由本地假响应代替。它们成功复现了待修复行为。

| 样例 | 输入与实测 | 后续验收建议 |
| --- | --- | --- |
| A · 新探索 | 旧批 6 条命中长期兴趣，新批 6 条符合本次新主题。实际首批为 6 条旧作，0 条新作。 | 新批 6 条全部入选，历史记录仍可找回。 |
| B · 作品身份 | 3 个来源是 B 站首页、视频、同一视频带跟踪参数的链接。另有一个无来源引用。现逻辑拒绝无来源引用，接受了 3 个链接。 | 只留下 1 条有效视频，保留分集等影响内容的参数。 |

<details>
<summary>离线复现命令（PowerShell，在 E:\island 执行）</summary>

```powershell
@'
const vm = require('node:vm')
const { execFileSync } = require('node:child_process')
const read = file => execFileSync('git', ['show', 'd7e4cd79e6b4fa88bd17689ef9b131061bd9d2ed:' + file], {encoding:'utf8'})
const app = read('app.js').split('\n')
const lines = (a, b) => app.slice(a - 1, b).join('\n')
function batch(query, topic) {
  return Array.from({length: 6}, (_, i) => ({
    url: 'https://example.org/' + query + i, topic, query,
    title: query, reason: '', style: 'example'
  }))
}
const scope = { location: {hash:'#discover'}, URL,
  old: batch('old','photo'), current: batch('new','science') }
const first = vm.runInNewContext([
  read('library.js'), lines(4,12), lines(24,29), lines(58,64),
  "state.interests=['photo']; state.ai=[...current,...old]",
  'const feed=getFeed(), isSaved=false', lines(78,80),
  ";body.map(x=>x.query)"
].join('\n'), scope)
console.log('first', first)
const hits = [
  'https://www.bilibili.com/',
  'https://www.bilibili.com/video/BV1ncLw6LEiD/',
  'https://www.bilibili.com/video/BV1ncLw6LEiD/?spm_id_from=333'
].map((url, i) => ({index:i+1, title:'fixture', url}))
const content = JSON.stringify([1,2,3,4].map(ref=>({ref})))
const output = {search_info:{search_results:hits}, choices:[{message:{content}}]}
const discover = read('explore.js').split('\n').slice(57,91).join('\n')
vm.runInNewContext(discover + '\ndiscover("fixture",signal)', {
  state:{interests:[],avoid:[],less:[],blocked:[]}, URL, AbortSignal,
  signal:new AbortController().signal, apiKey:'',
  fetch:async()=>({ok:true,json:async()=>({output})})
}).then(items=>console.log('accepted', items.map(x=>x.url)))
'@ | node -
```

</details>

未调用真实模型或打开外部作品，未安装依赖、构建 APK、执行真机测试或部署。

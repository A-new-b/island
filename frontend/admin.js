const SESSION_KEY = 'island-session-v1'
const $ = s => document.querySelector(s)
const esc = s => String(s ?? '').replaceAll('&', '&amp;').replaceAll('<', '&lt;').replaceAll('>', '&gt;').replaceAll('"', '&quot;')

let token = ''
let currentStatus = 'all'

function loadSession() {
  try { return JSON.parse(localStorage.getItem(SESSION_KEY) || 'null') } catch { return null }
}

function saveSession(user, tok) {
  try {
    localStorage.setItem(SESSION_KEY, JSON.stringify({ url: location.origin, token: tok, user }))
  } catch {}
}

async function api(path, { method = 'GET', body = null } = {}) {
  const headers = {}
  if (token) headers.Authorization = 'Bearer ' + token
  if (body !== null) headers['Content-Type'] = 'application/json'
  const res = await fetch('/v1/' + path, {
    method, headers, cache: 'no-store', credentials: 'omit',
    body: body !== null ? JSON.stringify(body) : undefined,
  })
  const data = await res.json().catch(() => ({}))
  if (!res.ok) throw Error(data.detail || `请求失败 (${res.status})`)
  return data
}

function updateStats(s) {
  if (!s) return
  $('#stRaw').textContent = s.raw_count ?? '-'
  $('#stPending').textContent = s.pending_count ?? '-'
  $('#stCurated').textContent = s.curated_count ?? '-'
  $('#stDropped').textContent = s.dropped_count ?? '-'
}

function fmtTime(iso) {
  if (!iso) return '未记录'
  try { return new Date(iso).toLocaleString('zh-CN') } catch { return iso }
}

function fmtViews(n) {
  n = Number(n || 0)
  if (!n) return '-'
  return n >= 10000 ? (n / 10000).toFixed(1) + '万' : String(n)
}

function renderConfig(data) {
  const c = data.config || {}
  const f = $('#cfgForm')
  f.elements.crawl_enabled.checked = !!c.crawl_enabled
  f.elements.archive_enabled.checked = c.archive_enabled !== false
  f.elements.astra_enabled.checked = !!c.astra_enabled
  f.elements.astra_vision.checked = c.astra_vision !== false
  f.elements.min_views.value = c.min_views ?? 1000
  f.elements.min_duration.value = c.min_duration ?? 60
  f.elements.min_like_rate_pct.value = Number(((c.min_like_rate ?? 0) * 100).toFixed(2))
  f.elements.crawl_interval_min.value = c.crawl_interval_min ?? 30
  f.elements.crawl_batch.value = c.crawl_batch ?? 18
  f.elements.popular_pages.value = c.popular_pages ?? 0
  f.elements.astra_min_score.value = c.astra_min_score ?? 6.0
  f.elements.archive_min_views.value = c.archive_min_views ?? 50000
  f.elements.archive_low_min_views.value = c.archive_low_min_views ?? 5000
  f.elements.archive_days.value = c.archive_days ?? 365
  f.elements.archive_min_duration.value = c.archive_min_duration ?? 120
  f.elements.archive_min_like_rate_pct.value = Number(((c.archive_min_like_rate ?? 0) * 100).toFixed(2))
  f.elements.archive_interval_min.value = c.archive_interval_min ?? 10
  f.elements.archive_batch.value = c.archive_batch ?? 10

  const selected = new Set((c.bilibili_rids || []).map(Number))
  const regions = data.regions || {}
  $('#regionBoxes').innerHTML = Object.entries(regions)
    .map(([rid, name]) => `<label><input type="checkbox" name="rid" value="${esc(rid)}" ${selected.has(Number(rid)) ? 'checked' : ''}>${esc(name)} (${esc(rid)})</label>`)
    .join('')

  $('#crawlLog').textContent = c.last_crawl_at
    ? `上次近期采集：${fmtTime(c.last_crawl_at)} · ${c.last_crawl_summary || ''}`
    : '尚未执行近期采集'
  $('#archiveLog').textContent = c.last_archive_at
    ? `上次历史补全：${fmtTime(c.last_archive_at)} · ${c.last_archive_summary || ''}`
    : '尚未执行历史补全'
  $('#curateLog').textContent = c.last_curate_at
    ? `上次精筛：${fmtTime(c.last_curate_at)} · ${c.last_curate_summary || ''}`
    : '尚未执行 Astra 精筛'

  const llm = data.default_llm || {}
  $('#defaultLlmBox').innerHTML = llm.configured
    ? `<b>服务器默认精筛方案</b><br>模型：<code>${esc(llm.model)}</code> ${llm.reasoning_effort ? `(effort: ${esc(llm.reasoning_effort)})` : ''} · 协议：<code>${esc(llm.api_style)}</code><br>接口：<code>${esc(llm.base_url)}</code>`
    : '<b>服务器尚未配置默认 LLM Key</b>，请切换到「自定义 API + 密钥」或在 .env 中配置。'

  updateStats(data.stats)
}

async function loadRawList() {
  const data = await api(`admin/raw?status=${encodeURIComponent(currentStatus)}&limit=80`)
  updateStats(data.stats)
  const items = data.items || []
  if (!items.length) {
    $('#itemList').innerHTML = '<p class="sub">当前筛选下暂无条目。</p>'
    return
  }
  $('#itemList').innerHTML = items.map(x => {
    const stat = (x.extra && x.extra.stat) || {}
    const views = Number(stat.view || 0)
    const likes = Number(stat.like || 0)
    const likeRate = views > 0 && likes > 0 ? ((likes / views) * 100).toFixed(2) + '%' : '-'
    const stLabel = { approved: '已入精选', pending: '待评审', dropped: '已淘汰' }[x.review_status] || x.review_status
    const cov = x.cover || 'assets/lake.jpg'
    return `<div class="item-row" data-url="${esc(x.url)}">
      <img src="${esc(cov)}" alt="" loading="lazy">
      <div>
        <a class="item-title" href="${esc(x.url)}" target="_blank" rel="noopener noreferrer">${esc(x.title || x.url)}</a>
        <div class="item-meta">
          <span class="tag ${esc(x.review_status)}">${stLabel}</span>
          ${x.quality_score ? `<span>Astra 分：<b>${x.quality_score.toFixed(1)}</b></span>` : ''}
          <span>来源：${esc(x.origin)}</span>
          ${x.author ? `<span>UP/作者：${esc(x.author)}</span>` : ''}
          ${views ? `<span>播放：${fmtViews(views)} · 点赞率：${likeRate}</span>` : ''}
          <span>预览图：${(x.images || []).length} 张</span>
        </div>
        <div class="item-reason">${x.review_status === 'dropped' && x.reject_reason ? '淘汰原因：' + esc(x.reject_reason) : esc(x.reason || x.description || '')}</div>
      </div>
      <div class="row-acts">
        ${x.review_status !== 'approved' ? '<button class="btn primary sm" data-act="approve">放进精选</button>' : ''}
        ${x.review_status !== 'dropped' ? '<button class="btn ghost sm" data-act="drop">移出精选</button>' : ''}
      </div>
    </div>`
  }).join('')
}

async function initDashboard(user) {
  $('#loginPanel').hidden = true
  $('#dashboard').hidden = false
  $('#logoutBtn').hidden = false
  $('#whoami').textContent = `${user.username}（管理员）`
  const cfg = await api('admin/config')
  renderConfig(cfg)
  await loadRawList()
}

function showLogin(msg = '') {
  $('#dashboard').hidden = true
  $('#loginPanel').hidden = false
  $('#logoutBtn').hidden = true
  $('#whoami').textContent = '未登录'
  $('#loginErr').textContent = msg
}

async function boot() {
  const saved = loadSession()
  if (saved?.token) {
    token = saved.token
    try {
      const me = await api('auth/me')
      if (me.user?.role === 'admin') {
        await initDashboard(me.user)
        return
      }
      showLogin(`当前登录账号「${me.user?.username || ''}」不是管理员，请使用 admin 账号登录。`)
      return
    } catch {
      token = ''
    }
  }
  showLogin()
}

$('#loginForm').onsubmit = async e => {
  e.preventDefault()
  $('#loginErr').textContent = ''
  const f = e.target
  try {
    const res = await api('auth/login', {
      method: 'POST',
      body: { username: f.elements.username.value.trim(), password: f.elements.password.value },
    })
    if (res.user?.role !== 'admin') throw Error('该账号不是管理员，无法进入控制台')
    token = res.token
    saveSession(res.user, res.token)
    await initDashboard(res.user)
  } catch (err) {
    $('#loginErr').textContent = err.message
  }
}

$('#logoutBtn').onclick = async () => {
  try { await api('auth/logout', { method: 'POST' }) } catch {}
  token = ''
  localStorage.removeItem(SESSION_KEY)
  showLogin()
}

$('#cfgForm').onsubmit = async e => {
  e.preventDefault()
  const f = e.target
  const rids = [...f.querySelectorAll('input[name="rid"]:checked')].map(el => Number(el.value))
  const patch = {
    crawl_enabled: f.elements.crawl_enabled.checked,
    archive_enabled: f.elements.archive_enabled.checked,
    astra_enabled: f.elements.astra_enabled.checked,
    astra_vision: f.elements.astra_vision.checked,
    min_views: Number(f.elements.min_views.value),
    min_duration: Number(f.elements.min_duration.value),
    min_like_rate: Number(f.elements.min_like_rate_pct.value) / 100,
    crawl_interval_min: Number(f.elements.crawl_interval_min.value),
    crawl_batch: Number(f.elements.crawl_batch.value),
    popular_pages: Number(f.elements.popular_pages.value),
    astra_min_score: Number(f.elements.astra_min_score.value),
    archive_min_views: Number(f.elements.archive_min_views.value),
    archive_low_min_views: Number(f.elements.archive_low_min_views.value),
    archive_days: Number(f.elements.archive_days.value),
    archive_min_duration: Number(f.elements.archive_min_duration.value),
    archive_min_like_rate: Number(f.elements.archive_min_like_rate_pct.value) / 100,
    archive_interval_min: Number(f.elements.archive_interval_min.value),
    archive_batch: Number(f.elements.archive_batch.value),
    bilibili_rids: rids,
  }
  $('#cfgMsg').textContent = '保存中…'
  try {
    const res = await api('admin/config', { method: 'PUT', body: patch })
    updateStats(res.stats)
    $('#cfgMsg').textContent = '已保存并实时生效'
  } catch (err) {
    $('#cfgMsg').textContent = '保存失败：' + err.message
  }
}

async function triggerCrawl(mode, btn) {
  btn.disabled = true
  $('#cfgMsg').textContent = mode === 'archive'
    ? '正在按高门槛补全 B 站历史经典（入站必刷 + 相关视频图谱）…'
    : '正在按近期门槛采集 B 站并补全封面/预览帧…'
  try {
    const res = await api('admin/crawl', { method: 'POST', body: { mode } })
    $('#cfgMsg').textContent = res.result?.summary || '采集完成'
    const cfg = await api('admin/config')
    renderConfig(cfg)
    await loadRawList()
  } catch (err) {
    $('#cfgMsg').textContent = '采集失败：' + err.message
  } finally {
    btn.disabled = false
  }
}

$('#crawlNowBtn').onclick = () => triggerCrawl('recent', $('#crawlNowBtn'))
$('#archiveNowBtn').onclick = () => triggerCrawl('archive', $('#archiveNowBtn'))

document.querySelectorAll('input[name="llmMode"]').forEach(el => {
  el.onchange = () => {
    const custom = el.value === 'custom' && el.checked
    $('#customLlmBox').hidden = !custom
    $('#defaultLlmBox').hidden = custom
  }
})

$('#curateNowBtn').onclick = async () => {
  const btn = $('#curateNowBtn')
  const mode = document.querySelector('input[name="llmMode"]:checked').value
  const limit = Number($('#curateLimit').value || 12)
  const payload = { limit, llm: { mode } }
  if (mode === 'custom') {
    const api_key = $('#cApiKey').value.trim()
    if (!api_key) {
      $('#curateMsg').textContent = '请输入自定义 API Key'
      return
    }
    payload.llm = {
      mode: 'custom',
      base_url: $('#cBaseUrl').value.trim(),
      api_key,
      model: $('#cModel').value.trim(),
      api_style: $('#cStyle').value,
      reasoning_effort: $('#cEffort').value,
    }
  }
  btn.disabled = true
  $('#curateMsg').textContent = '正在运行精筛过滤，请稍候…'
  try {
    const res = await api('admin/curate', { method: 'POST', body: payload })
    $('#curateMsg').textContent = res.result?.summary || '精筛完成'
    const cfg = await api('admin/config')
    renderConfig(cfg)
    await loadRawList()
  } catch (err) {
    $('#curateMsg').textContent = '精筛失败：' + err.message
  } finally {
    btn.disabled = false
  }
}

$('#ingestBtn').onclick = async () => {
  const raw = $('#ingestInput').value.trim()
  const urls = raw.split(/[\s,，]+/).map(s => s.trim()).filter(Boolean)
  if (!urls.length) return
  const btn = $('#ingestBtn')
  btn.disabled = true
  $('#ingestMsg').textContent = `正在抓取 ${urls.length} 条并精筛…`
  try {
    const res = await api('ingest', { method: 'POST', body: { urls, curate: true } })
    $('#ingestMsg').textContent = `已导入 ${res.count} 条 · ${res.curation?.summary || ''}`
    $('#ingestInput').value = ''
    await loadRawList()
  } catch (err) {
    $('#ingestMsg').textContent = '导入失败：' + err.message
  } finally {
    btn.disabled = false
  }
}

$('#statusTabs').onclick = async e => {
  const btn = e.target.closest('button[data-status]')
  if (!btn) return
  currentStatus = btn.dataset.status
  $('#statusTabs').querySelectorAll('button').forEach(b => b.setAttribute('aria-pressed', String(b === btn)))
  await loadRawList()
}

$('#reloadListBtn').onclick = loadRawList

$('#itemList').onclick = async e => {
  const btn = e.target.closest('button[data-act]')
  if (!btn) return
  const row = btn.closest('.item-row')
  if (!row) return
  btn.disabled = true
  try {
    await api('admin/review', { method: 'POST', body: { url: row.dataset.url, action: btn.dataset.act } })
    await loadRawList()
  } catch (err) {
    alert(err.message)
  } finally {
    btn.disabled = false
  }
}

boot()

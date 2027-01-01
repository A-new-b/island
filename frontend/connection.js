// Account session, cloud preference sync, and server feed connection.
const SESSION_KEY='island-session-v1'
let connection=null,apiKey='',running,syncTimer=null,refreshing=false,prefetchTimer=null,lastPrefetchAt='',prefetchState={running:false,last_added:0,last_summary:'',updated_at:''}

function serverAddress(value){
 const u=new URL(value.trim())
 if(u.protocol!=='https:'&&!(u.protocol==='http:'&&['localhost','127.0.0.1'].includes(u.hostname)))throw Error('远程服务器请使用 HTTPS')
 if(u.username||u.password||u.search||u.hash)throw Error('请填写不带凭据和参数的服务地址')
 return u.href.replace(/\/$/,'')
}

function defaultServerOrigin(){
 return state.server||(/^https?:$/.test(location.protocol)?location.origin:'')
}

function saveSession(){
 try{
  if(connection?.token&&connection?.url){
   localStorage.setItem(SESSION_KEY,JSON.stringify({url:connection.url,token:connection.token,user:connection.user||null}))
  }else{
   localStorage.removeItem(SESSION_KEY)
  }
 }catch{}
}

function loadSavedSession(){
 try{return JSON.parse(localStorage.getItem(SESSION_KEY)||'null')}catch{return null}
}

async function apiRequest(baseUrl,endpoint,{method='GET',token='',body=null,signal}={}){
 const headers={}
 if(token)headers.Authorization='Bearer '+token
 if(body!==null)headers['Content-Type']='application/json'
 const res=await fetch(baseUrl+'/v1/'+endpoint,{
  method,headers,redirect:'error',signal,credentials:'omit',cache:'no-store',
  body:body!==null?JSON.stringify(body):undefined
 })
 if(!res.ok){
  let detail=''
  try{const j=await res.json();detail=j.detail||''}catch{}
  throw Error(detail||({401:'登录已失效或令牌无效，请重新登录',403:'权限不足',429:'今日额度用完，可关闭联网搜索',502:'联网搜索暂不可用，请改用精选库'})[res.status]||'服务器请求失败：'+res.status)
 }
 return res.json()
}

async function serverCall({url,token},endpoint,body,signal){
 return apiRequest(url,endpoint,{method:body?'POST':'GET',token,body,signal})
}

function status(){
 if(!connection)return '共享池预览（未登录）'
 const c=connection.info||{}
 const who=connection.user?.username?`${connection.user.username}`:'令牌模式'
 const mine=Number.isInteger(c.user_curated_count)?c.user_curated_count:(c.curated_count||0)
 const raw=Number.isInteger(c.raw_count)?c.raw_count:0
 const lib=raw?`Astra 精选 ${mine} / 原始池 ${raw}`:`${mine} 条内容`
 return `${who} · ${lib}`+(c.web?` · 联网 ${c.used||0}/${c.daily_limit||30}`:'')
}

function updateAccountBtn(){
 const btn=document.getElementById('acctBtn')
 if(!btn)return
 if(connection?.user?.username){
  btn.innerHTML=icon('user-round',15)+'<span>'+esc(connection.user.username)+'</span>'
  btn.classList.add('logged')
 }else{
  btn.innerHTML=icon('user-round',15)+'<span>登录</span>'
  btn.classList.remove('logged')
 }
}

function applyCloudState(cloud){
 if(!cloud||typeof cloud!=='object')return
 const keys=['interests','wish','avoid','blocked','less','saved','positive','customTopics']
 for(const k of keys){
  if(k in cloud)state[k]=cloud[k]
 }
 try{localStorage.setItem('island-v1',JSON.stringify(state))}catch{}
}

function syncCloudState(){
 if(!connection?.user||!connection?.token)return
 clearTimeout(syncTimer)
 syncTimer=setTimeout(async()=>{
  if(!connection?.user||!connection?.token)return
  const payload={
   interests:state.interests,wish:state.wish,avoid:state.avoid,
   blocked:state.blocked,less:state.less,saved:state.saved,
   positive:state.positive,customTopics:!!state.customTopics
  }
  try{
   const res=await apiRequest(connection.url,'user/state',{method:'PUT',token:connection.token,body:payload})
   if(res?.prefetch)watchPrefetch(res.prefetch)
  }catch{}
 },500)
}

function resolveMedia(path){
 if(!path||typeof path!=='string')return ''
 if(/^https?:\/\//i.test(path))return path
 if(path.startsWith('/')){
  if(connection?.url)return connection.url+path
  if(/^https?:$/.test(location.protocol))return location.origin+path
 }
 return ''
}

function mapServerItem(x,i,queryLabel){
 const originMap={rss:'订阅源',bilibili:'B 站精选',web:'联网探索'}
 return {
  title:String(x.title||''),url:x.url,topic:String(x.topic||'探索').slice(0,22),
  reason:String(x.reason||'点击查看原文'),description:String(x.description||''),
  style:String(x.style||'作品').slice(0,22),
  origin:originMap[x.origin]||'精选库',query:queryLabel||'精选推荐',
  author:String(x.author||''),duration:Number(x.duration||0),
  quality_score:Number(x.quality_score||0),
  extra:x.extra&&typeof x.extra==='object'?x.extra:{},
  cover:resolveMedia(x.cover),
  images:Array.isArray(x.images)?x.images.map(resolveMedia).filter(Boolean):[],
  photo:cover(x.topic,i)
 }
}

async function loadPublicPreview(manual=false){
 if(!/^https?:$/.test(location.protocol))return false
 try{
  const data=await apiRequest(location.origin,'public/feed?limit=24',{signal:AbortSignal.timeout(10000)})
  const incoming=(data.items||[]).map((x,i)=>mapServerItem(x,i,'后端最新入库')).filter(safeArticle)
  if(incoming.length){
   const unique=new Map(incoming.map(item=>[item.url,item]))
   const kept=state.ai.filter(x=>!unique.has(x.url)&&(state.saved.includes(x.url)||state.positive.includes(x.url)))
   state.ai=[...unique.values(),...kept]
   try{localStorage.setItem('island-v1',JSON.stringify(state))}catch{}
   if(page()==='discover')render()
   if(manual)notify(`已刷新共享池 ${incoming.length} 条 · 登录后开启个人 Astra 精筛`)
   return true
  }
 }catch{}
 return false
}

function watchPrefetch(pf){
 if(!pf)return
 prefetchState=pf
 renderPrefetchBar()
 if(pf.running&&connection?.user){
  clearTimeout(prefetchTimer)
  prefetchTimer=setTimeout(async()=>{
   if(!connection?.user)return
   try{
    const st=await apiRequest(connection.url,'feed/status',{token:connection.token,signal:AbortSignal.timeout(8000)})
    if(st.stats&&connection.info)Object.assign(connection.info,st.stats)
    const next=st.prefetch||{running:false,last_added:0}
    const finishedNew=!next.running&&next.updated_at&&next.updated_at!==lastPrefetchAt&&next.last_added>0
    prefetchState=next
    if(finishedNew){
     lastPrefetchAt=next.updated_at
     renderPrefetchBar(next.last_added)
    }else{
     watchPrefetch(next)
    }
   }catch{}
  },4000)
 }else{
  clearTimeout(prefetchTimer)
 }
}

function renderPrefetchBar(newReady=0){
 const el=document.getElementById('prefetchBar')
 if(!el)return
 if(newReady>0){
  el.hidden=false
  el.className='prefetch-bar ready'
  el.innerHTML=`<span>✨ Astra 刚在后台为你筛好 <b>${newReady}</b> 条新推荐</span><button class="primary" data-do="loadReady">点击载入</button>`
 }else if(prefetchState?.running){
  el.hidden=false
  el.className='prefetch-bar'
  el.innerHTML=`<span>Astra 正在后台按你的偏好预精筛下一批，当前浏览完全不受影响…</span>`
 }else{
  el.hidden=true
  el.innerHTML=''
 }
}

async function refreshFeed(manual=false){
 if(!connection){
  if(manual){
   const ok=await loadPublicPreview(true)
   if(!ok)settings()
  }
  return false
 }
 if(refreshing)return false
 refreshing=true
 updateRefreshUI(true)
 try{
  const data=await apiRequest(connection.url,`feed?limit=24&refresh=${manual?1:0}`,{
   token:connection.token,signal:AbortSignal.timeout(10000)
  })
  if(data.stats&&connection.info){
   Object.assign(connection.info,data.stats,{items:data.stats.user_curated_count||data.stats.raw_count})
  }
  const incoming=(data.items||[]).map((x,i)=>mapServerItem(x,i,manual?'换一批推荐':'精选推荐')).filter(safeArticle)
  if(incoming.length){
   const unique=new Map(incoming.map(item=>[item.url,item]))
   const kept=state.ai.filter(x=>!unique.has(x.url)&&(state.saved.includes(x.url)||state.positive.includes(x.url)))
   state.ai=[...unique.values(),...kept]
   fresh=new Set(manual?incoming.slice(0,12).map(x=>x.url):[])
   try{localStorage.setItem('island-v1',JSON.stringify(state))}catch{}
   offset=0
   if(page()==='discover')render()
  }
  if(data.prefetch){
   if(data.prefetch.updated_at&&!lastPrefetchAt)lastPrefetchAt=data.prefetch.updated_at
   watchPrefetch(data.prefetch)
  }
  if(manual){
   const s=data.stats||{}
   const bg=data.prefetch?.running?' · 后台正在补货':''
   notify(`已秒换一批 · 我的精选 ${s.user_curated_count??incoming.length} 条（共享池 ${s.raw_count??'-'} 条${bg}）`)
  }
  return true
 }catch(ex){
  if(manual)notify(ex.message||'刷新失败，请检查网络连接')
  return false
 }finally{
  refreshing=false
  updateRefreshUI(false)
 }
}

function updateRefreshUI(loading){
 const btn=document.querySelector('[data-do=refresh]')
 if(!btn)return
 btn.disabled=loading
 btn.classList.toggle('spinning',loading)
 const lbl=btn.querySelector('span')
 if(lbl)lbl.textContent=loading?'切换中…':'换一批'
}

async function restoreSession(){
 updateAccountBtn()
 const saved=loadSavedSession()
 if(!saved?.url||!saved?.token){
  await loadPublicPreview(false)
  if(!sessionStorage.getItem('island-login-prompted')){
   sessionStorage.setItem('island-login-prompted','1')
   settings()
  }
  return
 }
 try{
  const url=serverAddress(saved.url)
  const [me,info]=await Promise.all([
   apiRequest(url,'auth/me',{token:saved.token,signal:AbortSignal.timeout(10000)}),
   apiRequest(url,'capabilities',{token:saved.token,signal:AbortSignal.timeout(10000)})
  ])
  connection={url,token:saved.token,user:me.user||saved.user||null,info}
  state.server=url
  if(me.state)applyCloudState(me.state)
  saveSession()
  updateAccountBtn()
  await refreshFeed(false)
  if(page()==='prefs')render()
 }catch{
  connection=null
  saveSession()
  updateAccountBtn()
  await loadPublicPreview(false)
  if(!sessionStorage.getItem('island-login-prompted')){
   sessionStorage.setItem('island-login-prompted','1')
   settings()
  }
 }
}

function settings(){
 const address=connection?.url||defaultServerOrigin()
 const loggedInUser=connection?.user
 const isAdmin=loggedInUser?.role==='admin'||connection?.info?.role==='admin'
 dialog('账号与服务连接',`
 <div id="return-pref"></div>
 ${connection?`<div class="account-box">
  <div><b>${esc(loggedInUser?loggedInUser.username:'管理员令牌')}</b>${isAdmin?' <span class="badge">管理员</span>':''}<small>${esc(status())}</small></div>
  <div class="account-acts">
   ${isAdmin?'<a class="soft" href="admin.html">管理后台 ↗</a>':''}
   <button type="button" class="soft" id="logoutBtn">退出登录</button>
  </div>
 </div>`:''}
 <div class="switcher">
  <button data-pane="account" aria-pressed="true">账号登录</button>
  <button data-pane="token" aria-pressed="false">令牌 / 独立</button>
 </div>
 <form id="config">
 <div id="account-pane">
  <label>服务地址<input type="url" name="url" placeholder="https://island.juelab.com:8480" value="${esc(address)}"></label>
  <label>用户名<input name="username" autocomplete="username" placeholder="如 admin 或 test01"></label>
  <label>密码<input name="password" type="password" autocomplete="current-password" placeholder="至少 6 位"></label>
  <label class="reg-only" hidden>邀请码<small>选填（如服务器已设置）</small><input name="invite" autocomplete="off" placeholder="无邀请码可留空"></label>
  <div class="hint"><span id="authHint">登录后自动同步偏好、收藏与刷新进度</span><button type="button" id="toggleReg">注册新账号</button></div>
 </div>
 <div id="token-pane" hidden>
  <label>服务地址（管理员令牌模式）<input type="url" name="turl" placeholder="https://island.juelab.com:8480" value="${esc(address)}"></label>
  <label>访问令牌<input name="token" type="password" autocomplete="off" placeholder="留空则切回独立模式"></label>
  <div class="divider"></div>
  <b>独立模式 · 个人百炼 Key（选填）</b>
  ${keyField()}
  <p class="note">仅当不连接自建服务时使用个人北京地域 Key。</p>
 </div>
 <p class="error" role="alert"></p>
 <div class="formfoot"><button class="primary"></button>${connection?'':'<button type="button" class="soft" data-do="close">先逛逛</button>'}</div>
 </form>`)
 showReturnSetting()

 const f=$('#config'),submit=f.querySelector('.primary')
 let pane='account',isRegister=false

 function syncPane(){
  $('#account-pane').hidden=pane!=='account'
  $('#token-pane').hidden=pane!=='token'
  f.elements.key.required=false
  f.querySelector('.reg-only').hidden=!isRegister
  $('#toggleReg').textContent=isRegister?'已有账号？去登录':'注册新账号'
  $('#authHint').textContent=isRegister?'注册后自动登录并开启云端偏好同步':'登录后自动同步偏好、收藏与刷新进度'
  submit.textContent=pane==='account'?(isRegister?'注册并登录':'登录并同步'):'保存连接方式'
  for(const btn of modal.querySelectorAll('[data-pane]'))btn.setAttribute('aria-pressed',btn.dataset.pane===pane)
 }

 modal.querySelectorAll('[data-pane]').forEach(btn=>btn.onclick=()=>{
  if(submit.disabled)return
  pane=btn.dataset.pane
  syncPane()
 })
 $('#toggleReg').onclick=()=>{
  isRegister=!isRegister
  syncPane()
 }
 syncPane()

 if($('#logoutBtn'))$('#logoutBtn').onclick=async()=>{
  try{if(connection?.token)await apiRequest(connection.url,'auth/logout',{method:'POST',token:connection.token})}catch{}
  connection=null;apiKey='';saveSession();updateAccountBtn();modal.close();await loadPublicPreview(false);render();notify('已退出登录')
 }

 f.onsubmit=async e=>{
  e.preventDefault()
  const error=f.querySelector('.error')
  error.textContent=''
  try{
   if(pane==='account'){
    const url=serverAddress(f.elements.url.value)
    const username=f.elements.username.value.trim()
    const password=f.elements.password.value
    const invite_code=f.elements.invite.value.trim()
    if(!username||!password)throw Error('请输入用户名和密码')
    submit.disabled=true;submit.textContent=isRegister?'注册中…':'登录中…'
    const res=await apiRequest(url,isRegister?'auth/register':'auth/login',{
     method:'POST',
     body:isRegister?{username,password,invite_code}:{username,password},
     signal:AbortSignal.timeout(12000)
    })
    const info=await apiRequest(url,'capabilities',{token:res.token,signal:AbortSignal.timeout(10000)})
    connection={url,token:res.token,user:res.user,info}
    state.server=url
    if(res.state)applyCloudState(res.state)
    saveSession()
    updateAccountBtn()
    modal.close()
    await refreshFeed(false)
    render()
    notify(`欢迎回来，${res.user.username}`)
   }else{
    const tok=f.elements.token.value.trim()
    if(tok){
     const url=serverAddress(f.elements.turl.value)
     submit.disabled=true;submit.textContent='连接中…'
     const info=await apiRequest(url,'capabilities',{token:tok,signal:AbortSignal.timeout(12000)})
     connection={url,token:tok,user:{id:0,username:info.username||'admin-token',role:info.role||'admin'},info}
     state.server=url
     saveSession()
     modal.close()
     await refreshFeed(false)
     render()
     notify(status())
    }else{
     apiKey=f.elements.key.value.trim()||apiKey
     connection=null
     saveSession()
     modal.close()
     notify('已切换到独立模式')
    }
   }
  }catch(ex){
   error.textContent=ex instanceof TypeError?'连接失败，请确认服务地址与 HTTPS 证书':ex.message
  }finally{
   submit.disabled=false
   syncPane()
  }
 }
}

async function serverItems(query,web,signal){
 const result=await serverCall(connection,query?'search':'discover',{
  q:query,web,topics:state.interests.slice(0,20)
 },signal)
 if(connection?.info){
  connection.info.used=result.used
  if(result.stats)Object.assign(connection.info,result.stats)
 }
 return result.items.map((x,i)=>mapServerItem(x,i,query||'主题探索'))
}

function cover(topic,i){
 const map={'摄影':'camera','编程':'pc','手作':'wood','生活':'book','自然':'forest'}
 return Object.hasOwn(map,topic)?map[topic]:['lake','city','peak','mac','ice','forest'][i%6]
}

function openHistoryImport(){
 if(!connection){
  notify('请先登录账号，再导入观看历史生成云端偏好')
  settings()
  return
 }
 const scripts={
  bilibili:{
   name:'B 站历史页',
   url:'https://www.bilibili.com/account/history',
   code:`(()=>{const a=[],s=new Set();document.querySelectorAll('a[href*="/video/BV"],a.title,.history-record a').forEach(e=>{const t=(e.textContent||'').trim();if(t.length>2&&!s.has(t)){s.add(t);const c=e.closest('li,.history-record,.bili-video-card,[class*="card"],[class*="item"]');const u=c?.querySelector('[class*="name"],[class*="author"],.username')?.textContent?.trim()||'';a.push({title:t.slice(0,80),author:u.slice(0,30),platform:'bilibili'})}});const j=JSON.stringify(a.slice(0,80));try{copy(j);console.log('已复制 '+a.length+' 条到剪贴板')}catch{console.log(j)}return j})()`
  },
  youtube:{
   name:'YouTube 历史页',
   url:'https://www.youtube.com/feed/history',
   code:`(()=>{const a=[],s=new Set();document.querySelectorAll('ytd-video-renderer').forEach(c=>{const t=c.querySelector('#video-title')?.textContent?.trim();if(t&&!s.has(t)){s.add(t);const u=c.querySelector('#channel-name')?.textContent?.trim()||'';a.push({title:t.slice(0,80),author:u.slice(0,30),platform:'youtube'})}});const j=JSON.stringify(a.slice(0,80));try{copy(j);console.log('已复制 '+a.length+' 条到剪贴板')}catch{console.log(j)}return j})()`
  }
 }
 let plat='bilibili',lastProfile=null
 dialog('观看历史一键生成偏好画像',`
 <p class="note">纯只读脚本，仅提取页面可见的视频标题与 UP 主/频道名，<strong>绝不读取 Cookie 或登录凭据</strong>。</p>
 <div class="switcher">
  <button type="button" data-plat="bilibili" aria-pressed="true">B 站历史页</button>
  <button type="button" data-plat="youtube" aria-pressed="false">YouTube 历史页</button>
 </div>
 <ol class="steps-ol">
  <li>打开 <a id="histLink" href="${scripts.bilibili.url}" target="_blank" rel="noreferrer">${scripts.bilibili.name} ↗</a>，向下滚一屏加载更多记录；</li>
  <li>按 <b>F12</b> 切到 <b>Console（控制台）</b>，首次粘贴先输入 <code>allow pasting</code> 回车，再粘贴运行下方只读脚本；</li>
  <li>脚本会自动把提取出的 JSON 复制到剪贴板，粘贴回下方输入框即可。</li>
 </ol>
 <div class="code-box"><pre id="histCode"></pre><button type="button" class="soft" id="copyCodeBtn">复制脚本</button></div>
 <form id="histForm">
  <label>粘贴导出的 JSON（或直接每行粘贴视频标题）<textarea name="raw" rows="4" required placeholder='[{"title":"徒步阿尔卑斯山...","author":"..."}]'></textarea></label>
  <p class="error" id="histErr" role="alert"></p>
  <div class="formfoot"><button class="primary" type="submit">${icon('sparkles',16)}交给 Astra 分析画像</button></div>
 </form>
 <div id="histResult" hidden></div>`)

 function syncPlat(){
  const item=scripts[plat]
  $('#histLink').href=item.url
  $('#histLink').textContent=item.name+' ↗'
  $('#histCode').textContent=item.code
  modal.querySelectorAll('[data-plat]').forEach(b=>b.setAttribute('aria-pressed',b.dataset.plat===plat))
 }
 modal.querySelectorAll('[data-plat]').forEach(b=>b.onclick=()=>{plat=b.dataset.plat;syncPlat()})
 syncPlat()

 $('#copyCodeBtn').onclick=async()=>{
  try{
   await navigator.clipboard.writeText(scripts[plat].code)
   notify('已复制只读脚本，去历史页 F12 控制台粘贴运行即可')
  }catch{
   notify('自动复制受限，请手动选中上方脚本复制')
  }
 }

 $('#histForm').onsubmit=async e=>{
  e.preventDefault()
  const btn=e.target.querySelector('button[type=submit]')
  const err=$('#histErr')
  err.textContent=''
  btn.disabled=true;btn.textContent='Astra 正在分析你的观看画像…'
  try{
   const res=await apiRequest(connection.url,'profile/analyze',{
    method:'POST',token:connection.token,
    body:{raw:e.target.elements.raw.value,platform:plat,apply:false},
    signal:AbortSignal.timeout(55000)
   })
   lastProfile=res.profile
   const p=lastProfile
   const box=$('#histResult')
   box.hidden=false
   box.innerHTML=`<div class="profile-preview">
    <h4>画像解读（已分析 ${p.analyzed_count} 条历史）</h4>
    <p class="quote">${esc(p.summary)}</p>
    <p class="note"><b>推荐关注话题：</b>${p.interests.map(t=>`<span class="chip-tag">${esc(t)}</span>`).join(' ')}</p>
    <p class="note"><b>我想看什么：</b>${esc(p.wish)}</p>
    <p class="note"><b>建议少看：</b>${p.avoid.map(t=>`<span class="chip-tag warn">${esc(t)}</span>`).join(' ')}</p>
    ${p.top_authors?.length?`<p class="note"><b>高频创作者：</b>${esc(p.top_authors.join('、'))}</p>`:''}
    <div class="formfoot"><button type="button" class="primary" id="applyProfileBtn">一键应用到我的偏好</button></div>
   </div>`
   $('#applyProfileBtn').onclick=()=>{
    if(!lastProfile)return
    state.interests=[...new Set([...lastProfile.interests,...state.interests])].slice(0,20)
    state.wish=lastProfile.wish||state.wish
    state.avoid=[...new Set([...lastProfile.avoid,...state.avoid])].slice(0,20)
    state.customTopics=true
    save()
    modal.close()
    render()
    notify('已应用 Astra 画像到云端偏好！点「换一批 / 精筛」立即生效')
   }
  }catch(ex){
   err.textContent=ex.message||'分析失败，请确认粘贴内容有效'
  }finally{
   btn.disabled=false
   btn.innerHTML=icon('sparkles',16)+'交给 Astra 分析画像'
  }
 }
}

function safeArticle(item){
 try{
  const u=new URL(item.url)
  return typeof item.url==='string'&&item.title&&['https:','http:'].includes(u.protocol)&&
   !u.username&&!u.password&&!state.blocked.includes(item.url)
 }catch{return false}
}

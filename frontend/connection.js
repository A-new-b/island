// The access token and personal model key have separate, memory-only lifetimes.
let connection=null,apiKey='',running
function serverAddress(value){
 const u=new URL(value.trim())
 if(!['https:','http:'].includes(u.protocol))throw Error('请填写 http:// 或 https:// 地址')
 if(u.username||u.password||u.search||u.hash)throw Error('请填写不带凭据和参数的服务地址')
 return u.href.replace(/\/$/,'')
}
async function serverCall({url,token},endpoint,body,signal){
 const headers={Authorization:'Bearer '+token}
 if(body)headers['Content-Type']='application/json'
 const res=await fetch(url+'/v1/'+endpoint,{method:body?'POST':'GET',headers,redirect:'error',
  signal,credentials:'omit',cache:'no-store',body:body?JSON.stringify(body):undefined})
 if(!res.ok)throw Error(({401:'访问令牌无效，请重新连接',429:'今日额度用完，可关闭联网搜索',502:'联网搜索暂不可用，请改用订阅'})[res.status]||'服务器请求失败：'+res.status)
 return res.json()
}
function status(){
 if(!connection)return '独立模式'
 const c=connection.info
 return `已连接 · ${c.items} 条订阅内容`+(c.web?` · 联网 ${c.used}/${c.daily_limit}`:'')
}
function settings(){
 const address=connection?.url||state.server||(/^https?:$/.test(location.protocol)?location.origin:'')
 dialog('连接与设置',`
 <div id="return-pref"></div>
 <div class="switcher">
 <button data-pane="local" aria-pressed="${!connection}">独立模式</button>
 <button data-pane="server" aria-pressed="${!!connection}">连接服务</button></div>
 <form id="config">
 <div id="local-pane">
 <b>阿里云百炼 · Qwen Flash</b>
 ${keyField()}
 <p class="note">直接使用自己的北京地域 Key。探索时会把搜索词和偏好发给百炼，按服务商标准计费。<a href="https://help.aliyun.com/zh/model-studio/get-api-key" target="_blank" rel="noreferrer">获取 Key ↗</a></p>
 </div>
 <div id="server-pane">
 <b>Island Server</b>
 <label>服务地址<input type="url" name="url" placeholder="https://island.example.com" value="${esc(address)}"></label>
 <label>访问令牌<input name="token" type="password" autocomplete="off" placeholder="${connection?'留空沿用当前令牌':'由服务管理员提供，非模型 Key'}"></label>
 <p class="note">仅连接信任的服务。服务器接收搜索词与所选话题，不接收收藏、反馈或个人模型 Key。${connection?esc(status()):''}</p>
 </div>
 <p class="note">只记住地址。密钥与访问令牌在页面重载后清除。</p>
 <p class="error" role="alert"></p>
 <div class="formfoot"><button class="primary"></button>${apiKey||connection?'<button type="button" id="forget">断开并清除凭据</button>':''}</div>
 </form>`)
 showReturnSetting()
 const f=$('#config'),submit=f.querySelector('.primary')
 function tab(server){
  $('#server-pane').hidden=!server
  $('#local-pane').hidden=server
  f.elements.key.required=false
  f.elements.url.disabled=!server
  f.elements.url.required=server
  submit.textContent=server?'验证并连接':'使用独立模式'
  for(const btn of modal.querySelectorAll('[data-pane]'))btn.setAttribute('aria-pressed',server===(btn.dataset.pane==='server'))
 }
 modal.querySelectorAll('[data-pane]').forEach(btn=>btn.onclick=()=>{if(!submit.disabled)tab(btn.dataset.pane==='server')})
 tab(!!connection)
 f.onsubmit=async e=>{
  e.preventDefault()
  const error=f.querySelector('.error')
  try{
   if(!f.elements.url.disabled){
    const url=serverAddress(f.elements.url.value)
    const token=f.elements.token.value.trim()||(connection?.url===url&&connection.token)
    if(!token)throw Error('请输入此服务的访问令牌')
    submit.disabled=true;submit.textContent='连接中…'
    const info=await serverCall({url,token},'capabilities',null,AbortSignal.timeout(12000))
    if(!f.isConnected||!modal.open)return
    if(typeof info.web!=='boolean'||!Number.isInteger(info.items))throw Error('服务不兼容')
    connection={url,token,info}
    state.server=url;save()
    try{
     const feed=await serverCall(connection,'items?limit=48',null,AbortSignal.timeout(12000))
     const incoming=(feed.items||[]).map((x,i)=>mapServerItem(x,i,'后端内容库')).filter(safeArticle)
     if(incoming.length){
      const unique=new Map(incoming.map(item=>[item.url,item]))
      const kept=state.ai.filter(x=>!unique.has(x.url))
      state.ai=[...unique.values(),...kept.filter((x,i)=>i<48||state.saved.includes(x.url)||state.positive.includes(x.url))]
      save()
      if(page()==='discover')render()
     }
    }catch{}
   }else{
    apiKey=f.elements.key.value.trim()||apiKey
    connection=null
   }
   modal.close();notify(status())
  }catch(ex){
   error.textContent=ex instanceof TypeError?'连接失败，请确认地址、证书与跨域设置':ex.message
  }finally{submit.disabled=false;tab(!f.elements.url.disabled)}
 }
 if($('#forget'))$('#forget').onclick=()=>{
  apiKey='';connection=null;delete state.server;save();modal.close();notify('已清除凭据')
 }
}
function resolveMedia(path){
 if(!path||typeof path!=='string')return ''
 if(/^https?:\/\//i.test(path))return path
 if(path.startsWith('/')&&connection?.url)return connection.url+path
 return ''
}
function mapServerItem(x,i,queryLabel){
 const originMap={rss:'订阅源',bilibili:'B 站入库',web:'联网搜索'}
 return {
  title:String(x.title||''),url:x.url,topic:String(x.topic||'探索').slice(0,22),
  reason:String(x.reason||'点击查看原文'),description:String(x.description||''),
  style:String(x.style||'作品').slice(0,22),
  origin:originMap[x.origin]||'内容库',query:queryLabel||'主题探索',
  author:String(x.author||''),duration:Number(x.duration||0),
  cover:resolveMedia(x.cover),
  images:Array.isArray(x.images)?x.images.map(resolveMedia).filter(Boolean):[],
  photo:cover(x.topic,i)
 }
}
async function serverItems(query,web,signal){
 const result=await serverCall(connection,query?'search':'discover',{
  q:query,web,topics:state.interests.slice(0,20)
 },signal)
 connection.info.used=result.used
 return result.items.map((x,i)=>mapServerItem(x,i,query||'主题探索'))
}
function cover(topic,i){
 const map={'摄影':'camera','编程':'pc','手作':'wood','生活':'book','自然':'forest'}
 return Object.hasOwn(map,topic)?map[topic]:['lake','city','peak','mac','ice','forest'][i%6]
}
function safeArticle(item){
 try{
  const u=new URL(item.url)
  return typeof item.url==='string'&&item.title&&['https:','http:'].includes(u.protocol)&&
   !u.username&&!u.password&&!state.blocked.includes(item.url)
 }catch{return false}
}

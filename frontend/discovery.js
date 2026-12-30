// One discovery session. Searches and similar works don't replace the underlying feed.
let serverOffset=0, refreshing=false, matches=[]
function fromServer(x,i){
 const topic=String(x.topic||'探索').slice(0,22)
 return {id:String(x.id||''),title:String(x.title||''),url:x.url,topic,
  reason:String(x.reason||'点击查看原文'),style:String(x.style||'作品').slice(0,22),
  origin:x.origin==='rss'?'订阅源':'联网搜索',published:String(x.published||''),
  kind:x.kind, match:String(x.match||''),photo:cover(topic,i)}
}

function keep(items){
 const found=new Map(items.filter(safeArticle).map(x=>[x.url,x]))
 const past=state.ai.filter(x=>!found.has(x.url))
 state.ai=[...found.values(),...past.filter((x,i)=>i<72||state.saved.includes(x.url)||state.positive.includes(x.url))]
 save()
 return [...found.values()]
}

async function serverBatch(path,params,signal){
 const service=connection
 const result=await serverCall(service,path,params,signal)
 if(service!==connection||signal.aborted)throw new Error('连接已更换')
 service.info.used=result.used
 return {...result,items:result.items.map(fromServer).filter(safeArticle)}
}

async function refreshFeed(){
 if(!connection||refreshing)return
 refreshing=true
 const btn=$('[data-do=refresh]')
 if(btn)btn.disabled=true
 try{
  const result=await serverBatch('discover',{topics:state.interests.slice(0,20),offset:serverOffset,
   limit:24,web:false},AbortSignal.timeout(12000))
  serverOffset=result.next_offset||0
  if(!result.items.length){
   notify('订阅库暂时没有新内容，保留当前列表')
   return
  }
  keep(result.items)
  fresh=new Set(result.items.map(x=>x.url))
  if(page()==='discover'&&!modal.open){
   offset=0;render()
  }
  notify('已载入 '+fresh.size+' 条订阅作品')
 }catch(e){notify('暂时无法刷新，仍可浏览本地内容')}
 finally{refreshing=false;if(btn)btn.disabled=false}
}

function resultsList(items){
 return items.map(x=>`<article class="hit" data-url="${esc(x.url)}">
  <a href="${esc(x.url)}" rel="noopener noreferrer" target="_blank" class="result">
    <img src="${photoSrc(x.photo)}" alt="">
    <div>${esc(x.title)}<small>${esc(sourceOf(x))} · ${esc(x.match||typeOf(x))}</small></div>
  </a>
  <button class="ic ${state.saved.includes(x.url)?'marked':''}" data-do="save-hit" aria-label="收藏" aria-pressed="${state.saved.includes(x.url)}">${icon('bookmark',18)}</button>
 </article>`).join('')
}

function similar(seed){
 const related=all().filter(x=>x.url!==seed.url&&x.topic===seed.topic&&!state.blocked.includes(x.url)
   &&!['订阅','探索'].includes(x.topic))
 matches=related
 const canSearch=connection?.info.similar
 dialog('找相似',`<p class="seed">${esc(seed.title)}</p>
  <div class="switcher"><button data-scope="all" aria-pressed="true">不限来源</button>
  <button data-scope="same" aria-pressed="false">仅同站</button></div>
  <div id="matches"></div>
  ${canSearch?'<button id="lookup" class="soft">再查订阅库</button><p class="note">会向已连接的服务发送这条作品的标题和话题，不消耗联网额度。</p>':''}
  <button class="entry" id="moreLike">用这个主题探索 ↗</button>`)
 const list=$('#matches')
 let same=false
 const show=()=>{
  const visible=related.filter(x=>!same||sourceOf(x)===sourceOf(seed))
  list.innerHTML=visible.length?resultsList(visible):'<p class="note">没有找到相似作品，试试换个来源。</p>'
 }
 show()
 for(const tab of modal.querySelectorAll('[data-scope]'))tab.onclick=()=>{
  same=tab.dataset.scope==='same'
  for(const b of modal.querySelectorAll('[data-scope]'))b.setAttribute('aria-pressed',b===tab)
  show()
 }
 $('#moreLike').onclick=()=>explore(seed.topic==='订阅'?seed.title:seed.topic)
 const lookup=$('#lookup')
 if(lookup)lookup.onclick=async()=>{
  lookup.disabled=true
  lookup.textContent='正在查找…'
  try{
   const result=await serverBatch('similar',{q:seed.title.slice(0,240),
    topics:seed.topic==='订阅'?[]:[seed.topic],limit:12},AbortSignal.timeout(12000))
   if(!lookup.isConnected||!modal.open)return
   const extra=result.items.filter(x=>x.url!==seed.url&&x.title!==seed.title&&!related.some(a=>a.url===x.url))
   related.push(...extra)
   show()
   lookup.textContent='订阅库新增 '+extra.length+' 条'
  }catch{
   lookup.textContent='暂时无法连接，重试'
   lookup.disabled=false
  }
 }
}

async function sourcesInfo(){
 const service=connection
 dialog('订阅库状态','<div id="source-state" role="status">正在读取…</div>')
 const area=$('#source-state')
 try{
  const data=await serverCall(service,'sources',null,AbortSignal.timeout(10000))
  area.innerHTML=`<p class="note">Island Server ${esc(service.info.version)} · 每 ${Math.round(data.interval/60)} 分钟刷新</p>`+
   data.feeds.map(f=>`<div class="row"><span>${esc(f.host)}<small>${f.last_success?'上次成功 '+new Date(f.last_success).toLocaleString('zh-CN'):'未更新'}</small></span>
   <b>${f.status==='ok'?f.count+' 条':f.status==='pending'?'首次同步中':'未更新 · 保留 '+Number(f.count)+' 条'}</b></div>`).join('')+
   `<p class="note">可用联网额度：${service.info.web?Math.max(0,service.info.daily_limit-service.info.used)+' 次':'未启用'}。刷新订阅库无需联网额度。</p>`
 }catch{area.textContent='未能读取来源，请检查服务版本和连接。'}
}

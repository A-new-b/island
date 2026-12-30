const $=s=>document.querySelector(s)
const root=$('#app'), modal=$('#dialog')
const esc=s=>String(s).replaceAll('&','&amp;').replaceAll('<','&lt;').replaceAll('>','&gt;').replaceAll('"','&quot;')
const routes={discover:['发现','compass'],saved:['收藏','bookmark'],prefs:['偏好','sliders-horizontal']}
const defaults={interests:[],wish:'喜欢真实的创作过程、亲身实践和有用的生活经验。',avoid:['贩卖焦虑','营销软文','标题党','AI 流水文'],blocked:[],less:[],saved:[],ai:[],positive:[]}
const photoSrc=name=>'assets/'+name+'.jpg'
let state={...defaults}
try { Object.assign(state,JSON.parse(localStorage.getItem('island-v1'))) } catch {}
// Older installs pre-selected the same five topics on every device.
if(!state.customTopics&&state.interests.join('/')==='摄影/编程/生活/自然/手作')state.interests=[]
let kind='全部',source='全部',offset=0,keyword='',timer,undo
const page=()=>Object.hasOwn(routes,location.hash.slice(1)) ? location.hash.slice(1) : 'discover'
const all=()=>{
 const kept=new Set(state.ai.map(x=>x.url))
 return [...state.ai,...library.filter(x=>!kept.has(x.url))]
}
function save(){
 try {localStorage.setItem('island-v1',JSON.stringify(state))}
 catch {notify('浏览器未允许保存，改动仅在本页有效')}
}
function notify(msg,action){
 clearTimeout(timer)
 undo=action
 $('#toast').innerHTML=esc(msg)+(undo?'<button data-do="undo">撤销</button>':'')
 $('#toast').className='show'
 timer=setTimeout(()=>$('#toast').className='',3600)
}
function sourceOf(x){
 const host=new URL(x.url).hostname.replace(/^www\./,'')
 const platforms={'bilibili.com':'哔哩哔哩','youtube.com':'YouTube','youtu.be':'YouTube','sspai.com':'少数派','ruanyifeng.com':'阮一峰的网络日志','zhihu.com':'知乎','github.com':'GitHub','xiaohongshu.com':'小红书','douyin.com':'抖音'}
 return platforms[Object.keys(platforms).find(k=>host===k||host.endsWith('.'+k))]||host
}
const typeOf=x=>x.kind==='video'|| /^(YouTube|抖音)$/.test(sourceOf(x))||new URL(x.url).pathname.includes('/video/')?'视频':'图文'
function mark(name){
 if(name==='哔哩哔哩')return '<svg width="19" height="19" viewBox="0 0 20 20" stroke="#ef6490" fill="none" stroke-width="1.9" stroke-linecap="round"><rect x="1.8" y="5" width="16.4" height="12.5" rx="3"/><path d="M6 2l3 3m5-3l-3 3m-4 5v2m6-2v2"/></svg>'
 if(name==='YouTube')return '<svg width="20" height="16" viewBox="0 0 20 16"><rect x="0" y="1" width="20" height="14" rx="4" fill="#ef3833"/><path fill="white" d="M8 5v6l5-3z"/></svg>'
 if(name==='少数派')return '<svg width="18" height="18" viewBox="0 0 20 20"><circle cx="10" cy="10" r="10" fill="#ce3835"/><ellipse cx="10" cy="10" rx="6.5" ry="3" transform="rotate(-40 10 10)" fill="none" stroke="white" stroke-width="1.2"/><circle cx="10" cy="10" r="1.9" fill="white"/></svg>'
 return icon('globe',16)
}
function card(x){
 const name=sourceOf(x),saved=state.saved.includes(x.url),video=typeOf(x)==='视频'
 const liked=state.positive.includes(x.url)
 return `<article class="card" data-url="${esc(x.url)}">
  <a href="${esc(x.url)}" target="_blank" rel="noopener noreferrer">
    <div class="photo"><img alt="" src="${photoSrc(x.photo)}">${video?`<span aria-label="视频">${icon('play',13)}</span>`:''}</div>
    <div class="copy">${x.match?'<span class="match">'+esc(x.match)+'</span>':''}<h2>${esc(x.title)}</h2><p>${esc(x.reason)}</p></div>
  </a>
  <div class="foot">
   <button class="see-more" data-do="similar" aria-label="找相似作品">找相似</button>
   <button data-do="why" class="meta" title="查看推荐理由" aria-label="${esc(name)} · 查看推荐理由">${mark(name)}<span>${esc(name)}</span></button>
   <button class="ic ${liked?'marked':''}" data-do="worth" aria-label="值得看" title="值得看" aria-pressed="${liked}">${icon('heart',18)}</button>
   <button class="ic ${saved?'marked':''}" data-do="save" aria-label="${saved?'取消收藏':'收藏'}" aria-pressed="${saved}">${icon('bookmark',19)}</button>
   <button class="ic" data-do="more" aria-label="更多操作">${icon('ellipsis',18)}</button>
  </div>
 </article>`
}
const button=(doit,txt,sym,cl='')=>`<button class="${cl}" data-do="${doit}">${sym?icon(sym,17):''}${txt}</button>`
function empty(title,desc,act){
 return `<div class="empty">${icon('waves',36)}<h2>${title}</h2><p>${desc}</p>${act}</div>`
}
let fresh=new Set()
const styleKey=x=>x.topic+' · '+x.style
function learning(){
 const works=all().filter(x=>!state.blocked.includes(x.url))
 const liked=works.filter(x=>state.positive.includes(x.url))
 const topics=new Map()
 for(const x of liked){
  if(!['探索','订阅'].includes(x.topic))topics.set(x.topic,(topics.get(x.topic)||0)+1)
 }
 return {topics,styles:new Set(liked.map(styleKey))}
}
function getFeed(){
 const learned=learning()
 const score=x=>{
  let value=state.interests.some(i=>(x.topic+x.title+x.reason).toLowerCase().includes(i.toLowerCase()))?3:0
  // Feedback prioritizes other works with the same characteristics, not repeated views.
  const seen=Number(state.positive.includes(x.url))
  value+=Math.min(3,Math.max(0,(learned.topics.get(x.topic)||0)-seen))
  if(!seen&&learned.styles.has(styleKey(x)))value++
  if(state.less.includes(styleKey(x))||state.less.includes(x.style))value-=5
  if(state.avoid.some(word=>x.title.includes(word)))value-=4
  return value+(fresh.has(x.url)?2:0)
 }
 return (page()==='saved'?state.saved.map(u=>all().find(x=>x.url===u)).filter(Boolean)
   :all().filter(x=>!state.blocked.includes(x.url)).sort((a,b)=>score(b)-score(a)))
  .filter(x=> (kind==='全部'||typeOf(x)===kind)&&(source==='全部'||sourceOf(x)===source))
}
function render(){
 const current=page(),isSaved=current==='saved'
 document.title='孤岛 Island · '+routes[current][0]
 $('nav').innerHTML=Object.entries(routes).map(([key,[n,i]])=>`<a href="#${key}" ${key===current?'aria-current="page"':''}>${icon(i,19)}${n}</a>`).join('')
 $('nav a').insertAdjacentHTML('afterend','<button class="nav-ai" data-do="explore">'+icon('sparkles',19)+'探索</button>')
 if(current==='prefs'){prefs();return}
 const date=new Date().toLocaleDateString('zh-CN',{month:'long',day:'numeric',weekday:'long'}).replace('星期','　星期')
 const feed=getFeed()
 const hero=isSaved?`<div class="heading"><h1>我的收藏</h1><p>随时回来，慢慢看。</p></div>`:
 `<section class="hero"><div class="date">${date}</div><h1>今日推荐</h1><p>世界自有它的节奏，<span>你也有你的。</span></p></section>`
 const body=isSaved?feed:feed.slice(0,12+offset)
 const remaining=feed.length-body.length
 const chips=['全部','视频','图文'].map(k=>`<button data-kind="${k}" aria-pressed="${kind===k}">${k==='全部'&&!isSaved?'推荐':k}</button>`)
 root.innerHTML=hero+`
 <div class="bar">
  <div class="formats">${chips.join('')}</div>
  <div class="filters">
   ${!isSaved&&connection?button('refresh',serverOffset?'下一批':'刷新','refresh-cw','feed-refresh'):''}
   <button class="sources" data-do="filter" aria-label="筛选来源"><span>${esc(source==='全部'?'全部来源':source)}</span>${icon('chevron-right',15)}</button>
  </div>
 </div>
 ${body.length?`<div class="grid">${body.map(card).join('')}</div>
 <div class="end">${remaining?button('expand','再看 '+Math.min(12,remaining)+' 条',null,'soft'):isSaved?'已收藏 '+feed.length+' 条':(state.ai.length?'探索结果与岛上选集 · 主题配图':'岛上选集 · 主题配图')}</div>`:
 isSaved&&!state.saved.length ?empty('还没有收藏','看到喜欢的内容，点开「…」就能收藏。','<a class="primary" href="#discover">去发现</a>'):
 empty('没有符合条件的内容','试试其他来源，或用 AI 探索寻找新内容。',button('reset','查看全部',null,'primary')+button('explore','AI 探索','sparkles'))}`
 layoutFeed()
}
function dialog(title,body){
 modal.innerHTML=`<div class="modal-title"><h2 id="dialogTitle">${title}</h2><button data-do="close" aria-label="关闭" class="ic">${icon('x')}</button></div>${body}`
 if(!modal.open)modal.showModal()
 modal.scrollTop=0
}
function entry(label,desc,act,sym){
 return `<button class="entry" data-do="${act}">${icon(sym)}<span><b>${label}</b><small>${desc}</small></span>${icon('chevron-right',17)}</button>`
}
function prefs(){
 root.innerHTML=`<section class="prefs">
 <div class="heading"><h1>我的偏好</h1><p>你决定看什么。打开一条内容，不会改变你的长期偏好。</p></div>
 <form id="preferences" class="panel">
 <h3>我想多看 <small>选填</small></h3>
 <p class="note">不填也能直接看。点作品旁的心形，孤岛会在这台设备上多推荐类似内容。${learning().topics.size?'最近学到：'+esc([...learning().topics.keys()].slice(0,5).join('、'))+'。':''}</p>
 <div id="interests" class="chips"></div>
 <div class="inputline"><input id="addInterest" maxlength="22" placeholder="添加话题，例如城市漫步" aria-label="添加话题">${button('add','添加','plus','soft').replace('<button','<button type="button"')}</div>
 <h3>我想看什么</h3>
 <textarea name="wish" rows="3" maxlength="420" placeholder="比如，喜欢摄影实拍，不想看器材导购。">${esc(state.wish)}</textarea>
 <h3>希望少看</h3>
 <div id="avoid" class="chips"></div>
 <p class="note">话题会影响选集排序。具体描述和希望少看的内容用于下次 AI 探索。</p>
 <div class="formfoot"><button class="primary" type="submit">保存偏好</button><button type="submit" name="go">保存并探索</button></div>
 </form>
 <div class="panel">${entry('连接与设置','服务地址、凭据与返回方式','settings','settings')}${entry('反馈记录',`值得看 ${state.positive.length} 条 · 已隐藏 ${state.blocked.length} 条 · 已减少 ${state.less.length} 种表达`,'feedback','history')}</div></section>`
 const chosen=new Set(state.interests),avoid=new Set(state.avoid)
 const list=new Set(chosen)
 function chips(el,options,set){
  el.innerHTML=[...options].map(x=>`<button type="button" aria-pressed="${set.has(x)}">${esc(x)}</button>`).join('')
  el.onclick=e=>{
   if(!e.target.matches('button'))return
   const x=e.target.textContent
   set.has(x)?set.delete(x):set.add(x)
   e.target.setAttribute('aria-pressed',set.has(x))
  }
 }
 chips($('#interests'),list,chosen)
 chips($('#avoid'),[...defaults.avoid,'引战对立','器材攀比'],avoid)
 const input=$('#addInterest')
 function add(){
  if(!input.value.trim())return
  chosen.add(input.value.trim());list.add(input.value.trim())
  input.value=''
  chips($('#interests'),list,chosen)
 }
 input.onkeydown=e=>{if(e.key==='Enter'&&!e.isComposing){e.preventDefault(); add()}}
 $('[data-do=add]').onclick=add
 $('#preferences').onsubmit=e=>{
  e.preventDefault();add()
  state.interests=[...chosen];state.customTopics=true
  state.avoid=[...avoid]
  state.wish=e.target.elements.wish.value.trim()
  save()
  fresh.clear()
  if(e.submitter?.name==='go')explore()
  else notify('偏好已保存')
 }
}
function paintSaved(btn,url){
 const saved=state.saved.includes(url)
 btn.classList.toggle('marked',saved)
 btn.setAttribute('aria-pressed',saved)
 btn.setAttribute('aria-label',saved?'取消收藏':'收藏')
}
function toggleSaved(item){
 const url=item.url
 const was=state.saved.includes(url)
 if(!was&&!all().some(x=>x.url===url))state.ai.unshift(item)
 state.saved=was?state.saved.filter(x=>x!==url):[url,...state.saved]
 save()
 notify(was?'已取消收藏':'已加入收藏')
}
let selected
function feedback(){
 const rows=state.positive.map(url=>[all().find(x=>x.url===url)?.title||url,'positive',url]).concat(state.less.map(t=>[t,'less',t])).concat(state.blocked.map(url=>[all().find(x=>x.url===url)?.title||url,'blocked',url]))
 dialog('反馈记录',rows.length?rows.map(([txt,list,val])=>`<div class="row"><span>${list==='positive'?'值得看：':list==='less'?'少看：':'隐藏：'}${esc(txt)}</span><button data-list="${list}" data-val="${esc(val)}">恢复</button></div>`).join(''):'<p class="note">还没有隐藏内容或减少过某种表达。</p>')
}
function hide(style){
 const oldBlocked=state.blocked,oldLess=state.less
 state.blocked=[...new Set([...state.blocked,selected.url])]
 if(style)state.less=[...new Set([...state.less,styleKey(selected)])]
 modal.close();save();render()
 notify(style?'保留话题，减少「'+selected.style+'」':'已隐藏这条内容',()=>{
  state.blocked=oldBlocked;state.less=oldLess;save();render()
 })
}
// Keep DOM/tab order consistent with the visible waterfall, even after resizing.
const compact=matchMedia('(min-width: 340px) and (max-width: 740px)')
const observer=new ResizeObserver(entries=>{
 if(!compact.matches)return
 for(const {target} of entries)spanCard(target)
})
function spanCard(card){
 card.style.gridRowEnd='span '+Math.ceil((card.offsetHeight+10)/4)
}
function layoutFeed(){
 observer.disconnect()
 for(const card of root.querySelectorAll('.card')){
  if(compact.matches){
   spanCard(card)
   observer.observe(card)
  }else card.style.gridRowEnd=''
 }
}
compact.addEventListener('change',layoutFeed)
function filter(){
 const feed=page()==='saved'?all().filter(x=>state.saved.includes(x.url)):all().filter(x=>!state.blocked.includes(x.url))
 const names=[...new Set(feed.map(sourceOf))]
 dialog('内容来源', ['全部',...names].map(n=>`<button class="row source" data-source="${esc(n)}" aria-pressed="${n===source}">
  ${n==='全部'?'':mark(n)}<span>${esc(n==='全部'?'全部来源':n)}</span>${n===source?icon('check',17):''}</button>`).join(''))
}
function search(){
 dialog(page()==='saved'?'搜索我的收藏':'搜索岛上内容',`<input id="keyword" aria-label="搜索内容" placeholder="搜索标题、来源、话题…" autofocus><div id="results"></div>`)
 const input=$('#keyword')
 input.oninput=()=>{
  keyword=input.value.trim()
  const results=all().filter(x=>(page()==='saved'?state.saved.includes(x.url):!state.blocked.includes(x.url))&&[x.title,x.topic,x.reason,sourceOf(x)].join(' ').toLowerCase().includes(keyword.toLowerCase()))
  $('#results').innerHTML=`<p class="note">${results.length?'找到 '+results.length+' 条':'没有匹配的内容'} · <button data-do="websearch">去 AI 探索</button></p>`+results.map(x=>`<a class="result" href="${esc(x.url)}" target="_blank" rel="noopener noreferrer"><img src="${photoSrc(x.photo)}" alt=""><div>${esc(x.title)}<small>${esc(sourceOf(x))} · ${esc(x.topic)}</small></div>${icon('arrow-up-right',16)}</a>`).join('')
 }
 input.oninput()
}
function reset(){
 offset=0;kind=source='全部'
}
function navigate(){
 modal.close()
 reset();render()
 window.scrollTo(0,0)
}
window.addEventListener('hashchange',navigate)
document.addEventListener('keydown',e=>{
 if((e.metaKey||e.ctrlKey)&&e.key.toLowerCase()==='k'&&!modal.open){
  e.preventDefault()
  search()
 }
})
$('[data-do=search]').innerHTML=icon('search',21)
$('[data-do=settings]').innerHTML=icon('settings',21)
$('[data-do=explore]').innerHTML=icon('sparkles',17)+'AI 探索'
modal.addEventListener('click',e=>{
 const r=modal.getBoundingClientRect()
 if(e.target===modal&&(e.clientX<r.left||e.clientX>r.right||e.clientY<r.top||e.clientY>r.bottom))modal.close()
})
document.addEventListener('click',e=>{
 const b=e.target.closest('button')
 if(!b)return
 const article=b.closest('article')
 if(article)selected=(article.classList.contains('hit')?matches:all()).find(x=>x.url===article.dataset.url)
 if(b.dataset.kind||b.dataset.source){
  if(b.dataset.source){source=b.dataset.source;modal.close()}
  if(b.dataset.kind)kind=b.dataset.kind
  offset=0;render();return
 }
 if(b.dataset.list){
  state[b.dataset.list]=state[b.dataset.list].filter(x=>x!==b.dataset.val);save();prefs();feedback();return
 }
 switch(b.dataset.do){
  case 'close':modal.close();break
  case 'search':search();break
  case 'refresh':refreshFeed();break
  case 'source-status':sourcesInfo();break
  case 'similar':similar(selected);break
  case 'filter':filter();break
  case 'settings':settings();break
  case 'explore':explore();break
  case 'websearch':explore(keyword);break
  case 'reset':modal.close();reset();render();break
  case 'feedback':feedback();break
  case 'undo':undo?.();$('#toast').className='';break
  case 'expand':offset+=12;render();break
  case 'worth':{
   const u=selected.url,was=state.positive.includes(u)
   state.positive=was?state.positive.filter(url=>url!==u):[u,...state.positive].slice(0,80)
   save()
   b.classList.toggle('marked',!was)
   b.setAttribute('aria-pressed',!was)
   notify(was?'已撤销反馈':'值得看 · 下次优先类似内容')
   break
  }
  case 'save-hit':{
   toggleSaved(selected)
   paintSaved(b,selected.url)
   const target=[...root.querySelectorAll('.card')].find(c=>c.dataset.url===selected.url)
   if(target)paintSaved(target.querySelector('[data-do=save]'),selected.url)
   return
  }
  case 'bookmark':
  case 'save':{
   const target=article?.querySelector('[data-do=save]')||[...root.querySelectorAll('.card')].find(c=>c.dataset.url===selected.url)?.querySelector('[data-do=save]')
   if(modal.open)modal.close()
   toggleSaved(selected)
   if(page()==='saved')render()
   else if(target)paintSaved(target,selected.url)
   break
  }
  case 'more':
   dialog('作品选项',`<p class="quote">${esc(selected.title)}</p>
   ${entry('找相似','从这件作品出发，发现相关内容','similar','compass')}
   ${entry(state.saved.includes(selected.url)?'取消收藏':'收藏作品','保存在本机的收藏页','bookmark','bookmark')}
   ${entry('推荐理由','查看内容介绍与推荐依据','why','sparkles')}
   ${entry('保留话题，换种讲法','少看「'+esc(selected.style)+'」，保留「'+esc(selected.topic)+'」','style','sliders-horizontal')}
   ${entry('不再显示此条','只隐藏这一条，不影响你的兴趣','hide','eye-off')}
   ${entry('调整长期偏好','修改喜欢的话题和希望少看的内容','prefs','pen-line')}`)
   break
  case 'style':hide(true);break
  case 'hide':hide(false);break
  case 'prefs':modal.close();location.hash='prefs';break
  case 'why':{
   const {style,topic:t,origin,query,reason,match}=selected
   const similar=all().some(p=>p.url!==selected.url&&p.topic===t&&state.positive.includes(p.url)&&!state.blocked.includes(p.url))
   const why=state.interests.includes(t)?'你选择了「'+t+'」作为感兴趣的话题。':similar?'你标记过类似的作品值得看。':'这条内容来自'+(origin||query?(origin||'联网搜索')+'。':'岛上体验选集。')
   dialog('推荐理由',`<p class="quote">${esc(why)}${esc(reason)}</p>
    <p class="note">${esc(style)} · ${match?esc(match)+' · ':''}${query||origin?'内容以原站为准':'编辑选集，依据本地偏好排序'}。配图仅示意。</p>${entry('调整这条推荐','隐藏此条，或保留话题换种讲法','more','sliders-horizontal')}`)
   break
  }
 }
})
render()
restorePosition()

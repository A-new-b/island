let overlay=null
function nativeStatus(enabled){
 overlay=!!enabled
 if(document.querySelector('#return-pref'))showReturnSetting()
}
function showReturnSetting(){
 const box=document.querySelector('#return-pref')
 if(!box||overlay===null)return
 box.innerHTML=`<button type="button" class="entry" aria-pressed="${overlay}">
 <img width="45" src="assets/logo.svg" alt=""><span><b>返回孤岛 · 悬浮窗</b><small>${overlay?(window.islandDesktop?'点按返回，拖动左侧手柄移位':'点图标返回，拖动移位，长按关闭'):'启用后，打开作品时显示返回图标'}</small></span>
 <em>${overlay?'已开启':'开启'}</em></button>`
 box.querySelector('button').onclick=()=>{
  if(window.islandDesktop)window.islandDesktop.setOverlay(!overlay)
  else location.href='island://overlay/'+(overlay?'off':'on')
 }
}
let outboundItem
// Only local assets run in the Android WebView. Links open with the OS.
function rememberPosition(event){
 const link=event.target.closest('.card a,.result')
 if(!link)return
 const url=link.getAttribute('href')
 outboundItem=[...all(),...matches].find(item=>item.url===url)
 const snapshot={page:page(),kind,source,offset,fresh:[...fresh],y:scrollY,
                 url:link.getAttribute('href'),timestamp:Date.now()}
 try{sessionStorage.setItem('lastCard',JSON.stringify(snapshot))}catch{}
 if(overlay!==null)link.target='_self'
 if(window.islandDesktop)link.target='_blank'
}
document.addEventListener('click',rememberPosition,true)
function restorePosition(){
 let s
 try{s=JSON.parse(sessionStorage.getItem('lastCard'));sessionStorage.removeItem('lastCard')}catch{}
 if(!s||s.page!==page()||Date.now()-s.timestamp>86400000)return
 kind=s.kind;source=s.source;offset=s.offset;fresh=new Set(s.fresh)
 render()
 requestAnimationFrame(()=>scrollTo(0,s.y))
}
if(window.islandDesktop){
 window.islandDesktop.onOverlay(nativeStatus)
 window.islandDesktop.onSave(url=>{
  const item=outboundItem
  if(!item||new URL(item.url).href!==url)return
  if(!state.saved.includes(item.url))toggleSaved(item)
  for(const card of document.querySelectorAll('article[data-url]')){
   if(card.dataset.url===item.url)paintSaved(card.querySelector('[data-do=save],[data-do=save-hit]'),item.url)
  }
  window.islandDesktop.saved(true)
 })
}

const { app, BrowserWindow, ipcMain, net, protocol, screen, shell, session } = require('electron')
const path = require('node:path')
const fs = require('node:fs')
const { pathToFileURL } = require('node:url')

protocol.registerSchemesAsPrivileged([{scheme:'island', privileges:{
  standard:true, secure:true, supportFetchAPI:true, corsEnabled:true
}}])
const local = path.join(__dirname, 'web')
const web = fs.existsSync(local) ? local : path.resolve(__dirname, '../frontend')
let main, bubble, outbound, enabled = true

function showMain(){
  if(main.isMinimized())main.restore()
  main.show()
  main.focus()
  bubble?.hide()
}

function floatButton(){
  if(!bubble){
    const { x, y, width, height } = screen.getDisplayMatching(main.getBounds()).workArea
    bubble = new BrowserWindow({
      width:176,height:68,x:x+width-188,y:y+Math.round(height*.4),frame:false,
      focusable:false,transparent:true,resizable:false,alwaysOnTop:true,
      skipTaskbar:true,show:false,hasShadow:false,
      webPreferences:{preload:path.join(__dirname,'bubble.cjs'),sandbox:true}
    })
    bubble.webContents.setWindowOpenHandler(()=>({action:'deny'}))
    bubble.webContents.on('will-navigate',e=>e.preventDefault())
    bubble.on('closed',()=>{bubble=null})
    bubble.loadFile(path.join(__dirname,'bubble.html'))
  }
  bubble.webContents.send('saved',false)
  bubble.showInactive()
}

async function read(url){
  const link=new URL(url)
  if(!['http:','https:'].includes(link.protocol)||link.username||link.password)return
  try {
    await shell.openExternal(link.href)
    if(enabled&&!main.isDestroyed()){
      outbound=link.href
      floatButton()
    }
  } catch { if(!main.isDestroyed())showMain() }
}

app.whenReady().then(()=>{
  const config=path.join(app.getPath('userData'),'return.json')
  if(fs.existsSync(config))enabled=fs.readFileSync(config,'utf8')!=='false'
  protocol.handle('island', request=>{
    const u=new URL(request.url)
    if(u.host!=='app'||!/^\/(?:assets\/)?[a-zA-Z0-9_-]+\.[a-z]+$/.test(u.pathname))
      return new Response('',{status:404})
    return net.fetch(pathToFileURL(path.join(web,u.pathname)).href)
  })
  session.defaultSession.setPermissionRequestHandler((_wc,_permission,answer)=>answer(false))
  main=new BrowserWindow({
    width:1330,height:910,minWidth:400,minHeight:560,backgroundColor:'#f5fbff',
    title:'孤岛 Island',icon:path.join(web,'assets','icon-512.png'),
    webPreferences:{preload:path.join(__dirname,'preload.cjs'),contextIsolation:true,sandbox:true}
  })
  main.setMenuBarVisibility(false)
  main.on('focus',()=>bubble?.hide())
  main.on('closed',()=>{bubble?.destroy();app.quit()})
  main.webContents.setWindowOpenHandler(({url})=>{
    read(url)
    return { action:'deny' }
  })
  main.webContents.on('will-navigate',(e,url)=>{
    e.preventDefault()
    read(url)
  })
  main.webContents.on('did-finish-load',()=>main.webContents.send('overlay',enabled))
  ipcMain.on('set-overlay',(e,value)=>{
    if(e.sender!==main.webContents)return
    enabled=!!value
    fs.writeFileSync(config,JSON.stringify(enabled))
    if(!enabled)bubble?.hide()
    main.webContents.send('overlay',enabled)
  })
  ipcMain.on('save-outbound',e=>{
    if(e.sender===bubble?.webContents && outbound)main.webContents.send('save-outbound',outbound)
  })
  ipcMain.on('saved',(e,value)=>{
    if(e.sender===main.webContents)bubble?.webContents.send('saved',!!value)
  })
  ipcMain.on('return',(e,focus)=>{
    if(e.sender!==bubble?.webContents)return
    if(focus)showMain()
    else bubble.hide()
  })
  main.loadURL('island://app/index.html')
})

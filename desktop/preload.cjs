const {contextBridge,ipcRenderer}=require('electron')
contextBridge.exposeInMainWorld('islandDesktop',{
  onSave:callback=>ipcRenderer.on('save-outbound',(_e,url)=>callback(url)),
  saved:value=>ipcRenderer.send('saved',value),
  setOverlay:value=>ipcRenderer.send('set-overlay',value),
  onOverlay:callback=>ipcRenderer.on('overlay',(_e,value)=>callback(value))
})

const {contextBridge,ipcRenderer}=require('electron')
contextBridge.exposeInMainWorld('islandDesktop',{
  setOverlay:value=>ipcRenderer.send('set-overlay',value),
  onOverlay:callback=>ipcRenderer.on('overlay',(_e,value)=>callback(value))
})

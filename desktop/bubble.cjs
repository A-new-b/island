const {ipcRenderer}=require('electron')
window.addEventListener('DOMContentLoaded',()=>{
  document.querySelector('#back').onclick=()=>ipcRenderer.send('return',true)
  document.querySelector('#hide').onclick=()=>ipcRenderer.send('return',false)
})

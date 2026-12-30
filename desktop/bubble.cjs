const {ipcRenderer}=require('electron')
window.addEventListener('DOMContentLoaded',()=>{
  document.querySelector('#back').onclick=()=>ipcRenderer.send('return',true)
  const star=document.querySelector('#star')
  star.onclick=()=>ipcRenderer.send('save-outbound')
  ipcRenderer.on('saved',(_e,value)=>{star.textContent=value?'★':'☆'})
  document.querySelector('#hide').onclick=()=>ipcRenderer.send('return',false)
})

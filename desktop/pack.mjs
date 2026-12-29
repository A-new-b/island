// Pass an extracted official Electron distribution for cross-packaging.
import {cpSync,mkdirSync,renameSync,existsSync,rmSync} from 'node:fs'
import path from 'node:path'
import {fileURLToPath} from 'node:url'
process.chdir(fileURLToPath(new URL('.',import.meta.url)))
const runtime=process.argv[2]||'node_modules/electron/dist'
const win=existsSync(path.join(runtime,'electron.exe'))
if(!win&&!existsSync(path.join(runtime,'electron'))){
  throw new Error('Expected Linux or Windows Electron runtime. Run npx install-electron first.')
}
const out='dist/Island-'+(win?'Windows':'Linux')
const app=out+'/resources/app'
mkdirSync('dist',{recursive:true})
cpSync(runtime,out,{recursive:true})
rmSync(out+'/resources/default_app.asar',{force:true})
mkdirSync(app,{recursive:true})
for(const file of ['package.json','main.cjs','preload.cjs','bubble.html','bubble.cjs']){
  cpSync(file,path.join(app,file))
}
cpSync('../frontend',app+'/web',{recursive:true,filter:p=>!p.endsWith('Island.html')})
const ext=win?'.exe':''
renameSync(out+'/electron'+ext,out+'/Island'+ext)
console.log('Portable application: '+out)

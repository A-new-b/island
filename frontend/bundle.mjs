// Build a shareable HTML file using only Node's standard library.
import { readFileSync, writeFileSync, readdirSync } from 'node:fs'
import { fileURLToPath } from 'node:url'
process.chdir(fileURLToPath(new URL('.', import.meta.url)))
const read = name => readFileSync(name, 'utf8')
const data = (name, type) => 'data:image/'+type+';base64,'+readFileSync('assets/'+name).toString('base64')
const photos = Object.fromEntries(readdirSync('assets').filter(name=>name.endsWith('.jpg')).map(name=>[name.slice(0,-4),data(name,'jpeg')]))
const css = read('style.css').replace('assets/isle.webp',data('isle.webp','webp'))
const page = read('index.html')
  .replace(/<meta http-equiv="Content-Security-Policy".*?>/, '')
  .replace('<link rel="manifest" href="manifest.webmanifest">','')
  .replaceAll('assets/logo.svg',data('logo.svg','svg+xml'))
  .replace('<link rel="stylesheet" href="style.css">',()=>'<style>'+css+'</style>')
  .replace(/<script src="(\w+.js)"><\/script>/g, (_,name)=>{
    const script = read(name).replace("const photoSrc=name=>'assets/'+name+'.jpg'",()=> 'const photos='+JSON.stringify(photos)+'; const photoSrc=name=>photos[name]')
    return '<script>\n'+script+'\n</script>'
  })
  .replace('</body>',()=> '<!--\n'+read('LICENSE-lucide')+'\nPhotos: Unsplash License (https://unsplash.com/license)\n-->\n</body>')
writeFileSync(process.argv[2] || 'Island.html',page)

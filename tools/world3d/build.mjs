// Builds the one-file page the World in 3D tile shows (World3DTile.kt): npm install && npm run build
import { buildSync } from 'esbuild'
import fs from 'node:fs'

const here = new URL('.', import.meta.url)
const bundle = (file, extra = {}) => buildSync({
  entryPoints: [new URL(`src/${file}`, here).pathname.replace(/^\/([A-Za-z]:)/, '$1')], bundle: true, write: false, format: 'iife',
  target: 'chrome80', minify: true, legalComments: 'none', ...extra
}).outputFiles[0].text

const worker = bundle('worker.js')
const app = bundle('app.js', { define: { WORKER_SRC: '__W', BUILD_AT: JSON.stringify(new Date().toISOString().slice(5, 16).replace('T', ' ') + ' UTC') }, loader: { '.jpg': 'dataurl' } })
const script = `const __W=${JSON.stringify(worker)};\n${app}`.replace(/<\/script/gi, '<\\/script')
const lib = f => fs.readFileSync(new URL(`node_modules/maplibre-gl/dist/${f}`, here), 'utf8').replace(/<\/script/gi, '<\\/script').replace(/\/[/*]# sourceMappingURL.*$/gm, '')
const page = fs.readFileSync(new URL('src/index.html', here), 'utf8').replace('/*APP*/', () => script)
  .replace('/*MLCSS*/', () => lib('maplibre-gl.css')).replace('/*ML*/', () => lib('maplibre-gl.js'))
  // MODELS=1: a page to hand over on its own, with the landmarks' models inside
  .replace('<script', () => { if (!process.env.MODELS) return '<script'
    const dir = new URL('../../app/src/main/assets/world3d/models/', here)
    return `<script>window.__models=${JSON.stringify(Object.fromEntries(fs.readdirSync(dir).map(f => [parseInt(f), 'data:model/gltf-binary;base64,' + fs.readFileSync(new URL(f, dir)).toString('base64')])))}</script>\n<script` })
fs.writeFileSync(process.argv[2] ?? new URL('../../app/src/main/assets/world3d/index.html', here), page)
console.log(`${(page.length / 1e6).toFixed(2)} MB`)

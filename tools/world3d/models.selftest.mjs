// Each landmark in src/models.json has its file in the app, and the ground it covers is whole and not empty. node models.selftest.mjs
import fs from 'node:fs'
import assert from 'node:assert'
const list = JSON.parse(fs.readFileSync(new URL('src/models.json', import.meta.url))), dir = new URL('../../app/src/main/assets/world3d/models/', import.meta.url)
assert.deepEqual(fs.readdirSync(dir).map(f => parseInt(f)).sort((a, b) => a - b), list.map(m => m.id))
for (const m of list) {
  const b = Buffer.from(m.b, 'base64'), on = b.reduce((t, v) => t + v.toString(2).replaceAll('0', '').length, 0)
  assert.equal(b.length, Math.ceil(m.nx * m.nz / 8), m.name)
  assert(on > 0 && on <= m.nx * m.nz && Math.abs(m.lat) <= 90 && Math.abs(m.lon) <= 180, m.name)
}
console.log('models ok', list.length)

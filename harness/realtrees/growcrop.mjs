// Real crops: ProcThreeTree grows them offline as solid plants (detail 'closeup': every leaf, stalk, petal and fruit a small grid of its own) for packfarm.py.
//   node growcrop.mjs UPSTREAM OUTDIR LIST.json     LIST: [{"key": "...", "species": "...", "seeds": [1, 2], "opts": {}}, ...]
// OUTDIR/<key>_<seed>.bin: "PZGC", patches, vertices; per patch rows, cols, uv panel, closed, first vertex; per vertex place (metres, y up), normal, colour (linear).
import fs from 'node:fs'
import path from 'node:path'
const [up, out, list] = process.argv.slice(2)
const T = await import(path.resolve(up, 'src/index.js'))
fs.mkdirSync(out, { recursive: true })
for (const { key, species, seeds, opts } of JSON.parse(fs.readFileSync(list))) for (const seed of seeds) {
  const file = path.join(out, `${key}_${seed}.bin`); if (fs.existsSync(file)) continue
  let g
  try { g = T.grow({ species, seed, detail: 'closeup', ...opts }) } catch (e) { console.log('FAILED', key, species, e.message); continue }
  const P = [], V = []
  for (const [part, geo] of [['wood', g.wood], ['foliage', g.foliage]]) {
    if (!geo?.index?.count) continue
    const ix = geo.index.array, p = geo.attributes.position, n = geo.attributes.normal, c = geo.attributes.color, uv = geo.attributes.uv, count = geo.index.count
    // a patch: vertices that hang together; its first quad (0, 1, cols + 2, cols + 1) tells how wide its rows are
    const root = new Int32Array(p.count).map((_, i) => i), find = (i) => { while (root[i] !== i) i = root[i] = root[root[i]]; return i }
    for (let k = 0; k < count; k += 3) for (const q of [1, 2]) { const a = find(ix[k]), b = find(ix[k + q]); if (a < b) root[b] = a; else root[a] = b }
    const parts = new Map(); for (let i = 0; i < p.count; i++) { const r = find(i); let e = parts.get(r); if (!e) parts.set(r, e = { first: i, last: i, n: 0, tri: null }); e.last = i; e.n++ }
    for (let k = 0; k < count; k += 3) { const e = parts.get(find(ix[k])); e.tri ??= []; if (e.tri.length < 6) e.tri.push(ix[k] - e.first, ix[k + 1] - e.first, ix[k + 2] - e.first) }
    for (const e of parts.values()) {
      if (!e.tri || e.last - e.first + 1 !== e.n) continue
      const far = Math.max(...e.tri), cols = far - 2 >= 1 && e.n % (far - 1) === 0 ? far - 2 : 0; if (!cols) { console.log('no grid', species, e.n, e.tri.join(' ')); continue }
      const rows = e.n / (cols + 1) - 1, at = (i) => [p.getX(i), p.getY(i), p.getZ(i)], a = at(e.first + (cols + 1)), b = at(e.first + 2 * cols + 1)
      const closed = cols > 2 && Math.hypot(a[0] - b[0], a[1] - b[1], a[2] - b[2]) < 1e-5 ? 1 : 0
      let u = 0, v = 0; for (let i = e.first; i <= e.last; i++) { u += uv.getX(i) / e.n; v += uv.getY(i) / e.n }
      P.push([rows, cols, part === 'wood' ? 4 : u < .5 || v < .5 ? 5 : (u > .75 ? 1 : 0) + (v > .75 ? 2 : 0), closed, V.length / 9])
      for (let i = e.first; i <= e.last; i++) V.push(...at(i), n.getX(i), n.getY(i), n.getZ(i), c ? c.getX(i) : 1, c ? c.getY(i) : 1, c ? c.getZ(i) : 1)
    }
  }
  fs.writeFileSync(file, Buffer.concat([Buffer.from('PZGC'), Buffer.from(new Int32Array([P.length, V.length / 9]).buffer), Buffer.from(new Int32Array(P.flat()).buffer), Buffer.from(new Float32Array(V).buffer)]))
  const kinds = {}; for (const q of P) { const k = q[2] + (q[3] ? 'c' : ''); kinds[k] = (kinds[k] ?? 0) + 1 }
  console.log(key, seed, species, 'patches', P.length, 'vertices', V.length / 9, JSON.stringify(kinds))
}

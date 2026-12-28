// Real trees, step 1: grow the game's 11 species in its 8 stages with TreeGen (github.com/SamG-Coder/ProcThreeTree, MIT) and fit each to its sprite.
// usage: node grow.mjs UPSTREAM SPRITES/measure.json OUTDIR [species ...]
// Writes OUTDIR/<species>-<stage>.bin (wood of three levels, all leaves as root / tip / width / normal) + .json and OUTDIR/tex-*.raw. Units: squares (metres), x east, y south, z up.
import fs from 'fs'
import path from 'path'
const [up, measure, out, ...only] = process.argv.slice(2)
const T = await import(path.resolve(up, 'src/index.js'))
const M = JSON.parse(fs.readFileSync(measure)); fs.mkdirSync(out, { recursive: true })
const PX = 90.51, PZ = 78.38   // px a square across the screen (a circle of radius r is r x PX wide), px a square of height
// sources: 'exact' the species itself; the others are made from a relative with the leaf, habit and bark of the real one
const S = {
  americanholly: { species: 'American Holly', cone: 1 },
  canadianhemlock: { species: 'Eastern Hemlock', cone: 1, r: { start: 0.12 } },                       // Tsuga canadensis, the same tree
  virginiapine: { species: 'Virginia Pine' },
  riverbirch: { species: 'River Birch', r: { start: 0.4 }, stems: [1, 2, 2, 2, 2, 2, 1, 1], leaf: { leafForm: 'triangle', margin: 'double' } },
  cockspurhawthorn: { species: 'Midland Hawthorn', stems: [1, 1, 2, 3, 2, 2, 1, 2], r: { start: 0.14 }, leaf: { leafForm: 'obovate', margin: 'serrate', leafLobes: null, toothDepth: 0.06 }, flower: 1 },
  dogwood: { species: 'Flowering Dogwood', r: { start: 0.18 }, flower: 1 },
  carolinasilverbell: { species: 'American Basswood', leaf: { leafForm: 'ellipse', margin: 'serrate', toothDepth: 0.05, basalNotch: 0 }, r: { leafSize: 0.17 }, flower: 'Midland Hawthorn' },
  yellowwood: { species: 'White Ash', leafFrom: 'White Ash' },
  easternredbud: { species: 'Eastern Redbud', flower: 1 },
  redmaple: { species: 'Red Maple' },
  americanlinden: { species: 'American Basswood' },                               // Tilia americana, the same tree
}
// the bushes (names bush0..bush15, NatureBush's order): the twigs are shared by i and i + 8, so the plant they grow from is too; 'leaf' is the plant whose leaf the summer picture shows
const TWIGS = ['Northern Spicebush', 'Common Ninebark', 'American Beautyberry', 'Highbush Blueberry', 'New Jersey Tea', 'Satsuki Azalea', 'Bigleaf Hydrangea', 'Arrowwood Viburnum']
const BLADE = ['Northern Spicebush', 'Common Ninebark', 'Common Ninebark', 'Highbush Blueberry', 'Blackberry Bramble', 'Satsuki Azalea', 'Satsuki Azalea', 'Arrowwood Viburnum', 'Black Chokeberry', 'Black Chokeberry', 'American Beautyberry', 'New Jersey Tea', 'New Jersey Tea', 'Bigleaf Hydrangea', 'Bigleaf Hydrangea', 'New Jersey Tea']
const BUSH = only[0] === 'bushes', STAGES = BUSH ? 2 : 8; if (BUSH) { only.length = 0; for (const k in S) delete S[k]; BLADE.forEach((b, i) => { S['bush' + i] = { species: TWIGS[i % 8], leafFrom: b, bush: i } }) }
const WOOD = BUSH ? [[260, 110, 40], [460, 180, 60]] : [[260, 100, 40], [420, 160, 60], [800, 300, 100], [1200, 420, 140], [2200, 750, 240], [3000, 1000, 320], [4800, 1600, 480], [6600, 2100, 620]]   // triangles of a level
const clamp = (v, a, b) => Math.min(b, Math.max(a, v)), lerp = (a, b, t) => a + (b - a) * t
const smooth = (a, b, x) => { const t = clamp((x - a) / (b - a), 0, 1); return t * t * (3 - 2 * t) }

function sourceTree(sp, stage, H, seed, stems, stout) {
  const c = S[sp], base = T.rules({ species: c.species })
  if (BUSH) { const h = base.height, r = { species: c.species, seed: 40 + (c.bush % 8) * 13 + stage, height: h, organ: 'none', branches: Math.max(4, Math.round(base.branches * (stage ? 0.6 : 0.35))), forks: Math.max(2, Math.round(base.forks * (stage ? 0.7 : 0.45))) }; return { tree: new T.ThreeJSTreeGen(r), h } }
  const age = [0, 0.1, 0.22, 0.32, 0.5, 0.62, 0.85, 1][stage]
  const h = clamp(lerp(2.2, base.height, age), 2, 40)   // grown at a natural size, scaled to the game's afterwards
  const r = { species: c.species, seed, height: h, radius: Math.max(0.02, base.radius * lerp(0.28, 1, age) * stout), branches: Math.max(5, Math.round(base.branches * lerp(0.35, 1.15, age))),
    forks: Math.max(2, Math.round(base.forks * lerp(0.4, 1, age))), organ: 'none', ...(c.r ?? {}), ...(c.leaf ?? {}) }
  if (stems > 1) r.radius *= 0.8
  return { tree: new T.ThreeJSTreeGen(r), h }
}

// The branches of the full tree are tubes of rings: the thickest are kept up to a level's budget, with fewer rings and sides.
function thin(g, budget, lod) {
  const p = g.attributes.position, G = g.lodGrids, tubes = []; let start = 0
  for (let i = 0; i < G.length; i += 3) {
    const rows = G[i], cols = G[i + 1], at = (r, c) => { const k = start + r * (cols + 1) + c; return [p.getX(k), p.getY(k), p.getZ(k)] }
    const mid = r => { const m = [0, 0, 0]; for (let c = 0; c < cols; c++) at(r, c).forEach((v, q) => m[q] += v / cols); return m }
    const rad = r => { const m = mid(r), v = at(r, 0); return Math.hypot(v[0] - m[0], v[1] - m[1], v[2] - m[2]) }
    const a = mid(0), b = mid(rows), len = Math.hypot(a[0] - b[0], a[1] - b[1], a[2] - b[2]), r = (rad(0) + rad(rows >> 1)) / 2
    tubes.push({ start, rows, cols, level: i ? G[i + 2] : 0, r, len, w: len * Math.sqrt(r) }); start += (rows + 1) * (cols + 1)
  }
  const R = tubes[0].r, order = [tubes[0], ...tubes.slice(1).sort((x, y) => y.w - x.w)], out = []; let used = 0
  for (const t of order) {
    const big = t === tubes[0], limb = t.r > R * 0.16
    const w = Math.min(t.cols, big ? [10, 7, 5][lod] : limb ? [6, 4, 3][lod] : 3), h = Math.min(t.rows, big ? [16, 9, 5][lod] : limb ? [8, 5, 3][lod] : [4, 2, 1][lod])
    if (used + 2 * w * h > budget && out.length) break
    used += 2 * w * h; out.push({ ...t, w: w, h: h })
  }
  return out
}

const EVEN = +(process.env.EVEN ?? 3), MOST = +(process.env.MOST ?? 1.8)
const TWIG = H => 0.0075 + 0.0011 * H   // no branch is thinner than this (squares): about what the game's artists drew
function parts(sp, stage, H, stout = 1) {
  const n = S[sp].stems?.[stage] ?? 1, woods = [[], [], []], leaves = []
  for (let k = 0; k < n; k++) {
    const { tree, h } = sourceTree(sp, stage, H, 11 + stage * 17 + k * 101 + sp.length * 7, n, stout)
    const s = H / h * (k ? 0.93 - 0.05 * k : 1), a = 2 * Math.PI * (k / n) + 0.6, tilt = n > 1 ? 0.10 : 0, foot = n > 1 ? (sp === 'riverbirch' ? 0.02 * H : 0.045 * H / 5 + 0.03) : 0
    const put = (x, y, z) => { const X = x * s, Y = z * s, Z = y * s; return [X + Math.cos(a) * (foot + tilt * Z), Y + Math.sin(a) * (foot + tilt * Z), Z] }  // (three: y up; here z up, handedness turned: x, z -> x, y)
    const dir = (x, y, z) => { const v = [x + Math.cos(a) * tilt * y, z + Math.sin(a) * tilt * y, y], l = Math.hypot(...v) || 1; return v.map(q => q / l) }
    WOOD[stage].forEach((budget, lod) => {
      const g = tree.children[0].geometry, p = g.attributes.position, q = g.attributes.normal, u = g.attributes.uv, v = [], t = [], rings = []
      for (const b of thin(g, budget / n, lod)) {
        const o = v.length; rings.push([o, b.w, b.h])
        for (let r = 0; r <= b.h; r++) for (let c = 0; c <= b.w; c++) {
          const i = b.start + Math.round(r * b.rows / b.h) * (b.cols + 1) + Math.round(c * b.cols / b.w)
          const N = dir(q.getX(i), q.getY(i), q.getZ(i)), P0 = put(p.getX(i), p.getY(i), p.getZ(i)), more = Math.max(0, TWIG(H) * [1, 1.35, 1.9][lod] * (1 - 0.45 * r / b.h) - b.r * s)
          v.push([P0[0] + N[0] * more, P0[1] + N[1] * more, P0[2] + N[2] * more, ...dir(q.getX(i), q.getY(i), q.getZ(i)), u.getX(i), u.getY(i)])
        }
        for (let r = 0; r < b.h; r++) for (let c = 0; c < b.w; c++) { const i = o + r * (b.w + 1) + c, j = i + b.w + 1; t.push([i, j, i + 1], [i + 1, j, j + 1]) }
      }
      woods[lod].push({ v, t, rings })
    })
    const g = tree.children[1].geometry, p = g.attributes.position, st = g.userData.bladeStride ?? (p.count / tree.stats.leaves)
    const stride = Number.isInteger(st) ? st : 6, cols = 3, rows = stride / cols
    for (let i = 0; i < Math.min(tree.stats.leaves, Math.floor(p.count / stride)); i++) {
      const b = i * stride, at = j => put(p.getX(b + j), p.getY(b + j), p.getZ(b + j))
      const root = at(1), tip = at((rows - 1) * cols + 1), l = at(cols * (rows > 2 ? rows >> 1 : 0)), rr = at(cols * (rows > 2 ? rows >> 1 : 0) + 2)
      const w = Math.hypot(l[0] - rr[0], l[1] - rr[1], l[2] - rr[2]), len = Math.hypot(tip[0] - root[0], tip[1] - root[1], tip[2] - root[2])
      if (!(w > 0) || !(len > 0)) continue
      leaves.push({ root, tip, side: [(rr[0] - l[0]) / w, (rr[1] - l[1]) / w, (rr[2] - l[2]) / w], w })
    }
  }
  return { woods, leaves, n }
}

// the picture's outline: for each of 24 bands of rows the reach of the crown to either side (px), the crown's lowest row, the top, the trunk's half width
function target(sp, stage) {
  const crown = M[`${sp}/${stage}/3`] ?? M[`${sp}/${stage}/0`], bare = M[`${sp}/${stage}/0`]
  return { top: Math.max(crown.top, bare.top), bands: crown.bands24, crownTop: crown.top, bottom: crown.crownBottom, trunk: bare.trunk }
}

// the radius of the (first) trunk between 5 and 12 % of the height, what sprites.py measures in the picture
function girth(P, H) {
  const c = P.woods[0][0].v.slice(0, 11 * 17).filter(v => v[2] > 0.03 * H && v[2] < 0.14 * H && Math.hypot(v[0], v[1]) < 0.09 * H), cx = c.reduce((s, v) => s + v[0], 0) / c.length, cy = c.reduce((s, v) => s + v[1], 0) / c.length
  const r = c.map(v => Math.hypot(v[0] - cx, v[1] - cy)).sort((a, b) => a - b); return r[r.length >> 1] || 0.02
}

const SPRAY = H => 0.13 + 0.05 * H   // about how long a spray will be
function fit(sp, stage) {
  const t = target(sp, stage), H = t.top / PZ, n0 = S[sp].stems?.[stage] ?? 1, want = t.trunk / PX / (n0 > 1 ? sp === 'riverbirch' ? 2.5 : 1.7 : 1), probe = BUSH ? want : girth(parts(sp, stage, H), H), P = parts(sp, stage, H, want / probe), thick = BUSH ? 1 : girth(P, H) / want, R = [], N = 24
  const zs = P.leaves.map(l => l.root[2]).sort((a, b) => a - b), src0 = zs[Math.floor(zs.length * 0.02)], src1 = zs[zs.length - 1]
  let base = clamp(t.bottom / PZ + 0.15 * H * 0.3, 0.02 * H, 0.7 * H), top = H * 0.97; const f = new Array(N).fill(1)
  // axis: where the trunk stands at a height (the mean of the wood near the middle): the crown is widened round it, the trunk keeps its thickness
  const warpZ = z => z <= src0 ? z / src0 * base : base + (z - src0) / (src1 - src0) * (top - base)
  const wide = z => { const b = clamp(z / H * N - 0.5, 0, N - 1.001), i = Math.floor(b); return lerp(f[i], f[i + 1], b - i) }
  const core = 0.04 * H + 0.05
  const warp = p => { const z = warpZ(p[2]), r = Math.hypot(p[0], p[1]), k = lerp(1, wide(z), smooth(core * 0.6, core * 2, r)); return [p[0] * k, p[1] * k, z] }
  for (let it = 0; it < 14; it++) {
    const half = new Array(N).fill(0).map(() => []), rows = []
    for (const l of P.leaves) { const m = warp([(l.root[0] + l.tip[0]) / 2, (l.root[1] + l.tip[1]) / 2, (l.root[2] + l.tip[2]) / 2]); const X = (m[0] - m[1]) * 64, Y = m[2] * PZ - (m[0] + m[1]) * 32; rows.push(Y); const b = Math.floor(Y / t.top * N); if (b >= 0 && b < N) half[b].push(Math.abs(X) + SPRAY(H) * 26) }
    rows.sort((a, b) => a - b); const lo = rows[Math.floor(rows.length * 0.01)], hi = rows[Math.floor(rows.length * 0.998)]
    base = clamp(base + (t.bottom - lo) / PZ * 0.6, 0.01 * H, 0.75 * H); top = clamp(top + (t.crownTop - SPRAY(H) * 24 - hi) / PZ * 0.6, base + 0.15 * H, H * 1.15)
    for (let b = 0; b < N; b++) { const a = half[b].sort((x, y) => x - y); if (a.length < 6) continue; const have = a[Math.floor(a.length * 0.96)], want = (t.bands[b][0] + t.bands[b][1]) / 2; if (want > 2) f[b] = clamp(f[b] * lerp(1, want / have, 0.6), 0.15, 5) }
    for (let b = 1; b < N - 1; b++) f[b] = f[b] * 0.7 + (f[b - 1] + f[b + 1]) * 0.15
    R.push([lo, hi])
  }
  // the bare picture's outline for the wood: what the leaves' fit leaves too narrow is widened
  const bare = M[`${sp}/${stage}/0`].bands24, g = new Array(N).fill(1), wideW = z => { const b = clamp(z / H * N - 0.5, 0, N - 1.001), i = Math.floor(b); return lerp(g[i], g[i + 1], b - i) }
  const low = BUSH ? Math.min(1, M[`${sp}/${stage}/0`].top / t.top) : 1   // (a bush's bare twigs end below its summer crown)
  const warpW = p => { const q0 = warp(p), q = [q0[0], q0[1], q0[2] * low], r = Math.hypot(q[0], q[1]), k = lerp(1, wideW(q[2]), smooth(core * 0.6, core * 2, r) * smooth(base * 0.4, base * 1.1, q[2])); q[0] *= k; q[1] *= k; return q }
  for (let it = 0; it < 10 && !S[sp].cone; it++) {
    const half = new Array(N).fill(0).map(() => [])
    for (const w of P.woods[0]) for (const p of w.v) { const m = warpW(p), b = Math.floor((m[2] * PZ - (m[0] + m[1]) * 32) / t.top * N); if (b >= 0 && b < N) half[b].push(Math.abs(m[0] - m[1]) * 64) }
    for (let b = 0; b < N; b++) { const a = half[b].sort((x, y) => x - y), want = (bare[b][0] + bare[b][1]) / 2; if (a.length < 12 || want < 4) continue; g[b] = clamp(g[b] * lerp(1, want / Math.max(1, a[Math.floor(a.length * 0.97)]), 0.6), 0.3, 5) }
    for (let b = 1; b < N - 1; b++) g[b] = g[b] * 0.7 + (g[b - 1] + g[b + 1]) * 0.15
  }
  // the wood's own width factor: what the two fits came to, evened out over the height and held near 1. Used as they came they jump from band to band (0.2 to 5) and fold the boughs
  const raw = f.map((x, i) => S[sp].cone ? x : x * g[i]), even = raw.map((_, i) => { let a = 0, n = 0; for (let j = 0; j < N; j++) { const w = Math.exp(-((i - j) ** 2) / (2 * EVEN * EVEN)); a += w * Math.log(clamp(raw[j], 1 / MOST, MOST)); n += w } return Math.exp(a / n) })
  const wideE = z => { const b = clamp(z / H * N - 0.5, 0, N - 1.001), i = Math.floor(b); return lerp(even[i], even[i + 1], b - i) }
  const warpE = p => { if (S[sp].cone || BUSH) return warpW(p); const z = warpZ(p[2]), r = Math.hypot(p[0], p[1]), k = lerp(1, wideE(z), smooth(core * 0.6, core * 3, r) * smooth(base * 0.4, base * 1.1, z)); return [p[0] * k, p[1] * k, z] }
  // no wood beyond the outline, at any height: under the crown the limit narrows towards the foot (without it the fit above ran away there: boughs folded out over the ground, River Birch 5, 2026-12-28)
  const edge = z => { const b = clamp(z / H * N - 0.5, 0, N - 1.001), i = Math.floor(b), at = j => Math.max(t.bands[j][0] + t.bands[j][1], bare[j][0] + bare[j][1]); return Math.max(core, lerp(at(i), at(i + 1), b - i) / 2 / PX * 1.14) }
  const limit = z => z >= base + 0.1 * H ? edge(z) : z >= base ? Math.max(edge(z), lerp(Math.max(edge(base), edge(base + 0.1 * H)), edge(base + 0.1 * H), (z - base) / (0.1 * H))) : lerp(core * 2, Math.max(core * 2, edge(base), edge(base + 0.1 * H)), z / base)
  const keep = p => { const q = warpE(p), r = Math.hypot(q[0], q[1]), lim = limit(q[2]), k = r > lim * 0.8 ? (lim * 0.8 + lim * 0.2 * (1 - Math.exp(-(r - lim * 0.8) / (lim * 0.2)))) / r : 1; return [q[0] * k, q[1] * k, q[2]] }
  if (process.env.GROW_LOG) console.log(sp, stage, 'base', (base / H).toFixed(2), 'f', f.map(x => x.toFixed(1)).join(' '), '| g', g.map(x => x.toFixed(1)).join(' '), '| edge', g.map((_, i) => (edge((i + .5) / N * H) / H).toFixed(2)).join(' '))
  const wood = P.woods.map(ws => { const v = [], ix = []; for (const w of ws) { const o = v.length; for (const p of w.v) v.push([...keep(p), p[3], p[4], p[5], p[6], p[7]]); for (const k of w.t) ix.push(k[0] + o, k[1] + o, k[2] + o) } return { v, ix } })
  if (process.env.GROW_LOG) { // how much of the wood's length turns by more than 60 degrees from one ring to the next: as grown, fitted; its reach against the outline's
    const bend = fn => { let bad = 0, all = 0; for (const w of P.woods[0]) for (const [o, cw, h] of w.rings) { const c = []; for (let r = 0; r <= h; r++) { const m = [0, 0, 0]; for (let k = 0; k < cw; k++) fn(w.v[o + r * (cw + 1) + k]).forEach((x, i) => m[i] += x / cw); c.push(m) } let last = null; for (let r = 0; r < h; r++) { const d = c[r + 1].map((x, i) => x - c[r][i]), l = Math.hypot(...d); all += l; if (last && l > 1e-6 && (d[0] * last[0] + d[1] * last[1] + d[2] * last[2]) / l < 0.5) bad += l; if (l > 1e-6) last = d.map(x => x / l) } } return (100 * bad / all).toFixed(1) }
    console.log(`BEND ${sp} ${stage} grown ${bend(p => p.slice(0, 3))} fitted-before ${bend(warpW)} fitted ${bend(keep)}`) }
  const leaves = P.leaves.map(l => { const a = warp(l.root), d = [l.tip[0] - l.root[0], l.tip[1] - l.root[1], l.tip[2] - l.root[2]]; return { root: a, dir: d, side: l.side, w: l.w } })
  return { H, outline: t.bands.map(b => (b[0] + b[1]) / 2 / PX), bottom: t.bottom / PZ, top: t.crownTop / PZ, wood, leaves, thick, fitted: R.at(-1), want: [t.bottom, t.crownTop] }
}

for (const sp of only.length ? only : Object.keys(S)) {
  for (let g = 0; g < STAGES; g++) {
    const m = fit(sp, g), chunks = []
    const head = { H: m.H, trunk: [[10, 16], [7, 9], [5, 5]], outline: m.outline, bottom: m.bottom, top: m.top, woods: m.wood.map(w => [w.v.length, w.ix.length]), leaves: m.leaves.length }
    for (const w of m.wood) { chunks.push(Buffer.from(new Float32Array(w.v.flat()).buffer), Buffer.from(new Uint32Array(w.ix).buffer)) }
    const L = new Float32Array(m.leaves.length * 10); m.leaves.forEach((l, i) => L.set([...l.root, ...l.dir, ...l.side, l.w], i * 10)); chunks.push(Buffer.from(L.buffer))
    fs.writeFileSync(`${out}/${sp}-${g}.bin`, Buffer.concat(chunks)); fs.writeFileSync(`${out}/${sp}-${g}.json`, JSON.stringify(head))
    console.log(sp, g, 'H', m.H.toFixed(2), 'wood tris', head.woods.map(w => w[1] / 3).join('/'), 'leaves', head.leaves, 'trunk against the picture x', m.thick.toFixed(2), 'bottom/top px', m.fitted.map(Math.round).join('/'), 'want', m.want.join('/'))
  }
  const c = S[sp], dump = (kind, t) => { for (const q of ['albedo', 'normal']) { const i = t[q].image; fs.writeFileSync(`${out}/tex-${sp}-${kind}-${q}-${i.width}.raw`, i.data) } }
  const p = { species: c.species, seed: 3, resolution: 512, lichen: 0.03 }
  dump('bark', T.generateMaps({ ...p }, 'bark')); dump('leaf', T.generateMaps({ ...p, species: c.leafFrom ?? c.species, organ: 'none', ...(c.leaf ?? {}) }, 'leaf'))
  if (c.flower) dump('flower', T.generateMaps({ species: c.flower === 1 ? c.species : c.flower, seed: 3, resolution: 512 }, 'leaf'))
}

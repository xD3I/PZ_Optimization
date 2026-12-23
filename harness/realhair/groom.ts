/**
 * Runs mesh-2-hair's headless pipeline on a bust prepared by prep.py.
 *   bun groom.ts <mesh2hair dir> <in.json> <out prefix> [config json]
 * Writes <out>.strands.bin / .json (the traced strand cloud back in the input's space) and, with cards in the config, <out>.cards.glb.
 */
import * as fs from 'node:fs';
const [tool, input, out, cfgText] = process.argv.slice(2);
const THREE = await import(tool + '/../node_modules/three/build/three.module.js');
const m2h = await import(tool + '/packages/plugin-mesh2hair/src/mesh2hair/index.ts');
const src = JSON.parse(fs.readFileSync(input, 'utf8'));
const cfg = cfgText ? JSON.parse(cfgText) : {};
const buf = (s: string) => { const b = Buffer.from(s, 'base64'); return b.buffer.slice(b.byteOffset, b.byteOffset + b.byteLength); };
const group = new THREE.Group();
for (const m of src.meshes) {
  const g = new THREE.BufferGeometry();
  g.setAttribute('position', new THREE.BufferAttribute(new Float32Array(buf(m.p)), 3));
  g.setAttribute('normal', new THREE.BufferAttribute(new Float32Array(buf(m.n)), 3));
  g.setAttribute('uv', new THREE.BufferAttribute(new Float32Array(buf(m.uv)), 2));
  g.setIndex(new THREE.BufferAttribute(new Uint32Array(buf(m.t)), 1));
  const mat = new THREE.MeshStandardMaterial();
  if (m.tex) {
    const t = new THREE.DataTexture(new Uint8Array(buf(m.tex.data)), m.tex.w, m.tex.h);
    t.flipY = false; mat.map = t;
  } else mat.color.setRGB(m.color[0], m.color[1], m.color[2]);
  const mesh = new THREE.Mesh(g, mat); mesh.name = m.name; group.add(mesh);
}
const t0 = performance.now();
const r = m2h.convertMeshToHair(group, cfg.pipeline ?? {}, 'pz');
const c = r.strands;
const surf = r.surface ?? r.volume?.surface ?? null;
const info: any = { ms: performance.now() - t0, strandCount: c.strandCount, pointsPerStrand: c.pointsPerStrand, method: c.resolvedGenerationMethod, keys: Object.keys(r), stats: r.stats ?? r.metrics ?? null, zones: r.volume?.zoneTriangleCounts, locks: r.volume?.macroLocks?.locks?.length, sem: undefined };
info.scale = r.surface.normalizationScale; info.offset = r.surface.normalizationOffset;
const s = r.volume?.semantics; if (s) { info.sem = {}; for (const k of Object.keys(s)) { const v = (s as any)[k]; if (typeof v !== 'object') info.sem[k] = v; } }
fs.writeFileSync(out + '.json', JSON.stringify(info, null, 1));
const w = (n: string, a: any) => fs.writeFileSync(out + '.' + n + '.bin', Buffer.from(a.buffer, a.byteOffset, a.byteLength));
w('pos', c.positions); w('col', c.colors); w('meta', c.pointMeta); w('pn', c.proxyNormals); w('group', c.strandGroupIds); if (c.strandActive) w('active', c.strandActive);
if (cfg.cards) {
  const e = Object.keys(m2h).filter((k) => /card/i.test(k)); info.cardFns = e; 
}
fs.writeFileSync(out + '.json', JSON.stringify(info, null, 1));
console.log(out, Math.round(info.ms) + ' ms', info.strandCount, 'strands', info.locks, 'locks', JSON.stringify(info.zones), info.sem?.resolvedHairstyle, info.sem?.resolvedFacialHair);

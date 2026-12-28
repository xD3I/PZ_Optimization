// The measurements of a finished job, read from its result.txt (analyze.py's lines of a run; the "fps N  1% low N ..." lines a
// command prints) and from the run's own per-frame log.
import { readFileSync } from "node:fs";
import { join } from "node:path";

const num = (s, re) => { const m = s.match(re); return m ? +m[1] : undefined; };
export function perfOf(r) {            // [] when the job measured nothing; else one entry per measurement, the first is the job's
  const at = r.search(/^overlay: /m);
  if (at >= 0) {
    const o = r.slice(at).split(/\n(?! )/)[0], f = o.match(/^\s+frame .*/m)?.[0] || "", watt = r.match(/^power \(.*/m)?.[0] || "";
    const p = { fps: num(o, /([\d.]+) fps mean/), low: num(o, /1%-low ([\d.]+)/), mean: num(f, /mean ([\d.]+)ms/), p50: num(f, /p50 ([\d.]+)/), p99: num(f, /p99 ([\d.]+)/), p999: num(f, /p99\.9 ([\d.]+)/),
      max: num(f, /max ([\d.]+)/), jitter: num(o, /jitter ([\d.]+)/), under: num(o, /fps cap: ([\d.]+)%/), cap: num(o, /below the ([\d.]+) fps/), secs: num(o, /frames over ([\d.]+)s/),
      gpu: num(o, /gpu_load ([\d.]+)%/) ?? num(r, /\bgpu_pct ([\d.]+)%/), cpu: num(o, /cpu_load ([\d.]+)%/), game: num(o, /game_load ([\d.]+)%/), render: num(o, /render_load ([\d.]+)%/),
      watt: num(watt, /total ([\d.]+) W/), gpuWatt: num(watt, /GPU ([\d.]+) W/) };
    return p.fps ? [p] : [];
  }
  const out = [];                      // "name: complete fps 491  1% low 137  p50 1.83  p99 5.35  p99.9 11.08  max 19.0  ..."
  for (const m of r.matchAll(/^(\S+): (?!from )(?:(\w+) )?fps ([\d.]+) +1% low ([\d.]+)(.*)$/gm))
    out.push({ name: m[1], fps: +m[3], low: +m[4], p50: num(m[5], /p50 ([\d.]+)/), p99: num(m[5], /p99 ([\d.]+)/), p999: num(m[5], /p99\.9 ([\d.]+)/), max: num(m[5], /max ([\d.]+)/) });
  return out;
}

const SLICES = 96, charts = new Map(); // the last few looked at
export function chartOf(run) {         // the route in slices of equal time: [average, worst] frame time of each, in ms
  if (!run) return null;
  if (charts.has(run)) return charts.get(run);
  let c = null;
  try {
    const b = readFileSync(join(run, "pzopt-bench.out"), "utf8"), a = num(b, /^route_start_epoch_ms=(\d+)/m), z = num(b, /^route_end_epoch_ms=(\d+)/m);
    const t = readFileSync(join(run, "pzopt-overlay.out"), "latin1"), h = t.slice(0, t.indexOf("\n")).split(","), last = h.length - 1;
    if (z > a && h[1] === "frametime" && h[last] === "epoch_ms") {
      const n = new Uint32Array(SLICES), sum = new Float64Array(SLICES), top = new Float64Array(SLICES);
      for (let i = t.indexOf("\n") + 1, e; i < t.length; i = e + 1) {
        e = t.indexOf("\n", i); if (e < 0) break;
        const at = +t.slice(t.lastIndexOf(",", e) + 1, e); if (!(at >= a && at <= z)) continue;
        const k = t.indexOf(",", i) + 1, ms = +t.slice(k, t.indexOf(",", k)), s = Math.min(SLICES - 1, Math.floor((at - a) / (z - a) * SLICES));
        n[s]++; sum[s] += ms; if (ms > top[s]) top[s] = ms;
      }
      const d = [...n].map((c, i) => (c ? [+(sum[i] / c).toFixed(2), +top[i].toFixed(2)] : null));
      if (d.filter(Boolean).length > SLICES / 2) c = { secs: Math.round((z - a) / 1000), d };
    }
  } catch {}
  charts.set(run, c); if (charts.size > 30) charts.delete(charts.keys().next().value);
  return c;
}

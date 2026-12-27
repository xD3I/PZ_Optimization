// The run queue and the Claude sessions on a phone: read-only, plain HTML / CSS / JS, no packages (harness/queue/web.sh).
// Bun's HTTP + WebSocket server is uWebSockets (C++). The page is one response: markup, style, script and the current
// state together, compressed once per state change and served from memory; later changes are pushed over a WebSocket.
// Nothing is read while no phone is connected; with one, once a second, only what can still change.
import { readdirSync, readFileSync, statSync, openSync, readSync, closeSync } from "node:fs";
import { timingSafeEqual, createHash } from "node:crypto";
import { homedir } from "node:os";
import { join, basename } from "node:path";

const HOME = homedir(), HERE = import.meta.dir;
const Q = process.env.PZQ_DIR || join(HOME, ".local/state/pzopt-queue");
const CLAUDE = process.env.CLAUDE_CONFIG_DIR || join(HOME, ".claude");
const PORT = +(process.env.PZQ_WEB_PORT || 8788), BIND = process.env.PZQ_WEB_BIND || "0.0.0.0";
const KEY = readFileSync(process.env.PZQ_WEB_KEY || join(HOME, ".config/pzopt/queue-web-key"), "utf8").trim();
if (KEY.length < 24) throw new Error("the key file is empty or too short");
const RECENT = 60;            // finished jobs sent to the phone
const FINAL = new Set(["done", "failed", "cancelled"]);

const read = (p) => { try { return readFileSync(p, "utf8"); } catch { return ""; } };
const line1 = (p) => read(p).trim().split("\n")[0];
const ls = (p) => { try { return readdirSync(p); } catch { return []; } };
const epoch = (s) => { const t = Date.parse((s || "").trim().replace(" ", "T")); return Number.isNaN(t) ? 0 : Math.round(t / 1000); };
function tail(path, bytes) {
  let fd; try { fd = openSync(path, "r"); } catch { return ""; }
  try {
    const size = statSync(path).size, n = Math.min(size, bytes), b = Buffer.allocUnsafe(n);
    let s = b.toString("utf8", 0, readSync(fd, b, 0, n, size - n));
    if (n < size) s = s.slice(s.indexOf("\n") + 1);
    return s;
  } finally { closeSync(fd); }
}

// ---- the queue -------------------------------------------------------------------------------------------------------
const finished = new Map();   // dir name -> job; a finished job never changes again
const old = new Set();        // finished and older than what we send: never read again

function jobFields(dir) {
  const o = {};
  for (const l of read(join(dir, "job")).split("\n")) { const i = l.indexOf("="); if (i > 0 && !(l.slice(0, i) in o)) o[l.slice(0, i)] = l.slice(i + 1); }
  return o;
}
function readJob(name, status) {
  const dir = join(Q, "jobs", name), f = jobFields(dir);
  const j = { id: +name.split("-")[0], label: f.label || name, kind: f.kind || "", machine: f.machine || "", sid: f.session || "",
    who: f.session_name || (f.session || "").slice(0, 8), intent: f.intent || "", status, size: +f.size || 0, at: epoch(f.submitted) };
  if (status === "pending") j.blocked = line1(join(dir, "blocked"));
  if (status === "running") {
    j.start = +line1(join(dir, "launched")) || 0;       // 0: still waiting for the machine to be free
    if (!j.start) j.blocked = line1(join(dir, "blocked"));
  }
  if (FINAL.has(status)) {
    j.ran = +line1(join(dir, "ran")) || 0;
    j.exit = line1(join(dir, "exit"));
    try { j.end = Math.round(statSync(join(dir, "status")).mtimeMs / 1000); } catch { j.end = 0; }
    const r = read(join(dir, "result.txt"));
    j.verdict = (r.match(/^verdict=(\w+)/m) || [])[1] || "";
    const fps = r.match(/^overlay: .*?([\d.]+) fps mean/m), p99 = r.match(/^overlay: .*\n\s+frame .*?p99 ([\d.]+)ms/m);
    if (fps) j.fps = +fps[1]; if (p99) j.p99 = +p99[1];
  }
  return j;
}
function jobs() {
  const names = ls(join(Q, "jobs")).filter((n) => /^\d+-/.test(n)).sort((a, b) => parseInt(b) - parseInt(a));
  const open = [], done = [];
  for (const n of names) {
    if (old.has(n)) continue;
    let j = finished.get(n);
    if (!j) {
      const st = line1(join(Q, "jobs", n, "status"));
      if (!st) continue;
      if (FINAL.has(st)) {
        if (done.length >= RECENT) { old.add(n); continue; }
        finished.set(n, (j = readJob(n, st)));
      } else { open.push(readJob(n, st)); continue; }
    }
    if (done.length < RECENT) done.push(j); else { finished.delete(n); old.add(n); }
  }
  done.sort((a, b) => b.end - a.end || b.id - a.id);
  return { open, done };
}
function alive(pidfile, words) {
  const pid = line1(pidfile);
  return !!pid && read(`/proc/${pid}/cmdline`).replaceAll("\0", " ").includes(words);
}
let machineNames = [];
function machines(open) {
  return machineNames.map((name) => {
    const d = join(Q, "machines", name), local = name === "desktop";
    const mine = open.filter((j) => j.machine === name);
    const order = new Map();
    for (const l of read(join(d, "plan")).split("\n")) { const m = l.match(/^\s*(\d+)\.\s+0*(\d+)\s/); if (m) order.set(+m[2], +m[1]); }
    const next = mine.filter((j) => j.status === "pending").sort((a, b) => (order.get(a.id) ?? 1e6) - (order.get(b.id) ?? 1e6) || a.id - b.id);
    return { name, state: local ? "connected" : line1(join(d, "state")) || "unknown", since: local ? 0 : epoch(line1(join(d, "since"))),
      worker: alive(join(Q, `worker-${name}.pid`), `worker --machine ${name}`), paused: line1(join(Q, `pause-${name}`)),
      run: mine.filter((j) => j.status === "running"), next };
  });
}

// ---- the sessions ----------------------------------------------------------------------------------------------------
const feeds = new Map();      // transcript path -> what was read of it so far; a transcript only grows
const FEED = 80;
const clip = (s, n) => (s.length > n ? s.slice(0, n) + " …" : s);

function feedOf(path, back = 3_000_000) {   // reads the last `back` bytes first, further back when pictures or tool output left no message in them
  let f = feeds.get(path), size;
  try { size = statSync(path).size; } catch { return f || { items: [], prompt: "", said: "" }; }
  if (!f || size < f.pos) { f = { back, pos: Math.max(0, size - back), rest: "", items: [], prompt: "", said: "", model: "", over: false, last: 0, skip: size > back }; feeds.set(path, f); }
  if (size === f.pos) return f;
  const fd = openSync(path, "r"), b = Buffer.allocUnsafe(size - f.pos);
  let n; try { n = readSync(fd, b, 0, b.length, f.pos); } finally { closeSync(fd); }
  // whole lines only: the rest is read again next time (a cut inside a UTF-8 character would break it)
  const end = b.lastIndexOf(10, n - 1); if (end < 0) return f;
  let lines = b.toString("utf8", 0, end).split("\n"); f.pos += end + 1;
  if (f.skip) { lines.shift(); f.skip = false; }
  for (const l of lines) {
    const over = l.includes('"subtype":"turn_duration"');
    if (!over && !l.includes('"type":"assistant"') && !l.includes('"type":"user"')) continue;
    let d; try { d = JSON.parse(l); } catch { continue; }
    if (d.isSidechain) continue;
    if (d.type === "system" && d.subtype === "turn_duration") { f.over = true; continue; }
    if (d.type !== "user" && d.type !== "assistant") continue;
    if (!d.isMeta) { f.over = false; f.last = Math.round(Date.parse(d.timestamp) / 1000) || f.last; }
    const at = Math.round(Date.parse(d.timestamp) / 1000) || 0, c = d.message?.content;
    if (d.type === "user" && d.origin?.kind === "human") {
      const t = (typeof c === "string" ? c : (c || []).filter((x) => x.type === "text").map((x) => x.text).join("\n")).trim();
      if (t) { f.prompt = t; f.items.push({ k: "you", at, t: clip(t, 4000) }); }
    } else if (d.type === "assistant" && Array.isArray(c)) {
      if (d.message.model && d.message.model[0] !== "<") f.model = d.message.model;
      for (const x of c) {
        if (x.type === "text" && x.text.trim()) { f.said = x.text.trim(); f.items.push({ k: "claude", at, t: clip(f.said, 12000) }); }
        else if (x.type === "tool_use") f.items.push({ k: "tool", at, n: x.name.replace(/^mcp__.*__/, ""), t: clip(String(x.input?.description || x.input?.summary || x.input?.file_path || x.input?.skill || x.input?.query || ""), 160) });
      }
    }
  }
  if (f.back) {
    const more = (!f.said || !f.prompt) && f.back < size && f.back < 48_000_000; f.back = 0;
    if (more) { feeds.delete(path); return feedOf(path, back * 4); }
  }
  if (f.items.length > FEED) f.items.splice(0, f.items.length - FEED);
  return f;
}
const agentsDone = new Set();
function agents(dir) {        // the subagents at work: no `finished` mark and a transcript written in the last 15 minutes
  const out = [], now = Date.now();
  for (const n of ls(dir)) {
    if (!n.endsWith(".meta.json")) continue;
    const p = join(dir, n); if (agentsDone.has(p)) continue;
    let m; try { m = JSON.parse(readFileSync(p, "utf8")); } catch { continue; }
    if (m.finished) { agentsDone.add(p); continue; }
    try { if (now - statSync(p.replace(".meta.json", ".jsonl")).mtimeMs < 900_000) out.push(m.description || m.agentType || "agent"); } catch {}
  }
  return out;
}
const slug = (cwd) => cwd.replace(/[^A-Za-z0-9]/g, "-");
const paths = new Map();
function transcript(sid, cwd) {
  let p = paths.get(sid); if (p) return p;
  p = join(CLAUDE, "projects", slug(cwd), sid + ".jsonl");
  try { statSync(p); } catch { p = ls(join(CLAUDE, "projects")).map((d) => join(CLAUDE, "projects", d, sid + ".jsonl")).find((x) => { try { return statSync(x); } catch { return false; } }); }
  if (p) paths.set(sid, p);
  return p || "";
}
function sessions(open) {
  const out = [];
  for (const n of ls(join(CLAUDE, "sessions"))) {
    if (!n.endsWith(".json")) continue;
    let s; try { s = JSON.parse(readFileSync(join(CLAUDE, "sessions", n), "utf8")); } catch { continue; }
    const stat = read(`/proc/${s.pid}/stat`); if (!stat) continue;
    if (s.procStart && stat.slice(stat.lastIndexOf(")") + 2).split(" ")[19] !== String(s.procStart)) continue;   // the pid belongs to another program now
    const p = transcript(s.sessionId, s.cwd), f = p ? feedOf(p) : { prompt: "", said: "" };
    const mine = open.filter((j) => j.sid.slice(0, 8) === s.sessionId.slice(0, 8));
    out.push({ sid: s.sessionId, name: s.name || basename(s.cwd), dir: s.cwd.replace(HOME, "~"), status: s.status || "unknown", needs: s.waitingFor || "",
      since: Math.round((s.statusUpdatedAt || s.updatedAt || s.startedAt) / 1000), started: Math.round(s.startedAt / 1000),
      last: f.last || 0, over: !!f.over, prompt: clip(f.prompt, 300), said: clip(f.said, 400), model: f.model || "", agents: p ? agents(join(p.slice(0, -6), "subagents")) : [],
      running: mine.filter((j) => j.status === "running").length, queued: mine.filter((j) => j.status === "pending").length });
  }
  const live = new Set(out.map((s) => s.sid));
  for (const n of ls(join(CLAUDE, "jobs"))) {   // background sessions that stopped with a question
    let s; try { s = JSON.parse(readFileSync(join(CLAUDE, "jobs", n, "state.json"), "utf8")); } catch { continue; }
    if (live.has(s.sessionId) || s.state !== "blocked" || Date.now() - Date.parse(s.updatedAt) > 7 * 86400_000) continue;   // older than a week: forgotten, not waiting
    out.push({ sid: s.sessionId, name: s.name || n, dir: (s.cwd || "").replace(HOME, "~"), status: "asleep", needs: s.needs || "", since: Math.round(Date.parse(s.updatedAt) / 1000),
      started: Math.round(Date.parse(s.createdAt) / 1000), prompt: "", said: s.detail || "", model: "", agents: [], running: 0, queued: 0 });
  }
  return out;
}

// ---- one state, compressed once per change -----------------------------------------------------------------------------
let state = { machines: [], done: [], sessions: [] }, sent = {}, page = null, readAt = 0;
function refresh() {          // returns the parts that changed
  const { open, done } = jobs();
  machineNames = [...new Set([...read(join(HERE, "../machines.conf")).matchAll(/^\[(\w+)\]/gm)].map((m) => m[1]))];
  state = { machines: machines(open), done, sessions: sessions(open) };
  readAt = Date.now();
  let changed = null;
  for (const k in state) { const s = JSON.stringify(state[k]); if (s !== sent[k]) { sent[k] = s; (changed ||= {})[k] = state[k]; } }
  if (changed) page = null;
  return changed;
}
const shell = read(join(HERE, "index.html")), css = read(join(HERE, "app.css")), js = read(join(HERE, "app.js"));
const sha = (s) => `'sha256-${createHash("sha256").update(s).digest("base64")}'`;
const SAFE = { "x-content-type-options": "nosniff", "referrer-policy": "no-referrer", "x-frame-options": "DENY" };
const CSP = `default-src 'none'; style-src ${sha(css)}; script-src ${sha(js)}; font-src 'self'; img-src 'self'; manifest-src 'self'; connect-src 'self'; base-uri 'none'; form-action 'none'; frame-ancestors 'none'`;
const [head, foot] = shell.replace("/*css*/", () => css).split("<!--state-->").map((s) => s.replace("/*js*/", () => js));
function pageBody() {
  if (!wsCount && Date.now() - readAt > 900) refresh();
  if (!page) page = Bun.gzipSync(Buffer.from(head + JSON.stringify({ now: Date.now(), ...state }).replaceAll("<", "\\u003c") + foot), { level: 6 });
  return page;
}

function detail(what) {       // "job/24001" or "session/<id>"; null when it is gone
  const [kind, id] = what.split("/");
  if (kind === "job" && /^\d+$/.test(id)) {
    const name = ls(join(Q, "jobs")).find((n) => parseInt(n) === +id && /^\d+-/.test(n)); if (!name) return null;
    const dir = join(Q, "jobs", name), f = jobFields(dir), st = line1(join(dir, "status"));
    return { job: readJob(name, st), progress: f.progress || "", args: f.args || "", cwd: (f.cwd || "").replace(HOME, "~"), goal: f.goal || "", resource: f.resource || "",
      result: FINAL.has(st) ? tail(join(dir, "result.txt"), 24_000) : "", log: tail(join(dir, "output.log"), st === "running" ? 6_000 : 3_000) };
  }
  if (kind === "session" && /^[\w-]+$/.test(id)) {
    const s = state.sessions.find((x) => x.sid === id); if (!s) return null;
    const p = transcript(id, s.dir.replace("~", HOME));
    return { items: p ? feedOf(p).items : [] };
  }
  return null;
}

// ---- the server --------------------------------------------------------------------------------------------------------
const want = Buffer.from(KEY);
const right = (k) => { const b = Buffer.from(k || ""); return b.length === want.length && timingSafeEqual(b, want); };
const cookie = (req) => (req.headers.get("cookie") || "").match(/(?:^|;\s*)pzq=([\w-]+)/)?.[1];
const file = (name, type) => new Response(readFileSync(join(HERE, name)), { headers: { "content-type": type, "cache-control": "public, max-age=31536000, immutable", ...SAFE } });
const denied = () => new Response("This page needs its key. On the desktop, run harness/queue/web.sh url and scan the code.\n", { status: 401, headers: { "content-type": "text/plain; charset=utf-8", ...SAFE } });
const views = new Map();      // socket -> { what, last }
let wsCount = 0, timer = null;

const pushView = (ws) => {
  const v = views.get(ws); if (!v?.what) return;
  const s = JSON.stringify({ view: v.what, data: detail(v.what) });
  if (s !== v.last) { v.last = s; ws.send(s, true); }
};
function tick() {
  const c = refresh();
  if (c) server.publish("all", JSON.stringify({ now: Date.now(), ...c }), true);
  for (const ws of views.keys()) pushView(ws);
}

const server = Bun.serve({
  hostname: BIND, port: PORT, development: false,
  routes: {                   // served by the C++ side, no JavaScript runs; nothing private in them
    "/font.woff2": file("font.woff2", "font/woff2"),
    "/icon-180.png": file("icon-180.png", "image/png"),
    "/icon-512.png": file("icon-512.png", "image/png"),
  },
  fetch(req, srv) {
    const url = new URL(req.url), k = url.searchParams.get("k");
    if (url.pathname === "/" && k !== null) {
      if (!right(k)) return denied();
      return new Response(null, { status: 302, headers: { location: "/", "set-cookie": `pzq=${KEY}; Path=/; HttpOnly; SameSite=Lax; Max-Age=34560000`, "cache-control": "no-store", ...SAFE } });
    }
    if (!right(cookie(req))) return denied();
    if (url.pathname === "/") return new Response(pageBody(), { headers: { "content-type": "text/html; charset=utf-8", "content-encoding": "gzip", "cache-control": "no-store", "content-security-policy": CSP, ...SAFE } });
    if (url.pathname === "/ws") {
      if (new URL(req.headers.get("origin") || "http://x").host !== req.headers.get("host")) return denied();
      return srv.upgrade(req) ? undefined : new Response("", { status: 400 });
    }
    if (url.pathname === "/app.webmanifest")   // carries the key: a home-screen app on iOS has its own cookies
      return Response.json({ name: "PZ queue", short_name: "PZ queue", start_url: `/?k=${KEY}`, scope: "/", display: "standalone", background_color: "#0b0b0e", theme_color: "#000000",
        icons: [{ src: "/icon-180.png", sizes: "180x180", type: "image/png" }, { src: "/icon-512.png", sizes: "512x512", type: "image/png" }] }, { headers: { "content-type": "application/manifest+json", "cache-control": "no-store", ...SAFE } });
    return new Response("not found\n", { status: 404 });
  },
  websocket: {
    perMessageDeflate: true, idleTimeout: 60, maxPayloadLength: 1024,
    open(ws) {
      wsCount++; views.set(ws, {}); ws.subscribe("all");
      if (!timer) { refresh(); timer = setInterval(tick, 1000); }
      ws.send(JSON.stringify({ now: Date.now(), ...state }), true);
    },
    message(ws, m) { const w = String(m); if (w === "ping") return void ws.send("{}"); views.set(ws, { what: /^(job|session)\/[\w-]+$/.test(w) ? w : "" }); pushView(ws); },
    close(ws) { wsCount--; views.delete(ws); if (!wsCount) { clearInterval(timer); timer = null; } },
  },
});
refresh();
console.log(`queue web on ${BIND}:${server.port}, ${finished.size} recent jobs, ${state.sessions.length} sessions`);

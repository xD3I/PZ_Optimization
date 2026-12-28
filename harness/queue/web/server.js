// The run queue and the Claude sessions on a phone, plain HTML / CSS / JS, no packages (harness/queue/web.sh). It only reads,
// but for one thing: a message typed on the phone goes to its session (chat.js).
// Bun's HTTP + WebSocket server is uWebSockets (C++). The page is one response: markup, style, script and the current
// state together, compressed once per state change and served from memory; later changes are pushed over a WebSocket.
// Nothing is read while no phone is connected; with one, once a second, only what can still change.
import { readdirSync, readFileSync, statSync, openSync, readSync, closeSync } from "node:fs";
import { timingSafeEqual, createHash } from "node:crypto";
import { homedir } from "node:os";
import { join, basename } from "node:path";
import { perfOf, chartOf } from "./perf.js";
import { listens, say, outbox, forget, sweep, store, split } from "./chat.js";
import { picsOf, filesIn, picture } from "./pics.js";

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
    const p = perfOf(r)[0]; if (p) { j.fps = p.fps; j.low = p.low; j.p99 = p.p99; j.gpu = p.gpu; }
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
const kin = new Map();        // dir name -> what makes two jobs comparable
function kinOf(name) {        // runs: the queue's own signature (the arguments without label, props and options); commands: their session
  let k = kin.get(name);
  if (!k) { const f = jobFields(join(Q, "jobs", name)); k = f.kind === "run" && f.sig ? `${f.machine} ${f.sig}` : f.kind === "cmd" ? `${f.machine} ${f.session}` : "-"; kin.set(name, k); }
  return k;
}
function likeIt(name, id) {   // this job and the ones before it on the same route, newest first
  const key = kinOf(name), out = []; if (key === "-") return out;
  let looked = 0;
  for (const n of ls(join(Q, "jobs")).filter((n) => /^\d+-/.test(n) && parseInt(n) <= id).sort((a, b) => parseInt(b) - parseInt(a))) {
    if (out.length >= 8 || ++looked > 1500) break;
    if (kinOf(n) !== key) continue;
    const st = line1(join(Q, "jobs", n, "status")); if (!FINAL.has(st)) continue;
    const j = finished.get(n) || readJob(n, st); if (j.fps) out.push({ id: j.id, label: j.label, fps: j.fps, low: j.low, p99: j.p99, verdict: j.verdict, end: j.end });
  }
  return out;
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
const STEPS = 12;             // the last steps of a stretch of work; the ones before are only counted
const mine = (o) => o?.kind === "human" || (o?.kind === "plugin" && o.name === "phone-chat");
const words = (c) => (typeof c === "string" ? c : (c || []).filter((x) => x.type === "text").map((x) => x.text).join("\n")).trim();
const clip = (s, n) => (s.length > n ? s.slice(0, n) + " …" : s);

function step(items, at, s) {
  let g = items[items.length - 1]; if (g?.k !== "tools") items.push((g = { k: "tools", at, n: 0, l: [] }));
  g.n++; g.l.push(s); if (g.l.length > STEPS) g.l.shift();
}
function shown(items, at, pics) {     // pictures the session looked at, in one row while nothing is said in between
  let g = items[items.length - 1]; if (g?.k === "tools" && items[items.length - 2]?.k === "pics" && at - items[items.length - 2].at < 120) g = items[items.length - 2];
  if (g?.k !== "pics") items.push((g = { k: "pics", at, l: [] })); g.l.push(...pics); if (g.l.length > 24) g.l.splice(0, g.l.length - 24);
}
function feedOf(path, cwd = HOME, back = 3_000_000) {   // reads the last `back` bytes first, further back when pictures or tool output left no message in them
  let f = feeds.get(path), size;
  try { size = statSync(path).size; } catch { return f || { items: [], prompt: "", said: "" }; }
  if (!f || size < f.pos) { f = { back, pos: Math.max(0, size - back), rest: "", items: [], prompt: "", said: "", model: "", over: false, last: 0, skip: size > back }; feeds.set(path, f); }
  if (size === f.pos) return f;
  const fd = openSync(path, "r"), b = Buffer.allocUnsafe(size - f.pos);
  let n; try { n = readSync(fd, b, 0, b.length, f.pos); } finally { closeSync(fd); }
  // whole lines only: the rest is read again next time (a cut inside a UTF-8 character would break it)
  const end = b.lastIndexOf(10, n - 1); if (end < 0) return f;
  const from = f.pos; f.pos += end + 1;
  for (let i = 0, e; i <= end; i = e + 1) {
    e = b.indexOf(10, i); if (f.skip) { f.skip = false; continue; }
    const l = b.toString("utf8", i, e), pics = (c) => (l.includes('"type":"image"') ? picsOf(c, path, from + i, e - i) : []);
    const over = l.includes('"subtype":"turn_duration"');
    if (!over && !l.includes('"type":"assistant"') && !l.includes('"type":"user"') && !l.includes('"type":"queued_command"')) continue;
    let d; try { d = JSON.parse(l); } catch { continue; }
    if (d.isSidechain) continue;
    if (d.type === "system" && d.subtype === "turn_duration") { f.over = true; continue; }
    if (d.type === "attachment" && d.attachment?.type === "queued_command" && mine(d.attachment.origin)) {   // typed while it worked
      const m = split(words(d.attachment.prompt)), p = [...pics(d.attachment.prompt), ...m.pics];
      if (m.t || p.length) { f.prompt = m.t || "a picture"; f.items.push({ k: "you", at: Math.round(Date.parse(d.attachment.timestamp || d.timestamp) / 1000) || 0, t: clip(m.t, 4000), p }); }
      continue;
    }
    if (d.type !== "user" && d.type !== "assistant") continue;
    if (!d.isMeta) { f.over = false; f.last = Math.round(Date.parse(d.timestamp) / 1000) || f.last; }
    const at = Math.round(Date.parse(d.timestamp) / 1000) || 0, c = d.message?.content;
    if (d.type === "user" && f.ask && Array.isArray(c) && c.some((x) => x.type === "tool_result" && x.tool_use_id === f.ask)) {
      const q = f.items.findLast((x) => x.id === f.ask); if (q) q.open = false; f.ask = "";
    }
    if (d.type === "user" && mine(d.origin)) {
      const m = split(words(c)), p = [...pics(c), ...m.pics];
      if (m.t || p.length) { f.prompt = m.t || "a picture"; f.items.push({ k: "you", at, t: clip(m.t, 4000), p }); }
    } else if (d.type === "user") { const p = pics(c); if (p.length) shown(f.items, at, p); }
    else if (d.type === "assistant" && Array.isArray(c)) {
      if (d.message.model && d.message.model[0] !== "<") f.model = d.message.model;
      for (const x of c) {
        if (x.type === "text" && x.text.trim()) { f.said = x.text.trim(); f.items.push({ k: "claude", at, t: clip(f.said, 12000), p: filesIn(f.said, cwd) }); }
        else if (x.type === "tool_use" && x.name === "AskUserQuestion" && Array.isArray(x.input?.questions)) {
          f.ask = x.id; f.items.push({ k: "ask", at, id: x.id, open: true, q: x.input.questions.map((q) => ({ h: q.header || "", q: q.question || "", many: !!q.multiSelect, o: (q.options || []).map((o) => ({ l: o.label || "", d: o.description || "" })) })) });
        }
        else if (x.type === "tool_use") step(f.items, at, { n: x.name.replace(/^mcp__.*__/, ""), t: clip(String(x.input?.description || x.input?.summary || x.input?.file_path || x.input?.skill || x.input?.query || ""), 160) });
      }
    }
  }
  if (f.back) {
    const more = (!f.said || !f.prompt) && f.back < size && f.back < 48_000_000; f.back = 0;
    if (more) { feeds.delete(path); return feedOf(path, cwd, back * 4); }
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
    const p = transcript(s.sessionId, s.cwd), f = p ? feedOf(p, s.cwd) : { prompt: "", said: "" };
    const mine = open.filter((j) => j.sid.slice(0, 8) === s.sessionId.slice(0, 8));
    out.push({ sid: s.sessionId, name: s.name || basename(s.cwd), dir: s.cwd.replace(HOME, "~"), status: s.status || "unknown", chat: listens(s.sessionId, s.startedAt), needs: s.waitingFor || "",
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
const CSP = `default-src 'none'; style-src ${sha(css)}; script-src ${sha(js)}; font-src 'self'; img-src 'self' blob:; manifest-src 'self'; connect-src 'self'; base-uri 'none'; form-action 'none'; frame-ancestors 'none'`;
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
    const r = FINAL.has(st) ? read(join(dir, "result.txt")) : "", perf = perfOf(r);
    return { perf, chart: perf.length ? chartOf(r.match(/^run_dir=(.+)/m)?.[1]) : null, like: perf.length ? likeIt(name, +id) : [], job: readJob(name, st), progress: f.progress || "", args: f.args || "", cwd: (f.cwd || "").replace(HOME, "~"), goal: f.goal || "", resource: f.resource || "",
      result: r.slice(-24_000), log: tail(join(dir, "output.log"), st === "running" ? 6_000 : 3_000) };
  }
  if (kind === "session" && /^[\w-]+$/.test(id)) {
    const s = state.sessions.find((x) => x.sid === id); if (!s) return null;
    const p = transcript(id, s.dir.replace("~", HOME));
    return { items: p ? feedOf(p, s.dir.replace("~", HOME)).items : [], out: outbox(id) };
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

const home = (ip) => /^(::ffff:)?(127\.|10\.|192\.168\.|172\.(1[6-9]|2\d|3[01])\.)/.test(ip || "");   // messages only from the home network
function order(ws, m) {       // { say: session, id, text } or { drop: session, id }: the answer goes back under the id
  let o; try { o = JSON.parse(m); } catch { return; }
  const sid = String(o.say || o.drop || ""), id = String(o.id || ""), s = state.sessions.find((x) => x.sid === sid);
  let no = "";
  if (!home(ws.remoteAddress)) no = "Messages are only taken from the home network.";
  else if (!s) no = "This session is closed.";
  else if (o.drop) { if (!forget(sid, id)) no = "It has already gone in."; }
  else if (!s.chat) no = "This session does not take messages yet.";
  else no = say(sid, id, o.text, o.pics);
  ws.send(JSON.stringify({ sent: id, no })); pushView(ws);
}

async function upload(req, srv, url) { // a picture for a message that is being written: the answer is its name
  const sid = url.searchParams.get("s"), no = (t, status = 400) => new Response(t, { status, headers: SAFE });
  if (req.method !== "POST" || new URL(req.headers.get("origin") || "http://x").host !== req.headers.get("host") || !home(srv.requestIP(req)?.address)) return denied();
  if (!state.sessions.some((x) => x.sid === sid && x.chat)) return no("This session does not take messages.");
  const b = Buffer.from(await req.arrayBuffer()); if (b.length < 64) return no("The picture is empty.");
  try { const name = store(sid, url.searchParams.get("id") || "", b); return name ? new Response(name, { headers: SAFE }) : no("This is no picture the page can send."); } catch (e) { return no(`The desktop could not store it: ${e.code}.`, 500); }
}

const server = Bun.serve({
  maxRequestBodySize: 16e6,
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
    if (url.pathname.startsWith("/pic/")) {
      const p = picture(url.pathname.slice(5)); if (!p) return new Response("not found\n", { status: 404, headers: SAFE });
      return new Response(p.data, { headers: { "content-type": p.type, "cache-control": "private, max-age=604800, immutable", ...SAFE } });
    }
    if (url.pathname === "/up") return upload(req, srv, url);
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
    perMessageDeflate: true, idleTimeout: 60, maxPayloadLength: 131072,
    open(ws) {
      wsCount++; views.set(ws, {}); ws.subscribe("all");
      if (!timer) { refresh(); timer = setInterval(tick, 1000); }
      ws.send(JSON.stringify({ now: Date.now(), ...state }), true);
    },
    message(ws, m) { const w = String(m); if (w === "ping") return void ws.send("{}"); if (w[0] === "{") return order(ws, w); views.set(ws, { what: /^(job|session)\/[\w-]+$/.test(w) ? w : "" }); pushView(ws); },
    close(ws) { wsCount--; views.delete(ws); if (!wsCount) { clearInterval(timer); timer = null; } },
  },
});
refresh(); sweep(new Set(state.sessions.map((s) => s.sid)));
console.log(`queue web on ${BIND}:${server.port}, ${finished.size} recent jobs, ${state.sessions.length} sessions`);

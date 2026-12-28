"use strict";
const $ = (id) => document.getElementById(id);
const page = document.querySelector("main");   // the only thing that scrolls: were it the window, the browser's own bars would slide and carry the box along
const bottom = () => page.scrollTo(0, page.scrollHeight), atEnd = () => page.scrollHeight - page.scrollTop - page.clientHeight < 80;
const S = JSON.parse($("state").textContent);
let skew = S.now - Date.now(), view = null, only = "", ws, retry = 0, lastWord = Date.now();
const now = () => (Date.now() + skew) / 1000;

// ---- small helpers: text only ever goes in as text ----
function el(tag, cls, ...kids) { const e = document.createElement(tag); if (cls) e.className = cls; for (const k of kids) if (k != null && k !== false) e.append(k); return e; }
function live(tag, cls, fn) { const e = el(tag, cls); e.dataset.tick = ""; e._tick = () => { const t = fn(e); if (typeof t === "string" && e.textContent !== t) e.textContent = t; }; e._tick(); return e; }
function keyed(box, list, key, make) {        // a row whose data did not change keeps its element, so a tap is never lost
  const had = box._rows || new Map(), rows = new Map();
  const nodes = list.map((x) => { const k = key(x), s = JSON.stringify(x), h = had.get(k), r = h && h.s === s ? h : { s, n: make(x) }; rows.set(k, r); return r.n; });
  box._rows = rows;
  let at = box.firstChild;
  for (const n of nodes) { if (n === at) at = at.nextSibling; else box.insertBefore(n, at); }
  while (at) { const nx = at.nextSibling; at.remove(); at = nx; }
}
const count = (n, one, many) => `${n} ${n === 1 ? one : many || one + "s"}`;
function span(s) {
  s = Math.max(0, Math.round(s));
  if (s < 90) return `${s} s`;
  if (s < 5400) return `${Math.round(s / 60)} min`;
  if (s < 129600) return `${Math.round(s / 3600)} h`;
  return `${Math.round(s / 86400)} days`;
}
const clock = (t) => new Date(t * 1000).toLocaleString("en-GB", now() - t > 43200 ? { day: "numeric", month: "short", hour: "2-digit", minute: "2-digit" } : { hour: "2-digit", minute: "2-digit" });
const plain = (s) => s.replace(/```[\s\S]*?(```|$)/g, " ").replace(/[*`#]+/g, "").replace(/\|/g, " ").replace(/\[([^\]]+)\]\([^)]*\)/g, "$1").replace(/\s+/g, " ").trim();

// ---- sessions ----
const yours = (s) => s.status === "idle" || s.status === "waiting" || !!(s.needs && s.status !== "asleep");
const rank = (s) => (yours(s) ? 0 : s.status === "asleep" ? 2 : 1);
function stateText(s) {
  const t = span(now() - s.since);
  if (s.status === "asleep") return `stopped with a question ${t} ago`;
  if (s.needs) return `needs you: ${s.needs}, ${t}`;
  if (s.status === "idle" || s.status === "waiting") return `your turn for ${t}`;
  const last = s.last ? `, last step ${span(now() - s.last)} ago` : "";
  if (s.over && s.agents.length) return `waits for ${count(s.agents.length, "agent")}${last}`;
  if (s.status === "shell") return `waits for a command${last}`;
  if (s.status === "busy") return `working${last}`;
  return `${s.status}, ${t}`;
}
function extras(s) {
  const a = [];
  if (s.agents.length && !s.over) a.push(count(s.agents.length, "agent"));
  if (s.running) a.push(`${count(s.running, "job")} running`);
  if (s.queued) a.push(`${s.queued} waiting in the queue`);
  return a.join(", ");
}
function sessionRow(s) {
  const a = el("a", "row" + (yours(s) ? " you" : s.status === "asleep" ? " asleep" : ""),
    el("div", "name", s.name), live("div", "state", () => stateText(s)));
  a.href = "#session/" + s.sid;
  const text = plain(s.status === "asleep" ? s.needs : s.said || s.prompt);
  if (text) a.append(el("div", "clamp", text));
  const x = extras(s); if (x) a.append(el("div", "dim", x));
  return a;
}
// ---- the tabs on top: every session, every machine ----
function tab(x) {
  const e = el(x.href ? "a" : "button", x.cls, el("span", "one", x.text), x.n ? el("i", "", x.n) : null);
  if (x.href) e.href = x.href; else { e.type = "button"; e.onclick = () => pick(x.key); }
  if (x.on) e.setAttribute("aria-current", x.href ? "page" : "true");
  return e;
}
function centre(box, soft) { const e = box.querySelector("[aria-current]"); if (e) box.scrollTo({ left: e.offsetLeft - (box.clientWidth - e.offsetWidth) / 2, behavior: soft ? "smooth" : "instant" }); }
let order = [];   // the sessions' tabs keep their places while you look at one; they are sorted again on the overview
function sessionTabs() {
  const r = route(), at = r.p === "session" ? r.id : "", sorted = [...S.sessions].sort((a, b) => rank(a) - rank(b) || b.since - a.since).map((s) => s.sid);
  order = at ? [...order.filter((x) => sorted.includes(x)), ...sorted.filter((x) => !order.includes(x))] : sorted;
  const by = new Map(S.sessions.map((s) => [s.sid, s]));
  keyed($("tabs-sessions"), [{ key: "all", href: "#sessions", text: "All", n: order.length, on: !at, cls: "" },
    ...order.map((k) => { const s = by.get(k); return { key: k, href: "#session/" + k, text: s.name, on: k === at, cls: "mark" + (yours(s) ? " you" : s.status === "asleep" ? " asleep" : "") }; })], (x) => x.key, tab);
}
const title = (m) => m[0].toUpperCase() + m.slice(1);
function machineTabs() {
  const n = (m) => m.run.length + m.next.length;
  keyed($("tabs-queue"), [{ key: "", text: "All", n: S.machines.reduce((t, m) => t + n(m), 0), on: !only, cls: "" },
    ...S.machines.map((m) => ({ key: m.name, text: title(m.name), n: n(m), on: only === m.name, cls: m.state !== "connected" ? "mark asleep" : "" })),
    { key: "/done", text: "Finished", on: only === "/done", cls: "pin" }], (x) => x.key, tab);
}
function pick(m) { only = m; drawQueue(); centre($("tabs-queue"), true); if (!matchMedia("(min-width:1000px)").matches) page.scrollTo(0, 0); }

function drawSessions() {
  sessionTabs();
  const list = [...S.sessions].sort((a, b) => rank(a) - rank(b) || b.since - a.since);
  const you = list.filter(yours).length, work = list.filter((s) => rank(s) === 1).length;
  const box = $("sessions");
  if (!box._list) box.append(box._head = el("h1", "big"), box._list = el("div"));
  box._head.replaceChildren(el("span", "", `${work} working`), you ? `${you} ${you === 1 ? "needs" : "need"} you` : "none need you");
  if (list.length) keyed(box._list, list, (s) => s.sid, sessionRow);
  else { box._list._rows = null; box._list.replaceChildren(el("p", "empty", "No Claude session is open on the desktop.")); }
  $("badge").hidden = !you; $("badge").textContent = you;
  document.title = you ? `(${you}) PZ queue` : "PZ queue";
}

// ---- queue ----
const left = (j) => (j.start ? j.size - (now() - j.start) : j.size);
function runRow(j) {
  const a = el("a", "row bar", el("div", "top", el("span", "", j.label),
    live("span", "", () => { if (!j.start) return "about to start"; const l = left(j); return l >= 0 ? `${span(l)} left` : `${span(-l)} over`; })),
    el("div", "clamp two", j.blocked || j.intent), el("div", "dim one", j.who));
  a.href = "#job/" + j.id;
  a.dataset.tick = ""; a._tick = () => a.style.setProperty("--done", j.start && j.size ? Math.min(1, (now() - j.start) / j.size).toFixed(4) : 0); a._tick();
  return a;
}
function waitRow(x) {
  const { j, m } = x;
  const a = el("a", "row", el("div", "top", el("span", "", j.label), live("span", "", () => {
    if (m.state !== "connected") return "waits for it"; if (m.paused) return "paused";
    const s = x.ahead + m.run.reduce((t, r) => t + Math.max(0, left(r)), 0); return s < 20 ? "next" : `in ${span(s)}`; })),
    el("div", "dim one", j.intent), el("div", "dim one", j.who));
  a.href = "#job/" + j.id; return a;
}
function machineState(m) {
  if (m.state !== "connected") return m.since ? `offline for ${span(now() - m.since)}` : "offline";
  if (m.paused) return "paused";
  if (!m.worker) return "worker stopped";
  const s = m.run.reduce((t, r) => t + Math.max(0, left(r)), 0) + m.next.reduce((t, j) => t + j.size, 0);
  return m.run.length || m.next.length ? `${span(s)} of work` : "free";
}
function machineBox(m) {
  const b = el("div", "machine", el("div", "top", el("h2", "", title(m.name)), live("span", m.state !== "connected" || !m.worker || m.paused ? "white" : "", () => machineState(m))));
  for (const j of m.run) b.append(runRow(j));
  let ahead = 0; for (const j of m.next) { b.append(waitRow({ j, m, ahead })); ahead += j.size; }
  return b;
}
function outcome(j) {
  if (j.status === "failed") return "failed";
  if (j.status === "cancelled") return "cancelled";
  if (j.verdict && j.verdict !== "valid") return j.verdict.replace(/_/g, " ");
  return j.fps ? `${nice(j.fps)} fps` : "done";
}
const nice = (v) => (v >= 100 ? String(Math.round(v)) : String(+v.toFixed(v < 10 ? 2 : 1)));
const bad = (j) => j.status === "failed" || (j.verdict && j.verdict !== "valid");
function doneRow(j) {
  const a = el("a", "row", el("div", "top", el("span", "", j.label), el("span", bad(j) || j.fps ? "white" : "", outcome(j))),
    j.fps ? el("div", "nums", ...[["1 % low", j.low, ""], ["p99", j.p99, " ms"], ["GPU", j.gpu, " %"]].filter((x) => x[1] != null).map(([k, v, u]) => el("span", "", k + " ", el("b", "", nice(v) + u)))) : null,
    live("div", "dim one", () => `${j.machine}, ${span(now() - j.end)} ago, ${j.who}`));
  a.href = "#job/" + j.id; return a;
}
function drawQueue() {
  const box = $("queue"), done = only === "/done";
  if (only && !done && !S.machines.some((m) => m.name === only)) only = "";
  machineTabs();
  if (!box._m) box.append(box._head = el("h1", "big"), box._m = el("div"), box._d = el("div"));
  box._m.hidden = done; box._d.hidden = !done;
  if (done) {
    const n = S.done.filter(bad).length;
    box._head.replaceChildren(el("span", "", `last ${count(S.done.length, "job")}`), n ? `${n} went wrong` : "none went wrong");
    if (S.done.length) keyed(box._d, S.done, (j) => j.id, doneRow);
    else { box._d._rows = null; box._d.replaceChildren(el("p", "empty", "No finished job is on record.")); }
    return;
  }
  const machines = S.machines.filter((m) => !only || m.name === only), run = machines.reduce((t, m) => t + m.run.length, 0), wait = machines.reduce((t, m) => t + m.next.length, 0);
  box._head.replaceChildren(el("span", "", `${wait} waiting`), `${run} running`);
  keyed(box._m, machines, (m) => m.name, machineBox);
}

// ---- one job or one session ----
function markdown(text, box) {
  const inline = (s, to) => { let i = 0; for (const m of s.matchAll(/`([^`]+)`|\*\*(.+?)\*\*|\[([^\]]+)\]\(([^)\s]+)\)/g)) { to.append(s.slice(i, m.index)); i = m.index + m[0].length;
    if (m[1]) to.append(el("code", "", m[1])); else if (m[2]) { const b = el("strong"); inline(m[2], b); to.append(b); } else to.append(m[3]); } to.append(s.slice(i)); return to; };
  const L = text.split("\n"); let para = [];
  const flush = () => { if (para.length) box.append(inline(para.join(" "), el("p"))); para = []; };
  for (let i = 0; i < L.length; i++) {
    const l = L[i]; let m;
    if (/^\s*```/.test(l)) { flush(); const c = []; while (++i < L.length && !/^\s*```/.test(L[i])) c.push(L[i]); box.append(el("pre", "", c.join("\n"))); }
    else if ((m = l.match(/^#{1,6}\s+(.*)/))) { flush(); box.append(inline(m[1], el("h3"))); }
    else if (/^\s*\|.*\|\s*$/.test(l)) {
      flush(); const t = el("table"); let first = true;
      for (; i < L.length && /^\s*\|/.test(L[i]); i++) { if (/^[\s|:-]+$/.test(L[i])) continue;
        const r = el("tr"); for (const c of L[i].trim().replace(/^\||\|$/g, "").split("|")) r.append(inline(c.trim(), el(first ? "th" : "td"))); t.append(r); first = false; }
      i--; box.append(el("div", "tbl", t));
    }
    else if ((m = l.match(/^\s*([-*]|\d+[.)])\s+(.*)/))) {
      flush(); const ol = /\d/.test(m[1]); let list = box.lastChild;
      if (!list || list.tagName !== (ol ? "OL" : "UL") || list._end !== i) { list = el(ol ? "ol" : "ul"); if (ol) list.start = parseInt(m[1]); box.append(list); }
      let s = m[2]; while (i + 1 < L.length && /^\s{2,}\S/.test(L[i + 1]) && !/^\s*([-*]|\d+[.)])\s/.test(L[i + 1])) s += " " + L[++i].trim();
      list.append(inline(s, el("li"))); list._end = i + 1;
    }
    else if (!l.trim()) flush(); else para.push(l.trim());
  }
  flush();
}
function feedRow(g) {
  if (g.k === "tools") {
    const last = g.l[g.l.length - 1], d = el("details", "", el("summary", "", el("b", "", count(g.n, "step")), el("span", "one", last.t || last.n)));
    if (g.n > g.l.length) d.append(el("p", "", `the last ${g.l.length}:`));
    for (const x of g.l) d.append(el("p", "", el("b", "", x.n), " " + x.t)); return d;
  }
  if (g.k === "ask") return askRow(g);
  if (g.k === "pics") return el("div", "msg seen", el("div", "when", `Claude looked at ${count(g.l.length, "picture")}`), picRow(g.l));
  const b = el("div", "msg" + (g.k === "you" ? " mine" : ""), el("div", "when", `${g.k === "you" ? "You" : "Claude"}, ${clock(g.at)}`));
  if (g.k === "you") g.t && b.append(el("div", "", g.t)); else markdown(g.t, b);
  if (g.p?.length) b.append(picRow(g.p));
  return b;
}
function picRow(keys) {        // fixed height, so nothing moves when they arrive
  const urls = keys.map((k) => "/pic/" + k);
  return el("div", "pics", ...urls.map((u, i) => { const m = el("img"), b = el("button", "", m); b.type = "button"; b.setAttribute("aria-label", `Open picture ${i + 1} of ${urls.length}`);
    m.loading = "lazy"; m.decoding = "async"; m.alt = ""; m.onerror = () => b.replaceWith(el("span", "dim", "This picture is gone.")); m.src = u; b.onclick = () => look(urls, i); return b; }));
}
function look(urls, i) {       // the whole screen; sideways to the next one, two fingers to zoom
  const v = $("view"), strip = v.firstChild;
  strip.replaceChildren(...urls.map((u) => { const m = el("img"); m.src = u; m.alt = ""; return el("div", "", m); }));
  v.showModal(); strip.scrollLeft = strip.clientWidth * i;
}
$("view").addEventListener("click", () => $("view").close());
$("view").addEventListener("close", () => $("view").firstChild.replaceChildren());
function askRow(g) {           // a question of the session; while it is open, a tap puts the answer in the box
  const b = el("div", "msg ask", el("div", "when", `Claude asks, ${clock(g.at)}`));
  for (const q of g.q) {
    b.append(el("h3", "", q.q));
    for (const o of q.o) {
      const e = el(g.open ? "button" : "div", "opt", el("span", "", o.l), o.d ? el("small", "", o.d) : null);
      if (g.open) { e.type = "button"; e.onclick = () => pickAnswer(g.q, q, o.l); }
      b.append(e);
    }
  }
  return b;
}

// ---- writing to a session ----
const say = $("say"), box = $("text"), drafts = {}; let going = null, tried = null;
const newId = () => [...crypto.getRandomValues(new Uint8Array(8))].map((x) => x.toString(16).padStart(2, "0")).join("");
const albums = {}, album = () => (albums[say.dataset.sid] ||= []);   // the pictures of each message being written: { id, url, name: "" until it is on the desktop }
function drawPics() {
  const p = $("pics"), a = album(); p.hidden = !a.length;
  p.replaceChildren(...a.map((x) => { const m = el("img"), b = el("button", x.name ? "" : "up", m); m.src = x.url; m.alt = ""; b.type = "button"; b.setAttribute("aria-label", "Remove this picture");
    b.onclick = () => { a.splice(a.indexOf(x), 1); drawPics(); }; return b; }));
  grow();
}
async function smaller(file) { // at most 2000 px, which is all a session sees; made new, so where a photo was taken stays on the phone
  const url = URL.createObjectURL(file), m = new Image(); m.src = url; await m.decode();
  const k = Math.min(1, 2000 / Math.max(m.naturalWidth, m.naturalHeight)), c = document.createElement("canvas"); c.width = Math.round(m.naturalWidth * k); c.height = Math.round(m.naturalHeight * k);
  const x = c.getContext("2d"); x.fillStyle = "#fff"; x.fillRect(0, 0, c.width, c.height); x.drawImage(m, 0, 0, c.width, c.height); URL.revokeObjectURL(url);
  return new Promise((ok, no) => c.toBlob((b) => (b ? ok(b) : no()), "image/jpeg", .9));
}
async function attach(files) {
  const sid = say.dataset.sid, a = album(); note("");
  for (const f of files) {
    if (a.length >= 10) { note("Ten pictures at most."); break; }
    let x; try { const b = await smaller(f); x = { id: newId(), url: URL.createObjectURL(b), name: "" }; a.push(x); drawPics();
      const r = await fetch(`/up?s=${sid}&id=${x.id}`, { method: "POST", body: b }), t = await r.text(); if (!r.ok) throw t; x.name = t; }
    catch (e) { if (x) a.splice(a.indexOf(x), 1); note(typeof e === "string" ? e : x ? "The picture did not reach the desktop. Attach it again." : `${f.name} can not be opened as a picture.`); }
    drawPics();
  }
}
$("add").onclick = () => $("file").click();
$("file").onchange = () => { const f = [...$("file").files]; $("file").value = ""; attach(f); };
box.addEventListener("paste", (e) => { const f = [...e.clipboardData.files].filter((x) => x.type.startsWith("image/")); if (f.length) { e.preventDefault(); attach(f); } });
const grow = () => { box.style.height = "auto"; box.style.height = Math.min(box.scrollHeight + 2, innerHeight * .4) + "px"; $("send").disabled = !!going || album().some((x) => !x.name) || !(box.value.trim() || album().length); };
function put(t, more) { box.value = more && box.value.trim() ? `${box.value.trim()}\n${t}` : t; drafts[route().id] = box.value; grow(); }
function pickAnswer(all, q, label) {    // one line a question; a second tap changes the line, or adds to it where several may be chosen
  const head = all.length > 1 ? `${q.h || q.q}: ` : "", L = box.value.split("\n").filter((x) => x.trim()), i = all.length > 1 ? L.findIndex((x) => x.startsWith(head)) : L.length ? 0 : -1;
  const had = i >= 0 && q.many ? L[i].slice(head.length).split(", ").filter((x) => q.o.some((o) => o.l === x)) : [];
  const line = head + (had.includes(label) ? had.filter((x) => x !== label) : [...had, label]).join(", ");
  if (all.length === 1) put(line); else { i < 0 ? L.push(line) : (L[i] = line); put(L.join("\n")); }
}
function drawSay() {
  const r = route(), s = r.p === "session" && r.id ? S.sessions.find((x) => x.sid === r.id) : null, was = say.dataset.sid || "";
  if (was !== (s?.sid || "")) { if (was) drafts[was] = box.value; say.dataset.sid = s?.sid || ""; box.value = drafts[s?.sid] || ""; note(""); drawPics(); }
  say.hidden = !s; if (!s) return;
  const can = !!s.chat; say.classList.toggle("off", !can);
  $("cannot").textContent = can ? "" : s.status === "asleep" ? "This session has stopped. Open it on the desktop to answer." : "This session was open before chat was set up. Type /reload-plugins in it once on the desktop.";
  box.placeholder = s.status === "waiting" || s.status === "idle" || s.needs ? "Answer" : "Message";
  grow();
}
function note(t) { $("note").textContent = t; $("note").hidden = !t; }
function send() {
  const text = box.value.trim(), sid = say.dataset.sid, pics = album().map((x) => x.name), key = JSON.stringify([sid, text, pics]); if ($("send").disabled) return;
  if (ws?.readyState !== 1) return note("No connection to the desktop. Your text is still here.");
  if (tried?.key !== key) tried = { id: newId(), text, sid, key };   // the same text again after a lost answer keeps its id: it can not go in twice
  going = tried; note(""); grow();
  ws.send(JSON.stringify({ say: sid, id: going.id, text, pics }));
  going.timer = setTimeout(() => { if (going) { going = null; note("The desktop did not answer. Your text is still here."); grow(); } }, 8000);
}
function sent(m) {
  if (!going || m.sent !== going.id) return;
  clearTimeout(going.timer); const g = going; going = null; if (m.no) note(m.no); else tried = null;
  if (!m.no) { drafts[g.sid] = ""; for (const x of albums[g.sid]?.splice(0) || []) URL.revokeObjectURL(x.url); drawPics(); if (say.dataset.sid === g.sid && box.value.trim() === g.text) box.value = ""; bottom(); }
  grow();
}
function outRow(o) {
  const b = el("div", "msg mine" + (o.s === "no" ? "" : " wait"), el("div", "when", o.s === "no" ? `Did not go in: ${o.why}` : o.s === "sent" ? "You, goes in after its current step" : "You, sending"), o.t ? el("div", "", o.t) : null, o.pics.length ? picRow(o.pics) : null);
  if (o.s === "no" || (o.s === "msg" && now() - o.at > 6)) {
    const x = el("button", "undo", o.s === "no" ? "Take it back" : "Not picked up yet. Take it back"); x.type = "button";
    x.onclick = () => { ws?.readyState === 1 && ws.send(JSON.stringify({ drop: route().id, id: o.id })); if (o.t) put(o.t, true); album().push(...o.names.map((n, i) => ({ id: n, url: "/pic/" + o.pics[i], name: n }))); drawPics(); }; b.append(x);
  }
  return b;
}
say.addEventListener("submit", (e) => { e.preventDefault(); send(); });
box.addEventListener("input", () => { drafts[say.dataset.sid] = box.value; grow(); });
box.addEventListener("keydown", (e) => { if (e.key === "Enter" && !e.shiftKey && !e.isComposing && matchMedia("(hover:hover) and (pointer:fine)").matches) { e.preventDefault(); send(); } });   // a phone's Enter is a new line
if (window.visualViewport) {            // the keyboard: Chrome makes the page shorter by itself; iOS lays the keyboard over it, so the page is made to fit above
  const vv = visualViewport, body = document.body.style; let low = Infinity;
  const fit = () => {
    if (vv.scale > 1.01) return;        // zoomed in with two fingers
    const k = innerHeight - vv.height - vv.offsetTop, over = k + vv.offsetTop >= 80;
    body.height = over ? vv.height + "px" : ""; body.transform = over && vv.offsetTop ? `translateY(${vv.offsetTop}px)` : "";
    if (!document.body.classList.contains("typing")) low = Infinity; else low = Math.min(low, vv.height);
    if (vv.height > low + 120) { low = Infinity; box.blur(); typing(false); }   // the keyboard was closed with the phone's back button
  };
  vv.addEventListener("resize", fit); vv.addEventListener("scroll", fit);
}
const typing = (on) => document.body.classList.toggle("typing", on);
let end = false, tall = 0;                        // the last message stays in sight when the keyboard or a longer text takes room
page.addEventListener("scroll", () => { if (page.clientHeight === tall) end = atEnd(); }, { passive: true });   // not while its height is changing
new ResizeObserver(() => { tall = page.clientHeight; if (end && route().p === "session" && route().id) bottom(); }).observe(page);
box.addEventListener("focus", () => typing(true)); box.addEventListener("blur", () => typing(false));

// ---- what a run measured ----
const SVG = "http://www.w3.org/2000/svg";
function svg(tag, at, ...kids) { const e = document.createElementNS(SVG, tag); for (const k in at) e.setAttribute(k, at[k]); e.append(...kids); return e; }
function chart(c) {                    // grey bars: the longest frame of each slice; white line: the average
  const W = 320, H = 96, n = c.d.length, w = W / n, all = c.d.filter(Boolean), peak = Math.max(...all.map((x) => x[1]));
  const step = [.5, 1, 2, 5, 10, 20, 50, 100, 200, 500, 1000, 2000, 5000].find((x) => peak / x <= 3.2) || 10000, top = Math.max(peak, step), y = (v) => H - v / top * (H - 4);
  const g = svg("svg", { viewBox: `0 0 ${W} ${H}`, preserveAspectRatio: "none", "aria-hidden": "true" });
  for (let v = step; v <= top; v += step) g.append(svg("path", { class: "grid", d: `M0 ${y(v)}H${W}` }));
  let bars = "", line = "", pen = "M";
  c.d.forEach((x, i) => { if (!x) { pen = "M"; return; } bars += `M${(i * w + w * .15).toFixed(2)} ${H}V${y(x[1]).toFixed(2)}h${(w * .7).toFixed(2)}V${H}z`; line += `${pen}${(i * w + w / 2).toFixed(2)} ${y(x[0]).toFixed(2)}`; pen = "L"; });
  const at = svg("path", { class: "at", d: "" });
  g.append(svg("path", { class: "bars", d: bars }), svg("path", { class: "line", d: line }), at);
  const still = [el("span", "key max", "longest frame"), el("span", "key avg", "average")], read = el("div", "legend", ...still);
  const plot = el("div", "plot", g); for (let v = step; v <= top; v += step) { const l = el("i", "", `${v} ms`); l.style.top = `${y(v) / H * 100}%`; plot.append(l); }
  const show = (e) => { const b = plot.getBoundingClientRect(), i = Math.max(0, Math.min(n - 1, Math.floor((e.clientX - b.left) / b.width * n))), x = c.d[i]; if (!x) return;
    at.setAttribute("d", `M${(i * w + w / 2).toFixed(2)} 0V${H}`); read.replaceChildren(el("span", "", `at ${Math.round((i + .5) / n * c.secs)} s`), el("span", "key max", `${nice(x[1])} ms`), el("span", "key avg", `${nice(x[0])} ms`)); };
  const off = () => { at.setAttribute("d", ""); read.replaceChildren(...still); };
  plot.addEventListener("pointerdown", show); plot.addEventListener("pointermove", show); plot.addEventListener("pointerleave", off); plot.addEventListener("pointercancel", off);
  const f = el("figure", "", el("figcaption", "", "Frame time along the route"), read, plot, el("div", "axis", el("span", "", "0 s"), el("span", "", `${c.secs} s`)));
  f.setAttribute("aria-label", `Frame time along the route of ${c.secs} s, the longest frame ${nice(peak)} ms`); return f;
}
function perfBox(d, id) {
  const p = d.perf[0], out = [], unit = (v, u) => el("span", "", nice(v), el("small", "", " " + u));
  out.push(el("div", "hero", el("div", "fps", unit(p.fps, "fps")), el("div", "", ...[["1 % low", p.low, "fps"], ["p99", p.p99, "ms"], ["p99.9", p.p999, "ms"]].filter((x) => x[1] != null).map(([k, v, u]) => el("div", "", el("small", "", k), unit(v, u))))));
  if (d.chart) out.push(chart(d.chart));
  const cells = [["Average frame", p.mean, "ms"], ["Longest frame", p.max, "ms"], ["Jitter", p.jitter, "ms"], [p.cap ? `Under ${nice(p.cap)} fps` : "", p.under, "% of frames"], ["GPU load", p.gpu, "%"], ["CPU load", p.cpu, "%"],
    ["Game thread", p.game, "% of a core"], ["Render thread", p.render, "% of a core"], ["Power", p.watt, "W"], ["GPU power", p.gpuWatt, "W"]].filter((x) => x[0] && x[1] != null);
  if (cells.length) out.push(el("div", "cells", ...cells.map(([k, v, u]) => el("div", "", el("small", "", k), unit(v, u)))));
  const table = (rows, name) => { const t = el("table", "", el("tr", "", ...[name, "fps", "1 % low", "p99 ms"].map((x) => el("th", "", x))));
    for (const x of rows) t.append(el("tr", x.id === id ? "here" : "", el("td", "", x.id && x.id !== id ? linkTo("#job/" + x.id, x.label) : x.label || x.name, x.verdict && bad(x) ? el("small", "", " " + outcome(x)) : null), ...[x.fps, x.low, x.p99].map((v) => el("td", "", v == null ? "" : nice(v))))); return el("div", "tbl pad", t); };
  if (d.perf.length > 1) out.push(el("h2", "sub", "All measurements"), table(d.perf, "Name"));
  if (d.like.length > 1) out.push(el("h2", "sub", d.job.kind === "run" ? "Runs on this route" : "This session's runs"), table(d.like, "Newest first"));
  return out;
}
function header(title, back, state, cls) {
  if (back !== "queue") return el("div", "dhead" + (cls || ""), state);   // a session: its tab has the name and is the way back
  const b = el("button", "back"); b.type = "button";
  b.innerHTML = '<svg viewBox="0 0 14 14" aria-hidden="true"><path d="M9 2 4 7l5 5"/></svg>'; b.append("Queue");
  b.onclick = () => { if (history.state?.in) history.back(); else location.replace("#" + back); };
  return el("div", "dhead" + (cls || ""), b, el("h1", "", title), state);
}
const pair = (dl, k, v) => { if (v) dl.append(el("dt", "", k), el("dd", "", v)); };
const linkTo = (href, text) => { const a = el("a", "", text); a.href = href; return a; };
function drawJob(box, d) {
  const j = d.job, s = S.sessions.find((x) => x.sid.slice(0, 8) === j.sid.slice(0, 8));
  const st = j.status === "running" ? live("div", "state", () => (j.start ? `running for ${span(now() - j.start)} of about ${span(j.size)}` : "about to start"))
    : el("div", "state", j.status === "pending" ? "waiting" : j.fps ? `${bad(j) ? outcome(j) : j.verdict || "done"}, ${j.machine}, ${clock(j.end)}` : `${outcome(j)}, took ${span(j.ran)}`);
  const dl = el("dl");
  pair(dl, "Why", j.intent); pair(dl, "Where the task stands", d.progress); pair(dl, "Goal", d.goal);
  pair(dl, "Session", s ? linkTo("#session/" + s.sid, j.who === s.name ? s.name : `${j.who} (${s.name})`) : j.who);
  pair(dl, "Machine", `${j.machine}, ${j.kind}`); pair(dl, "Submitted", clock(j.at)); if (j.end) pair(dl, "Finished", clock(j.end));
  if (d.perf.length) pair(dl, "Took", span(j.ran)); pair(dl, "Held back by", j.blocked); pair(dl, "Tests", d.resource); pair(dl, "Folder", d.cwd);
  const parts = [header(j.label, "queue", st, bad(j) ? " you" : ""), ...(d.perf.length ? perfBox(d, j.id) : []), dl];
  if (d.log && j.status === "running") parts.push(el("h2", "sub", "Output now"), el("pre", "wrap", d.log));
  if (d.result) parts.push(el("h2", "sub", d.perf.length ? "Full report" : "Result"), el("pre", "", d.result));
  if (d.log && j.status !== "running") parts.push(el("h2", "sub", "Last output"), el("pre", "wrap", d.log));
  if (d.args) parts.push(el("h2", "sub", "Arguments"), el("pre", "wrap", d.args));
  const at = [...box.querySelectorAll("pre")].map((p) => p.scrollLeft);
  box._feed = null; box.replaceChildren(...parts); box.querySelectorAll("pre").forEach((p, i) => (p.scrollLeft = at[i] || 0));
}
function drawSession(box, d, fresh) {
  const s = S.sessions.find((x) => x.sid === route().id); if (!s) return gone(box, "sessions", "This session is closed.");
  const stay = fresh || atEnd();
  if (!box._feed) { box._top = el("div"); box._feed = el("div"); box.replaceChildren(box._top, box._feed); }
  const key = JSON.stringify(s);
  if (box._key !== key || fresh) {
    box._key = key; box._top.className = "";
    const dl = el("dl"), jobs = S.machines.flatMap((m) => [...m.run, ...m.next]).filter((j) => j.sid.slice(0, 8) === s.sid.slice(0, 8));
    pair(dl, "Question", s.status === "asleep" ? s.needs : ""); pair(dl, "Agents at work", s.agents.join(", "));
    if (jobs.length) { dl.append(el("dt", "", "Jobs in the queue"), ...jobs.map((j) => el("dd", "", linkTo("#job/" + j.id, j.label), j.status === "running" ? ` running on ${j.machine}` : ` for ${j.machine}`))); }
    pair(dl, "Model", s.model.replace("claude-", "")); pair(dl, "Folder", s.dir); pair(dl, "Open since", clock(s.started));
    box._head?.remove(); box._head = header(s.name, "sessions", live("div", "state", () => stateText(s)), yours(s) ? " you" : "");
    box.prepend(box._head); box._top.replaceChildren(el("h1", "name full", s.name), dl);
  }
  const list = [...d.items.map((g) => ({ ...g, i: g.at + "/" + g.k + "/" + (g.t || g.id || "").slice(0, 40) })), ...d.out.map((o) => ({ ...o, k: "out", i: o.id, late: now() - o.at > 6 }))];
  if (list.length) keyed(box._feed, list, (g) => g.i, (g) => (g.k === "out" ? outRow(g) : feedRow(g)));
  else { box._feed._rows = null; box._feed.replaceChildren(el("p", "empty", "Nothing has been said in this session yet.")); }
  if (stay) { bottom(); end = true; }
}
function gone(box, back, text) { box._feed = null; box.replaceChildren(header("Not here any more", back, el("div", "state", text))); }

// ---- pages ----
const route = () => { const [p, id] = location.hash.slice(1).split("/"); return { p: p || "sessions", id }; };
history.scrollRestoration = "manual";   // go() does it
const scrolls = {}; let shown = "", last = "#sessions";   // last: the sessions tab you come back to from the queue
function go() {
  const r = route(), box = $("detail"), deep = !!r.id, at = deep ? (r.p === "job" ? "queue" : "sessions") : r.p === "queue" ? "queue" : "sessions";
  const wide = matchMedia("(min-width:1000px)").matches, here = location.hash;
  if (shown !== here) { box.replaceChildren(); box._feed = box._key = box._head = null; view = null; }
  if (at === "sessions") last = here || "#sessions";
  for (const a of $("bar").children) {
    a.dataset.page === at ? a.setAttribute("aria-current", "page") : a.removeAttribute("aria-current");
    if (a.dataset.page === "sessions") a.href = at === "sessions" ? "#sessions" : last;
  }
  $("tabs-sessions").hidden = r.p === "job" || (at !== "sessions" && !wide); $("tabs-queue").hidden = deep || (at !== "queue" && !wide);
  document.body.classList.toggle("tabbed", r.p !== "job"); document.body.classList.toggle("both", !deep);
  sessionTabs(); if (shown !== here) for (const t of document.querySelectorAll(".tabs")) centre(t, !!shown);
  drawSay();
  $("sessions").hidden = deep || (!wide && at !== "sessions"); $("queue").hidden = deep || (!wide && at !== "queue"); box.hidden = !deep;
  if (shown !== here) { shown = here; page.scrollTo(0, deep ? 0 : scrolls[at] || 0); }
  if (deep && !view) box.replaceChildren(header("…", at, el("div", "state", "reading")));
  if (ws?.readyState === 1) ws.send(deep ? `${r.p}/${r.id}` : "none");
}
page.addEventListener("scroll", () => { const r = route(); if (!r.id && shown === location.hash) scrolls[r.p] = page.scrollTop; }, { passive: true });
addEventListener("hashchange", go);
addEventListener("click", (e) => { const a = e.target.closest?.('a[href^="#"]'); if (!a) return; e.preventDefault(); if (a.hash === location.hash) return page.scrollTo({ top: 0, behavior: "smooth" });
  const from = route(), to = a.hash.slice(1).split("/"), tabs = a.closest("nav") && (from.id ? from.p === "session" && to[0].startsWith("session") : !to[1]);   // tab to tab: no step back
  history[tabs ? "replaceState" : "pushState"]({ in: true }, "", a.hash); go(); });
addEventListener("popstate", go);
matchMedia("(min-width:1000px)").addEventListener("change", go);

// ---- a swipe goes to the tab beside; the page follows the finger ----
{
  const calm = matchMedia("(prefers-reduced-motion:reduce)"), EDGE = 22;   // px at the sides: the phone's own back gesture
  let g = null;
  const move = (x) => (page.style.transform = x && !calm.matches ? `translateX(${x}px)` : "");
  const sideways = (e) => { for (; e && e !== page; e = e.parentElement) if (e.scrollWidth > e.clientWidth + 1 && /auto|scroll/.test(getComputedStyle(e).overflowX)) return true; return false; };
  const settle = (from) => { move(0); if (from && !calm.matches) page.animate([{ transform: `translateX(${from}px)` }, { transform: "none" }], { duration: 220, easing: "cubic-bezier(.16,1,.3,1)" }); };
  page.addEventListener("touchstart", (e) => {
    if (g) { settle(g.on ? g.dx : 0); g = null; }
    const t = e.touches[0], bar = $(e.target.closest("#queue") || $("tabs-sessions").hidden ? "tabs-queue" : "tabs-sessions");   // below a short list the target is the page
    if (e.touches.length > 1 || bar.hidden || t.clientX < EDGE || t.clientX > innerWidth - EDGE || !getSelection().isCollapsed || sideways(e.target)) return;
    const tabs = [...bar.children], i = tabs.findIndex((x) => x.hasAttribute("aria-current"));
    g = { x: t.clientX, y: t.clientY, at: e.timeStamp, dx: 0, on: false, prev: i > 0 ? tabs[i - 1] : null, next: tabs[i + 1] };
  }, { passive: true });
  page.addEventListener("touchmove", (e) => {
    if (!g) return;
    const t = e.touches[0], dx = t.clientX - g.x, dy = t.clientY - g.y;
    if (e.touches.length > 1) { settle(g.on ? g.dx : 0); g = null; return; }
    if (!g.on) { if (Math.abs(dy) > 10 && Math.abs(dy) >= Math.abs(dx)) { g = null; return; } if (Math.abs(dx) < 10 || Math.abs(dx) < 1.5 * Math.abs(dy)) return; g.on = true; }
    if (e.cancelable) e.preventDefault();
    g.raw = dx; g.dx = (dx < 0 ? g.next : g.prev) ? dx : dx / 5; move(g.dx);   // no tab on that side: it only gives a little
  }, { passive: false });
  page.addEventListener("touchend", (e) => {
    const s = g; g = null; if (!s?.on) return;
    const to = s.raw < 0 ? s.next : s.prev, far = Math.abs(s.raw), quick = far / Math.max(1, e.timeStamp - s.at) > .3;
    if (!to?.isConnected || !(far > innerWidth * .28 || (quick && far > 36))) return settle(s.dx);
    to.click(); settle(-Math.sign(s.raw) * innerWidth * .35);
  });
  page.addEventListener("touchcancel", () => { if (g) settle(g.on ? g.dx : 0); g = null; });
}

// ---- the connection: open only while the page is on screen ----
function word(text) { const p = $("link"); p.hidden = !text; if (text) p.textContent = text; }
function connect() {
  if (document.hidden || (ws && ws.readyState < 2)) return;
  const w = (ws = new WebSocket(`${location.protocol === "https:" ? "wss" : "ws"}://${location.host}/ws`));
  const slow = setTimeout(() => w.close(), 5000);
  w.onopen = () => { clearTimeout(slow); retry = 0; lastWord = Date.now(); word(""); go(); };
  w.onmessage = (e) => {
    lastWord = Date.now(); const m = JSON.parse(e.data);
    if (m.now) skew = m.now - Date.now();
    if (m.sent) return sent(m);
    if ("view" in m) {
      const r = route(); if (m.view !== `${r.p}/${r.id}`) return;
      const fresh = !view, box = $("detail"); view = m;
      if (!m.data) return gone(box, r.p === "job" ? "queue" : "sessions", r.p === "job" ? "This job is no longer on record." : "This session is closed.");
      return r.p === "job" ? drawJob(box, m.data) : drawSession(box, m.data, fresh);
    }
    for (const k of ["machines", "done", "sessions"]) if (m[k]) S[k] = m[k];
    if (m.sessions) { drawSessions(); drawSay(); } if (m.machines || m.done) drawQueue();
    if (view?.data && route().p === "session" && (m.sessions || m.machines)) drawSession($("detail"), view.data);
  };
  w.onclose = () => { clearTimeout(slow); if (going) { clearTimeout(going.timer); going = null; note("The connection was lost while sending. Your text is still here."); grow(); } if (ws !== w) return; ws = null; if (document.hidden) return;
    if (++retry > 1) word(`No connection to the desktop. This is from ${clock(lastWord / 1000 + skew / 1000)}.`);
    setTimeout(connect, Math.min(5000, 400 * retry)); };
}
document.addEventListener("visibilitychange", () => { if (document.hidden) { const w = ws; ws = null; w?.close(); } else { retry = 0; connect(); } });
addEventListener("online", connect);
setInterval(() => { for (const e of document.querySelectorAll("[data-tick]")) e._tick(); 
  if (ws?.readyState === 1 && Date.now() - lastWord > 12000) { if (Date.now() - lastWord > 20000) ws.close(); else ws.send("ping"); } }, 1000);

drawSessions(); drawQueue(); go(); connect();

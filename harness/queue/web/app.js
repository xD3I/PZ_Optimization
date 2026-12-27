"use strict";
const $ = (id) => document.getElementById(id);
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
function pick(m) { only = m; drawQueue(); centre($("tabs-queue"), true); if (!matchMedia("(min-width:1000px)").matches) scrollTo(0, 0); }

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
  return j.fps ? `${Math.round(j.fps)} fps` : "done";
}
const bad = (j) => j.status === "failed" || (j.verdict && j.verdict !== "valid");
function doneRow(j) {
  const a = el("a", "row", el("div", "top", el("span", "", j.label), el("span", bad(j) ? "white" : "", outcome(j))),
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
    const last = g.l[g.l.length - 1], d = el("details", "", el("summary", "", el("b", "", count(g.l.length, "step")), el("span", "one", last.t || last.n)));
    for (const x of g.l) d.append(el("p", "", el("b", "", x.n), " " + x.t)); return d;
  }
  const b = el("div", "msg" + (g.k === "you" ? " mine" : ""), el("div", "when", `${g.k === "you" ? "You" : "Claude"}, ${clock(g.at)}`));
  if (g.k === "you") b.append(el("div", "", g.t)); else markdown(g.t, b);
  return b;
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
    : el("div", "state", j.status === "pending" ? "waiting" : `${outcome(j)}${j.p99 ? `, p99 ${j.p99} ms` : ""}, took ${span(j.ran)}`);
  const dl = el("dl");
  pair(dl, "Why", j.intent); pair(dl, "Where the task stands", d.progress); pair(dl, "Goal", d.goal);
  pair(dl, "Session", s ? linkTo("#session/" + s.sid, j.who === s.name ? s.name : `${j.who} (${s.name})`) : j.who);
  pair(dl, "Machine", `${j.machine}, ${j.kind}`); pair(dl, "Submitted", clock(j.at)); if (j.end) pair(dl, "Finished", clock(j.end));
  pair(dl, "Held back by", j.blocked); pair(dl, "Tests", d.resource); pair(dl, "Folder", d.cwd);
  const parts = [header(j.label, "queue", st, bad(j) ? " you" : ""), dl];
  if (d.log && j.status === "running") parts.push(el("h2", "sub", "Output now"), el("pre", "wrap", d.log));
  if (d.result) parts.push(el("h2", "sub", "Result"), el("pre", "", d.result));
  if (d.log && j.status !== "running") parts.push(el("h2", "sub", "Last output"), el("pre", "wrap", d.log));
  if (d.args) parts.push(el("h2", "sub", "Arguments"), el("pre", "wrap", d.args));
  const at = [...box.querySelectorAll("pre")].map((p) => p.scrollLeft);
  box._feed = null; box.replaceChildren(...parts); box.querySelectorAll("pre").forEach((p, i) => (p.scrollLeft = at[i] || 0));
}
function drawSession(box, d, fresh) {
  const s = S.sessions.find((x) => x.sid === route().id); if (!s) return gone(box, "sessions", "This session is closed.");
  const end = fresh || innerHeight + scrollY > document.documentElement.scrollHeight - 80;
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
  const groups = [];
  for (const x of d.items) { const g = groups[groups.length - 1]; if (x.k !== "tool") groups.push(x); else if (g?.k === "tools") g.l.push(x); else groups.push({ k: "tools", at: x.at, l: [x] }); }
  if (groups.length) keyed(box._feed, groups.map((g, i) => ({ ...g, i: g.at + "/" + g.k + "/" + (g.t || "").slice(0, 40) + (g.l ? g.l[0].t : "") })), (g) => g.i, feedRow);
  else { box._feed._rows = null; box._feed.replaceChildren(el("p", "empty", "Nothing has been said in this session yet.")); }
  if (end) scrollTo(0, document.documentElement.scrollHeight);
}
function gone(box, back, text) { box._feed = null; box.replaceChildren(header("Not here any more", back, el("div", "state", text))); }

// ---- pages ----
const route = () => { const [p, id] = location.hash.slice(1).split("/"); return { p: p || "sessions", id }; };
history.scrollRestoration = "manual";   // go() does it
const scrolls = {}; let shown = "", last = "#sessions";   // last: the sessions tab you come back to from the queue
function go() {
  const r = route(), box = $("detail"), deep = !!r.id, page = deep ? (r.p === "job" ? "queue" : "sessions") : r.p === "queue" ? "queue" : "sessions";
  const wide = matchMedia("(min-width:1000px)").matches, here = location.hash;
  if (shown !== here) { box.replaceChildren(); box._feed = box._key = box._head = null; view = null; }
  if (page === "sessions") last = here || "#sessions";
  for (const a of $("bar").children) {
    a.dataset.page === page ? a.setAttribute("aria-current", "page") : a.removeAttribute("aria-current");
    if (a.dataset.page === "sessions") a.href = page === "sessions" ? "#sessions" : last;
  }
  $("tabs-sessions").hidden = r.p === "job" || (page !== "sessions" && !wide); $("tabs-queue").hidden = deep || (page !== "queue" && !wide);
  document.body.className = (r.p === "job" ? "" : "tabbed") + (deep ? "" : " both");
  sessionTabs(); if (shown !== here) for (const t of document.querySelectorAll(".tabs")) centre(t, !!shown);
  $("sessions").hidden = deep || (!wide && page !== "sessions"); $("queue").hidden = deep || (!wide && page !== "queue"); box.hidden = !deep;
  if (shown !== here) { shown = here; scrollTo(0, deep ? 0 : scrolls[page] || 0); }
  if (deep && !view) box.replaceChildren(header("…", page, el("div", "state", "reading")));
  if (ws?.readyState === 1) ws.send(deep ? `${r.p}/${r.id}` : "none");
}
addEventListener("scroll", () => { const r = route(); if (!r.id && shown === location.hash) scrolls[r.p] = scrollY; }, { passive: true });
addEventListener("hashchange", go);
addEventListener("click", (e) => { const a = e.target.closest?.('a[href^="#"]'); if (!a) return; e.preventDefault(); if (a.hash === location.hash) return scrollTo({ top: 0, behavior: "smooth" });
  const from = route(), to = a.hash.slice(1).split("/"), tabs = a.closest("nav") && (from.id ? from.p === "session" && to[0].startsWith("session") : !to[1]);   // tab to tab: no step back
  history[tabs ? "replaceState" : "pushState"]({ in: true }, "", a.hash); go(); });
addEventListener("popstate", go);
matchMedia("(min-width:1000px)").addEventListener("change", go);

// ---- a swipe goes to the tab beside; the page follows the finger ----
{
  const page = document.querySelector("main"), calm = matchMedia("(prefers-reduced-motion:reduce)"), EDGE = 22;   // px at the sides: the phone's own back gesture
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
    if ("view" in m) {
      const r = route(); if (m.view !== `${r.p}/${r.id}`) return;
      const fresh = !view, box = $("detail"); view = m;
      if (!m.data) return gone(box, r.p === "job" ? "queue" : "sessions", r.p === "job" ? "This job is no longer on record." : "This session is closed.");
      return r.p === "job" ? drawJob(box, m.data) : drawSession(box, m.data, fresh);
    }
    for (const k of ["machines", "done", "sessions"]) if (m[k]) S[k] = m[k];
    if (m.sessions) drawSessions(); if (m.machines || m.done) drawQueue();
    if (view?.data && route().p === "session" && (m.sessions || m.machines)) drawSession($("detail"), view.data);
  };
  w.onclose = () => { clearTimeout(slow); if (ws !== w) return; ws = null; if (document.hidden) return;
    if (++retry > 1) word(`No connection to the desktop. This is from ${clock(lastWord / 1000 + skew / 1000)}.`);
    setTimeout(connect, Math.min(5000, 400 * retry)); };
}
document.addEventListener("visibilitychange", () => { if (document.hidden) { const w = ws; ws = null; w?.close(); } else { retry = 0; connect(); } });
addEventListener("online", connect);
setInterval(() => { for (const e of document.querySelectorAll("[data-tick]")) e._tick(); 
  if (ws?.readyState === 1 && Date.now() - lastWord > 12000) { if (Date.now() - lastWord > 20000) ws.close(); else ws.send("ping"); } }, 1000);

drawSessions(); drawQueue(); go(); connect();

// Messages from the phone to a session that is open on the desktop. Each is a file in <chat dir>/<session id>/, which the
// mod in chat-mod/ picks up inside that session; see there for the names.
import { readdirSync, readFileSync, statSync, mkdirSync, writeFileSync, renameSync, rmSync } from "node:fs";
import { homedir } from "node:os";
import { join } from "node:path";
import { filePic } from "./pics.js";

const DIR = process.env.PZQ_CHAT_DIR || join(homedir(), ".local/state/pzopt-chat");
mkdirSync(DIR, { recursive: true, mode: 0o700 });
const names = (d) => { try { return readdirSync(d); } catch { return []; } };
const seen = new Map();                // message id -> time: a phone that lost the connection sends the same one again

export const listens = (sid, since) => { try { return statSync(join(DIR, sid, "on")).mtimeMs >= since - 2000; } catch { return false; } };
// A picture is a file beside the messages; the message ends with a line for each, which the session opens like any other file.
const LINE = "[Picture from my phone, open it with Read: ", pic = (sid, id) => join(DIR, sid, "pics", id);
export function store(sid, id, b) {    // the file's name, or "" when it is no picture
  const kind = b[0] === 0xff && b[1] === 0xd8 ? "jpg" : b.readUInt32BE(0) === 0x89504e47 ? "png" : b.toString("latin1", 8, 12) === "WEBP" ? "webp" : "";
  if (!kind || !/^\w{8,24}$/.test(id)) return "";
  mkdirSync(join(DIR, sid, "pics"), { recursive: true, mode: 0o700 }); writeFileSync(pic(sid, `${id}.${kind}`), b, { mode: 0o600 }); return `${id}.${kind}`;
}
export function split(text) {          // a message as it went in -> its words and its pictures
  const pics = [], names = [], t = text.split("\n").filter((l) => { const p = l.startsWith(LINE + DIR) && l.endsWith("]") ? filePic(l.slice(LINE.length, -1)) : ""; if (p) { pics.push(p); names.push(l.slice(l.lastIndexOf("/") + 1, -1)); } return !p; }).join("\n").trim();
  return { t, pics, names };
}
export function say(sid, id, text, pics = []) {   // "" or why not
  if (!/^\w{8,24}$/.test(id) || typeof text !== "string" || !Array.isArray(pics)) return "The message is empty.";
  text = text.trim(); if (!text && !pics.length) return "The message is empty.";
  if (pics.length > 10) return "Ten pictures at most.";
  for (const p of pics) if (!/^\w{8,24}\.(jpg|png|webp)$/.test(p) || !filePic(pic(sid, p))) return "A picture did not arrive. Attach it again.";
  if (text.length > 20000) return "The message is too long (20,000 characters at most).";
  if (seen.has(id)) return "";
  const p = join(DIR, sid, `${Date.now()}-${id}`);
  text = [text, ...pics.map((x) => `${LINE}${pic(sid, x)}]`)].filter(Boolean).join("\n");
  try { writeFileSync(p + ".tmp", text, { mode: 0o600 }); renameSync(p + ".tmp", p + ".msg"); } catch (e) { return `The desktop could not store it: ${e.code}.`; }
  seen.set(id, Date.now()); if (seen.size > 500) seen.delete(seen.keys().next().value);
  return "";
}
export function outbox(sid) {          // what has not entered the session yet
  const out = [];
  for (const n of names(join(DIR, sid)).sort()) {
    const m = n.match(/^(\d+)-(\w+)\.(msg|sent|no)$/); if (!m) continue;
    let t; try { t = readFileSync(join(DIR, sid, n), "utf8"); } catch { continue; }
    const o = { id: m[2], at: Math.round(+m[1] / 1000), s: m[3], t };
    if (m[3] === "no") { const i = t.indexOf("\n"); o.why = t.slice(0, i); o.t = t.slice(i + 1); }
    Object.assign(o, split(o.t)); out.push(o);
  }
  return out;
}
export function forget(sid, id) {      // a refused message, or one nobody has picked up yet; true when it is gone
  for (const n of names(join(DIR, sid))) if (/^\d+-\w+\.(msg|no)$/.test(n) && n.split(/[-.]/)[1] === id) { rmSync(join(DIR, sid, n), { force: true }); return true; }
  return false;
}
export function sweep(live) {          // folders nothing was put into for a month
  for (const n of names(DIR)) if (/^[\w-]{36}$/.test(n) && !live.has(n)) { const d = join(DIR, n); try { if (Date.now() - statSync(d).mtimeMs > 30 * 86400_000) rmSync(d, { recursive: true }); } catch {} }
}

// The pictures of a session: the ones in its transcript (what it looked at, what was pasted) are read from there when a phone
// asks for one; the ones it names in a message are files. Only what was found that way can be asked for, by its key.
import { openSync, readSync, closeSync, readFileSync, statSync } from "node:fs";
import { createHash } from "node:crypto";
import { homedir } from "node:os";
import { join, isAbsolute } from "node:path";

const known = new Map();               // key -> { path, at, n } a line of a transcript and the picture's place in it, or { file }
const TYPE = { png: "image/png", jpg: "image/jpeg", jpeg: "image/jpeg", webp: "image/webp", gif: "image/gif", avif: "image/avif" };
const keep = (id, v) => { const k = createHash("sha256").update(id).digest("base64url").slice(0, 22); known.set(k, v); return k; };
function* inside(c) { if (Array.isArray(c)) for (const x of c) { if (x?.type === "image" && x.source?.type === "base64") yield x.source; else if (x?.type === "tool_result") yield* inside(x.content); } }

export const picsOf = (content, path, at, len) => [...inside(content)].map((_, n) => keep(`${path}:${at}:${n}`, { path, at, len, n }));
export function filesIn(text, cwd) {   // picture files named in a message, that exist
  const out = [];
  for (const m of text.matchAll(/(?:^|[\s`("'\[])((?:~\/|\.{0,2}\/)?[\w@%+=:,.\/-]+\.(?:png|jpe?g|webp|gif|avif))(?=$|[\s`)"'\],.;:!?])/gim)) {
    const p = m[1].startsWith("~/") ? join(homedir(), m[1].slice(2)) : isAbsolute(m[1]) ? m[1] : join(cwd, m[1]);
    const f = filePic(p); if (f && !out.includes(f)) out.push(f); if (out.length >= 8) break;
  }
  return out;
}
export function filePic(p) { try { const s = statSync(p); return s.isFile() && s.size < 40e6 ? keep(`${p}:${s.mtimeMs}`, { file: p }) : ""; } catch { return ""; } }
export function picture(key) {         // { type, data } or null
  const v = known.get(key); if (!v) return null;
  try {
    if (v.file) return { type: TYPE[v.file.split(".").pop().toLowerCase()], data: readFileSync(v.file) };
    const b = Buffer.allocUnsafe(v.len), fd = openSync(v.path, "r"); try { readSync(fd, b, 0, v.len, v.at); } finally { closeSync(fd); }
    const d = JSON.parse(b.toString("utf8")), s = [...inside(d.message?.content ?? d.attachment?.prompt)][v.n];
    return Object.values(TYPE).includes(s.media_type) ? { type: s.media_type, data: Buffer.from(s.data, "base64") } : null;
  } catch { return null; }
}

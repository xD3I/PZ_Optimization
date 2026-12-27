// Messages written on the phone (harness/queue/web) enter this session. The web server puts each into
// <PZQ_CHAT_DIR or ~/.local/state/pzopt-chat>/<session id>/<time>-<id>.msg; once a second this looks for them.
//   on     this session listens (written at the start and when the session id changes)
//   .msg   waits        .sent  handed to Claude Code, enters at the next step        .no  refused, the reason in it
// The text is the person's own, so the model reads it as such; Claude Code still marks it as coming from this mod,
// and what only the person at the desktop can approve stays there.
import type { Register } from 'claude-code'

export const register: Register = (on) => {
  let here = ''                                                    // this session's folder, once it says that it listens
  let answer: ((text: string) => void) | undefined                 // set while a question is open on the desktop
  on('tool.call', { tool: 'AskUserQuestion' }, async ($, e, next) => {
    const phone = new Promise<string>((r) => { answer = r }), mine = answer
    try {
      return await Promise.race([next(e), phone.then((text) => ({ deny: `The user did not use the dialog: they answered from their phone, in their own words: ${text}` }))])
    } finally { if (answer === mine) answer = undefined }
  }).catch(($, e, next) => next(e))
  on('session.start', async ($, e, next) => {
    const result = await next(e)
    if ((await $.session.surfaces()).length === 0) return result   // claude -p: nobody chats with it
    const base = (await $.env.get('PZQ_CHAT_DIR')) || `${await $.env.get('HOME')}/.local/state/pzopt-chat`
    let looking = false
    const look = async () => {
      const dir = `${base}/${await $.session.id()}`
      if (dir !== here) { await $.fs.write(`${dir}/on`, String(await $.clock.now())); here = dir }
      const waiting = (await $.fs.list(dir)).map((f) => f.name).filter((n) => /^\d+-\w+\.msg$/.test(n)).sort()
      for (const name of waiting) {
        const path = `${dir}/${name}`, sent = path.replace(/msg$/, 'sent'), text = await $.fs.read(path)
        await $.fs.rename(path, sent)                              // first: a message must never enter twice
        const done = (reason?: string) => (reason === undefined ? $.fs.remove(sent)
          : $.fs.write(sent.replace(/sent$/, 'no'), `${reason}\n${text}`).then(() => $.fs.remove(sent))).catch(() => {})
        if (answer) { const give = answer; answer = undefined; give(text); await done(); continue }
        void $.prompt.submit({ text, asUser: true, wait: false }).then((r) => done(r.drop), (x) => done(String(x?.message ?? x)))
      }
    }
    $.clock.every(1000, async () => {
      if (looking) return
      looking = true
      try { await look() } catch {} finally { looking = false }
    })
    return result
  })
  on('session.end', async ($, e, next) => {                        // closed, cleared or the mod switched off
    const was = here; here = ''
    if (was) await $.fs.remove(`${was}/on`).catch(() => {})
    return next(e)
  })
}

---
name: release-windows
description: Build the release zip of the class overrides (same zip for Windows and Linux) and publish it with the install.sh / install.ps1 installers as GitHub release assets. Use when asked for a new Windows or Linux build, a release, a zip for the Windows test, or to update the release asset after a change under src/ or the installers.
---

# Windows release

```bash
scripts/release.sh                        # build + test + build/pzopt-<rev>-classes.zip
scripts/release.sh --publish              # ...then gh release create b<version>-<yyyymmdd>-<hhmm>-<commit>
scripts/release.sh --publish --notes "Adds X and Y over the previous build."
```

**A release is for the current game version only** (master; maintainer, 2026-12-24; CLAUDE.md "Releasing"): the commands above are all of it. Players of
an older game keep the newest release that has a zip for their revision.

Only when the maintainer asks for the older versions too (`scripts/versions.conf`), with M = the master commit `scripts/release.sh --status` names:

1. For each `build-<version>` branch, in a checkout of its pushed head: `PZ_DIR=<install of versions.conf> scripts/release.sh --for M` (build + audit +
   tests + zip into `~/.cache/pzopt-release/M/`). Unpinned, through the queue as a `cmd` job.
2. In a detached worktree of M: `scripts/release.sh --publish --all-versions --notes "..."`. It checks every zip (revision, `commit=M`, source on the pushed
   branch) and uploads them all to one release.

`--for` writes M as the zip's `commit=` (the branch's own commit is `source=`): the in-game updater compares `commit=` with the tag, and a zip that named
its branch commit would be offered as an update for ever. The Workshop item carries only the zip of the version in the tag.

What the script does, in order:

1. `scripts/build.sh` (javac against the local jar, `build/classes/`) and `scripts/test.sh`.
2. Zips the flat content of `build/classes/` (class files, `media/lua/...`,
   `pzopt/build-info.properties`) plus a manifest `pzopt-files.txt` listing every entry.
   Python `zipfile` is used because this machine has no `zip` binary.
3. With `--publish`: tags the full SHA of HEAD as `b<game version>-<yyyymmdd>-<hhmm>-<short commit>` (UTC; GitHub lists releases by creation day, then by tag name, so the time keeps them in order; the `b` stops GitHub from ranking names that parse as versions, `42.20.4-...`, above the rest of their day; `win-` tags until 2026-09-29) and
   uploads the zip plus the repo-root `install.sh` and `install.ps1` with notes carrying the build date, commit, revision, manifest count and
   sha256. One release per commit; an existing release of the commit makes it stop.

Rules and gotchas:

- **Publish only from a pushed, clean commit.** The script refuses if `src/` or `build.sh`
  has uncommitted changes or HEAD is not on `origin/master`; the tag must describe the bytes
  in the zip. Commit and push first (only when asked for the commit).
- **Never overwrite an earlier asset.** Each build gets its own release; the previous test
  build (`win-test-b0bbce05d5`) stays as the reference the Windows results were taken on.
- **Release notes format (maintainer, 2026-12-14):** `--notes` is a brief summary of the release with some numbers for
  reference (markdown, several lines allowed: `--notes "$(cat notes.md)"`; read `git log <last tag>..HEAD`). release.sh
  appends the settings the release adds, one table row each: key - name in the menu - menu category - short description
  (`scripts/release-settings.py`: Config keys at HEAD missing from the previous release tag; name, category and the tip's
  first sentence from the menu Lua under luajit; `dev*` keys counted, removed keys listed). Preview it with
  `scripts/release-settings.py` before publishing; `discord-announce.py` turns the table into one bullet per setting.
- The Windows install/uninstall steps live in `docs/windows-test.md`; it quotes the manifest
  line count (`Measure-Object -Line`). Update that number if it changed, and add a results
  section there when Windows numbers come back.
- The game revision in the tag comes from `build-info.properties`; after a game update run the
  `game-update` skill first, otherwise the guard on Windows disables the overrides.
- The installers (`install.sh`, `install.ps1`) are standalone: they find the game via Steam's
  library list, read the revision from the jar, download the matching zip (curl, or `gh`
  when logged in) and write `pzopt-installed.txt` in the `pzopt.sh`
  format. Test them against a temp folder holding a symlinked jar and a copied launcher JSON,
  never the real game dir; portable PowerShell (`/tmp/pwsh/pwsh` when present, else the
  linux-x64 tarball from PowerShell's GitHub releases) runs `install.ps1` on Linux.
- Building does not touch the game dir, so no peer-session check is needed for a build-only
  run. It does not install either; use `build-install` for that.

## Steam Workshop mirror

After `--publish`, `scripts/workshop.sh --zip build/pzopt-<rev>-classes.zip` stages the same
zip as a Workshop item under `~/Zomboid/Workshop/PZ_Optimization/` (pure distribution: the
tree unpacked under `42/pzopt-classes/` plus `install.ps1` and `install.bash`, which is
`install.sh` renamed because the uploader bans `.sh`, `.zip`, `.bat`, `.exe`, `.dll`, `.so`).
The upload itself is in the game launched through Steam (Workshop > Create/Update item);
the first upload writes `id=` into `workshop.txt`, which goes to `docs/workshop/workshop.txt`.
Both installers auto-detect a `pzopt-classes/` sibling, so the Workshop instructions are one
line per OS. Details: `docs/workshop.md`.

## Steam Workshop deploy (hands-off, 2026-09-21)

### A user-visible change gets a "New!" section on the page, as one animated GIF

Before the upload, when the release adds something a player sees (a mode, a button, a scene
that got faster), the description gets a section at the top, right after the showcase GIF:

```
[h1]New! <feature name>[/h1]
[img]https://raw.githubusercontent.com/xD3I/PZ_Optimization/master/docs/workshop/images/<NN>-<slug>.gif[/img]
```

**Nothing else in the section: the GIF carries all the text.** Since 2026-09-24 the card is animated
(`harness/newcard.py`, first used by `harness/audio-card-gif.py`): the same card as the still ones
(the previous look: dark panel, title "New! ..." in green top left, the measurement date top right,
stock amber / new green; new cards follow `docs/media-style.md`, the strip template) at 1280 px wide, with **the change itself playing in the left half** (stock vs
this release from the runs behind the numbers, e.g. two recordings cut at the same route second,
anything that makes the difference visible drawn over them) and **the card's text in the right half**:
the intro lines (what the feature is, the machine), the stock-vs-new table with a bar per row and the
change column; the footer runs under both. **Size the text for the page, not the file:** Steam's description column
is 655 px wide, so the card shows at about half size; `newcard.Card.SIZES` (body 24 px, title 46) reads at ~12 px there.
Check a frame scaled to 655 px wide before using it (the first GIF, 1920 px with 15-18 px text, was unreadable). A card script fills `Card(title, date, intro, rows, footer)`,
draws each frame's left slot (`card.media`) over `card.base()` and calls `write_gif()` (one palette,
gifsicle -O3, no lossy: it speckles the static text; real-time delays). Render it as a queue `media` job (it decodes the recordings); keep it
under ~8 MB (GitHub raw serves it; GitHub caps GIFs at 10 MB). Number it after the last image in
`docs/workshop/images/` and list it in `docs/workshop.md` (Images). The still cards before 26 stay JPGs.
Steps, in order:

1. Render the GIF; look at a frame of it (`ffmpeg -i <gif> -vf select=eq(n\,30) -frames:v 1 /tmp/x.png`,
   Read) and at `--still` output before using it.
2. Add the two lines to `docs/workshop/description.txt` with the long raw GitHub URL. `scripts/workshop.sh`
   stages the page with every `[img]` URL swapped for a da.gd link (`scripts/workshop-shorten.py`, cache
   `docs/workshop/short-urls.txt`: a new image gets its link created and checked at staging; commit the
   cache), prints `page: N characters` and refuses a page over 7,900 (Steam's limit is 8,000, the game
   appends ~50). The short links saved 1,640 characters on 2026-09-24 (7,825 -> 6,185). Only da.gd works:
   Steam loads description images with `crossorigin="anonymous"`, and TinyURL's and spoo.me's redirects
   lack `Access-Control-Allow-Origin: *`, so those images break. The previous "New!" section moves down or goes when the next one arrives (except the install card `40-install.gif`,
   pinned right under the "Install" heading: it never moves with the New! stack); the README keeps the long form.
3. Commit the script, the GIF and the description and **push master first**: the
   `[img]` URLs are raw GitHub links to `master`, so the page shows a broken image until the
   push is public.
4. `scripts/workshop.sh --zip <the release zip>` re-stages `workshop.txt` from the description,
   copy it to `docs/workshop/workshop.txt`, commit, then the upload below. Verify on
   the item page, not only the changelog: `curl -s
   https://steamcommunity.com/sharedfiles/filedetails/?id=3805285544 | grep -c 'New!'` must be
   1 and the page must contain the image's raw URL. Re-staging usually re-encodes
   `preview.png`, so Steam records a new manifest and a changelog entry (2026-09-21 15:56,
   "Page update ..."); when it does not (`No content change detected`), the page check is the
   only proof.

**Upload = one Steamworks API call (2026-09-24), no game, no OCR:** `scripts/workshop-upload.py --notes "<change
notes>"` loads the game's `natives/libsteam_api.so` with `SteamAppId=108600`, attaches to the running, logged-on
Steam client (no password, no steamcmd) and does what the in-game uploader did with the same `workshop.txt` (title,
description + `Workshop ID:` / `Mod ID:` lines, visibility, tags, `Contents/`), plus the animated `preview.gif`
(≤ 1,000,000 bytes; else `preview.png`), then `SubmitItemUpdate` with the notes. Its own `SubmitItemUpdateResult_t` is the
verdict (`upload OK: EResult 1`), with the `workshop_log.txt` lines printed beside it; a few seconds end to end.
Nothing touches the game dir or the display, so it can run while a benchmark is going. `--check` does everything but
the submit (Steam session, fields, paths). Stage and upload in one command:

```bash
tail -3 ~/.local/share/Steam/logs/connection_log.txt       # ends in "[Logged On", no "Session Replaced"
scripts/workshop.sh --tag b<version>-<yyyymmdd>-<hhmm>-<commit> --upload "<change notes>"
cp ~/Zomboid/Workshop/PZ_Optimization/workshop.txt docs/workshop/workshop.txt   # then commit it
```

Queued form (a `result.txt` with the verification): `harness/queue.sh submit workshop --wait --notes "<change notes>"
-- --tag b<version>-<yyyymmdd>-<hhmm>-<commit>`: Steam session check with one client restart, `workshop.sh`, `workshop-upload.py`,
`workshop_log.txt` + change-notes page, `workshop.txt` copied to `docs/workshop/`. It skips the game / run / locked
screen preflight, since the upload uses neither.

If the connection log shows `Session Replaced` / `Logged Off` (or the upload ends in EResult 2 / 3 / 21 / 34):
`steam -shutdown`, wait for `pgrep -x steam` to clear, `setsid steam &`, wait ~20 s, re-check (the cached login
reconnects on its own; if it asks for a password or Steam Guard, hand over to the maintainer).

The game is only needed to *create* a new item (Main menu > Workshop > Create and update items; it writes `id=`
into `workshop.txt`). The OCR-driven click sequence through the game's wizard (`ui-drive.py workshop`, 2026-09-21
to 09-24) is gone; `git show c6c0ac1:harness/ui-drive.py` has it.

Change notes: one paragraph, "Release <commit> (Build <version>, game revision <rev>). <what changed for users>.
Everything else is unchanged from the previous upload (...)". The upload is ~6 s.

Verify the page too:

```bash
grep 3805285544 ~/.local/share/Steam/logs/workshop_log.txt | tail -3   # "Uploaded new content (ManifestID ...)" + "Upload finished ... : OK"
```
and fetch `https://steamcommunity.com/sharedfiles/filedetails/changelog/3805285544`: the new entry
must be the first one. A description-only update (same files) gets no changelog entry at all (`No content
change detected`): verify it on the item page instead. EResult 8 (`InvalidParam`) = the description
is over Steam's 8,000 characters (`workshop-upload.py` prints the length it sends, `Workshop ID` / `Mod ID` lines
included): trim `docs/workshop/description.txt`, re-stage, upload again. EResult 2 with `Failed to initialize build
on server (No Connection)` in `workshop_log.txt` = the Steam session is dead (restart Steam, above).

## Discord announcement (every release, 2026-10-04)

Every release is announced in the project's Discord server (https://discord.gg/wD7T4a53e7) once it is on the Workshop.
`scripts/workshop.sh --tag <tag> --upload ...` and the queued `workshop` job run `scripts/discord-announce.py --tag <tag>`
after a successful upload: an embed with the release title and link, the release body's `--notes` part, and the Workshop
+ GitHub install links. A tag is posted once (`~/.config/pzopt/discord-announced.txt`; `--force` re-posts). For a better
first line than the release title, post it yourself before the upload with `--headline "<the change in a few words>"`
(the automatic step then sees the tag as done). `--dry-run` prints the payload.

The invite link cannot post; the script needs a channel webhook URL (Discord: channel > Edit Channel > Integrations >
Webhooks > New Webhook > Copy Webhook URL) in `~/.config/pzopt/discord-webhook` or `$PZOPT_DISCORD_WEBHOOK`. It is a write
credential and this repo is public: never commit it, never echo it into a log. Without it the step prints
`discord: no webhook URL` and the upload still counts as done; post the release by hand once the URL is there.

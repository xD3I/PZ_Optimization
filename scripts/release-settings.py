#!/usr/bin/env python3
"""The settings a release adds, as the release notes' table (maintainer, 2026-12-14: every release's notes carry a short
summary with some numbers, then the list of the settings it adds, one row each: key - name in the menu - menu category -
short description).

A release's settings are the pzopt.Config keys declared at HEAD (`bool|integer|string|aoStrength("key"`, as
scripts/option-dates.py reads them) and absent from the previous release tag's Config.java. Name, category and description
come from the PZ OPTIMIZATION screen itself: the entries of src/lua/client/pzopt/pzopt_optimizations_options.lua (label, tip)
and the layout of pzopt_optimizations_layout.lua (group > category > section), loaded under luajit / lua5.1 with the same
stubbed globals as tests/lua/setting-leaves.lua. The description is the tip's first sentence. Keys with no menu entry (dev*
rigs, internal numbers) are counted on one line, not listed; keys the release removes get a line too.

  scripts/release-settings.py                 # markdown for release.sh (previous tag = newest release tag before HEAD)
  scripts/release-settings.py --since <tag>   # against a given tag
  scripts/release-settings.py --tsv           # key, name, category, description (one row per menu setting)
"""
import argparse
import re
import shutil
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
CONFIG = "src/pzopt/pzopt/Config.java"
DECL = re.compile(r'\b(?:bool|integer|string|aoStrength)\(\s*"(\w+)"')
TAGS = ("refs/tags/b4[0-9].*", "refs/tags/win-*")

DUMP = r'''
local stub
stub = setmetatable({}, { __index = function() return stub end, __call = function() return stub end,
    __concat = function() return "" end })
setmetatable(_G, { __index = function() return stub end })
local function s(v) if type(v) ~= "string" then return "" end return (v:gsub("[\t\r\n]", " ")) end
assert((loadfile)("src/lua/client/pzopt/pzopt_optimizations_layout.lua"))()
local L = rawget(_G, "PzoptSettingsLayout")
local src = assert(io.open("src/lua/client/pzopt/pzopt_optimizations_options.lua")):read("*a")
src = src .. "\n__RS = { SECTIONS, ENHANCEMENT_SECTIONS, PROFILER_SECTIONS }\n"
assert((loadstring or load)(src, "options"))()
for _, list in ipairs(rawget(_G, "__RS")) do
    for _, sec in ipairs(list) do
        for _, e in ipairs(sec.entries or {}) do
            if type(e.key) == "string" then print("E\t" .. e.key .. "\t" .. s(e.label) .. "\t" .. s(e.tip) .. "\t" .. s(sec.title)) end
        end
    end
end
for _, g in ipairs(L.groups or {}) do
    for _, c in ipairs(g.cats or {}) do
        for _, sb in ipairs(c.subs or {}) do
            for _, k in ipairs(sb.keys or {}) do
                print("L\t" .. k .. "\t" .. s(g.title) .. "\t" .. s(c.title) .. "\t" .. s(sb.title))
            end
            for _, name in ipairs(sb.sections or {}) do
                print("S\t" .. s(name) .. "\t" .. s(g.title) .. "\t" .. s(c.title) .. "\t" .. s(sb.title))
            end
        end
    end
end
'''


def git(*args):
    return subprocess.run(["git", "-C", str(ROOT), *args], check=True, capture_output=True, text=True).stdout


def previous_tag():
    """The newest release tag that is an ancestor of HEAD and does not point at HEAD itself."""
    head = git("rev-parse", "HEAD").strip()
    rows = git("for-each-ref", "--sort=-creatordate", "--format=%(refname:short) %(objectname) %(*objectname)", *TAGS)
    for row in rows.splitlines():
        parts = row.split()
        tag, target = parts[0], parts[-1]
        if target == head:
            continue
        if subprocess.run(["git", "-C", str(ROOT), "merge-base", "--is-ancestor", tag, "HEAD"]).returncode == 0:
            return tag
    return None


def menu():
    lua = shutil.which("luajit") or shutil.which("lua5.1") or shutil.which("lua")
    if not lua:
        return {}, {}, {}
    out = subprocess.run([lua, "-"], input=DUMP, cwd=ROOT, capture_output=True, text=True)
    if out.returncode != 0:
        print("release-settings: menu dump failed: %s" % out.stderr.strip()[:300], file=sys.stderr)
        return {}, {}, {}
    entries, place, section_of, by_section, rank = {}, {}, {}, [], {}
    for line in out.stdout.splitlines():
        f = line.split("\t")
        if f[0] == "E" and len(f) >= 4:
            entries.setdefault(f[1], (f[2], f[3]))
            if len(f) >= 5:
                section_of.setdefault(f[1], f[4])
        elif f[0] == "L" and len(f) >= 5:
            where = " › ".join(x for x in f[2:5] if x)
            place.setdefault(f[1], where)
            rank.setdefault(where, len(rank))
        elif f[0] == "S" and len(f) >= 5:
            where = " › ".join(x for x in f[2:5] if x)
            by_section.append((f[1], where))
            rank.setdefault(where, len(rank))
    # Visuals subsections list section titles (a layout name may be the start of the section's full title)
    for k, title in section_of.items():
        if k not in place:
            for name, where in by_section:
                if name and title.startswith(name):
                    place[k] = where
                    break
    return entries, place, rank


def first_sentence(tip):
    tip = re.sub(r"\s+", " ", tip).strip()
    m = re.match(r"(.+?[.!?])(\s|$)", tip)
    text = m.group(1) if m else tip
    return text if len(text) <= 320 else text[:317].rsplit(" ", 1)[0] + " …"


def cell(text):
    return text.replace("|", "\\|")


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--since", help="the previous release tag (default: the newest release tag before HEAD)")
    ap.add_argument("--tsv", action="store_true", help="tab-separated rows instead of markdown")
    a = ap.parse_args()
    since = a.since or previous_tag()
    now = [m.group(1) for m in DECL.finditer((ROOT / CONFIG).read_text())]
    before = set(DECL.findall(git("show", "%s:%s" % (since, CONFIG)))) if since else set()
    added = [k for i, k in enumerate(now) if k not in before and k not in now[:i]]
    removed = sorted(before - set(now))
    entries, place, rank = menu()
    # in the screen's order: the layout's sections as it lists them, then Config order inside a section
    order = {k: i for i, k in enumerate(added)}
    rows = sorted(((k, *entries[k]) for k in added if k in entries),
                  key=lambda r: (rank.get(place.get(r[0]), len(rank)), order[r[0]]))
    hidden = [k for k in added if k not in entries]
    if a.tsv:
        for k, label, tip in rows:
            print("\t".join((k, label, place.get(k, ""), first_sentence(tip))))
        return
    if not rows and not hidden and not removed:
        print("No new settings since %s." % since)
        return
    if rows:
        print("### Settings added in this release (%d)\n" % len(rows))
        print("All are in the PZ OPTIMIZATION screen (main menu or pause menu).\n")
        print("| Key | Name in the menu | Menu category | What it does |")
        print("|---|---|---|---|")
        for k, label, tip in rows:
            print("| `%s` | %s | %s | %s |" % (k, cell(label), cell(place.get(k, "")), cell(first_sentence(tip))))
        print()
    if hidden:
        dev = [k for k in hidden if k.startswith("dev")]
        other = [k for k in hidden if not k.startswith("dev")]
        bits = []
        if other:
            bits.append("%d without a menu entry (%s)" % (len(other), ", ".join("`%s`" % k for k in other)))
        if dev:
            bits.append("%d developer / test-rig keys (`dev*`)" % len(dev))
        print("Also new: %s.\n" % "; ".join(bits))
    if removed:
        print("Removed: %s.\n" % ", ".join("`%s`" % k for k in removed))
    print("_Compared with %s._" % since)


if __name__ == "__main__":
    main()

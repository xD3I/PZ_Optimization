#!/usr/bin/env python3
"""The bench save of a run, made from its template by putting back only what the last run changed.

  bench-save.py <template dir> <bench save dir> [--pool <dir>] [--full] [--verify]

The bench save used to be deleted and copied before every run: 71,744 files, 313 MB, 22 s on the Mac. A run changes a few
hundred of them. Now the save stays, and a manifest beside it has every file's size, mtime, ctime and inode as they were when
this script last left it. A file whose entry differs now was touched since and is copied from the template again; a file the
template has not is deleted. The ctime is what makes this safe: every write, rename or chmod sets it and no program can set it
back. A file with a second hard link (run.sh --keep-save) is replaced too, so that a later run cannot write into a kept save.
Hard links to the template would not do: the game writes some files in place, and that would change the template.

Runs with different templates alternate, so the save of another template is moved to the pool (a rename), not thrown away.
No manifest, a stale one, or an interrupted run of this script: the save is copied whole, as before. --full asks for that.
--verify compares every byte with the template afterwards (exit 1 on a difference).
"""
import argparse, hashlib, os, pickle, shutil, subprocess, sys, time

VERSION = 1


def scan(root):
    """{relative path: (size, mtime, ctime, inode, links)} of the files, and the set of the directories."""
    files, dirs, todo = {}, set(), [""]
    while todo:
        rel = todo.pop()
        with os.scandir(os.path.join(root, rel) if rel else root) as it:
            for e in it:
                p = rel + "/" + e.name if rel else e.name
                if e.is_dir(follow_symlinks=False):
                    dirs.add(p)
                    todo.append(p)
                else:
                    s = e.stat(follow_symlinks=False)
                    files[p] = (s.st_size, s.st_mtime_ns, s.st_ctime_ns, s.st_ino, s.st_nlink)
    return files, dirs


def copy_tree(src, dst):
    if sys.platform == "darwin":  # -c: APFS clones
        subprocess.run(["cp", "-cR", src, dst], check=True)
    else:
        subprocess.run(["cp", "-r", "--reflink=auto", src, dst], check=True)


def remove(path):
    if os.path.isdir(path) and not os.path.islink(path):
        shutil.rmtree(path)
    elif os.path.lexists(path):
        os.unlink(path)


def load(path):
    try:
        with open(path, "rb") as f:
            m = pickle.load(f)
        return m if m.get("version") == VERSION else None
    except (OSError, pickle.UnpicklingError, EOFError, AttributeError, ValueError):
        return None


def main():
    a = argparse.ArgumentParser()
    a.add_argument("template")
    a.add_argument("bench")
    a.add_argument("--pool")
    a.add_argument("--full", action="store_true")
    a.add_argument("--verify", action="store_true")
    o = a.parse_args()
    t0 = time.time()
    template, bench = os.path.realpath(o.template), os.path.abspath(o.bench)
    if os.path.basename(bench) != "pzopt-bench":
        sys.exit("bench-save.py: %s is not a bench save" % bench)  # never a player's save
    if not os.path.isdir(template) or template == bench:
        sys.exit("bench-save.py: no template %s" % template)
    pool = o.pool or os.path.join(os.path.dirname(os.path.dirname(os.path.dirname(bench))), "pzopt-bench-saves")
    os.makedirs(pool, exist_ok=True)
    key = lambda t: os.path.basename(t) + "-" + hashlib.sha1((t + "\0" + bench).encode()).hexdigest()[:8]
    current = os.path.join(pool, "current-" + hashlib.sha1(bench.encode()).hexdigest()[:8])  # which template the save in place is from
    try:
        with open(current) as f:
            last = f.read().strip()
    except OSError:
        last = ""
    mine = key(template)
    manifest = os.path.join(pool, mine + ".manifest")
    if last != mine:
        if last and os.path.isdir(bench) and os.path.exists(os.path.join(pool, last + ".manifest")):
            remove(os.path.join(pool, last))
            os.rename(bench, os.path.join(pool, last))
        else:
            remove(bench)
        remove(current)
        if os.path.isdir(os.path.join(pool, mine)):
            os.rename(os.path.join(pool, mine), bench)
        with open(current, "w") as f:
            f.write(mine)

    old = None if o.full or not os.path.isdir(bench) else load(manifest)
    remove(manifest)  # until this script is through there is no valid one
    want, want_dirs = scan(template)
    copied = deleted = 0
    if old is not None:
        have, have_dirs = scan(bench)
        was, was_want = old["bench"], old["template"]
        todo = [p for p, s in want.items() if have.get(p) is None or have[p] != was.get(p) or have[p][4] != 1 or s[:4] != was_want.get(p, ())[:4]]
        if len(todo) * 3 > len(want):  # another script has put its own copy there: all at once is quicker
            old = None
    if old is None:
        remove(bench)
        copy_tree(template, bench)
        have, _ = scan(bench)
        copied = len(have)
    else:
        for p in have.keys() - want.keys():
            os.unlink(os.path.join(bench, p))
            del have[p]
            deleted += 1
        for d in sorted(have_dirs - want_dirs, reverse=True):
            remove(os.path.join(bench, d))
        for d in sorted(want_dirs - have_dirs):
            os.mkdir(os.path.join(bench, d))
        for p in todo:
            d = os.path.join(bench, p)
            if p in have:
                os.unlink(d)  # a new file, never a write into the old one: a kept save may share it
            shutil.copyfile(os.path.join(template, p), d, follow_symlinks=False)
            s = os.lstat(d)
            have[p] = (s.st_size, s.st_mtime_ns, s.st_ctime_ns, s.st_ino, s.st_nlink)
        copied = len(todo)
    if have.keys() != want.keys() or any(have[p][0] != want[p][0] for p in want):
        sys.exit("bench-save.py: the bench save does not match its template")
    with open(manifest + ".new", "wb") as f:
        pickle.dump({"version": VERSION, "bench": have, "template": want}, f, pickle.HIGHEST_PROTOCOL)
    os.replace(manifest + ".new", manifest)
    print("bench save ready in %.1f s: %s %d of %d files, %d deleted" % (time.time() - t0, "copied" if old is None else "restored", copied, len(want), deleted))
    if o.verify:
        bad = 0
        for p in want:
            with open(os.path.join(template, p), "rb") as x, open(os.path.join(bench, p), "rb") as y:
                if x.read() != y.read():
                    bad += 1
                    print("differs: " + p)
        print("verified %d files byte by byte: %d differ" % (len(want), bad))
        sys.exit(1 if bad else 0)


main()

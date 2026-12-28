# tools/patch: the release as patches

`docs/plan-load-patches.md` has the design. Build tool only (package `pzpatch`, Java ClassFile API, no library); the reading side is
`src/agent/pzoptagent/Patches.java`: a change of the file's form changes both and the version number in it.

| Class | Does |
|---|---|
| `Make` / `Merge` / `Slots` / `Link` | our methods into the jar's class; local variables numbered like the jar's; every reference must exist |
| `Same`, `Silent` | the build stops when a method is neither the jar's nor ours, or differs without a mark |
| `Pack` / `Delta` | `pzopt/pzopt.patch` |
| `Carried` | how much of the game's code is still in the patches |
| `Move` / `Changed` | to a new game build; what is not certain goes to `by-hand.txt` |
| `Against` / `Diff` | that result against a port made by hand |

- Never change `Branches.create(Path)`, `classes()`, `apply(ClassLoader, String, byte[])`: launchers already out call them by reflection.
- "LOAD PATCHES FAILED" in a build: the lines above it name the methods. An edit without its `// pzopt:` mark is the usual cause.
- `pzopt/overrides` in a build holds only our own classes. The compiled overrides are in `build/dev/pzopt/overrides`.

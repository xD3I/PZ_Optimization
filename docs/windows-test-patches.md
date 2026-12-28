# Windows test of the patch build

The build under test carries patches for the game's classes instead of whole copies of them (`docs/plan-load-patches.md`). It is not released: the zip is made on Linux
and copied over. Everything below was checked on Linux, macOS and with Windows Java under Wine; a real Windows PC is what is missing.

Order of importance: steps 1 to 4 decide whether the build works at all, step 5 whether players can update to it. 6 and 7 are extra.

## 0. Bring the files over (on Linux)

`~/pzopt-windows-test/` holds the three files: the zip, `install.ps1` and this text. The Windows partition is `/dev/sda2`:

```bash
sudo mount -t ntfs3 /dev/sda2 /mnt && sudo mkdir -p /mnt/pzopt-test && sudo cp ~/pzopt-windows-test/* /mnt/pzopt-test/ && sudo umount /mnt
```

If the mount is refused ("volume is dirty" / "hibernated"), Windows was not fully shut down: do not force it. Boot Windows, choose Restart instead of Shut down, and try
again; or use a USB stick (exFAT). Rebooting also stops the run queue: let the running job finish first (`harness/queue.sh list`).

## 1. Prepare (on Windows)

- Steam: the game is on Build 42.23.0, the default branch, and closed.
- Open PowerShell and set the two folders. Adjust `$PZ` if the game is elsewhere (Steam > right-click the game > Manage > Browse local files):

```powershell
$T  = "C:\pzopt-test"
$PZ = "C:\Program Files (x86)\Steam\steamapps\common\ProjectZomboid"
$Zip = (Get-ChildItem "$T\*.zip").FullName
Copy-Item "$PZ\ProjectZomboid64.json" "$T\ProjectZomboid64.json.before"
Get-FileHash $Zip     # compare with "The build" at the end of this file
```

The test does not change saves by itself, but play on a new save, or copy `%USERPROFILE%\Zomboid\Saves` first.

## 2. Install

```powershell
powershell -ExecutionPolicy Bypass -File "$T\install.ps1" -Dir $PZ -Zip $Zip
powershell -ExecutionPolicy Bypass -File "$T\install.ps1" -Dir $PZ -Status
```

It installs over a released build or on a clean game. Expected:

- the first command ends with `installed ... files`, and shows a Steam launch option to paste (`pzopt-launch.cmd`). Paste it, or keep it if it is already there: without
  it the game closes at once when it is started from Steam.
- the second says `all files present and unchanged`.

Check that it really is the patch build:

```powershell
Test-Path "$PZ\pzopt\pzopt.patch"                                                   # True
(Get-ChildItem "$PZ\pzopt\overrides" -Recurse -Filter *.class).Count                # 36 (a released build has 966)
```

## 3. First start

Start from Steam and wait for the main menu. PZ OPTIMIZATION must be in the menu. If the menu offers an update, leave it alone: it is a normal release
and would replace the test build. Quit, then:

```powershell
Get-Content "$env:USERPROFILE\Zomboid\pzopt\agent.log" -Tail 5
$c = "$env:USERPROFILE\Zomboid\console.txt"
(Select-String -Path $c -Pattern "loaded override").Count
Select-String -Path $c -Pattern "NoSuchMethod|NoSuchField|VerifyError|LinkageError|AbstractMethodError|ClassFormatError|AccessDenied"
```

| Look at | Good | Bad |
|---|---|---|
| `agent.log` | `active for revision bda9fe80f6: 966 classes (36 new in game packages)` | `could not patch ...`, `not active`, `files are not the ones ...`: the test has failed, bring the file back |
| the count | above 0, all lines ending in `active` (it grows while playing) | 0: the game ran stock |
| the last command | prints nothing | any line |

## 4. Play

About ten minutes on a new save, enough to load most of the classes:

- walk into a house and up the stairs, open doors and windows, zoom all the way in and out;
- drive a car through a town; fight a few zombies;
- craft or eat something, open the map, save, quit to the menu, Continue;
- PZ OPTIMIZATION: change a setting that asks for a restart and press RESTART NOW: the game must come back by itself with the setting kept.

Run the last two commands of step 3 again afterwards, and copy the log before the next start overwrites it:

```powershell
Copy-Item $c "$T\console-play.txt"; Copy-Item "$env:USERPROFILE\Zomboid\pzopt\agent.log" "$T\agent-play.txt"
```

## 5. Update from the released build

This is what a player will do later, and the first test of the "access denied" fix (issue #162) on a real Windows PC. The updater also takes a newer build from the
Steam Workshop's folder, so the zip goes there and nothing has to be published.

```powershell
# back to the released build
powershell -ExecutionPolicy Bypass -File "$T\install.ps1" -Dir $PZ -Tag b42.23.0-20261227-2330-e6abea48
Test-Path "$PZ\pzopt\pzopt.patch"                                                   # False
# the test build where the updater looks
$W = (Resolve-Path "$PZ\..\..").Path + "\workshop\content\108600\3805285544\mods\PZ_Optimization\42\pzopt-classes"
Test-Path $W                                                                        # must be False; if True, stop: a real Workshop copy is there
Expand-Archive -Path $Zip -DestinationPath $W
```

**Disconnect the network** (unplug it, or airplane mode) before the start: with it, a release published after this zip was built would be offered instead of the test build.
If Steam does not start the game offline, connect again, start, and look at the `update available` lines of `console.txt` for which build was offered.

Start the game: the main menu must offer the update. Press it, let it finish, and restart when it asks. Then quit, connect again and check:

```powershell
Test-Path "$PZ\pzopt\pzopt.patch"                                                   # True: the update brought the patch build
Get-Content "$env:USERPROFILE\Zomboid\pzopt\agent.log" -Tail 3                      # active for revision bda9fe80f6 ...
Select-String -Path $c -Pattern "AccessDenied|update"
powershell -ExecutionPolicy Bypass -File "$T\install.ps1" -Dir $PZ -Status          # all files present and unchanged
Copy-Item $c "$T\console-update.txt"
Remove-Item -Recurse $W                                                             # always: a plain install.ps1 would use this copy
```

The first command names e6abea48 on purpose, also when a newer release is out: its agent file differs from the test build's, which is what the fix is about.

## 6. Extra: Host

Main menu > Host, start a server, join it, walk around for a minute. Not tested anywhere with this build yet: the server is a second Java process that patches its own classes.
Bring back `%USERPROFILE%\Zomboid\coop-console.txt`; a kick with "File doesn't exist on the client" is a failure.

## 7. Extra: speed

The benchmark (main menu > PZ OPTIMIZATION > BENCHMARK), once with the test build and once with the released one, same settings. On Linux and the Mac both were equally fast, so look only for a
clear difference (more than about 5 %) or a much longer time to the main menu.

## 8. Go back

```powershell
powershell -ExecutionPolicy Bypass -File "$T\install.ps1" -Dir $PZ -Tag b42.23.0-20261227-2330-e6abea48     # the released build
# or remove everything; then clear the Steam launch option too, the file it names is gone:
powershell -ExecutionPolicy Bypass -File "$T\install.ps1" -Dir $PZ -Uninstall
```

After an uninstall `ProjectZomboid64.json` should say the same as `ProjectZomboid64.json.before`, if the game was clean when step 1 copied it.

## If something fails

Bring back `C:\pzopt-test` with these copied in: `console.txt`, `pzopt\agent.log`, `pzopt\boot-repair.log` (from `%USERPROFILE%\Zomboid`), and from the game folder
`ProjectZomboid64.json` and any `hs_err_pid*.log`. If the game closes at once with an empty console, first check the Steam launch option of step 2.

## The build

`pzopt-bda9fe80f6-classes.zip`: commit `2abd99bb` of the branch `load-patches`, 60,497,373 bytes, 2,032 manifest entries, no native libraries, sha256
`260bb9245aa5d98bb61eda971148b724389563e7018458dc262e14122efcbee8` (PowerShell prints it in capitals). Built 2026-12-28, 273 unit tests, 0 failed.

## Results

| Step | Result |
|---|---|
| 2 install | |
| 3 first start | |
| 4 play, restart from the menu | |
| 5 in-game update | |
| 6 Host | |
| 7 speed | |
| 8 go back / uninstall | |


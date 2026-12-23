PZ Optimization launcher

Windows:       double-click pzopt-launcher.cmd
Linux, macOS:  bash pzopt-launcher.bash

It runs with Project Zomboid's own Java: nothing else to install. The game must be Build 42.21 or newer the first time.
Game not found? Put the path of its folder (the one with projectzomboid.jar) into a file named game.txt beside this one.

With an entry in the Start menu / application menu instead:
  Windows (PowerShell):  irm https://github.com/xD3I/PZ_Optimization/releases/latest/download/launcher.ps1 | iex
  Linux, macOS:          curl -fsSL https://github.com/xD3I/PZ_Optimization/releases/latest/download/launcher.sh | bash

Source and issues: https://github.com/xD3I/PZ_Optimization
Inside the jar: the Kotlin standard library (Apache License 2.0), the font Martian Mono (SIL Open Font License, the text is in
the jar), icons from Simple Icons (CC0).
Not affiliated with The Indie Stone.

#!/usr/bin/env python3
"""A test garden for look.sh / cost.sh: prints a place_tile flag with crops of the player's plots, a row each healthy, unhealthy, dying, dead: garden.py X Y [step]"""
import sys
X, Y, step = int(sys.argv[1]), int(sys.argv[2]), int(sys.argv[3]) if len(sys.argv) > 3 else 2
CROPS = [("farming_%s01", k) for k in (22, 36, 46, 62, 70, 78, 94, 109, 118, 126)] + [("farming_%s01b", k) for k in (22, 30, 54, 93)] + [("farming_%s02", 148), ("gardening_%s01", 4), ("gardening_%s01", 20)]
print("place_tile=" + "/".join(f"vegetation_{s % h}_{k}@{X + i * (1 if step == 1 else 1)},{Y + j * step + r * 4 * step}" for r in range(5 if step == 1 else 1) for j, h in enumerate(("", "unhealthy_", "dying_", "dead_")) for i, (s, k) in enumerate(CROPS)))

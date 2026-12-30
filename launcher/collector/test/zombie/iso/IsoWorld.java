/* Copyright (c) 2026 the PZ Optimization project. GNU General Public License version 2 with the Classpath Exception: see LICENSE. */ package zombie.iso;

/** Stands in for the game's class whose calls tell the collector that a world is loaded and drawn. */
public class IsoWorld {
    public int worlds, pictures;
    public void init() { worlds++; }
    public void render() { pictures++; }
}

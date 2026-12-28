/* Copyright (c) 2026 the PZ Optimization project. GNU General Public License version 2 with the Classpath Exception: see LICENSE. */ package zombie.core;

/** Stands in for the game's class whose calls tell the collector the end of a picture. */
public class SpriteRenderer {
    public int frames;
    public void pushFrameDown() { frames++; }
    public volatile int drawn;
    public void acquireStateForRendering() { drawn++; }
}

package com.glickshulem.soundlock;

/** One full-screen drawing. Runs on the drawing thread. */
interface Scene {
    /** Coming onto the screen. */
    void enter(Gfx g);
    /** Draws; true = something still moves, so draw again right away. */
    boolean draw(Gfx g, long now, float dt);
}

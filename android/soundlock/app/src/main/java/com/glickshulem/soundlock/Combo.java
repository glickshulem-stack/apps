package com.glickshulem.soundlock;

/**
 * The combination: right to the 1st number, left to the 2nd, right to the 3rd.
 * One bezel click = one number. No Android in here, so it can be tested on its own.
 */
final class Combo {
    static final int N = 24;                 // numbers on the dial (0-23)
    static final int NONE = 0, STOPPED = 1;  // click() result: STOPPED = a wheel just stayed on its number

    int dial;                                // clicks turned so far, right = plus
    final int[] wheel = new int[3];          // same, for each number wheel
    /** 0 = not started, 1 = all wheels rolling, 2 = 2nd and 3rd, 3 = only the 3rd. */
    int phase;

    int click(int dir) {
        int r = NONE;
        if (phase == 0 && dir > 0) phase = 1;
        else if (phase == 1 && dir < 0) { phase = 2; r = STOPPED; }
        else if (phase == 2 && dir > 0) { phase = 3; r = STOPPED; }
        // In phase 3 turning back is fine: it only corrects the 3rd number.
        dial += dir;
        for (int i = Math.max(0, phase - 1); i < 3; i++) wheel[i] += dir;
        return r;
    }

    /** The number wheel i shows. Turning right brings the lower numbers to the top, like a real dial. */
    int number(int i) { return Math.floorMod(-wheel[i], N); }

    int[] numbers() { return new int[] { number(0), number(1), number(2) }; }

    boolean complete() { return phase == 3; }

    /** Everything rolls back to 0 the short way. */
    void reset() {
        phase = 0;
        dial = near(dial);
        for (int i = 0; i < 3; i++) wheel[i] = near(wheel[i]);
    }

    private static int near(int v) { return Math.round(v / (float) N) * N; }
}

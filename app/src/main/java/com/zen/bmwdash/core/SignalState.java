package com.zen.bmwdash.core;

/**
 * Steadies frame-by-frame colour reads: two agreeing reads to change, a short hold when lost.
 * It also knows how a signal really runs (green, yellow, red, green): yellow never follows red,
 * and it never lasts long, so a "yellow" that does either is a red lamp the camera washed out.
 */
public final class SignalState {
    /** a real yellow is over well before this, ms */
    public static final long YELLOW_MAX = 6000;
    /** after a red, a yellow inside this long cannot be the same signal, ms */
    public static final long AFTER_RED = 40000;

    private int shown, candidate, count, lastSolid;
    private long candidateAt, supportedAt, yellowSince = -1, lastSolidAt;

    /** below this speed (m/s) we are stopped or crawling at the light, where a "yellow" after a red is a red */
    public static final double SLOW = 3.0;

    /** same as {@link #update(int, long, double)} for a car that is standing still */
    public int update(int read, long t) { return update(read, t, 0); }

    /**
     * @param read  this frame's colour, or NONE when no light could be read
     * @param speed our speed in m/s. A yellow is only turned into red while we are stopped or crawling: at
     *              speed the same reading is as likely an amber speed board, turn signal or street lamp.
     */
    public int update(int read, long t, double speed) {
        if (read != SignalColor.NONE) {
            if (read != candidate || t - candidateAt > 1200) count = 0;
            candidate = read;
            candidateAt = t;
            count++;
            if (read == shown) supportedAt = t;
            else if (count >= 2) { shown = read; supportedAt = t; }
        }
        // LED lamps can flicker on camera, so do not drop the colour at once
        if (shown != SignalColor.NONE && t - supportedAt > 1500) shown = SignalColor.NONE;

        if (shown == SignalColor.YELLOW) {
            if (yellowSince < 0) yellowSince = t;
            boolean slow = speed < SLOW;
            boolean afterRed = lastSolid == SignalColor.RED && t - lastSolidAt < AFTER_RED;
            if (slow && (afterRed || t - yellowSince > YELLOW_MAX)) return SignalColor.RED;
            return SignalColor.YELLOW;
        }
        yellowSince = -1;
        if (shown != SignalColor.NONE) { lastSolid = shown; lastSolidAt = t; }
        return shown;
    }
}

package com.zen.bmwdash.core;

/**
 * How hard the phone should work. Driving at normal temperature is never slowed in a way that matters;
 * the savings come from standing still, and from backing off only when the phone itself reports heat.
 */
public final class Pace {
    /** matches the system's thermal levels: 0 none, 1 light, 2 moderate, 3 severe, 4 and up critical */
    public static final int WARM = 2, HOT = 3;
    /** faster than this (about 50 mph) the far road needs the attention */
    public static final double HIGHWAY = 22;

    /**
     * Shortest time between two looks at the road, ms. Safety comes first: a warm phone does not slow
     * the road check, only extras; only a severely hot phone backs off, and never below about 4 looks a second.
     */
    public static long detectMs(int heat, double speed, long stillMs) { return detectMs(heat, speed, stillMs, false); }

    /** cool: the driver chose fewer looks for less heat; about 7 a second while moving, 9 on a highway */
    public static long detectMs(int heat, double speed, long stillMs, boolean cool) {
        long base = speed > 1 || stillMs < 4000 ? (cool ? (speed > HIGHWAY ? 110 : 140) : 90) : stillMs < 90_000 ? (cool ? 500 : 300) : (cool ? 1000 : 600);
        long floor = heat >= 4 ? 260 : heat >= HOT ? 160 : 0;
        return Math.max(base, floor);
    }

    /** shortest time between two sign readings, ms; reading text is costly, so it is the first to give way */
    public static long signMs(int heat, double speed) { return signMs(heat, speed, false); }

    public static long signMs(int heat, double speed, boolean cool) {
        long base = (speed < 1 ? 2500 : speed > HIGHWAY ? 1100 : 600) * (cool ? 3 : 2) / 2;
        return heat >= HOT ? base * 3 : heat >= WARM ? base * 3 / 2 : base;
    }

    /** time between redraws of animated layers, ms */
    public static long frameMs(int heat) { return heat >= HOT ? 80 : heat >= WARM ? 60 : 40; }

    /**
     * Which part of the picture to look at next: 0 whole, 1 road ahead, 2 overhead signals,
     * 3 roadside, 4 far road at double detail. At highway speed the far road comes round most often.
     */
    public static int pass(long count, double speed, boolean near) {
        if (!near) return pass(count, speed);
        // a car close ahead fills the picture and is cut off in the zoomed looks, so only the whole picture
        // sees it: give it every other look instead of one in six
        int[] order = speed > HIGHWAY ? new int[]{0, 1, 0, 4, 0, 3} : new int[]{0, 1, 0, 2, 0, 3};
        return order[(int) (count % order.length)];
    }

    public static int pass(long count, double speed) {
        int[] order = speed > HIGHWAY ? new int[]{1, 4, 0, 1, 4, 3} : new int[]{1, 2, 0, 1, 2, 3};
        return order[(int) (count % order.length)];
    }
}

package com.zen.bmwdash.core;

import java.util.List;

/**
 * Chooses the one traffic light that most likely governs our lane: central, overhead, steady and nearest.
 * Everything that is more likely a car, a lamp post or a light for another road is thrown out first.
 */
public final class SignalPicker {
    /** a signal head is about this wide, so how many of its widths it is off-centre gives metres across the road */
    static final float HEAD_METRES = 0.4f;
    /** furthest across the road (metres) a light can sit and still be for our lane: over it, on the kerb or a median */
    public static final float MAX_ACROSS = 5.0f;
    private int lastId = -1;

    /** @return the chosen light, or null. Marks it with Track.ours. */
    public Track pick(List<Track> tracks, float center, float horizon, int frameWidth) {
        Track best = null;
        float bestScore = 0;
        for (Track k : tracks) {
            k.ours = false;
            if (!k.label.equals("traffic light")) continue;
            if (!plausible(k, tracks, center, horizon, frameWidth)) continue;
            float width = k.right - k.left, offset = Math.abs(k.cx() - center);
            float score = width * (1f - 3.5f * offset) * (k.id == lastId ? 1.35f : 1f);
            if (score > bestScore) { bestScore = score; best = k; }
        }
        if (best != null) { best.ours = true; lastId = best.id; }
        return best;
    }

    /** could this box be the signal for our lane? */
    public static boolean plausible(Track k, List<Track> tracks, float center, float horizon, int frameWidth) {
        float width = k.right - k.left, height = k.bottom - k.top, offset = Math.abs(k.cx() - center);
        // too small to read, or seen too briefly to trust
        if (width * frameWidth < 8 || k.hits < 3) return false;
        // a signal hangs well above the horizon; tail lamps, post lamps and shop signs sit at or under it
        if (k.cy() > horizon - 0.025f) return false;
        // how far across the road it is, from how big it looks: a light 12 m to the side is for another road
        float small = Math.max(0.004f, Math.min(width, height > 0 ? height : width));
        float across = offset * HEAD_METRES / small;
        if (across > MAX_ACROSS) return false;
        return !onVehicle(k, tracks);
    }

    /** red lamps on the back of a car or truck, or its high brake light, are not a signal */
    static boolean onVehicle(Track k, List<Track> tracks) {
        float x = k.cx(), y = k.cy();
        for (Track v : tracks) {
            if (v == k || !v.isVehicle()) continue;
            float w = v.right - v.left, h = v.bottom - v.top;
            if (x >= v.left - 0.15f * w && x <= v.right + 0.15f * w && y >= v.top - 0.10f * h && y <= v.bottom + 0.05f * h) return true;
        }
        return false;
    }
}

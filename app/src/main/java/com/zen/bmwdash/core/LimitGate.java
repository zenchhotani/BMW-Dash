package com.zen.bmwdash.core;

/**
 * A speed limit read from a sign is believed at once when it agrees with the map. When it is far off
 * (a sign for a side road or a distant highway) it must be read twice within a short time first.
 */
public final class LimitGate {
    private static final double FAR = 4.5;       // m/s, about 10 mph
    private static final long CONFIRM_MS = 20_000;
    private double pending = Double.NaN;
    private long pendingAt = -1_000_000;

    public boolean accept(double read, double map, long t) {
        if (Double.isNaN(map) || Math.abs(read - map) <= FAR) { pending = Double.NaN; return true; }
        if (!Double.isNaN(pending) && Math.abs(read - pending) <= 0.5 && t - pendingAt <= CONFIRM_MS) {
            pending = Double.NaN;
            return true;
        }
        pending = read; pendingAt = t;
        return false;
    }
}

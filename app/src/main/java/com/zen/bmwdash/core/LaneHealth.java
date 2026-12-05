package com.zen.bmwdash.core;

/** Says plainly when lane detection cannot be trusted, so a missing lane is never read as a safe one. */
public final class LaneHealth {
    /** lanes should be working but cannot be trusted right now */
    public boolean unavailable;
    private long badSince = -1, goodSince = -1, lastSaid = -1000000;

    /**
     * @param wanted lane assist is on and we are driving fast enough for it to matter
     * @param trusted a confident pair of lines is being followed
     * @return true once each time lanes drop out, for one short announcement
     */
    public boolean update(long t, boolean wanted, boolean trusted) {
        if (!wanted) { badSince = goodSince = -1; unavailable = false; return false; }
        if (trusted) {
            badSince = -1;
            if (goodSince < 0) goodSince = t;
            if (unavailable && t - goodSince > 2000) unavailable = false;
            return false;
        }
        goodSince = -1;
        if (badSince < 0) badSince = t;
        if (!unavailable && t - badSince > 5000) {
            unavailable = true;
            if (t - lastSaid > 90000) { lastSaid = t; return true; }
        }
        return false;
    }
}

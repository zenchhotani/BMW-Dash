package com.zen.bmwdash.core;

/**
 * One calm four-step risk level for the driver: Normal, Advisory, Warning, Critical.
 * Goes up at once, comes down only after a quiet hold, so it never flickers.
 */
public final class Risk {
    public static final int NORMAL = 0, ADVISORY = 1, WARNING = 2, CRITICAL = 3;
    private static final long[] HOLD = {0, 1500, 2500, 3500};

    public int level;
    private long since, quietSince = -1;

    /** @param target what the road looks like right now, 0 to 3; @return the level to show */
    public int update(long t, int target) {
        target = Math.max(0, Math.min(3, target));
        if (target >= level) { level = target; quietSince = -1; since = t; }
        else {
            if (quietSince < 0) quietSince = t;
            if (t - quietSince >= HOLD[level]) { level = Math.max(target, level - 1); quietSince = target < level ? t : -1; since = t; }
        }
        return level;
    }
    public void reset() { level = NORMAL; quietSince = -1; }

    public static String name(int level) {
        return level >= CRITICAL ? "CRITICAL" : level == WARNING ? "WARNING" : level == ADVISORY ? "ADVISORY" : "NORMAL";
    }

    /** the risk level a message of this Advisor level stands for */
    public static int fromAdvice(int adviceLevel) {
        return adviceLevel >= Advisor.DANGER ? CRITICAL : adviceLevel == Advisor.WARN ? WARNING : adviceLevel == Advisor.INFO ? ADVISORY : NORMAL;
    }
}

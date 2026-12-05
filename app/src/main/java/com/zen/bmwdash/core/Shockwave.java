package com.zen.bmwdash.core;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

/** Spots traffic slowing down ahead: two or more vehicles in front braking, before the one right ahead does. */
public final class Shockwave {
    private final Map<Integer, ArrayDeque<double[]>> speeds = new HashMap<>();
    private long lastFired = -100000;

    /** @return a warning when several vehicles ahead are slowing, else null */
    public Safety.Event update(long t, double ego, List<Track> tracks) {
        int slowing = 0;
        if (tracks != null && ego > 8) {
            for (Track k : tracks) {
                if (!k.isVehicle() || k.hits < 6 || k.motion == Track.PARKED || Float.isNaN(k.distance) || Float.isNaN(k.rangeRate)
                        || k.distance > 90 || k.distance < 4) continue;
                if (!Float.isNaN(k.lateral) && Math.abs(k.lateral) > 6) continue;
                double other = ego + k.rangeRate;
                ArrayDeque<double[]> h = speeds.get(k.id);
                if (h == null) speeds.put(k.id, h = new ArrayDeque<>());
                h.addLast(new double[]{t / 1000.0, other});
                while (t / 1000.0 - h.peekFirst()[0] > 2.5) h.removeFirst();
                double[] first = h.peekFirst();
                // slower than us and losing speed over about two seconds
                if (t / 1000.0 - first[0] >= 1.4 && first[1] - other >= 2.0 && other < ego - 1.0) slowing++;
            }
        }
        for (Iterator<ArrayDeque<double[]>> it = speeds.values().iterator(); it.hasNext(); ) {
            ArrayDeque<double[]> h = it.next();
            if (t / 1000.0 - h.peekLast()[0] > 2.0) it.remove();
        }
        if (slowing >= 2 && t - lastFired > 25000) {
            lastFired = t;
            return new Safety.Event("shock", Advisor.WARN, "Traffic slowing ahead: ease off", "Traffic slowing ahead");
        }
        return null;
    }
}

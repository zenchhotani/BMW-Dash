package com.zen.bmwdash.core;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

/**
 * Where a vehicle ahead may be in 1, 2 and 3 seconds, as an estimate with a widening margin.
 * It is a straight-line guess from sideways and forward motion, never a certainty.
 */
public final class PathGuess {
    /** {metres right of our axis, metres ahead, margin in metres} for 1, 2 and 3 seconds */
    public static final class Guess {
        public final float[][] at = new float[3][3];
        /** sideways speed, metres per second, positive = towards the right */
        public float side;
        public boolean worrying;
    }
    private static final class Past { final ArrayDeque<double[]> s = new ArrayDeque<>(); long seen; }
    private final Map<Integer, Past> past = new HashMap<>();
    private final Map<Integer, Guess> now = new HashMap<>();

    public Guess get(int id) { return now.get(id); }

    public void update(long t, double ego, List<Track> tracks) {
        now.clear();
        List<Track> cars = new ArrayList<>();
        List<Double> drift = new ArrayList<>();
        if (tracks != null) for (Track k : tracks) {
            if (!k.isVehicle() || k.hits < 6 || k.motion == Track.PARKED || Float.isNaN(k.distance) || Float.isNaN(k.lateral) || k.distance > 70) continue;
            Past p = past.get(k.id);
            if (p == null) past.put(k.id, p = new Past());
            p.seen = t;
            p.s.addLast(new double[]{t / 1000.0, k.lateral, k.distance});
            while (t / 1000.0 - p.s.peekFirst()[0] > 2.0) p.s.removeFirst();
            cars.add(k);
            drift.add(slope(p, 1) / Math.max(8, k.distance));
        }
        // all cars sliding the same way is our own car turning, not theirs
        double turning = 0;
        if (drift.size() >= 2) {
            List<Double> sorted = new ArrayList<>();
            for (double d : drift) if (!Double.isNaN(d)) sorted.add(d);
            Collections.sort(sorted);
            if (sorted.size() >= 2 && (sorted.get(0) > 0.025 || sorted.get(sorted.size() - 1) < -0.025)) turning = sorted.get(sorted.size() / 2);
        }
        for (Track k : cars) {
            Past p = past.get(k.id);
            double side = slope(p, 1) - turning * Math.max(8, k.distance);
            if (Double.isNaN(side)) continue;
            double rate = Float.isNaN(k.rangeRate) ? 0 : k.rangeRate;
            side = Math.max(-3, Math.min(3, side));
            Guess g = new Guess();
            g.side = (float) side;
            for (int i = 0; i < 3; i++) {
                double tau = i + 1;
                g.at[i][0] = (float) (k.lateral + side * tau);
                g.at[i][1] = (float) Math.max(3, k.distance + rate * tau);
                g.at[i][2] = (float) (0.4 + 0.45 * tau);
            }
            // heading into our lane within three seconds from outside it
            g.worrying = Math.abs(k.lateral) > 1.3 && Math.abs(g.at[2][0]) < 1.4 && Math.abs(side) > 0.4 && side * k.lateral < 0;
            now.put(k.id, g);
        }
        for (Iterator<Past> it = past.values().iterator(); it.hasNext(); ) if (t - it.next().seen > 2000) it.remove();
    }

    private static double slope(Past p, int col) {
        if (p.s.size() < 5) return Double.NaN;
        double last = p.s.peekLast()[0], n = 0, sx = 0, sy = 0, sxx = 0, sxy = 0;
        for (double[] r : p.s) { double x = r[0] - last, y = r[col]; n++; sx += x; sy += y; sxx += x * x; sxy += x * y; }
        double den = n * sxx - sx * sx;
        if (den < 1e-9 || last - p.s.peekFirst()[0] < 0.8) return Double.NaN;
        return (n * sxy - sx * sy) / den;
    }
}

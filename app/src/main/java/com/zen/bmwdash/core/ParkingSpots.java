package com.zen.bmwdash.core;

import java.util.ArrayList;
import java.util.List;

/**
 * Looks for a gap between two parked cars along the kerb that is long enough for a car.
 * It only ever says "possible": distances come from one camera, so the driver checks by eye.
 */
public final class ParkingSpots {
    public static final float CAR_LENGTH = 4.6f;
    /** room to park, bumper to bumper, and the most that still looks like a space, not a driveway or junction */
    public static final float MIN_GAP = 6.0f, MAX_GAP = 14.0f;
    private static final float NEAREST = 3f, FARTHEST = 28f;

    public static final class Spot {
        public boolean right;
        /** metres to the near end of the space */
        public float ahead;
        /** metres of free kerb */
        public float length;
    }

    private Spot held;
    private long heldAt = -100000;
    private int streak;
    private long lastLook = -100000;

    /** one look: returns a space once it has been seen on a few looks in a row, and keeps it for a moment */
    public Spot update(List<Track> tracks, long t, double speed) {
        // parking is looked for at walking-to-town pace; faster than about 20 mph it stays quiet
        if (speed > 9.5) { held = null; streak = 0; return null; }
        Spot now = find(tracks, t);
        if (now != null) {
            streak = t - lastLook < 1500 ? streak + 1 : 1;
            lastLook = t;
            if (streak >= 3) { held = now; heldAt = t; }
        } else if (t - lastLook > 1500) streak = 0;
        if (held != null && t - heldAt > 2500) held = null;
        return held;
    }

    /** the nearest gap between two parked cars on the same side, or null */
    public static Spot find(List<Track> tracks, long t) {
        List<Track> left = new ArrayList<>(), right = new ArrayList<>();
        for (Track k : tracks) {
            if (!k.isVehicle() || k.hits < 4 || t - k.lastSeen > 600 || k.motion != Track.PARKED) continue;
            if (Float.isNaN(k.distance) || Float.isNaN(k.lateral)) continue;
            if (k.distance < NEAREST || k.distance > FARTHEST) continue;
            float side = Math.abs(k.lateral);
            if (side < 1.5f || side > 6f) continue;
            (k.lateral > 0 ? right : left).add(k);
        }
        Spot a = gap(right, true), b = gap(left, false);
        if (a == null) return b;
        if (b == null) return a;
        return a.ahead <= b.ahead ? a : b;
    }

    private static Spot gap(List<Track> cars, boolean right) {
        cars.sort((p, q) -> Float.compare(p.distance, q.distance));
        for (int i = 0; i + 1 < cars.size(); i++) {
            Track near = cars.get(i), far = cars.get(i + 1);
            // the two cars must stand along the same kerb line
            if (Math.abs(near.lateral - far.lateral) > 1.2f) continue;
            // the distance to each car is to its rear, so one car length plus the gap lies between them
            float length = far.distance - near.distance - CAR_LENGTH;
            if (length < MIN_GAP || length > MAX_GAP) continue;
            Spot s = new Spot();
            s.right = right; s.ahead = near.distance + CAR_LENGTH; s.length = length;
            return s;
        }
        return null;
    }
}

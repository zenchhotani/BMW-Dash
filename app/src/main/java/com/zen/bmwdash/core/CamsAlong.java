package com.zen.bmwdash.core;

import java.util.ArrayList;
import java.util.List;

/** Picks the traffic cameras that matter on a drive: those beside the road ahead, nearest first. */
public final class CamsAlong {
    public static final class Cam {
        public final String id, title;
        public final double lat, lon;
        /** metres ahead along the route, or straight-line metres when there is no route */
        public double ahead = Double.NaN;
        public Cam(String id, String title, double lat, double lon) { this.id = id; this.title = title; this.lat = lat; this.lon = lon; }
    }

    /** the same camera seen twice (two searches overlap) is kept once */
    public static List<Cam> merge(List<Cam> a, List<Cam> b) {
        List<Cam> out = new ArrayList<>(a);
        for (Cam c : b) {
            boolean have = false;
            for (Cam o : out) if (o.id.equals(c.id)) { have = true; break; }
            if (!have) out.add(c);
        }
        return out;
    }

    /**
     * With a route: cameras within corridor metres of it, from just behind the car to maxAhead metres on, nearest first.
     * Without one: cameras within maxAhead metres of the car, nearest first.
     */
    public static List<Cam> ahead(double[][] route, double carLat, double carLon, List<Cam> all, double corridor, double maxAhead) {
        List<Cam> out = new ArrayList<>();
        if (route != null && route.length > 1) {
            double carAlong = Geo.project(route, carLat, carLon)[1];
            for (Cam c : all) {
                double[] p = Geo.project(route, c.lat, c.lon);
                double d = p[1] - carAlong;
                if (p[0] <= corridor && d >= -150 && d <= maxAhead) { Cam k = new Cam(c.id, c.title, c.lat, c.lon); k.ahead = d; out.add(k); }
            }
        } else {
            for (Cam c : all) {
                double d = Geo.distance(carLat, carLon, c.lat, c.lon);
                if (d <= maxAhead) { Cam k = new Cam(c.id, c.title, c.lat, c.lon); k.ahead = d; out.add(k); }
            }
        }
        out.sort((x, y) -> Double.compare(x.ahead, y.ahead));
        return out;
    }

    /** points along the route ahead of the car to search around: {lat, lon}, first at the car */
    public static List<double[]> samples(double[][] route, double carLat, double carLon, double spacing, double reach) {
        List<double[]> out = new ArrayList<>();
        if (route == null || route.length < 2) { out.add(new double[]{carLat, carLon}); return out; }
        double along = Geo.project(route, carLat, carLon)[1];
        for (double d = 0; d <= reach; d += spacing) out.add(ArPath.pointAt(route, along + d));
        return out;
    }

    /** short text for the screen, such as "2 cameras ahead, nearest 1.4 mi" */
    public static String summary(List<Cam> list, boolean mph) {
        if (list.isEmpty()) return "";
        double d = Math.max(0, list.get(0).ahead);
        String far = mph ? String.format(java.util.Locale.US, "%.1f mi", d / 1609.34) : String.format(java.util.Locale.US, "%.1f km", d / 1000);
        return list.size() + (list.size() == 1 ? " camera" : " cameras") + " ahead, nearest " + far;
    }
}

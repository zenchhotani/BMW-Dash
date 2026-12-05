package com.zen.bmwdash.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** One line per hazard: when, where, how fast, what, how serious. Plain tab-separated text. */
public final class EventLog {
    public static final class Entry {
        public long time;               // epoch ms
        public double lat = Double.NaN, lon = Double.NaN;
        public double speed;            // m/s
        public String code = "", text = "", risk = "", clip = "";
        public double ttc = Double.NaN, distance = Double.NaN, confidence = Double.NaN;
    }

    private static String clean(String s) { return s == null ? "" : s.replace('\t', ' ').replace('\n', ' ').replace('\r', ' '); }
    private static String num(double v) { return Double.isNaN(v) ? "" : String.format(Locale.US, "%.6f", v); }
    private static double parse(String s) { try { return s.isEmpty() ? Double.NaN : Double.parseDouble(s); } catch (NumberFormatException e) { return Double.NaN; } }

    public static String line(Entry e) {
        return e.time + "\t" + num(e.lat) + "\t" + num(e.lon) + "\t" + num(e.speed) + "\t" + clean(e.code) + "\t" + clean(e.text) + "\t"
                + clean(e.risk) + "\t" + num(e.ttc) + "\t" + num(e.distance) + "\t" + num(e.confidence) + "\t" + clean(e.clip);
    }

    public static Entry parseLine(String line) {
        String[] f = line.split("\t", -1);
        if (f.length < 11) return null;
        try {
            Entry e = new Entry();
            e.time = Long.parseLong(f[0]); e.lat = parse(f[1]); e.lon = parse(f[2]); e.speed = parse(f[3]);
            if (Double.isNaN(e.speed)) e.speed = 0;
            e.code = f[4]; e.text = f[5]; e.risk = f[6]; e.ttc = parse(f[7]); e.distance = parse(f[8]); e.confidence = parse(f[9]); e.clip = f[10];
            return e;
        } catch (NumberFormatException ex) { return null; }
    }

    /** newest first, at most max entries */
    public static List<Entry> parse(String text, int max) {
        List<Entry> all = new ArrayList<>();
        for (String l : text.split("\n")) { Entry e = parseLine(l); if (e != null) all.add(e); }
        java.util.Collections.reverse(all);
        return all.size() > max ? new ArrayList<>(all.subList(0, max)) : all;
    }

    /** hazards worth keeping a clip for: serious, and not a plain speed or rest reminder */
    public static boolean keepsClip(String code, int level) {
        if (level >= Advisor.DANGER) return true;
        switch (code) {
            case "slow": case "cutin": case "p-cut": case "p-stop": case "p-slow": case "leadbrake": case "shock": case "path": return level >= Advisor.WARN;
            default: return false;
        }
    }
}

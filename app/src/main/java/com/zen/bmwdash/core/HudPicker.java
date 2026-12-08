package com.zen.bmwdash.core;

import java.util.Locale;

/**
 * Picks the one short line to put on display glasses (INMO GO3 and similar) through a phone notification.
 * The lens is small and the link is slow, so only what matters goes out: danger at once, warnings and a near
 * turn when they change, and nothing at all while the drive is calm. Plain text only: no colours or icons survive
 * on a monochrome lens. Speeds in m/s, distances in metres, times in ms.
 */
public final class HudPicker {
    public static final class Input {
        public long t;
        public double speed, limit = Double.NaN;
        public boolean mph = true;
        /** what the dash shows now: Advisor level and banner text */
        public int level = Advisor.INFO;
        public String text = "";
        /** set when the full-screen alarm is up (BRAKE / STOP) */
        public String alarm;
        public int light; // SignalColor
        /** next turn of an active route: -1 left, +1 right, 0 straight; NaN distance when no route */
        public int turnDir;
        public double turnMeters = Double.NaN;
        public boolean turns = true;
    }

    /** what to do with the glasses notification this tick */
    public static final int KEEP = 0, POST = 1, CLEAR = 2;

    private String shown = "", shownKey = "";
    private long shownAt = -1_000_000, quietSince = -1;

    /** after a line goes out it stays at least this long, so the lens does not flicker */
    static final long HOLD = 4000;
    /** the same message with new numbers (turn distance, speed) is resent no more often than this */
    static final long REFRESH = 3000;

    public String line() { return shown; }

    public int update(Input in) {
        String want = pick(in);
        long t = in.t;
        if (want == null) {
            if (shown.isEmpty()) return KEEP;
            if (quietSince < 0) quietSince = t;
            if (t - quietSince < 2000 || t - shownAt < HOLD) return KEEP;
            shown = ""; shownKey = ""; quietSince = -1;
            return CLEAR;
        }
        quietSince = -1;
        String key = want.replaceAll("[0-9.]+", "#");
        boolean urgent = in.alarm != null;
        if (want.equals(shown)) return KEEP;
        if (key.equals(shownKey)) {
            if (t - shownAt < REFRESH) return KEEP;
        } else if (!urgent && t - shownAt < HOLD && rank(shown) > rank(want)) {
            return KEEP; // a more serious line is still up: let it be read first
        }
        shown = want; shownKey = key; shownAt = t;
        return POST;
    }

    private static int rank(String s) {
        if (s.startsWith("!!")) return 3;
        if (s.startsWith("!")) return 2;
        return s.isEmpty() ? 0 : 1;
    }

    public static String pick(Input in) {
        if (in.alarm != null) return "!! " + in.alarm.replace("!", "").trim() + " !!";
        boolean moving = in.speed > 3;
        if (in.light == SignalColor.RED && moving) return "! RED LIGHT";
        if (in.level >= Advisor.WARN && in.text != null && !in.text.isEmpty()) {
            String s = shorten(in.text);
            if (s.startsWith("OVER LIMIT") && !Double.isNaN(in.limit))
                s = "OVER LIMIT " + speed(in.speed, in.mph) + " / " + speed(in.limit, in.mph);
            return (in.level >= Advisor.DANGER ? "!! " : "! ") + s;
        }
        if (in.text != null && in.text.startsWith("Speed limit now")) return "LIMIT " + in.text.replaceAll("[^0-9]", "") + " " + (in.mph ? "mph" : "km/h");
        if (in.turns && in.turnDir != 0 && !Double.isNaN(in.turnMeters) && in.turnMeters < 400)
            return (in.turnDir < 0 ? "<< LEFT in " : "RIGHT >> in ") + distance(in.turnMeters, in.mph);
        return null;
    }

    /** dash banners are written for a big screen: cut them to a lens-sized line */
    static String shorten(String text) {
        String t = text.trim();
        String low = t.toLowerCase(Locale.US);
        if (low.startsWith("over the speed limit")) return "OVER LIMIT";
        if (low.startsWith("too close")) return "TOO CLOSE - back off";
        if (low.startsWith("slow down: closing")) return "CLOSING FAST - slow down";
        if (low.startsWith("car ahead is braking")) return "CAR AHEAD BRAKING";
        if (low.startsWith("vehicle cut in")) return "CUT IN - ease off";
        if (low.startsWith("drifting out of lane")) return "LANE DRIFT";
        if (low.startsWith("check lane")) return "WRONG SIDE? check lane";
        if (low.startsWith("traffic is slow ahead")) return "SLOW TRAFFIC AHEAD";
        int cut = t.indexOf(':');
        if (cut > 0 && cut < 28) t = t.substring(0, cut);
        t = t.toUpperCase(Locale.US);
        return t.length() > 32 ? t.substring(0, 31).trim() + "…" : t;
    }

    static long speed(double ms, boolean mph) { return Math.round(ms * (mph ? 2.23694 : 3.6)); }

    static String distance(double m, boolean mph) {
        if (mph) {
            double ft = m * 3.28084;
            if (ft < 1000) return (Math.round(ft / 50) * 50) + " ft";
            return String.format(Locale.US, "%.1f mi", m / 1609.34);
        }
        return m < 1000 ? (Math.round(m / 10) * 10) + " m" : String.format(Locale.US, "%.1f km", m / 1000);
    }
}

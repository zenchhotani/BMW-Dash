package com.zen.bmwdash;

import android.content.Context;
import android.content.SharedPreferences;

final class Prefs {
    private final SharedPreferences p;
    Prefs(Context c) { p = c.getSharedPreferences("dash", Context.MODE_PRIVATE); }

    /** free Windy Webcams key, for traffic cameras in Drive mode */
    String camKey() { return p.getString("windykey", "").trim(); }
    String tomtomKey() { return p.getString("tomtom", "").trim(); }
    boolean mph() { return p.getBoolean("mph", true); }
    boolean voice() { return p.getBoolean("voice", true); }
    boolean autoRecord() { return p.getBoolean("autorec", true); }
    boolean mapDark() { return p.getBoolean("dark", true); }
    boolean mapTraffic() { return extra("x_traffic"); }
    /** set while the road check is far behind: the extras step aside until it recovers */
    static volatile boolean paused;
    /** Extras are separate switches, all off until chosen; each steps aside while the road check is behind */
    private boolean extra(String key) { return p.getBoolean(key, false) && !paused; }
    boolean chosen(String key) { return p.getBoolean(key, false); }
    boolean carName() { return extra("x_carid"); }
    boolean predict() { return extra("x_predict"); }
    /** four-step risk level, traffic-slowing warning, predicted paths and the lane-unavailable notice */
    boolean risk() { return extra("x_risk"); }
    /** a log of hazards, and a clip kept for each serious one */
    boolean eventLog() { return p.getBoolean("x_events", false); }
    boolean outlook() { return extra("x_outlook"); }
    /** shows a possible gap between parked cars while driving slowly */
    boolean parking() { return extra("x_parking"); }
    boolean anyExtra() { for (String k : KEYS) if (chosen(k)) return true; return false; }
    static final String[] KEYS = {"x_carid", "x_predict", "x_3d", "x_route", "x_outlook", "x_radar", "x_traffic", "x_parking", "x_risk", "x_events"};
    /** fraction of frame height */
    float horizon() { return p.getFloat("horizon", 0.50f); }
    float center() { return p.getFloat("center", 0.50f); }
    float hood() { return p.getFloat("hood", 0.88f); }
    float cameraHeight() { return p.getFloat("height", 1.20f); }
    String aiKey() { return p.getString("aikey", "").trim(); }
    String sosNumber() { return p.getString("sos", "").trim(); }
    /** 0 auto, 1 off, 2 night boost, 3 green night view */
    int night() { return p.getInt("night", 0); }
    /** 0 auto, 1 off, 2 rain, 3 snow, 4 fog */
    int weatherMode() { return p.getInt("wxmode", 0); }
    /** sideways correction of the drawn lane, fraction of frame width */
    /** metres to move the 3D route ribbon right (positive) or left, to sit on the lane */
    float arShift() { return p.getFloat("arshift", 0f); }
    float laneShift() { return p.getFloat("laneshift", 0f); }
    boolean radar() { return extra("x_radar"); }
    String reports() { return p.getString("reports", ""); }
    String home() { return p.getString("home", ""); }
    String work() { return p.getString("work", ""); }
    String recents() { return p.getString("recents", "[]"); }
    /** 0 small, 1 large, 2 hidden */
    int mapSize() { return p.getInt("mapsize", 0); }
    /** drawn 3D scene instead of the camera picture */
    boolean view3d() { return extra("x_3d"); }
    /** keep the picture uncovered: small alerts, messages that fade, controls tucked away while moving */
    boolean cleanScreen() { return p.getBoolean("clean", true); }
    /** the camera fills the screen: speed and limit as numbers in the top corners */
    boolean fullCamera() { return p.getBoolean("fullcam", false); }
    /** one line about the phone's lenses, written once by LensProbe */
    String lensReport() { return p.getString("lensinfo", ""); }
    /** extra camera tuning for night (fixed focus, 30 fps exposure cap, crisp edges): off unless asked, it can slow the preview */
    boolean sharpCamera() { return p.getBoolean("sharpcam", false); }
    /** the lighter detection model: much faster, a little weaker on small far objects */
    /** fewer looks at the road per second, for a phone that runs hot */
    boolean coolMode() { return p.getBoolean("cool", false); }
    boolean fastDetector() { return p.getBoolean("fastdet", false); }
    /** use a plugged-in USB camera as the picture source; the phone camera stays as the fallback */
    /** the NVIDIA vision models found working for this key, fastest first; empty when the key has changed since */
    java.util.List<String> nvModels(String key) {
        java.util.List<String> out = new java.util.ArrayList<>();
        if (p.getInt("nvtag", 0) != key.hashCode()) return out;
        for (String m : p.getString("nvmodels", "").split("\n")) if (!m.trim().isEmpty()) out.add(m.trim());
        return out;
    }
    void setNvModels(String key, java.util.List<String> models) {
        p.edit().putInt("nvtag", key.hashCode()).putString("nvmodels", android.text.TextUtils.join("\n", models)).apply();
    }
    /** run the USB camera at 1080p, for sharper far-off lights and signs while stopped */
    boolean usbHd() { return p.getBoolean("usbhd", false); }
    boolean metaCam() { return p.getBoolean("metacam", false); }
    boolean metaDetail() { return p.getBoolean("metadetail", false); }
    boolean metaHud() { return p.getBoolean("metahud", false); }
    boolean rokid() { return p.getBoolean("rokid", false); }
    boolean usbCamera() { return p.getBoolean("usbcam", false); }
    boolean arRoute() { return extra("x_route"); }
    /** short alerts as a notification for display glasses (INMO GO3) */
    boolean glasses() { return p.getBoolean("glasses", false); }
    boolean glassesTurns() { return p.getBoolean("glassturns", true); }
    int storageGb() { return p.getInt("gb", 8); }

    SharedPreferences.Editor edit() { return p.edit(); }
}

package com.zen.bmwdash;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.PointF;
import android.graphics.RectF;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Gravity;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.zen.bmwdash.core.CamsAlong;
import com.zen.bmwdash.core.Geo;

import org.json.JSONArray;
import org.json.JSONObject;
import org.maplibre.android.MapLibre;
import org.maplibre.android.camera.CameraPosition;
import org.maplibre.android.camera.CameraUpdateFactory;
import org.maplibre.android.geometry.LatLng;
import org.maplibre.android.maps.MapLibreMap;
import org.maplibre.android.maps.MapLibreMapOptions;
import org.maplibre.android.maps.MapView;
import org.maplibre.android.maps.Style;
import org.maplibre.android.style.layers.CircleLayer;
import org.maplibre.android.style.layers.LineLayer;
import org.maplibre.android.style.layers.Property;
import org.maplibre.android.style.layers.PropertyFactory;
import org.maplibre.android.style.layers.RasterLayer;
import org.maplibre.android.style.sources.GeoJsonSource;
import org.maplibre.android.style.sources.RasterSource;
import org.maplibre.android.style.sources.TileSet;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Drive mode: a satellite map that follows the car, with TomTom live traffic, the route, and traffic cameras along the road.
 * Satellite imagery is Esri World Imagery; camera pictures come from the Windy Webcams API (free key).
 */
final class DrivePanel extends FrameLayout {
    private static final String SAT = "https://server.arcgisonline.com/ArcGIS/rest/services/World_Imagery/MapServer/tile/{z}/{y}/{x}",
            ROADS = "https://server.arcgisonline.com/ArcGIS/rest/services/Reference/World_Transportation/MapServer/tile/{z}/{y}/{x}",
            WINDY = "https://api.windy.com/webcams/api/v3/webcams";
    private static final long CAMS_EVERY_MS = 240_000, FOLLOW_AGAIN_MS = 12_000;
    private static final double CAMS_MOVED_M = 4000;

    interface Close { void close(); }

    final MapView view;
    private MapLibreMap map;
    private Style style;
    private final Prefs prefs;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService net = Executors.newSingleThreadExecutor();
    private final TextView speedChip, camChip, status, recenter;
    private final LinearLayout card;
    private final TextView cardTitle, cardNote;
    private final ImageView cardImage;
    private boolean follow = true, hasFix, active;
    private double lat, lon, bearing, speed;
    private double[][] route;
    private List<CamsAlong.Cam> pool = new ArrayList<>(), shown = new ArrayList<>();
    private long camsAt = -1_000_000;
    private double camsLat = Double.NaN, camsLon = Double.NaN;
    private boolean camsBusy;
    private String openCam = "";
    private int fps = 20;
    private final Runnable followAgain = () -> { follow = true; showRecenter(); move(); };
    private final Runnable cardRefresh = new Runnable() {
        @Override public void run() { if (!openCam.isEmpty()) { loadCard(openCam, cardTitle.getText().toString(), false); ui.postDelayed(this, 45_000); } }
    };

    DrivePanel(Context c, Prefs p, Close close) {
        super(c);
        prefs = p;
        setBackgroundColor(Color.BLACK);
        MapLibre.getInstance(c);
        MapLibreMapOptions o = MapLibreMapOptions.createFromAttributes(c)
                .textureMode(true).compassEnabled(false).logoEnabled(false).attributionEnabled(false)
                .camera(new CameraPosition.Builder().target(new LatLng(39.9526, -75.1652)).zoom(12).build());
        view = new MapView(c, o);
        view.onCreate(null);
        addView(view, new LayoutParams(-1, -1));

        speedChip = Ui.text(c, "", 22, Color.WHITE, true);
        speedChip.setBackgroundColor(0xB0000000);
        speedChip.setPadding(Ui.dp(c, 12), Ui.dp(c, 6), Ui.dp(c, 12), Ui.dp(c, 6));
        LayoutParams sp = new LayoutParams(-2, -2, Gravity.TOP | Gravity.START);
        sp.setMargins(Ui.dp(c, 10), Ui.dp(c, 10), 0, 0);
        addView(speedChip, sp);

        camChip = Ui.text(c, "", 13, Ui.AMBER, true);
        camChip.setBackgroundColor(0xB0000000);
        camChip.setPadding(Ui.dp(c, 10), Ui.dp(c, 5), Ui.dp(c, 10), Ui.dp(c, 5));
        camChip.setVisibility(GONE);
        LayoutParams cp = new LayoutParams(-2, -2, Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        cp.setMargins(0, Ui.dp(c, 12), 0, 0);
        addView(camChip, cp);

        addView(Ui.button(c, "✕  Close", Ui.RED, close::close), new LayoutParams(-2, -2, Gravity.TOP | Gravity.END) {{ setMargins(0, Ui.dp(c, 10), Ui.dp(c, 10), 0); }});

        status = Ui.text(c, "", 12, Ui.DIM, false);
        status.setBackgroundColor(0xB0000000);
        status.setPadding(Ui.dp(c, 8), Ui.dp(c, 3), Ui.dp(c, 8), Ui.dp(c, 3));
        LayoutParams stp = new LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.START);
        stp.setMargins(Ui.dp(c, 8), 0, 0, Ui.dp(c, 6));
        addView(status, stp);

        recenter = Ui.button(c, "◎  Follow", Ui.CYAN, () -> { ui.removeCallbacks(followAgain); follow = true; showRecenter(); move(); });
        LayoutParams rp = new LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.END);
        rp.setMargins(0, 0, Ui.dp(c, 10), Ui.dp(c, 30));
        addView(recenter, rp);

        // the camera picture card
        card = new LinearLayout(c);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackgroundColor(0xE6101420);
        card.setPadding(Ui.dp(c, 10), Ui.dp(c, 8), Ui.dp(c, 10), Ui.dp(c, 8));
        cardTitle = Ui.text(c, "", 14, Color.WHITE, true);
        cardNote = Ui.text(c, "", 11, Ui.DIM, false);
        cardImage = new ImageView(c);
        cardImage.setAdjustViewBounds(true);
        cardImage.setScaleType(ImageView.ScaleType.FIT_CENTER);
        LinearLayout head = new LinearLayout(c);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(cardTitle, new LinearLayout.LayoutParams(0, -2, 1));
        head.addView(Ui.button(c, "✕", Ui.DIM, this::hideCard));
        card.addView(head);
        card.addView(cardImage, new LinearLayout.LayoutParams(-1, Ui.dp(c, 210)));
        card.addView(cardNote);
        card.setVisibility(GONE);
        LayoutParams kp = new LayoutParams(Math.min(Ui.dp(c, 380), c.getResources().getDisplayMetrics().widthPixels - Ui.dp(c, 20)), -2,
                Gravity.BOTTOM | Gravity.START);
        kp.setMargins(Ui.dp(c, 10), 0, 0, Ui.dp(c, 30));
        addView(card, kp);
        showRecenter();

        view.getMapAsync(m -> {
            map = m;
            view.setMaximumFps(fps);
            m.addOnCameraMoveStartedListener(reason -> {
                if (reason == MapLibreMap.OnCameraMoveStartedListener.REASON_API_GESTURE) {
                    follow = false; showRecenter();
                    ui.removeCallbacks(followAgain); ui.postDelayed(followAgain, FOLLOW_AGAIN_MS);
                }
            });
            m.addOnMapClickListener(ll -> pickCamera(ll));
            loadStyle();
        });
    }

    private void showRecenter() { recenter.setVisibility(follow ? GONE : VISIBLE); }

    void maxFps(int f) { if (f != fps) { fps = f; if (map != null) view.setMaximumFps(f); } }

    /** the map only draws while it is on screen */
    void active(boolean on) {
        if (on == active) return;
        active = on;
        if (on) { view.onStart(); view.onResume(); if (hasFix) move(); } else { view.onPause(); view.onStop(); }
    }

    boolean isActive() { return active; }

    void destroy() {
        ui.removeCallbacksAndMessages(null);
        net.shutdownNow();
        view.onDestroy();
    }

    private void loadStyle() {
        String json = "{\"version\":8,\"name\":\"drive\",\"sources\":{"
                + "\"sat\":{\"type\":\"raster\",\"tiles\":[\"" + SAT + "\"],\"tileSize\":256,\"maxzoom\":19},"
                + "\"roads\":{\"type\":\"raster\",\"tiles\":[\"" + ROADS + "\"],\"tileSize\":256,\"maxzoom\":19}},"
                + "\"layers\":[{\"id\":\"sat\",\"type\":\"raster\",\"source\":\"sat\"},"
                + "{\"id\":\"roads\",\"type\":\"raster\",\"source\":\"roads\",\"paint\":{\"raster-opacity\":0.8}}]}";
        map.setStyle(new Style.Builder().fromJson(json), s -> {
            style = s;
            String key = prefs.tomtomKey();
            if (!key.isEmpty()) {
                TileSet ts = new TileSet("2.2.0", "https://api.tomtom.com/traffic/map/4/tile/flow/relative0/{z}/{x}/{y}.png?tileSize=256&key=" + android.net.Uri.encode(key));
                ts.setMaxZoom(20);
                s.addSource(new RasterSource("traffic", ts, 256));
                RasterLayer r = new RasterLayer("traffic", "traffic");
                r.setProperties(PropertyFactory.rasterOpacity(0.9f));
                s.addLayer(r);
            }
            s.addSource(new GeoJsonSource("route"));
            s.addSource(new GeoJsonSource("cams"));
            s.addSource(new GeoJsonSource("car"));
            s.addLayer(line("routeGlow", "route", "#661C9BFF", 16f));
            s.addLayer(line("route", "route", "#35F0E0", 6f));
            s.addLayer(dot("camsGlow", "cams", "#FFB020", 15f).withProperties(PropertyFactory.circleOpacity(0.3f), PropertyFactory.circleStrokeWidth(0f)));
            s.addLayer(dot("cams", "cams", "#FFB020", 8f));
            s.addLayer(dot("carGlow", "car", "#1C9BFF", 24f).withProperties(PropertyFactory.circleOpacity(0.3f), PropertyFactory.circleStrokeWidth(0f)));
            s.addLayer(dot("car", "car", "#1C9BFF", 10f));
            drawAll();
            status.setText(key.isEmpty() ? "Add a TomTom key in Setup for live traffic  •  Imagery © Esri, Maxar" : "Traffic © TomTom  •  Imagery © Esri, Maxar");
        });
    }

    private static LineLayer line(String id, String source, String color, float width) {
        LineLayer l = new LineLayer(id, source);
        l.setProperties(PropertyFactory.lineColor(Color.parseColor(color)), PropertyFactory.lineWidth(width),
                PropertyFactory.lineCap(Property.LINE_CAP_ROUND), PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND));
        return l;
    }

    private static CircleLayer dot(String id, String source, String color, float radius) {
        CircleLayer l = new CircleLayer(id, source);
        l.setProperties(PropertyFactory.circleColor(Color.parseColor(color)), PropertyFactory.circleRadius(radius),
                PropertyFactory.circleStrokeColor(Color.WHITE), PropertyFactory.circleStrokeWidth(2.5f));
        return l;
    }

    // ------------------------------------------------------------------ position, route, text

    void hud(String text) { speedChip.setText(text); }

    /** the route the car is following, or null; drawn once per route */
    void route(double[][] points) {
        if (points == route) return;
        route = points;
        drawAll();
        camsAt = -1_000_000; // a new route needs new cameras
        if (hasFix) refreshCams();
    }

    void location(double la, double lo, double brg, double spd) {
        boolean first = !hasFix;
        hasFix = true; lat = la; lon = lo; bearing = brg; speed = spd;
        set("car", pointJson(la, lo));
        if (follow && active) { if (first && map != null) map.moveCamera(CameraUpdateFactory.newCameraPosition(camera())); else move(); }
        refreshCams();
        updateCamChip();
    }

    private CameraPosition camera() {
        double zoom = speed > 25 ? 15.2 : speed > 13 ? 16.0 : 17.0;
        return new CameraPosition.Builder().target(new LatLng(lat, lon)).zoom(zoom).bearing(bearing).tilt(55)
                .padding(0, getHeight() * 0.30, 0, 0).build();
    }

    private void move() { if (map != null && hasFix) map.animateCamera(CameraUpdateFactory.newCameraPosition(camera()), 900); }

    private void drawAll() {
        if (style == null) return;
        JSONArray f = new JSONArray();
        try {
            if (route != null && route.length > 1) {
                JSONArray c = new JSONArray();
                for (double[] p : route) c.put(new JSONArray().put(p[1]).put(p[0]));
                f.put(new JSONObject().put("type", "Feature").put("properties", new JSONObject())
                        .put("geometry", new JSONObject().put("type", "LineString").put("coordinates", c)));
            }
        } catch (org.json.JSONException e) { throw new IllegalStateException(e); }
        set("route", collection(f));
        if (hasFix) set("car", pointJson(lat, lon));
        drawCams();
    }

    private void set(String id, String json) {
        if (style == null || !style.isFullyLoaded()) return;
        GeoJsonSource s = style.getSourceAs(id);
        if (s != null) s.setGeoJson(json);
    }

    private static String collection(JSONArray features) {
        try { return new JSONObject().put("type", "FeatureCollection").put("features", features).toString(); }
        catch (org.json.JSONException e) { throw new IllegalStateException(e); }
    }

    private static String pointJson(double la, double lo) {
        try {
            return collection(new JSONArray().put(new JSONObject().put("type", "Feature").put("properties", new JSONObject())
                    .put("geometry", new JSONObject().put("type", "Point").put("coordinates", new JSONArray().put(lo).put(la)))));
        } catch (org.json.JSONException e) { throw new IllegalStateException(e); }
    }

    // ------------------------------------------------------------------ cameras

    private void drawCams() {
        JSONArray f = new JSONArray();
        try {
            for (CamsAlong.Cam c : shown)
                f.put(new JSONObject().put("type", "Feature")
                        .put("properties", new JSONObject().put("id", c.id).put("title", c.title))
                        .put("geometry", new JSONObject().put("type", "Point").put("coordinates", new JSONArray().put(c.lon).put(c.lat))));
        } catch (org.json.JSONException e) { throw new IllegalStateException(e); }
        set("cams", collection(f));
    }

    private void updateCamChip() {
        if (prefs.camKey().isEmpty()) { camChip.setText("Add a Webcams key in Setup to see traffic cameras"); camChip.setTextColor(Ui.DIM); camChip.setVisibility(VISIBLE); return; }
        shown = CamsAlong.ahead(route, lat, lon, pool, 1500, route != null ? 40_000 : 15_000);
        drawCams();
        String s = CamsAlong.summary(shown, prefs.mph());
        camChip.setTextColor(Ui.AMBER);
        camChip.setText(s.isEmpty() ? (camsBusy ? "Looking for cameras…" : "No traffic cameras found along here") : "📷 " + s);
        camChip.setVisibility(VISIBLE);
    }

    /** looks for cameras around the car, and along the route ahead when there is one; every few minutes or kilometres */
    private void refreshCams() {
        String key = prefs.camKey();
        long now = SystemClock.elapsedRealtime();
        if (key.isEmpty() || camsBusy || !hasFix) return;
        boolean moved = Double.isNaN(camsLat) || Geo.distance(lat, lon, camsLat, camsLon) > CAMS_MOVED_M;
        if (now - camsAt < CAMS_EVERY_MS && !(moved && now - camsAt > 30_000)) return;
        camsBusy = true; camsAt = now; camsLat = lat; camsLon = lon;
        final double[][] path = route;
        final double la = lat, lo = lon;
        updateCamChip();
        net.execute(() -> {
            List<CamsAlong.Cam> found = new ArrayList<>();
            String error = "";
            // at most four searches: around the car, then along the road ahead
            List<double[]> spots = CamsAlong.samples(path, la, lo, 15_000, path == null ? 0 : 45_000);
            for (double[] sp : spots) {
                try { found = CamsAlong.merge(found, search(key, sp[0], sp[1], path == null ? 20 : 10)); }
                catch (Exception e) { error = String.valueOf(e.getMessage()); if (error.contains("HTTP 401") || error.contains("HTTP 403")) break; }
            }
            final List<CamsAlong.Cam> result = found;
            final String err = error;
            ui.post(() -> {
                camsBusy = false;
                if (!result.isEmpty() || err.isEmpty()) pool = CamsAlong.merge(result, new ArrayList<>());
                if (!err.isEmpty() && result.isEmpty())
                    status.setText(err.contains("HTTP 401") || err.contains("HTTP 403") ? "Webcams key not accepted. Check it in Setup" : "Cameras unavailable: " + err);
                updateCamChip();
            });
        });
    }

    private List<CamsAlong.Cam> search(String key, double la, double lo, int km) throws Exception {
        String base = WINDY + "?lang=en&limit=50&include=location,categories&nearby=" + String.format(java.util.Locale.US, "%.5f,%.5f,%d", la, lo, km);
        String text;
        boolean filtered = true;
        try { text = http(base + "&categories=traffic", key); }
        catch (java.io.IOException e) {
            // an unfamiliar filter is not worth failing for: ask for everything and keep the traffic ones here
            if (!String.valueOf(e.getMessage()).contains("HTTP 400")) throw e;
            text = http(base, key); filtered = false;
        }
        JSONArray list = new JSONObject(text).optJSONArray("webcams");
        List<CamsAlong.Cam> out = new ArrayList<>();
        if (list == null) return out;
        for (int i = 0; i < list.length(); i++) {
            JSONObject w = list.getJSONObject(i);
            JSONObject loc = w.optJSONObject("location");
            double wla = loc != null ? loc.optDouble("latitude", Double.NaN) : w.optDouble("latitude", Double.NaN);
            double wlo = loc != null ? loc.optDouble("longitude", Double.NaN) : w.optDouble("longitude", Double.NaN);
            String id = w.has("webcamId") ? w.optString("webcamId") : w.optString("id");
            if (id.isEmpty() || Double.isNaN(wla) || Double.isNaN(wlo)) continue;
            if (!filtered) {
                JSONArray cats = w.optJSONArray("categories");
                boolean traffic = false;
                if (cats != null) for (int k = 0; k < cats.length(); k++) if ("traffic".equalsIgnoreCase(cats.getJSONObject(k).optString("id"))) traffic = true;
                if (!traffic) continue;
            }
            String title = w.optString("title", "Traffic camera");
            out.add(new CamsAlong.Cam(id, title, wla, wlo));
        }
        return out;
    }

    private static String http(String url, String key) throws java.io.IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        try {
            c.setConnectTimeout(8000); c.setReadTimeout(15000);
            c.setRequestProperty("x-windy-api-key", key);
            c.setRequestProperty("Accept", "application/json");
            if (c.getResponseCode() != 200) throw new java.io.IOException("HTTP " + c.getResponseCode());
            try (InputStream in = c.getInputStream()) {
                ByteArrayOutputStream b = new ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                for (int n; (n = in.read(buf)) > 0; ) b.write(buf, 0, n);
                return b.toString("UTF-8");
            }
        } finally { c.disconnect(); }
    }

    // ------------------------------------------------------------------ the picture card

    private boolean pickCamera(LatLng ll) {
        if (map == null || style == null) return false;
        PointF px = map.getProjection().toScreenLocation(ll);
        float r = Ui.dp(getContext(), 26);
        List<org.maplibre.geojson.Feature> hit = map.queryRenderedFeatures(new RectF(px.x - r, px.y - r, px.x + r, px.y + r), "cams");
        if (hit.isEmpty()) return false;
        String id = hit.get(0).getStringProperty("id");
        String title = hit.get(0).getStringProperty("title");
        if (id == null) return false;
        openCam = id;
        cardTitle.setText(title == null ? "Traffic camera" : title);
        cardImage.setImageBitmap(null);
        cardNote.setText("Loading the picture…");
        card.setVisibility(VISIBLE);
        loadCard(id, title == null ? "" : title, true);
        ui.removeCallbacks(cardRefresh);
        ui.postDelayed(cardRefresh, 45_000);
        return true;
    }

    private void hideCard() { openCam = ""; ui.removeCallbacks(cardRefresh); card.setVisibility(GONE); cardImage.setImageBitmap(null); }

    /** fetches a fresh picture address (they expire after minutes) and shows the picture */
    private void loadCard(String id, String title, boolean first) {
        String key = prefs.camKey();
        net.execute(() -> {
            try {
                JSONObject w = new JSONObject(http(WINDY + "/" + id + "?lang=en&include=images", key));
                JSONObject cur = w.optJSONObject("images") == null ? null : w.optJSONObject("images").optJSONObject("current");
                String u = cur == null ? "" : cur.optString("preview", cur.optString("thumbnail", cur.optString("icon", "")));
                if (u.isEmpty()) throw new java.io.IOException("no picture offered");
                Bitmap bmp = download(u);
                if (bmp == null) throw new java.io.IOException("picture unreadable");
                final String when = w.optString("lastUpdatedOn", "");
                ui.post(() -> {
                    if (!id.equals(openCam)) return;
                    cardImage.setImageBitmap(bmp);
                    cardNote.setText("Camera picture, refreshed every 45 s" + (when.isEmpty() ? "" : "  •  taken " + when.replace('T', ' ').replaceAll("[+Z].*$", "")) + "  •  Webcams by windy.com");
                });
            } catch (Exception e) {
                ui.post(() -> { if (id.equals(openCam)) cardNote.setText("Could not load this camera (" + e.getMessage() + ")"); });
            }
        });
    }

    private static Bitmap download(String url) throws java.io.IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        try {
            c.setConnectTimeout(8000); c.setReadTimeout(15000);
            if (c.getResponseCode() != 200) throw new java.io.IOException("HTTP " + c.getResponseCode());
            try (InputStream in = c.getInputStream()) { return BitmapFactory.decodeStream(in); }
        } finally { c.disconnect(); }
    }
}

package com.zen.bmwdash;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.view.View;

import com.zen.bmwdash.core.LaneState;
import com.zen.bmwdash.core.Track;

import java.util.ArrayList;
import java.util.List;

/** Augmented-reality layer drawn over the camera preview. */
final class OverlayView extends View {
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float d;
    private List<Track> tracks = new ArrayList<>();
    private LaneState lane;
    private int frameW = 16, frameH = 9;
    private double ego;
    String leadName = "";
    float laneShift;
    /** metres to slide the 3D route sideways */
    float routeShift;
    /** keep the road clear: parked cars are not drawn and only the cars that matter get a label */
    boolean clean = true;
    int heat;
    /** where vehicles may be in 1, 2 and 3 seconds; null when that extra is off */
    com.zen.bmwdash.core.PathGuess paths;
    private ArRenderer ar;
    private ArRenderer.Guide guide;
    private float focal = .65f, camHeight = 1.2f;

    /** route guidance to draw on the road, or null */
    void guide(ArRenderer.Guide g, float focalOverWidth, float hz, float cx, float height) {
        guide = g; focal = focalOverWidth; horizon = hz; center = cx; camHeight = height; invalidate();
    }
    private boolean mph = true, calibrating;
    private float horizon = .5f, center = .5f, hood = .88f;

    OverlayView(Context c) { super(c); d = c.getResources().getDisplayMetrics().density; }

    void show(List<Track> t, LaneState l, int w, int h, double egoSpeed, boolean useMph) {
        tracks = t; lane = l; frameW = w; frameH = h; ego = egoSpeed; mph = useMph; invalidate();
    }
    /** the camera's focal length (as a share of picture width) and height, used to place predicted paths on the road */
    void projection(float focalOverWidth, float height) { focal = focalOverWidth; camHeight = height; }
    void calibration(boolean on, float hz, float cx, float hd) {
        calibrating = on; horizon = hz; center = cx; hood = hd; invalidate();
    }

    @Override protected void onDraw(Canvas c) {
        // same centre-crop mapping as PreviewView.FILL_CENTER
        float s = Math.max(getWidth() / (float) frameW, getHeight() / (float) frameH);
        float w = frameW * s, h = frameH * s, ox = (getWidth() - w) / 2, oy = (getHeight() - h) / 2;
        // a lone or unproven line reads as noise, so a lane is drawn only as a pair we trust
        if (lane != null && lane.confident && lane.hasLeft && lane.hasRight) drawLane(c, ox + laneShift * w, oy, w, h);
        if (guide != null && !calibrating) {
            if (ar == null) ar = new ArRenderer(d);
            ar.camera(focal, frameH / (float) frameW, horizon, center, camHeight);
            // keep vehicles and people clear: nothing from the route is painted over them
            c.save();
            for (Track t : tracks) {
                if (!t.isVehicle() && !t.label.equals("person") && !t.label.equals("bicycle")) continue;
                float px = (t.right - t.left) * w * .04f;
                c.clipOutRect(ox + t.left * w - px, oy + t.top * h - px, ox + t.right * w + px, oy + t.bottom * h + px);
            }
            ar.shift = routeShift;
            ar.draw(c, guide, ox, oy, w, h, getWidth(), getHeight());
            c.restore();
            postInvalidateDelayed(com.zen.bmwdash.core.Pace.frameMs(heat));
        }
        for (Track t : tracks)
            // other roads' signals are not shown, so only the one for us stands out
            if (!t.label.equals("traffic light") || t.ours) drawTrack(c, t, new RectF(ox + t.left * w, oy + t.top * h, ox + t.right * w, oy + t.bottom * h));
        if (paths != null && !calibrating) drawPaths(c, ox, oy, w, h);
        if (calibrating) {
            p.setShader(null); p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(2 * d);
            p.setColor(Ui.AMBER);
            c.drawLine(0, oy + horizon * h, getWidth(), oy + horizon * h, p);
            c.drawLine(ox + center * w, oy + horizon * h, ox + center * w, getHeight(), p);
            p.setColor(Ui.CYAN);
            c.drawLine(0, oy + hood * h, getWidth(), oy + hood * h, p);
        }
    }

    private void drawLane(Canvas c, float ox, float oy, float w, float h) {
        float y0 = Math.min(horizon + .10f, .8f), y1 = Math.max(hood, y0 + .1f);
        y0 = lane.drawTop(y0);
        if (y0 > y1 - .05f) return;
        int color = lane.departing ? Ui.RED : lane.position == LaneState.Position.CENTERED ? Ui.CYAN : Ui.AMBER;
        // the route ribbon replaces the lane fill while guiding
        if (lane.hasLeft && lane.hasRight && guide == null) {
            Path path = new Path();
            path.moveTo(ox + (lane.la + lane.lb * y0) * w, oy + y0 * h);
            path.lineTo(ox + (lane.ra + lane.rb * y0) * w, oy + y0 * h);
            path.lineTo(ox + (lane.ra + lane.rb * y1) * w, oy + y1 * h);
            path.lineTo(ox + (lane.la + lane.lb * y1) * w, oy + y1 * h);
            path.close();
            p.setStyle(Paint.Style.FILL);
            p.setShader(new LinearGradient(0, oy + y0 * h, 0, oy + y1 * h,
                    color & 0x00FFFFFF, (color & 0x00FFFFFF) | 0x70000000, Shader.TileMode.CLAMP));
            c.drawPath(path, p);
            p.setShader(null);
            // flowing chevrons
            float phase = (System.currentTimeMillis() % 900) / 900f;
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(4 * d); p.setStrokeCap(Paint.Cap.ROUND);
            for (int i = 0; i < 4; i++) {
                float f = (i + (ego > 1 ? phase : 0)) / 4f, y = y0 + (y1 - y0) * f * f;
                float xl = lane.la + lane.lb * y, xr = lane.ra + lane.rb * y, m = (xl + xr) / 2, q = (xr - xl) * .12f;
                p.setColor((color & 0x00FFFFFF) | ((int) (60 + 160 * f) << 24));
                c.drawLine(ox + (m - q) * w, oy + (y + .025f * f) * h, ox + m * w, oy + y * h, p);
                c.drawLine(ox + m * w, oy + y * h, ox + (m + q) * w, oy + (y + .025f * f) * h, p);
            }
        }
        p.setStyle(Paint.Style.STROKE); p.setStrokeCap(Paint.Cap.ROUND);
        android.graphics.DashPathEffect guessed = new android.graphics.DashPathEffect(new float[]{14 * d, 14 * d}, 0);
        for (int side = 0; side < 2; side++) {
            if (side == 0 ? !lane.hasLeft : !lane.hasRight) continue;
            float a = side == 0 ? lane.la : lane.ra, b = side == 0 ? lane.lb : lane.rb;
            boolean yellow = side == 0 ? lane.leftYellow : lane.rightYellow;
            int col = yellow ? Ui.AMBER : color;
            float x0 = ox + (a + b * y0) * w, x1 = ox + (a + b * y1) * w;
            p.setColor((col & 0x00FFFFFF) | 0x50000000); p.setStrokeWidth(12 * d);
            c.drawLine(x0, oy + y0 * h, x1, oy + y1 * h, p);
            p.setColor(col); p.setStrokeWidth(3.5f * d);
            // dashed on screen means worked out from lane width, not seen
            if (side == 0 ? lane.estimatedLeft : lane.estimatedRight) p.setPathEffect(guessed);
            c.drawLine(x0, oy + y0 * h, x1, oy + y1 * h, p);
            p.setPathEffect(null);
        }
    }

    /** dashed guess of where a vehicle will be in 1, 2 and 3 seconds, with its widening margin; an estimate, not a promise */
    private void drawPaths(Canvas c, float ox, float oy, float w, float h) {
        float aspect = frameH / (float) frameW;
        android.graphics.DashPathEffect dash = new android.graphics.DashPathEffect(new float[]{10 * d, 7 * d}, 0);
        for (Track t : tracks) {
            com.zen.bmwdash.core.PathGuess.Guess g = t.isVehicle() && t.motion != Track.PARKED ? paths.get(t.id) : null;
            if (g == null || Float.isNaN(t.distance) || Float.isNaN(t.lateral)) continue;
            if (!t.lead && !g.worrying && Math.abs(g.side) < 0.5f) continue;
            int color = g.worrying ? Ui.AMBER : t.lead ? Ui.CYAN : 0xFFAAB4C8;
            float px = ox + (center + t.lateral * focal / t.distance) * w, py = oy + (horizon + camHeight * focal / (t.distance * aspect)) * h;
            float lastX = px, lastY = py;
            for (int i = 0; i < 3; i++) {
                float z = g.at[i][1];
                float x = ox + (center + g.at[i][0] * focal / z) * w, y = oy + (horizon + camHeight * focal / (z * aspect)) * h;
                if (y < oy + horizon * h || y > oy + h || x < 0 || x > getWidth()) break;
                p.setShader(null); p.setStyle(Paint.Style.STROKE); p.setStrokeCap(Paint.Cap.ROUND);
                p.setPathEffect(dash); p.setStrokeWidth(2.5f * d); p.setColor(color);
                c.drawLine(lastX, lastY, x, y, p);
                p.setPathEffect(null); p.setStrokeWidth(2 * d); p.setColor((color & 0x00FFFFFF) | 0x99000000);
                float half = g.at[i][2] * focal / z * w;
                c.drawLine(x - half, y, x + half, y, p);
                p.setStyle(Paint.Style.FILL); p.setTextSize(9 * d); p.setTypeface(Typeface.DEFAULT_BOLD);
                c.drawText((i + 1) + "s", x + half + 3 * d, y + 3 * d, p);
                lastX = x; lastY = y;
            }
        }
        p.setPathEffect(null);
    }

    private void drawTrack(Canvas c, Track t, RectF r) {
        boolean vehicle = t.isVehicle();
        int color = Ui.BLUE;
        if (t.label.equals("person") || t.label.equals("bicycle")) color = Ui.AMBER;
        else if (t.label.equals("traffic light") || t.label.equals("stop sign"))
            color = t.signal == 1 ? Ui.RED : t.signal == 2 ? Ui.AMBER : t.signal == 3 ? Ui.GREEN : Ui.VIOLET;
        else if (t.lead) {
            double gap = ego > 3 && !Float.isNaN(t.distance) ? t.distance / ego : 99;
            color = gap < 1.2 ? Ui.RED : gap < 2 ? Ui.AMBER : Ui.GREEN;
        }
        // seen but not yet proven: shown softly, no warning comes from it
        if (com.zen.bmwdash.core.RoadUserFilter.strict(t.label) && !t.confirmed) color = 0xFF8C97B0;
        if (t.motion == Track.PARKED) {
            if (clean) return;
            p.setShader(null); p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(1.2f * d); p.setColor(0x99AAB4C8);
            c.drawRoundRect(r, 6 * d, 6 * d, p);
            if (r.width() > 60 * d) {
                p.setStyle(Paint.Style.FILL); p.setTextSize(10 * d); p.setTypeface(Typeface.DEFAULT_BOLD);
                c.drawText("PARKED", r.left + 4 * d, r.top - 4 * d, p);
            }
            return;
        }
        float k = Math.max(8 * d, Math.min(r.width(), r.height()) * .24f);
        p.setShader(null); p.setStyle(Paint.Style.STROKE); p.setStrokeCap(Paint.Cap.ROUND);
        for (int pass = 0; pass < 2; pass++) {
            p.setStrokeWidth((pass == 0 ? 9 : t.lead ? 3.5f : 2) * d);
            p.setColor(pass == 0 ? (color & 0x00FFFFFF) | 0x40000000 : color);
            corner(c, r.left, r.top, k, k); corner(c, r.right, r.top, -k, k);
            corner(c, r.left, r.bottom, k, -k); corner(c, r.right, r.bottom, -k, -k);
        }
        if (t.lead) {
            p.setStyle(Paint.Style.FILL); p.setColor((color & 0x00FFFFFF) | 0x22000000);
            c.drawRoundRect(r, 6 * d, 6 * d, p);
        }
        boolean cutting = t.intent.startsWith("MOVING INTO");
        if (vehicle && !t.lead && !cutting && (clean || r.width() < 22 * d)) return;
        if (r.width() < 22 * d && !t.lead && t.signal == 0 && t.intent.isEmpty()) return;
        String s = t.label.toUpperCase(java.util.Locale.US);
        if (t.signal != 0) s = t.signal == 1 ? "RED LIGHT" : t.signal == 2 ? "YELLOW LIGHT" : "GREEN LIGHT";
        if (vehicle && !Float.isNaN(t.distance)) {
            s = Ui.range(t.distance, mph);
            if (t.motion == Track.STOPPED) s += "  \u2022  STOPPED";
            else if (t.motion == Track.MOVING && !Float.isNaN(t.rangeRate)) {
                double other = ego + t.rangeRate; // their speed relative to the road
                if (ego > 3 && other > -2) s += "  •  " + Ui.speed(Math.max(0, other), mph) + " " + Ui.unit(mph);
            }
        }
        if (t.lead && !Float.isNaN(t.ttc) && t.ttc < 8) s += "  \u2022  " + String.format(java.util.Locale.US, "TTC ~%.1f s", t.ttc);
        if (!t.intent.isEmpty() && (t.lead || cutting)) s = t.intent + "  \u2022  " + s;
        if (t.lead && t.lamps) s = "LIGHTS AHEAD  \u2022  " + s;
        if (t.lead && !leadName.isEmpty()) s = leadName + "  \u2022  " + s;
        p.setTextSize((t.lead ? 15 : 11) * d); p.setTypeface(Typeface.DEFAULT_BOLD); p.setStyle(Paint.Style.FILL);
        float tw = p.measureText(s), pad = 6 * d, th = p.getTextSize() + pad;
        float x = Math.max(0, Math.min(r.centerX() - tw / 2 - pad, getWidth() - tw - 2 * pad)), y = Math.max(0, r.top - th - 4 * d);
        p.setColor(t.lead ? color : 0xCC0A1020);
        c.drawRoundRect(x, y, x + tw + 2 * pad, y + th, th / 2, th / 2, p);
        p.setColor(t.lead ? 0xFF05070D : Ui.TEXT);
        c.drawText(s, x + pad, y + th - pad * .9f, p);
    }

    private void corner(Canvas c, float x, float y, float dx, float dy) {
        c.drawLine(x, y, x + dx, y, p); c.drawLine(x, y, x, y + dy, p);
    }
}

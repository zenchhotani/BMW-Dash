package com.zen.bmwdash;

import android.content.Context;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.os.Build;
import android.util.Log;
import android.util.SizeF;

import com.zen.bmwdash.core.Lens;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Finds out what the phone's rear lenses are and whether the system offers two of them at once.
 * It only reads the lens descriptions: no camera is opened, so the running camera is never touched.
 */
final class LensProbe {
    private static final String TAG = "LensProbe";
    private LensProbe() { }

    /** true when the report says a telephoto lens can be reached next to the main one */
    static boolean teleTogether(String report) { return report != null && report.contains("tele ready"); }

    static String run(Context context) {
        try {
            CameraManager cm = (CameraManager) context.getSystemService(Context.CAMERA_SERVICE);
            if (cm == null) return "Lenses: camera service not available";
            Map<String, Double> equivalent = new LinkedHashMap<>();
            Map<String, Boolean> back = new LinkedHashMap<>();
            String mainId = null;
            List<String> physicalOfMain = new ArrayList<>();
            for (String id : cm.getCameraIdList()) {
                CameraCharacteristics c = cm.getCameraCharacteristics(id);
                Integer facing = c.get(CameraCharacteristics.LENS_FACING);
                boolean rear = facing != null && facing == CameraCharacteristics.LENS_FACING_BACK;
                back.put(id, rear);
                equivalent.put(id, equivalentOf(c));
                if (rear && mainId == null) {
                    mainId = id;
                    if (Build.VERSION.SDK_INT >= 28) physicalOfMain.addAll(c.getPhysicalCameraIds());
                }
            }
            // lenses that live inside the main rear camera and have no id of their own
            for (String id : physicalOfMain) {
                if (equivalent.containsKey(id)) continue;
                try {
                    equivalent.put(id, equivalentOf(cm.getCameraCharacteristics(id)));
                    back.put(id, true);
                } catch (Exception e) { Log.w(TAG, "physical " + id, e); }
            }
            if (mainId == null) return "Lenses: no rear camera found";
            // the main lens is the rear one closest to a normal phone main view
            double mainEq = 0, best = 1e9;
            for (Map.Entry<String, Double> e : equivalent.entrySet()) {
                if (!back.get(e.getKey()) || e.getValue() <= 0) continue;
                double gap = Math.abs(e.getValue() - 24);
                if (gap < best) { best = gap; mainEq = e.getValue(); }
            }
            StringBuilder out = new StringBuilder("Lenses: ");
            String teleId = null;
            for (Map.Entry<String, Double> e : equivalent.entrySet()) {
                if (!back.get(e.getKey())) continue;
                double zoom = Lens.zoomOver(e.getValue(), mainEq);
                String kind = Lens.isTele(zoom) ? "tele" : Lens.isUltraWide(zoom) ? "ultrawide" : "main";
                if (kind.equals("tele") && teleId == null) teleId = e.getKey();
                out.append("id ").append(e.getKey()).append(' ').append(kind)
                        .append(zoom > 0 ? String.format(java.util.Locale.US, " %.1fx", zoom) : "")
                        .append(physicalOfMain.contains(e.getKey()) && !isListed(cm, e.getKey()) ? " (inside main)" : "")
                        .append("; ");
            }
            boolean together = rearTogether(cm, back);
            out.append("two rear lenses at once: ").append(together ? "offered" : "not offered");
            if (teleId != null && together) out.append(" (tele ready)");
            else if (teleId != null) out.append(" (tele found, one lens at a time)");
            else out.append(" (no tele found)");
            Log.i(TAG, out.toString());
            return out.toString();
        } catch (Exception e) {
            Log.w(TAG, "probe", e);
            return "Lenses: could not read (" + e.getClass().getSimpleName() + ")";
        }
    }

    private static boolean isListed(CameraManager cm, String id) {
        try { for (String s : cm.getCameraIdList()) if (s.equals(id)) return true; } catch (Exception ignored) { }
        return false;
    }

    private static double equivalentOf(CameraCharacteristics c) {
        float[] focal = c.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS);
        SizeF size = c.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE);
        if (focal == null || focal.length == 0 || size == null) return 0;
        return Lens.equivalent(focal[0], size.getWidth(), size.getHeight());
    }

    /** does the system list any group with two rear cameras that may run together */
    private static boolean rearTogether(CameraManager cm, Map<String, Boolean> back) {
        if (Build.VERSION.SDK_INT < 30) return false;
        try {
            for (Set<String> group : cm.getConcurrentCameraIds()) {
                int rear = 0;
                for (String id : group) if (Boolean.TRUE.equals(back.get(id))) rear++;
                if (rear >= 2) return true;
            }
        } catch (Exception e) { Log.w(TAG, "concurrent", e); }
        return false;
    }
}

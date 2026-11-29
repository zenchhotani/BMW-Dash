package com.zen.bmwdash.core;

/** Lens arithmetic kept apart from the camera classes so it can be tested on a plain JVM. */
public final class Lens {
    private Lens() { }

    private static final double FULL_FRAME_DIAGONAL = 43.27;

    /** 35 mm equivalent focal length: how wide or tight the lens really looks. */
    public static double equivalent(double focalMm, double sensorWidthMm, double sensorHeightMm) {
        double diagonal = Math.sqrt(sensorWidthMm * sensorWidthMm + sensorHeightMm * sensorHeightMm);
        if (focalMm <= 0 || diagonal <= 0) return 0;
        return focalMm * FULL_FRAME_DIAGONAL / diagonal;
    }

    /** How much tighter a lens is than the main one, 1.0 for the same view. 0 when unknown. */
    public static double zoomOver(double equivalentMm, double mainEquivalentMm) {
        return equivalentMm > 0 && mainEquivalentMm > 0 ? equivalentMm / mainEquivalentMm : 0;
    }

    /** a telephoto is clearly tighter than the main lens: at least 2x */
    public static boolean isTele(double zoom) { return zoom >= 2.0; }

    /** an ultrawide is clearly wider than the main lens */
    public static boolean isUltraWide(double zoom) { return zoom > 0 && zoom <= 0.75; }
}

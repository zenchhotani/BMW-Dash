package com.zen.bmwdash.core;

/** Decides whether a close-up of a light or sign is worth showing, so the window never shows empty darkness or a street lamp. */
public final class FocusCheck {
    private FocusCheck() { }

    private static int luma(int argb) {
        int r = (argb >> 16) & 255, g = (argb >> 8) & 255, b = argb & 255;
        return (r * 3 + g * 6 + b) / 10;
    }

    /** share of pixels that are clearly bright */
    public static float brightShare(int[] px) {
        if (px.length == 0) return 0;
        int n = 0;
        for (int p : px) if (luma(p) > 150) n++;
        return n / (float) px.length;
    }

    /** share of pixels that are clearly red, the colour of a stop sign face */
    public static float redShare(int[] px) {
        if (px.length == 0) return 0;
        int n = 0;
        for (int p : px) {
            int r = (p >> 16) & 255, g = (p >> 8) & 255, b = p & 255;
            if (r > 110 && r > g * 3 / 2 && r > b * 3 / 2) n++;
        }
        return n / (float) px.length;
    }

    /** a traffic light close-up needs a lit lamp in it; a stop sign close-up needs a red face */
    public static boolean worthShowing(boolean stopSign, int[] px) {
        return stopSign ? redShare(px) >= 0.10f : brightShare(px) >= 0.01f;
    }
}

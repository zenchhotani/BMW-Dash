package com.zen.bmwdash.core;

import java.io.ByteArrayOutputStream;

/** What a decoder needs from an H.264 "AVC decoder configuration record": the two parameter sets, the picture size and the length-prefix size. */
public final class AvcConfig {
    public byte[] sps = new byte[0], pps = new byte[0];
    public int width, height, lengthSize = 4;

    /** @return null when the record cannot be read */
    public static AvcConfig parse(byte[] r) {
        try {
            if (r == null || r.length < 8 || r[0] != 1) return null;
            AvcConfig c = new AvcConfig();
            c.lengthSize = (r[4] & 3) + 1;
            int n = r[5] & 0x1F, p = 6;
            for (int i = 0; i < n; i++) {
                int len = ((r[p] & 0xFF) << 8) | (r[p + 1] & 0xFF);
                if (i == 0) c.sps = java.util.Arrays.copyOfRange(r, p + 2, p + 2 + len);
                p += 2 + len;
            }
            int m = r[p++] & 0xFF;
            for (int i = 0; i < m; i++) {
                int len = ((r[p] & 0xFF) << 8) | (r[p + 1] & 0xFF);
                if (i == 0) c.pps = java.util.Arrays.copyOfRange(r, p + 2, p + 2 + len);
                p += 2 + len;
            }
            if (c.sps.length < 5 || c.pps.length < 1) return null;
            if (!size(c)) return null;
            return c;
        } catch (RuntimeException e) { return null; }
    }

    /** the same parameter set with a start code in front, as decoders and muxers want it */
    public static byte[] startCode(byte[] nal) {
        byte[] out = new byte[nal.length + 4];
        out[3] = 1;
        System.arraycopy(nal, 0, out, 4, nal.length);
        return out;
    }

    /** length-prefixed picture data (as in RTMP) to start-code form (as in decoders); null if the data is damaged */
    public byte[] toStartCodes(byte[] data, int off, int len) {
        ByteArrayOutputStream o = new ByteArrayOutputStream(len + 16);
        int p = off, end = off + len;
        while (p + lengthSize <= end) {
            int n = 0;
            for (int i = 0; i < lengthSize; i++) n = (n << 8) | (data[p + i] & 0xFF);
            p += lengthSize;
            if (n <= 0 || p + n > end) return null;
            o.write(0); o.write(0); o.write(0); o.write(1);
            o.write(data, p, n);
            p += n;
        }
        return o.size() == 0 ? null : o.toByteArray();
    }

    // ---- sequence parameter set ----

    private static final class Bits {
        final byte[] d; int pos;
        Bits(byte[] d) { this.d = d; }
        int bit() { int v = (d[pos >> 3] >> (7 - (pos & 7))) & 1; pos++; return v; }
        int bits(int n) { int v = 0; for (int i = 0; i < n; i++) v = (v << 1) | bit(); return v; }
        int ue() { int z = 0; while (bit() == 0) { if (++z > 31) throw new IllegalStateException(); } return z == 0 ? 0 : (int) ((1L << z) - 1 + (z == 0 ? 0 : bits(z))); }
        int se() { int k = ue(); return (k & 1) == 1 ? (k + 1) / 2 : -(k / 2); }
    }

    private static boolean size(AvcConfig c) {
        // drop the NAL header, then the emulation-prevention bytes (00 00 03)
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        int zeros = 0;
        for (int i = 1; i < c.sps.length; i++) {
            int b = c.sps[i] & 0xFF;
            if (zeros >= 2 && b == 3) { zeros = 0; continue; }
            o.write(b);
            zeros = b == 0 ? zeros + 1 : 0;
        }
        Bits r = new Bits(o.toByteArray());
        int profile = r.bits(8);
        r.bits(16);
        r.ue();
        int chroma = 1;
        if (profile == 100 || profile == 110 || profile == 122 || profile == 244 || profile == 44 || profile == 83 || profile == 86
                || profile == 118 || profile == 128 || profile == 138 || profile == 139 || profile == 134 || profile == 135) {
            chroma = r.ue();
            if (chroma == 3) r.bit();
            r.ue(); r.ue(); r.bit();
            if (r.bit() == 1) {
                int lists = chroma != 3 ? 8 : 12;
                for (int i = 0; i < lists; i++) {
                    if (r.bit() == 1) {
                        int size = i < 6 ? 16 : 64, last = 8, next = 8;
                        for (int j = 0; j < size; j++) {
                            if (next != 0) { next = (last + r.se() + 256) % 256; }
                            last = next == 0 ? last : next;
                        }
                    }
                }
            }
        }
        r.ue();
        int poc = r.ue();
        if (poc == 0) r.ue();
        else if (poc == 1) { r.bit(); r.se(); r.se(); int k = r.ue(); for (int i = 0; i < k; i++) r.se(); }
        r.ue(); r.bit();
        int wMbs = r.ue() + 1, hMap = r.ue() + 1;
        int frameOnly = r.bit();
        if (frameOnly == 0) r.bit();
        r.bit();
        int cl = 0, cr = 0, ct = 0, cb = 0;
        if (r.bit() == 1) { cl = r.ue(); cr = r.ue(); ct = r.ue(); cb = r.ue(); }
        int cux = chroma == 0 || chroma == 3 ? 1 : 2;
        int cuy = (chroma == 1 ? 2 : 1) * (2 - frameOnly);
        if (chroma == 0) cuy = 2 - frameOnly;
        c.width = wMbs * 16 - cux * (cl + cr);
        c.height = (2 - frameOnly) * hMap * 16 - cuy * (ct + cb);
        return c.width > 0 && c.height > 0 && c.width <= 8192 && c.height <= 8192;
    }
}

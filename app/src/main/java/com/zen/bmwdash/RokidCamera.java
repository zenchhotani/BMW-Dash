package com.zen.bmwdash;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.graphics.Bitmap;
import android.media.MediaCodec;
import android.media.MediaFormat;
import android.media.MediaMuxer;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.provider.MediaStore;
import android.util.Log;
import android.view.PixelCopy;
import android.view.Surface;
import android.view.SurfaceHolder;
import android.view.SurfaceView;

import androidx.annotation.NonNull;

import com.zen.bmwdash.core.AvcConfig;
import com.zen.bmwdash.core.RtmpServer;

import java.nio.ByteBuffer;

/**
 * Smart glasses (such as Rokid with Hi Rokid "Custom RTMP") as the picture source. The phone listens for the
 * glasses' live stream, decodes the H.264 video onto the screen, hands pictures to the AI and records the
 * stream into clips without re-encoding. Only created when the person turns it on in Setup.
 */
final class RokidCamera implements PictureSource, RtmpServer.Listener {
    private static final String TAG = "RokidCamera";
    static final int PORT = 1935;

    interface Host extends UsbCamera.Host {
        /** a short message for the person (waiting address, wrong video format) */
        void onNote(String text);
        /** is a picture wanted right now? */
        boolean wantsFrame();
    }

    private final Host host;
    private final SurfaceView view;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Object lock = new Object();
    private RtmpServer server;
    private HandlerThread copyThread;
    private Handler copyHandler;

    private volatile boolean closed, live, copying;
    private AvcConfig cfg;
    private byte[] cfgRaw;
    private Surface surface;
    private MediaCodec codec;
    private Thread drain;
    private boolean needKey = true;
    private byte[] lastKey;
    private long lastKeyMs;
    private long lastCopyAt;
    private Bitmap copyBmp;
    private ByteBuffer copyBuf;

    // recording
    private MediaMuxer muxer;
    private ParcelFileDescriptor pfd;
    private Uri clipUri;
    private ContentResolver clipResolver;
    private UsbCamera.Clip clip;
    private int track = -1;
    private long clipT0 = -1;
    private boolean muxing;

    RokidCamera(SurfaceView view, Host host) { this.view = view; this.host = host; }

    @Override public void start() {
        view.getHolder().addCallback(new SurfaceHolder.Callback() {
            @Override public void surfaceCreated(@NonNull SurfaceHolder h) {
                synchronized (lock) { surface = h.getSurface(); startDecoder(); }
            }
            @Override public void surfaceChanged(@NonNull SurfaceHolder h, int f, int w, int hh) { }
            @Override public void surfaceDestroyed(@NonNull SurfaceHolder h) {
                synchronized (lock) { stopDecoder(); surface = null; }
            }
        });
        copyThread = new HandlerThread("rokid-copy");
        copyThread.start();
        copyHandler = new Handler(copyThread.getLooper());
        server = new RtmpServer(PORT, this);
        try {
            server.start();
            host.onNote("Waiting for the glasses at rtmp://" + localAddress() + ":" + PORT + "/live (stream key dashcam)");
        } catch (Exception e) {
            Log.e(TAG, "listen", e);
            host.onNote("Glasses stream could not start: " + e.getMessage());
        }
    }

    /** the phone's address on its hotspot or Wi-Fi, for the glasses to send to */
    static String localAddress() {
        String best = null;
        try {
            for (java.util.Enumeration<java.net.NetworkInterface> n = java.net.NetworkInterface.getNetworkInterfaces(); n != null && n.hasMoreElements(); ) {
                java.net.NetworkInterface i = n.nextElement();
                if (!i.isUp() || i.isLoopback()) continue;
                for (java.util.Enumeration<java.net.InetAddress> a = i.getInetAddresses(); a.hasMoreElements(); ) {
                    java.net.InetAddress ad = a.nextElement();
                    if (!(ad instanceof java.net.Inet4Address) || ad.isLoopbackAddress()) continue;
                    String name = i.getName().toLowerCase(java.util.Locale.US);
                    // a hotspot shows up as ap0 / swlan0 / wlan1, ordinary Wi-Fi as wlan0
                    if (name.startsWith("ap") || name.startsWith("swlan") || name.equals("wlan1")) return ad.getHostAddress();
                    if (best == null) best = ad.getHostAddress();
                }
            }
        } catch (Exception ignored) { }
        return best == null ? "<phone address>" : best;
    }

    @Override public boolean live() { return live && !closed; }

    // ---- stream in (RTMP thread) ----

    @Override public void onPublish(String app, String key) { Log.i(TAG, "publish " + app + "/" + key); }

    @Override public void onConfig(byte[] raw) {
        AvcConfig c = AvcConfig.parse(raw);
        if (c == null) { host.onNote("The glasses sent a video setup we could not read"); return; }
        boolean first;
        synchronized (lock) {
            if (cfgRaw != null && java.util.Arrays.equals(cfgRaw, raw) && decoderRunning()) return;
            cfg = c; cfgRaw = raw;
            needKey = true;
            stopDecoder();
            finishClip(false);
            first = !live;
            if (first) live = true;
        }
        if (first) host.onUsbLive(c.width, c.height);
        else synchronized (lock) { startDecoder(); }
    }

    @Override public void onVideo(byte[] data, int off, int len, long ms, boolean key) {
        if (closed) return;
        AvcConfig c = cfg;
        if (c == null) return;
        byte[] annexB = c.toStartCodes(data, off, len);
        if (annexB == null) { needKey = true; return; }
        synchronized (lock) {
            if (key) { lastKey = annexB; lastKeyMs = ms; }
            record(annexB, ms, key);
            if (codec == null) return;
            if (needKey && !key) return;
            try {
                int i = codec.dequeueInputBuffer(8000);
                if (i < 0) { needKey = true; return; }     // behind: drop and wait for the next full picture
                ByteBuffer b = codec.getInputBuffer(i);
                if (b == null || b.capacity() < annexB.length) { codec.queueInputBuffer(i, 0, 0, 0, 0); needKey = true; return; }
                b.clear(); b.put(annexB);
                needKey = false;
                codec.queueInputBuffer(i, 0, annexB.length, ms * 1000, key ? MediaCodec.BUFFER_FLAG_KEY_FRAME : 0);
            } catch (Exception e) {
                Log.w(TAG, "decode in", e);
                needKey = true;
            }
        }
    }

    @Override public void onProblem(String text) { host.onNote(text); }

    @Override public void onClosed(String why) {
        boolean was;
        synchronized (lock) {
            was = live;
            live = false;
            cfg = null; cfgRaw = null; lastKey = null;
            stopDecoder();
            finishClip(false);
        }
        if (was && !closed) host.onUsbLost("Glasses stream stopped (" + why + ")");
    }

    // ---- decoder ----

    private boolean decoderRunning() { return codec != null; }

    /** call with the lock held */
    private void startDecoder() {
        if (closed || codec != null || surface == null || !surface.isValid() || cfg == null) return;
        try {
            MediaFormat f = MediaFormat.createVideoFormat("video/avc", cfg.width, cfg.height);
            f.setByteBuffer("csd-0", ByteBuffer.wrap(AvcConfig.startCode(cfg.sps)));
            f.setByteBuffer("csd-1", ByteBuffer.wrap(AvcConfig.startCode(cfg.pps)));
            if (Build.VERSION.SDK_INT >= 30) f.setInteger(MediaFormat.KEY_LOW_LATENCY, 1);
            MediaCodec c = MediaCodec.createDecoderByType("video/avc");
            c.configure(f, surface, null, 0);
            c.start();
            codec = c;
            needKey = true;
            drain = new Thread(() -> drainLoop(c), "rokid-drain");
            drain.setDaemon(true);
            drain.start();
            // show something at once instead of waiting for the next full picture
            if (lastKey != null) {
                int i = c.dequeueInputBuffer(20000);
                if (i >= 0) {
                    ByteBuffer b = c.getInputBuffer(i);
                    if (b != null && b.capacity() >= lastKey.length) {
                        b.clear(); b.put(lastKey);
                        c.queueInputBuffer(i, 0, lastKey.length, lastKeyMs * 1000, MediaCodec.BUFFER_FLAG_KEY_FRAME);
                        needKey = false;
                    }
                }
            }
        } catch (Throwable e) {
            Log.e(TAG, "decoder", e);
            codec = null;
            host.onNote("The phone could not decode the glasses video: " + e.getMessage());
        }
    }

    /** call with the lock held */
    private void stopDecoder() {
        MediaCodec c = codec;
        codec = null;
        if (c == null) return;
        try { c.stop(); } catch (Throwable ignored) { }
        try { c.release(); } catch (Throwable ignored) { }
    }

    private void drainLoop(MediaCodec c) {
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        while (!closed && c == codec) {
            try {
                int i = c.dequeueOutputBuffer(info, 20000);
                if (i >= 0) {
                    // a late picture is worth nothing to a dash cam: show only the newest
                    c.releaseOutputBuffer(i, true);
                    maybeCopy();
                }
            } catch (Throwable e) { return; }
        }
    }

    // ---- pictures for the AI ----

    private void maybeCopy() {
        long now = SystemClock.elapsedRealtime();
        AvcConfig c = cfg;
        if (copying || c == null || now - lastCopyAt < 120 || !host.wantsFrame()) return;
        if (!view.isShown() || view.getWidth() <= 0) return;
        lastCopyAt = now;
        int w = Math.min(c.width, 1280), h = Math.max(1, c.height * w / c.width);
        try {
            if (copyBmp == null || copyBmp.getWidth() != w || copyBmp.getHeight() != h) {
                copyBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
                copyBuf = ByteBuffer.allocateDirect(w * h * 4);
            }
            copying = true;
            final Bitmap bmp = copyBmp;
            PixelCopy.request(view, bmp, result -> {
                try {
                    if (result == PixelCopy.SUCCESS && !closed) {
                        copyBuf.clear();
                        bmp.copyPixelsToBuffer(copyBuf);
                        host.onUsbFrame(copyBuf, bmp.getWidth(), bmp.getHeight());
                    }
                } catch (Throwable e) { Log.w(TAG, "copy", e); }
                finally { copying = false; }
            }, copyHandler);
        } catch (Throwable e) { copying = false; Log.w(TAG, "pixelcopy", e); }
    }

    // ---- recording: the stream's own H.264 is written into an MP4, no re-encoding ----

    @Override public void startClip(ContentResolver resolver, ContentValues values, UsbCamera.Clip c) {
        synchronized (lock) {
            if (!live || cfg == null || clip != null) { c.failed("not ready"); return; }
            try {
                values.put(MediaStore.Video.Media.IS_PENDING, 1);
                Uri uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values);
                if (uri == null) { c.failed("could not create the file"); return; }
                ParcelFileDescriptor p = resolver.openFileDescriptor(uri, "rw");
                if (p == null) { c.failed("could not open the file"); return; }
                MediaMuxer m = new MediaMuxer(p.getFileDescriptor(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
                MediaFormat f = MediaFormat.createVideoFormat("video/avc", cfg.width, cfg.height);
                f.setByteBuffer("csd-0", ByteBuffer.wrap(AvcConfig.startCode(cfg.sps)));
                f.setByteBuffer("csd-1", ByteBuffer.wrap(AvcConfig.startCode(cfg.pps)));
                track = m.addTrack(f);
                muxer = m; pfd = p; clipUri = uri; clipResolver = resolver; clip = c;
                clipT0 = -1; muxing = false;
                // the file starts at the next full picture
            } catch (Throwable e) {
                Log.e(TAG, "start clip", e);
                muxer = null; pfd = null; clip = null;
                c.failed(String.valueOf(e.getMessage()));
            }
        }
    }

    @Override public void stopClip() { synchronized (lock) { finishClip(true); } }

    /** call with the lock held */
    private void record(byte[] annexB, long ms, boolean key) {
        if (muxer == null) return;
        try {
            if (!muxing) {
                if (!key) return;
                muxer.start();
                muxing = true;
                clipT0 = ms;
                UsbCamera.Clip c = clip;
                if (c != null) c.started();
            }
            MediaCodec.BufferInfo bi = new MediaCodec.BufferInfo();
            bi.set(0, annexB.length, Math.max(0, ms - clipT0) * 1000, key ? MediaCodec.BUFFER_FLAG_KEY_FRAME : 0);
            muxer.writeSampleData(track, ByteBuffer.wrap(annexB), bi);
        } catch (Throwable e) {
            Log.e(TAG, "write", e);
            finishClip(true, e.getMessage());
        }
    }

    private void finishClip(boolean report) { finishClip(report, null); }

    /** closes the file; with report, the clip's owner is told how it went */
    private void finishClip(boolean report, String problem) {
        if (muxer == null) return;
        MediaMuxer m = muxer; ParcelFileDescriptor p = pfd; Uri uri = clipUri; ContentResolver r = clipResolver; UsbCamera.Clip c = clip;
        boolean started = muxing;
        muxer = null; pfd = null; clip = null; muxing = false; clipUri = null;
        String why = problem;
        try { if (started) { m.stop(); } } catch (Throwable e) { why = why == null ? String.valueOf(e.getMessage()) : why; started = false; }
        try { m.release(); } catch (Throwable ignored) { }
        try { if (p != null) p.close(); } catch (Throwable ignored) { }
        try {
            if (started) {
                ContentValues v = new ContentValues();
                v.put(MediaStore.Video.Media.IS_PENDING, 0);
                r.update(uri, v, null, null);
            } else r.delete(uri, null, null);     // nothing was written: do not leave an empty file
        } catch (Throwable ignored) { }
        if (report && c != null) {
            if (started && why == null) c.saved(uri);
            else if (started) c.saved(uri);
            else c.failed(why == null ? "no video arrived" : why);
        }
    }

    @Override public void release() {
        closed = true;
        live = false;
        try { if (server != null) server.stop(); } catch (Throwable ignored) { }
        synchronized (lock) { finishClip(false); stopDecoder(); }
        try { if (copyThread != null) copyThread.quitSafely(); } catch (Throwable ignored) { }
    }
}

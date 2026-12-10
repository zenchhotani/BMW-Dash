package com.zen.bmwdash;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.hardware.usb.UsbDevice;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.util.Log;
import android.view.Surface;
import android.view.SurfaceHolder;
import android.view.SurfaceView;

import androidx.annotation.NonNull;

import com.herohan.uvcapp.CameraException;
import com.herohan.uvcapp.CameraHelper;
import com.herohan.uvcapp.ICameraHelper;
import com.herohan.uvcapp.VideoCapture;
import com.serenegiant.usb.IFrameCallback;
import com.serenegiant.usb.Size;
import com.serenegiant.usb.UVCCamera;

import java.nio.ByteBuffer;
import java.util.List;

/**
 * A plugged-in USB (UVC) camera as the picture source. Only created when the person turns it on in Setup.
 * It opens the camera at a modest size (1280x720 first, then smaller if the camera or cable cannot keep up),
 * hands every frame to the host, shows the picture on a surface and records clips. If anything goes wrong
 * or the cable is pulled, the host is told and the phone camera takes over again.
 */
final class UsbCamera implements PictureSource {
    private static final String TAG = "UsbCamera";

    interface Host {
        /** one frame as RGBX bytes; valid only during the call and called from a camera thread */
        void onUsbFrame(ByteBuffer rgbx, int width, int height);
        /** the first frame has arrived: this camera is now the picture source */
        void onUsbLive(int width, int height);
        /** the camera went away or could not be started */
        void onUsbLost(String why);
    }

    /** a clip being recorded */
    interface Clip {
        void started();
        void saved(Uri uri);
        void failed(String why);
    }

    /** picture sizes to try, in order; a camera that stalls at one is retried at the next */
    private static final int[][] STANDARD = {{1280, 720}, {960, 540}, {640, 480}};
    private static final int[][] SHARP = {{1920, 1080}, {1280, 720}, {960, 540}, {640, 480}};
    private final int[][] SIZES;

    private final Host host;
    private final SurfaceView view;
    private ICameraHelper helper;
    private Surface surface;
    private volatile boolean opened, live, closed, recording;
    private int attempt;
    private boolean announced, retrying;
    private final Handler main = new Handler(Looper.getMainLooper());
    /** a camera that opens but never sends a picture is retried smaller, then given up on */
    private final Runnable watch = () -> { if (!live && !closed) fail("USB camera gave no picture"); };
    private static final long WATCH_MS = 6000;
    private UsbDevice device;
    private int width, height;

    UsbCamera(SurfaceView view, Host host, boolean sharp) { this.view = view; this.host = host; SIZES = sharp ? SHARP : STANDARD; }

    @Override public void start() {
        view.getHolder().addCallback(new SurfaceHolder.Callback() {
            @Override public void surfaceCreated(@NonNull SurfaceHolder h) {
                surface = h.getSurface();
                if (opened && helper != null) helper.addSurface(surface, false);
            }
            @Override public void surfaceChanged(@NonNull SurfaceHolder h, int format, int w, int hh) { }
            @Override public void surfaceDestroyed(@NonNull SurfaceHolder h) {
                if (helper != null && surface != null) helper.removeSurface(surface);
                surface = null;
            }
        });
        helper = new CameraHelper();
        helper.setStateCallback(state);
    }

    @Override public boolean live() { return live && !closed; }

    private final ICameraHelper.StateCallback state = new ICameraHelper.StateCallback() {
        @Override public void onAttach(UsbDevice d) {
            if (closed || helper == null) return;
            Log.i(TAG, "attached " + d.getDeviceName());
            device = d;
            attempt = 0;
            announced = false;
            retrying = false;
            helper.selectDevice(d);
        }

        @Override public void onDeviceOpen(UsbDevice d, boolean first) {
            if (closed || helper == null) return;
            retrying = false;
            open();
        }

        @Override public void onCameraOpen(UsbDevice d) {
            if (closed || helper == null) return;
            opened = true;
            try {
                Size size = helper.getPreviewSize();
                width = size == null ? SIZES[Math.min(attempt, SIZES.length - 1)][0] : size.width;
                height = size == null ? SIZES[Math.min(attempt, SIZES.length - 1)][1] : size.height;
                helper.setFrameCallback(frames, UVCCamera.PIXEL_FORMAT_RGBX);
                helper.startPreview();
                if (surface != null) helper.addSurface(surface, false);
            } catch (Exception e) {
                Log.e(TAG, "start preview", e);
                fail("USB camera could not start: " + e.getMessage());
            }
        }

        @Override public void onCameraClose(UsbDevice d) {
            opened = false;
            if (helper != null && surface != null) helper.removeSurface(surface);
            if (!retrying) lose("USB camera stopped");
        }

        @Override public void onDeviceClose(UsbDevice d) { }

        @Override public void onDetach(UsbDevice d) {
            opened = false;
            lose("USB camera unplugged");
        }

        @Override public void onCancel(UsbDevice d) {
            // the person refused the USB permission: stay on the phone camera
            lose("USB camera permission was refused");
        }

        @Override public void onError(UsbDevice d, CameraException e) {
            Log.e(TAG, "camera error " + e.getCode(), e);
            fail("USB camera error " + e.getCode());
        }
    };

    /** opens the camera at the size for this attempt, or the nearest one it offers */
    private void open() {
        List<Size> sizes = helper.getSupportedSizeList();
        Size pick = null;
        if (sizes != null) {
            int wantW = SIZES[Math.min(attempt, SIZES.length - 1)][0], wantH = SIZES[Math.min(attempt, SIZES.length - 1)][1];
            long best = Long.MAX_VALUE;
            for (Size s : sizes) {
                // never bigger than asked: the phone has to judge every picture
                if (s.width > wantW || s.height > wantH) continue;
                long miss = (long) (wantW - s.width) * (wantW - s.width) + (long) (wantH - s.height) * (wantH - s.height);
                // the compressed (MJPEG) mode of a size needs far less cable than raw video
                if (s.type == UVCCamera.UVC_VS_FRAME_MJPEG) miss -= 1;
                if (miss < best) { best = miss; pick = s; }
            }
        }
        try {
            main.removeCallbacks(watch);
            main.postDelayed(watch, WATCH_MS);
            if (pick != null) helper.openCamera(pick); else helper.openCamera();
        } catch (Exception e) {
            Log.e(TAG, "open", e);
            fail("USB camera could not open: " + e.getMessage());
        }
    }

    /** a stalled camera is retried once or twice at a smaller size before giving up */
    private void fail(String why) {
        if (closed) return;
        boolean wasLive = live;
        if (!wasLive && attempt < SIZES.length - 1 && helper != null && device != null) {
            attempt++;
            retrying = true;
            Log.w(TAG, why + "; trying a smaller size");
            try {
                helper.closeCamera();
                helper.selectDevice(device);
                main.removeCallbacks(watch);
                main.postDelayed(watch, WATCH_MS);
                return;
            } catch (Exception e) { retrying = false; Log.e(TAG, "retry", e); }
        }
        lose(why);
    }

    private void lose(String why) {
        if (closed) return;
        boolean was = live;
        live = false;
        recording = false;
        // each cable pull or failure is announced once, however many callbacks it raises
        if (was || !announced) { announced = true; host.onUsbLost(why); }
    }

    private final IFrameCallback frames = new IFrameCallback() {
        @Override public void onFrame(ByteBuffer frame) {
            if (closed || width <= 0) return;
            if (!live) {
                live = true;
                announced = false;
                main.removeCallbacks(watch);
                host.onUsbLive(width, height);
            }
            host.onUsbFrame(frame, width, height);
        }
    };

    // ---- recording ----

    /** records a clip into the media store; the clip ends when {@link #stopClip()} is called */
    @Override public void startClip(ContentResolver resolver, ContentValues values, Clip clip) {
        if (helper == null || !live || recording) { clip.failed("not ready"); return; }
        try {
            helper.setVideoCaptureConfig(helper.getVideoCaptureConfig()
                    .setAudioCaptureEnable(false).setVideoFrameRate(30).setBitRate(6_000_000));
            VideoCapture.OutputFileOptions opts = new VideoCapture.OutputFileOptions.Builder(
                    resolver, MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values).build();
            recording = true;
            helper.startRecording(opts, new VideoCapture.OnVideoCaptureCallback() {
                @Override public void onStart() { clip.started(); }
                @Override public void onVideoSaved(@NonNull VideoCapture.OutputFileResults r) {
                    recording = false;
                    clip.saved(r.getSavedUri());
                }
                @Override public void onError(int code, @NonNull String message, Throwable cause) {
                    recording = false;
                    clip.failed(message + " (" + code + ")");
                }
            });
        } catch (Exception e) {
            recording = false;
            Log.e(TAG, "record", e);
            clip.failed(String.valueOf(e.getMessage()));
        }
    }

    @Override public void stopClip() {
        try { if (helper != null && helper.isRecording()) helper.stopRecording(); }
        catch (Exception e) { Log.w(TAG, "stop clip", e); }
    }

    @Override public void release() {
        closed = true;
        live = false;
        main.removeCallbacks(watch);
        try { stopClip(); } catch (Exception ignored) { }
        try { if (helper != null) helper.release(); } catch (Exception e) { Log.w(TAG, "release", e); }
        helper = null;
    }
}

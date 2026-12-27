package com.zen.bmwdash;

import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.Matrix;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CaptureRequest;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.MediaStore;
import android.util.Log;
import android.util.Size;
import android.util.SizeF;
import android.view.SurfaceView;

import androidx.camera.camera2.interop.Camera2CameraInfo;
import androidx.camera.camera2.interop.ExperimentalCamera2Interop;
import androidx.camera.core.Camera;
import androidx.camera.core.CameraSelector;
import androidx.camera.core.ImageAnalysis;
import androidx.camera.core.ImageProxy;
import androidx.camera.core.Preview;
import androidx.camera.core.UseCase;
import androidx.camera.core.resolutionselector.AspectRatioStrategy;
import androidx.camera.core.resolutionselector.ResolutionSelector;
import androidx.camera.core.resolutionselector.ResolutionStrategy;
import androidx.camera.lifecycle.ProcessCameraProvider;
import androidx.camera.video.FallbackStrategy;
import androidx.camera.video.MediaStoreOutputOptions;
import androidx.camera.video.Quality;
import androidx.camera.video.QualitySelector;
import androidx.camera.video.Recorder;
import androidx.camera.video.Recording;
import androidx.camera.video.VideoCapture;
import androidx.camera.video.VideoRecordEvent;
import androidx.camera.view.PreviewView;
import androidx.core.content.ContextCompat;
import androidx.lifecycle.LifecycleOwner;

import com.google.mediapipe.framework.image.BitmapImageBuilder;
import com.google.mediapipe.framework.image.MPImage;
import com.google.mediapipe.tasks.components.containers.Category;
import com.google.mediapipe.tasks.core.BaseOptions;
import com.google.mediapipe.tasks.core.Delegate;
import com.google.mediapipe.tasks.vision.core.RunningMode;
import com.google.mediapipe.tasks.vision.objectdetector.ObjectDetector;
import com.google.mediapipe.tasks.vision.objectdetector.ObjectDetectorResult;
import com.zen.bmwdash.core.FocusCheck;
import com.zen.bmwdash.core.RoadUserFilter;
import com.zen.bmwdash.core.Detection;
import com.zen.bmwdash.core.LaneDetector;
import com.zen.bmwdash.core.LaneState;
import com.zen.bmwdash.core.Pace;
import com.zen.bmwdash.core.LampFinder;
import com.zen.bmwdash.core.Taillights;
import com.zen.bmwdash.core.SignReader;
import com.zen.bmwdash.core.SignalColor;
import com.zen.bmwdash.core.SignalPicker;
import com.zen.bmwdash.core.SignalState;
import com.zen.bmwdash.core.Track;
import com.zen.bmwdash.core.ViewQuality;
import com.zen.bmwdash.core.Tracker;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Preview + on-device vision + loop recording. */
@ExperimentalCamera2Interop
final class CameraEngine {
    interface Listener {
        void onVision(List<Track> tracks, LaneState lane, int w, int h, int fps);
        void onRecording(boolean recording, long seconds, boolean locked);
        void onError(String message);
        void onScene(int light, float brightness, boolean blocked);
        void onSigns(List<SignReader.Sign> signs);
        /** ask first: is a picture of this lead car wanted? */
        boolean wantsCar(int id, int widthPx);
        void onCarPicture(int id, Bitmap crop, int widthPx);
        /** a close-up of the traffic light or stop sign being read; the listener owns the picture */
        void onFocus(Bitmap crop, String label, int color);
        /** the picture source changed: a USB camera is now live (with its picture size), or the phone camera is back */
        void onSource(boolean usb, int width, int height);
    }

    private static final String TAG = "CameraEngine", FOLDER = "Movies/BMWDash";
    private static final long SEGMENT_MS = 120_000;
    private static final Set<String> WANTED = new HashSet<>(Arrays.asList(
            "car", "truck", "bus", "motorcycle", "bicycle", "person", "traffic light", "stop sign",
            "dog", "cat", "horse", "cow", "sheep", "bear", "suitcase", "chair", "backpack", "bench"));

    private final Context ctx;
    private final Prefs prefs;
    private final Listener listener;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Tracker tracker = new Tracker();
    private final LaneDetector laneDetector = new LaneDetector();
    private final LaneState laneState = new LaneState();

    private ObjectDetector detector, cpu, gpu;
    /** the graphics chip is tried against the processor for the first looks, and the faster one kept */
    private final long[] spent = new long[2];
    private final int[] runs = new int[2], hits = new int[2];
    private volatile String engine = "CPU";
    private volatile int inferMs;
    private volatile double fixSpeed = Double.NaN, pathCurve;
    private Preview preview;
    private ImageAnalysis analysis;
    private VideoCapture<Recorder> video;
    private Recording recording;
    private volatile float focalOverLong = 0.65f;
    private volatile boolean enhance;
    private volatile int maxBoost;
    private Camera boundCamera;
    private float brightness = 128;
    private volatile double egoSpeed;
    private volatile int heat;
    private long lookedAt, stillSince = -1;
    private static final int[] LUT = new int[256];
    static { for (int i = 0; i < 256; i++) LUT[i] = (int) Math.round(255 * Math.pow(i / 255.0, 0.55)); }
    private boolean wantRecording, lockCurrent, closed, paused;
    private long frameCount, fpsStart;
    private List<Track> recent = new ArrayList<>();
    private final ViewQuality viewQuality = new ViewQuality();
    private final SignalState signalState = new SignalState();
    private final LampFinder lampFinder = new LampFinder();
    private final ExecutorService pixelPool = Executors.newSingleThreadExecutor();
    private volatile int cycleMs, gapMs;
    private volatile long lastCycleAt;
    private final SignalPicker signalPicker = new SignalPicker();
    private final SignReader signReader = new SignReader();
    private com.google.mlkit.vision.text.TextRecognizer reader;
    private volatile boolean reading;
    private long readAt;
    private int reads;
    private final android.util.SparseIntArray lampColors = new android.util.SparseIntArray();
    private int fps, fpsFrames;

    CameraEngine(Context c, Prefs p, Listener l) { ctx = c; prefs = p; listener = l; }

    // what is needed to put the phone camera back when a USB camera goes away
    private ProcessCameraProvider providerRef;
    private LifecycleOwner ownerRef;
    private PreviewView viewRef;
    private int rotationRef;
    private PictureSource usb;
    private volatile boolean usbLive, usbBusy;
    private boolean usbRecording;
    private long usbClipStart;
    private int usbFails;
    private float phoneFocal = 0.65f;

    void start(LifecycleOwner owner, PreviewView view, int rotation, SurfaceView usbView) {
        worker.execute(this::loadDetector);
        ownerRef = owner; viewRef = view; rotationRef = rotation;
        com.google.common.util.concurrent.ListenableFuture<ProcessCameraProvider> future = ProcessCameraProvider.getInstance(ctx);
        future.addListener(() -> {
            try {
                providerRef = future.get();
                bind(providerRef, owner, view, rotation);
            }
            catch (Exception e) { Log.e(TAG, "camera", e); listener.onError("Camera failed: " + e.getMessage()); }
            // only when the person turned it on, and only after the phone camera is running as the fallback
            if (prefs.metaCam() && usbView != null && providerRef != null) {
                try {
                    usb = new MetaCamera(usbView, rokidHost);
                    usb.start();
                } catch (Throwable e) { Log.e(TAG, "meta glasses camera", e); usb = null; listener.onError("Meta glasses camera could not start: " + e.getMessage()); }
            } else if (prefs.rokid() && usbView != null && providerRef != null) {
                try {
                    usb = new RokidCamera(usbView, rokidHost);
                    usb.start();
                } catch (Throwable e) { Log.e(TAG, "glasses camera", e); usb = null; listener.onError("Glasses stream could not start: " + e.getMessage()); }
            } else if (prefs.usbCamera() && usbView != null && providerRef != null) {
                try {
                    usb = new UsbCamera(usbView, usbHost, prefs.usbHd());
                    usb.start();
                } catch (Throwable e) { Log.e(TAG, "usb camera", e); usb = null; listener.onError("USB camera could not start: " + e.getMessage()); }
            }
        }, ContextCompat.getMainExecutor(ctx));
    }

    private String modelAsset = "detector.tflite";

    private boolean hasAsset(String name) {
        try (java.io.InputStream in = ctx.getAssets().open(name)) { return true; } catch (Exception e) { return false; }
    }

    private ObjectDetector make(Delegate where) {
        ObjectDetector.ObjectDetectorOptions o = ObjectDetector.ObjectDetectorOptions.builder()
                .setBaseOptions(BaseOptions.builder().setModelAssetPath(modelAsset).setDelegate(where).build())
                .setRunningMode(RunningMode.IMAGE).setMaxResults(25).setScoreThreshold(0.33f).build();
        return ObjectDetector.createFromOptions(ctx, o);
    }

    private void loadDetector() {
        if (detector != null) return;
        // the lighter model is a choice in Setup; if it is missing the usual one is used
        if (prefs.fastDetector() && hasAsset("detector_fast.tflite")) { modelAsset = "detector_fast.tflite"; engine = "CPU fast"; }
        try { gpu = make(Delegate.GPU); } catch (Throwable e) { Log.w(TAG, "graphics chip not available", e); gpu = null; }
        try {
            cpu = make(Delegate.CPU);
            detector = cpu;
        } catch (Exception e) {
            Log.e(TAG, "detector", e);
            if (gpu != null) { detector = gpu; engine = modelAsset.equals("detector.tflite") ? "GPU" : "GPU fast"; gpu = null; return; }
            main.post(() -> listener.onError("Car detection could not start: " + e.getMessage()));
        }
    }

    private android.util.Range<Integer> steadyFps;
    private boolean sharpEdges, quickNoise, fixedFocus;

    /** what this camera can do for a sharper road picture */
    private void probeCamera() {
        try {
            android.hardware.camera2.CameraManager cm = (android.hardware.camera2.CameraManager) ctx.getSystemService(Context.CAMERA_SERVICE);
            for (String id : cm.getCameraIdList()) {
                CameraCharacteristics cc = cm.getCameraCharacteristics(id);
                Integer face = cc.get(CameraCharacteristics.LENS_FACING);
                if (face == null || face != CameraCharacteristics.LENS_FACING_BACK) continue;
                android.util.Range<Integer>[] ranges = cc.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES);
                if (ranges != null) for (android.util.Range<Integer> r : ranges) if (r.getLower() == 30 && r.getUpper() == 30) steadyFps = r;
                int[] edges = cc.get(CameraCharacteristics.EDGE_AVAILABLE_EDGE_MODES);
                if (edges != null) for (int m : edges) if (m == CaptureRequest.EDGE_MODE_HIGH_QUALITY) sharpEdges = true;
                int[] noise = cc.get(CameraCharacteristics.NOISE_REDUCTION_AVAILABLE_NOISE_REDUCTION_MODES);
                if (noise != null) for (int m : noise) if (m == CaptureRequest.NOISE_REDUCTION_MODE_FAST) quickNoise = true;
                Float near = cc.get(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE);
                int[] af = cc.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES);
                boolean canOff = false;
                if (af != null) for (int m : af) if (m == CaptureRequest.CONTROL_AF_MODE_OFF) canOff = true;
                fixedFocus = near != null && near > 0 && canOff;
                break;
            }
        } catch (Exception e) { Log.w(TAG, "camera abilities unavailable", e); }
    }

    /**
     * A road picture is far away and fast: lock focus at infinity so the lens never hunts on glare, cap the
     * exposure at 1/30 s so night does not smear, and ask for crisp edges and light noise smoothing.
     */
    private <T> void sharp(androidx.camera.core.ExtendableBuilder<T> b) {
        if (!prefs.sharpCamera()) return;
        androidx.camera.camera2.interop.Camera2Interop.Extender<T> e = new androidx.camera.camera2.interop.Camera2Interop.Extender<>(b);
        if (steadyFps != null) e.setCaptureRequestOption(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, steadyFps);
        if (sharpEdges) e.setCaptureRequestOption(CaptureRequest.EDGE_MODE, CaptureRequest.EDGE_MODE_HIGH_QUALITY);
        if (quickNoise) e.setCaptureRequestOption(CaptureRequest.NOISE_REDUCTION_MODE, CaptureRequest.NOISE_REDUCTION_MODE_FAST);
        if (fixedFocus) {
            e.setCaptureRequestOption(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_OFF);
            e.setCaptureRequestOption(CaptureRequest.LENS_FOCUS_DISTANCE, 0f);
        }
    }

    private void bind(ProcessCameraProvider provider, LifecycleOwner owner, PreviewView view, int rotation) {
        ResolutionSelector wide = new ResolutionSelector.Builder()
                .setAspectRatioStrategy(AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY).build();
        ResolutionSelector small = new ResolutionSelector.Builder()
                .setAspectRatioStrategy(AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY)
                .setResolutionStrategy(new ResolutionStrategy(new Size(1280, 720),
                        ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER)).build();
        probeCamera();
        Preview.Builder pb = new Preview.Builder().setResolutionSelector(wide).setTargetRotation(rotation);
        sharp(pb);
        preview = pb.build();
        preview.setSurfaceProvider(view.getSurfaceProvider());
        ImageAnalysis.Builder ab = new ImageAnalysis.Builder().setResolutionSelector(small).setTargetRotation(rotation)
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888);
        sharp(ab);
        analysis = ab.build();
        analysis.setAnalyzer(worker, this::analyze);
        Recorder recorder = new Recorder.Builder().setQualitySelector(
                QualitySelector.from(Quality.FHD, FallbackStrategy.lowerQualityOrHigherThan(Quality.FHD))).build();
        VideoCapture.Builder<Recorder> vb = new VideoCapture.Builder<>(recorder);
        sharp(vb);
        video = vb.build();
        video.setTargetRotation(rotation);

        provider.unbindAll();
        Camera camera;
        try {
            camera = provider.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, new UseCase[]{preview, analysis, video});
        } catch (Exception e) {
            provider.unbindAll();
            video = null;
            camera = provider.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis);
            listener.onError("This camera cannot record and analyse together. Recording is off.");
        }
        boundCamera = camera;
        applyExposure();
        try {
            Camera2CameraInfo info = Camera2CameraInfo.from(camera.getCameraInfo());
            float[] f = info.getCameraCharacteristic(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS);
            SizeF s = info.getCameraCharacteristic(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE);
            if (f != null && f.length > 0 && s != null && s.getWidth() > 0)
                focalOverLong = phoneFocal = f[0] / Math.max(s.getWidth(), s.getHeight());
        } catch (Exception e) { Log.w(TAG, "focal length unavailable", e); }
        if (prefs.autoRecord()) { wantRecording = true; main.postDelayed(this::nextSegment, 1200); }
    }

    void setRotation(int rotation) {
        if (preview != null) preview.setTargetRotation(rotation);
        if (analysis != null) analysis.setTargetRotation(rotation);
        if (video != null) video.setTargetRotation(rotation);
    }

    /** our speed and the phone's thermal level decide how often to work */
    void pace(double speed, int thermal) { egoSpeed = speed; heat = thermal; }

    /** GPS speed (NaN when stale) and the curve we are driving, for judging what is in our path */
    void motion(double speed, double curvature) { fixSpeed = speed; pathCurve = curvature; }

    /** which chip runs detection and how long one look takes */
    String engine() { return engine + " " + inferMs + " ms  \u2022  look " + cycleMs + " ms, every " + gapMs + " ms"; }

    /** 0 keeping up, 1 slipping, 2 far behind; judged only while driving */
    int health() {
        long last = lastCycleAt;
        return com.zen.bmwdash.core.Load.health(gapMs, Pace.detectMs(heat, egoSpeed, 0, prefs.coolMode()),
                last <= 0 ? 0 : SystemClock.elapsedRealtime() - last, egoSpeed > 1);
    }

    /** focal length over upright frame width, as used for distances */
    float focal() { return tracker.focal; }

    /** Night mode: lift exposure a little and brighten what the AI and lane finder see. */
    void setNight(boolean on) {
        if (enhance == on) return;
        enhance = on;
        applyExposure();
    }
    private void applyExposure() {
        if (boundCamera == null) return;
        androidx.camera.core.ExposureState e = boundCamera.getCameraInfo().getExposureState();
        if (!e.isExposureCompensationSupported()) return;
        float step = e.getExposureCompensationStep().floatValue();
        int index = enhance && step > 0 ? Math.min(e.getExposureCompensationRange().getUpper(), Math.round(0.7f / step)) : 0;
        boundCamera.getCameraControl().setExposureCompensationIndex(index);
    }

    private static Bitmap brighten(Bitmap src) {
        Bitmap out = Bitmap.createBitmap(src.getWidth(), src.getHeight(), Bitmap.Config.ARGB_8888);
        android.graphics.Paint paint = new android.graphics.Paint();
        paint.setColorFilter(new android.graphics.ColorMatrixColorFilter(new float[]{
                1.6f, 0, 0, 0, 14, 0, 1.6f, 0, 0, 14, 0, 0, 1.6f, 0, 14, 0, 0, 0, 1, 0}));
        new android.graphics.Canvas(out).drawBitmap(src, 0, 0, paint);
        return out;
    }

    private final Bitmap[] carBuf = new Bitmap[2];
    private int carIdx;
    private long carAt;
    private final android.graphics.Paint carPaint = new android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG);

    /** a small, upright copy of the camera picture for the car screen, only while that screen is up */
    private void shareWithCar(ImageProxy image, long now) {
        carAt = now;
        Bitmap raw = null;
        try {
            raw = image.toBitmap();
            int deg = image.getImageInfo().getRotationDegrees();
            boolean turned = deg % 180 != 0;
            int rw = turned ? raw.getHeight() : raw.getWidth(), rh = turned ? raw.getWidth() : raw.getHeight();
            int tw = 640, th = Math.max(1, rh * tw / rw);
            carIdx = 1 - carIdx;
            Bitmap dst = carBuf[carIdx];
            if (dst == null || dst.getWidth() != tw || dst.getHeight() != th) dst = carBuf[carIdx] = Bitmap.createBitmap(tw, th, Bitmap.Config.ARGB_8888);
            Matrix m = new Matrix();
            m.postRotate(deg, raw.getWidth() / 2f, raw.getHeight() / 2f);
            m.postTranslate((rw - raw.getWidth()) / 2f, (rh - raw.getHeight()) / 2f);
            m.postScale(tw / (float) rw, tw / (float) rw);
            new android.graphics.Canvas(dst).drawBitmap(raw, m, carPaint);
            CarBridge.frame = dst; CarBridge.frameAt = now;
        } catch (Exception e) {
            Log.w(TAG, "car picture", e);
        } finally {
            if (raw != null) raw.recycle();
        }
    }

    private void analyze(ImageProxy image) {
        Bitmap frame = null;
        try {
            if (detector == null || usbLive) return;
            long now = SystemClock.elapsedRealtime();
            if (CarBridge.shown && now - carAt >= 80) shareWithCar(image, now);
            double speed = egoSpeed;
            if (!due(now, speed)) return;
            Bitmap raw = image.toBitmap();
            int deg = image.getImageInfo().getRotationDegrees();
            if (deg != 0) {
                Matrix m = new Matrix(); m.postRotate(deg);
                frame = Bitmap.createBitmap(raw, 0, 0, raw.getWidth(), raw.getHeight(), m, true);
            } else frame = raw;
            process(frame, now, speed, null);
        } catch (Exception e) {
            Log.e(TAG, "analyze", e);
        } finally {
            image.close();
        }
    }

    /** is it time for another look? pacing follows our speed and the phone's heat */
    private boolean due(long now, double speed) {
        if (speed > 1) stillSince = -1; else if (stillSince < 0) stillSince = now;
        if (now - lookedAt < Pace.detectMs(heat, speed, stillSince < 0 ? 0 : now - stillSince, prefs.coolMode())) return false;
        lookedAt = now;
        if (lastCycleAt > 0) gapMs = (int) ((gapMs * 3 + (now - lastCycleAt)) / 4);
        lastCycleAt = now;
        return true;
    }

    /** judges one upright picture, whichever camera it came from */
    private void process(Bitmap frame, long now, double speed, Bitmap hi) throws Exception {
        {
            int w = frame.getWidth(), h = frame.getHeight();
            // standing still, far-off lights and signs are read from the sharper full-size picture when there is one
            final Bitmap sharp = hi != null && speed < 1 ? hi : frame;
            final int sw = sharp.getWidth(), sh = sharp.getHeight();
            long t = SystemClock.elapsedRealtime();
            float horizon = prefs.horizon(), center = prefs.center(), hood = prefs.hood();

            // the pixel work and the lane search run beside the AI instead of after it
            final Bitmap whole = frame;
            final boolean dark = enhance;
            List<float[]> blocked = new ArrayList<>();
            for (Track k : recent)
                if (k.isVehicle() || k.label.equals("person") && k.confirmed) blocked.add(new float[]{k.left, k.top, k.right, k.bottom - 0.01f});
            laneDetector.ignore = blocked;
            java.util.concurrent.Future<Pixels> side = pixelPool.submit(() -> pixels(whole, dark, horizon, hood, center));

            Bitmap seen = dark ? brighten(frame) : frame;
            // take turns: whole frame and road zoom most often, then overhead signals and roadside signs
            List<Detection> dets = new ArrayList<>();
            boolean near = false;
            for (Track k : recent)
                if (k.isVehicle() && k.right - k.left > Tracker.NEAR_WIDTH && k.cx() > 0.2f && k.cx() < 0.8f) { near = true; break; }
            int pass = Pace.pass(frameCount++, speed, near);
            if (pass == 0) detect(seen, 0, 0, w, h, w, h, dets);
            else {
                int cw = pass == 4 ? w * 17 / 50 : w / 2, ch = pass == 4 ? h * 17 / 50 : h / 2;
                int cx = pass == 3 ? w - cw : clamp(Math.round(center * w) - cw / 2, 0, w - cw);
                int top = Math.round(horizon * h) - (pass == 2 ? ch * 9 / 10 : ch * 3 / 5);
                if (pass == 1 || pass == 4) top = Math.round(horizon * h) - ch * 2 / 5;
                int cy = clamp(top, 0, h - ch);
                Bitmap crop = Bitmap.createBitmap(seen, cx, cy, cw, ch);
                detect(crop, cx, cy, cw, ch, w, h, dets);
                crop.recycle();
            }
            long tDetected = SystemClock.elapsedRealtime();
            Pixels pp = side.get();
            int lw = pp.lw, lh = pp.lh;
            int[] px = pp.px, gray = pp.gray;
            tracker.horizon = horizon; tracker.center = center; tracker.cameraHeight = prefs.cameraHeight();
            tracker.aspect = h / (float) w;
            tracker.focal = focalOverLong * Math.max(w, h) / w;
            tracker.ego = fixSpeed; tracker.curvature = pathCurve;
            tracker.headWorn = usbLive && (usb instanceof RokidCamera || usb instanceof MetaCamera);

            // people and animals must look right and not be a patch of glare
            boolean dim = dark || brightness < 90;
            // they are still shown, as before; a doubtful one only never raises a warning
            for (Detection d : dets)
                if (RoadUserFilter.strict(d.label) && (!RoadUserFilter.plausible(d, horizon, h / (float) w, dim)
                        || RoadUserFilter.glare(px, lw, lh, d))) d.doubtful = true;
            tracker.poor = dim;
            // at night a car ahead is often only two red lamps: add those the model missed
            if (brightness < 70) {
                for (Detection lamp : Taillights.find(px, lw, lh, horizon, hood, h / (float) w)) {
                    boolean known = false;
                    for (Detection d : dets) if (Tracker.iou(d.left, d.top, d.right, d.bottom, lamp.left, lamp.top, lamp.right, lamp.bottom) > 0.2f) known = true;
                    if (!known) dets.add(lamp);
                }
            }

            laneState.horizon = horizon; laneState.aspect = h / (float) w; laneState.cameraHeight = prefs.cameraHeight();
            laneState.update(pp.res, t, center, hood);
            List<Track> tracks = tracker.update(dets, t, laneState);
            recent = tracks;

            brightness += 0.05f * (pp.mean - brightness);

            final boolean unclear = viewQuality.update(gray, lw, lh, pp.mean, hood, t);

            Track ahead = null;
            for (Track k : tracks) if (k.lead) ahead = k;
            // only the one light judged to be ours is read, on every look: the lamp is read from the
            // last place the model saw it, and the lamp finder watches the pixels in between
            Track ours = signalPicker.pick(tracks, center, horizon, w);
            int read = SignalColor.NONE;
            if (ours != null) {
                long age = t - ours.lastSeen;
                if (age <= 1200) {
                    float pad = age == 0 ? 0f : 0.25f;
                    float bwf = ours.right - ours.left, bhf = ours.bottom - ours.top;
                    int x = clamp((int) ((ours.left - bwf * pad) * sw), 0, sw - 2), y = clamp((int) ((ours.top - bhf * pad) * sh), 0, sh - 2);
                    int bw = clamp((int) (bwf * (1 + 2 * pad) * sw), 1, sw - x), bh = clamp((int) (bhf * (1 + 2 * pad) * sh), 1, sh - y);
                    int[] lp = new int[bw * bh];
                    // the untouched frame: night brightening would wash the lamp colour out
                    sharp.getPixels(lp, 0, bw, x, y, bw, bh);
                    read = SignalColor.classify(lp, bw, bh);
                    if (age == 0 || read != SignalColor.NONE) lampColors.put(ours.id, read);
                }
                ours.signal = lampColors.get(ours.id);
            }
            if (lampColors.size() > 200) lampColors.clear();
            List<float[]> road = new ArrayList<>();
            for (Track k : tracks) if (k.isVehicle() || k.label.equals("person") && k.confirmed) road.add(new float[]{k.left, k.top, k.right, k.bottom});
            LampFinder.Lamp lamp = lampFinder.find(px, lw, lh, horizon, center, road);
            if (lamp != null && lamp.confirmed) {
                boolean inOurs = ours != null && lamp.cx >= ours.left - 0.02f && lamp.cx <= ours.right + 0.02f
                        && lamp.cy >= ours.top - 0.02f && lamp.cy <= ours.bottom + 0.02f;
                if (ours == null || inOurs || read == SignalColor.NONE) read = lamp.color;
            }
            int light = signalState.update(read, t, speed);
            if (!reading && t - readAt >= Pace.signMs(heat, speed, prefs.coolMode())) readSigns(sharp, horizon, t);
            if (t - focusAt >= 250) focusPicture(sharp, tracks, ours, light, t);
            if (ahead != null && ahead.hits >= 5) {
                float bw = ahead.right - ahead.left, bh = ahead.bottom - ahead.top;
                int x = clamp((int) ((ahead.left - bw * 0.08f) * w), 0, w - 2), y = clamp((int) ((ahead.top - bh * 0.08f) * h), 0, h - 2);
                int pw = clamp((int) (bw * 1.16f * w), 1, w - x), ph = clamp((int) (bh * 1.16f * h), 1, h - y);
                int carPx = (int) (bw * w);
                if (listener.wantsCar(ahead.id, carPx)) {
                    Bitmap cut = Bitmap.createBitmap(seen, x, y, pw, ph).copy(Bitmap.Config.ARGB_8888, false);
                    final int id = ahead.id;
                    main.post(() -> { if (!closed) listener.onCarPicture(id, cut, carPx); });
                }
            }

            cycleMs = (int) ((cycleMs * 3 + (SystemClock.elapsedRealtime() - now)) / 4);
            fpsFrames++;
            if (t - fpsStart >= 1000) { fps = (int) Math.round(fpsFrames * 1000.0 / (t - fpsStart)); fpsFrames = 0; fpsStart = t; }
            final int fw = w, fh = h, rate = fps, signalNow = light;
            // the lane state is written on this thread; give the screen its own copy
            final LaneState laneNow = laneState.snapshot();
            final float bright = brightness;
            main.post(() -> { if (!closed) { listener.onScene(signalNow, bright, unclear); listener.onVision(tracks, laneNow, fw, fh, rate); } });
        }
    }

    /** the small copy of the frame: colours, brightness, grey for lane finding, and the lanes themselves */
    private static final class Pixels {
        int lw, lh;
        int[] px, gray;
        float mean;
        LaneDetector.Result res;
    }

    private Pixels pixels(Bitmap frame, boolean dark, float horizon, float hood, float center) {
        int w = frame.getWidth(), h = frame.getHeight();
        Pixels out = new Pixels();
        out.lw = w >= h ? 480 : 270; out.lh = Math.max(1, out.lw * h / w);
        Bitmap tiny = Bitmap.createScaledBitmap(frame, out.lw, out.lh, true);
        out.px = new int[out.lw * out.lh];
        tiny.getPixels(out.px, 0, out.lw, 0, 0, out.lw, out.lh);
        if (tiny != frame) tiny.recycle();
        out.gray = new int[out.px.length];
        boolean[] yellow = new boolean[out.px.length];
        long sum = 0;
        for (int i = 0; i < out.px.length; i++) {
            int r = (out.px[i] >> 16) & 255, g = (out.px[i] >> 8) & 255, b = out.px[i] & 255;
            int lum = (r * 77 + g * 150 + b * 29) >> 8;
            sum += lum;
            out.gray[i] = dark ? LUT[lum] : lum;
            // by proportion, so yellow paint still counts in shade
            yellow[i] = r > 65 && g > 50 && (r - b) * 4 > r && g - b > 15 && r >= g - 10 && (r - g) * 5 < r * 2;
        }
        out.mean = sum / (float) out.px.length;
        out.res = laneDetector.detect(out.gray, yellow, out.lw, out.lh, horizon, hood, center);
        return out;
    }

    private long focusAt;
    private int focusId = -1;
    private float focusX, focusY, focusH;

    /** a small enlarged picture of the light we follow, or else of the nearest stop sign, for the screen */
    private void focusPicture(Bitmap frame, List<Track> tracks, Track ours, int light, long t) {
        Track target = null;
        boolean lamp = false;
        if (ours != null && t - ours.lastSeen <= 1200) { target = ours; lamp = true; }
        else for (Track k : tracks) {
            if (!k.label.equals("stop sign") || t - k.lastSeen > 1200) continue;
            if (target == null || (k.right - k.left) * (k.bottom - k.top) > (target.right - target.left) * (target.bottom - target.top)) target = k;
        }
        // a light with no colour read yet is probably a sign or a lamp post: nothing worth enlarging
        if (target == null || (lamp && light == SignalColor.NONE)) return;
        int w = frame.getWidth(), h = frame.getHeight();
        // the window follows the light calmly: small jitters are smoothed, a real move is followed quickly
        float tcx = (target.left + target.right) / 2f * w, tcy = (target.top + target.bottom) / 2f * h;
        float bwp = (target.right - target.left) * w, bhp = (target.bottom - target.top) * h;
        float wantH = lamp ? Math.max(bhp * 1.6f, bwp * 1.6f * 4f / 3f) : Math.max(bwp, bhp) * 1.4f;
        wantH = Math.max(wantH, 64f);
        float aspect = lamp ? 0.75f : 1f;
        if (target.id != focusId || t - focusAt > 1500) { focusX = tcx; focusY = tcy; focusH = wantH; }
        else {
            float off = (float) Math.hypot(tcx - focusX, tcy - focusY) / Math.max(40f, focusH);
            float a = Math.max(0.3f, Math.min(1f, 0.3f + 0.7f * off));
            focusX += a * (tcx - focusX); focusY += a * (tcy - focusY);
            // grows quickly so the light is never cut off, shrinks slowly so the picture does not pump
            focusH += (wantH > focusH ? 0.5f : 0.12f) * (wantH - focusH);
        }
        focusId = target.id;
        int bh = Math.min(h, Math.round(focusH)), bw = Math.min(w, Math.round(focusH * aspect));
        int x = clamp(Math.round(focusX - bw / 2f), 0, w - bw);
        int y = clamp(Math.round(focusY - bh / 2f), 0, h - bh);
        try {
            Bitmap cut = Bitmap.createBitmap(frame, x, y, bw, bh);
            float scale = 150f / Math.max(bw, bh);
            Bitmap big = Bitmap.createScaledBitmap(cut, Math.max(1, Math.round(bw * scale)), Math.max(1, Math.round(bh * scale)), true);
            if (big != cut) cut.recycle();
            int[] px = new int[big.getWidth() * big.getHeight()];
            big.getPixels(px, 0, big.getWidth(), 0, 0, big.getWidth(), big.getHeight());
            // no empty darkness, no street-lamp glare called a stop sign
            if (!FocusCheck.worthShowing(!lamp, px)) { big.recycle(); return; }
            final String label = !lamp ? "STOP SIGN" : light == SignalColor.RED ? "RED" : light == SignalColor.YELLOW ? "YELLOW"
                    : light == SignalColor.GREEN ? "GREEN" : "LIGHT";
            final int color = !lamp ? 0xFFFF4D4D : light == SignalColor.RED ? 0xFFFF4D4D : light == SignalColor.YELLOW ? 0xFFFFC53D
                    : light == SignalColor.GREEN ? 0xFF3DDC84 : 0xFFFFFFFF;
            focusAt = t;
            main.post(() -> { if (closed) big.recycle(); else listener.onFocus(big, label, color); });
        } catch (RuntimeException e) { Log.w(TAG, "focus", e); }
    }

    /** Reads sign text from one side of the upper road view; the sides take turns. */
    private void readSigns(Bitmap frame, float horizon, long t) {
        readAt = t; reading = true;
        int w = frame.getWidth(), h = frame.getHeight();
        boolean right = reads++ % 3 != 2;
        int cw = w / 2, x = right ? w - cw : w / 5;
        int y = clamp((int) ((horizon - .33f) * h), 0, h - 2), ch = clamp((int) (.45f * h), 1, h - y);
        Bitmap cut = Bitmap.createBitmap(frame, x, y, cw, ch);
        // enlarging helps the recogniser with small, distant lettering
        Bitmap big = Bitmap.createScaledBitmap(cut, cw * 2, ch * 2, true);
        if (cut != big && cut != frame) cut.recycle();
        try {
            if (reader == null) reader = com.google.mlkit.vision.text.TextRecognition.getClient(
                    com.google.mlkit.vision.text.latin.TextRecognizerOptions.DEFAULT_OPTIONS);
            reader.process(com.google.mlkit.vision.common.InputImage.fromBitmap(big, 0)).addOnCompleteListener(task -> {
                reading = false;
                big.recycle();
                if (closed || !task.isSuccessful()) return;
                List<SignReader.Line> lines = new ArrayList<>();
                for (com.google.mlkit.vision.text.Text.TextBlock b : task.getResult().getTextBlocks())
                    for (com.google.mlkit.vision.text.Text.Line l : b.getLines()) {
                        android.graphics.Rect r = l.getBoundingBox();
                        if (r != null) lines.add(new SignReader.Line(l.getText(), r.left, r.top, r.right, r.bottom));
                    }
                List<SignReader.Sign> signs = signReader.read(lines, SystemClock.elapsedRealtime());
                if (!signs.isEmpty()) listener.onSigns(signs);
            });
        } catch (RuntimeException e) { reading = false; Log.w(TAG, "signs", e); }
    }

    private void detect(Bitmap b, int ox, int oy, int cw, int ch, int w, int h, List<Detection> out) {
        MPImage img = new BitmapImageBuilder(b).build();
        // trial: the first 40 looks alternate between graphics chip and processor
        int trial = runs[0] + runs[1];
        boolean onGpu = gpu != null && trial < 40 && trial % 2 == 0;
        ObjectDetector use = onGpu ? gpu : detector;
        long t0 = SystemClock.elapsedRealtime();
        ObjectDetectorResult result;
        try { result = use.detect(img); }
        catch (RuntimeException e) {
            if (!onGpu) throw e;
            Log.w(TAG, "graphics chip failed, staying on the processor", e);
            try { gpu.close(); } catch (Exception ignored) { }
            gpu = null;
            result = detector.detect(img);
            onGpu = false;
        }
        long ms = SystemClock.elapsedRealtime() - t0;
        inferMs = (int) (inferMs == 0 ? ms : (inferMs * 3 + ms) / 4);
        if (gpu != null && trial < 40) {
            int k = onGpu ? 1 : 0;
            // the first look on each warms up and is not counted
            if (runs[k] > 0) spent[k] += ms;
            runs[k]++; hits[k] += result.detections().size();
            if (runs[0] + runs[1] == 40) {
                // the chip must be clearly faster and find as much
                boolean better = spent[1] * 10 < spent[0] * 8 && hits[1] * 10 >= hits[0] * 8;
                if (better) { detector = gpu; engine = modelAsset.equals("detector.tflite") ? "GPU" : "GPU fast"; try { cpu.close(); } catch (Exception ignored) { } cpu = null; }
                else { try { gpu.close(); } catch (Exception ignored) { } gpu = null; }
            }
        }
        for (com.google.mediapipe.tasks.components.containers.Detection d : result.detections()) {
            if (d.categories().isEmpty()) continue;
            Category c = d.categories().get(0);
            if (!WANTED.contains(c.categoryName())) continue;
            android.graphics.RectF r = d.boundingBox();
            float l = (ox + r.left) / w, t = (oy + r.top) / h, rr = (ox + r.right) / w, bb = (oy + r.bottom) / h;
            // ignore our own bonnet and boxes cut off by the zoom window
            if (t > prefs.hood() - 0.03f || (rr - l > 0.85f && bb > prefs.hood())) continue;
            if (cw < w && (r.left <= 2 || r.right >= cw - 2)) continue;
            // the far window is small: a box touching its top or bottom is only part of something
            if (cw * 5 < w * 2 && (r.top <= 2 || r.bottom >= ch - 2)) continue;
            out.add(new Detection(c.categoryName(), c.score(), l, t, rr, bb));
        }
    }

    private static int clamp(int v, int lo, int hi) { return Math.max(lo, Math.min(hi, v)); }

    // ---- loop recording ----

    void toggleRecording() {
        wantRecording = recording == null && !usbRecording;
        if (wantRecording) nextSegment(); else stopSegment();
    }
    /** Protects the current clip from being overwritten. */
    private volatile String clipName = "";
    /** the file name of the clip being recorded now, empty when not recording */
    String currentClip() { return recording == null && !usbRecording ? "" : (lockCurrent ? "LOCK_" : "") + clipName; }
    boolean lockClip() { if (recording == null && !usbRecording) return false; lockCurrent = true; return true; }

    private void nextSegment() {
        if (!wantRecording || recording != null || usbRecording || closed || paused) return;
        if (usbLive) { nextUsbSegment(); return; }
        if (video == null) return;
        worker.execute(this::prune);
        String name = "DASH_" + new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date());
        clipName = name;
        ContentValues v = new ContentValues();
        v.put(MediaStore.Video.Media.DISPLAY_NAME, name);
        v.put(MediaStore.Video.Media.MIME_TYPE, "video/mp4");
        v.put(MediaStore.Video.Media.RELATIVE_PATH, FOLDER);
        MediaStoreOutputOptions opts = new MediaStoreOutputOptions.Builder(ctx.getContentResolver(),
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI).setContentValues(v).build();
        try {
            final Recording[] mine = new Recording[1];
            mine[0] = video.getOutput().prepareRecording(ctx, opts).start(ContextCompat.getMainExecutor(ctx), e -> {
                if (e instanceof VideoRecordEvent.Status) {
                    long ms = e.getRecordingStats().getRecordedDurationNanos() / 1_000_000;
                    listener.onRecording(true, ms / 1000, lockCurrent);
                    if (ms >= SEGMENT_MS && recording == mine[0]) stopSegment();
                } else if (e instanceof VideoRecordEvent.Finalize) {
                    VideoRecordEvent.Finalize f = (VideoRecordEvent.Finalize) e;
                    Uri uri = f.getOutputResults().getOutputUri();
                    if (lockCurrent) rename(uri, "LOCK_" + name);
                    lockCurrent = false;
                    if (recording == mine[0]) recording = null;
                    listener.onRecording(false, 0, false);
                    int err = f.getError();
                    if (err == VideoRecordEvent.Finalize.ERROR_INSUFFICIENT_STORAGE) {
                        wantRecording = false; listener.onError("Storage is full. Recording stopped.");
                    } else if (wantRecording && !closed) main.postDelayed(this::nextSegment, err == 0 ? 150 : 3000);
                }
            });
            recording = mine[0];
        } catch (Exception ex) {
            Log.e(TAG, "record", ex);
            listener.onError("Recording failed: " + ex.getMessage());
        }
    }

    private void stopSegment() {
        if (recording != null) recording.stop();
        if (usbRecording && usb != null) usb.stopClip();
    }
    void pause() { paused = true; stopSegment(); }
    void resume() { paused = false; if (wantRecording) main.postDelayed(this::nextSegment, 1200); }

    private void rename(Uri uri, String name) {
        try {
            ContentValues v = new ContentValues();
            v.put(MediaStore.Video.Media.DISPLAY_NAME, name + ".mp4");
            ctx.getContentResolver().update(uri, v, null, null);
        } catch (Exception e) { Log.w(TAG, "lock", e); }
    }

    /** Deletes the oldest unlocked clips once the loop budget is exceeded. */
    private void prune() {
        String[] cols = {MediaStore.Video.Media._ID, MediaStore.Video.Media.DISPLAY_NAME, MediaStore.Video.Media.SIZE};
        try (Cursor c = ctx.getContentResolver().query(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, cols,
                MediaStore.Video.Media.RELATIVE_PATH + " LIKE ?", new String[]{FOLDER + "%"},
                MediaStore.Video.Media.DATE_ADDED + " ASC")) {
            if (c == null) return;
            long total = 0;
            List<long[]> old = new ArrayList<>();
            while (c.moveToNext()) {
                String n = c.getString(1);
                if (n == null || !n.startsWith("DASH_")) continue;
                total += c.getLong(2);
                old.add(new long[]{c.getLong(0), c.getLong(2)});
            }
            long limit = prefs.storageGb() * 1_000_000_000L;
            for (long[] o : old) {
                if (total <= limit) break;
                ctx.getContentResolver().delete(ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, o[0]), null, null);
                total -= o[1];
            }
        } catch (Exception e) { Log.w(TAG, "prune", e); }
    }

    // ---- USB camera ----

    private final UsbCamera.Host usbHost = new UsbCamera.Host() {
        @Override public void onUsbFrame(java.nio.ByteBuffer rgbx, int w, int h) { offerUsb(rgbx, w, h); }
        @Override public void onUsbLive(int w, int h) { main.post(() -> usbLiveNow(w, h)); }
        @Override public void onUsbLost(String why) { main.post(() -> usbLostNow(why)); }
    };

    private final RokidCamera.Host rokidHost = new RokidCamera.Host() {
        @Override public void onUsbFrame(java.nio.ByteBuffer rgbx, int w, int h) { offerUsb(rgbx, w, h); }
        @Override public void onUsbLive(int w, int h) { main.post(() -> usbLiveNow(w, h)); }
        @Override public void onUsbLost(String why) { main.post(() -> usbLostNow(why)); }
        @Override public void onNote(String text) { main.post(() -> listener.onError(text)); }
        @Override public boolean wantsFrame() { return usbLive && !usbBusy && !closed && detector != null; }
    };

    /** a frame from the USB camera: judged only when it is time for a look and the last look is done */
    private void offerUsb(java.nio.ByteBuffer buf, int w, int h) {
        if (!usbLive || closed || detector == null || usbBusy || buf == null || buf.capacity() < w * h * 4) return;
        long now = SystemClock.elapsedRealtime();
        double speed = egoSpeed;
        if (!due(now, speed)) return;
        final Bitmap bmp, full;
        try {
            Bitmap whole = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            buf.rewind();
            whole.copyPixelsFromBuffer(buf);
            whole.setHasAlpha(false);
            if (w > 1280) {
                // the AI works on the same 1280-wide picture as ever; the full-size one is kept only while we stand still
                bmp = Bitmap.createScaledBitmap(whole, 1280, Math.max(1, h * 1280 / w), true);
                if (speed < 1) full = whole; else { full = null; whole.recycle(); }
            } else { bmp = whole; full = null; }
        } catch (Throwable e) { Log.w(TAG, "usb frame", e); return; }
        usbBusy = true;
        worker.execute(() -> {
            try { process(bmp, now, speed, full); }
            catch (Exception e) { Log.e(TAG, "usb analyze", e); }
            finally { usbBusy = false; }
        });
    }

    /** the first picture arrived: the USB camera takes over and the phone camera is released */
    private void usbLiveNow(int w, int h) {
        if (closed || usb == null || usbLive) return;
        stopSegment();
        if (providerRef != null) {
            try { providerRef.unbindAll(); } catch (Exception e) { Log.w(TAG, "unbind", e); }
        }
        boundCamera = null; analysis = null; video = null; preview = null; recording = null;
        usbFails = 0;
        focalOverLong = 0.55f;
        usbLive = true;
        // the picture the screen and the AI use is never wider than 1280, however sharp the camera runs
        listener.onSource(true, Math.min(w, 1280), w > 1280 ? Math.max(1, h * 1280 / w) : h);
        if (wantRecording) main.postDelayed(this::nextSegment, 800);
    }

    /** the USB camera is gone or never worked: the phone camera comes back, and recording carries on if it was on */
    private void usbLostNow(String why) {
        if (closed) return;
        boolean was = usbLive;
        usbLive = false;
        if (usbRecording) { usbRecording = false; main.removeCallbacks(usbTick); listener.onRecording(false, 0, false); }
        focalOverLong = phoneFocal;
        if (was) {
            listener.onSource(false, 0, 0);
            boolean wasRecording = wantRecording;
            try { if (providerRef != null) bind(providerRef, ownerRef, viewRef, rotationRef); }
            catch (Exception e) { Log.e(TAG, "rebind", e); listener.onError("The phone camera could not restart: " + e.getMessage()); }
            // bind() starts recording by itself when auto-record is on; keep what the person had chosen
            wantRecording = wasRecording;
            if (wasRecording) main.postDelayed(this::nextSegment, 1200);
        }
        listener.onError(why + (was ? ". Back on the phone camera." : ". Using the phone camera."));
    }

    private final Runnable usbTick = new Runnable() {
        @Override public void run() {
            if (!usbRecording || closed) return;
            long ms = SystemClock.elapsedRealtime() - usbClipStart;
            listener.onRecording(true, ms / 1000, lockCurrent);
            if (ms >= SEGMENT_MS) { stopSegment(); return; }
            main.postDelayed(this, 1000);
        }
    };

    private void nextUsbSegment() {
        if (usb == null || !usb.live()) return;
        worker.execute(this::prune);
        final String name = "DASH_" + new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date());
        clipName = name;
        ContentValues v = new ContentValues();
        v.put(MediaStore.Video.Media.DISPLAY_NAME, name);
        v.put(MediaStore.Video.Media.MIME_TYPE, "video/mp4");
        v.put(MediaStore.Video.Media.RELATIVE_PATH, FOLDER);
        // claimed now so that two callers cannot both start a clip
        usbRecording = true;
        usb.startClip(ctx.getContentResolver(), v, new UsbCamera.Clip() {
            @Override public void started() {
                main.post(() -> {
                    usbFails = 0;
                    usbClipStart = SystemClock.elapsedRealtime();
                    main.removeCallbacks(usbTick);
                    main.post(usbTick);
                });
            }
            @Override public void saved(Uri uri) { main.post(() -> usbClipDone(uri, name, null)); }
            @Override public void failed(String why) { main.post(() -> usbClipDone(null, name, why)); }
        });
    }

    private void usbClipDone(Uri uri, String name, String why) {
        main.removeCallbacks(usbTick);
        usbRecording = false;
        if (uri != null && lockCurrent) rename(uri, "LOCK_" + name);
        lockCurrent = false;
        listener.onRecording(false, 0, false);
        // say so on the first failure and then now and again; a silent dash cam is the worst case
        if (why != null && (usbFails++ % 5 == 0)) listener.onError("USB camera is not recording: " + why);
        if (wantRecording && !closed) main.postDelayed(this::nextSegment, why == null ? 150 : 3000);
    }

    void close() {
        usbLive = false;
        if (usb != null) { usb.release(); usb = null; }
        closed = true; wantRecording = false; stopSegment();
        if (analysis != null) analysis.clearAnalyzer();
        worker.execute(() -> {
            if (gpu != null && gpu != detector) gpu.close();
            if (cpu != null && cpu != detector) cpu.close();
            if (detector != null) detector.close();
            detector = gpu = cpu = null;
        });
        worker.shutdown();
        pixelPool.shutdown();
    }
}

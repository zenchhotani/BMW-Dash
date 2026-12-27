package com.zen.bmwdash;

import android.Manifest;
import android.animation.ObjectAnimator;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.media.AudioManager;
import android.media.ToneGenerator;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.speech.tts.TextToSpeech;
import android.text.InputType;
import android.view.Gravity;
import android.view.Surface;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.OptIn;
import androidx.camera.camera2.interop.ExperimentalCamera2Interop;
import androidx.camera.view.PreviewView;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;
import androidx.activity.ComponentActivity;
import androidx.activity.OnBackPressedCallback;

import com.zen.bmwdash.core.Advisor;
import com.zen.bmwdash.core.Conditions;
import com.zen.bmwdash.core.Geo;
import com.zen.bmwdash.core.LaneState;
import com.zen.bmwdash.core.Pace;
import com.zen.bmwdash.core.SignReader;
import com.zen.bmwdash.core.Load;
import com.zen.bmwdash.core.EventLog;
import com.zen.bmwdash.core.LaneHealth;
import com.zen.bmwdash.core.PathGuess;
import com.zen.bmwdash.core.Predictor;
import com.zen.bmwdash.core.Risk;
import com.zen.bmwdash.core.Shockwave;
import com.zen.bmwdash.core.Safety;
import android.graphics.Bitmap;
import android.os.VibrationEffect;
import android.os.Vibrator;
import java.util.HashSet;
import java.util.Set;
import com.zen.bmwdash.core.Track;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

@OptIn(markerClass = ExperimentalCamera2Interop.class)
public class MainActivity extends ComponentActivity implements CameraEngine.Listener, LocationListener, SensorEventListener {
    private Prefs prefs;
    private RoadData data;
    private CameraEngine camera;
    private MapPanel map;
    private DrivePanel drive;
    private FrameLayout screenRoot;
    private GaugeView gauges;
    private OverlayView overlay;
    private PreviewView preview;
    private android.view.SurfaceView usbView;
    private int usbW, usbH;
    private FrameLayout cameraPane, mapPane;
    // full camera mode: numbers in the top corners, a close-up window and a way back
    private LinearLayout topStack;
    private FrameLayout.LayoutParams topLpRef;
    private TextView hudSpeed, hudLimit, exitFull;
    private FocusView focusView;
    private boolean lensChecked;
    private final com.zen.bmwdash.core.LimitGate limitGate = new com.zen.bmwdash.core.LimitGate();
    private final com.zen.bmwdash.core.ParkingSpots parking = new com.zen.bmwdash.core.ParkingSpots();
    private TextView parkChip;
    private LinearLayout root, side;
    private TextView roadChip, weatherChip, recChip, adviceBar, turnBar, visionChip, etaChip, trafficButton;
    private HorizontalScrollView routeScroll, buttonScroll;
    private SearchPanel searchPanel;
    private long showButtonsUntil;
    private RoadView roadView;
    private TextView view3dButton;
    private int heat;
    private android.os.PowerManager.OnThermalStatusChangedListener thermal;
    private String adviceSeen = "", weatherSeen = "", trafficSeen = "";
    private long adviceSince, weatherSince, trafficSince;
    private ArRenderer.Guide guideNow;
    private TextView arButton;
    private SignalView signalView;
    private TextView trafficChip, weatherBanner, weatherButton, weatherSwitch, signChip;
    /** gravity direction and turn rate about it, for the curve we are driving */
    private final float[] gravity = new float[3];
    private double yawRate;
    /** the next turn on the route: metres to it and its side (-1 left, 1 right); NaN when none */
    private double turnDistNow = Double.NaN;
    private int turnDirNow;
    private long leadSinceAt;
    private long turningUntil, stopUntil, signUntil, signLimitAt, headingAt;
    private double signLimit = Double.NaN, signLimitMeters, lastHeading = Double.NaN;
    private String signLimitRoad = "";
    private boolean viewBlocked, clearShown;
    private int remindedKind;
    private long bridgeSaidAt = -1000000, viewSaidAt = -1000000;
    private final Predictor predictor = new Predictor();
    // risk level, traffic-slowing warning, predicted paths, lane health, event log
    private final PathGuess paths = new PathGuess();
    private final Shockwave shock = new Shockwave();
    private final LaneHealth laneHealth = new LaneHealth();
    private final Risk risk = new Risk();
    private Safety.Event shocked;
    private long shockedAt, recSeconds;
    private boolean lockNext, hotTold;
    /** metres the 3D route is slid to sit on the lane centre when lane lines are clearly seen */
    private float routeAuto;
    private long hotSince = -1;
    private TextView riskChip;
    private final java.util.Map<String, Long> loggedAt = new java.util.HashMap<>();
    private final java.util.concurrent.ExecutorService logWriter = java.util.concurrent.Executors.newSingleThreadExecutor();
    private final Load load = new Load();
    private TextView extrasButton;
    private Safety.Event predicted;
    private long predictedAt;
    private boolean navShown;
    private LinearLayout routeRow;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private TextToSpeech tts;
    private boolean ttsReady, started, resumed, cameraStarted, locationOn, calibrating;
    private ToneGenerator tone;
    private LocationManager locations;
    private SensorManager sensors;

    private Location last, speedBase;
    private long lastFixTime, lastImpact, lastSpoke, lastRoute, lastVision;
    private String lastSpeech = "";
    private double speed, heading;
    private boolean headingValid;
    private Track lead;
    private LaneState lane;
    private List<RoadData.Route> routes = new ArrayList<>();
    private int selected, offRoute;
    private double[] destination;
    private int lastLevel = -1;
    private final Safety safety = new Safety();
    private CarId carId;
    private GlassesHud glasses;
    private MetaHud meta;
    private TextView metaStatusView;
    private AlarmView alarm;
    private TextView carCard, nightButton;
    private List<Track> tracks = new ArrayList<>();
    private int light, nightShown = -1, speedLeadId = -1;
    private long stopReadAt = -100_000;
    private float brightness = 128;
    private boolean autoDark;
    private double theirSpeed = Double.NaN, recentSpeed;
    private long recentSpeedAt, lastBuzz;
    private final Set<String> announced = new HashSet<>();
    private AlertDialog sos;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        prefs = new Prefs(this);
        data = new RoadData(prefs);
        data.onChange = this::refresh;
        carId = new CarId(prefs);
        glasses = new GlassesHud(this);
        meta = new MetaHud(this, new MetaHud.Listener() {
            @Override public void onHudStatus(String text) { runOnUiThread(() -> { if (metaStatusView != null) metaStatusView.setText("Meta glasses: " + text); }); }
            @Override public void onHudLockClip() { runOnUiThread(() -> lockClip("Clip locked from the glasses")); }
        });
        meta.hudOn = prefs.metaHud(); meta.detailed = prefs.metaDetail();
        meta.registerPermissions(this);
        locations = (LocationManager) getSystemService(Context.LOCATION_SERVICE);
        sensors = (SensorManager) getSystemService(Context.SENSOR_SERVICE);
        tts = new TextToSpeech(this, s -> {
            if (s == TextToSpeech.SUCCESS) { tts.setLanguage(Locale.US); ttsReady = true; }
        });
        try { tone = new ToneGenerator(AudioManager.STREAM_MUSIC, 90); } catch (RuntimeException ignored) { }
        buildUi(state);
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override public void handleOnBackPressed() {
                if (drive != null && drive.isActive()) closeDrive();
                else if (calibrating) calibrate(false);
                else if (!routes.isEmpty()) clearRoute();
                else new AlertDialog.Builder(MainActivity.this).setMessage("Close BMW Dash and stop recording?")
                        .setPositiveButton("Close", (d, w) -> finish()).setNegativeButton("Keep driving", null).show();
            }
        });
        if (granted(Manifest.permission.CAMERA) && granted(Manifest.permission.ACCESS_FINE_LOCATION)) begin();
        else requestPermissions(new String[]{Manifest.permission.CAMERA, Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.ACCESS_COARSE_LOCATION}, 1);
    }

    private boolean granted(String p) { return checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED; }

    @Override public void onRequestPermissionsResult(int code, @NonNull String[] p, @NonNull int[] r) {
        super.onRequestPermissionsResult(code, p, r);
        if (code == 7) { if (r.length > 0 && r[0] == PackageManager.PERMISSION_GRANTED) meta.start(this); else toast("Bluetooth permission is needed for the Meta glasses"); return; }
        if (code == 2) { if (r.length > 0 && r[0] == PackageManager.PERMISSION_GRANTED) glasses.test(); return; }
        begin();
    }

    private void begin() {
        if (!started) {
            started = true;
            if (granted(Manifest.permission.CAMERA)) startCamera();
        }
        startLocation();
        if (!granted(Manifest.permission.CAMERA) || !granted(Manifest.permission.ACCESS_FINE_LOCATION)) {
            new AlertDialog.Builder(this).setTitle("Permissions needed")
                    .setMessage("Camera is needed to see the road. Precise location is needed for speed and the map.")
                    .setPositiveButton("Open settings", (d, w) -> startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.fromParts("package", getPackageName(), null))))
                    .setNegativeButton("Later", null).show();
        }
    }

    private void startCamera() {
        if (cameraStarted) return;
        cameraStarted = true;
        camera = new CameraEngine(this, prefs, this);
        preview.post(() -> camera.start(this, preview, rotation(), usbView));
    }

    @SuppressWarnings("deprecation")
    private int rotation() {
        return getWindowManager().getDefaultDisplay() == null ? Surface.ROTATION_0 : getWindowManager().getDefaultDisplay().getRotation();
    }

    // ---------------------------------------------------------------- layout

    private void buildUi(Bundle state) {
        root = new LinearLayout(this);
        root.setBackgroundColor(Ui.BG);

        cameraPane = new FrameLayout(this);
        preview = new PreviewView(this);
        usbView = new android.view.SurfaceView(this);
        usbView.setVisibility(View.GONE);
        preview.setImplementationMode(PreviewView.ImplementationMode.COMPATIBLE);
        preview.setScaleType(PreviewView.ScaleType.FILL_CENTER);
        cameraPane.addView(preview, new FrameLayout.LayoutParams(-1, -1));
        cameraPane.addView(usbView, new FrameLayout.LayoutParams(-1, -1));
        // a USB picture is cropped to fill the pane in the same way as the phone's, so the boxes line up
        cameraPane.addOnLayoutChangeListener((paneView, a1, a2, a3, a4, a5, a6, a7, a8) -> fitUsbView());
        overlay = new OverlayView(this);
        cameraPane.addView(overlay, new FrameLayout.LayoutParams(-1, -1));
        roadView = new RoadView(this);
        roadView.setVisibility(View.GONE);
        cameraPane.addView(roadView, new FrameLayout.LayoutParams(-1, -1));
        cameraPane.setClipChildren(true);

        LinearLayout top = new LinearLayout(this);
        topStack = top;
        top.setOrientation(LinearLayout.VERTICAL);
        LinearLayout chips = new LinearLayout(this);
        roadChip = chip("Finding your road…", Ui.BLUE);
        roadChip.setSingleLine(true);
        roadChip.setEllipsize(android.text.TextUtils.TruncateAt.END);
        chips.addView(roadChip, new LinearLayout.LayoutParams(0, -2, 1));
        recChip = chip("● REC", Ui.RED);
        recChip.setVisibility(View.GONE);
        chips.addView(recChip, margins(-2, -2, 6));
        weatherChip = chip("…", Ui.VIOLET);
        chips.addView(weatherChip, margins(-2, -2, 6));
        top.addView(chips);
        turnBar = Ui.text(this, "", 14, Ui.TEXT, true);
        GradientDrawable tg = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, new int[]{0xF01C5BFF, 0xF07A5CFF});
        tg.setCornerRadius(dp(16));
        turnBar.setBackground(tg);
        turnBar.setPadding(dp(14), dp(10), dp(14), dp(10));
        turnBar.setVisibility(View.GONE);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(-1, -2);
        tlp.topMargin = dp(6);
        top.addView(turnBar, tlp);
        visionChip = Ui.text(this, "AI starting…", 10, Ui.DIM, true);
        visionChip.setPadding(dp(8), dp(4), dp(8), 0);
        top.addView(visionChip);
        riskChip = Ui.text(this, "", 11, Ui.GREEN, true);
        riskChip.setPadding(dp(8), 0, dp(8), dp(2));
        riskChip.setVisibility(View.GONE);
        top.addView(riskChip);
        carCard = chip("", Ui.GREEN);
        carCard.setTextSize(13);
        carCard.setVisibility(View.GONE);
        LinearLayout.LayoutParams cc = new LinearLayout.LayoutParams(-2, -2);
        cc.topMargin = dp(6);
        top.addView(carCard, cc);
        trafficChip = chip("", Ui.AMBER);
        trafficChip.setTextSize(13);
        trafficChip.setVisibility(View.GONE);
        LinearLayout.LayoutParams tc = new LinearLayout.LayoutParams(-2, -2);
        tc.gravity = Gravity.CENTER_HORIZONTAL;
        tc.topMargin = dp(6);
        top.addView(trafficChip, tc);
        parkChip = chip("", Ui.GREEN);
        parkChip.setTextSize(14);
        parkChip.setVisibility(View.GONE);
        LinearLayout.LayoutParams pk = new LinearLayout.LayoutParams(-2, -2);
        pk.gravity = Gravity.CENTER_HORIZONTAL;
        pk.topMargin = dp(6);
        top.addView(parkChip, pk);
        weatherBanner = chip("", Ui.CYAN);
        weatherBanner.setTextSize(13);
        weatherBanner.setVisibility(View.GONE);
        LinearLayout.LayoutParams wb = new LinearLayout.LayoutParams(-2, -2);
        wb.gravity = Gravity.CENTER_HORIZONTAL;
        wb.topMargin = dp(6);
        top.addView(weatherBanner, wb);
        signChip = chip("", Ui.AMBER);
        signChip.setTextSize(14);
        signChip.setVisibility(View.GONE);
        LinearLayout.LayoutParams sg = new LinearLayout.LayoutParams(-2, -2);
        sg.gravity = Gravity.CENTER_HORIZONTAL;
        sg.topMargin = dp(6);
        top.addView(signChip, sg);
        signalView = new SignalView(this);
        LinearLayout.LayoutParams sv = new LinearLayout.LayoutParams(dp(210), dp(48));
        sv.gravity = Gravity.CENTER_HORIZONTAL;
        sv.topMargin = dp(6);
        top.addView(signalView, sv);
        // always reachable while a route is active, even when the other buttons are tucked away
        arButton = Ui.button(this, "", Ui.CYAN, () -> {
            prefs.edit().putBoolean("x_route", !prefs.chosen("x_route")).apply();
            showArLabel();
            refresh();
        });
        arButton.setVisibility(View.GONE);
        LinearLayout.LayoutParams ab = new LinearLayout.LayoutParams(-2, -2);
        ab.gravity = Gravity.END;
        ab.topMargin = dp(6);
        top.addView(arButton, ab);
        weatherSwitch = Ui.button(this, "", Ui.CYAN, () -> {
            prefs.edit().putInt("wxmode", prefs.weatherMode() == 1 ? 0 : 1).apply();
            showWeatherLabel();
            refresh();
        });
        LinearLayout.LayoutParams ws = new LinearLayout.LayoutParams(-2, -2);
        ws.gravity = Gravity.END;
        ws.topMargin = dp(6);
        top.addView(weatherSwitch, ws);
        view3dButton = Ui.button(this, "", Ui.VIOLET, () -> {
            prefs.edit().putBoolean("x_3d", !prefs.chosen("x_3d")).apply();
            showButtonsUntil = SystemClock.elapsedRealtime() + 8000;
            showViewMode();
            refresh();
        });
        LinearLayout.LayoutParams v3 = new LinearLayout.LayoutParams(-2, -2);
        v3.gravity = Gravity.END;
        v3.topMargin = dp(6);
        top.addView(view3dButton, v3);
        showWeatherLabel();
        showArLabel();
        FrameLayout.LayoutParams topLp = new FrameLayout.LayoutParams(-1, -2, Gravity.TOP);
        topLp.setMargins(dp(8), dp(8), dp(8), 0);
        topLpRef = topLp;
        cameraPane.addView(top, topLp);

        LinearLayout bottom = new LinearLayout(this);
        bottom.setOrientation(LinearLayout.VERTICAL);
        adviceBar = Ui.text(this, "Ready when you are.", 16, Ui.TEXT, true);
        adviceBar.setGravity(Gravity.CENTER);
        adviceBar.setPadding(dp(14), dp(10), dp(14), dp(10));
        bottom.addView(adviceBar, new LinearLayout.LayoutParams(-1, -2));
        LinearLayout buttons = new LinearLayout(this);
        buttons.addView(Ui.button(this, "● Rec", Ui.RED, () -> { if (camera != null) camera.toggleRecording(); }));
        buttons.addView(Ui.button(this, "🔒 Lock", Ui.AMBER, () -> lockClip("Clip locked")), margins(-2, -2, 6));
        buttons.addView(Ui.button(this, "⛶ Full", Ui.CYAN, () -> setFull(true)), margins(-2, -2, 6));
        buttons.addView(Ui.button(this, "🅿 Parking", Ui.GREEN, this::openParking), margins(-2, -2, 6));
        buttons.addView(Ui.button(this, "🔍 Go to", Ui.CYAN, this::openSearch), margins(-2, -2, 6));
        buttons.addView(Ui.button(this, "\uD83D\uDEF0 Drive", Ui.GREEN, this::openDrive), margins(-2, -2, 6));
        trafficButton = Ui.button(this, "🚦 Traffic", Ui.GREEN, () -> {
            if (prefs.tomtomKey().isEmpty()) { toast("Add your free TomTom key in Setup"); settingsDialog(); return; }
            prefs.edit().putBoolean("x_traffic", !prefs.chosen("x_traffic")).apply();
            map.loadStyle();
            toast(prefs.chosen("x_traffic") ? "Traffic layer on" : "Traffic layer off");
        });
        buttons.addView(trafficButton, margins(-2, -2, 6));
        buttons.addView(Ui.button(this, "⌖ Aim", Ui.VIOLET, () -> calibrate(!calibrating)), margins(-2, -2, 6));
        buttons.addView(Ui.button(this, "⚙ Setup", Ui.BLUE, this::settingsDialog), margins(-2, -2, 6));
        extrasButton = Ui.button(this, "", Ui.GREEN, this::extrasDialog);
        buttons.addView(extrasButton, margins(-2, -2, 6));
        showExtrasLabel();
        nightButton = Ui.button(this, "\uD83C\uDF19 Auto", Ui.VIOLET, this::cycleNight);
        buttons.addView(nightButton, margins(-2, -2, 6));
        weatherButton = Ui.button(this, "", Ui.CYAN, () -> {
            prefs.edit().putInt("wxmode", (prefs.weatherMode() + 1) % 5).apply();
            showWeatherLabel();
            refresh();
        });
        showWeatherLabel();
        buttons.addView(weatherButton, margins(-2, -2, 6));
        buttons.addView(Ui.button(this, "\uD83D\uDDFA Map", Ui.CYAN, this::cycleMap), margins(-2, -2, 6));
        buttons.addView(Ui.button(this, "\u26A0 Report", Ui.AMBER, this::reportDialog), margins(-2, -2, 6));
        buttons.addView(Ui.button(this, "\uD83D\uDCCA Trip", Ui.GREEN, this::tripDialog), margins(-2, -2, 6));
        buttons.addView(Ui.button(this, "\uD83D\uDD58 Events", Ui.VIOLET, this::eventsDialog), margins(-2, -2, 6));
        buttons.addView(Ui.button(this, "\uD83D\uDC53 Glasses", Ui.BLUE, this::glassesDialog), margins(-2, -2, 6));
        buttons.addView(Ui.button(this, "\uD83C\uDD98 SOS", Ui.RED, () -> sosDialog(false)), margins(-2, -2, 6));
        HorizontalScrollView bs = new HorizontalScrollView(this);
        bs.setHorizontalScrollBarEnabled(false);
        bs.addView(buttons);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(-1, -2);
        blp.topMargin = dp(6);
        bottom.addView(bs, blp);
        buttonScroll = bs;
        // while guiding, buttons tuck away; touching the camera picture brings them back
        View.OnClickListener wake = v -> { showButtonsUntil = SystemClock.elapsedRealtime() + 8000; refresh(); };
        overlay.setOnClickListener(wake);
        roadView.setOnClickListener(wake);
        FrameLayout.LayoutParams botLp = new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM);
        botLp.setMargins(dp(8), 0, dp(8), dp(8));
        cameraPane.addView(bottom, botLp);

        // full camera mode: only numbers, speed on the left and the limit on the right
        hudSpeed = Ui.text(this, "–", 40, 0xFFFFFFFF, true);
        hudSpeed.setGravity(Gravity.CENTER);
        GradientDrawable hs = new GradientDrawable();
        hs.setCornerRadius(dp(16)); hs.setColor(0xB0000000);
        hudSpeed.setBackground(hs);
        hudSpeed.setMinWidth(dp(84));
        hudSpeed.setPadding(dp(10), dp(2), dp(10), dp(2));
        FrameLayout.LayoutParams hsl = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.START);
        hsl.setMargins(dp(10), dp(8), 0, 0);
        hudSpeed.setVisibility(View.GONE);
        cameraPane.addView(hudSpeed, hsl);
        hudLimit = Ui.text(this, "", 32, 0xFF000000, true);
        hudLimit.setGravity(Gravity.CENTER);
        GradientDrawable hl = new GradientDrawable();
        hl.setShape(GradientDrawable.OVAL); hl.setColor(0xFFFFFFFF); hl.setStroke(dp(5), 0xFFE53935);
        hudLimit.setBackground(hl);
        FrameLayout.LayoutParams hll = new FrameLayout.LayoutParams(dp(76), dp(76), Gravity.TOP | Gravity.END);
        hll.setMargins(0, dp(8), dp(10), 0);
        hudLimit.setVisibility(View.GONE);
        cameraPane.addView(hudLimit, hll);
        exitFull = Ui.button(this, "✕", Ui.BLUE, () -> setFull(false));
        FrameLayout.LayoutParams xl = new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER_VERTICAL | Gravity.END);
        xl.setMargins(0, 0, dp(8), 0);
        exitFull.setVisibility(View.GONE);
        cameraPane.addView(exitFull, xl);
        focusView = new FocusView(this);
        cameraPane.addView(focusView, new FrameLayout.LayoutParams(dp(96), dp(132), Gravity.CENTER_VERTICAL | Gravity.START));

        gauges = new GaugeView(this);

        mapPane = new FrameLayout(this);
        map = new MapPanel(this, prefs, state);
        map.pick = this::routeTo;
        mapPane.addView(map, new FrameLayout.LayoutParams(-1, -1));
        etaChip = chip("Long-press the map or tap Go to", Ui.CYAN);
        FrameLayout.LayoutParams elp = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.START);
        elp.setMargins(dp(8), dp(8), dp(8), 0);
        mapPane.addView(etaChip, elp);
        routeRow = new LinearLayout(this);
        routeScroll = new HorizontalScrollView(this);
        routeScroll.setHorizontalScrollBarEnabled(false);
        routeScroll.addView(routeRow);
        FrameLayout.LayoutParams rlp = new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM);
        rlp.setMargins(dp(8), 0, dp(8), dp(8));
        mapPane.addView(routeScroll, rlp);
        TextView credit = Ui.text(this, "© OpenStreetMap • OpenFreeMap • TomTom • Open-Meteo • NWS • IEM radar", 8, Ui.DIM, false);
        FrameLayout.LayoutParams clp = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.END);
        clp.setMargins(0, dp(48), dp(8), 0);
        mapPane.addView(credit, clp);

        side = new LinearLayout(this);
        side.setOrientation(LinearLayout.VERTICAL);

        ViewCompat.setOnApplyWindowInsetsListener(root, (v, in) -> {
            androidx.core.graphics.Insets i = in.getInsets(WindowInsetsCompat.Type.displayCutout());
            v.setPadding(i.left, i.top, i.right, i.bottom);
            return in;
        });
        FrameLayout screen = new FrameLayout(this);
        screenRoot = screen;
        screen.addView(root, new FrameLayout.LayoutParams(-1, -1));
        alarm = new AlarmView(this);
        screen.addView(alarm, new FrameLayout.LayoutParams(-1, -1));
        setContentView(screen);
        arrange();
        showNightLabel();
        showViewMode();
        layoutFull();
    }

    /** Cover screen and landscape: side by side. Unfolded square or portrait: stacked. */
    private void arrange() {
        Configuration c = getResources().getConfiguration();
        float ratio = c.screenWidthDp / (float) Math.max(1, c.screenHeightDp);
        boolean wide = ratio > 1.35f, square = !wide && ratio > 0.75f;
        root.removeAllViews();
        side.removeAllViews();
        int gap = dp(4);
        if (wide) {
            root.setOrientation(LinearLayout.HORIZONTAL);
            root.addView(cameraPane, weighted(0, -1, 1.55f, gap));
            side.addView(gauges, weighted(-1, 0, 1f, 0));
            side.addView(mapPane, weighted(-1, 0, 1.15f, 0));
            root.addView(side, weighted(0, -1, 1f, gap));
        } else {
            root.setOrientation(LinearLayout.VERTICAL);
            root.addView(cameraPane, weighted(-1, 0, square ? 1.25f : 1.1f, gap));
            root.addView(gauges, weighted(-1, 0, square ? .52f : .62f, gap));
            root.addView(mapPane, weighted(-1, 0, square ? .8f : 1f, gap));
        }
        weights();
        immersive();
        ViewCompat.requestApplyInsets(root);
    }

    private LinearLayout.LayoutParams weighted(int w, int h, float weight, int m) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(w, h, weight);
        p.setMargins(m / 2, m / 2, m / 2, m / 2);
        return p;
    }
    private LinearLayout.LayoutParams margins(int w, int h, int left) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(w, h);
        p.leftMargin = dp(left);
        return p;
    }
    private int dp(float v) { return Ui.dp(this, v); }

    private TextView chip(String s, int accent) {
        TextView t = Ui.text(this, s, 13, Ui.TEXT, true);
        t.setPadding(dp(12), dp(7), dp(12), dp(7));
        t.setBackground(Ui.card(this, Ui.CARD, 18, (accent & 0x00FFFFFF) | 0xAA000000));
        return t;
    }

    private void immersive() {
        WindowInsetsControllerCompat w = WindowCompat.getInsetsController(getWindow(), getWindow().getDecorView());
        w.setSystemBarsBehavior(WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
        w.hide(WindowInsetsCompat.Type.systemBars());
    }

    @Override public void onWindowFocusChanged(boolean f) { super.onWindowFocusChanged(f); if (f) immersive(); }

    @Override public void onConfigurationChanged(@NonNull Configuration c) {
        super.onConfigurationChanged(c);
        arrange();
        root.post(() -> { if (camera != null) camera.setRotation(rotation()); });
    }

    // ---------------------------------------------------------------- live data

    private void startLocation() {
        if (locationOn || !resumed || !granted(Manifest.permission.ACCESS_FINE_LOCATION)) return;
        try {
            // listen to every source: GPS gives speed, fused and network give a position sooner
            List<String> wanted = new ArrayList<>();
            wanted.add(LocationManager.GPS_PROVIDER);
            if (android.os.Build.VERSION.SDK_INT >= 31) wanted.add(LocationManager.FUSED_PROVIDER);
            wanted.add(LocationManager.NETWORK_PROVIDER);
            Location known = null;
            for (String provider : wanted) {
                if (!locations.getAllProviders().contains(provider)) continue;
                locations.requestLocationUpdates(provider, 500, 0, this, Looper.getMainLooper());
                locationOn = true;
                Location k = locations.getLastKnownLocation(provider);
                if (k != null && (known == null || k.getTime() > known.getTime())) known = k;
            }
            if (known != null && last == null) {
                map.location(known.getLatitude(), known.getLongitude(), 0, 0);
                data.update(known.getLatitude(), known.getLongitude(), 0, false);
                last = known;
            }
            if (!locations.isLocationEnabled()) toast("Turn on Location to see speed and map");
        } catch (SecurityException e) { toast("Allow Precise location in app settings"); }
    }

    @Override public void onLocationChanged(@NonNull Location l) {
        long now = SystemClock.elapsedRealtime();
        boolean recent = last != null && lastFixTime > 0 && now - lastFixTime < 3000;
        boolean gps = LocationManager.GPS_PROVIDER.equals(l.getProvider());
        // a rough network or fused fix must not override a better one that just arrived
        if (recent && !gps && (l.getAccuracy() > last.getAccuracy() * 1.5f + 5 || (!l.hasSpeed() && last.hasSpeed()))) return;
        double v = speed;
        if (l.hasSpeed()) v = l.getSpeed();
        else {
            // no speed from the chip: work it out from how far we moved
            if (speedBase == null || l.getAccuracy() > 30) { if (l.getAccuracy() <= 30) speedBase = l; if (!recent) v = 0; }
            else {
                double dt = (l.getElapsedRealtimeNanos() - speedBase.getElapsedRealtimeNanos()) / 1e9;
                if (dt >= 2) {
                    double moved = speedBase.distanceTo(l);
                    v = dt < 8 && moved > l.getAccuracy() * 0.5 ? moved / dt : 0;
                    if (v > 2) { heading = speedBase.bearingTo(l); headingValid = true; }
                    speedBase = l;
                }
            }
        }
        if (v < 0.7) v = 0;
        speed = v;
        if (v > 5) { recentSpeed = v; recentSpeedAt = now; }
        if (l.hasBearing() && v > 2) { heading = l.getBearing(); headingValid = true; }
        // a quickly changing direction means a corner, where camera positions mislead
        if (headingValid && v > 3) {
            if (!Double.isNaN(lastHeading) && now - headingAt < 3000
                    && Math.abs(((heading - lastHeading + 540) % 360) - 180) / Math.max(.5, (now - headingAt) / 1000.0) > 7)
                turningUntil = now + 2500;
            lastHeading = heading; headingAt = now;
        }
        if (!Double.isNaN(signLimit) && last != null) signLimitMeters += last.distanceTo(l);
        last = l;
        lastFixTime = now;
        map.location(l.getLatitude(), l.getLongitude(), heading, speed);
        if (drive != null && drive.isActive()) drive.location(l.getLatitude(), l.getLongitude(), heading, speed);
        data.path = routes.isEmpty() ? null : routes.get(selected).points;
        data.update(l.getLatitude(), l.getLongitude(), heading, headingValid);
        checkOffRoute();
        refresh();
    }
    @Override public void onProviderEnabled(@NonNull String p) { }
    @Override public void onProviderDisabled(@NonNull String p) { toast("Location is off"); }
    @Override @SuppressWarnings("deprecation") public void onStatusChanged(String p, int s, Bundle b) { }

    @Override public void onScene(int signal, float bright, boolean blocked) {
        light = signal;
        viewBlocked = blocked;
        showSignal();
        brightness = bright;
        // hysteresis so auto night view does not flicker under street lamps
        if (bright < 55) autoDark = true; else if (bright > 80) autoDark = false;
        applyNight();
    }

    private void showSignal() {
        boolean stop = light == 0 && SystemClock.elapsedRealtime() < stopUntil;
        signalView.show(stop ? SignalView.STOP_SIGN : light);
    }

    @Override public void onSigns(List<SignReader.Sign> signs) {
        long now = SystemClock.elapsedRealtime();
        for (SignReader.Sign s : signs) {
            if (s.code.equals("limit")) {
                double v = s.limit * (prefs.mph() ? 0.44704 : 1 / 3.6);
                // far from the map's limit: believe it only when read twice, so a sign for another road is ignored
                if (!limitGate.accept(v, data.road.limit, now)) continue;
                boolean news = Double.isNaN(signLimit) || Math.abs(v - signLimit) > .1;
                signLimit = v; signLimitAt = now; signLimitMeters = 0; signLimitRoad = data.road.name;
                if (!news) continue;
            }
            if (s.code.equals("stop")) {
                if (speed <= 1) continue;
                stopUntil = now + 3500;
                stopReadAt = now;
            }
            signChip.setText("\uD83E\uDEA7 Sign: " + s.text);
            signUntil = now + 7000;
            if (speed > 2.5 && prefs.voice() && now - saidAt(s.code + s.limit) > 45_000) {
                signSaid.put(s.code + s.limit, now);
                say(s.text);
            }
        }
        refresh();
    }

    private final java.util.Map<String, Long> signSaid = new java.util.HashMap<>();
    private long saidAt(String key) { Long t = signSaid.get(key); return t == null ? -1000000 : t; }

    /** A limit just read from a sign beats the map, until we have clearly left it behind. */
    private double limitNow(RoadData.Road road, long now) {
        if (!Double.isNaN(signLimit) && (now - signLimitAt > 240_000 || signLimitMeters > 2500
                || (!signLimitRoad.isEmpty() && !road.name.isEmpty() && !road.name.equals(signLimitRoad)))) signLimit = Double.NaN;
        return Double.isNaN(signLimit) ? road.limit : signLimit;
    }

    /** naming the car ahead is an extra: it waits while the phone is hot */
    @Override public boolean wantsCar(int id, int widthPx) { return prefs.carName() && heat < Pace.HOT && carId.wants(id, widthPx); }

    @Override public void onCarPicture(int id, Bitmap crop, int widthPx) {
        carId.identify(id, crop, widthPx, (car, r) -> {
            if (!r.emergency.equals("none") && lead != null && lead.id == car && announced.add("em" + car)) {
                String who = r.emergency.equals("police") ? "Police vehicle" : r.emergency.equals("ambulance") ? "Ambulance" : "Fire vehicle";
                toast(who + " ahead");
                if (prefs.voice()) say(who + " ahead");
            }
            refresh();
        });
    }

    @Override public void onVision(List<Track> seen, LaneState l, int w, int h, int fps) {
        lane = l;
        tracks = seen;
        CarBridge.tracks = seen; CarBridge.lane = l; CarBridge.frameW = w; CarBridge.frameH = h;
        CarBridge.lanesOn = lanesOn() && !lanesUnsafe(l); CarBridge.updated = SystemClock.elapsedRealtime();
        CarId.Result known = null;
        for (Track t : seen) if (t.lead) known = carId.get(t.id);
        overlay.leadName = known == null ? "" : known.label();
        lead = null;
        int cars = 0;
        for (Track t : seen) { if (t.lead) lead = t; if (t.isVehicle()) cars++; }
        lastVision = SystemClock.elapsedRealtime();
        overlay.calibration(calibrating, prefs.horizon(), prefs.center(), prefs.hood());
        long seenAt = SystemClock.elapsedRealtime();
        // guessing what the next car will do is an extra: the road check never waits for it
        if (prefs.predict()) {
            Safety.Event guess = predictor.update(seenAt, speed, seen);
            if (guess != null) { predicted = guess; predictedAt = seenAt; }
        } else predicted = null;
        if (prefs.risk()) {
            paths.update(seenAt, speed, seen);
            overlay.paths = paths;
            overlay.projection(camera == null ? .65f : camera.focal(), prefs.cameraHeight());
            Safety.Event wave = shock.update(seenAt, speed, seen);
            if (wave != null) { shocked = wave; shockedAt = seenAt; }
            // a missing lane must never read as a safe one: say so when lanes cannot be followed
            boolean trusted = l.confident && l.hasLeft && l.hasRight && !lanesUnsafe(l);
            if (laneHealth.update(seenAt, lanesOn() && speed > 9, trusted) && prefs.voice()) say("Lane detection unavailable");
        } else {
            overlay.paths = null; shocked = null;
            laneHealth.update(seenAt, false, false);
        }
        // parked or crawling: floor tiles and kerbs look like lane paint, so hide lanes
        overlay.laneShift = prefs.laneShift();
        // the route ribbon belongs on the lane centre: follow it gently, and only from a clearly seen pair of real lines
        if (l.confident && l.hasLeft && l.hasRight && !l.estimatedLeft && !l.estimatedRight && !lanesUnsafe(l) && speed > 4)
            routeAuto += 0.08f * (Math.max(-1.8f, Math.min(1.8f, -l.offset * 3.5f)) - routeAuto);
        overlay.routeShift = prefs.arShift() + routeAuto;
        // a hot phone looks slowly: say once what helps
        if (heat >= Pace.HOT) {
            if (hotSince < 0) hotSince = seenAt;
            else if (!hotTold && seenAt - hotSince > 60000 && !prefs.fastDetector()) {
                hotTold = true;
                Toast.makeText(this, "Phone is hot, so looks are slower. Setup > Fast detector cuts the delay (restart the app).", Toast.LENGTH_LONG).show();
            }
        } else hotSince = -1;
        overlay.clean = prefs.cleanScreen();
        if (prefs.view3d()) { roadView.mph = prefs.mph(); roadView.show(seen, l, speed, lanesOn() && !lanesUnsafe(l)); }
        overlay.show(seen, calibrating || (lanesOn() && l.confident && !lanesUnsafe(l)) ? l : null, w, h, speed, prefs.mph());
        // heat is shown quietly here, never as a message over the road
        int health = camera == null ? Load.OK : camera.health();
        visionChip.setText((health == Load.BEHIND ? "\uD83D\uDD34 " : health == Load.SLIPPING ? "\uD83D\uDFE1 " : heat >= Pace.HOT ? "\uD83C\uDF21 " : "◉ ")
                + "AI " + fps + " fps  •  " + (camera == null ? "" : camera.engine() + "  •  ")
                + cars + (cars == 1 ? " vehicle" : " vehicles") + (Prefs.paused ? "  •  extras paused" : ""));
        visionChip.setTextColor(Ui.CYAN);
        refresh();
    }

    @Override public void onRecording(boolean on, long seconds, boolean locked) {
        recSeconds = on ? seconds : 0;
        // a hazard near the end of a clip: the next clip holds what happened after it
        if (on && lockNext && seconds <= 3 && camera != null && camera.lockClip()) lockNext = false;
        recChip.setVisibility(on ? View.VISIBLE : View.GONE);
        if (on) recChip.setText(String.format(Locale.US, "%s %d:%02d", locked ? "🔒" : "● REC", seconds / 60, seconds % 60));
    }

    @Override public void onError(String message) { Toast.makeText(this, message, Toast.LENGTH_LONG).show(); }

    @Override public void onSource(boolean usb, int w, int h) {
        usbW = usb ? w : 0; usbH = usb ? h : 0;
        usbView.setVisibility(usb ? View.VISIBLE : View.GONE);
        preview.setVisibility(usb ? View.INVISIBLE : View.VISIBLE);
        fitUsbView();
        if (usb) Toast.makeText(this, "USB camera is now the picture source (" + w + "x" + h + ")", Toast.LENGTH_LONG).show();
    }

    /** the USB picture scaled to cover the pane, centred and cropped like the phone's preview */
    private void fitUsbView() {
        if (usbView == null || usbW <= 0 || usbH <= 0) return;
        int pw = cameraPane.getWidth(), ph = cameraPane.getHeight();
        if (pw <= 0 || ph <= 0) return;
        float s = Math.max(pw / (float) usbW, ph / (float) usbH);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(Math.round(usbW * s), Math.round(usbH * s), Gravity.CENTER);
        usbView.setLayoutParams(lp);
    }

    private boolean moving() { return speed > 3; }

    private boolean laneSpeed;
    /** lanes appear above about 15 mph and stay until about 10, so car parks show none */
    private boolean lanesOn() {
        if (speed > 6.7) laneSpeed = true; else if (speed < 4.5) laneSpeed = false;
        return laneSpeed;
    }

    private void refresh() {
        long now = SystemClock.elapsedRealtime();
        boolean fresh = last != null && lastFixTime > 0 && now - lastFixTime < 5000;
        if (!fresh) speed = 0;
        boolean seeing = now - lastVision < 2000;
        RoadData.Road road = data.road;
        double limit = limitNow(road, now);

        gauges.mph = prefs.mph(); gauges.hasFix = fresh; gauges.speed = speed; gauges.limit = limit;
        gauges.flow = data.flow; gauges.freeFlow = data.freeFlow; gauges.hasKey = !prefs.tomtomKey().isEmpty();
        gauges.leadDistance = seeing && lead != null ? lead.distance : Float.NaN;
        boolean hidden = seeing && lanesUnsafe(lane);
        boolean laneKnown = seeing && lanesOn() && !hidden && lane != null && lane.confident && lane.position != LaneState.Position.UNKNOWN;
        gauges.laneKnown = laneKnown; gauges.laneOffset = laneKnown ? lane.offset : 0; gauges.departing = laneKnown && lane.departing;
        LaneState.LaneType type = laneKnown ? lane.type : LaneState.LaneType.UNKNOWN;
        String where = type == LaneState.LaneType.LEFTMOST ? "LEFT LANE" : type == LaneState.LaneType.RIGHTMOST ? "RIGHT LANE"
                : type == LaneState.LaneType.MIDDLE ? "MIDDLE LANE" : type == LaneState.LaneType.YELLOW_ON_RIGHT ? "CHECK SIDE" : "";
        String how = !moving() ? "PARKED" : !lanesOn() ? "SLOW SPEED" : hidden ? "LANES NOT VISIBLE" : !laneKnown ? "SCANNING" : lane.position == LaneState.Position.CENTERED ? "CENTERED"
                : lane.position == LaneState.Position.DRIFT_LEFT ? "DRIFT LEFT" : "DRIFT RIGHT";
        gauges.laneLabel = where.isEmpty() ? how : laneKnown && lane.position != LaneState.Position.CENTERED ? how : where;
        // dark and wet, or blocked: finding nothing does not mean the road is empty
        boolean poorView = !seeing || viewBlocked || (weatherKind() != Conditions.CLEAR && brightness < 90);
        gauges.leadUnsure = poorView;
        gauges.invalidate();
        showHud(fresh, limit);
        applyNight();
        // without a fresh GPS fix we may well be moving, so never slow down on a guess
        if (camera != null) {
            camera.pace(fresh ? speed : 10, heat);
            // the bend we are on bends the path we check for cars; only trusted while really moving
            double curve = fresh && speed > 4 ? Math.max(-0.03, Math.min(0.03, yawRate / speed)) : 0;
            camera.motion(fresh ? speed : Double.NaN, curve);
        }
        if (camera != null) {
            boolean was = Prefs.paused;
            Prefs.paused = load.update(now, camera.health());
            if (was != Prefs.paused) { showViewMode(); showExtrasLabel(); }
        }
        overlay.heat = heat;
        // the map shares the phone's graphics chip with the detector: it draws less often unless Extras are on
        boolean driveOn = drive != null && drive.isActive();
        // the small map sits behind Drive mode, so it hardly needs drawing
        map.maxFps(driveOn ? 2 : heat >= Pace.HOT || Prefs.paused ? 6 : prefs.anyExtra() ? 15 : 10);
        if (driveOn) {
            drive.maxFps(heat >= Pace.HOT || Prefs.paused ? 6 : 20);
            drive.route(routes.isEmpty() ? null : routes.get(selected).points);
            RoadData.Road dr = data.road;
            drive.hud(Ui.speed(speed, prefs.mph()) + " " + Ui.unit(prefs.mph()) + (dr.name.isEmpty() ? "" : "  \u2022  " + dr.name));
        }
        alarm.clean = prefs.cleanScreen();

        String name = road.name;
        if (name.isEmpty()) {
            if (!granted(Manifest.permission.ACCESS_FINE_LOCATION)) name = "Allow Precise location in settings";
            else if (!locations.isLocationEnabled()) name = "Location is turned off";
            else if (last == null) name = "Waiting for GPS (needs open sky)";
            else if (!data.roadProblem.isEmpty()) name = data.roadProblem;
            else name = "Looking up road\u2026";
        }
        if (road.lanes > 0) name += "  •  " + road.lanes + (road.lanes == 1 ? " lane" : " lanes");
        roadChip.setText(name);
        weatherChip.setText(data.weather == null ? "…" : data.weather.summary);

        Advisor.Input in = new Advisor.Input();
        in.speed = speed; in.limit = limit; in.flow = data.flow; in.freeFlow = data.freeFlow;
        in.lead = seeing ? lead : null;
        // moving over towards the lane of an upcoming turn is a choice, not drifting
        boolean toTurn = !Double.isNaN(turnDistNow) && turnDistNow < 250 && turnDirNow != 0
                && (lane.position == LaneState.Position.DRIFT_LEFT && turnDirNow < 0
                || lane.position == LaneState.Position.DRIFT_RIGHT && turnDirNow > 0);
        in.laneDeparture = laneKnown && lane.departing && !toTurn;
        in.laneType = type;
        in.poorView = poorView;
        if (data.weather != null && prefs.weatherMode() != 1) in.weather = data.weather.hazard;
        in.incident = hazardAhead();
        int kind = weatherKind();
        boolean ice = data.weather != null && data.weather.ice && prefs.weatherMode() != 1;
        in.safeGap = Conditions.gap(kind, ice);
        in.suggested = Conditions.suggested(limit, kind);
        in.aheadFlow = data.aheadFlow;
        if (!data.trafficStatus.isEmpty()) in.incident = data.trafficStatus;
        guidance(in, fresh);
        driveFocus();
        Safety.Input s = new Safety.Input();
        s.t = now; s.speed = speed; s.seeing = seeing; s.tracks = tracks; s.limit = limit;
        s.turning = now < turningUntil;
        s.stopRead = now - stopReadAt < 2500;
        s.safeGap = in.safeGap; s.light = seeing ? light : 0;
        s.caution = Conditions.caution(kind, ice);
        Safety.Event event = safety.update(s);
        // a predicted move only takes the banner when nothing more serious is happening
        if (seeing && predicted != null && now - predictedAt < 3000 && (event == null || event.level < predicted.level))
            event = predicted;
        if (prefs.risk() && seeing && shocked != null && now - shockedAt < 4000 && (event == null || event.level < shocked.level))
            event = shocked;
        trafficAhead(fresh);
        showParking(seeing, now);
        weatherSafety(kind, ice, limit, fresh, seeing, now);
        Advisor.Advice advice = Advisor.advise(in);
        if (event != null && event.level >= advice.level) {
            String text = event.text;
            if (event.code.equals("limit") && !Double.isNaN(limit))
                text = "Speed limit now " + Ui.speed(limit, prefs.mph()) + " " + Ui.unit(prefs.mph());
            show(event.level, text, event.speak, true, now);
        } else show(advice.level, advice.text, advice.speak, advice.level >= Advisor.WARN, now);
        boolean eventShown = event != null && event.level >= advice.level;
        showRisk(seeing, eventShown ? event.level : advice.level, now);
        if (prefs.eventLog() && seeing) logHazard(eventShown ? event : null, advice, now);
        boolean urgent = event != null && event.level == Advisor.DANGER;
        if (urgent) {
            alarm.show(event.code.equals("brake") ? "BRAKE!" : "STOP!");
            if (now - lastBuzz > 900) {
                lastBuzz = now;
                Vibrator v = getSystemService(Vibrator.class);
                if (v != null) v.vibrate(VibrationEffect.createWaveform(new long[]{0, 250, 90, 250}, -1));
                if (tone != null) tone.startTone(ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD, 700);
            }
        } else alarm.hide();
        toGlasses(eventShown ? event.level : advice.level, eventShown ? event.text : advice.text,
                urgent ? (event.code.equals("brake") ? "BRAKE" : "STOP") : null, seeing, limit, now);
        carCard(seeing, fresh);
        if (event != null && event.code.equals("stopsign")) stopUntil = now + 3500;
        if (!seeing) light = 0;
        showSignal();
        // the stop pill already says it, so the clean screen does not say it twice
        boolean twice = prefs.cleanScreen() && now < stopUntil && signChip.getText().toString().endsWith("Stop sign");
        signChip.setVisibility(now < signUntil && !twice ? View.VISIBLE : View.GONE);
        if (prefs.view3d() && !calibrating) roadView.update(guideNow, seeing ? light : 0, speed, poorView, heat);
        CarBridge.speed = speed; CarBridge.limit = limit; CarBridge.light = seeing ? light : 0; CarBridge.mph = prefs.mph();
        CarBridge.poorView = poorView; CarBridge.heat = heat; CarBridge.guide = guideNow; CarBridge.updated = now;
    }

    /** the newest line for display glasses (INMO GO3), sent as a notification their app mirrors; Setup > Glasses HUD */
    private void toGlasses(int level, String text, String alarmText, boolean seeing, double limit, long now) {
        boolean inmo = prefs.glasses(), mrb = prefs.metaHud();
        if (!inmo) glasses.clear();
        com.zen.bmwdash.core.HudPicker.Input h = new com.zen.bmwdash.core.HudPicker.Input();
        h.t = now; h.speed = speed; h.limit = limit; h.mph = prefs.mph();
        h.level = level;
        h.text = adviceBar.getText().toString().startsWith("Speed limit now") ? adviceBar.getText().toString() : text;
        h.alarm = alarmText;
        h.light = seeing ? light : 0;
        h.turnDir = turnDirNow; h.turnMeters = turnDistNow;
        h.turns = prefs.glassesTurns();
        toCar(h, seeing && lead != null ? lead.distance : Double.NaN, now);
        if (!inmo && !mrb) return;
        if (inmo) glasses.update(h);
        if (mrb && meta != null) {
            if (meta.detailed) {
                meta.dRoad = data.flow > 0 ? "Road now " + Ui.speed(data.flow, prefs.mph()) + " " + Ui.unit(prefs.mph()) + (data.freeFlow > 0 ? "  (usually " + Ui.speed(data.freeFlow, prefs.mph()) + ")" : "") : "";
                meta.dTraffic = trafficChip.getVisibility() == View.VISIBLE ? trafficChip.getText().toString().replace("\uD83D\uDEA6 ", "") : "";
                meta.dEta = etaChip.getVisibility() == View.VISIBLE ? etaChip.getText().toString().replace("   \u2715", "") : "";
                meta.dRisk = riskChip.getVisibility() == View.VISIBLE ? riskChip.getText().toString().replace("\u25CF ", "") : "";
                meta.dRiskLevel = level >= Advisor.DANGER ? 3 : level >= Advisor.WARN ? 2 : 0;
                meta.dWeather = weatherBanner.getVisibility() == View.VISIBLE ? weatherBanner.getText().toString() : "";
                meta.dRec = recSeconds > 0;
            }
            meta.update(h, seeing && lead != null ? lead.distance : Double.NaN);
        }
    }

    private String carSent = "";
    private long carSentAt;

    /**
     * Camera safety alerts for Zen Car Link's car-screen dashboard. A plain broadcast that it listens for
     * while it runs; it falls back to its own alerts a few seconds after these stop.
     */
    private void toCar(com.zen.bmwdash.core.HudPicker.Input h, double leadMeters, long now) {
        boolean turns = h.turns; h.turns = false;
        String line = com.zen.bmwdash.core.HudPicker.pick(h);
        h.turns = turns;
        int level = h.alarm != null ? 3 : (line == null ? 0 : (line.startsWith("!!") ? 3 : line.startsWith("!") ? 2 : 1));
        String text = line == null ? "" : line.replace("!", "").trim();
        String leadText = !Double.isNaN(leadMeters) && leadMeters < 150 ? Ui.range((float) leadMeters, prefs.mph())
                + (speed > 3 ? String.format(Locale.US, " \u2022 %.1f s gap", leadMeters / speed) : "") : "";
        String key = level + "|" + text + "|" + leadText;
        if (key.equals(carSent) && now - carSentAt < 1500) return;
        if (!key.equals(carSent) && level < 2 && now - carSentAt < 400) return;
        carSent = key; carSentAt = now;
        Intent i = new Intent("com.zen.bmwdash.SAFETY");
        i.putExtra("alert", text).putExtra("level", level).putExtra("lead", leadText).putExtra("t", System.currentTimeMillis());
        try { sendBroadcast(i); } catch (Exception ignored) { }
    }

    private void carCard(boolean seeing, boolean fresh) {
        if (!seeing || lead == null || Float.isNaN(lead.distance)) { carCard.setVisibility(View.GONE); speedLeadId = -1; return; }
        if (lead.id != speedLeadId) { speedLeadId = lead.id; theirSpeed = Double.NaN; leadSinceAt = System.currentTimeMillis(); }
        if (fresh && !Float.isNaN(lead.rangeRate)) {
            double v = Math.max(0, speed + lead.rangeRate);
            theirSpeed = Double.isNaN(theirSpeed) ? v : theirSpeed + 0.2 * (v - theirSpeed);
        }
        CarId.Result r = carId.get(lead.id);
        String name = r != null ? r.label() : !prefs.carName() ? "Car ahead" : prefs.aiKey().isEmpty() ? "Car ahead (add AI key for make and model)"
                : !carId.problem.isEmpty() ? "Car ahead (" + carId.problem + ")"
                : lead.right - lead.left < 0.125f || System.currentTimeMillis() - leadSinceAt > 12000 ? "Car ahead" : "Identifying car ahead\u2026";
        if (r != null && r.emergency.equals("police")) name = "\uD83D\uDE93 Police  \u2022  " + name;
        String info = (lead.motion == Track.STOPPED ? "stopped" : Double.isNaN(theirSpeed) || !fresh ? "speed --" : "\u2248 " + Ui.speed(theirSpeed, prefs.mph()) + " " + Ui.unit(prefs.mph()))
                + "   \u2022   " + Ui.range(lead.distance, prefs.mph())
                + (speed > 3 ? String.format(Locale.US, "   \u2022   %.1f s gap", lead.distance / speed) : "");
        boolean brief = prefs.cleanScreen() && speed > 3;
        carCard.setText("\uD83D\uDE98 " + (!brief ? name + "\n" + info : (r != null ? name + "   \u2022   " : "") + info));
        carCard.setVisibility(View.VISIBLE);
    }

    private int weatherKind() {
        int m = prefs.weatherMode();
        if (m == 1) return Conditions.CLEAR;
        if (m == 2) return Conditions.RAIN;
        if (m == 3) return Conditions.SNOW;
        if (m == 4) return Conditions.FOG;
        return data.weather == null ? Conditions.CLEAR : data.weather.kind;
    }

    private void showWeatherLabel() {
        if (weatherSwitch != null) {
            boolean on = prefs.weatherMode() != 1;
            weatherSwitch.setText(on ? "\u2614 Weather ON" : "\u2614 Weather OFF");
            weatherSwitch.setAlpha(on ? 1f : .75f);
        }
        if (weatherButton != null) weatherButton.setText("\u2614 " + new String[]{"Auto", "Off", "Rain", "Snow", "Fog"}[prefs.weatherMode()]);
    }

    /** Snow hides paint: only trust lanes there when both sides are really seen. */
    private boolean lanesUnsafe(LaneState l) {
        if (viewBlocked) return true;
        int k = weatherKind();
        return (k == Conditions.SNOW || k == Conditions.ICE) && l != null
                && !(l.hasLeft && l.hasRight && !l.estimatedLeft && !l.estimatedRight);
    }

    /** One banner for weather mode, official alerts, what is coming and a blocked camera. */
    private void weatherSafety(int kind, boolean ice, double limit, boolean fresh, boolean seeing, long now) {
        map.refreshRadar();
        StringBuilder b = new StringBuilder();
        boolean on = prefs.weatherMode() != 1;
        if (kind != Conditions.CLEAR) {
            b.append(new String[]{"", "\u2614 RAIN MODE", "\u2744 SNOW MODE", "\u2744 ICE MODE", "\u2601 FOG MODE"}[kind]);
            if (!Double.isNaN(limit)) {
                // round down to a speed that can be read at a glance
                double unit = prefs.mph() ? 2.23694 : 3.6;
                long top = (long) (Conditions.suggested(limit, kind) * unit / 5) * 5;
                if (top > 0) b.append("  \u2022  suggested ").append(top).append(' ').append(Ui.unit(prefs.mph()));
            }
            b.append("  \u2022  headlights on");
        } else if (ice) b.append("\u2744 Near freezing: bridges and overpasses ice first");
        if (on && !data.alerts.isEmpty()) {
            RoadData.Alert a = data.alerts.get(0);
            line(b, "\u26A0 " + a.event + (data.alerts.size() > 1 ? "  (+" + (data.alerts.size() - 1) + " more)" : ""));
            if (prefs.voice() && announced.add("nws" + a.event)) say("National Weather Service alert: " + a.event);
        }
        if (on && prefs.outlook() && !data.outlook.isEmpty()) {
            line(b, "\u27A1 " + data.outlook);
            if (prefs.voice() && speed > 3 && announced.add("out" + data.outlook.split(" in ")[0])) say(data.outlook);
        }
        boolean blind = seeing && viewBlocked && speed > 5;
        if (blind) {
            line(b, "\uD83D\uDEAB Camera view unclear: check the glass, do not rely on camera alerts");
            if (now - viewSaidAt > 300_000) { viewSaidAt = now; if (prefs.voice()) say("Camera view unclear. Check the windshield."); }
        }
        if (prefs.outlook() && ice && fresh && speed > 5 && headingValid && now - bridgeSaidAt > 60_000
                && data.bridgeAhead(last.getLatitude(), last.getLongitude(), heading)) {
            bridgeSaidAt = now;
            toast("Bridge ahead: possible ice");
            if (prefs.voice()) say("Bridge ahead. Possible ice.");
        }
        if (now - bridgeSaidAt < 12_000) line(b, "\u2744 Bridge ahead: possible ice");
        if (kind != Conditions.CLEAR && kind != remindedKind && fresh && speed > 2) {
            remindedKind = kind;
            String tip = kind == Conditions.SNOW || kind == Conditions.ICE ? "Snow mode. Headlights on, and make sure all snow is cleared off the car."
                    : (kind == Conditions.RAIN ? "Rain mode." : "Fog mode.") + " Turn your headlights on.";
            if (prefs.voice()) say(tip); else toast(tip);
        }
        weatherBanner.setText(b);
        String key = b.toString().replaceAll("[0-9.]+", "");
        if (!key.equals(weatherSeen)) { weatherSeen = key; weatherSince = now; }
        // problems that still apply stay up; news is read once and then cleared away
        boolean stays = !prefs.cleanScreen() || speed <= .7 || blind || now - bridgeSaidAt < 12_000;
        weatherBanner.setVisibility(b.length() == 0 || !(stays || now - weatherSince < 8000) ? View.GONE : View.VISIBLE);
    }

    private static void line(StringBuilder b, String s) { if (b.length() > 0) b.append('\n'); b.append(s); }

    /** Nearest slow traffic, jam or closure further along, shown early so there is time to react or reroute. */
    private void trafficAhead(boolean fresh) {
        if (last == null || !fresh) { trafficChip.setVisibility(View.GONE); return; }
        double best = 1e9;
        String text = null, key = null, spoken = null;
        for (RoadData.Jam j : data.jams) {
            double d = further(j.lat, j.lon);
            if (d < 150 || d >= best) continue;
            best = d; key = "j" + Math.round(j.lat * 100) + "," + Math.round(j.lon * 100);
            text = "Slow traffic in " + Ui.distance(d, prefs.mph()) + "  \u2022  " + Ui.speed(j.speed, prefs.mph()) + " " + Ui.unit(prefs.mph())
                    + " (usually " + Ui.speed(j.free, prefs.mph()) + ")";
            spoken = "Slow traffic ahead in " + spokenDistance(d);
        }
        for (RoadData.Incident i : data.incidents) {
            if (i.category != 6 && i.category != 8 && i.category != 1) continue;
            double d = further(i.lat, i.lon);
            if (d < 150 || d >= best) continue;
            best = d; key = "t" + i.category + Math.round(i.lat * 100) + "," + Math.round(i.lon * 100);
            text = i.title + " in " + Ui.distance(d, prefs.mph());
            // nearer ones are already announced by the hazard warning
            spoken = d > 1600 ? i.title + " ahead in " + spokenDistance(d) : null;
        }
        if (text == null) { trafficChip.setVisibility(View.GONE); return; }
        trafficChip.setText("\uD83D\uDEA6 " + text);
        long now = SystemClock.elapsedRealtime();
        if (!key.equals(trafficSeen)) { trafficSeen = key; trafficSince = now; }
        trafficChip.setVisibility(!prefs.cleanScreen() || speed <= .7 || now - trafficSince < 10_000 ? View.VISIBLE : View.GONE);
        if (spoken != null && speed > 3 && prefs.voice() && announced.add(key)) say(spoken);
    }

    private String spokenDistance(double d) { return Ui.distance(d, prefs.mph()).replace(" mi", " miles").replace(" ft", " feet"); }

    /** metres to a point further along the route (or ahead of us without one), -1 if not on the way */
    private double further(double lat, double lon) {
        if (routes.isEmpty()) return headingValid ? ahead(lat, lon, 5500) : -1;
        double[][] path = routes.get(selected).points;
        double[] there = Geo.project(path, lat, lon);
        if (there[0] > 60) return -1;
        double d = there[1] - Geo.project(path, last.getLatitude(), last.getLongitude())[1];
        return d > 0 && d < 8000 ? d : -1;
    }

    /** Closest closure, incident, speed camera or saved report in front of us; speaks each one once. */
    private String hazardAhead() {
        map.incidents(data.incidents);
        if (last == null) return null;
        double best = 1e9;
        String text = null, key = null, spoken = null;
        for (RoadData.Incident i : data.incidents) {
            double d = ahead(i.lat, i.lon, 1600);
            // closures and accidents outrank nearer but minor items
            double rank = d - (i.category == 8 || i.category == 1 ? 700 : 0);
            if (d >= 0 && rank < best) {
                best = rank; key = "i" + i.title + Math.round(i.lat * 500) + "," + Math.round(i.lon * 500);
                text = "\u26A0 " + i.title + " in " + Ui.distance(d, prefs.mph()) + ": " + i.text; spoken = i.title + " ahead";
            }
        }
        for (RoadData.Camera c : data.cameras) {
            double d = ahead(c.lat, c.lon, 600);
            if (d >= 0 && d < best) {
                best = d; key = "c" + c.lat + "," + c.lon;
                text = "\uD83D\uDCF7 Speed camera in " + Ui.distance(d, prefs.mph()); spoken = "Speed camera ahead";
            }
        }
        for (String[] m : reports()) {
            double lat = Double.parseDouble(m[1]), lon = Double.parseDouble(m[2]);
            double d = ahead(lat, lon, 900);
            if (d >= 0 && d < best && System.currentTimeMillis() - Long.parseLong(m[3]) > 60_000) {
                best = d; key = "r" + m[3];
                text = "\u26A0 " + m[0] + " reported by you, " + Ui.distance(d, prefs.mph()); spoken = m[0] + " reported ahead";
            }
        }
        if (key != null && speed > 3 && announced.add(key) && prefs.voice()) say(spoken);
        return text;
    }

    /** distance in metres if the point is within range and in front of us, otherwise -1 */
    private double ahead(double lat, double lon, double range) {
        double d = Geo.distance(last.getLatitude(), last.getLongitude(), lat, lon);
        if (d > range) return -1;
        if (headingValid && d > 60) {
            double b = Geo.bearing(last.getLatitude(), last.getLongitude(), lat, lon);
            if (Math.abs(((b - heading + 540) % 360) - 180) > 40) return -1;
        }
        return d;
    }

    private List<String[]> reports() {
        List<String[]> out = new ArrayList<>();
        for (String r : prefs.reports().split(";")) {
            String[] m = r.split(",");
            if (m.length != 4) continue;
            long age = System.currentTimeMillis() - Long.parseLong(m[3]);
            // police move on, potholes stay for a while
            if (age < (m[0].equals("Police") ? 7_200_000L : 30L * 86_400_000L)) out.add(m);
        }
        return out;
    }

    private void reportDialog() {
        if (last == null) { toast("Waiting for GPS"); return; }
        Location here = new Location(last);
        String[] kinds = {"Police", "Object on road", "Pothole", "Road closed"};
        new AlertDialog.Builder(this).setTitle("Report at this spot").setItems(kinds, (d, i) -> {
            StringBuilder b = new StringBuilder();
            List<String[]> all = reports();
            for (int k = Math.max(0, all.size() - 80); k < all.size(); k++) b.append(String.join(",", all.get(k))).append(';');
            long when = System.currentTimeMillis();
            b.append(kinds[i]).append(',').append(here.getLatitude()).append(',').append(here.getLongitude()).append(',').append(when).append(';');
            prefs.edit().putString("reports", b.toString()).apply();
            toast("Saved. You will be warned next time you approach.");
        }).show();
    }

    /** the compact four-step risk indicator; grey when the picture is stale, with lane trouble said plainly */
    private void showRisk(boolean seeing, int level, long now) {
        if (!prefs.risk()) { riskChip.setVisibility(View.GONE); risk.reset(); return; }
        int lvl = risk.update(now, seeing ? Risk.fromAdvice(level) : Risk.NORMAL);
        String lane = laneHealth.unavailable ? "  \u2022  LANE DETECTION UNAVAILABLE" : "";
        if (!seeing) { riskChip.setText("\u25CF RISK UNKNOWN: camera data is stale" + lane); riskChip.setTextColor(Ui.DIM); }
        else {
            riskChip.setText("\u25CF RISK " + Risk.name(lvl) + lane);
            riskChip.setTextColor(lvl >= Risk.CRITICAL ? Ui.RED : lvl == Risk.WARNING ? Ui.AMBER : lvl == Risk.ADVISORY ? Ui.BLUE : Ui.GREEN);
        }
        riskChip.setVisibility(View.VISIBLE);
    }

    private java.io.File eventFile() { return new java.io.File(getFilesDir(), "events.tsv"); }

    /** notes a serious hazard with its place, speed and numbers, and keeps the clip it happened in */
    private void logHazard(Safety.Event event, Advisor.Advice advice, long now) {
        int level = event != null ? event.level : advice.level;
        if (level < Advisor.WARN) return;
        String text = event != null ? event.text : advice.text;
        String code = event != null ? event.code : "adv:" + text.replaceAll("[0-9.]+", "");
        Long before = loggedAt.get(code);
        if (before != null && now - before < 12000) return;
        loggedAt.put(code, now);
        if (EventLog.keepsClip(code, level) && camera != null) {
            if (camera.lockClip() && recSeconds > 100) lockNext = true;
        }
        EventLog.Entry e = new EventLog.Entry();
        e.time = System.currentTimeMillis();
        if (last != null) { e.lat = last.getLatitude(); e.lon = last.getLongitude(); }
        e.speed = speed; e.code = code; e.text = text; e.risk = Risk.name(Risk.fromAdvice(level));
        if (lead != null) {
            if (!Float.isNaN(lead.ttc)) e.ttc = lead.ttc;
            if (!Float.isNaN(lead.distance)) e.distance = lead.distance;
            e.confidence = lead.score;
        }
        e.clip = camera == null ? "" : camera.currentClip();
        String line = EventLog.line(e) + "\n";
        logWriter.execute(() -> {
            try {
                java.io.File f = eventFile();
                if (f.length() > 300_000) {
                    String all = new String(java.nio.file.Files.readAllBytes(f.toPath()), "UTF-8");
                    String[] rows = all.split("\n");
                    StringBuilder keep = new StringBuilder();
                    for (int i = Math.max(0, rows.length - 1000); i < rows.length; i++) keep.append(rows[i]).append('\n');
                    java.nio.file.Files.write(f.toPath(), keep.toString().getBytes("UTF-8"));
                }
                try (java.io.FileOutputStream o = new java.io.FileOutputStream(f, true)) { o.write(line.getBytes("UTF-8")); }
            } catch (Exception ex) { android.util.Log.w("BMWDash", "event log", ex); }
        });
    }

    /** the drive review: hazards in order, newest first */
    private void eventsDialog() {
        List<EventLog.Entry> list = new ArrayList<>();
        try {
            java.io.File f = eventFile();
            if (f.exists()) list = EventLog.parse(new String(java.nio.file.Files.readAllBytes(f.toPath()), "UTF-8"), 150);
        } catch (Exception ex) { android.util.Log.w("BMWDash", "event read", ex); }
        if (list.isEmpty()) {
            new AlertDialog.Builder(this).setTitle("Drive events")
                    .setMessage(prefs.eventLog() ? "No hazards noted yet." : "Turn on \"Event log\" in Extras to note hazards with place, speed and a saved clip.")
                    .setPositiveButton("OK", null).show();
            return;
        }
        final List<EventLog.Entry> shown = list;
        boolean mph = prefs.mph();
        SimpleDateFormat fmt = new SimpleDateFormat("MMM d  HH:mm:ss", Locale.US);
        String[] rows = new String[list.size()];
        for (int i = 0; i < rows.length; i++) {
            EventLog.Entry e = list.get(i);
            rows[i] = fmt.format(new Date(e.time)) + "  \u2022  " + e.risk + "\n" + e.text + "  \u2022  " + Ui.speed(e.speed, mph) + " " + Ui.unit(mph);
        }
        new AlertDialog.Builder(this).setTitle("Drive events (newest first)")
                .setItems(rows, (d, which) -> eventDetail(shown.get(which)))
                .setNegativeButton("Close", null)
                .setNeutralButton("Clear all", (d, w) -> new AlertDialog.Builder(this).setMessage("Clear the event list? Saved clips stay.")
                        .setPositiveButton("Clear", (d2, w2) -> eventFile().delete()).setNegativeButton("Cancel", null).show())
                .show();
    }

    private void eventDetail(EventLog.Entry e) {
        boolean mph = prefs.mph();
        StringBuilder b = new StringBuilder();
        b.append(new SimpleDateFormat("EEE MMM d, HH:mm:ss", Locale.US).format(new Date(e.time))).append("\n");
        b.append("Risk: ").append(e.risk).append("\nSpeed: ").append(Ui.speed(e.speed, mph)).append(' ').append(Ui.unit(mph));
        if (!Double.isNaN(e.distance)) b.append("\nLead distance: about ").append(Ui.range(e.distance, mph));
        if (!Double.isNaN(e.ttc)) b.append("\nEstimated time to contact: about ").append(String.format(Locale.US, "%.1f s", e.ttc));
        if (!Double.isNaN(e.confidence)) b.append("\nDetection confidence: ").append(Math.round(e.confidence * 100)).append("%");
        b.append("\nClip: ").append(e.clip.isEmpty() ? "none (not recording)" : e.clip + " in Movies/BMWDash");
        b.append("\n\nDistances and times are estimates from one camera.");
        AlertDialog.Builder ab = new AlertDialog.Builder(this).setTitle(e.text).setMessage(b.toString()).setPositiveButton("OK", null);
        if (!Double.isNaN(e.lat) && !Double.isNaN(e.lon))
            ab.setNeutralButton("Show place", (d, w) -> launch(new Intent(Intent.ACTION_VIEW, Uri.parse("geo:" + e.lat + "," + e.lon + "?q=" + e.lat + "," + e.lon))));
        ab.show();
    }

    /** Drive mode: satellite map following the car, with live traffic and cameras along the road */
    private void openDrive() {
        if (drive == null) {
            drive = new DrivePanel(this, prefs, this::closeDrive);
            screenRoot.addView(drive, 1, new FrameLayout.LayoutParams(-1, -1));
        }
        drive.setVisibility(View.VISIBLE);
        drive.active(true);
        if (last != null) drive.location(last.getLatitude(), last.getLongitude(), heading, speed);
        refresh();
    }

    private void closeDrive() {
        if (drive == null) return;
        drive.active(false);
        drive.setVisibility(View.GONE);
        map.maxFps(10);
    }

    private void tripDialog() {
        Safety.Trip t = safety.trip;
        boolean mph = prefs.mph();
        new AlertDialog.Builder(this).setTitle("Safety score: " + t.score() + " / 100").setMessage(String.format(Locale.US,
                "Distance: %s\nDriving time: %d min\nTop speed: %d %s\nTime over the limit: %d s\nTime following too close: %d s\nHard brakes: %d\nCollision warnings: %d",
                Ui.distance(t.meters, mph), Math.round(t.movingSec / 60), Ui.speed(t.topSpeed, mph), Ui.unit(mph),
                Math.round(t.speedingSec), Math.round(t.closeSec), t.hardBrakes, t.collisionWarnings))
                .setPositiveButton("OK", null).show();
    }

    private void show(int level, String text, String speak, boolean aloud, long now) {
        adviceBar.setText(text);
        CarBridge.alertLevel = level; CarBridge.alertText = text;
        String key = level + text.replaceAll("[0-9.]+", "");
        if (!key.equals(adviceSeen)) { adviceSeen = key; adviceSince = now; }
        // clean screen: danger stays, other messages are shown briefly and then get out of the way
        boolean showing = !prefs.cleanScreen() || level == Advisor.DANGER || speed <= .7 && level >= Advisor.WARN
                || now - adviceSince < (level == Advisor.WARN ? 6000 : 4000);
        adviceBar.setVisibility(showing ? View.VISIBLE : View.GONE);
        if (level != lastLevel) {
            int col = level == Advisor.DANGER ? Ui.RED : level == Advisor.WARN ? Ui.AMBER : level == Advisor.GOOD ? Ui.GREEN : Ui.BLUE;
            GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                    new int[]{(col & 0x00FFFFFF) | 0xF0000000, Color.argb(220, Color.red(col) / 4, Color.green(col) / 4, Color.blue(col) / 4)});
            g.setCornerRadius(dp(18)); g.setStroke(dp(1.5f), col);
            adviceBar.setBackground(g);
            if (level == Advisor.DANGER) {
                ObjectAnimator an = ObjectAnimator.ofFloat(adviceBar, "alpha", 1f, .35f, 1f);
                an.setDuration(400); an.setRepeatCount(3); an.start();
            }
            lastLevel = level;
        }
        if (speak != null && aloud) {
            long wait = speak.equals(lastSpeech) ? (level == Advisor.DANGER ? 4000 : 20000) : 2500;
            if (now - lastSpoke > wait) {
                lastSpoke = now; lastSpeech = speak;
                if (level == Advisor.DANGER && tone != null) tone.startTone(ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD, 600);
                if (prefs.voice()) say(speak);
            }
        }
    }

    private void sosDialog(boolean crash) {
        if (isFinishing() || (sos != null && sos.isShowing())) return;
        String number = prefs.sosNumber();
        AlertDialog.Builder b = new AlertDialog.Builder(this)
                .setTitle(crash ? "Hard crash detected. Are you OK?" : "Emergency")
                .setMessage(number.isEmpty() ? "Add an emergency contact in Setup to text your location."
                        : "Text your location to " + number + " or call 911.")
                .setPositiveButton("Call 911", (d, w) -> launch(new Intent(Intent.ACTION_DIAL, Uri.parse("tel:911"))))
                .setNegativeButton("I'm OK", null);
        if (!number.isEmpty()) b.setNeutralButton("Text contact", (d, w) -> {
            Intent i = new Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:" + Uri.encode(number)));
            i.putExtra("sms_body", "I need help. " + (last == null ? "Location unknown."
                    : "My location: https://maps.google.com/?q=" + last.getLatitude() + "," + last.getLongitude()));
            launch(i);
        });
        sos = b.show();
        if (crash) {
            say("Hard crash detected. Are you O K? Tap call 9 1 1 if you need help.");
            if (tone != null) tone.startTone(ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD, 1500);
        }
    }

    private void launch(Intent i) {
        try { startActivity(i); } catch (RuntimeException e) { toast("No app available for that"); }
    }

    private void cycleNight() {
        prefs.edit().putInt("night", (prefs.night() + 1) % 4).apply();
        showNightLabel();
        applyNight();
    }
    private void showNightLabel() {
        String[] names = {"Auto", "Day", "Night", "Green"};
        nightButton.setText("\uD83C\uDF19 " + names[prefs.night()]);
    }
    private void applyNight() {
        int m = prefs.night();
        int view = m == 0 ? (autoDark ? 1 : 0) : m - 1;
        if (camera != null) camera.setNight(view > 0);
        boolean clear = weatherKind() != Conditions.CLEAR;
        if (view != nightShown || clear != clearShown) { nightShown = view; clearShown = clear; NightView.apply(preview, view, clear); }
    }

    private void say(String s) { if (ttsReady) tts.speak(s, TextToSpeech.QUEUE_FLUSH, null, "dash"); }

    // ---------------------------------------------------------------- routes

    private String spokenStep = "";

    private void guidance(Advisor.Input in, boolean fresh) {
        turnDistNow = Double.NaN; turnDirNow = 0;
        if (routes.isEmpty() || last == null) { turnBar.setVisibility(View.GONE); showGuide(null); return; }
        RoadData.Route r = routes.get(selected);
        double[] pr = Geo.project(r.points, last.getLatitude(), last.getLongitude());
        double remaining = Math.max(0, r.meters - pr[1]), secs = r.seconds * remaining / Math.max(1, r.meters);
        String eta = new SimpleDateFormat("h:mm a", Locale.US).format(new Date(System.currentTimeMillis() + (long) (secs * 1000)));
        etaChip.setText("ETA " + eta + "  •  " + Math.max(1, Math.round(secs / 60)) + " min  •  " + Ui.distance(remaining, prefs.mph()) + "   ✕");
        if (remaining < 35 && fresh) { say("You have arrived"); clearRoute(); return; }
        ArRenderer.Guide ar = new ArRenderer.Guide();
        ar.route = r.points; ar.along = pr[1]; ar.offRoute = pr[0]; ar.fixTime = lastFixTime;
        ar.speed = fresh ? speed : 0;
        ar.heading = headingValid && speed > 3 ? heading : Double.NaN;
        for (RoadData.Step s : r.steps) {
            if (s.along <= pr[1] + 12) continue;
            ar.turnAlong = s.along; ar.direction = s.direction;
            turnDistNow = s.along - pr[1]; turnDirNow = s.direction;
            ar.label = Ui.distance(s.along - pr[1], prefs.mph()) + (s.direction < 0 ? "  LEFT" : s.direction > 0 ? "  RIGHT" : "  AHEAD");
            break;
        }
        showGuide(ar);
        for (RoadData.Step s : r.steps) {
            if (s.along <= pr[1] + 12) continue;
            double d = s.along - pr[1];
            String arrow = s.direction < 0 ? "⬅ " : s.direction > 0 ? "➡ " : "⬆ ";
            // big arrow and distance, small street name: readable at a glance
            String big = arrow + Ui.distance(d, prefs.mph());
            boolean brief = prefs.cleanScreen() && speed > 3;
            android.text.SpannableString card = new android.text.SpannableString(big + (brief ? "   " : "\n") + s.text);
            card.setSpan(new android.text.style.RelativeSizeSpan(1.35f), 0, big.length(), 0);
            turnBar.setText(card);
            turnBar.setMaxLines(brief ? 2 : 3);
            map.nextTurn(Geo.slice(r.points, Math.max(0, s.along - 50), s.along + 40), d);
            turnBar.setVisibility(View.VISIBLE);
            in.turnDirection = s.direction; in.turnMeters = d;
            String id = s.along + (d < 90 ? "near" : "far");
            if (fresh && prefs.voice() && d < Math.max(300, speed * 15) && !id.equals(spokenStep)) {
                spokenStep = id;
                say(d < 90 ? s.text : "In " + Ui.distance(d, prefs.mph()).replace(" mi", " miles").replace(" ft", " feet") + ", " + s.text);
            }
            return;
        }
        turnBar.setVisibility(View.GONE);
    }

    /** 3D View on or off. The camera keeps seeing and recording either way. */
    private void showViewMode() {
        if (roadView == null) return;
        boolean on = prefs.view3d() && !calibrating;
        roadView.setVisibility(on ? View.VISIBLE : View.GONE);
        overlay.setVisibility(on ? View.INVISIBLE : View.VISIBLE);
        view3dButton.setText(prefs.view3d() ? "\u25C9 3D View ON" : "\u25CB 3D View OFF");
        view3dButton.setAlpha(prefs.view3d() ? 1f : .75f);
    }

    private static final String[] EXTRA_NAMES = {
            "Car make and model (needs an AI key)", "Driver prediction: warns a car may move into your lane",
            "3D view instead of the camera picture", "Route drawn on the camera", "Weather outlook and bridge-ice alerts",
            "Rain and snow radar on the map (US)", "Traffic colours on the map (needs a TomTom key)",
            "Parking spaces: shows a gap between parked cars when driving slowly",
            "Risk level (Normal to Critical), traffic-slowing warning, predicted paths, lane-unavailable notice",
            "Event log: notes each serious hazard and saves its clip (see Events)"};

    /** each extra is its own switch; all are off until chosen, and they pause by themselves if the phone falls behind */
    private void extrasDialog() {
        boolean[] on = new boolean[Prefs.KEYS.length];
        for (int i = 0; i < on.length; i++) on[i] = prefs.chosen(Prefs.KEYS[i]);
        new AlertDialog.Builder(this).setTitle("Extras (off keeps the road check fastest)")
                .setMultiChoiceItems(EXTRA_NAMES, on, (d, i, checked) -> on[i] = checked)
                .setPositiveButton("Apply", (d, w) -> {
                    android.content.SharedPreferences.Editor e = prefs.edit();
                    for (int i = 0; i < on.length; i++) e.putBoolean(Prefs.KEYS[i], on[i]);
                    e.apply();
                    Prefs.paused = false;
                    showExtrasLabel(); showViewMode(); showArLabel(); map.loadStyle(); refresh();
                }).setNegativeButton("Cancel", null).show();
    }

    private void showExtrasLabel() {
        if (extrasButton == null) return;
        int n = 0;
        for (String k : Prefs.KEYS) if (prefs.chosen(k)) n++;
        extrasButton.setText(n == 0 ? "\u2726 Extras" : Prefs.paused ? "\u2726 Extras paused" : "\u2726 Extras " + n);
        extrasButton.setAlpha(n > 0 && !Prefs.paused ? 1f : .75f);
    }

    private void showArLabel() {
        boolean on = prefs.arRoute();
        arButton.setText(on ? "\u25C9 3D route ON" : "\u25CB 3D route OFF");
        arButton.setAlpha(on ? 1f : .75f);
    }

    private void showGuide(ArRenderer.Guide g) {
        arButton.setVisibility(g == null ? View.GONE : View.VISIBLE);
        guideNow = prefs.arRoute() ? g : null;
        if (g != null) g.compact = prefs.cleanScreen();
        overlay.guide(prefs.arRoute() ? g : null, camera == null ? .65f : camera.focal(), prefs.horizon(), prefs.center(), prefs.cameraHeight());
    }

    private void checkOffRoute() {
        if (routes.isEmpty() || destination == null || last == null || speed < 4) { offRoute = 0; return; }
        double off = Geo.project(routes.get(selected).points, last.getLatitude(), last.getLongitude())[0];
        offRoute = off > 80 ? offRoute + 1 : 0;
        if (offRoute > 5 && SystemClock.elapsedRealtime() - lastRoute > 20000) {
            offRoute = 0;
            say("Rerouting");
            loadRoutes(destination[0], destination[1], false);
        }
    }

    private void routeTo(double lat, double lon) {
        if (last == null) { toast("Waiting for GPS before routing"); return; }
        toast("Finding the best roads…");
        loadRoutes(lat, lon, true);
    }

    private void loadRoutes(double lat, double lon, boolean overview) {
        lastRoute = SystemClock.elapsedRealtime();
        destination = new double[]{lat, lon};
        data.routes(last.getLatitude(), last.getLongitude(), lat, lon, list -> {
            if (destination == null || destination[0] != lat || destination[1] != lon) return;
            if (list == null || list.isEmpty()) { toast("No route found. Check your connection."); return; }
            routes = list; selected = 0;
            for (int i = 1; i < list.size(); i++) if (list.get(i).seconds < list.get(selected).seconds) selected = i;
            map.routes(routes, selected, destination, overview);
            routeCards();
            if (overview) handler.postDelayed(() -> { if (!routes.isEmpty()) map.followCar(); }, 9000);
            refresh();
        });
    }

    private void routeCards() {
        routeRow.removeAllViews();
        double fastest = Double.MAX_VALUE, shortest = Double.MAX_VALUE;
        for (RoadData.Route r : routes) { fastest = Math.min(fastest, r.seconds); shortest = Math.min(shortest, r.meters); }
        for (int i = 0; i < routes.size(); i++) {
            RoadData.Route r = routes.get(i);
            final int idx = i;
            String tag = r.seconds == fastest ? "⚡ FASTEST" : r.meters == shortest ? "↘ SHORTEST" : "ALTERNATE";
            String traffic = !r.liveTraffic ? "typical time" : r.delay > 60 ? "+" + Math.round(r.delay / 60) + " min traffic" : "no delays";
            TextView t = Ui.button(this, tag + "\n" + Math.max(1, Math.round(r.seconds / 60)) + " min  •  " + Ui.distance(r.meters, prefs.mph())
                    + "\n" + traffic + (r.via.isEmpty() ? "" : "\nvia " + r.via), i == selected ? Ui.CYAN : Ui.DIM, () -> {
                selected = idx; map.routes(routes, selected, destination, false); routeCards(); refresh();
            });
            t.setTextSize(11);
            routeRow.addView(t, margins(-2, -2, i == 0 ? 0 : 6));
        }
        etaChip.setOnClickListener(v -> clearRoute());
    }

    private void clearRoute() {
        routes = new ArrayList<>(); destination = null; selected = 0;
        routeRow.removeAllViews();
        turnBar.setVisibility(View.GONE);
        etaChip.setText("Long-press the map or tap Go to");
        showGuide(null);
        map.routes(routes, 0, null, false);
        map.followCar();
    }

    private void openSearch() {
        if (searchPanel == null) searchPanel = new SearchPanel(this, prefs, data, this::routeTo);
        searchPanel.open(last == null ? 0 : last.getLatitude(), last == null ? 0 : last.getLongitude(), last != null, speed > 3);
    }

    @Override protected void onActivityResult(int request, int result, Intent intent) {
        super.onActivityResult(request, result, intent);
        if (request == SearchPanel.VOICE && result == RESULT_OK && intent != null && searchPanel != null) {
            ArrayList<String> said = intent.getStringArrayListExtra(android.speech.RecognizerIntent.EXTRA_RESULTS);
            if (said != null && !said.isEmpty()) searchPanel.heard(said.get(0));
        }
    }

    /** Guidance view: bigger map, calmer screen. Only weights change, so the camera keeps running. */
    private void driveFocus() {
        boolean nav = !routes.isEmpty();
        if (nav != navShown) { navShown = nav; weights(); map.navigation(nav); }
        boolean calm = nav && speed > 3 && !calibrating;
        boolean asked = SystemClock.elapsedRealtime() < showButtonsUntil;
        boolean tucked = (prefs.cleanScreen() || prefs.fullCamera()) && speed > 3 && !calibrating && !asked;
        buttonScroll.setVisibility((!calm && !tucked) || asked ? View.VISIBLE : View.GONE);
        routeScroll.setVisibility(calm ? View.GONE : View.VISIBLE);
        boolean slow = camera != null && camera.health() != Load.OK;
        visionChip.setVisibility((calm || prefs.cleanScreen() && speed > 3) && heat < Pace.HOT && !slow ? View.GONE : View.VISIBLE);
        if (tucked) arButton.setVisibility(View.GONE);
        // the switches come back with a tap on the picture
        weatherSwitch.setVisibility(tucked ? View.GONE : View.VISIBLE);
        view3dButton.setVisibility(tucked ? View.GONE : View.VISIBLE);
        signalSize();
    }

    private void signalSize() {
        boolean clean = prefs.cleanScreen();
        android.view.ViewGroup.LayoutParams lp = signalView.getLayoutParams();
        int wide = dp(clean ? 158 : 210), tall = dp(clean ? 36 : 48);
        if (lp.width != wide || lp.height != tall) { lp.width = wide; lp.height = tall; signalView.setLayoutParams(lp); }
    }

    /** The camera gets most of the screen; the Map button picks small, large or hidden. */
    private void weights() {
        Configuration c = getResources().getConfiguration();
        float ratio = c.screenWidthDp / (float) Math.max(1, c.screenHeightDp);
        boolean wide = ratio > 1.35f, square = !wide && ratio > 0.75f;
        int size = prefs.mapSize();
        boolean full = prefs.fullCamera();
        // full camera: only the camera picture stays; the map keeps running, hidden
        gauges.setVisibility(full ? View.GONE : View.VISIBLE);
        side.setVisibility(full ? View.GONE : View.VISIBLE);
        mapPane.setVisibility(full || size == 2 ? View.GONE : View.VISIBLE);
        if (wide) {
            weight(cameraPane, size == 1 ? 1.3f : size == 2 ? 3f : 2.2f); weight(side, 1f);
            weight(gauges, size == 1 ? .6f : .85f); weight(mapPane, size == 1 ? 1.3f : 1f);
        } else {
            weight(cameraPane, size == 1 ? 1.2f : square ? 2.1f : 1.8f);
            weight(gauges, square ? .5f : .58f);
            weight(mapPane, size == 1 ? 1f : .55f);
        }
    }

    private void setFull(boolean on) {
        prefs.edit().putBoolean("fullcam", on).apply();
        layoutFull();
        toast(on ? "Full camera. Tap ✕ to go back" : "Normal view");
        refresh();
    }

    /** one place that sets how the screen looks in and out of full camera mode */
    private void layoutFull() {
        boolean full = prefs.fullCamera();
        weights();
        roadChip.setVisibility(full ? View.GONE : View.VISIBLE);
        weatherChip.setVisibility(full ? View.GONE : View.VISIBLE);
        hudSpeed.setVisibility(full ? View.VISIBLE : View.GONE);
        if (!full) hudLimit.setVisibility(View.GONE);
        exitFull.setVisibility(full ? View.VISIBLE : View.GONE);
        // warnings and notices start below the two numbers
        topLpRef.topMargin = full ? dp(90) : dp(8);
        topStack.setLayoutParams(topLpRef);
        FrameLayout.LayoutParams f = (FrameLayout.LayoutParams) focusView.getLayoutParams();
        f.width = dp(full ? 120 : 96); f.height = dp(full ? 164 : 132);
        focusView.setLayoutParams(f);
        cameraPane.requestLayout();
    }

    /** speed and limit as plain numbers; the speed turns red when over the limit */
    private void showHud(boolean fresh, double limit) {
        if (!prefs.fullCamera()) return;
        boolean mph = prefs.mph();
        hudSpeed.setText(fresh ? String.valueOf(Ui.speed(speed, mph)) : "–");
        boolean over = fresh && !Double.isNaN(limit) && speed > limit * 1.03 + 0.5;
        hudSpeed.setTextColor(over ? 0xFFFF5252 : 0xFFFFFFFF);
        if (Double.isNaN(limit)) hudLimit.setVisibility(View.GONE);
        else {
            hudLimit.setText(String.valueOf(Ui.speed(limit, mph)));
            hudLimit.setVisibility(View.VISIBLE);
        }
    }

    @Override public void onFocus(Bitmap crop, String label, int color) {
        focusView.show(crop, label, color);
        // the first light or sign seen is when we look at what lenses the phone offers: reading only, no camera is opened
        if (!lensChecked) {
            lensChecked = true;
            String known = prefs.lensReport();
            if (known.isEmpty() || known.contains("could not")) new Thread(() ->
                    prefs.edit().putString("lensinfo", LensProbe.run(getApplicationContext())).apply(), "lens-probe").start();
        }
    }

    private void openParking() {
        if (searchPanel == null) searchPanel = new SearchPanel(this, prefs, data, this::routeTo);
        searchPanel.openCategory(last == null ? 0 : last.getLatitude(), last == null ? 0 : last.getLongitude(), last != null, speed > 3, "parking");
    }

    /** a possible gap between two parked cars; only a hint, the driver checks by eye */
    private void showParking(boolean seeing, long now) {
        com.zen.bmwdash.core.ParkingSpots.Spot sp = prefs.parking() && seeing ? parking.update(tracks, now, speed) : null;
        if (sp == null) { parkChip.setVisibility(View.GONE); return; }
        boolean mph = prefs.mph();
        parkChip.setText("\uD83C\uDD7F Possible space on the " + (sp.right ? "right" : "left") + ", " + Ui.distance(sp.ahead, mph)
                + " ahead, about " + Ui.distance(sp.length, mph) + " long");
        parkChip.setVisibility(View.VISIBLE);
    }

    private void cycleMap() {
        prefs.edit().putInt("mapsize", (prefs.mapSize() + 1) % 3).apply();
        weights();
        toast(new String[]{"Small map", "Large map", "Map hidden: full camera"}[prefs.mapSize()]);
    }

    private static void weight(View v, float w) {
        if (!(v.getLayoutParams() instanceof LinearLayout.LayoutParams)) return;
        ((LinearLayout.LayoutParams) v.getLayoutParams()).weight = w;
        v.requestLayout();
    }

    // ---------------------------------------------------------------- settings

    private LinearLayout calibrationPanel;

    private void calibrate(boolean on) {
        calibrating = on;
        showViewMode();
        if (calibrationPanel != null) { cameraPane.removeView(calibrationPanel); calibrationPanel = null; }
        overlay.calibration(on, prefs.horizon(), prefs.center(), prefs.hood());
        if (!on) return;
        LinearLayout p = new LinearLayout(this);
        p.setOrientation(LinearLayout.VERTICAL);
        p.setPadding(dp(14), dp(8), dp(14), dp(10));
        p.setBackground(Ui.card(this, 0xEE0D1322, 16, Ui.VIOLET));
        p.addView(Ui.text(this, "Aim the camera (do this while parked)", 14, Ui.TEXT, true));
        slider(p, "Orange line on the horizon", "horizon", prefs.horizon(), .30f, .70f);
        slider(p, "Upright line down your lane centre", "center", prefs.center(), .30f, .70f);
        slider(p, "Blue line just above the hood", "hood", prefs.hood(), .65f, .98f);
        slider(p, "Nudge drawn lane left or right", "laneshift", prefs.laneShift(), -.10f, .10f);
        slider(p, "Nudge 3D route left (-) or right (+), metres", "arshift", prefs.arShift(), -2f, 2f);
        slider(p, "Camera height above road (m)", "height", prefs.cameraHeight(), .8f, 1.8f);
        p.addView(Ui.button(this, "Done", Ui.GREEN, () -> calibrate(false)));
        calibrationPanel = p;
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(Math.min(dp(330), getResources().getDisplayMetrics().widthPixels - dp(24)), -2, Gravity.START | Gravity.CENTER_VERTICAL);
        lp.leftMargin = dp(8);
        ScrollView s = new ScrollView(this);
        s.addView(p);
        LinearLayout holder = new LinearLayout(this);
        holder.addView(s);
        calibrationPanel = holder;
        cameraPane.addView(holder, lp);
    }

    private void slider(LinearLayout p, String label, String key, float value, float min, float max) {
        TextView t = Ui.text(this, String.format(Locale.US, "%s: %.2f", label, value), 11, Ui.DIM, false);
        SeekBar s = new SeekBar(this);
        s.setMax(200);
        s.setProgress(Math.round((value - min) / (max - min) * 200));
        s.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar b, int v, boolean user) {
                if (!user) return;
                float f = min + (max - min) * v / 200f;
                prefs.edit().putFloat(key, f).apply();
                t.setText(String.format(Locale.US, "%s: %.2f", label, f));
                overlay.calibration(true, prefs.horizon(), prefs.center(), prefs.hood());
                overlay.laneShift = prefs.laneShift();
                overlay.routeShift = prefs.arShift() + routeAuto;
            }
            @Override public void onStartTrackingTouch(SeekBar b) { }
            @Override public void onStopTrackingTouch(SeekBar b) { }
        });
        p.addView(t);
        p.addView(s);
    }

    private void settingsDialog() {
        LinearLayout p = new LinearLayout(this);
        p.setOrientation(LinearLayout.VERTICAL);
        p.setPadding(dp(22), dp(8), dp(22), 0);
        p.addView(Ui.text(this, "TomTom API key (live road speed, traffic, incidents). Free at my.tomtom.com", 12, Ui.DIM, false));
        EditText key = secret(prefs.tomtomKey(), "Paste key");
        p.addView(key);
        p.addView(Ui.text(this, "Webcams key for traffic cameras in Drive mode. Free at api.windy.com/keys (shows traffic cameras near your route)", 12, Ui.DIM, false));
        EditText camKey = secret(prefs.camKey(), "Paste Webcams key");
        p.addView(camKey);
        p.addView(Ui.text(this, "AI key for car make and model. A free NVIDIA key (build.nvidia.com, starts nvapi-), a Claude key (sk-ant-\u2026) or a Google Gemini key. A photo of the car ahead is sent to that service.", 12, Ui.DIM, false));
        EditText ai = secret(prefs.aiKey(), "Paste AI key");
        p.addView(ai);
        TextView nvStatus = Ui.text(this, prefs.nvModels(prefs.aiKey()).isEmpty() ? "" : "Using NVIDIA model " + prefs.nvModels(prefs.aiKey()).get(0), 12, Ui.GREEN, false);
        p.addView(Ui.button(this, "Load NVIDIA models, test and keep the right one", Ui.GREEN, () -> {
            // the key typed above is used straight away, as in Zenmazon
            String typed = ai.getText().toString().trim();
            prefs.edit().putString("aikey", typed).apply();
            carId.reset();
            carId.pickNvidiaModel((text, good) -> runOnUiThread(() -> { nvStatus.setText(text); nvStatus.setTextColor(good ? Ui.GREEN : Ui.RED); }));
        }));
        p.addView(nvStatus);
        p.addView(Ui.text(this, "Emergency contact phone number", 12, Ui.DIM, false));
        EditText contact = new EditText(this);
        contact.setInputType(InputType.TYPE_CLASS_PHONE);
        contact.setText(prefs.sosNumber());
        p.addView(contact);
        CheckBox clean = check(p, "Clean screen: small alerts, messages fade, buttons hide while moving (tap the picture to show them)", prefs.cleanScreen());
        CheckBox cool = check(p, "Cool mode: fewer looks at the road (about 7 a second), much less heat. Use when the phone gets hot", prefs.coolMode());
        CheckBox fast = check(p, "Fast detector: about 3 times quicker looks, a little weaker on small, far objects (applies after restarting the app)", prefs.fastDetector());
        CheckBox usbCam = check(p, "USB camera (experimental): use a plugged-in USB camera instead of the phone camera. The phone camera takes over if the USB one stops (applies after restarting the app)", prefs.usbCamera());
        CheckBox usbHd = check(p, "USB camera at 1080p: sharper far-off lights and signs while stopped. Uses more power and heat; falls back to 720p if the camera cannot keep up (applies after restarting the app)", prefs.usbHd());
        CheckBox sharp = check(p, "Sharper night picture (experimental, applies after restarting the app; can slow the preview)", prefs.sharpCamera());
        CheckBox mph = check(p, "Miles per hour", prefs.mph());
        CheckBox voice = check(p, "Spoken alerts and directions", prefs.voice());
        CheckBox auto = check(p, "Start recording when the app opens", prefs.autoRecord());
        CheckBox dark = check(p, "Dark map", prefs.mapDark());
        p.addView(Ui.text(this, "Loop recording storage in GB (locked clips are kept)", 12, Ui.DIM, false));
        EditText gb = new EditText(this);
        gb.setInputType(InputType.TYPE_CLASS_NUMBER);
        gb.setText(String.valueOf(prefs.storageGb()));
        p.addView(gb);
        String lenses = prefs.lensReport();
        p.addView(Ui.text(this, lenses.isEmpty() ? "Lenses: checked the first time a traffic light or sign is seen" : lenses, 11, Ui.DIM, false));
        p.addView(Ui.text(this, "Driver aid only. Distances and lane readings are camera estimates. Keep your eyes on the road and set this up while parked.", 11, Ui.AMBER, false));
        ScrollView s = new ScrollView(this);
        s.addView(p);
        new AlertDialog.Builder(this).setTitle("Setup").setView(s).setPositiveButton("Save", (d, w) -> {
            int g = 8;
            try { g = Math.max(1, Math.min(200, Integer.parseInt(gb.getText().toString().trim()))); } catch (NumberFormatException ignored) { }
            prefs.edit().putString("windykey", camKey.getText().toString().trim()).putBoolean("clean", clean.isChecked()).putBoolean("sharpcam", sharp.isChecked()).putBoolean("fastdet", fast.isChecked()).putBoolean("cool", cool.isChecked()).putBoolean("usbcam", usbCam.isChecked()).putBoolean("usbhd", usbHd.isChecked()).apply();
            showViewMode(); showExtrasLabel();
            prefs.edit().putString("tomtom", key.getText().toString().trim()).putBoolean("mph", mph.isChecked())
                    .putBoolean("voice", voice.isChecked()).putBoolean("autorec", auto.isChecked())
                    .putBoolean("dark", dark.isChecked()).putInt("gb", g)
                    .putString("aikey", ai.getText().toString().trim()).putString("sos", contact.getText().toString().trim()).apply();
            carId.reset();
            data.refreshNow();
            map.loadStyle();
            if (last != null) data.update(last.getLatitude(), last.getLongitude(), heading, headingValid);
            refresh();
        }).setNegativeButton("Cancel", null).show();
    }

    private EditText secret(String value, String hint) {
        EditText e = new EditText(this);
        e.setSingleLine(true);
        // keys show as dots, so a screenshot never gives one away
        e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        e.setTransformationMethod(android.text.method.PasswordTransformationMethod.getInstance());
        e.setText(value); e.setHint(hint);
        return e;
    }

    private CheckBox check(LinearLayout p, String s, boolean v) {
        CheckBox c = new CheckBox(this);
        c.setText(s); c.setChecked(v);
        p.addView(c);
        return c;
    }

    private android.widget.Switch toggle(LinearLayout p, String title, String note, boolean on, java.util.function.Consumer<Boolean> change) {
        android.widget.Switch sw = new android.widget.Switch(this);
        sw.setText(title); sw.setTextSize(15); sw.setChecked(on);
        sw.setPadding(0, Ui.dp(this, 10), 0, 0);
        p.addView(sw);
        if (note != null) p.addView(Ui.text(this, note, 11, Ui.DIM, false));
        sw.setOnCheckedChangeListener((b, v) -> change.accept(v));
        return sw;
    }

    private TextView section(LinearLayout p, String s) {
        TextView t = Ui.text(this, s, 13, Ui.BLUE, true);
        t.setPadding(0, Ui.dp(this, 18), 0, 0);
        p.addView(t);
        return t;
    }

    /** every glasses feature in one place, each switch takes effect when flipped */
    private void glassesDialog() {
        LinearLayout p = new LinearLayout(this);
        p.setOrientation(LinearLayout.VERTICAL);
        int pad = Ui.dp(this, 20); p.setPadding(pad, pad / 2, pad, pad);

        section(p, "META RAY-BAN DISPLAY");
        metaStatusView = Ui.text(this, "Meta glasses: " + meta.getStatus(), 12, Ui.DIM, false);
        p.addView(metaStatusView);
        p.addView(Ui.button(this, "Connect Meta glasses", Ui.BLUE, this::connectMeta));
        android.widget.Switch[] detail = new android.widget.Switch[1];
        toggle(p, "HUD on the glasses", "Speed, limit, next turn, the car ahead and one colour alert. Tap the HUD to lock the clip. About 2.5-3.5 h of glasses battery (estimate)", prefs.metaHud(), v -> {
            prefs.edit().putBoolean("metahud", v).apply();
            meta.hudOn = v; meta.applyHud();
            if (v) connectMeta();
        });
        detail[0] = toggle(p, "Detailed HUD", "Adds road speed now, traffic ahead, ETA, risk level, weather and recording. About 2-3 h (estimate)", prefs.metaDetail(), v -> {
            prefs.edit().putBoolean("metadetail", v).apply(); meta.detailed = v;
        });
        android.widget.Switch[] rokidSw = new android.widget.Switch[1];
        android.widget.Switch metaCamSw = toggle(p, "Use the glasses camera as the dash camera",
                "Portrait 720x1280 over Bluetooth; moves with your head, so distances are estimated from car size only. About 1-1.5 h (estimate). The phone camera takes over if it stops. Applies after restarting the app", prefs.metaCam(), v -> {
            prefs.edit().putBoolean("metacam", v).apply();
            if (v && rokidSw[0] != null && rokidSw[0].isChecked()) rokidSw[0].setChecked(false);
            if (v) connectMeta();
            toast("Restart BMW Dash to switch cameras");
        });

        section(p, "ROKID GLASSES");
        rokidSw[0] = toggle(p, "Use the Rokid camera (live stream)",
                "Phone hotspot on, glasses joined to it; in Hi Rokid choose Live > Custom RTMP: rtmp://" + RokidCamera.localAddress() + ":" + RokidCamera.PORT + "/live, stream key dashcam, H.264. Applies after restarting the app", prefs.rokid(), v -> {
            prefs.edit().putBoolean("rokid", v).apply();
            if (v && metaCamSw.isChecked()) metaCamSw.setChecked(false);
            toast("Restart BMW Dash to switch cameras");
        });

        section(p, "INMO GO3 AND OTHER NOTIFICATION GLASSES");
        toggle(p, "Send alerts as a notification", "Brake, red light, too close, over the limit, lane drift. In the INMO app, allow notifications from BMW Dash", prefs.glasses(), v -> {
            prefs.edit().putBoolean("glasses", v).apply();
            if (v && android.os.Build.VERSION.SDK_INT >= 33 && !granted(Manifest.permission.POST_NOTIFICATIONS))
                requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 2);
            if (!v) glasses.clear();
        });
        toggle(p, "Also send the next turn", "Turn off if you use the glasses' own navigation", prefs.glassesTurns(), v -> prefs.edit().putBoolean("glassturns", v).apply());
        p.addView(Ui.button(this, "Send a test line", Ui.BLUE, () -> {
            if (android.os.Build.VERSION.SDK_INT >= 33 && !granted(Manifest.permission.POST_NOTIFICATIONS))
                requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 2);
            else glasses.test();
        }));
        p.addView(Ui.text(this, "Glanceable only. Keep your eyes on the road; set this up while parked. Battery times are estimates.", 11, Ui.AMBER, false));
        ScrollView sv = new ScrollView(this);
        sv.addView(p);
        new AlertDialog.Builder(this).setTitle("\uD83D\uDC53 Glasses").setView(sv).setPositiveButton("Done", null).show();
    }

    private void connectMeta() {
        if (android.os.Build.VERSION.SDK_INT >= 31 && !granted(Manifest.permission.BLUETOOTH_CONNECT))
            requestPermissions(new String[]{Manifest.permission.BLUETOOTH_CONNECT}, 7);
        else meta.start(this);
    }

    private void lockClip(String message) {
        toast(camera != null && camera.lockClip() ? message : "Start recording first");
    }

    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); }

    // ---------------------------------------------------------------- impact + lifecycle

    @Override public void onSensorChanged(SensorEvent e) {
        float x = e.values[0], y = e.values[1], z = e.values[2];
        if (e.sensor.getType() == Sensor.TYPE_GRAVITY) { gravity[0] = x; gravity[1] = y; gravity[2] = z; return; }
        if (e.sensor.getType() == Sensor.TYPE_GYROSCOPE) {
            // turning about the vertical, whichever way the phone is mounted; positive is to the left
            double g = Math.sqrt(gravity[0] * gravity[0] + gravity[1] * gravity[1] + gravity[2] * gravity[2]);
            if (g > 5) yawRate += 0.1 * ((x * gravity[0] + y * gravity[1] + z * gravity[2]) / g - yawRate);
            return;
        }
        long now = SystemClock.elapsedRealtime();
        if (x * x + y * y + z * z > 24 * 24 && now - lastImpact > 10000) {
            lastImpact = now;
            if (camera != null && camera.lockClip()) toast("Hard impact: clip locked");
        }
        // a very hard hit shortly after driving: offer help (a dropped parked phone does not count)
        if (x * x + y * y + z * z > 40 * 40 && recentSpeed > 5 && now - recentSpeedAt < 8000) {
            recentSpeed = 0;
            sosDialog(true);
        }
    }
    @Override public void onAccuracyChanged(Sensor s, int a) { }

    private final Runnable tick = new Runnable() {
        @Override public void run() { refresh(); handler.postDelayed(this, 1000); }
    };

    @Override protected void onStart() { super.onStart(); map.view.onStart(); if (drive != null && drive.isActive()) drive.view.onStart(); }
    @Override protected void onResume() {
        super.onResume();
        resumed = true;
        map.view.onResume();
        if (drive != null && drive.isActive()) drive.view.onResume();
        if ((prefs.metaHud() || prefs.metaCam()) && meta != null && (android.os.Build.VERSION.SDK_INT < 31 || granted(Manifest.permission.BLUETOOTH_CONNECT))) {
            try { meta.autoStart(this); } catch (Throwable e) { android.util.Log.w("BMWDash", "meta", e); }
        }
        android.os.PowerManager power = getSystemService(android.os.PowerManager.class);
        if (power != null) {
            heat = power.getCurrentThermalStatus();
            thermal = status -> { heat = status; refresh(); };
            power.addThermalStatusListener(getMainExecutor(), thermal);
        }
        if (started && granted(Manifest.permission.CAMERA)) { if (cameraStarted) camera.resume(); else startCamera(); }
        startLocation();
        Sensor a = sensors.getDefaultSensor(Sensor.TYPE_LINEAR_ACCELERATION);
        if (a != null) sensors.registerListener(this, a, SensorManager.SENSOR_DELAY_GAME);
        for (int type : new int[]{Sensor.TYPE_GRAVITY, Sensor.TYPE_GYROSCOPE}) {
            Sensor s = sensors.getDefaultSensor(type);
            if (s != null) sensors.registerListener(this, s, SensorManager.SENSOR_DELAY_GAME);
        }
        handler.post(tick);
    }
    @Override protected void onPause() {
        resumed = false;
        handler.removeCallbacks(tick);
        sensors.unregisterListener(this);
        locations.removeUpdates(this);
        locationOn = false;
        android.os.PowerManager power = getSystemService(android.os.PowerManager.class);
        if (power != null && thermal != null) power.removeThermalStatusListener(thermal);
        thermal = null;
        if (camera != null) camera.pause();
        glasses.clear();
        map.view.onPause();
        if (drive != null && drive.isActive()) drive.view.onPause();
        super.onPause();
    }
    @Override protected void onStop() { map.view.onStop(); if (drive != null && drive.isActive()) drive.view.onStop(); super.onStop(); }
    @Override public void onLowMemory() { super.onLowMemory(); map.view.onLowMemory(); }
    @Override protected void onSaveInstanceState(@NonNull Bundle out) { super.onSaveInstanceState(out); map.view.onSaveInstanceState(out); }
    @Override protected void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        if (camera != null) camera.close();
        data.close();
        carId.close();
        if (tts != null) tts.shutdown();
        if (tone != null) tone.release();
        if (glasses != null) glasses.clear();
        if (meta != null) meta.release();
        map.view.onDestroy();
        if (drive != null) drive.destroy();
        super.onDestroy();
    }
}

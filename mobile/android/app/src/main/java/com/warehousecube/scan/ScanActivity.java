package com.warehousecube.scan;

import android.Manifest;
import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.net.Uri;
import android.opengl.GLSurfaceView;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.InputType;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import com.google.ar.core.ArCoreApk;
import com.google.ar.core.Config;
import com.google.ar.core.Session;
import com.google.ar.core.exceptions.CameraNotAvailableException;
import com.google.ar.core.exceptions.UnavailableDeviceNotCompatibleException;
import com.google.ar.core.exceptions.UnavailableUserDeclinedInstallationException;
import com.warehousecube.scan.link.DeskAddress;
import com.warehousecube.scan.link.DeskClient;
import com.warehousecube.scan.measure.LengthUnit;
import com.warehousecube.scan.measure.ManualBox;
import com.warehousecube.scan.measure.Measurement;
import com.warehousecube.scan.measure.ScanTracker;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * The one screen of the app: the camera with the box drawn on it, and the sheet with the
 * measured size. A size goes nowhere before the user has confirmed it.
 */
public final class ScanActivity extends Activity implements Scanner.Listener {
    /** What a confirmed size is for. */
    private enum Target { NONE, REQUEST, NEW, PALLET }

    private static final int ASK_CAMERA = 1;
    private static final long IDLE_MS = 180_000;
    private static final String[] MANUAL_STEPS = {
        "Aim the mark at a corner of the box where it meets the floor, then Set corner",
        "Now the next corner along the base",
        "Now the third corner of the base",
        "Now a top corner, straight above one of them"};

    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService network = Executors.newSingleThreadExecutor();
    private final Scanner scanner = new Scanner(this);
    private Session session;
    private boolean installAsked, cameraAsked, resumed, arRunning, torchOn, pendingShown;
    private volatile Shown latest;
    private long lastActive;

    private GLSurfaceView surface;
    private OverlayView overlay;
    private TextView hint, targetChip, live, noticeTitle, noticeBody;
    private ProgressBar progress;
    private Button confirm, manual, rescan, torch, connect, noticePrimary, noticeSecondary;
    private View controls, result, notice, manualRow, top;
    private LinearLayout resultBody;
    private Typeface regular, medium, numbers;

    private SharedPreferences prefs;
    private LengthUnit unit = LengthUnit.IN;
    private boolean unitChosen;
    private DeskClient desk;
    private String project;
    private Target target = Target.NONE;
    private String targetId = "", targetTitle = "";
    private boolean fixedTarget;

    // ---- the sheet
    private Measurement measured;
    private boolean adjusting, sending, sent, palletChecked;
    private String note;
    private boolean noteOk;
    private EditText nameField, codeField, quantityField;
    private final EditText[] sizeFields = new EditText[3];
    private String keptName = "", keptCode = "", keptQuantity = "1";

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        setContentView(R.layout.activity_scan);
        prefs = getSharedPreferences("scan", MODE_PRIVATE);
        regular = face("fonts/Geist-Regular.ttf");
        medium = face("fonts/Geist-Medium.ttf");
        numbers = face("fonts/GeistTnum-Medium.ttf");

        surface = findViewById(R.id.surface);
        overlay = findViewById(R.id.overlay);
        hint = findViewById(R.id.hint);
        targetChip = findViewById(R.id.target);
        live = findViewById(R.id.live);
        progress = findViewById(R.id.progress);
        confirm = findViewById(R.id.confirm);
        manual = findViewById(R.id.manual);
        rescan = findViewById(R.id.rescan);
        torch = findViewById(R.id.torch);
        connect = findViewById(R.id.connect);
        controls = findViewById(R.id.controls);
        result = findViewById(R.id.result);
        resultBody = findViewById(R.id.result_body);
        notice = findViewById(R.id.notice);
        noticeTitle = findViewById(R.id.notice_title);
        noticeBody = findViewById(R.id.notice_body);
        noticePrimary = findViewById(R.id.notice_primary);
        noticeSecondary = findViewById(R.id.notice_secondary);
        manualRow = findViewById(R.id.manual_row);
        top = findViewById(R.id.top);
        type(findViewById(R.id.root));
        live.setTypeface(numbers);
        overlay.type(numbers);

        surface.setPreserveEGLContextOnPause(true);
        surface.setEGLContextClientVersion(2);
        surface.setEGLConfigChooser(8, 8, 8, 8, 16, 0);
        surface.setRenderer(scanner);
        surface.setRenderMode(GLSurfaceView.RENDERMODE_CONTINUOUSLY);
        surface.onPause();                              // nothing is drawn before there is a session
        overlay.setOnTouchListener((v, e) -> {
            lastActive = System.currentTimeMillis();
            if (e.getAction() == MotionEvent.ACTION_UP && scanner.mode == Scanner.Mode.SCAN && result.getVisibility() != View.VISIBLE) {
                scanner.tap(e.getX(), e.getY());        // "measure this one"
            }
            return true;
        });

        findViewById(R.id.cancel).setOnClickListener(v -> finish());
        torch.setOnClickListener(v -> {
            torchOn = !torchOn;
            torch.setSelected(torchOn);
            scanner.torch(torchOn);
        });
        connect.setOnClickListener(v -> computer());
        rescan.setOnClickListener(v -> {
            if (scanner.mode == Scanner.Mode.PAIR) {
                mode(Scanner.Mode.SCAN);
            } else {
                scanner.reset();
            }
        });
        manual.setOnClickListener(v -> {
            scanner.reset();
            mode(scanner.mode == Scanner.Mode.MANUAL ? Scanner.Mode.SCAN : Scanner.Mode.MANUAL);
        });
        findViewById(R.id.set_corner).setOnClickListener(v -> scanner.corner(1));
        findViewById(R.id.undo_corner).setOnClickListener(v -> scanner.corner(-1));
        confirm.setOnClickListener(v -> {
            Shown s = latest;
            Measurement m = scanner.mode == Scanner.Mode.MANUAL
                    ? (scanner.manualBox() == null ? null : ManualBox.measurement(scanner.manualBox())) : s == null ? null : s.measurement;
            if (m != null) {
                openResult(m);
            }
        });

        String unitSaved = prefs.getString("unit", null);
        if (unitSaved != null) {
            unit = LengthUnit.of(unitSaved);
            unitChosen = true;
        }
        DeskAddress kept = DeskAddress.parse(prefs.getString("desk", null));
        if (kept != null) {
            desk = new DeskClient(kept);
            target = Target.NEW;
        }
        link(getIntent());
        chip();
        mode(Scanner.Mode.SCAN);
        main.postDelayed(this::poll, 400);
        if (diagnose) {
            scanner.background.probe = true;
            main.postDelayed(this::report, 1500);
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        link(intent);
        chip();
        closeResult();
        scanner.reset();
        mode(Scanner.Mode.SCAN);
    }

    /** The "Scan Box" button of the loader's page: the address of the computer and what the size is for. */
    private void link(Intent intent) {
        Uri uri = intent == null ? null : intent.getData();
        if (uri == null || !"warehousecube".equals(uri.getScheme())) {
            return;
        }
        DeskAddress address = DeskAddress.parse(uri.getQueryParameter("u"));
        if (address == null) {
            toast("The link names no WarehouseCube computer on this network.");
            return;
        }
        desk(address);
        String what = uri.getQueryParameter("t"), id = uri.getQueryParameter("id");
        targetId = id == null ? "" : id;
        fixedTarget = false;
        if ("pallet".equals(what) && !targetId.isEmpty()) {
            target = Target.PALLET;
            targetTitle = targetId;
            fixedTarget = true;
        } else if ("request".equals(what) && !targetId.isEmpty()) {
            target = Target.REQUEST;
            targetTitle = "";
        } else {
            target = Target.NEW;
        }
    }

    private void desk(DeskAddress address) {
        desk = new DeskClient(address);
        prefs.edit().putString("desk", address.base()).apply();
        project = null;
    }

    // ------------------------------------------------------------------ camera, ARCore

    @Override
    protected void onResume() {
        super.onResume();
        resumed = true;
        lastActive = System.currentTimeMillis();
        startAr();
    }

    @Override
    protected void onPause() {
        super.onPause();
        resumed = false;
        stopAr();
    }

    @Override
    protected void onDestroy() {
        main.removeCallbacksAndMessages(null);
        network.shutdownNow();
        if (session != null) {
            session.close();                            // gives the camera and the sensors back
            session = null;
        }
        super.onDestroy();
    }

    private void startAr() {
        if (!resumed || arRunning) {
            return;
        }
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            stage("Waiting for permission to use the camera");
            if (!cameraAsked) {
                cameraAsked = true;
                requestPermissions(new String[] {Manifest.permission.CAMERA}, ASK_CAMERA);
            } else {
                noCamera();
            }
            return;
        }
        if (session == null) {
            try {
                ArCoreApk.Availability a = ArCoreApk.getInstance().checkAvailability(this);
                stage("ARCore on this phone: " + a);
                if (a.isTransient()) {
                    main.postDelayed(this::startAr, 250);
                    return;
                }
                if (a == ArCoreApk.Availability.UNSUPPORTED_DEVICE_NOT_CAPABLE) {
                    unsupported();
                    return;
                }
                if (ArCoreApk.getInstance().requestInstall(this, !installAsked) == ArCoreApk.InstallStatus.INSTALL_REQUESTED) {
                    installAsked = true;                // Google Play shows its own page; onResume comes again afterwards
                    stage("Google Play was asked to install Google Play Services for AR");
                    return;
                }
                session = new Session(this);
                Config config = new Config(session);
                boolean depth = session.isDepthModeSupported(Config.DepthMode.AUTOMATIC);
                config.setDepthMode(depth ? Config.DepthMode.AUTOMATIC : Config.DepthMode.DISABLED);
                config.setPlaneFindingMode(Config.PlaneFindingMode.HORIZONTAL);
                config.setFocusMode(Config.FocusMode.AUTO);
                config.setLightEstimationMode(Config.LightEstimationMode.AMBIENT_INTENSITY);
                config.setUpdateMode(Config.UpdateMode.LATEST_CAMERA_IMAGE);
                session.configure(config);
                scanner.depthSupported = depth;
                scanner.session(session, getWindowManager().getDefaultDisplay().getRotation());
            } catch (UnavailableDeviceNotCompatibleException e) {
                unsupported();
                return;
            } catch (UnavailableUserDeclinedInstallationException e) {
                notice("Google Play Services for AR is needed", "The measuring uses ARCore, which Google installs as \"Google Play Services for AR\". "
                        + "Without it this phone cannot measure a box.", "Install it", () -> {
                            installAsked = false;
                            hideNotice();
                            startAr();
                        }, "Close", this::finish);
                return;
            } catch (Exception e) {
                session = null;
                notice("The measuring could not be started", "ARCore did not start on this phone"
                        + (e.getMessage() == null ? "." : ": " + e.getMessage()) + " Update \"Google Play Services for AR\" in Google Play and try again.",
                        "Try again", () -> {
                            hideNotice();
                            startAr();
                        }, "Close", this::finish);
                return;
            }
        }
        try {
            session.resume();
        } catch (CameraNotAvailableException e) {
            notice("The camera is not available", "Another app may be using the camera. Close it and try again.", "Try again", () -> {
                hideNotice();
                startAr();
            }, "Close", this::finish);
            return;
        }
        surface.onResume();
        arRunning = true;
        hideNotice();
        stage("The camera was started (depth image: " + (scanner.depthSupported ? "yes" : "no") + "). Waiting for its first picture…");
    }

    /** Stop the camera, the sensors and the drawing; the session itself is kept for coming back. */
    private void stopAr() {
        if (!arRunning) {
            return;
        }
        arRunning = false;
        if (torchOn) {
            torchOn = false;
            torch.setSelected(false);
            try {
                Config c = session.getConfig();
                c.setFlashMode(Config.FlashMode.OFF);
                session.configure(c);
            } catch (RuntimeException e) {
                // the session is going to sleep anyway
            }
        }
        surface.onPause();
        session.pause();
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
        if (code == ASK_CAMERA) {
            if (results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) {
                hideNotice();
                startAr();
            } else {
                noCamera();
            }
        }
    }

    private void noCamera() {
        boolean again = shouldShowRequestPermissionRationale(Manifest.permission.CAMERA);
        notice("The camera is needed to measure", "The app measures a box by looking at it with the camera. The picture stays on this phone: "
                + "nothing of it is stored or sent. Without the camera there is nothing the app can do.",
                again ? "Allow the camera" : "Open the app's settings", () -> {
                    if (again) {
                        requestPermissions(new String[] {Manifest.permission.CAMERA}, ASK_CAMERA);
                    } else {
                        cameraAsked = false;
                        startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", getPackageName(), null)));
                    }
                }, "Close", this::finish);
    }

    private void unsupported() {
        notice("This phone cannot measure a box", "The measuring needs ARCore (Google Play Services for AR), which this phone does not support. "
                + "On the loader's page of WarehouseCube a box can still be measured from a photo.", "Close", this::finish, null, null);
    }

    private void notice(String title, String body, String first, Runnable onFirst, String second, Runnable onSecond) {
        noticeTitle.setText(title);
        noticeBody.setText(body);
        noticePrimary.setText(first);
        noticePrimary.setOnClickListener(v -> onFirst.run());
        noticeSecondary.setVisibility(second == null ? View.GONE : View.VISIBLE);
        if (second != null) {
            noticeSecondary.setText(second);
            noticeSecondary.setOnClickListener(v -> onSecond.run());
        }
        notice.setVisibility(View.VISIBLE);
        controls.setVisibility(View.GONE);
        hint.setVisibility(View.GONE);
        progress.setVisibility(View.GONE);
    }

    private void hideNotice() {
        if (notice.getVisibility() == View.VISIBLE) {
            notice.setVisibility(View.GONE);
            hint.setVisibility(View.VISIBLE);
            if (result.getVisibility() != View.VISIBLE) {
                controls.setVisibility(View.VISIBLE);
            }
        }
    }

    // ------------------------------------------------------------------ frames

    @Override
    public void shown(Shown s) {
        latest = s;
        if (!pendingShown) {
            pendingShown = true;
            main.post(() -> {
                pendingShown = false;
                render(latest);
            });
        }
    }

    @Override
    public void failed(String why) {
        if (why != null) {
            main.post(() -> {
                if (arRunning) {
                    stopAr();
                    notice("The camera stopped", why, "Try again", () -> {
                        hideNotice();
                        startAr();
                    }, "Close", this::finish);
                }
            });
        }
    }

    private long troubleShown;
    /** A long press on the line under the buttons at the top shows the state of the drawing there. */
    private final boolean diagnose = !BuildConfig.DIAG_URL.isEmpty();
    private volatile String stageNow = "";

    /** The diagnostic build only: tell the computer that built it how the drawing stands, every two seconds. */
    private void report() {
        Shown s = latest;
        String words = android.os.Build.MANUFACTURER + " " + android.os.Build.MODEL + " Android " + android.os.Build.VERSION.RELEASE
                + " | stage: " + stageNow + " | running " + arRunning + " | surface " + surface.getWidth() + "x" + surface.getHeight() + " vis " + surface.getVisibility()
                + " attached " + surface.isAttachedToWindow() + " hw " + surface.isHardwareAccelerated()
                + " | asked " + scanner.askedFrames + " paused " + scanner.pausedFrames + " | " + (s == null ? "no frame yet" : s.drawing + " | tracking " + s.tracking + " depth " + s.depth + " hint " + s.hint);
        new Thread(() -> {
            try {
                java.net.HttpURLConnection c = (java.net.HttpURLConnection) new java.net.URL(BuildConfig.DIAG_URL).openConnection();
                c.setConnectTimeout(1500);
                c.setReadTimeout(1500);
                c.setDoOutput(true);
                c.getOutputStream().write(words.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                c.getResponseCode();
                c.disconnect();
            } catch (Exception e) {
                // nobody listens: nothing to do
            }
        }).start();
        main.postDelayed(this::report, 2000);
    }

    @Override
    public void trouble(String what) {
        main.post(() -> {
            if (System.currentTimeMillis() - troubleShown > 1000 && !isFinishing()) {
                troubleShown = System.currentTimeMillis();
                live.setText("Fault: " + what);
                stageNow = "Fault: " + what;
            }
        });
    }

    /** Where the start of the camera has got to, shown until the first picture arrives. */
    private void stage(String words) {
        stageNow = words;
        if (latest == null) {
            live.setText(words);
        }
    }

    private void mode(Scanner.Mode mode) {
        scanner.mode = mode;
        boolean byHand = mode == Scanner.Mode.MANUAL, pair = mode == Scanner.Mode.PAIR;
        manualRow.setVisibility(byHand ? View.VISIBLE : View.GONE);
        manual.setVisibility(pair ? View.GONE : View.VISIBLE);
        manual.setText(byHand ? R.string.automatic : R.string.by_hand);
        confirm.setVisibility(pair ? View.GONE : View.VISIBLE);
        rescan.setText(pair ? "Stop looking" : getString(R.string.rescan));
        progress.setVisibility(mode == Scanner.Mode.SCAN ? View.VISIBLE : View.INVISIBLE);
        confirm.setEnabled(false);
        live.setText("");
    }

    private void render(Shown s) {
        if (s == null || isFinishing()) {
            return;
        }
        Scanner.Mode mode = scanner.mode;
        boolean sheet = result.getVisibility() == View.VISIBLE;
        if (diagnose && s.drawing != null) {
            targetChip.setText(s.drawing);
        }
        if (s.corners != null || sheet) {
            lastActive = System.currentTimeMillis();
        } else if (System.currentTimeMillis() - lastActive > IDLE_MS && arRunning) {
            stopAr();
            notice("Paused", "The camera was switched off to spare the battery: no box was in view for three minutes.", "Continue", () -> {
                lastActive = System.currentTimeMillis();
                hideNotice();
                startAr();
            }, "Close", this::finish);
            return;
        }
        overlay.show(s, unit, !sheet && (mode == Scanner.Mode.MANUAL || mode == Scanner.Mode.SCAN && s.corners == null));
        if (sheet) {
            return;                                     // the size on the sheet stands; the picture behind it goes on
        }
        if (mode == Scanner.Mode.PAIR) {
            hint.setText("Point the camera at the code on the computer's screen");
            if (s.code != null) {
                DeskAddress address = DeskAddress.parse(s.code);
                if (address == null) {
                    live.setText("That code is not an address of WarehouseCube");
                } else {
                    desk(address);
                    target = Target.NEW;
                    fixedTarget = false;
                    chip();
                    mode(Scanner.Mode.SCAN);
                    toast("Connected to " + address.shown());
                    poll();
                }
            }
            return;
        }
        if (mode == Scanner.Mode.MANUAL) {
            int set = s.manualPoints == null ? 0 : s.manualPoints.length / 3;
            hint.setText(s.manualRefusal != null ? s.manualRefusal : s.manualDone ? "Check the frame against the box, then confirm" : MANUAL_STEPS[Math.min(3, set)]);
            hint.setTextColor(s.manualRefusal != null ? OverlayView.YELLOW : 0xffe8e9ec);
            confirm.setEnabled(s.manualDone);
            live.setText(s.manualDone ? sizes(s.a, s.b, s.h) : set >= 3 ? base(s.a, s.b) : "");
            return;
        }
        hint.setText(s.hint.text);
        hint.setTextColor(s.state == ScanTracker.State.STABLE ? OverlayView.GREEN : s.state == ScanTracker.State.UNRELIABLE ? OverlayView.RED : 0xffe8e9ec);
        progress.setProgress((int) Math.round(100 * s.progress));
        confirm.setEnabled(s.measurement != null);
        live.setText(s.corners == null ? (s.depth ? "" : "This phone gives no depth: the box needs print or labels to be found")
                : s.measurement == null ? "Measuring…" : sizes(s.measurement.length, s.measurement.width, s.measurement.height));
    }

    private String sizes(double a, double b, double h) {
        return unit.format(Math.max(a, b)) + "  ×  " + unit.format(Math.min(a, b)) + "  ×  " + unit.format(h);
    }

    private String base(double a, double b) {
        return unit.format(Math.max(a, b)) + "  ×  " + unit.format(Math.min(a, b));
    }

    // ------------------------------------------------------------------ the computer

    private void computer() {
        if (desk == null) {
            mode(Scanner.Mode.PAIR);
            return;
        }
        notice("Computer", "Connected to WarehouseCube at " + desk.address().shown() + (project == null || project.isEmpty() ? "" : ", project " + project)
                + ". A size you confirm is sent there.", "Read another code", () -> {
                    hideNotice();
                    mode(Scanner.Mode.PAIR);
                }, "Disconnect", () -> {
                    desk = null;
                    project = null;
                    target = Target.NONE;
                    fixedTarget = false;
                    prefs.edit().remove("desk").apply();
                    chip();
                    hideNotice();
                });
    }

    /** Ask the computer every few seconds whether it waits for a size. */
    private void poll() {
        main.removeCallbacks(pollAgain);
        DeskClient client = desk;
        if (client != null && resumed && !sending) {
            network.execute(() -> {
                DeskClient.State state = client.state();
                main.post(() -> {
                    if (client != desk || isFinishing()) {
                        return;
                    }
                    if (state.ok) {
                        project = state.project;
                        if (!unitChosen && state.lengthUnit != null) {
                            unit = LengthUnit.of(state.lengthUnit);
                        }
                        if (!fixedTarget && result.getVisibility() != View.VISIBLE) {
                            if (state.scan != null) {
                                target = Target.REQUEST;
                                targetId = state.scan.id;
                                targetTitle = state.scan.title == null ? "" : state.scan.title;
                            } else {
                                target = Target.NEW;
                            }
                        }
                        chip(true);
                    } else {
                        chip(false);
                    }
                });
            });
        }
        if (!isFinishing()) {
            main.postDelayed(pollAgain, 3000);
        }
    }

    private final Runnable pollAgain = this::poll;

    private void chip() {
        chip(true);
    }

    private void chip(boolean reached) {
        String words;
        if (desk == null) {
            words = "No computer connected: the size is shown here only";
        } else if (!reached) {
            words = "The computer at " + desk.address().shown() + " is not reached";
        } else {
            words = target == Target.REQUEST ? "For the computer: " + (targetTitle.isEmpty() ? "the size it waits for" : targetTitle)
                    : target == Target.PALLET ? "Measured size of " + targetTitle
                    : "A new line of the freight list" + (project == null || project.isEmpty() ? "" : " · " + project);
        }
        targetChip.setText(words);
        targetChip.setTextColor(desk != null && !reached ? OverlayView.YELLOW : 0xff9a9fa8);
    }

    // ------------------------------------------------------------------ the sheet with the size

    private void openResult(Measurement m) {
        measured = m;
        adjusting = sending = sent = palletChecked = false;
        note = null;
        controls.setVisibility(View.GONE);
        top.setVisibility(View.INVISIBLE);
        result.setVisibility(View.VISIBLE);
        buildResult();
    }

    private void closeResult() {
        keep();
        result.setVisibility(View.GONE);
        top.setVisibility(View.VISIBLE);
        if (notice.getVisibility() != View.VISIBLE) {
            controls.setVisibility(View.VISIBLE);
        }
        hideKeyboard();
    }

    private void keep() {
        if (nameField != null) {
            keptName = nameField.getText().toString();
            keptCode = codeField.getText().toString();
            keptQuantity = quantityField.getText().toString();
        }
    }

    private void buildResult() {
        keep();
        LinearLayout body = resultBody;
        body.removeAllViews();
        nameField = codeField = quantityField = null;
        Measurement m = measured;
        body.addView(text(getString(R.string.result_title), 20, 0xffe8e9ec, medium), wide(0));
        body.addView(text(targetChip.getText().toString(), 13, 0xff9a9fa8, regular), wide(2));

        // the unit
        LinearLayout units = new LinearLayout(this);
        for (LengthUnit u : LengthUnit.values()) {
            Button b = button(u == LengthUnit.IN ? "inches" : u == LengthUnit.FT ? "feet" : u == LengthUnit.CM ? "centimeters" : "meters", false);
            b.setSelected(u == unit);
            b.setTextSize(13);
            b.setPadding(0, 0, 0, 0);
            b.setOnClickListener(v -> {
                if (adjusting && !apply()) {
                    return;
                }
                unit = u;
                unitChosen = true;
                prefs.edit().putString("unit", u.sign).apply();
                buildResult();
            });
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, dp(40), 1);
            p.rightMargin = u == LengthUnit.M ? 0 : dp(6);
            units.addView(b, p);
        }
        body.addView(units, wide(12));

        String[] names = {"Length", "Width", "Height"};
        double[] values = {m.length, m.width, m.height};
        for (int i = 0; i < 3; i++) {
            if (adjusting) {
                EditText field = field(LengthUnit.number(unit.fromMeters(values[i]), unit.places), InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
                field.setGravity(Gravity.RIGHT | Gravity.CENTER_VERTICAL);
                sizeFields[i] = field;
                body.addView(row(names[i] + " (" + unit.sign + ")", field), wide(i == 0 ? 12 : 6));
            } else {
                body.addView(row(names[i], value(unit.format(values[i]))), wide(i == 0 ? 14 : 8));
            }
        }
        if (!adjusting) {
            double v = m.cubicMeters();
            body.addView(row("Volume", value(LengthUnit.number(m.cubicFeet(), 2) + " ft\u00b3")), wide(8));
            body.addView(row("", small(LengthUnit.number(v, 4) + " m\u00b3  ·  " + (unit == LengthUnit.FT || unit == LengthUnit.M ? LengthUnit.IN : unit).formatVolume(v))), wide(0));
            body.addView(row("Scan quality", value(m.quality.label)), wide(8));
            if (m.spread != null) {
                body.addView(text("The looks of this scan lay within ±" + unit.format(m.worstSpread()) + " of each other (" + m.looks
                        + " looks). That says how steady the scan was, not how exact it is: check a box against a tape measure now and then.",
                        13, 0xff9a9fa8, regular), wide(8));
            }
            if (m.quality == Measurement.Quality.LOW) {
                body.addView(callout("The scan was not steady yet when it was confirmed. Scan again and move slowly around the box for a better size.", false), wide(10));
            } else if (m.quality == Measurement.Quality.MANUAL) {
                body.addView(callout("From corners set by hand. The size is as good as the corners were set.", false), wide(10));
            } else if (m.quality == Measurement.Quality.ADJUSTED) {
                body.addView(callout("The numbers were changed by hand after the scan.", false), wide(10));
            }
        }
        if (target == Target.NEW && desk != null && !adjusting && !sent) {
            nameField = field(keptName, InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
            nameField.setHint(R.string.name_hint);
            codeField = field(keptCode, InputType.TYPE_CLASS_TEXT);
            codeField.setHint(R.string.code_hint);
            quantityField = field(keptQuantity, InputType.TYPE_CLASS_NUMBER);
            quantityField.setHint(R.string.quantity_hint);
            body.addView(nameField, wide(14));
            LinearLayout pair = new LinearLayout(this);
            LinearLayout.LayoutParams left = new LinearLayout.LayoutParams(0, dp(48), 2);
            left.rightMargin = dp(8);
            pair.addView(codeField, left);
            pair.addView(quantityField, new LinearLayout.LayoutParams(0, dp(48), 1));
            body.addView(pair, wide(8));
        }
        if (note != null) {
            body.addView(callout(note, noteOk), wide(12));
        }

        if (adjusting) {
            Button applyButton = button("Use these numbers", true);
            applyButton.setOnClickListener(v -> {
                if (apply()) {
                    adjusting = false;
                    hideKeyboard();
                    buildResult();
                }
            });
            body.addView(applyButton, tall(14));
            Button back = button("Back to the scanned size", false);
            back.setOnClickListener(v -> {
                adjusting = false;
                note = null;
                hideKeyboard();
                buildResult();
            });
            body.addView(back, tall(8));
            return;
        }
        Button ok = button(sending ? "Sending…" : target == Target.PALLET && palletChecked ? "Record this size" : getString(R.string.confirm), true);
        ok.setEnabled(!sending && !sent);
        ok.setOnClickListener(v -> send());
        Button next = button(getString(R.string.scan_next), sent);
        next.setOnClickListener(v -> again(true));
        if (sent) {
            body.addView(next, tall(14));
        } else {
            body.addView(ok, tall(14));
        }
        LinearLayout two = new LinearLayout(this);
        Button adjust = button(getString(R.string.adjust), false);
        adjust.setEnabled(!sending && !sent);
        adjust.setOnClickListener(v -> {
            adjusting = true;
            note = null;
            palletChecked = false;
            buildResult();
        });
        Button againButton = button(getString(R.string.scan_again), false);
        againButton.setEnabled(!sending);
        againButton.setOnClickListener(v -> again(false));
        LinearLayout.LayoutParams half = new LinearLayout.LayoutParams(0, dp(52), 1);
        half.rightMargin = dp(8);
        two.addView(adjust, half);
        two.addView(againButton, new LinearLayout.LayoutParams(0, dp(52), 1));
        body.addView(two, wide(8));
        LinearLayout last = new LinearLayout(this);
        if (!sent) {
            LinearLayout.LayoutParams h2 = new LinearLayout.LayoutParams(0, dp(52), 1);
            h2.rightMargin = dp(8);
            last.addView(next, h2);
        }
        Button cancel = button(sent ? "Done" : getString(R.string.cancel), false);
        cancel.setOnClickListener(v -> {
            if (sent && getIntent() != null && getIntent().getData() != null) {
                finish();                               // back to the page that opened the app
            } else {
                closeResult();
            }
        });
        last.addView(cancel, new LinearLayout.LayoutParams(0, dp(52), 1));
        body.addView(last, wide(8));
    }

    /** Take the typed numbers as the size; false, with a note, when they are no sizes. */
    private boolean apply() {
        double[] v = new double[3];
        for (int i = 0; i < 3; i++) {
            try {
                v[i] = unit.toMeters(Double.parseDouble(sizeFields[i].getText().toString().trim().replace(',', '.')));
            } catch (NumberFormatException e) {
                v[i] = Double.NaN;
            }
            if (!(v[i] >= 0.01 && v[i] <= 4.0)) {
                note = "Length, width and height are needed: all three, between 1 cm and 4 m.";
                noteOk = false;
                buildResult();
                return false;
            }
        }
        if (Math.abs(v[0] - measured.length) > 5e-4 || Math.abs(v[1] - measured.width) > 5e-4 || Math.abs(v[2] - measured.height) > 5e-4) {
            measured = measured.adjusted(v[0], v[1], v[2]);
        }
        note = null;
        return true;
    }

    private void again(boolean next) {
        if (next) {
            keptName = keptCode = "";
            keptQuantity = "1";
            nameField = null;
        }
        closeResult();
        scanner.reset();
        if (scanner.mode == Scanner.Mode.MANUAL) {
            mode(Scanner.Mode.MANUAL);
        }
        poll();
    }

    private void send() {
        Measurement m = measured;
        DeskClient client = desk;
        if (client == null || target == Target.NONE) {
            String words = "Length " + unit.format(m.length) + ", width " + unit.format(m.width) + ", height " + unit.format(m.height)
                    + ", volume " + LengthUnit.number(m.cubicFeet(), 2) + " ft\u00b3 (" + LengthUnit.number(m.cubicMeters(), 4) + " m\u00b3)";
            ((ClipboardManager) getSystemService(CLIPBOARD_SERVICE)).setPrimaryClip(ClipData.newPlainText("Box size", words));
            note = "Copied. No computer is connected, so the size is recorded nowhere: tap Computer on the camera screen to connect.";
            noteOk = true;
            sent = true;
            buildResult();
            return;
        }
        keep();
        String name = keptName.trim(), code = keptCode.trim();
        int quantity = 1;
        if (target == Target.NEW) {
            try {
                quantity = Integer.parseInt(keptQuantity.trim());
            } catch (NumberFormatException e) {
                quantity = 0;
            }
            if (name.isEmpty() || quantity < 1 || quantity > 9999) {
                note = name.isEmpty() ? "Give the box a name, so that it can be found in the freight list." : "The quantity is a whole number from 1 to 9999.";
                noteOk = false;
                buildResult();
                return;
            }
        }
        sending = true;
        note = null;
        hideKeyboard();
        buildResult();
        Target what = target;
        String id = targetId;
        boolean check = what == Target.PALLET && !palletChecked;
        int pieces = quantity;
        network.execute(() -> {
            DeskClient.Answer a = what == Target.REQUEST ? client.answerScan(id, m)
                    : what == Target.PALLET ? client.measurePallet(id, m, check) : client.addBox(name, code, pieces, null, m);
            main.post(() -> {
                if (isFinishing() || measured != m) {
                    return;
                }
                sending = false;
                note = a.message;
                noteOk = a.ok;
                if (a.ok && check) {
                    palletChecked = true;               // the computer has said what the plan makes of it; recording is the next tap
                    note = a.message + " Nothing is recorded yet.";
                    noteOk = !a.review;
                } else if (a.ok) {
                    sent = true;
                }
                buildResult();
            });
        });
    }

    // ------------------------------------------------------------------ small things

    private Typeface face(String asset) {
        try {
            return Typeface.createFromAsset(getAssets(), asset);
        } catch (RuntimeException e) {
            return Typeface.DEFAULT;
        }
    }

    private void type(View v) {
        if (v instanceof TextView) {
            ((TextView) v).setTypeface(v instanceof Button ? medium : regular);
        } else if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                type(g.getChildAt(i));
            }
        }
    }

    private int dp(float v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private LinearLayout.LayoutParams wide(int topDp) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        p.topMargin = dp(topDp);
        return p;
    }

    private LinearLayout.LayoutParams tall(int topDp) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(56));
        p.topMargin = dp(topDp);
        return p;
    }

    private TextView text(String words, float sp, int color, Typeface face) {
        TextView t = new TextView(this);
        t.setText(words);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setTypeface(face);
        t.setLineSpacing(dp(2), 1);
        return t;
    }

    private TextView value(String words) {
        TextView t = text(words, 22, 0xffe8e9ec, numbers);
        t.setGravity(Gravity.RIGHT);
        return t;
    }

    private TextView small(String words) {
        TextView t = text(words, 13, 0xff9a9fa8, numbers);
        t.setGravity(Gravity.RIGHT);
        return t;
    }

    private LinearLayout row(String label, View value) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.addView(text(label, 16, 0xff9a9fa8, regular), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        row.addView(value, new LinearLayout.LayoutParams(value instanceof EditText ? dp(150) : ViewGroup.LayoutParams.WRAP_CONTENT,
                value instanceof EditText ? dp(48) : ViewGroup.LayoutParams.WRAP_CONTENT));
        return row;
    }

    private TextView callout(String words, boolean ok) {
        TextView t = text(words, 14, 0xffe8e9ec, regular);
        t.setBackgroundResource(ok ? R.drawable.note_ok : R.drawable.note_warn);
        t.setPadding(dp(12), dp(10), dp(12), dp(10));
        return t;
    }

    private Button button(String words, boolean primary) {
        Button b = new Button(this, null, 0, primary ? R.style.Btn_Primary : R.style.Btn);
        b.setText(words);
        b.setTypeface(medium);
        return b;
    }

    private EditText field(String words, int inputType) {
        EditText e = new EditText(this);
        e.setText(words);
        e.setInputType(inputType);
        e.setSingleLine(true);
        e.setTextSize(17);
        e.setTextColor(0xffe8e9ec);
        e.setHintTextColor(0xff6b7079);
        e.setTypeface(inputType == InputType.TYPE_CLASS_TEXT || (inputType & InputType.TYPE_TEXT_FLAG_CAP_SENTENCES) != 0 ? regular : numbers);
        e.setBackgroundResource(R.drawable.field);
        e.setPadding(dp(12), 0, dp(12), 0);
        e.setMinHeight(dp(48));
        return e;
    }

    private void hideKeyboard() {
        View focus = getCurrentFocus();
        if (focus != null) {
            ((InputMethodManager) getSystemService(INPUT_METHOD_SERVICE)).hideSoftInputFromWindow(focus.getWindowToken(), 0);
        }
    }

    private void toast(String words) {
        android.widget.Toast.makeText(this, words, android.widget.Toast.LENGTH_LONG).show();
    }

    @Override
    public void onBackPressed() {
        if (result.getVisibility() == View.VISIBLE) {
            if (adjusting) {
                adjusting = false;
                buildResult();
            } else {
                closeResult();
            }
        } else if (scanner.mode != Scanner.Mode.SCAN) {
            mode(Scanner.Mode.SCAN);
        } else {
            super.onBackPressed();
        }
    }
}

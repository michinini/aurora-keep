package com.local.aurorakeep;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.graphics.Canvas;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.SurfaceTexture;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.net.TrafficStats;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.Locale;

/**
 * Fullscreen viewer inside Aurora Keep's single task.
 * Uses an opaque TextureView so every committed virtual-display buffer advances onSurfaceTextureUpdated,
 * giving an exact real-time FPS count with zero dumpsys overhead or polling stutter.
 */
public final class SessionActivity extends Activity {
    private static final int MAX_PTRS = 10;
    private static final long MOVE_INTERVAL_MS = 8L;
    // Shizuku user-service startup can take several seconds on cold/low-memory OEM devices.
    private static final long LAUNCH_GRACE_MS = 18_000L;
    private static final int FPS_RING = 256;
    private static final int[] INTERVAL_OPTIONS = {2, 10, 30, 60, 300, 600, 900};
    private static final Typeface TF_MED = Typeface.create("sans-serif-medium", Typeface.NORMAL);
    private static final Typeface TF_REG = Typeface.create("sans-serif", Typeface.NORMAL);

    private final Handler main = new Handler(Looper.getMainLooper());
    private final MotionEvent.PointerProperties[][] propsPool = new MotionEvent.PointerProperties[MAX_PTRS + 1][];
    private final MotionEvent.PointerCoords[][] coordsPool = new MotionEvent.PointerCoords[MAX_PTRS + 1][];
    private final long[] frameTimesNs = new long[FPS_RING];

    private int frameHead = 0;
    private int frameFilled = 0;
    private long lastBufTs = Long.MIN_VALUE;
    private long lastNetBytes = -1L;
    private long lastNetMs = 0L;
    private long netBytesPerSec = 0L;

    private Prefs prefs;
    private FrameLayout root;
    private TextureView textureView;
    private SurfaceTexture activeSt;
    private Surface localSurface;
    private TextView bootLabel;

    private TextView fpsPill;
    private FrameLayout.LayoutParams fpsLp;
    private boolean fpsPillMoved = false;

    private HorizontalScrollView controlScroll;
    private UiKit.GlyphView barTapIcon;
    private TextView barTapText;
    private UiKit.GlyphView barFpsIcon;
    private TextView barFpsText;

    private View passiveDot;
    private ReticleView reticleView;
    private LinearLayout tapEditor;
    private TextView tapStatusTv;
    private TextView tapToggleBtn;
    private TextView[] intervalChips;
    private boolean editingTap = false;

    private FrameLayout curtain;
    private ImageView curtainIcon;
    private TextView curtainAppName;
    private TextView curtainSub;

    private boolean surfaceSent = false;
    private boolean firstFrameRendered = false;
    private Boolean appliedLandscape = null;
    private int appliedBufW = 0;
    private int appliedBufH = 0;
    private long lastMoveMs = 0L;
    private long launchGraceUntilMs = 0L;
    private final Runnable launchTimeout = () -> {
        if (launchGraceUntilMs <= 0L || KeepService.hasActiveSession()) return;
        showLaunchFailure();
    };

    private final Runnable hudTicker = new Runnable() {
        @Override
        public void run() {
            updateHud();
            main.postDelayed(this, 500L);
        }
    };

    private final BroadcastReceiver stateRx = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (intent == null) return;
            if (KeepService.BROADCAST_STATS.equals(intent.getAction())) {
                updateHud();
            } else {
                syncFromService();
            }
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = new Prefs(this);
        if (getIntent() != null && getIntent().getBooleanExtra("launching", false)) {
            launchGraceUntilMs = SystemClock.elapsedRealtime() + LAUNCH_GRACE_MS;
        }
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        for (int c = 1; c <= MAX_PTRS; c++) {
            propsPool[c] = new MotionEvent.PointerProperties[c];
            coordsPool[c] = new MotionEvent.PointerCoords[c];
            for (int i = 0; i < c; i++) {
                propsPool[c][i] = new MotionEvent.PointerProperties();
                coordsPool[c][i] = new MotionEvent.PointerCoords();
            }
        }
        setContentView(buildUi());
        applyImmersive();
        if (launchGraceUntilMs > 0L) main.postDelayed(launchTimeout, LAUNCH_GRACE_MS + 250L);

        IntentFilter filter = new IntentFilter();
        filter.addAction(KeepService.BROADCAST_STATE);
        filter.addAction(KeepService.BROADCAST_STATS);
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(stateRx, filter, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(stateRx, filter);
        }
    }

    @Override
    protected void onStart() {
        super.onStart();
        KeepService svc = KeepService.get();
        if (svc == null || !KeepService.hasActiveSession()) {
            if (SystemClock.elapsedRealtime() >= launchGraceUntilMs) {
                showLaunchFailure();
                return;
            }
        } else {
            launchGraceUntilMs = 0L;
            if (svc.evaluateResumeCurtain()) {
                showResumeCurtain(false);
            } else {
                hideResumeCurtain(false);
                if (hasValidSurface()) {
                    resetFpsCounter();
                    surfaceSent = svc.attachViewerSurface(localSurface, true);
                }
            }
        }
        syncFromService();
        main.removeCallbacks(hudTicker);
        hudTicker.run();
    }

    @Override
    protected void onResume() {
        super.onResume();
        applyImmersive();
    }

    @Override
    protected void onStop() {
        main.removeCallbacks(hudTicker);
        surfaceSent = false;
        KeepService svc = KeepService.get();
        if (svc != null && KeepService.getSnapshot() != null && !isChangingConfigurations()) {
            svc.parkViewerToBackground();
        }
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        main.removeCallbacks(hudTicker);
        main.removeCallbacks(launchTimeout);
        try { unregisterReceiver(stateRx); } catch (Throwable ignored) {}
        releaseLocalSurface();
        super.onDestroy();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) applyImmersive();
    }

    @Override
    public void onBackPressed() {
        if (editingTap) {
            setTapEditorVisible(false);
            return;
        }
        if (controlScroll != null && controlScroll.getVisibility() == View.VISIBLE) {
            controlScroll.setVisibility(View.GONE);
            return;
        }
        if (curtain != null && curtain.getVisibility() == View.VISIBLE) {
            moveTaskToBack(true);
            return;
        }
        KeepService svc = KeepService.get();
        if (svc != null && KeepService.getSnapshot() != null) {
            svc.injectKey(KeyEvent.KEYCODE_BACK);
        } else {
            moveTaskToBack(true);
        }
    }

    private boolean hasValidSurface() {
        return localSurface != null && localSurface.isValid();
    }

    private void releaseLocalSurface() {
        if (localSurface != null) {
            try { localSurface.release(); } catch (Throwable ignored) {}
            localSurface = null;
        }
        activeSt = null;
    }

    private void resetFpsCounter() {
        frameHead = 0;
        frameFilled = 0;
        lastBufTs = Long.MIN_VALUE;
    }

    private void recordRealFrame(long bufTs) {
        if (bufTs != 0L && bufTs == lastBufTs) return;
        lastBufTs = bufTs;
        frameTimesNs[frameHead] = SystemClock.elapsedRealtimeNanos();
        frameHead = (frameHead + 1) % FPS_RING;
        if (frameFilled < FPS_RING) frameFilled++;
        if (!firstFrameRendered) {
            firstFrameRendered = true;
            if (bootLabel != null && bootLabel.getVisibility() == View.VISIBLE) {
                bootLabel.animate().cancel();
                bootLabel.animate().alpha(0f).setDuration(150)
                        .withEndAction(() -> bootLabel.setVisibility(View.GONE)).start();
            }
        }
    }

    private int readMeasuredFps() {
        long cutoff = SystemClock.elapsedRealtimeNanos() - 1_000_000_000L;
        int count = 0;
        for (int i = 0; i < frameFilled; i++) {
            if (frameTimesNs[i] > cutoff) count++;
        }
        return count;
    }

    private String sampleNetSpeed() {
        long rx = TrafficStats.getTotalRxBytes();
        long tx = TrafficStats.getTotalTxBytes();
        if (rx == TrafficStats.UNSUPPORTED || tx == TrafficStats.UNSUPPORTED) return null;
        long total = rx + tx;
        long now = SystemClock.elapsedRealtime();
        if (lastNetBytes >= 0L && total >= lastNetBytes) {
            long dt = now - lastNetMs;
            if (dt >= 400L) {
                netBytesPerSec = ((total - lastNetBytes) * 1000L) / dt;
                lastNetBytes = total;
                lastNetMs = now;
            }
        } else {
            lastNetBytes = total;
            lastNetMs = now;
            netBytesPerSec = 0L;
        }
        if (netBytesPerSec < 1024L * 1024L) {
            return (netBytesPerSec / 1024L) + " KB/s";
        }
        return String.format(Locale.US, "%.1f MB/s", netBytesPerSec / (1024.0 * 1024.0));
    }

    private View buildUi() {
        root = new FrameLayout(this);
        root.setBackgroundColor(0xFF000000);
        root.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            if ((r - l) != (or - ol) || (b - t) != (ob - ot)) {
                fitSurfaceBounds();
                positionTapMarkers();
                clampFpsPill();
            }
        });

        textureView = new TextureView(this);
        textureView.setOpaque(true);
        textureView.setSurfaceTextureListener(new TextureView.SurfaceTextureListener() {
            @Override
            public void onSurfaceTextureAvailable(SurfaceTexture st, int width, int height) {
                releaseLocalSurface();
                activeSt = st;
                KeepProtocol.Snapshot sn = KeepService.getSnapshot();
                KeepService svc = KeepService.get();
                if (sn != null && sn.vdW > 0 && sn.vdH > 0) {
                    st.setDefaultBufferSize(sn.vdW, sn.vdH);
                    appliedBufW = sn.vdW;
                    appliedBufH = sn.vdH;
                } else if (svc != null) {
                    int[] planned = svc.getPlannedDisplaySize();
                    if (planned != null && planned.length >= 2 && planned[0] > 0 && planned[1] > 0) {
                        st.setDefaultBufferSize(planned[0], planned[1]);
                        appliedBufW = planned[0];
                        appliedBufH = planned[1];
                    }
                }
                localSurface = new Surface(st);
                resetFpsCounter();
                if (svc != null) {
                    boolean needCurtain = svc.isCurtainPending() || svc.evaluateResumeCurtain();
                    if (needCurtain) {
                        showResumeCurtain(false);
                        surfaceSent = false;
                        svc.attachViewerSurface(localSurface, false);
                    } else {
                        hideResumeCurtain(false);
                        surfaceSent = svc.attachViewerSurface(localSurface, true);
                    }
                    fitSurfaceBounds();
                    positionTapMarkers();
                }
            }

            @Override
            public void onSurfaceTextureSizeChanged(SurfaceTexture st, int width, int height) {
                if (appliedBufW > 0 && appliedBufH > 0) {
                    try { st.setDefaultBufferSize(appliedBufW, appliedBufH); } catch (Throwable ignored) {}
                }
                positionTapMarkers();
            }

            @Override
            public boolean onSurfaceTextureDestroyed(SurfaceTexture st) {
                surfaceSent = false;
                KeepService svc = KeepService.get();
                if (svc != null && KeepService.getSnapshot() != null && !isChangingConfigurations()) {
                    svc.parkViewerToBackground();
                }
                releaseLocalSurface();
                return true;
            }

            @Override
            public void onSurfaceTextureUpdated(SurfaceTexture st) {
                recordRealFrame(st.getTimestamp());
            }
        });
        textureView.setOnTouchListener(this::handleTouch);
        FrameLayout.LayoutParams sLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        sLp.gravity = Gravity.CENTER;
        root.addView(textureView, sLp);

        String startName = KeepService.getActiveLabel();
        bootLabel = makeText(startName != null ? "Loading " + startName + "..." : "Starting...", 13f, UiKit.TEXT, TF_MED);
        bootLabel.setBackground(UiKit.glassDock(this, 18));
        bootLabel.setPadding(UiKit.dp(this, 18), UiKit.dp(this, 10), UiKit.dp(this, 18), UiKit.dp(this, 10));
        FrameLayout.LayoutParams blLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        blLp.gravity = Gravity.CENTER;
        root.addView(bootLabel, blLp);

        buildFpsPill();
        buildTapMarkersAndEditor();
        buildEdgeControls();
        buildResumeCurtain();
        return root;
    }

    private void buildFpsPill() {
        fpsPill = makeText("0 FPS", 11.2f, UiKit.TEXT, TF_MED);
        fpsPill.setFontFeatureSettings("tnum");
        fpsPill.setBackground(UiKit.glassDock(this, 13));
        fpsPill.setPadding(UiKit.dp(this, 10), UiKit.dp(this, 4), UiKit.dp(this, 10), UiKit.dp(this, 4));
        fpsLp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        fpsLp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
        fpsLp.topMargin = UiKit.dp(this, 12);
        fpsPill.setVisibility(prefs.isShowFps() ? View.VISIBLE : View.GONE);

        final int slop = ViewConfiguration.get(this).getScaledTouchSlop();
        fpsPill.setOnTouchListener(new View.OnTouchListener() {
            float downX, downY;
            int startLeft, startTop;
            boolean dragging;

            @Override
            public boolean onTouch(View v, MotionEvent ev) {
                switch (ev.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        downX = ev.getRawX();
                        downY = ev.getRawY();
                        startLeft = v.getLeft();
                        startTop = v.getTop();
                        dragging = false;
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        float dx = ev.getRawX() - downX;
                        float dy = ev.getRawY() - downY;
                        if (!dragging && (Math.abs(dx) > slop || Math.abs(dy) > slop)) {
                            dragging = true;
                            fpsPillMoved = true;
                            fpsLp.gravity = Gravity.TOP | Gravity.START;
                        }
                        if (dragging) {
                            int pad = UiKit.dp(SessionActivity.this, 8);
                            int maxX = Math.max(pad, root.getWidth() - v.getWidth() - pad);
                            int maxY = Math.max(pad, root.getHeight() - v.getHeight() - pad);
                            fpsLp.leftMargin = Math.max(pad, Math.min(maxX, startLeft + (int) dx));
                            fpsLp.topMargin = Math.max(pad, Math.min(maxY, startTop + (int) dy));
                            v.setLayoutParams(fpsLp);
                        }
                        return true;
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        return dragging;
                }
                return false;
            }
        });
        root.addView(fpsPill, fpsLp);
    }

    private void clampFpsPill() {
        if (!fpsPillMoved || fpsPill == null || root == null) return;
        int pad = UiKit.dp(this, 8);
        int maxX = Math.max(pad, root.getWidth() - fpsPill.getWidth() - pad);
        int maxY = Math.max(pad, root.getHeight() - fpsPill.getHeight() - pad);
        fpsLp.leftMargin = Math.max(pad, Math.min(maxX, fpsLp.leftMargin));
        fpsLp.topMargin = Math.max(pad, Math.min(maxY, fpsLp.topMargin));
        fpsPill.setLayoutParams(fpsLp);
    }

    private void buildTapMarkersAndEditor() {
        int dotSz = UiKit.dp(this, 13);
        passiveDot = new View(this);
        passiveDot.setBackground(UiKit.roundRectStroke(0x4234D399, dotSz * 0.5f, UiKit.dp(this, 1.5f), UiKit.OK));
        passiveDot.setClickable(false);
        passiveDot.setFocusable(false);
        passiveDot.setVisibility(View.GONE);
        FrameLayout.LayoutParams pdLp = new FrameLayout.LayoutParams(dotSz, dotSz);
        pdLp.gravity = Gravity.TOP | Gravity.START;
        root.addView(passiveDot, pdLp);

        int retSz = UiKit.dp(this, 50);
        reticleView = new ReticleView(this);
        reticleView.setVisibility(View.GONE);
        FrameLayout.LayoutParams rLp = new FrameLayout.LayoutParams(retSz, retSz);
        rLp.gravity = Gravity.TOP | Gravity.START;
        reticleView.setOnTouchListener(new View.OnTouchListener() {
            float downX, downY;
            int startLeft, startTop;

            @Override
            public boolean onTouch(View v, MotionEvent ev) {
                int sl = textureView.getLeft();
                int st = textureView.getTop();
                int sw = Math.max(1, textureView.getWidth());
                int sh = Math.max(1, textureView.getHeight());
                switch (ev.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        downX = ev.getRawX();
                        downY = ev.getRawY();
                        startLeft = rLp.leftMargin;
                        startTop = rLp.topMargin;
                        v.animate().scaleX(1.12f).scaleY(1.12f).setDuration(65).start();
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        float cx = Math.max(sl + sw * 0.03f, Math.min(sl + sw * 0.97f, startLeft + retSz * 0.5f + (ev.getRawX() - downX)));
                        float cy = Math.max(st + sh * 0.05f, Math.min(st + sh * 0.95f, startTop + retSz * 0.5f + (ev.getRawY() - downY)));
                        rLp.leftMargin = Math.round(cx - retSz * 0.5f);
                        rLp.topMargin = Math.round(cy - retSz * 0.5f);
                        v.setLayoutParams(rLp);
                        return true;
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        v.animate().scaleX(1f).scaleY(1f).setDuration(100).start();
                        float nx = ((rLp.leftMargin + retSz * 0.5f) - sl) / sw;
                        float ny = ((rLp.topMargin + retSz * 0.5f) - st) / sh;
                        KeepService svc = KeepService.get();
                        KeepProtocol.Snapshot sn = KeepService.getSnapshot();
                        if (svc != null && sn != null) {
                            svc.setAutoTap(sn.autoTapRunning, nx, ny, sn.autoTapIntervalSec);
                        } else {
                            prefs.setTapNorm(nx, ny);
                        }
                        positionTapMarkers();
                        return true;
                }
                return false;
            }
        });
        root.addView(reticleView, rLp);

        tapEditor = new LinearLayout(this);
        tapEditor.setOrientation(LinearLayout.VERTICAL);
        tapEditor.setBackground(UiKit.glassDock(this, 22));
        tapEditor.setPadding(UiKit.dp(this, 14), UiKit.dp(this, 12), UiKit.dp(this, 14), UiKit.dp(this, 12));
        tapEditor.setClickable(true);
        tapEditor.setVisibility(View.GONE);

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(makeText("Auto-tap", 14f, UiKit.TEXT, TF_MED),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        tapStatusTv = makeText("Off", 11.5f, UiKit.TEXT_DIM, TF_REG);
        head.addView(tapStatusTv);
        tapEditor.addView(head);

        TextView hint = makeText("Drag reticle to target", 11.5f, UiKit.TEXT_MUTED, TF_REG);
        hint.setPadding(0, UiKit.dp(this, 2), 0, UiKit.dp(this, 9));
        tapEditor.addView(hint);

        HorizontalScrollView chipScroll = new HorizontalScrollView(this);
        chipScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout chipRow = new LinearLayout(this);
        chipRow.setOrientation(LinearLayout.HORIZONTAL);
        intervalChips = new TextView[INTERVAL_OPTIONS.length];
        for (int i = 0; i < INTERVAL_OPTIONS.length; i++) {
            final int sec = INTERVAL_OPTIONS[i];
            TextView chip = makeText(KeepService.formatInterval(sec), 12f, UiKit.TEXT_DIM, TF_MED);
            chip.setPadding(UiKit.dp(this, 11), UiKit.dp(this, 6), UiKit.dp(this, 11), UiKit.dp(this, 6));
            chip.setOnClickListener(v -> {
                KeepService svc = KeepService.get();
                KeepProtocol.Snapshot sn = KeepService.getSnapshot();
                if (svc != null && sn != null) {
                    svc.setAutoTap(sn.autoTapRunning, sn.tapNormX, sn.tapNormY, sec);
                } else {
                    prefs.setTapIntervalSec(sec);
                }
                refreshTapEditorUi();
            });
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (i > 0) clp.leftMargin = UiKit.dp(this, 6);
            chipRow.addView(chip, clp);
            intervalChips[i] = chip;
        }
        chipScroll.addView(chipRow);
        LinearLayout.LayoutParams csLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        csLp.bottomMargin = UiKit.dp(this, 10);
        tapEditor.addView(chipScroll, csLp);

        LinearLayout btns = new LinearLayout(this);
        btns.setOrientation(LinearLayout.HORIZONTAL);
        btns.setGravity(Gravity.CENTER_VERTICAL);

        TextView testBtn = makeText("Test", 12.5f, UiKit.TEXT, TF_MED);
        testBtn.setGravity(Gravity.CENTER);
        testBtn.setBackground(UiKit.glassDroplet(this, 13));
        testBtn.setPadding(UiKit.dp(this, 14), UiKit.dp(this, 8), UiKit.dp(this, 14), UiKit.dp(this, 8));
        UiKit.addPressFeedback(testBtn);
        testBtn.setOnClickListener(v -> {
            reticleView.animate().scaleX(0.76f).scaleY(0.76f).setDuration(60)
                    .withEndAction(() -> reticleView.animate().scaleX(1f).scaleY(1f).setDuration(110).start()).start();
            KeepService svc = KeepService.get();
            if (svc != null) svc.fireSingleTapNow();
        });
        btns.addView(testBtn);

        tapToggleBtn = makeText("Start", 12.8f, UiKit.ACCENT_INK, TF_MED);
        tapToggleBtn.setGravity(Gravity.CENTER);
        tapToggleBtn.setPadding(UiKit.dp(this, 16), UiKit.dp(this, 8), UiKit.dp(this, 16), UiKit.dp(this, 8));
        UiKit.addPressFeedback(tapToggleBtn);
        tapToggleBtn.setOnClickListener(v -> {
            KeepService svc = KeepService.get();
            KeepProtocol.Snapshot sn = KeepService.getSnapshot();
            if (svc != null && sn != null) {
                svc.setAutoTap(!sn.autoTapRunning, sn.tapNormX, sn.tapNormY, sn.autoTapIntervalSec);
            }
        });
        LinearLayout.LayoutParams ttLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        ttLp.leftMargin = UiKit.dp(this, 8);
        ttLp.rightMargin = UiKit.dp(this, 8);
        btns.addView(tapToggleBtn, ttLp);

        TextView doneBtn = makeText("Done", 12.5f, UiKit.TEXT_DIM, TF_MED);
        doneBtn.setPadding(UiKit.dp(this, 12), UiKit.dp(this, 8), UiKit.dp(this, 12), UiKit.dp(this, 8));
        doneBtn.setOnClickListener(v -> setTapEditorVisible(false));
        btns.addView(doneBtn);

        tapEditor.addView(btns);

        int shortScreen = Math.min(
                getResources().getDisplayMetrics().widthPixels,
                getResources().getDisplayMetrics().heightPixels);
        int editorW = Math.min(UiKit.dp(this, 390), Math.max(UiKit.dp(this, 260), shortScreen - UiKit.dp(this, 24)));
        FrameLayout.LayoutParams teLp = new FrameLayout.LayoutParams(editorW, ViewGroup.LayoutParams.WRAP_CONTENT);
        teLp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
        teLp.bottomMargin = UiKit.dp(this, 18);
        root.addView(tapEditor, teLp);
    }

    private void setTapEditorVisible(boolean show) {
        editingTap = show;
        if (show) {
            controlScroll.setVisibility(View.GONE);
            refreshTapEditorUi();
        }
        tapEditor.setVisibility(show ? View.VISIBLE : View.GONE);
        reticleView.setVisibility(show ? View.VISIBLE : View.GONE);
        positionTapMarkers();
    }

    private void refreshTapEditorUi() {
        KeepProtocol.Snapshot sn = KeepService.getSnapshot();
        boolean running = sn != null && sn.autoTapRunning;
        int curSec = sn != null ? sn.autoTapIntervalSec : prefs.getTapIntervalSec();
        if (running) {
            long rem = sn.nextTapAtMs > 0L ? Math.max(0L, sn.nextTapAtMs - SystemClock.elapsedRealtime()) : 0L;
            tapStatusTv.setText("On · " + sn.tapCount + " · next " + KeepService.formatDuration(rem));
            tapStatusTv.setTextColor(UiKit.OK);
            tapToggleBtn.setText("Pause");
            tapToggleBtn.setTextColor(0xFF1C1404);
            tapToggleBtn.setBackground(UiKit.roundRect(UiKit.WARN, UiKit.dpf(this, 13)));
        } else {
            tapStatusTv.setText("Off");
            tapStatusTv.setTextColor(UiKit.TEXT_DIM);
            tapToggleBtn.setText("Start");
            tapToggleBtn.setTextColor(UiKit.ACCENT_INK);
            tapToggleBtn.setBackground(UiKit.glassWhitePill(this, 13));
        }
        for (int i = 0; i < INTERVAL_OPTIONS.length; i++) {
            boolean active = (INTERVAL_OPTIONS[i] == curSec);
            intervalChips[i].setTextColor(active ? UiKit.OK : UiKit.TEXT_DIM);
            intervalChips[i].setBackground(active
                    ? UiKit.glassOkChip(this, 10)
                    : UiKit.roundRect(0x99191D24, UiKit.dpf(this, 10)));
        }
        if (barTapIcon != null) {
            barTapIcon.setTint(running ? UiKit.OK : UiKit.TEXT);
            barTapText.setTextColor(running ? UiKit.OK : UiKit.TEXT_DIM);
        }
    }

    private void positionTapMarkers() {
        if (textureView == null || passiveDot == null || reticleView == null) return;
        int sw = textureView.getWidth();
        int sh = textureView.getHeight();
        if (sw <= 0 || sh <= 0) return;
        KeepProtocol.Snapshot sn = KeepService.getSnapshot();
        float nx = sn != null ? sn.tapNormX : prefs.getTapNormX();
        float ny = sn != null ? sn.tapNormY : prefs.getTapNormY();
        boolean running = sn != null && sn.autoTapRunning;

        float cx = textureView.getLeft() + nx * sw;
        float cy = textureView.getTop() + ny * sh;

        FrameLayout.LayoutParams rLp = (FrameLayout.LayoutParams) reticleView.getLayoutParams();
        rLp.leftMargin = Math.round(cx - rLp.width * 0.5f);
        rLp.topMargin = Math.round(cy - rLp.height * 0.5f);
        reticleView.setLayoutParams(rLp);

        FrameLayout.LayoutParams pLp = (FrameLayout.LayoutParams) passiveDot.getLayoutParams();
        pLp.leftMargin = Math.round(cx - pLp.width * 0.5f);
        pLp.topMargin = Math.round(cy - pLp.height * 0.5f);
        passiveDot.setLayoutParams(pLp);
        passiveDot.setVisibility((running && !editingTap && curtain.getVisibility() != View.VISIBLE)
                ? View.VISIBLE : View.GONE);
    }

    private void buildEdgeControls() {
        FrameLayout tabWrap = new FrameLayout(this);
        int tabW = UiKit.dp(this, 20);
        int tabH = UiKit.dp(this, 68);
        View pill = new View(this);
        pill.setBackground(UiKit.roundRectStroke(0xB8F2F4F8, UiKit.dpf(this, 4), 1, 0x5A000000));
        FrameLayout.LayoutParams pLp = new FrameLayout.LayoutParams(UiKit.dp(this, 4.5f), UiKit.dp(this, 44));
        pLp.gravity = Gravity.END | Gravity.CENTER_VERTICAL;
        pLp.rightMargin = UiKit.dp(this, 2);
        tabWrap.addView(pill, pLp);

        FrameLayout.LayoutParams twLp = new FrameLayout.LayoutParams(tabW, tabH);
        twLp.gravity = Gravity.END | Gravity.TOP;
        twLp.topMargin = UiKit.dp(this, 104);

        final int slop = ViewConfiguration.get(this).getScaledTouchSlop();
        tabWrap.setOnTouchListener(new View.OnTouchListener() {
            float downY;
            int startTop;
            boolean moved;

            @Override
            public boolean onTouch(View v, MotionEvent ev) {
                switch (ev.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        downY = ev.getRawY();
                        startTop = twLp.topMargin;
                        moved = false;
                        pill.animate().alpha(1f).scaleX(1.3f).setDuration(75).start();
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        float dy = ev.getRawY() - downY;
                        if (!moved && Math.abs(dy) > slop) moved = true;
                        if (moved) {
                            int pad = UiKit.dp(SessionActivity.this, 24);
                            int maxTop = Math.max(pad, root.getHeight() - tabH - pad);
                            twLp.topMargin = Math.max(pad, Math.min(maxTop, startTop + (int) dy));
                            tabWrap.setLayoutParams(twLp);
                        }
                        return true;
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        pill.animate().alpha(0.72f).scaleX(1f).setDuration(115).start();
                        if (!moved && ev.getActionMasked() == MotionEvent.ACTION_UP) {
                            boolean open = controlScroll.getVisibility() != View.VISIBLE;
                            if (open) {
                                refreshTapEditorUi();
                                refreshFpsActionTint();
                            }
                            controlScroll.setVisibility(open ? View.VISIBLE : View.GONE);
                        }
                        return true;
                }
                return false;
            }
        });
        root.addView(tabWrap, twLp);

        controlScroll = new HorizontalScrollView(this);
        controlScroll.setHorizontalScrollBarEnabled(false);
        controlScroll.setBackground(UiKit.glassDock(this, 22));
        controlScroll.setVisibility(View.GONE);

        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(UiKit.dp(this, 6), UiKit.dp(this, 6), UiKit.dp(this, 6), UiKit.dp(this, 6));

        bar.addView(makeBarAction(UiKit.Glyph.HOME, "Home", UiKit.TEXT, () -> {
            controlScroll.setVisibility(View.GONE);
            returnToHome();
        }, false, false));
        bar.addView(makeBarAction(UiKit.Glyph.BACK, "Back", UiKit.TEXT, () -> {
            controlScroll.setVisibility(View.GONE);
            KeepService s = KeepService.get();
            if (s != null) s.injectKey(KeyEvent.KEYCODE_BACK);
        }, false, false));
        bar.addView(makeBarAction(UiKit.Glyph.ROTATE, "Rotate", UiKit.TEXT, () -> {
            controlScroll.setVisibility(View.GONE);
            KeepService s = KeepService.get();
            if (s != null) s.toggleManualRotation();
        }, false, false));
        bar.addView(makeBarAction(UiKit.Glyph.TARGET, "Auto-tap", UiKit.TEXT, () -> {
            setTapEditorVisible(!editingTap);
        }, true, false));
        bar.addView(makeBarAction(UiKit.Glyph.FPS_METER, "FPS", UiKit.TEXT, () -> {
            prefs.setShowFps(!prefs.isShowFps());
            refreshFpsActionTint();
            updateHud();
        }, false, true));
        bar.addView(makeBarAction(UiKit.Glyph.HIDE_BG, "Hide", UiKit.TEXT, () -> {
            controlScroll.setVisibility(View.GONE);
            moveTaskToBack(true);
        }, false, false));
        bar.addView(makeBarAction(UiKit.Glyph.STOP, "Stop", UiKit.DANGER, () -> {
            controlScroll.setVisibility(View.GONE);
            KeepService s = KeepService.get();
            if (s != null) s.stopSessionExplicit(true);
            finish();
        }, false, false));

        controlScroll.addView(bar);
        FrameLayout.LayoutParams cbLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cbLp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
        cbLp.topMargin = UiKit.dp(this, 44);
        cbLp.leftMargin = UiKit.dp(this, 12);
        cbLp.rightMargin = UiKit.dp(this, 12);
        root.addView(controlScroll, cbLp);
    }

    private View makeBarAction(UiKit.Glyph glyph, String label, int tint, Runnable onClick,
                               boolean bindTap, boolean bindFps) {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER);
        col.setPadding(UiKit.dp(this, 11), UiKit.dp(this, 5), UiKit.dp(this, 11), UiKit.dp(this, 5));
        UiKit.GlyphView gv = new UiKit.GlyphView(this, glyph, tint, 17f);
        col.addView(gv, new LinearLayout.LayoutParams(UiKit.dp(this, 24), UiKit.dp(this, 22)));
        TextView tv = makeText(label, 10f, tint == UiKit.TEXT ? UiKit.TEXT_DIM : tint, TF_MED);
        tv.setSingleLine(true);
        tv.setPadding(0, UiKit.dp(this, 2), 0, 0);
        col.addView(tv);
        if (bindTap) { barTapIcon = gv; barTapText = tv; }
        else if (bindFps) { barFpsIcon = gv; barFpsText = tv; }
        UiKit.addPressFeedback(col);
        col.setOnClickListener(v -> onClick.run());
        return col;
    }

    private void refreshFpsActionTint() {
        if (barFpsIcon == null) return;
        boolean on = prefs.isShowFps();
        barFpsIcon.setTint(on ? UiKit.OK : UiKit.TEXT);
        barFpsText.setTextColor(on ? UiKit.OK : UiKit.TEXT_DIM);
    }

    private void updateHud() {
        KeepProtocol.Snapshot sn = KeepService.getSnapshot();
        if (curtain != null && curtain.getVisibility() == View.VISIBLE) {
            fpsPill.setVisibility(View.GONE);
            updateCurtainSubtitle();
            return;
        }
        if (editingTap) refreshTapEditorUi();
        if (sn == null) {
            fpsPill.setVisibility(View.GONE);
            return;
        }
        boolean showFps = prefs.isShowFps();
        boolean runningTap = sn.autoTapRunning;
        if (!showFps && !runningTap) {
            fpsPill.setVisibility(View.GONE);
            return;
        }
        StringBuilder sb = new StringBuilder();
        int color = UiKit.TEXT;
        if (showFps) {
            int fps = readMeasuredFps();
            sb.append(fps).append(" FPS");
            color = fps >= 45 ? UiKit.OK : (fps >= 25 ? UiKit.WARN : UiKit.DANGER);
            String spd = sampleNetSpeed();
            if (spd != null) sb.append(" · ").append(spd);
        }
        if (runningTap) {
            long rem = sn.nextTapAtMs > 0L ? Math.max(0L, sn.nextTapAtMs - SystemClock.elapsedRealtime()) : 0L;
            if (sb.length() > 0) sb.append(" · ");
            sb.append("Tap ").append(KeepService.formatDuration(rem));
            if (!showFps) color = UiKit.OK;
        }
        fpsPill.setText(sb.toString());
        fpsPill.setTextColor(color);
        fpsPill.setVisibility(View.VISIBLE);
    }

    private void returnToHome() {
        surfaceSent = false;
        KeepService svc = KeepService.get();
        if (svc != null) svc.releaseFullscreenForHome();
        Intent home = new Intent(this, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        startActivity(home);
        finish();
        overridePendingTransition(0, 0);
    }

    private void buildResumeCurtain() {
        curtain = new FrameLayout(this);
        curtain.setBackgroundColor(0xCF000000);
        curtain.setVisibility(View.GONE);
        curtain.setClickable(true);
        curtain.setFocusable(true);
        Runnable resumeAction = () -> {
            resetFpsCounter();
            KeepService svc = KeepService.get();
            if (svc != null) {
                surfaceSent = hasValidSurface();
                svc.revealFromCurtain(hasValidSurface() ? localSurface : null);
            }
            hideResumeCurtain(true);
            fitSurfaceBounds();
            positionTapMarkers();
            updateHud();
        };
        curtain.setOnClickListener(v -> resumeAction.run());

        // Fixed readable card width prevents Android from collapsing text width to the icon diameter in landscape
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        card.setBackground(UiKit.glassDock(this, 28));
        card.setPadding(UiKit.dp(this, 24), UiKit.dp(this, 22), UiKit.dp(this, 24), UiKit.dp(this, 18));
        card.setOnClickListener(v -> resumeAction.run());

        LinearLayout headerRow = new LinearLayout(this);
        headerRow.setOrientation(LinearLayout.HORIZONTAL);
        headerRow.setGravity(Gravity.CENTER_VERTICAL);

        int ringSz = UiKit.dp(this, 56);
        FrameLayout badge = new FrameLayout(this);
        badge.addView(new UiKit.PulseRing(this), new FrameLayout.LayoutParams(ringSz, ringSz));
        curtainIcon = new ImageView(this);
        int iconSz = UiKit.dp(this, 34);
        curtainIcon.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), UiKit.dpf(SessionActivity.this, 9));
            }
        });
        curtainIcon.setClipToOutline(true);
        FrameLayout.LayoutParams ciLp = new FrameLayout.LayoutParams(iconSz, iconSz);
        ciLp.gravity = Gravity.CENTER;
        badge.addView(curtainIcon, ciLp);
        LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(ringSz, ringSz);
        bLp.rightMargin = UiKit.dp(this, 16);
        headerRow.addView(badge, bLp);

        LinearLayout copy = new LinearLayout(this);
        copy.setOrientation(LinearLayout.VERTICAL);
        curtainAppName = makeText("Active", 12.2f, UiKit.OK, TF_MED);
        curtainAppName.setSingleLine(true);
        copy.addView(curtainAppName, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView prompt = makeText("Tap to view again", 18.5f, UiKit.TEXT, TF_MED);
        prompt.setLetterSpacing(-0.01f);
        prompt.setSingleLine(true);
        prompt.setPadding(0, UiKit.dp(this, 2), 0, UiKit.dp(this, 2));
        copy.addView(prompt, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        curtainSub = makeText("Still running in background", 12.5f, UiKit.TEXT_DIM, TF_REG);
        curtainSub.setLineSpacing(UiKit.dpf(this, 2f), 1f);
        copy.addView(curtainSub, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        headerRow.addView(copy, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        card.addView(headerRow, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.CENTER_VERTICAL);
        actions.setPadding(0, UiKit.dp(this, 18), 0, 0);

        TextView resumeBtn = makeText("Resume", 13.5f, UiKit.ACCENT_INK, TF_MED);
        resumeBtn.setGravity(Gravity.CENTER);
        resumeBtn.setBackground(UiKit.glassWhitePill(this, 16));
        resumeBtn.setPadding(UiKit.dp(this, 16), UiKit.dp(this, 10), UiKit.dp(this, 16), UiKit.dp(this, 10));
        UiKit.addPressFeedback(resumeBtn);
        resumeBtn.setOnClickListener(v -> resumeAction.run());
        LinearLayout.LayoutParams rBtnLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        rBtnLp.rightMargin = UiKit.dp(this, 8);
        actions.addView(resumeBtn, rBtnLp);

        TextView homeBtn = makeText("Home", 13.2f, UiKit.TEXT, TF_MED);
        homeBtn.setGravity(Gravity.CENTER);
        homeBtn.setBackground(UiKit.glassDroplet(this, 16));
        homeBtn.setPadding(UiKit.dp(this, 16), UiKit.dp(this, 10), UiKit.dp(this, 16), UiKit.dp(this, 10));
        UiKit.addPressFeedback(homeBtn);
        homeBtn.setOnClickListener(v -> returnToHome());
        LinearLayout.LayoutParams hBtnLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hBtnLp.rightMargin = UiKit.dp(this, 8);
        actions.addView(homeBtn, hBtnLp);

        TextView stopBtn = makeText("Stop", 13.2f, 0xFFFFB8B8, TF_MED);
        stopBtn.setGravity(Gravity.CENTER);
        stopBtn.setBackground(UiKit.glassDangerPill(this, 16));
        stopBtn.setPadding(UiKit.dp(this, 16), UiKit.dp(this, 10), UiKit.dp(this, 16), UiKit.dp(this, 10));
        UiKit.addPressFeedback(stopBtn);
        stopBtn.setOnClickListener(v -> {
            KeepService svc = KeepService.get();
            if (svc != null) svc.stopSessionExplicit(true);
            finish();
        });
        actions.addView(stopBtn, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        card.addView(actions, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        int minSide = Math.min(
                getResources().getDisplayMetrics().widthPixels,
                getResources().getDisplayMetrics().heightPixels);
        int cardW = Math.min(UiKit.dp(this, 368), Math.max(UiKit.dp(this, 296), minSide - UiKit.dp(this, 32)));
        FrameLayout.LayoutParams cLp = new FrameLayout.LayoutParams(cardW, ViewGroup.LayoutParams.WRAP_CONTENT);
        cLp.gravity = Gravity.CENTER;
        curtain.addView(card, cLp);

        root.addView(curtain, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    private void updateCurtainSubtitle() {
        KeepProtocol.Snapshot sn = KeepService.getSnapshot();
        StringBuilder l1 = new StringBuilder();
        l1.append(KeepService.formatDuration(KeepService.getElapsedMs()));
        if (sn != null && prefs.isShowFps() && sn.parkedFps >= 0) {
            l1.append(" · ").append(sn.parkedFps).append(" FPS");
        }
        l1.append((sn != null && sn.autoTapRunning)
                ? " · Auto-tap (" + sn.tapCount + ")"
                : " · Still running in background");
        curtainSub.setText(l1.toString());
    }

    private void showResumeCurtain(boolean animate) {
        controlScroll.setVisibility(View.GONE);
        setTapEditorVisible(false);
        fpsPill.setVisibility(View.GONE);
        passiveDot.setVisibility(View.GONE);
        if (bootLabel != null) bootLabel.setVisibility(View.GONE);
        String pkg = KeepService.getActivePackage();
        String label = KeepService.getActiveLabel();
        curtainAppName.setText(label != null ? label : "");
        if (pkg != null) {
            try {
                Drawable d = getPackageManager().getApplicationIcon(pkg);
                curtainIcon.setImageDrawable(d);
            } catch (PackageManager.NameNotFoundException ignored) {}
        }
        updateCurtainSubtitle();
        curtain.animate().cancel();
        curtain.setVisibility(View.VISIBLE);
        if (animate) {
            curtain.setAlpha(0f);
            curtain.animate().alpha(1f).setDuration(140).start();
        } else {
            curtain.setAlpha(1f);
        }
    }

    private void hideResumeCurtain(boolean animate) {
        if (curtain.getVisibility() != View.VISIBLE) return;
        curtain.animate().cancel();
        if (animate) {
            curtain.animate().alpha(0f).setDuration(150).withEndAction(() -> {
                curtain.setVisibility(View.GONE);
                curtain.setAlpha(1f);
                positionTapMarkers();
                updateHud();
            }).start();
        } else {
            curtain.setVisibility(View.GONE);
            curtain.setAlpha(1f);
        }
    }

    private void syncFromService() {
        KeepService svc = KeepService.get();
        if (svc == null || !KeepService.hasActiveSession()) {
            if (launchGraceUntilMs > 0L && SystemClock.elapsedRealtime() >= launchGraceUntilMs) showLaunchFailure();
            return;
        }
        KeepProtocol.Snapshot sn = KeepService.getSnapshot();
        boolean running = sn != null;
        if (!firstFrameRendered && (curtain == null || curtain.getVisibility() != View.VISIBLE)) {
            String lbl = KeepService.getActiveLabel();
            bootLabel.setText(lbl != null ? "Loading " + lbl + "..." : "Starting...");
            bootLabel.setAlpha(1f);
            bootLabel.setVisibility(View.VISIBLE);
        }
        if (!running) return;
        launchGraceUntilMs = 0L;
        main.removeCallbacks(launchTimeout);

        if ((sn.vdW != appliedBufW || sn.vdH != appliedBufH) && activeSt != null && sn.vdW > 0 && sn.vdH > 0) {
            appliedBufW = sn.vdW;
            appliedBufH = sn.vdH;
            try { activeSt.setDefaultBufferSize(sn.vdW, sn.vdH); } catch (Throwable ignored) {}
        }
        if (hasValidSurface() && !surfaceSent && !svc.isCurtainPending()) {
            resetFpsCounter();
            surfaceSent = svc.attachViewerSurface(localSurface, true);
        }
        if (appliedLandscape == null || appliedLandscape != sn.landscape) {
            appliedLandscape = sn.landscape;
            setRequestedOrientation(sn.landscape
                    ? ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                    : ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);
        }
        fitSurfaceBounds();
        positionTapMarkers();
        refreshTapEditorUi();
        refreshFpsActionTint();
        updateHud();
    }

    private void showLaunchFailure() {
        if (bootLabel == null || isFinishing() || isDestroyed()) return;
        launchGraceUntilMs = 0L;
        main.removeCallbacks(launchTimeout);
        bootLabel.animate().cancel();
        bootLabel.setText("Shizuku no respondió · toca para volver");
        bootLabel.setAlpha(1f);
        bootLabel.setVisibility(View.VISIBLE);
        bootLabel.setOnClickListener(v -> finish());
    }

    private void fitSurfaceBounds() {
        KeepProtocol.Snapshot sn = KeepService.getSnapshot();
        if (sn == null || root == null) return;
        int vw = sn.vdW, vh = sn.vdH;
        int rw = root.getWidth(), rh = root.getHeight();
        if (vw <= 0 || vh <= 0 || rw <= 0 || rh <= 0) return;

        if ((vw != appliedBufW || vh != appliedBufH) && activeSt != null) {
            appliedBufW = vw;
            appliedBufH = vh;
            try { activeSt.setDefaultBufferSize(vw, vh); } catch (Throwable ignored) {}
        }
        float scale = Math.min((float) rw / vw, (float) rh / vh);
        int tw = Math.max(1, Math.round(vw * scale));
        int th = Math.max(1, Math.round(vh * scale));
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) textureView.getLayoutParams();
        if (lp.width != tw || lp.height != th) {
            lp.width = tw;
            lp.height = th;
            lp.gravity = Gravity.CENTER;
            textureView.setLayoutParams(lp);
        }
    }

    private boolean handleTouch(View v, MotionEvent ev) {
        KeepService svc = KeepService.get();
        KeepProtocol.Snapshot sn = KeepService.getSnapshot();
        if (svc == null || sn == null || svc.isCurtainPending()) return false;
        int action = ev.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            if (controlScroll.getVisibility() == View.VISIBLE) controlScroll.setVisibility(View.GONE);
            lastMoveMs = 0L;
        } else if (action == MotionEvent.ACTION_MOVE) {
            long t = ev.getEventTime();
            if (t - lastMoveMs < MOVE_INTERVAL_MS) return true;
            lastMoveMs = t;
        }
        int viewW = v.getWidth(), viewH = v.getHeight();
        if (viewW <= 0 || viewH <= 0 || sn.vdW <= 0 || sn.vdH <= 0) return true;

        int count = Math.min(ev.getPointerCount(), MAX_PTRS);
        if (count <= 0) return true;
        float sx = (float) sn.vdW / viewW;
        float sy = (float) sn.vdH / viewH;
        MotionEvent.PointerProperties[] props = propsPool[count];
        MotionEvent.PointerCoords[] coords = coordsPool[count];
        for (int i = 0; i < count; i++) {
            ev.getPointerProperties(i, props[i]);
            ev.getPointerCoords(i, coords[i]);
            coords[i].x *= sx;
            coords[i].y *= sy;
        }
        MotionEvent mapped = MotionEvent.obtain(
                ev.getDownTime(), ev.getEventTime(), ev.getAction(),
                count, props, coords, ev.getMetaState(), ev.getButtonState(),
                1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0);
        try { svc.injectMotion(mapped); } finally { mapped.recycle(); }
        return true;
    }

    private void applyImmersive() {
        WindowInsetsController ctrl = getWindow().getInsetsController();
        if (ctrl != null) {
            ctrl.hide(WindowInsets.Type.statusBars() | WindowInsets.Type.navigationBars());
            ctrl.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
        }
    }

    private TextView makeText(String s, float sp, int color, Typeface tf) {
        TextView tv = new TextView(this);
        tv.setText(s);
        tv.setTextSize(sp);
        tv.setTextColor(color);
        tv.setTypeface(tf);
        return tv;
    }

    private static final class ReticleView extends View {
        private final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint dot = new Paint(Paint.ANTI_ALIAS_FLAG);

        ReticleView(Context ctx) {
            super(ctx);
            ring.setStyle(Paint.Style.STROKE);
            ring.setStrokeWidth(UiKit.dpf(ctx, 2f));
            ring.setColor(0xF2FFFFFF);
            fill.setStyle(Paint.Style.FILL);
            fill.setColor(0x2834D399);
            dot.setStyle(Paint.Style.FILL);
            dot.setColor(UiKit.OK);
        }

        @Override
        protected void onDraw(Canvas c) {
            float cx = getWidth() * 0.5f, cy = getHeight() * 0.5f;
            float r = Math.min(cx, cy) - UiKit.dpf(getContext(), 4f);
            c.drawCircle(cx, cy, r, fill);
            c.drawCircle(cx, cy, r, ring);
            float tick = UiKit.dpf(getContext(), 5.5f);
            c.drawLine(cx, cy - r - tick * 0.4f, cx, cy - r + tick * 0.7f, ring);
            c.drawLine(cx, cy + r - tick * 0.7f, cx, cy + r + tick * 0.4f, ring);
            c.drawLine(cx - r - tick * 0.4f, cy, cx - r + tick * 0.7f, cy, ring);
            c.drawLine(cx + r - tick * 0.7f, cy, cx + r + tick * 0.4f, cy, ring);
            c.drawCircle(cx, cy, UiKit.dpf(getContext(), 3f), dot);
        }
    }
}

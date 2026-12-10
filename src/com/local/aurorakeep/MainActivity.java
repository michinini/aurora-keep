package com.local.aurorakeep;

import android.Manifest;
import android.app.Activity;
import android.app.Dialog;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.graphics.SurfaceTexture;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.net.TrafficStats;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.provider.Settings;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.Window;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import rikka.shizuku.Shizuku;

/**
 * OLED Black + Smoked Liquid Glass home screen for Aurora Keep (single active session).
 * Features a spring-expanding top Dynamic Pill, live virtual-display preview card with
 * double-tap fullscreen handoff, sliding glass-droplet dock, and in-app GitHub updates.
 */
public final class MainActivity extends Activity {
    private static final int REQ_SHIZUKU = 3001;
    private static final int REQ_NOTIF = 3002;
    private static final int REQ_UNKNOWN_SOURCES = 3003;
    private static final int TAB_DEVICE = 0;
    private static final int TAB_APPS = 1;
    private static final int TAB_SETTINGS = 2;
    private static final int FPS_RING = 180;
    private static final Typeface TF_MED = Typeface.create("sans-serif-medium", Typeface.NORMAL);
    private static final Typeface TF_REG = Typeface.create("sans-serif", Typeface.NORMAL);

    private final Handler main = new Handler(Looper.getMainLooper());
    private final long[] prevFramesNs = new long[FPS_RING];
    private int prevHead = 0, prevFilled = 0;
    private long prevLastTs = Long.MIN_VALUE;
    private long lastNetBytes = -1L;
    private long lastNetMs = 0L;
    private long netBytesPerSec = 0L;

    private Prefs prefs;
    private int activeTab = TAB_DEVICE;
    private boolean handoffToFullscreen = false;
    private boolean pendingDynamicPill = false;
    private Boolean appliedHomeLand = null;
    private boolean islandExpanded = false;
    private boolean hintAutoFaded = false;

    // Top Dynamic Pill overlay (morphs smoothly in place)
    private View islandScrim;
    private FrameLayout islandShell;
    private LinearLayout islandCompact;
    private ImageView islandMiniIcon;
    private TextView islandMiniText;
    private View islandMiniDot;
    private LinearLayout islandExpandedBox;
    private ImageView islandBigIcon;
    private TextView islandBigTitle;
    private TextView islandBigSub;
    private TextView islandActPrimary;
    private TextView islandActMid;
    private TextView islandActStop;

    // Bottom floating Liquid Glass dock with sliding droplet thumb
    private FrameLayout navPill;
    private View navThumb;
    private final UiKit.GlyphView[] navIcons = new UiKit.GlyphView[3];
    private boolean thumbPositioned = false;

    private View devicePage;
    private View appsPage;
    private View settingsPage;

    // Device page (live showcase card)
    private View topPillDot;
    private TextView topPillLabel;
    private View updDotBadge;
    private FrameLayout rightTopBtn;
    private UiKit.GlyphView topActionIcon;
    private FrameLayout heroCard;
    private TextureView previewTv;
    private SurfaceTexture previewSt;
    private Surface previewSurface;
    private boolean previewBound = false;
    private int previewBufW = 0, previewBufH = 0;
    private View ambientBg;
    private LinearLayout idleOverlay;
    private View idleShDot;
    private TextView idleShText;
    private TextView idleTitleTv;
    private TextView idlePrimaryBtn;
    private LinearLayout idleQuickRow;
    private LinearLayout liveTopBadge;
    private TextView liveFpsText;
    private TextView liveHintChip;
    private ImageView cardAppIcon;
    private TextView cardTitle;
    private TextView cardMeta;
    private TextView cardPrimaryPill;
    private TextView cardStopPill;

    // Apps page
    private LinearLayout libraryContainer;

    // Settings page
    private View shizukuDot, batteryDot, notifDot, displayGroupDot;
    private TextView shizukuSub, shizukuAction;
    private TextView batterySub, notifSub, displayGroupSub;
    private LinearLayout notifRow;
    private View notifDiv;
    private TextView sc45, sc60, sc75, sc100;
    private TextView fps30, fps60, fpsAuto;
    private TextView afk5, afk10, afk15, afk30;
    private UiKit.ToggleSwitch isolateSwitch;
    private UiKit.ToggleSwitch autoRotSwitch;
    private UiKit.ToggleSwitch perfSwitch;
    private UiKit.ToggleSwitch fpsSwitch;
    private UiKit.ToggleSwitch muteBgSwitch;
    private UiKit.ToggleSwitch pillSwitch;
    private TextView pillSub;
    private TextView updateSub;

    // Update dialog state
    private AppUpdater.ReleaseInfo availableUpdate;
    private AppUpdater.ReleaseInfo pendingInstallUpdate;
    private Dialog updateDialog;
    private TextView updateDlgStatus;
    private TextView updateDlgAction;
    private View updateDlgBarTrack;
    private View updateDlgBarFill;

    private final Runnable fadeHintTask = () -> {
        if (liveHintChip != null && liveHintChip.getVisibility() == View.VISIBLE) {
            hintAutoFaded = true;
            liveHintChip.animate().alpha(0f).setDuration(360).start();
        }
    };

    private final Shizuku.OnRequestPermissionResultListener shizukuPermRx = (code, res) -> main.post(() -> {
        if (sc45 == null || isFinishing() || isDestroyed()) return;
        if (res == PackageManager.PERMISSION_GRANTED) syncWithDaemon();
        refreshUi(false);
    });

    private final Shizuku.OnBinderReceivedListener shizukuBinderRx = () -> main.post(() -> {
        if (sc45 == null || isFinishing() || isDestroyed()) return;
        syncWithDaemon();
        refreshUi(false);
    });

    private final Shizuku.OnBinderDeadListener shizukuBinderDead = () -> main.post(() -> {
        if (sc45 == null || isFinishing() || isDestroyed()) return;
        refreshUi(false);
    });

    private final Runnable retrySyncTask = () -> {
        if (!KeepService.isAgentConnected() && isShizukuAlive() && hasShizukuPerm()) {
            syncWithDaemon();
        }
    };

    private final BroadcastReceiver stateRx = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (intent == null) return;
            if (KeepService.BROADCAST_STATS.equals(intent.getAction())) {
                updateLiveCardStats();
            } else {
                refreshUi(false);
            }
        }
    };

    private final BroadcastReceiver installStatusRx = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (intent == null) return;
            boolean ok = intent.getBooleanExtra(AppUpdater.EXTRA_OK, false);
            String msg = intent.getStringExtra(AppUpdater.EXTRA_MESSAGE);
            if (ok) { dismissUpdateDialog(); return; }
            if (updateDlgAction != null) {
                updateDlgAction.setEnabled(true);
                updateDlgAction.setAlpha(1f);
                updateDlgAction.setText("Update");
            }
            if (updateDlgBarTrack != null) updateDlgBarTrack.setVisibility(View.GONE);
            if ("cancelled".equals(msg)) setUpdateDialogStatus("Cancelled.", UiKit.TEXT_DIM);
            else if (msg != null && !msg.isEmpty()) setUpdateDialogStatus(msg, UiKit.DANGER);
        }
    };

    private final Runnable uiTicker = new Runnable() {
        @Override
        public void run() {
            if (KeepService.hasActiveSession()) {
                updateLiveCardStats();
                main.postDelayed(this, 600L);
            }
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = new Prefs(this);
        setContentView(buildRoot());
        Shizuku.addBinderReceivedListenerSticky(shizukuBinderRx);
        Shizuku.addBinderDeadListener(shizukuBinderDead);
        Shizuku.addRequestPermissionResultListener(shizukuPermRx);

        IntentFilter sf = new IntentFilter();
        sf.addAction(KeepService.BROADCAST_STATE);
        sf.addAction(KeepService.BROADCAST_STATS);
        IntentFilter uf = new IntentFilter(AppUpdater.BROADCAST_INSTALL_STATUS);
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(stateRx, sf, Context.RECEIVER_NOT_EXPORTED);
            registerReceiver(installStatusRx, uf, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(stateRx, sf);
            registerReceiver(installStatusRx, uf);
        }
        syncWithDaemon();
        selectTab(TAB_DEVICE, false);
        UpdateCheckJob.schedule(this);
        UpdateCheckJob.requestNotificationOnce(this, REQ_NOTIF);
        boolean openUpd = getIntent() != null && getIntent().getBooleanExtra(UpdateCheckJob.EXTRA_OPEN_UPDATE, false);
        if (openUpd) UpdateCheckJob.cancelNotification(this);
        checkForUpdates(openUpd);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (intent != null && intent.getBooleanExtra(UpdateCheckJob.EXTRA_OPEN_UPDATE, false)) {
            UpdateCheckJob.cancelNotification(this);
            if (availableUpdate != null) showUpdateDialog(availableUpdate);
            else checkForUpdates(true);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        handoffToFullscreen = false;
        AppUpdater.setForegroundActivity(this);
        KeepService svc = KeepService.get();
        if (svc != null) svc.setMainForeground(true);
        if (pendingDynamicPill) {
            pendingDynamicPill = false;
            if (Settings.canDrawOverlays(this)) {
                prefs.setDynamicPill(true);
                notifyServicePrefs();
            }
        } else if (prefs.isDynamicPill() && !Settings.canDrawOverlays(this)) {
            prefs.setDynamicPill(false);
        }
        if (!KeepService.isAgentConnected()) {
            syncWithDaemon();
            main.removeCallbacks(retrySyncTask);
            main.postDelayed(retrySyncTask, 450L);
        }
        refreshUi(false);
        maybeAttachPreview();
        if (pendingInstallUpdate != null && getPackageManager().canRequestPackageInstalls()) {
            AppUpdater.ReleaseInfo u = pendingInstallUpdate;
            pendingInstallUpdate = null;
            if (updateDialog == null || !updateDialog.isShowing()) showUpdateDialog(u);
            startUpdateDownload(u);
        }
    }

    @Override
    protected void onPause() {
        AppUpdater.setForegroundActivity(null);
        main.removeCallbacks(uiTicker);
        main.removeCallbacks(fadeHintTask);
        super.onPause();
    }

    @Override
    protected void onStop() {
        main.removeCallbacks(uiTicker);
        main.removeCallbacks(fadeHintTask);
        KeepService svc = KeepService.get();
        if (svc != null) svc.setMainForeground(false);
        detachPreview(!handoffToFullscreen);
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        main.removeCallbacks(uiTicker);
        main.removeCallbacks(fadeHintTask);
        main.removeCallbacks(retrySyncTask);
        Shizuku.removeBinderReceivedListener(shizukuBinderRx);
        Shizuku.removeBinderDeadListener(shizukuBinderDead);
        Shizuku.removeRequestPermissionResultListener(shizukuPermRx);
        try { unregisterReceiver(stateRx); } catch (Throwable ignored) {}
        try { unregisterReceiver(installStatusRx); } catch (Throwable ignored) {}
        dismissUpdateDialog();
        releasePreviewSurface();
        super.onDestroy();
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        applyPreviewTransform();
        positionNavThumb(activeTab, false);
    }

    @Override
    public void onBackPressed() {
        if (islandExpanded) {
            setIslandExpanded(false, true);
            return;
        }
        if (activeTab != TAB_DEVICE) {
            selectTab(TAB_DEVICE, true);
            return;
        }
        super.onBackPressed();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        refreshUi(false);
    }

    private void syncWithDaemon() {
        try {
            if (Shizuku.pingBinder() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) {
                startService(new Intent(this, KeepService.class).setAction(KeepService.ACTION_SYNC));
            }
        } catch (Throwable ignored) {}
    }

    private void notifyServicePrefs() {
        if (KeepService.get() != null) {
            try {
                startService(new Intent(this, KeepService.class).setAction(KeepService.ACTION_PREFS));
            } catch (Throwable ignored) {}
        }
    }

    private View buildRoot() {
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(UiKit.BG);
        root.addView(new UiKit.TopGlow(this), new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, UiKit.dp(this, 250)));

        LinearLayout shell = vStack();

        // Tab content frame leaves room at the top for the floating Dynamic Pill
        FrameLayout pages = new FrameLayout(this);
        pages.setPadding(0, UiKit.dp(this, 56), 0, 0);
        devicePage = buildDevicePage();
        appsPage = buildAppsPage();
        settingsPage = buildSettingsPage();
        pages.addView(devicePage, matchParent());
        pages.addView(appsPage, matchParent());
        pages.addView(settingsPage, matchParent());
        shell.addView(pages, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // Floating Liquid Glass bottom dock with animated sliding droplet thumb
        FrameLayout navWrap = new FrameLayout(this);
        int sidePad = UiKit.dp(this, 24);
        navWrap.setPadding(sidePad, UiKit.dp(this, 10), sidePad, UiKit.dp(this, 16));

        navPill = new FrameLayout(this);
        navPill.setBackground(UiKit.glassDock(this, 30));
        navPill.setElevation(UiKit.dpf(this, 10));
        int hPad = UiKit.dp(this, 8);
        int vPad = UiKit.dp(this, 7);
        navPill.setPadding(hPad, vPad, hPad, vPad);

        navThumb = new View(this);
        navThumb.setBackground(UiKit.glassDroplet(this, 22));
        FrameLayout.LayoutParams thLp = new FrameLayout.LayoutParams(UiKit.dp(this, 70), UiKit.dp(this, 44));
        thLp.gravity = Gravity.START | Gravity.CENTER_VERTICAL;
        navPill.addView(navThumb, thLp);

        LinearLayout navRow = hRow();
        navRow.addView(makeNavSlot(TAB_DEVICE, UiKit.Glyph.PHONE, "Device"), weight1());
        navRow.addView(makeNavSlot(TAB_APPS, UiKit.Glyph.GRID, "Library"), weight1());
        navRow.addView(makeNavSlot(TAB_SETTINGS, UiKit.Glyph.GEAR, "Settings"), weight1());
        navPill.addView(navRow, matchParent());
        navPill.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            if ((r - l) > 0 && (!thumbPositioned || (r - l) != (or - ol))) {
                positionNavThumb(activeTab, false);
                thumbPositioned = true;
            }
        });

        navWrap.addView(navPill, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, UiKit.dp(this, 58)));
        shell.addView(navWrap, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(shell, matchParent());

        buildDynamicPillOverlay(root);
        return root;
    }

    private void buildDynamicPillOverlay(FrameLayout root) {
        islandScrim = new View(this);
        islandScrim.setBackgroundColor(0x66000000);
        islandScrim.setAlpha(0f);
        islandScrim.setVisibility(View.GONE);
        islandScrim.setOnClickListener(v -> setIslandExpanded(false, true));
        root.addView(islandScrim, matchParent());

        islandShell = new FrameLayout(this);
        islandShell.setBackground(UiKit.glassIsland(this, 20));
        islandShell.setElevation(UiKit.dpf(this, 16));
        islandShell.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline outline) {
                float r = islandExpanded ? UiKit.dpf(MainActivity.this, 26) : view.getHeight() * 0.5f;
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), r);
            }
        });
        islandShell.setClipToOutline(true);

        // Compact capsule header state
        islandCompact = hRow();
        islandCompact.setGravity(Gravity.CENTER_VERTICAL);
        islandCompact.setPadding(UiKit.dp(this, 10), UiKit.dp(this, 7), UiKit.dp(this, 13), UiKit.dp(this, 7));

        islandMiniIcon = roundedIconView(6);
        islandMiniIcon.setImageResource(R.drawable.ic_launcher_mark);
        int miSz = UiKit.dp(this, 22);
        LinearLayout.LayoutParams miLp = new LinearLayout.LayoutParams(miSz, miSz);
        miLp.rightMargin = UiKit.dp(this, 8);
        islandCompact.addView(islandMiniIcon, miLp);

        islandMiniText = text("Aurora Keep", 13.4f, UiKit.TEXT, TF_MED);
        islandMiniText.setLetterSpacing(-0.015f);
        islandMiniText.setFontFeatureSettings("tnum");
        islandMiniText.setSingleLine(true);
        islandCompact.addView(islandMiniText);

        islandMiniDot = new View(this);
        int dsz = UiKit.dp(this, 6.5f);
        LinearLayout.LayoutParams mdLp = new LinearLayout.LayoutParams(dsz, dsz);
        mdLp.leftMargin = UiKit.dp(this, 8);
        islandCompact.addView(islandMiniDot, mdLp);
        islandCompact.setOnClickListener(v -> setIslandExpanded(true, true));
        islandShell.addView(islandCompact, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));

        // Expanded drop-down quick-control sheet inside the pill
        islandExpandedBox = vStack();
        islandExpandedBox.setPadding(UiKit.dp(this, 16), UiKit.dp(this, 14), UiKit.dp(this, 16), UiKit.dp(this, 14));
        islandExpandedBox.setVisibility(View.GONE);

        LinearLayout top = hRow();
        islandBigIcon = roundedIconView(11);
        int biSz = UiKit.dp(this, 40);
        LinearLayout.LayoutParams biLp = new LinearLayout.LayoutParams(biSz, biSz);
        biLp.rightMargin = UiKit.dp(this, 12);
        top.addView(islandBigIcon, biLp);

        LinearLayout col = vStack();
        islandBigTitle = text("Aurora Keep", 15f, UiKit.TEXT, TF_MED);
        islandBigTitle.setSingleLine(true);
        islandBigTitle.setEllipsize(TextUtils.TruncateAt.END);
        col.addView(islandBigTitle);
        islandBigSub = text("Ready", 12f, UiKit.TEXT_DIM, TF_REG);
        islandBigSub.setFontFeatureSettings("tnum");
        islandBigSub.setSingleLine(true);
        islandBigSub.setPadding(0, UiKit.dp(this, 1.5f), 0, 0);
        col.addView(islandBigSub);
        top.addView(col, weight1());

        FrameLayout closePill = new FrameLayout(this);
        closePill.setBackground(UiKit.glassDroplet(this, 14));
        UiKit.GlyphView cx = new UiKit.GlyphView(this, UiKit.Glyph.CLOSE, UiKit.TEXT_DIM, 13f);
        closePill.addView(cx, new FrameLayout.LayoutParams(UiKit.dp(this, 18), UiKit.dp(this, 18), Gravity.CENTER));
        UiKit.addPressFeedback(closePill);
        closePill.setOnClickListener(v -> setIslandExpanded(false, true));
        top.addView(closePill, new LinearLayout.LayoutParams(UiKit.dp(this, 28), UiKit.dp(this, 28)));
        islandExpandedBox.addView(top);

        LinearLayout acts = hRow();
        acts.setPadding(0, UiKit.dp(this, 13), 0, 0);

        islandActPrimary = text("Open", 12.8f, UiKit.ACCENT_INK, TF_MED);
        islandActPrimary.setGravity(Gravity.CENTER);
        islandActPrimary.setBackground(UiKit.glassWhitePill(this, 15));
        islandActPrimary.setPadding(UiKit.dp(this, 14), UiKit.dp(this, 8), UiKit.dp(this, 14), UiKit.dp(this, 8));
        UiKit.addPressFeedback(islandActPrimary);
        acts.addView(islandActPrimary, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        islandActMid = text("Auto-tap", 12.5f, UiKit.TEXT, TF_MED);
        islandActMid.setGravity(Gravity.CENTER);
        islandActMid.setBackground(UiKit.glassDroplet(this, 15));
        islandActMid.setPadding(UiKit.dp(this, 12), UiKit.dp(this, 8), UiKit.dp(this, 12), UiKit.dp(this, 8));
        UiKit.addPressFeedback(islandActMid);
        LinearLayout.LayoutParams amLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        amLp.leftMargin = UiKit.dp(this, 8);
        acts.addView(islandActMid, amLp);

        islandActStop = text("Stop", 12.5f, 0xFFFFB8B8, TF_MED);
        islandActStop.setGravity(Gravity.CENTER);
        islandActStop.setBackground(UiKit.glassDangerPill(this, 15));
        islandActStop.setPadding(UiKit.dp(this, 14), UiKit.dp(this, 8), UiKit.dp(this, 14), UiKit.dp(this, 8));
        UiKit.addPressFeedback(islandActStop);
        LinearLayout.LayoutParams asLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        asLp.leftMargin = UiKit.dp(this, 8);
        acts.addView(islandActStop, asLp);
        islandExpandedBox.addView(acts);

        int screenW = getResources().getDisplayMetrics().widthPixels;
        int expW = Math.min(UiKit.dp(this, 360), Math.max(UiKit.dp(this, 284), screenW - UiKit.dp(this, 36)));
        islandShell.addView(islandExpandedBox, new FrameLayout.LayoutParams(expW, ViewGroup.LayoutParams.WRAP_CONTENT));

        FrameLayout.LayoutParams shLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        shLp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
        shLp.topMargin = UiKit.dp(this, 10);
        root.addView(islandShell, shLp);
    }

    private void setIslandExpanded(boolean open, boolean animate) {
        if (islandExpanded == open && animate) return;
        islandExpanded = open;
        if (open) updateDynamicPill();
        islandShell.setBackground(open ? UiKit.glassDock(this, 26) : UiKit.glassIsland(this, 20));
        islandCompact.setVisibility(open ? View.GONE : View.VISIBLE);
        islandExpandedBox.setVisibility(open ? View.VISIBLE : View.GONE);
        islandShell.invalidateOutline();

        if (open) {
            islandScrim.setVisibility(View.VISIBLE);
            if (animate) {
                islandScrim.animate().cancel();
                islandScrim.animate().alpha(1f).setDuration(190).start();
                islandShell.setPivotY(0f);
                islandShell.setScaleX(0.68f);
                islandShell.setScaleY(0.58f);
                islandShell.animate().cancel();
                islandShell.animate().scaleX(1f).scaleY(1f)
                        .setDuration(290)
                        .setInterpolator(new OvershootInterpolator(1.35f))
                        .start();
            } else {
                islandScrim.setAlpha(1f);
            }
        } else {
            if (animate) {
                islandScrim.animate().cancel();
                islandScrim.animate().alpha(0f).setDuration(160)
                        .withEndAction(() -> islandScrim.setVisibility(View.GONE)).start();
                islandShell.setScaleX(1.16f);
                islandShell.setScaleY(1.12f);
                islandShell.animate().cancel();
                islandShell.animate().scaleX(1f).scaleY(1f)
                        .setDuration(220)
                        .setInterpolator(new DecelerateInterpolator(2.2f))
                        .start();
            } else {
                islandScrim.setAlpha(0f);
                islandScrim.setVisibility(View.GONE);
            }
        }
    }

    private void updateDynamicPill() {
        boolean active = KeepService.hasActiveSession();
        KeepProtocol.Snapshot sn = KeepService.getSnapshot();
        boolean shAlive = isShizukuAlive();
        boolean shPerm = shAlive && hasShizukuPerm();

        if (active) {
            String pkg = KeepService.getActivePackage();
            String label = KeepService.getActiveLabel();
            String name = label != null ? label : "Active";
            Drawable appIc = null;
            if (pkg != null) {
                try { appIc = getPackageManager().getApplicationIcon(pkg); } catch (Throwable ignored) {}
            }
            if (appIc != null) {
                islandMiniIcon.setImageDrawable(appIc);
                islandBigIcon.setImageDrawable(appIc);
            }
            String dur = KeepService.formatDuration(KeepService.getElapsedMs());
            islandMiniText.setText(name + "  ·  " + dur);
            setDot(islandMiniDot, UiKit.OK);

            islandBigTitle.setText(name);
            int fps = previewBound ? readPreviewFps() : (sn != null ? sn.parkedFps : -1);
            StringBuilder sub = new StringBuilder();
            if (fps >= 0) sub.append(fps).append(" FPS · ");
            sub.append(dur);
            if (sn != null && sn.autoTapRunning) sub.append(" · Auto-tap");
            islandBigSub.setText(sub.toString());

            islandActPrimary.setText("Open");
            islandActPrimary.setOnClickListener(v -> {
                setIslandExpanded(false, false);
                openFullscreenViewer();
            });
            boolean tapOn = sn != null && sn.autoTapRunning;
            islandActMid.setText(tapOn ? "Pause tap" : "Auto-tap");
            islandActMid.setTextColor(tapOn ? UiKit.OK : UiKit.TEXT);
            islandActMid.setBackground(tapOn ? UiKit.glassOkChip(this, 15) : UiKit.glassDroplet(this, 15));
            islandActMid.setVisibility(sn != null ? View.VISIBLE : View.GONE);
            islandActMid.setOnClickListener(v -> {
                KeepService svc = KeepService.get();
                KeepProtocol.Snapshot cur = KeepService.getSnapshot();
                if (svc != null && cur != null) {
                    svc.setAutoTap(!cur.autoTapRunning, cur.tapNormX, cur.tapNormY, cur.autoTapIntervalSec);
                }
            });
            islandActStop.setVisibility(View.VISIBLE);
            islandActStop.setOnClickListener(v -> {
                setIslandExpanded(false, true);
                startService(new Intent(this, KeepService.class).setAction(KeepService.ACTION_STOP));
            });
        } else {
            islandMiniIcon.setImageResource(R.drawable.ic_launcher_mark);
            islandBigIcon.setImageResource(R.drawable.ic_launcher_mark);
            if (availableUpdate != null) {
                islandMiniText.setText("v" + availableUpdate.version + " ready");
                setDot(islandMiniDot, UiKit.TEXT);
            } else {
                islandMiniText.setText("Aurora Keep");
                setDot(islandMiniDot, (shAlive && shPerm) ? UiKit.OK : (shAlive ? UiKit.WARN : UiKit.DANGER));
            }
            List<String> saved = validLibraryApps();
            islandBigTitle.setText("Aurora Keep");
            String sh = (shAlive && shPerm) ? "Shizuku on" : (shAlive ? "Grant Shizuku" : "Shizuku off");
            islandBigSub.setText(sh + " · " + saved.size() + (saved.size() == 1 ? " app" : " apps"));

            if (!saved.isEmpty()) {
                islandActPrimary.setText("Start " + appLabel(saved.get(0)));
            } else {
                islandActPrimary.setText("Add app");
            }
            islandActPrimary.setOnClickListener(v -> {
                setIslandExpanded(false, false);
                launchPrimaryLibraryApp();
            });
            islandActMid.setVisibility(View.VISIBLE);
            islandActMid.setTextColor(UiKit.TEXT);
            islandActMid.setBackground(UiKit.glassDroplet(this, 15));
            islandActMid.setText(availableUpdate != null ? "Update" : "Check update");
            islandActMid.setOnClickListener(v -> {
                setIslandExpanded(false, true);
                if (availableUpdate != null) showUpdateDialog(availableUpdate);
                else checkForUpdates(true);
            });
            islandActStop.setVisibility(View.GONE);
        }
    }

    private View makeNavSlot(int tab, UiKit.Glyph glyph, String desc) {
        FrameLayout slot = new FrameLayout(this);
        slot.setContentDescription(desc);
        UiKit.GlyphView iv = new UiKit.GlyphView(this, glyph, UiKit.TEXT_MUTED, 21f);
        FrameLayout.LayoutParams iLp = new FrameLayout.LayoutParams(UiKit.dp(this, 28), UiKit.dp(this, 28));
        iLp.gravity = Gravity.CENTER;
        slot.addView(iv, iLp);
        navIcons[tab] = iv;
        slot.setOnClickListener(v -> selectTab(tab, true));
        return slot;
    }

    private void positionNavThumb(int tab, boolean animate) {
        if (navPill == null || navThumb == null) return;
        int innerW = navPill.getWidth() - navPill.getPaddingLeft() - navPill.getPaddingRight();
        if (innerW <= 0) return;
        float slotW = innerW / 3f;
        int tw = Math.min(UiKit.dp(this, 82), Math.max(UiKit.dp(this, 60), Math.round(slotW - UiKit.dp(this, 10))));
        ViewGroup.LayoutParams lp = navThumb.getLayoutParams();
        if (lp.width != tw) {
            lp.width = tw;
            navThumb.setLayoutParams(lp);
        }
        float tx = slotW * tab + (slotW - tw) * 0.5f;
        navThumb.animate().cancel();
        if (animate) {
            navThumb.animate().translationX(tx)
                    .setDuration(290)
                    .setInterpolator(new OvershootInterpolator(1.25f))
                    .start();
        } else {
            navThumb.setTranslationX(tx);
        }
    }

    private void selectTab(int tab, boolean animate) {
        activeTab = tab;
        devicePage.setVisibility(tab == TAB_DEVICE ? View.VISIBLE : View.GONE);
        appsPage.setVisibility(tab == TAB_APPS ? View.VISIBLE : View.GONE);
        settingsPage.setVisibility(tab == TAB_SETTINGS ? View.VISIBLE : View.GONE);
        for (int i = 0; i < 3; i++) {
            boolean on = (i == tab);
            navIcons[i].setTint(on ? UiKit.TEXT : UiKit.TEXT_MUTED);
            navIcons[i].setFilled(on);
        }
        positionNavThumb(tab, animate);
        if (tab == TAB_DEVICE) {
            maybeAttachPreview();
        } else {
            detachPreview(false);
        }
        refreshUi(false);
    }

    private View buildDevicePage() {
        LinearLayout col = vStack();
        int side = UiKit.dp(this, 18);
        col.setPadding(side, UiKit.dp(this, 6), side, UiKit.dp(this, 4));

        // Slim Liquid Glass toolbar row
        LinearLayout bar = hRow();
        bar.setPadding(0, 0, 0, UiKit.dp(this, 12));

        LinearLayout slotPill = hRow();
        slotPill.setBackground(UiKit.glassChip(this, 20));
        slotPill.setPadding(UiKit.dp(this, 13), UiKit.dp(this, 9), UiKit.dp(this, 11), UiKit.dp(this, 9));
        topPillDot = new View(this);
        int dsz = UiKit.dp(this, 6.5f);
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(dsz, dsz);
        dlp.rightMargin = UiKit.dp(this, 8);
        slotPill.addView(topPillDot, dlp);
        topPillLabel = text("Library", 13.2f, UiKit.TEXT, TF_MED);
        slotPill.addView(topPillLabel);
        UiKit.GlyphView chev = new UiKit.GlyphView(this, UiKit.Glyph.CHEVRON, UiKit.TEXT_DIM, 13f);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(UiKit.dp(this, 15), UiKit.dp(this, 15));
        clp.leftMargin = UiKit.dp(this, 5);
        slotPill.addView(chev, clp);
        UiKit.addPressFeedback(slotPill);
        slotPill.setOnClickListener(v -> selectTab(TAB_APPS, true));
        bar.addView(slotPill);

        bar.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));

        int circ = UiKit.dp(this, 40);
        FrameLayout updBtn = new FrameLayout(this);
        updBtn.setBackground(UiKit.glassChip(this, 20));
        UiKit.GlyphView updIcon = new UiKit.GlyphView(this, UiKit.Glyph.DOWNLOAD_UPD, UiKit.TEXT_DIM, 17.5f);
        updBtn.addView(updIcon, new FrameLayout.LayoutParams(UiKit.dp(this, 22), UiKit.dp(this, 22), Gravity.CENTER));
        updDotBadge = new View(this);
        updDotBadge.setBackground(UiKit.roundRect(UiKit.TEXT, UiKit.dpf(this, 3.5f)));
        updDotBadge.setVisibility(View.GONE);
        FrameLayout.LayoutParams ubLp = new FrameLayout.LayoutParams(UiKit.dp(this, 6.5f), UiKit.dp(this, 6.5f));
        ubLp.gravity = Gravity.TOP | Gravity.END;
        ubLp.topMargin = UiKit.dp(this, 8);
        ubLp.rightMargin = UiKit.dp(this, 8);
        updBtn.addView(updDotBadge, ubLp);
        UiKit.addPressFeedback(updBtn);
        updBtn.setOnClickListener(v -> {
            if (availableUpdate != null) showUpdateDialog(availableUpdate);
            else {
                Toast.makeText(this, "Checking...", Toast.LENGTH_SHORT).show();
                checkForUpdates(true);
            }
        });
        LinearLayout.LayoutParams uBtnLp = new LinearLayout.LayoutParams(circ, circ);
        uBtnLp.rightMargin = UiKit.dp(this, 8);
        bar.addView(updBtn, uBtnLp);

        rightTopBtn = new FrameLayout(this);
        rightTopBtn.setBackground(UiKit.glassChip(this, 20));
        topActionIcon = new UiKit.GlyphView(this, UiKit.Glyph.PLUS, UiKit.TEXT, 17.5f);
        rightTopBtn.addView(topActionIcon, new FrameLayout.LayoutParams(UiKit.dp(this, 22), UiKit.dp(this, 22), Gravity.CENTER));
        UiKit.addPressFeedback(rightTopBtn);
        rightTopBtn.setOnClickListener(v -> {
            if (KeepService.hasActiveSession()) {
                startService(new Intent(this, KeepService.class).setAction(KeepService.ACTION_STOP));
            } else {
                showAppPicker();
            }
        });
        bar.addView(rightTopBtn, new LinearLayout.LayoutParams(circ, circ));
        col.addView(bar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // Tall rounded curved-glass live virtual-screen card
        heroCard = new FrameLayout(this);
        heroCard.setBackgroundColor(0xFF07080B);
        heroCard.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), UiKit.dpf(MainActivity.this, 30));
            }
        });
        heroCard.setClipToOutline(true);
        final GestureDetector cardGestures = new GestureDetector(this, new GestureDetector.SimpleOnGestureListener() {
            @Override
            public boolean onDown(MotionEvent e) {
                return true;
            }

            @Override
            public boolean onSingleTapConfirmed(MotionEvent e) {
                if (KeepService.hasActiveSession() && liveHintChip != null) {
                    hintAutoFaded = false;
                    liveHintChip.animate().cancel();
                    liveHintChip.animate().alpha(1f).setDuration(150).start();
                    main.removeCallbacks(fadeHintTask);
                    main.postDelayed(fadeHintTask, 2600L);
                    return true;
                }
                return false;
            }

            @Override
            public boolean onDoubleTap(MotionEvent e) {
                if (KeepService.hasActiveSession()) {
                    openFullscreenViewer();
                    return true;
                }
                return false;
            }
        });
        heroCard.setOnTouchListener((v, ev) -> cardGestures.onTouchEvent(ev));
        heroCard.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            if ((r - l) != (or - ol) || (b - t) != (ob - ot)) {
                applyPreviewTransform();
            }
        });

        ambientBg = new AmbientCanvas(this);
        heroCard.addView(ambientBg, matchParent());

        previewTv = new TextureView(this);
        previewTv.setOpaque(true);
        previewTv.setVisibility(View.INVISIBLE);
        previewTv.setSurfaceTextureListener(new TextureView.SurfaceTextureListener() {
            @Override
            public void onSurfaceTextureAvailable(SurfaceTexture st, int width, int height) {
                releasePreviewSurface();
                previewSt = st;
                KeepProtocol.Snapshot sn = KeepService.getSnapshot();
                if (sn != null && sn.vdW > 0 && sn.vdH > 0) {
                    st.setDefaultBufferSize(sn.vdW, sn.vdH);
                    previewBufW = sn.vdW;
                    previewBufH = sn.vdH;
                }
                previewSurface = new Surface(st);
                applyPreviewTransform();
                maybeAttachPreview();
            }

            @Override
            public void onSurfaceTextureSizeChanged(SurfaceTexture st, int width, int height) {
                if (previewBufW > 0 && previewBufH > 0) {
                    try { st.setDefaultBufferSize(previewBufW, previewBufH); } catch (Throwable ignored) {}
                }
                applyPreviewTransform();
            }

            @Override
            public boolean onSurfaceTextureDestroyed(SurfaceTexture st) {
                detachPreview(false);
                releasePreviewSurface();
                return true;
            }

            @Override
            public void onSurfaceTextureUpdated(SurfaceTexture st) {
                long ts = st.getTimestamp();
                if (ts != 0L && ts == prevLastTs) return;
                prevLastTs = ts;
                prevFramesNs[prevHead] = SystemClock.elapsedRealtimeNanos();
                prevHead = (prevHead + 1) % FPS_RING;
                if (prevFilled < FPS_RING) prevFilled++;
            }
        });
        heroCard.addView(previewTv, matchParent());

        View topScrim = new View(this);
        topScrim.setBackground(new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM, new int[]{0x7A000000, 0x00000000}));
        heroCard.addView(topScrim, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, UiKit.dp(this, 82), Gravity.TOP));

        View botScrim = new View(this);
        botScrim.setBackground(new GradientDrawable(
                GradientDrawable.Orientation.BOTTOM_TOP, new int[]{0xE6000000, 0x7A000000, 0x00000000}));
        heroCard.addView(botScrim, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, UiKit.dp(this, 185), Gravity.BOTTOM));

        // Top telemetry droplet pill
        liveTopBadge = hRow();
        liveTopBadge.setBackground(UiKit.glassDock(this, 14));
        liveTopBadge.setPadding(UiKit.dp(this, 10), UiKit.dp(this, 5.5f), UiKit.dp(this, 11), UiKit.dp(this, 5.5f));
        View liveDot = new View(this);
        liveDot.setBackground(UiKit.roundRect(UiKit.OK, UiKit.dpf(this, 3.5f)));
        LinearLayout.LayoutParams ldLp = new LinearLayout.LayoutParams(UiKit.dp(this, 6.5f), UiKit.dp(this, 6.5f));
        ldLp.rightMargin = UiKit.dp(this, 7);
        liveTopBadge.addView(liveDot, ldLp);
        liveFpsText = text("0 FPS", 11.4f, UiKit.TEXT, TF_MED);
        liveFpsText.setFontFeatureSettings("tnum");
        liveTopBadge.addView(liveFpsText);
        FrameLayout.LayoutParams ltbLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.START);
        ltbLp.leftMargin = UiKit.dp(this, 15);
        ltbLp.topMargin = UiKit.dp(this, 15);
        heroCard.addView(liveTopBadge, ltbLp);

        liveHintChip = text("Double-tap", 11.2f, 0xCCEEF2F5, TF_MED);
        liveHintChip.setBackground(UiKit.glassChip(this, 14));
        liveHintChip.setPadding(UiKit.dp(this, 10), UiKit.dp(this, 5.5f), UiKit.dp(this, 10), UiKit.dp(this, 5.5f));
        FrameLayout.LayoutParams lhcLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.END);
        lhcLp.rightMargin = UiKit.dp(this, 15);
        lhcLp.topMargin = UiKit.dp(this, 15);
        heroCard.addView(liveHintChip, lhcLp);

        // Minimal idle center stage
        idleOverlay = vStack();
        idleOverlay.setGravity(Gravity.CENTER_HORIZONTAL);
        idleOverlay.setPadding(UiKit.dp(this, 28), 0, UiKit.dp(this, 28), UiKit.dp(this, 60));

        LinearLayout shBadge = hRow();
        shBadge.setBackground(UiKit.glassDroplet(this, 15));
        shBadge.setPadding(UiKit.dp(this, 12), UiKit.dp(this, 6), UiKit.dp(this, 13), UiKit.dp(this, 6));
        idleShDot = new View(this);
        LinearLayout.LayoutParams isdLp = new LinearLayout.LayoutParams(UiKit.dp(this, 6.5f), UiKit.dp(this, 6.5f));
        isdLp.rightMargin = UiKit.dp(this, 7);
        shBadge.addView(idleShDot, isdLp);
        idleShText = text("Checking Shizuku", 12f, UiKit.TEXT, TF_MED);
        shBadge.addView(idleShText);
        UiKit.addPressFeedback(shBadge);
        shBadge.setOnClickListener(v -> handleShizukuTap());
        LinearLayout.LayoutParams shbLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        shbLp.bottomMargin = UiKit.dp(this, 16);
        idleOverlay.addView(shBadge, shbLp);

        idleTitleTv = text("Ready", 24f, UiKit.TEXT, TF_MED);
        idleTitleTv.setLetterSpacing(-0.025f);
        idleTitleTv.setGravity(Gravity.CENTER);
        idleOverlay.addView(idleTitleTv, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView idleDesc = text("Runs locally via Shizuku.", 13f, UiKit.TEXT_DIM, TF_REG);
        idleDesc.setGravity(Gravity.CENTER);
        idleDesc.setPadding(0, UiKit.dp(this, 5), 0, UiKit.dp(this, 24));
        idleOverlay.addView(idleDesc, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        idlePrimaryBtn = glassPrimaryPill("Add app", this::launchPrimaryLibraryApp);
        idlePrimaryBtn.setPadding(UiKit.dp(this, 26), UiKit.dp(this, 11.5f), UiKit.dp(this, 26), UiKit.dp(this, 11.5f));
        idleOverlay.addView(idlePrimaryBtn, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        idleQuickRow = hRow();
        idleQuickRow.setGravity(Gravity.CENTER);
        idleQuickRow.setPadding(0, UiKit.dp(this, 24), 0, 0);
        idleOverlay.addView(idleQuickRow, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        heroCard.addView(idleOverlay, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));

        // Bottom info row inside the card
        LinearLayout cardFoot = hRow();
        cardFoot.setGravity(Gravity.BOTTOM);
        cardFoot.setPadding(UiKit.dp(this, 18), 0, UiKit.dp(this, 16), UiKit.dp(this, 18));

        LinearLayout footLeft = vStack();
        LinearLayout titleRow = hRow();
        cardAppIcon = roundedIconView(7);
        LinearLayout.LayoutParams caiLp = new LinearLayout.LayoutParams(UiKit.dp(this, 23), UiKit.dp(this, 23));
        caiLp.rightMargin = UiKit.dp(this, 8);
        titleRow.addView(cardAppIcon, caiLp);
        cardTitle = text("Slot 1", 18f, UiKit.TEXT, TF_MED);
        cardTitle.setLetterSpacing(-0.015f);
        cardTitle.setSingleLine(true);
        cardTitle.setEllipsize(TextUtils.TruncateAt.END);
        titleRow.addView(cardTitle, weight1());
        footLeft.addView(titleRow);

        LinearLayout metaRow = hRow();
        metaRow.setPadding(0, UiKit.dp(this, 3.5f), 0, UiKit.dp(this, 12));
        UiKit.GlyphView clk = new UiKit.GlyphView(this, UiKit.Glyph.CLOCK, 0xB8E2E8F0, 12.8f);
        LinearLayout.LayoutParams clkLp = new LinearLayout.LayoutParams(UiKit.dp(this, 14), UiKit.dp(this, 14));
        clkLp.rightMargin = UiKit.dp(this, 5);
        metaRow.addView(clk, clkLp);
        cardMeta = text("Standby", 12.2f, 0xB8E2E8F0, TF_REG);
        cardMeta.setFontFeatureSettings("tnum");
        cardMeta.setSingleLine(true);
        metaRow.addView(cardMeta);
        footLeft.addView(metaRow);

        LinearLayout pillRow = hRow();
        cardPrimaryPill = text("Open", 12.8f, UiKit.ACCENT_INK, TF_MED);
        cardPrimaryPill.setBackground(UiKit.glassWhitePill(this, 17));
        cardPrimaryPill.setPadding(UiKit.dp(this, 18), UiKit.dp(this, 7.5f), UiKit.dp(this, 18), UiKit.dp(this, 7.5f));
        UiKit.addPressFeedback(cardPrimaryPill);
        cardPrimaryPill.setOnClickListener(v -> {
            if (KeepService.hasActiveSession()) openFullscreenViewer();
            else launchPrimaryLibraryApp();
        });
        pillRow.addView(cardPrimaryPill);

        cardStopPill = text("Stop", 12.8f, 0xFFFFB8B8, TF_MED);
        cardStopPill.setBackground(UiKit.glassDangerPill(this, 17));
        cardStopPill.setPadding(UiKit.dp(this, 16), UiKit.dp(this, 7.5f), UiKit.dp(this, 16), UiKit.dp(this, 7.5f));
        UiKit.addPressFeedback(cardStopPill);
        cardStopPill.setOnClickListener(v ->
                startService(new Intent(this, KeepService.class).setAction(KeepService.ACTION_STOP)));
        LinearLayout.LayoutParams cspLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cspLp.leftMargin = UiKit.dp(this, 8);
        pillRow.addView(cardStopPill, cspLp);
        footLeft.addView(pillRow);

        cardFoot.addView(footLeft, weight1());

        int gCirc = UiKit.dp(this, 42);
        FrameLayout gearBtn = new FrameLayout(this);
        gearBtn.setBackground(UiKit.glassDroplet(this, 21));
        UiKit.GlyphView gIv = new UiKit.GlyphView(this, UiKit.Glyph.GEAR, UiKit.TEXT, 19.5f);
        gearBtn.addView(gIv, new FrameLayout.LayoutParams(UiKit.dp(this, 24), UiKit.dp(this, 24), Gravity.CENTER));
        UiKit.addPressFeedback(gearBtn);
        gearBtn.setOnClickListener(v -> selectTab(TAB_SETTINGS, true));
        cardFoot.addView(gearBtn, new LinearLayout.LayoutParams(gCirc, gCirc));

        heroCard.addView(cardFoot, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM));

        // Specular curved-glass bezel outline floating over the frame
        View cardBorder = new View(this);
        cardBorder.setBackground(new UiKit.GlassDrawable(
                UiKit.dpf(this, 30), UiKit.dpf(this, 1.05f),
                0x00000000, 0x00000000, 0x00000000,
                0x00000000, 0x00000000,
                0x52FFFFFF, 0x16FFFFFF, 0x0AFFFFFF, 0x2BFFFFFF));
        cardBorder.setClickable(false);
        heroCard.addView(cardBorder, matchParent());

        col.addView(heroCard, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        return col;
    }

    private View buildAppsPage() {
        ScrollView sv = new ScrollView(this);
        sv.setVerticalScrollBarEnabled(false);
        LinearLayout col = vStack();
        int side = UiKit.dp(this, 18);
        col.setPadding(side, UiKit.dp(this, 2), side, UiKit.dp(this, 20));

        col.addView(sectionHeader("LIBRARY"));
        LinearLayout libGroup = makeGroup();
        libraryContainer = vStack();
        libGroup.addView(libraryContainer);
        libGroup.addView(fullDivider());

        LinearLayout addRow = tapRow(this::showAppPicker);
        FrameLayout plusWrap = new FrameLayout(this);
        plusWrap.setBackground(UiKit.glassDroplet(this, 11));
        UiKit.GlyphView plus = new UiKit.GlyphView(this, UiKit.Glyph.PLUS, UiKit.TEXT, 15.5f);
        plusWrap.addView(plus, new FrameLayout.LayoutParams(UiKit.dp(this, 20), UiKit.dp(this, 20), Gravity.CENTER));
        LinearLayout.LayoutParams pLp = new LinearLayout.LayoutParams(UiKit.dp(this, 34), UiKit.dp(this, 34));
        pLp.rightMargin = UiKit.dp(this, 13);
        addRow.addView(plusWrap, pLp);
        addRow.addView(text("Add apps", 14.5f, UiKit.TEXT, TF_MED), weight1());
        addRow.addView(chevron());
        libGroup.addView(addRow);
        col.addView(libGroup);

        sv.addView(col);
        return sv;
    }

    private View buildSettingsPage() {
        ScrollView sv = new ScrollView(this);
        sv.setVerticalScrollBarEnabled(false);
        LinearLayout col = vStack();
        int side = UiKit.dp(this, 18);
        col.setPadding(side, UiKit.dp(this, 2), side, UiKit.dp(this, 20));

        col.addView(sectionHeader("SYSTEM"));
        LinearLayout permGroup = makeGroup();

        LinearLayout shRow = tapRow(this::handleShizukuTap);
        shRow.addView(leadingIcon(UiKit.Glyph.DAEMON_BRIDGE));
        LinearLayout shCol = vStack();
        shCol.addView(text("Shizuku", 14.5f, UiKit.TEXT, TF_REG));
        LinearLayout shLine = statusLine();
        shizukuDot = statusDot();
        shizukuSub = text("Checking", 12f, UiKit.TEXT_DIM, TF_REG);
        shLine.addView(shizukuDot);
        shLine.addView(shizukuSub);
        shCol.addView(shLine);
        shRow.addView(shCol, weight1());
        shizukuAction = text("", 12.2f, UiKit.TEXT, TF_MED);
        shRow.addView(shizukuAction);
        permGroup.addView(shRow);

        permGroup.addView(insetDivider());

        LinearLayout batRow = tapRow(this::requestBatteryExemption);
        batRow.addView(leadingIcon(UiKit.Glyph.BATTERY_KEEP));
        LinearLayout batCol = vStack();
        batCol.addView(text("Battery", 14.5f, UiKit.TEXT, TF_REG));
        LinearLayout batLine = statusLine();
        batteryDot = statusDot();
        batterySub = text("", 12f, UiKit.TEXT_DIM, TF_REG);
        batLine.addView(batteryDot);
        batLine.addView(batterySub);
        batCol.addView(batLine);
        batRow.addView(batCol, weight1());
        batRow.addView(chevron());
        permGroup.addView(batRow);

        notifDiv = insetDivider();
        permGroup.addView(notifDiv);

        notifRow = tapRow(this::requestNotifPermission);
        notifRow.addView(leadingIcon(UiKit.Glyph.NOTIF_BELL));
        LinearLayout nCol = vStack();
        nCol.addView(text("Notifications", 14.5f, UiKit.TEXT, TF_REG));
        LinearLayout nLine = statusLine();
        notifDot = statusDot();
        notifSub = text("", 12f, UiKit.TEXT_DIM, TF_REG);
        nLine.addView(notifDot);
        nLine.addView(notifSub);
        nCol.addView(nLine);
        notifRow.addView(nCol, weight1());
        notifRow.addView(chevron());
        permGroup.addView(notifRow);
        if (Build.VERSION.SDK_INT < 33) {
            notifDiv.setVisibility(View.GONE);
            notifRow.setVisibility(View.GONE);
        }
        col.addView(permGroup);

        col.addView(sectionHeader("DISPLAY"));
        LinearLayout dispGroup = makeGroup();

        LinearLayout scRow = segRow("Scale");
        LinearLayout scTrack = segTrack();
        sc45 = segOpt("45%", () -> { prefs.setScalePct(45); updateSegments(); });
        sc60 = segOpt("60%", () -> { prefs.setScalePct(60); updateSegments(); });
        sc75 = segOpt("75%", () -> { prefs.setScalePct(75); updateSegments(); });
        sc100 = segOpt("100%", () -> { prefs.setScalePct(100); updateSegments(); });
        scTrack.addView(sc45, segW(42));
        scTrack.addView(sc60, segW(42));
        scTrack.addView(sc75, segW(42));
        scTrack.addView(sc100, segW(46));
        scRow.addView(scTrack);
        dispGroup.addView(scRow);

        dispGroup.addView(fullDivider());

        LinearLayout fpsRow = segRow("FPS cap");
        LinearLayout fpsTrack = segTrack();
        fps30 = segOpt("30", () -> { prefs.setActiveFps(30); updateSegments(); });
        fps60 = segOpt("60", () -> { prefs.setActiveFps(60); updateSegments(); });
        fpsAuto = segOpt("Max", () -> { prefs.setActiveFps(0); updateSegments(); });
        fpsTrack.addView(fps30, segW(46));
        fpsTrack.addView(fps60, segW(46));
        fpsTrack.addView(fpsAuto, segW(54));
        fpsRow.addView(fpsTrack);
        dispGroup.addView(fpsRow);

        dispGroup.addView(fullDivider());

        LinearLayout afkRow = segRow("Idle FPS");
        LinearLayout afkTrack = segTrack();
        afk5 = segOpt("5", () -> { prefs.setAfkFps(5); updateSegments(); });
        afk10 = segOpt("10", () -> { prefs.setAfkFps(10); updateSegments(); });
        afk15 = segOpt("15", () -> { prefs.setAfkFps(15); updateSegments(); });
        afk30 = segOpt("30", () -> { prefs.setAfkFps(30); updateSegments(); });
        afkTrack.addView(afk5, segW(38));
        afkTrack.addView(afk10, segW(38));
        afkTrack.addView(afk15, segW(38));
        afkTrack.addView(afk30, segW(38));
        afkRow.addView(afkTrack);
        dispGroup.addView(afkRow);

        dispGroup.addView(fullDivider());

        isolateSwitch = new UiKit.ToggleSwitch(this);
        dispGroup.addView(toggleRow("Isolate display", "Experimental screen-off mode", isolateSwitch, () -> {
            boolean next = !prefs.isIsolateDisplay();
            prefs.setIsolateDisplay(next);
            isolateSwitch.setChecked(next, true);
        }));

        dispGroup.addView(fullDivider());

        LinearLayout grpRow = hRow();
        grpRow.setPadding(UiKit.dp(this, 16), UiKit.dp(this, 11.5f), UiKit.dp(this, 16), UiKit.dp(this, 11.5f));
        grpRow.addView(text("Display group", 14.2f, UiKit.TEXT, TF_REG), weight1());
        displayGroupDot = statusDot();
        displayGroupSub = text("Idle", 12.2f, UiKit.TEXT_DIM, TF_REG);
        grpRow.addView(displayGroupDot);
        grpRow.addView(displayGroupSub);
        dispGroup.addView(grpRow);
        col.addView(dispGroup);

        col.addView(sectionHeader("SESSION"));
        LinearLayout sessGroup = makeGroup();

        autoRotSwitch = new UiKit.ToggleSwitch(this);
        sessGroup.addView(toggleRow("Auto-rotate", "Match app orientation", autoRotSwitch, () -> {
            boolean next = !prefs.isAutoRotate();
            prefs.setAutoRotate(next);
            autoRotSwitch.setChecked(next, true);
            notifyServicePrefs();
        }));

        sessGroup.addView(fullDivider());

        perfSwitch = new UiKit.ToggleSwitch(this);
        sessGroup.addView(toggleRow("Boost", "Doze whitelist & game mode", perfSwitch, () -> {
            boolean next = !prefs.isPerfMode();
            prefs.setPerfMode(next);
            perfSwitch.setChecked(next, true);
        }));

        sessGroup.addView(fullDivider());

        fpsSwitch = new UiKit.ToggleSwitch(this);
        sessGroup.addView(toggleRow("HUD", "FPS & network speed", fpsSwitch, () -> {
            boolean next = !prefs.isShowFps();
            prefs.setShowFps(next);
            fpsSwitch.setChecked(next, true);
        }));

        sessGroup.addView(fullDivider());

        muteBgSwitch = new UiKit.ToggleSwitch(this);
        sessGroup.addView(toggleRow("Mute in background", "Silence when hidden or locked", muteBgSwitch, () -> {
            boolean next = !prefs.isMuteBg();
            prefs.setMuteBg(next);
            muteBgSwitch.setChecked(next, true);
            notifyServicePrefs();
        }));

        sessGroup.addView(fullDivider());

        pillSwitch = new UiKit.ToggleSwitch(this);
        LinearLayout pillRow = tapRow(this::toggleDynamicPill);
        pillRow.setPadding(UiKit.dp(this, 16), UiKit.dp(this, 12), UiKit.dp(this, 16), UiKit.dp(this, 12));
        LinearLayout pc = vStack();
        pc.addView(text("Dynamic pill", 14.5f, UiKit.TEXT, TF_REG));
        pillSub = text("Notch overlay while AFK", 12f, UiKit.TEXT_DIM, TF_REG);
        pillSub.setPadding(0, UiKit.dp(this, 1), UiKit.dp(this, 10), 0);
        pc.addView(pillSub);
        pillRow.addView(pc, weight1());
        pillRow.addView(pillSwitch);
        sessGroup.addView(pillRow);
        col.addView(sessGroup);

        TextView foot = text("Scale applies to new sessions. Swiping Aurora Keep away keeps the daemon active until Stop.",
                11.8f, UiKit.TEXT_MUTED, TF_REG);
        foot.setLineSpacing(UiKit.dpf(this, 2.2f), 1f);
        foot.setPadding(UiKit.dp(this, 6), UiKit.dp(this, 9), UiKit.dp(this, 6), 0);
        col.addView(foot);

        col.addView(sectionHeader("ABOUT"));
        LinearLayout updGroup = makeGroup();
        LinearLayout updRow = tapRow(() -> {
            if (availableUpdate != null) showUpdateDialog(availableUpdate);
            else checkForUpdates(true);
        });
        updRow.addView(leadingIcon(UiKit.Glyph.DOWNLOAD_UPD));
        LinearLayout updCol = vStack();
        updCol.addView(text("Updates", 14.5f, UiKit.TEXT, TF_REG));
        updateSub = text("v" + AppUpdater.getCurrentVersion(this), 12f, UiKit.TEXT_DIM, TF_REG);
        updateSub.setPadding(0, UiKit.dp(this, 2), 0, 0);
        updCol.addView(updateSub);
        updRow.addView(updCol, weight1());
        updRow.addView(chevron());
        updGroup.addView(updRow);
        col.addView(updGroup);

        sv.addView(col);
        return sv;
    }

    private void toggleDynamicPill() {
        boolean next = !prefs.isDynamicPill();
        if (next && !Settings.canDrawOverlays(this)) {
            pendingDynamicPill = true;
            try {
                startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:" + getPackageName())));
            } catch (Throwable t) {
                pendingDynamicPill = false;
                Toast.makeText(this, "Enable Display over other apps in Settings.", Toast.LENGTH_LONG).show();
            }
            return;
        }
        prefs.setDynamicPill(next);
        pillSwitch.setChecked(next, true);
        pillSub.setText(next ? "Active around front camera" : "Notch overlay while AFK");
        notifyServicePrefs();
    }

    private boolean isShizukuAlive() {
        try { return Shizuku.pingBinder(); } catch (Throwable t) { return false; }
    }

    private boolean hasShizukuPerm() {
        try { return Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED; }
        catch (Throwable t) { return false; }
    }

    private void maybeAttachPreview() {
        if (activeTab != TAB_DEVICE || handoffToFullscreen) return;
        KeepService svc = KeepService.get();
        KeepProtocol.Snapshot sn = KeepService.getSnapshot();
        if (svc == null || sn == null || svc.isFullscreenActive()) return;
        if (previewSurface == null || !previewSurface.isValid()) return;
        if (previewSt != null && sn.vdW > 0 && sn.vdH > 0 && (sn.vdW != previewBufW || sn.vdH != previewBufH)) {
            previewBufW = sn.vdW;
            previewBufH = sn.vdH;
            try { previewSt.setDefaultBufferSize(sn.vdW, sn.vdH); } catch (Throwable ignored) {}
        }
        applyPreviewTransform();
        if (!previewBound) {
            prevHead = 0;
            prevFilled = 0;
            prevLastTs = Long.MIN_VALUE;
            previewBound = true;
            svc.attachHomeSurface(previewSurface);
        }
    }

    private void detachPreview(boolean markLeftNow) {
        if (!previewBound) return;
        previewBound = false;
        KeepService svc = KeepService.get();
        if (svc != null) svc.detachHomeSurface(markLeftNow);
    }

    private void releasePreviewSurface() {
        if (previewSurface != null) {
            try { previewSurface.release(); } catch (Throwable ignored) {}
            previewSurface = null;
        }
        previewSt = null;
        previewBound = false;
    }

    private void syncHomeOrientation() {
        if (appliedHomeLand == null || appliedHomeLand) {
            appliedHomeLand = false;
            setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);
        }
    }

    /** Keeps Home portrait: vertical streams fill edge-to-edge; horizontal games frame centered at full width. */
    private void applyPreviewTransform() {
        KeepProtocol.Snapshot sn = KeepService.getSnapshot();
        if (previewTv == null || sn == null) return;
        int cw = heroCard.getWidth(), ch = heroCard.getHeight();
        int vw = sn.vdW, vh = sn.vdH;
        if (cw <= 0 || ch <= 0 || vw <= 0 || vh <= 0) return;

        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) previewTv.getLayoutParams();
        if (vw > vh) {
            int targetW = cw;
            int targetH = Math.max(1, Math.min(ch, Math.round(cw * ((float) vh / vw))));
            if (lp.width != targetW || lp.height != targetH || lp.gravity != Gravity.CENTER) {
                lp.width = targetW;
                lp.height = targetH;
                lp.gravity = Gravity.CENTER;
                previewTv.setLayoutParams(lp);
            }
            previewTv.setTransform(new Matrix());
        } else {
            if (lp.width != ViewGroup.LayoutParams.MATCH_PARENT || lp.height != ViewGroup.LayoutParams.MATCH_PARENT) {
                lp.width = ViewGroup.LayoutParams.MATCH_PARENT;
                lp.height = ViewGroup.LayoutParams.MATCH_PARENT;
                lp.gravity = Gravity.CENTER;
                previewTv.setLayoutParams(lp);
            }
            float scale = Math.max((float) cw / vw, (float) ch / vh);
            Matrix m = new Matrix();
            m.setScale((vw * scale) / cw, (vh * scale) / ch, cw * 0.5f, ch * 0.5f);
            previewTv.setTransform(m);
        }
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

    private int readPreviewFps() {
        long cutoff = SystemClock.elapsedRealtimeNanos() - 1_000_000_000L;
        int n = 0;
        for (int i = 0; i < prevFilled; i++) {
            if (prevFramesNs[i] > cutoff) n++;
        }
        return n;
    }

    private void refreshUi(boolean animate) {
        updateSegments();
        if (isolateSwitch != null) isolateSwitch.setChecked(prefs.isIsolateDisplay(), animate);
        autoRotSwitch.setChecked(prefs.isAutoRotate(), animate);
        perfSwitch.setChecked(prefs.isPerfMode(), animate);
        fpsSwitch.setChecked(prefs.isShowFps(), animate);
        if (muteBgSwitch != null) muteBgSwitch.setChecked(prefs.isMuteBg(), animate);
        boolean pillOn = prefs.isDynamicPill() && Settings.canDrawOverlays(this);
        pillSwitch.setChecked(pillOn, animate);
        pillSub.setText(pillOn ? "Active around front camera" : "Notch overlay while AFK");
        updDotBadge.setVisibility(availableUpdate != null ? View.VISIBLE : View.GONE);
        syncHomeOrientation();

        boolean shAlive = isShizukuAlive();
        boolean shPerm = shAlive && hasShizukuPerm();
        if (shAlive && shPerm) {
            setDot(shizukuDot, UiKit.OK);
            setDot(idleShDot, UiKit.OK);
            shizukuSub.setText(KeepService.isAgentConnected() ? "Connected" : "Ready");
            idleShText.setText("Shizuku on");
            shizukuAction.setText("");
        } else if (shAlive) {
            setDot(shizukuDot, UiKit.WARN);
            setDot(idleShDot, UiKit.WARN);
            shizukuSub.setText("Grant access");
            idleShText.setText("Grant Shizuku");
            shizukuAction.setText("Grant");
        } else {
            setDot(shizukuDot, UiKit.DANGER);
            setDot(idleShDot, UiKit.DANGER);
            shizukuSub.setText("Stopped");
            idleShText.setText("Shizuku off");
            shizukuAction.setText("Open");
        }

        PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
        boolean batOk = pm != null && pm.isIgnoringBatteryOptimizations(getPackageName());
        setDot(batteryDot, batOk ? UiKit.OK : UiKit.WARN);
        batterySub.setText(batOk ? "Unrestricted" : "Set unrestricted");

        if (Build.VERSION.SDK_INT >= 33) {
            boolean nOk = checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED;
            setDot(notifDot, nOk ? UiKit.OK : UiKit.WARN);
            notifSub.setText(nOk ? "Allowed" : "Required");
        }

        boolean active = KeepService.hasActiveSession();
        KeepProtocol.Snapshot sn = KeepService.getSnapshot();
        if (displayGroupSub != null && displayGroupDot != null) {
            if (sn == null) {
                setDot(displayGroupDot, UiKit.TEXT_MUTED);
                displayGroupSub.setText("Idle");
            } else if (sn.hasOwnDisplayGroup()) {
                setDot(displayGroupDot, UiKit.OK);
                displayGroupSub.setText(sn.displayWakeHeld ? "Isolated · Awake" : "Isolated");
            } else if (sn.isAlwaysUnlocked()) {
                setDot(displayGroupDot, UiKit.WARN);
                displayGroupSub.setText("Shared · Unlocked");
            } else if (prefs.isIsolateDisplay()) {
                setDot(displayGroupDot, UiKit.WARN);
                displayGroupSub.setText("Shared (#" + sn.displayId + ")");
            } else {
                setDot(displayGroupDot, UiKit.OK);
                displayGroupSub.setText("Default (#" + sn.displayId + ")");
            }
        }
        List<String> saved = validLibraryApps();

        setDot(topPillDot, active ? UiKit.OK : UiKit.TEXT_MUTED);
        String activeLabel = KeepService.getActiveLabel();
        topPillLabel.setText(active && activeLabel != null ? activeLabel : "Library · " + saved.size());
        rebuildTopActionGlyph(active);

        main.removeCallbacks(uiTicker);
        main.removeCallbacks(fadeHintTask);
        if (active) {
            boolean showBackdrop = (sn == null || sn.landscape);
            ambientBg.setVisibility(showBackdrop ? View.VISIBLE : View.GONE);
            idleOverlay.setVisibility(View.GONE);
            previewTv.setVisibility(View.VISIBLE);
            liveTopBadge.setVisibility(View.VISIBLE);
            liveHintChip.setVisibility(View.VISIBLE);
            if (!hintAutoFaded) {
                liveHintChip.setAlpha(1f);
                main.postDelayed(fadeHintTask, 3200L);
            }
            cardStopPill.setVisibility(View.VISIBLE);
            cardPrimaryPill.setText("Open");
            cardPrimaryPill.setTextColor(UiKit.ACCENT_INK);
            cardPrimaryPill.setBackground(UiKit.glassWhitePill(this, 17));
            cardTitle.setText(activeLabel != null ? activeLabel : "Active");
            String pkg = KeepService.getActivePackage();
            cardAppIcon.setVisibility(View.VISIBLE);
            if (pkg != null) {
                try { cardAppIcon.setImageDrawable(getPackageManager().getApplicationIcon(pkg)); }
                catch (Throwable ignored) {}
            }
            if (sn != null && activeTab == TAB_DEVICE) maybeAttachPreview();
            updateLiveCardStats();
            main.postDelayed(uiTicker, 600L);
        } else {
            hintAutoFaded = false;
            previewBound = false;
            previewTv.setVisibility(View.INVISIBLE);
            ambientBg.setVisibility(View.VISIBLE);
            idleOverlay.setVisibility(View.VISIBLE);
            liveTopBadge.setVisibility(View.GONE);
            liveHintChip.setVisibility(View.GONE);
            cardStopPill.setVisibility(View.GONE);
            cardAppIcon.setVisibility(View.GONE);
            cardTitle.setText("Slot 1");
            cardMeta.setText("Standby");
            cardPrimaryPill.setTextColor(UiKit.TEXT);
            cardPrimaryPill.setBackground(UiKit.glassDroplet(this, 17));
            if (!saved.isEmpty()) {
                String firstName = appLabel(saved.get(0));
                idleTitleTv.setText("Ready");
                idlePrimaryBtn.setText("Start " + firstName);
                cardPrimaryPill.setText("Open");
            } else {
                idleTitleTv.setText("No apps");
                idlePrimaryBtn.setText("Add app");
                cardPrimaryPill.setText("Add");
            }
            rebuildIdleQuickRow(saved);
        }

        rebuildLibrary(saved);
        updateDynamicPill();
    }

    private void rebuildTopActionGlyph(boolean active) {
        if (rightTopBtn == null) return;
        Object tag = rightTopBtn.getTag();
        if (tag instanceof Boolean && ((Boolean) tag) == active) return;
        rightTopBtn.setTag(active);
        rightTopBtn.setBackground(active ? UiKit.glassDangerPill(this, 20) : UiKit.glassChip(this, 20));
        rightTopBtn.removeAllViews();
        topActionIcon = new UiKit.GlyphView(this, active ? UiKit.Glyph.STOP : UiKit.Glyph.PLUS,
                active ? UiKit.DANGER : UiKit.TEXT, active ? 15.5f : 17.5f);
        rightTopBtn.addView(topActionIcon, new FrameLayout.LayoutParams(
                UiKit.dp(this, 22), UiKit.dp(this, 22), Gravity.CENTER));
    }

    private void rebuildIdleQuickRow(List<String> saved) {
        idleQuickRow.removeAllViews();
        PackageManager pm = getPackageManager();
        int max = Math.min(4, saved.size());
        int sz = UiKit.dp(this, 46);
        for (int i = 0; i < max; i++) {
            final String pkg = saved.get(i);
            FrameLayout wrap = new FrameLayout(this);
            ImageView iv = roundedIconView(13);
            try { iv.setImageDrawable(pm.getApplicationIcon(pkg)); } catch (Throwable ignored) { continue; }
            wrap.addView(iv, matchParent());
            View rim = new View(this);
            rim.setBackground(new UiKit.GlassDrawable(
                    UiKit.dpf(this, 13), UiKit.dpf(this, 1f),
                    0, 0, 0, 0x22FFFFFF, 0, 0x62FFFFFF, 0x18FFFFFF, 0x0AFFFFFF, 0x30FFFFFF));
            wrap.addView(rim, matchParent());
            UiKit.addPressFeedback(wrap);
            wrap.setOnClickListener(v -> requestLaunchApp(pkg));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(sz, sz);
            if (i > 0) lp.leftMargin = UiKit.dp(this, 12);
            idleQuickRow.addView(wrap, lp);
        }
        FrameLayout add = new FrameLayout(this);
        add.setBackground(UiKit.glassDroplet(this, 13));
        UiKit.GlyphView p = new UiKit.GlyphView(this, UiKit.Glyph.PLUS, UiKit.TEXT, 18f);
        add.addView(p, new FrameLayout.LayoutParams(UiKit.dp(this, 22), UiKit.dp(this, 22), Gravity.CENTER));
        UiKit.addPressFeedback(add);
        add.setOnClickListener(v -> showAppPicker());
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(sz, sz);
        if (max > 0) alp.leftMargin = UiKit.dp(this, 12);
        idleQuickRow.addView(add, alp);
    }

    private void updateLiveCardStats() {
        KeepProtocol.Snapshot sn = KeepService.getSnapshot();
        if (sn == null) {
            liveFpsText.setText("Starting...");
            cardMeta.setText("Booting display");
            updateDynamicPill();
            return;
        }
        if (prefs.isShowFps()) {
            String spd = sampleNetSpeed();
            liveFpsText.setText(readPreviewFps() + " FPS" + (spd != null ? " · " + spd : ""));
        } else {
            liveFpsText.setText("Active");
        }
        syncHomeOrientation();
        String dur = KeepService.formatDuration(KeepService.getElapsedMs());
        String tap = sn.autoTapRunning ? " · Auto-tap" : "";
        cardMeta.setText(dur + (sn.landscape ? " · Landscape" : " · Portrait") + tap);
        if (activeTab == TAB_DEVICE) applyPreviewTransform();
        updateDynamicPill();
    }

    private void rebuildLibrary(List<String> apps) {
        libraryContainer.removeAllViews();
        PackageManager pm = getPackageManager();
        String activePkg = KeepService.getActivePackage();
        for (int i = 0; i < apps.size(); i++) {
            final String pkg = apps.get(i);
            if (i > 0) libraryContainer.addView(insetDivider());
            boolean isActive = pkg.equals(activePkg) && KeepService.hasActiveSession();
            LinearLayout row = tapRow(() -> requestLaunchApp(pkg));
            row.setPadding(UiKit.dp(this, 14), UiKit.dp(this, 11), UiKit.dp(this, 10), UiKit.dp(this, 11));
            ImageView iv = roundedIconView(11);
            try { iv.setImageDrawable(pm.getApplicationIcon(pkg)); } catch (Throwable ignored) {}
            LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(UiKit.dp(this, 40), UiKit.dp(this, 40));
            ilp.rightMargin = UiKit.dp(this, 12);
            row.addView(iv, ilp);

            LinearLayout meta = vStack();
            TextView name = text(appLabel(pkg), 14.5f, UiKit.TEXT, TF_MED);
            name.setMaxLines(1);
            name.setEllipsize(TextUtils.TruncateAt.END);
            TextView sub = text(isActive ? "Running" : "Idle", 12f,
                    isActive ? UiKit.OK : UiKit.TEXT_DIM, TF_REG);
            meta.addView(name);
            meta.addView(sub);
            row.addView(meta, weight1());

            TextView badge = text(isActive ? "Open" : "Start", 12.2f,
                    isActive ? UiKit.ACCENT_INK : UiKit.TEXT, TF_MED);
            badge.setBackground(isActive ? UiKit.glassWhitePill(this, 13) : UiKit.glassDroplet(this, 13));
            badge.setPadding(UiKit.dp(this, 13), UiKit.dp(this, 5.5f), UiKit.dp(this, 13), UiKit.dp(this, 5.5f));
            row.addView(badge);

            UiKit.GlyphView rm = new UiKit.GlyphView(this, UiKit.Glyph.CLOSE, UiKit.TEXT_MUTED, 13.5f);
            rm.setOnClickListener(v -> {
                prefs.removeApp(pkg);
                refreshUi(false);
            });
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(UiKit.dp(this, 32), UiKit.dp(this, 32));
            rlp.leftMargin = UiKit.dp(this, 4);
            row.addView(rm, rlp);
            libraryContainer.addView(row);
        }
        if (apps.isEmpty()) {
            TextView empty = text("No apps added yet.", 13f, UiKit.TEXT_DIM, TF_REG);
            empty.setPadding(UiKit.dp(this, 16), UiKit.dp(this, 16), UiKit.dp(this, 16), UiKit.dp(this, 16));
            libraryContainer.addView(empty);
        }
    }

    private void launchPrimaryLibraryApp() {
        List<String> saved = validLibraryApps();
        if (saved.isEmpty()) showAppPicker();
        else requestLaunchApp(saved.get(0));
    }

    private void requestLaunchApp(String pkg) {
        String curPkg = KeepService.getActivePackage();
        if (KeepService.hasActiveSession() && curPkg != null) {
            if (curPkg.equals(pkg)) {
                openFullscreenViewer();
                return;
            }
            confirmSwitchApp(appLabel(curPkg), pkg);
            return;
        }
        startAppSession(pkg);
    }

    private void confirmSwitchApp(String runningName, String nextPkg) {
        Dialog dlg = new Dialog(this);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout sheet = vStack();
        sheet.setBackground(UiKit.glassCard(this, 26));
        sheet.setPadding(UiKit.dp(this, 20), UiKit.dp(this, 20), UiKit.dp(this, 20), UiKit.dp(this, 14));
        sheet.addView(text("Switch app?", 17f, UiKit.TEXT, TF_MED));
        TextView msg = text("Stop " + runningName + " and start " + appLabel(nextPkg) + "?",
                13.5f, UiKit.TEXT_DIM, TF_REG);
        msg.setPadding(0, UiKit.dp(this, 7), 0, UiKit.dp(this, 18));
        sheet.addView(msg);
        LinearLayout foot = hRow();
        foot.setGravity(Gravity.END);
        TextView cancel = text("Cancel", 14f, UiKit.TEXT_DIM, TF_MED);
        cancel.setPadding(UiKit.dp(this, 16), UiKit.dp(this, 9), UiKit.dp(this, 16), UiKit.dp(this, 9));
        cancel.setOnClickListener(v -> dlg.dismiss());
        TextView go = glassPrimaryPill("Switch", () -> {
            dlg.dismiss();
            startAppSession(nextPkg);
        });
        go.setPadding(UiKit.dp(this, 20), UiKit.dp(this, 9), UiKit.dp(this, 20), UiKit.dp(this, 9));
        foot.addView(cancel);
        foot.addView(go);
        sheet.addView(foot);
        showSheetDialog(dlg, sheet, 0.86f);
    }

    private void startAppSession(String pkg) {
        if (!isShizukuAlive()) {
            Toast.makeText(this, "Start Shizuku first.", Toast.LENGTH_SHORT).show();
            handleShizukuTap();
            return;
        }
        if (!hasShizukuPerm()) {
            Shizuku.requestPermission(REQ_SHIZUKU);
            return;
        }
        handoffToFullscreen = true;
        detachPreview(false);
        selectTab(TAB_DEVICE, false);
        startForegroundService(new Intent(this, KeepService.class)
                .setAction(KeepService.ACTION_START_APP)
                .putExtra(KeepService.EXTRA_PKG, pkg)
                .putExtra(KeepService.EXTRA_OPEN_VIEWER, false));
        startActivity(new Intent(this, SessionActivity.class).putExtra("launching", true));
    }

    private void openFullscreenViewer() {
        handoffToFullscreen = true;
        detachPreview(false);
        startActivity(new Intent(this, SessionActivity.class).putExtra("launching", true));
        overridePendingTransition(0, 0);
    }

    private List<String> validLibraryApps() {
        PackageManager pm = getPackageManager();
        List<String> out = new ArrayList<>();
        for (String p : prefs.getLibraryApps()) {
            if (pm.getLaunchIntentForPackage(p) != null) out.add(p);
        }
        return out;
    }

    private String appLabel(String pkg) {
        try {
            PackageManager pm = getPackageManager();
            return pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString();
        } catch (Throwable t) {
            return pkg;
        }
    }

    private void handleShizukuTap() {
        if (isShizukuAlive()) {
            if (!hasShizukuPerm()) Shizuku.requestPermission(REQ_SHIZUKU);
            else syncWithDaemon();
            return;
        }
        Intent launch = getPackageManager().getLaunchIntentForPackage("moe.shizuku.privileged.api");
        if (launch != null) startActivity(launch);
        else Toast.makeText(this, "Install and start Shizuku first.", Toast.LENGTH_LONG).show();
    }

    private void requestBatteryExemption() {
        try {
            startActivity(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    Uri.parse("package:" + getPackageName())));
        } catch (Throwable t) {
            try { startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)); }
            catch (Throwable ignored) {}
        }
    }

    private void requestNotifPermission() {
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQ_NOTIF);
        }
    }

    private void checkForUpdates(boolean manual) {
        if (manual && updateSub != null) {
            updateSub.setText("Checking...");
            updateSub.setTextColor(UiKit.TEXT_DIM);
        }
        AppUpdater.checkLatest(this, manual, new AppUpdater.CheckCallback() {
            @Override
            public void onUpdateAvailable(AppUpdater.ReleaseInfo info) {
                if (isFinishing() || isDestroyed()) return;
                availableUpdate = info;
                updDotBadge.setVisibility(View.VISIBLE);
                updateSub.setText("v" + info.version + " available");
                updateSub.setTextColor(UiKit.OK);
                updateDynamicPill();
                showUpdateDialog(info);
            }

            @Override
            public void onUpToDate(String cur) {
                if (isFinishing() || isDestroyed()) return;
                availableUpdate = null;
                updDotBadge.setVisibility(View.GONE);
                updateSub.setText(manual ? "Up to date · v" + cur : "v" + cur);
                updateSub.setTextColor(UiKit.TEXT_DIM);
                updateDynamicPill();
                if (manual && activeTab != TAB_SETTINGS) {
                    Toast.makeText(MainActivity.this, "Up to date (v" + cur + ")", Toast.LENGTH_SHORT).show();
                }
            }

            @Override
            public void onError(String reason) {
                if (isFinishing() || isDestroyed() || !manual) return;
                updateSub.setText("GitHub unreachable");
                updateSub.setTextColor(UiKit.WARN);
                if (activeTab != TAB_SETTINGS) {
                    Toast.makeText(MainActivity.this, "GitHub unreachable", Toast.LENGTH_SHORT).show();
                }
            }
        });
    }

    private void showUpdateDialog(AppUpdater.ReleaseInfo info) {
        UpdateCheckJob.markNotified(this, info.tag);
        UpdateCheckJob.cancelNotification(this);
        dismissUpdateDialog();
        Dialog dlg = new Dialog(this);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dlg.setCanceledOnTouchOutside(false);

        LinearLayout sheet = vStack();
        sheet.setBackground(UiKit.glassCard(this, 26));
        sheet.setPadding(UiKit.dp(this, 20), UiKit.dp(this, 20), UiKit.dp(this, 20), UiKit.dp(this, 14));
        sheet.addView(text("Update ready", 17.5f, UiKit.TEXT, TF_MED));

        String sz = AppUpdater.formatBytes(info.sizeBytes);
        String meta = "v" + AppUpdater.getCurrentVersion(this) + "  →  v" + info.version + (sz.isEmpty() ? "" : "  ·  " + sz);
        TextView metaTv = text(meta, 12.5f, UiKit.OK, TF_MED);
        metaTv.setPadding(0, UiKit.dp(this, 4), 0, UiKit.dp(this, 12));
        sheet.addView(metaTv);

        if (info.notes != null && !info.notes.isEmpty()) {
            ScrollView ns = new ScrollView(this);
            ns.setVerticalScrollBarEnabled(false);
            TextView nt = text(info.notes, 13f, UiKit.TEXT_DIM, TF_REG);
            nt.setLineSpacing(UiKit.dpf(this, 2.4f), 1f);
            ns.addView(nt);
            int maxH = (int) (getResources().getDisplayMetrics().heightPixels * 0.26f);
            LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            ns.measure(
                    View.MeasureSpec.makeMeasureSpec((int) (getResources().getDisplayMetrics().widthPixels * 0.76f), View.MeasureSpec.AT_MOST),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
            if (ns.getMeasuredHeight() > maxH) nlp.height = maxH;
            nlp.bottomMargin = UiKit.dp(this, 12);
            sheet.addView(ns, nlp);
        }

        FrameLayout track = new FrameLayout(this);
        track.setBackground(UiKit.roundRect(UiKit.SURFACE_HIGH, UiKit.dpf(this, 3)));
        track.setVisibility(View.GONE);
        View fill = new View(this);
        fill.setBackground(UiKit.roundRect(UiKit.TEXT, UiKit.dpf(this, 3)));
        track.addView(fill, new FrameLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT));
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, UiKit.dp(this, 5));
        blp.bottomMargin = UiKit.dp(this, 8);
        sheet.addView(track, blp);

        TextView status = text("", 12f, UiKit.TEXT_DIM, TF_REG);
        status.setVisibility(View.GONE);
        status.setPadding(0, 0, 0, UiKit.dp(this, 6));
        sheet.addView(status);

        LinearLayout footer = hRow();
        footer.setGravity(Gravity.END);
        footer.setPadding(0, UiKit.dp(this, 6), 0, UiKit.dp(this, 2));
        TextView later = text("Later", 14f, UiKit.TEXT_DIM, TF_MED);
        later.setPadding(UiKit.dp(this, 16), UiKit.dp(this, 10), UiKit.dp(this, 16), UiKit.dp(this, 10));
        later.setOnClickListener(v -> {
            if (!AppUpdater.isDownloading()) {
                pendingInstallUpdate = null;
                AppUpdater.dismissTag(info.tag);
                dismissUpdateDialog();
            }
        });
        TextView action = glassPrimaryPill("Update", () -> handleUpdateTap(info));
        action.setPadding(UiKit.dp(this, 20), UiKit.dp(this, 9), UiKit.dp(this, 20), UiKit.dp(this, 9));
        footer.addView(later);
        footer.addView(action);
        sheet.addView(footer);

        updateDialog = dlg;
        updateDlgStatus = status;
        updateDlgAction = action;
        updateDlgBarTrack = track;
        updateDlgBarFill = fill;
        dlg.setOnDismissListener(d -> {
            updateDialog = null;
            updateDlgStatus = null;
            updateDlgAction = null;
            updateDlgBarTrack = null;
            updateDlgBarFill = null;
        });
        showSheetDialog(dlg, sheet, 0.88f);
    }

    private void handleUpdateTap(AppUpdater.ReleaseInfo info) {
        if (AppUpdater.isDownloading()) return;
        if (!getPackageManager().canRequestPackageInstalls()) {
            pendingInstallUpdate = info;
            setUpdateDialogStatus("Allow installing updates, then come back.", UiKit.WARN);
            try {
                startActivityForResult(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:" + getPackageName())), REQ_UNKNOWN_SOURCES);
            } catch (Throwable t) {
                Toast.makeText(this, "Enable Install unknown apps in Settings.", Toast.LENGTH_LONG).show();
            }
            return;
        }
        startUpdateDownload(info);
    }

    private void startUpdateDownload(AppUpdater.ReleaseInfo info) {
        if (updateDlgAction != null) {
            updateDlgAction.setEnabled(false);
            updateDlgAction.setAlpha(0.55f);
            updateDlgAction.setText("Downloading");
        }
        if (updateDlgBarTrack != null) {
            updateDlgBarTrack.setVisibility(View.VISIBLE);
            setUpdateBarFraction(0f);
        }
        setUpdateDialogStatus("Connecting...", UiKit.TEXT_DIM);

        AppUpdater.downloadAndInstall(this, info, new AppUpdater.ProgressCallback() {
            @Override
            public void onProgress(int pct, long done, long total) {
                if (isFinishing() || isDestroyed()) return;
                if (pct >= 0) {
                    setUpdateBarFraction(pct / 100f);
                    setUpdateDialogStatus(pct + "%", UiKit.TEXT_DIM);
                } else {
                    setUpdateDialogStatus(AppUpdater.formatBytes(done), UiKit.TEXT_DIM);
                }
            }

            @Override
            public void onInstalling() {
                if (isFinishing() || isDestroyed()) return;
                setUpdateBarFraction(1f);
                if (updateDlgAction != null) updateDlgAction.setText("Installing");
                setUpdateDialogStatus("Opening installer...", UiKit.OK);
            }

            @Override
            public void onError(String reason) {
                if (isFinishing() || isDestroyed()) return;
                if (updateDlgBarTrack != null) updateDlgBarTrack.setVisibility(View.GONE);
                if (updateDlgAction != null) {
                    updateDlgAction.setEnabled(true);
                    updateDlgAction.setAlpha(1f);
                    updateDlgAction.setText("Retry");
                }
                setUpdateDialogStatus(reason, UiKit.DANGER);
            }
        });
    }

    private void setUpdateDialogStatus(String msg, int color) {
        if (updateDlgStatus == null) return;
        updateDlgStatus.setText(msg);
        updateDlgStatus.setTextColor(color);
        updateDlgStatus.setVisibility(View.VISIBLE);
    }

    private void setUpdateBarFraction(float frac) {
        if (updateDlgBarTrack == null || updateDlgBarFill == null) return;
        int w = updateDlgBarTrack.getWidth();
        if (w <= 0) { updateDlgBarTrack.post(() -> setUpdateBarFraction(frac)); return; }
        ViewGroup.LayoutParams lp = updateDlgBarFill.getLayoutParams();
        lp.width = Math.max(0, Math.round(w * Math.max(0f, Math.min(1f, frac))));
        updateDlgBarFill.setLayoutParams(lp);
    }

    private void dismissUpdateDialog() {
        if (updateDialog != null) {
            try { updateDialog.dismiss(); } catch (Throwable ignored) {}
            updateDialog = null;
        }
    }

    private void showAppPicker() {
        PackageManager pm = getPackageManager();
        List<ResolveInfo> resolved = pm.queryIntentActivities(
                new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0);
        Collections.sort(resolved, (a, b) -> {
            if (Prefs.ROBLOX_PKG.equals(a.activityInfo.packageName)) return -1;
            if (Prefs.ROBLOX_PKG.equals(b.activityInfo.packageName)) return 1;
            return a.loadLabel(pm).toString().compareToIgnoreCase(b.loadLabel(pm).toString());
        });
        Set<String> selected = prefs.getLibrarySet();
        List<ResolveInfo> apps = new ArrayList<>();
        List<String> seen = new ArrayList<>();
        for (ResolveInfo ri : resolved) {
            String p = ri.activityInfo.packageName;
            if (!p.equals(getPackageName()) && !seen.contains(p)) { seen.add(p); apps.add(ri); }
        }

        Dialog dlg = new Dialog(this);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout sheet = vStack();
        sheet.setBackground(UiKit.glassCard(this, 26));
        sheet.setPadding(UiKit.dp(this, 16), UiKit.dp(this, 18), UiKit.dp(this, 16), UiKit.dp(this, 12));

        LinearLayout head = hRow();
        head.setPadding(UiKit.dp(this, 4), 0, UiKit.dp(this, 4), UiKit.dp(this, 12));
        head.addView(text("Pick apps", 17f, UiKit.TEXT, TF_MED), weight1());
        TextView countTv = text(selected.size() + " selected", 12f, UiKit.TEXT_DIM, TF_REG);
        head.addView(countTv);
        sheet.addView(head);

        LinearLayout searchWrap = hRow();
        searchWrap.setBackground(UiKit.roundRectStroke(UiKit.SURFACE_HIGH, UiKit.dpf(this, 14), 1, 0x1EFFFFFF));
        searchWrap.setPadding(UiKit.dp(this, 12), UiKit.dp(this, 2), UiKit.dp(this, 12), UiKit.dp(this, 2));
        UiKit.GlyphView sIcon = new UiKit.GlyphView(this, UiKit.Glyph.SEARCH, UiKit.TEXT_MUTED, 16f);
        LinearLayout.LayoutParams siLp = new LinearLayout.LayoutParams(UiKit.dp(this, 20), UiKit.dp(this, 20));
        siLp.rightMargin = UiKit.dp(this, 8);
        searchWrap.addView(sIcon, siLp);
        EditText search = new EditText(this);
        search.setHint("Search");
        search.setHintTextColor(UiKit.TEXT_MUTED);
        search.setTextColor(UiKit.TEXT);
        search.setTextSize(14f);
        search.setSingleLine(true);
        search.setBackground(null);
        search.setPadding(0, UiKit.dp(this, 9), 0, UiKit.dp(this, 9));
        searchWrap.addView(search, weight1());
        LinearLayout.LayoutParams swLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        swLp.bottomMargin = UiKit.dp(this, 10);
        sheet.addView(searchWrap, swLp);

        ScrollView sv = new ScrollView(this);
        sv.setVerticalScrollBarEnabled(false);
        LinearLayout listCol = vStack();
        sv.addView(listCol);
        sheet.addView(sv, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                (int) (getResources().getDisplayMetrics().heightPixels * 0.48f)));

        Runnable render = () -> {
            listCol.removeAllViews();
            String q = search.getText().toString().trim().toLowerCase(Locale.ROOT);
            for (ResolveInfo ri : apps) {
                String pkg = ri.activityInfo.packageName;
                String label = ri.loadLabel(pm).toString();
                if (!q.isEmpty() && !label.toLowerCase(Locale.ROOT).contains(q)
                        && !pkg.toLowerCase(Locale.ROOT).contains(q)) continue;
                LinearLayout row = hRow();
                row.setPadding(UiKit.dp(this, 6), UiKit.dp(this, 9), UiKit.dp(this, 6), UiKit.dp(this, 9));
                ImageView iv = roundedIconView(10);
                iv.setImageDrawable(ri.loadIcon(pm));
                LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(UiKit.dp(this, 36), UiKit.dp(this, 36));
                ilp.rightMargin = UiKit.dp(this, 12);
                row.addView(iv, ilp);
                TextView tv = text(label, 14f, UiKit.TEXT, TF_REG);
                tv.setMaxLines(1);
                tv.setEllipsize(TextUtils.TruncateAt.END);
                row.addView(tv, weight1());
                View check = new View(this);
                int csz = UiKit.dp(this, 18);
                styleCheck(check, selected.contains(pkg));
                row.addView(check, new LinearLayout.LayoutParams(csz, csz));
                row.setOnClickListener(v -> {
                    if (selected.contains(pkg)) selected.remove(pkg);
                    else selected.add(pkg);
                    styleCheck(check, selected.contains(pkg));
                    countTv.setText(selected.size() + " selected");
                });
                listCol.addView(row);
            }
        };
        render.run();
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { render.run(); }
            @Override public void afterTextChanged(Editable s) {}
        });

        LinearLayout footer = hRow();
        footer.setGravity(Gravity.END);
        footer.setPadding(0, UiKit.dp(this, 10), 0, UiKit.dp(this, 2));
        TextView cancel = text("Cancel", 14f, UiKit.TEXT_DIM, TF_MED);
        cancel.setPadding(UiKit.dp(this, 16), UiKit.dp(this, 10), UiKit.dp(this, 16), UiKit.dp(this, 10));
        cancel.setOnClickListener(v -> dlg.dismiss());
        TextView save = glassPrimaryPill("Save", () -> {
            prefs.setLibraryApps(new ArrayList<>(selected));
            dlg.dismiss();
            refreshUi(false);
        });
        save.setPadding(UiKit.dp(this, 20), UiKit.dp(this, 9), UiKit.dp(this, 20), UiKit.dp(this, 9));
        footer.addView(cancel);
        footer.addView(save);
        sheet.addView(footer);
        showSheetDialog(dlg, sheet, 0.90f);
    }

    private void showSheetDialog(Dialog dlg, View content, float widthRatio) {
        dlg.setContentView(content);
        Window w = dlg.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            WindowManager.LayoutParams wlp = w.getAttributes();
            wlp.width = (int) (getResources().getDisplayMetrics().widthPixels * widthRatio);
            wlp.dimAmount = 0.66f;
            w.setAttributes(wlp);
            UiKit.applyDialogBlur(w, this, 18);
        }
        dlg.show();
    }

    private void updateSegments() {
        int sc = prefs.getScalePct();
        styleSeg(sc45, sc == 45);
        styleSeg(sc60, sc == 60);
        styleSeg(sc75, sc == 75);
        styleSeg(sc100, sc == 100);

        int fps = prefs.getActiveFps();
        styleSeg(fps30, fps == 30);
        styleSeg(fps60, fps == 60);
        styleSeg(fpsAuto, fps == 0);

        int afk = prefs.getAfkFps();
        styleSeg(afk5, afk == 5);
        styleSeg(afk10, afk == 10);
        styleSeg(afk15, afk == 15);
        styleSeg(afk30, afk == 30);
    }

    private LinearLayout makeGroup() {
        LinearLayout g = vStack();
        g.setBackground(UiKit.glassCard(this, 22));
        return g;
    }

    private TextView sectionHeader(String label) {
        TextView tv = text(label, 10.8f, UiKit.TEXT_MUTED, TF_MED);
        tv.setLetterSpacing(0.09f);
        tv.setPadding(UiKit.dp(this, 6), UiKit.dp(this, 14), UiKit.dp(this, 6), UiKit.dp(this, 7));
        return tv;
    }

    private LinearLayout tapRow(Runnable onClick) {
        LinearLayout r = hRow();
        r.setPadding(UiKit.dp(this, 16), UiKit.dp(this, 12.5f), UiKit.dp(this, 16), UiKit.dp(this, 12.5f));
        r.setOnClickListener(v -> onClick.run());
        return r;
    }

    private LinearLayout toggleRow(String title, String sub, UiKit.ToggleSwitch sw, Runnable onToggle) {
        LinearLayout r = tapRow(onToggle);
        r.setPadding(UiKit.dp(this, 16), UiKit.dp(this, 11.5f), UiKit.dp(this, 16), UiKit.dp(this, 11.5f));
        LinearLayout c = vStack();
        c.addView(text(title, 14.5f, UiKit.TEXT, TF_REG));
        TextView s = text(sub, 12f, UiKit.TEXT_DIM, TF_REG);
        s.setPadding(0, UiKit.dp(this, 1), UiKit.dp(this, 10), 0);
        c.addView(s);
        r.addView(c, weight1());
        r.addView(sw);
        return r;
    }

    private LinearLayout segRow(String label) {
        LinearLayout r = hRow();
        r.setPadding(UiKit.dp(this, 16), UiKit.dp(this, 10.5f), UiKit.dp(this, 12), UiKit.dp(this, 10.5f));
        r.addView(text(label, 14.2f, UiKit.TEXT, TF_REG), weight1());
        return r;
    }

    private LinearLayout segTrack() {
        LinearLayout t = hRow();
        int p = UiKit.dp(this, 3);
        t.setPadding(p, p, p, p);
        t.setBackground(UiKit.roundRectStroke(0xFF0A0B0F, UiKit.dpf(this, 12), 1, 0x1AFFFFFF));
        return t;
    }

    private TextView segOpt(String label, Runnable onClick) {
        TextView tv = text(label, 11.8f, UiKit.TEXT_DIM, TF_MED);
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(0, UiKit.dp(this, 6), 0, UiKit.dp(this, 6));
        tv.setOnClickListener(v -> onClick.run());
        return tv;
    }

    private void styleSeg(TextView tv, boolean active) {
        tv.setBackground(active ? UiKit.glassDroplet(this, 9) : null);
        tv.setTextColor(active ? UiKit.TEXT : UiKit.TEXT_DIM);
    }

    private void styleCheck(View dot, boolean on) {
        float r = UiKit.dpf(this, 9);
        dot.setBackground(on
                ? UiKit.roundRectStroke(UiKit.TEXT, r, UiKit.dp(this, 4), 0xFF232730)
                : UiKit.roundRectStroke(Color.TRANSPARENT, r, UiKit.dp(this, 1.5f), 0x3DFFFFFF));
    }

    private TextView glassPrimaryPill(String label, Runnable onClick) {
        TextView tv = text(label, 13.5f, UiKit.ACCENT_INK, TF_MED);
        tv.setGravity(Gravity.CENTER);
        tv.setBackground(UiKit.glassWhitePill(this, 18));
        tv.setPadding(UiKit.dp(this, 16), UiKit.dp(this, 9), UiKit.dp(this, 16), UiKit.dp(this, 9));
        UiKit.addPressFeedback(tv);
        tv.setOnClickListener(v -> onClick.run());
        return tv;
    }

    private ImageView roundedIconView(float radiusDp) {
        ImageView iv = new ImageView(this);
        iv.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), UiKit.dpf(MainActivity.this, radiusDp));
            }
        });
        iv.setClipToOutline(true);
        return iv;
    }

    private View leadingIcon(UiKit.Glyph g) {
        UiKit.GlyphView gv = new UiKit.GlyphView(this, g, 0xFFB5BCC8, 19f);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(UiKit.dp(this, 24), UiKit.dp(this, 24));
        lp.rightMargin = UiKit.dp(this, 13);
        gv.setLayoutParams(lp);
        return gv;
    }

    private View chevron() {
        UiKit.GlyphView gv = new UiKit.GlyphView(this, UiKit.Glyph.CHEVRON, UiKit.TEXT_MUTED, 14.5f);
        gv.setLayoutParams(new LinearLayout.LayoutParams(UiKit.dp(this, 18), UiKit.dp(this, 18)));
        return gv;
    }

    private LinearLayout statusLine() {
        LinearLayout l = hRow();
        l.setPadding(0, UiKit.dp(this, 2), 0, 0);
        return l;
    }

    private View statusDot() {
        View d = new View(this);
        int sz = UiKit.dp(this, 6);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(sz, sz);
        lp.rightMargin = UiKit.dp(this, 6);
        d.setLayoutParams(lp);
        return d;
    }

    private void setDot(View d, int color) { d.setBackground(UiKit.roundRect(color, UiKit.dpf(this, 4))); }

    private View insetDivider() {
        View d = new View(this);
        d.setBackgroundColor(UiKit.HAIRLINE);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1);
        lp.leftMargin = UiKit.dp(this, 53);
        d.setLayoutParams(lp);
        return d;
    }

    private View fullDivider() {
        View d = new View(this);
        d.setBackgroundColor(UiKit.HAIRLINE);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1);
        lp.leftMargin = UiKit.dp(this, 16);
        lp.rightMargin = UiKit.dp(this, 16);
        d.setLayoutParams(lp);
        return d;
    }

    private LinearLayout hRow() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.HORIZONTAL);
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }

    private LinearLayout vStack() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    private TextView text(String s, float sp, int color, Typeface tf) {
        TextView tv = new TextView(this);
        tv.setText(s);
        tv.setTextSize(sp);
        tv.setTextColor(color);
        tv.setTypeface(tf);
        return tv;
    }

    private FrameLayout.LayoutParams matchParent() {
        return new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
    }

    private LinearLayout.LayoutParams weight1() {
        return new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
    }

    private LinearLayout.LayoutParams segW(int dpVal) {
        return new LinearLayout.LayoutParams(UiKit.dp(this, dpVal), ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    /** Monochrome smoked-titanium ambient refraction layer inside the virtual-device frame. */
    private static final class AmbientCanvas extends View {
        private final Paint base = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint glowA = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint glowB = new Paint(Paint.ANTI_ALIAS_FLAG);

        AmbientCanvas(Context ctx) { super(ctx); }

        @Override
        protected void onSizeChanged(int w, int h, int oldw, int oldh) {
            if (w <= 0 || h <= 0) return;
            base.setShader(new LinearGradient(0, 0, w * 0.65f, h,
                    new int[]{0xFF13151B, 0xFF08090C, 0xFF0E1015},
                    new float[]{0f, 0.54f, 1f}, Shader.TileMode.CLAMP));
            glowA.setShader(new RadialGradient(w * 0.24f, h * 0.16f, Math.max(w, h) * 0.66f,
                    new int[]{0x28FFFFFF, 0x0BD4DAE4, 0x00000000},
                    new float[]{0f, 0.46f, 1f}, Shader.TileMode.CLAMP));
            glowB.setShader(new RadialGradient(w * 0.84f, h * 0.78f, Math.max(w, h) * 0.58f,
                    new int[]{0x1BC2CAD8, 0x06FFFFFF, 0x00000000},
                    new float[]{0f, 0.50f, 1f}, Shader.TileMode.CLAMP));
        }

        @Override
        protected void onDraw(Canvas c) {
            int w = getWidth(), h = getHeight();
            c.drawRect(0, 0, w, h, base);
            c.drawRect(0, 0, w, h, glowA);
            c.drawRect(0, 0, w, h, glowB);
        }
    }
}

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
 * Cloud-phone style home screen for Aurora Keep (single active session).
 * Streams the active Shizuku VirtualDisplay live inside the hero card; tapping it enters fullscreen.
 * Uses a floating three-tab pill bar (Device, Apps, Settings) with built-in GitHub Releases updates.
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
    private Boolean appliedHomeLand = null;

    private LinearLayout brandBar;
    private LinearLayout deviceToolbar;
    private FrameLayout navWrap;
    private LinearLayout navPill;
    private LinearLayout cardFoot;
    private View devicePage;
    private View appsPage;
    private View settingsPage;
    private UiKit.GlyphView[] navIcons = new UiKit.GlyphView[3];
    private View[] navBgs = new View[3];

    // Device page (live showcase card)
    private View topPillDot;
    private TextView topPillLabel;
    private View updDotBadge;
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
    private View shizukuDot, batteryDot, notifDot;
    private TextView shizukuSub, shizukuAction;
    private TextView batterySub, notifSub;
    private LinearLayout notifRow;
    private View notifDiv;
    private TextView sc45, sc60, sc75, sc100;
    private TextView fps30, fps60, fpsAuto;
    private TextView afk5, afk10, afk15, afk30;
    private UiKit.ToggleSwitch autoRotSwitch;
    private UiKit.ToggleSwitch perfSwitch;
    private UiKit.ToggleSwitch fpsSwitch;
    private TextView ramFootnote;
    private TextView updateSub;

    // Update dialog state
    private AppUpdater.ReleaseInfo availableUpdate;
    private AppUpdater.ReleaseInfo pendingInstallUpdate;
    private Dialog updateDialog;
    private TextView updateDlgStatus;
    private TextView updateDlgAction;
    private View updateDlgBarTrack;
    private View updateDlgBarFill;

    private final Shizuku.OnRequestPermissionResultListener shizukuPermRx = (code, res) -> runOnUiThread(() -> {
        if (res == PackageManager.PERMISSION_GRANTED) syncWithDaemon();
        refreshUi(false);
    });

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
            if ("cancelled".equals(msg)) setUpdateDialogStatus("Update cancelled.", UiKit.TEXT_DIM);
            else if (msg != null && !msg.isEmpty()) setUpdateDialogStatus(msg, UiKit.DANGER);
        }
    };

    private final Runnable uiTicker = new Runnable() {
        @Override
        public void run() {
            if (KeepService.hasActiveSession() && activeTab == TAB_DEVICE) {
                updateLiveCardStats();
                main.postDelayed(this, 600L);
            }
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = new Prefs(this);
        Shizuku.addRequestPermissionResultListener(shizukuPermRx);
        setContentView(buildRoot());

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
        selectTab(TAB_DEVICE);
        checkForUpdates(false);
    }

    @Override
    protected void onResume() {
        super.onResume();
        handoffToFullscreen = false;
        AppUpdater.setForegroundActivity(this);
        if (!KeepService.isAgentConnected()) syncWithDaemon();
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
        super.onPause();
    }

    @Override
    protected void onStop() {
        main.removeCallbacks(uiTicker);
        detachPreview(!handoffToFullscreen);
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        main.removeCallbacks(uiTicker);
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
        applyChromeDensity(newConfig.orientation == Configuration.ORIENTATION_LANDSCAPE);
        applyPreviewTransform();
    }

    @Override
    public void onBackPressed() {
        if (activeTab != TAB_DEVICE) {
            selectTab(TAB_DEVICE);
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

    private View buildRoot() {
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(UiKit.BG);
        root.addView(new UiKit.TopGlow(this), new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, UiKit.dp(this, 240)));

        LinearLayout shell = vStack();

        // Centered brand wordmark mirroring the clean cloud-phone header
        brandBar = hRow();
        brandBar.setGravity(Gravity.CENTER);
        brandBar.setPadding(0, UiKit.dp(this, 14), 0, UiKit.dp(this, 10));
        ImageView mark = new ImageView(this);
        mark.setImageResource(R.drawable.ic_launcher_mark);
        int mSz = UiKit.dp(this, 26);
        LinearLayout.LayoutParams mLp = new LinearLayout.LayoutParams(mSz, mSz);
        mLp.rightMargin = UiKit.dp(this, 8);
        brandBar.addView(mark, mLp);
        TextView word = text("Aurora Keep", 18.5f, UiKit.TEXT, TF_MED);
        word.setLetterSpacing(-0.02f);
        brandBar.addView(word);
        shell.addView(brandBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // Tab content frame
        FrameLayout pages = new FrameLayout(this);
        devicePage = buildDevicePage();
        appsPage = buildAppsPage();
        settingsPage = buildSettingsPage();
        pages.addView(devicePage, matchParent());
        pages.addView(appsPage, matchParent());
        pages.addView(settingsPage, matchParent());
        shell.addView(pages, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // Floating pill bottom navigation bar
        navWrap = new FrameLayout(this);
        int sidePad = UiKit.dp(this, 22);
        navWrap.setPadding(sidePad, UiKit.dp(this, 10), sidePad, UiKit.dp(this, 16));
        navPill = hRow();
        navPill.setBackground(UiKit.roundRectStroke(0xF013181F, UiKit.dpf(this, 30), 1, 0x22FFFFFF));
        navPill.setPadding(UiKit.dp(this, 8), UiKit.dp(this, 6), UiKit.dp(this, 8), UiKit.dp(this, 6));
        navPill.setElevation(UiKit.dpf(this, 6));

        navPill.addView(makeNavItem(TAB_DEVICE, UiKit.Glyph.PHONE, "Device"), weight1());
        navPill.addView(makeNavItem(TAB_APPS, UiKit.Glyph.GRID, "Apps"), weight1());
        navPill.addView(makeNavItem(TAB_SETTINGS, UiKit.Glyph.GEAR, "Settings"), weight1());
        navWrap.addView(navPill, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, UiKit.dp(this, 56)));
        shell.addView(navWrap, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        applyChromeDensity(getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE);
        root.addView(shell, matchParent());
        return root;
    }

    private View makeNavItem(int tab, UiKit.Glyph glyph, String desc) {
        FrameLayout slot = new FrameLayout(this);
        slot.setContentDescription(desc);
        View bg = new View(this);
        bg.setBackground(UiKit.roundRect(UiKit.SURFACE_HIGH, UiKit.dpf(this, 22)));
        FrameLayout.LayoutParams bgLp = new FrameLayout.LayoutParams(UiKit.dp(this, 64), UiKit.dp(this, 42));
        bgLp.gravity = Gravity.CENTER;
        slot.addView(bg, bgLp);

        UiKit.GlyphView iv = new UiKit.GlyphView(this, glyph, UiKit.TEXT_DIM, 20.5f);
        FrameLayout.LayoutParams iLp = new FrameLayout.LayoutParams(UiKit.dp(this, 28), UiKit.dp(this, 28));
        iLp.gravity = Gravity.CENTER;
        slot.addView(iv, iLp);

        navBgs[tab] = bg;
        navIcons[tab] = iv;
        slot.setOnClickListener(v -> selectTab(tab));
        return slot;
    }

    private void selectTab(int tab) {
        activeTab = tab;
        devicePage.setVisibility(tab == TAB_DEVICE ? View.VISIBLE : View.GONE);
        appsPage.setVisibility(tab == TAB_APPS ? View.VISIBLE : View.GONE);
        settingsPage.setVisibility(tab == TAB_SETTINGS ? View.VISIBLE : View.GONE);
        for (int i = 0; i < 3; i++) {
            boolean on = (i == tab);
            navBgs[i].setVisibility(on ? View.VISIBLE : View.INVISIBLE);
            navIcons[i].setTint(on ? UiKit.TEXT : UiKit.TEXT_MUTED);
        }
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
        col.setPadding(side, UiKit.dp(this, 2), side, UiKit.dp(this, 4));

        // Floating pill toolbar row matching the reference layout
        deviceToolbar = hRow();
        deviceToolbar.setPadding(0, 0, 0, UiKit.dp(this, 14));
        LinearLayout bar = deviceToolbar;

        LinearLayout slotPill = hRow();
        slotPill.setBackground(UiKit.roundRectStroke(UiKit.SURFACE, UiKit.dpf(this, 21), 1, UiKit.BORDER));
        slotPill.setPadding(UiKit.dp(this, 14), UiKit.dp(this, 10), UiKit.dp(this, 12), UiKit.dp(this, 10));
        topPillDot = new View(this);
        int dsz = UiKit.dp(this, 7);
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(dsz, dsz);
        dlp.rightMargin = UiKit.dp(this, 8);
        slotPill.addView(topPillDot, dlp);
        topPillLabel = text("Single slot", 13.5f, UiKit.TEXT, TF_MED);
        slotPill.addView(topPillLabel);
        UiKit.GlyphView chev = new UiKit.GlyphView(this, UiKit.Glyph.CHEVRON, UiKit.TEXT_DIM, 13.5f);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(UiKit.dp(this, 16), UiKit.dp(this, 16));
        clp.leftMargin = UiKit.dp(this, 6);
        slotPill.addView(chev, clp);
        UiKit.addPressFeedback(slotPill);
        slotPill.setOnClickListener(v -> selectTab(TAB_APPS));
        bar.addView(slotPill);

        // Explicit 1px spacer height avoids expanding the toolbar row to fill the entire vertical LinearLayout
        bar.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));

        int circ = UiKit.dp(this, 42);
        FrameLayout updBtn = new FrameLayout(this);
        updBtn.setBackground(UiKit.roundRectStroke(UiKit.SURFACE, circ * 0.5f, 1, UiKit.BORDER));
        UiKit.GlyphView updIcon = new UiKit.GlyphView(this, UiKit.Glyph.DOWNLOAD_UPD, UiKit.TEXT_DIM, 18.5f);
        FrameLayout.LayoutParams uiLp = new FrameLayout.LayoutParams(UiKit.dp(this, 24), UiKit.dp(this, 24));
        uiLp.gravity = Gravity.CENTER;
        updBtn.addView(updIcon, uiLp);
        updDotBadge = new View(this);
        updDotBadge.setBackground(UiKit.roundRect(UiKit.ACCENT, UiKit.dpf(this, 3.5f)));
        updDotBadge.setVisibility(View.GONE);
        FrameLayout.LayoutParams ubLp = new FrameLayout.LayoutParams(UiKit.dp(this, 7), UiKit.dp(this, 7));
        ubLp.gravity = Gravity.TOP | Gravity.END;
        ubLp.topMargin = UiKit.dp(this, 9);
        ubLp.rightMargin = UiKit.dp(this, 9);
        updBtn.addView(updDotBadge, ubLp);
        UiKit.addPressFeedback(updBtn);
        updBtn.setOnClickListener(v -> {
            if (availableUpdate != null) showUpdateDialog(availableUpdate);
            else {
                Toast.makeText(this, "Checking for updates...", Toast.LENGTH_SHORT).show();
                checkForUpdates(true);
            }
        });
        LinearLayout.LayoutParams uBtnLp = new LinearLayout.LayoutParams(circ, circ);
        uBtnLp.rightMargin = UiKit.dp(this, 8);
        bar.addView(updBtn, uBtnLp);

        FrameLayout rightBtn = new FrameLayout(this);
        rightBtn.setBackground(UiKit.roundRectStroke(UiKit.SURFACE, circ * 0.5f, 1, UiKit.BORDER));
        topActionIcon = new UiKit.GlyphView(this, UiKit.Glyph.PLUS, UiKit.TEXT, 18.5f);
        FrameLayout.LayoutParams taLp = new FrameLayout.LayoutParams(UiKit.dp(this, 24), UiKit.dp(this, 24));
        taLp.gravity = Gravity.CENTER;
        rightBtn.addView(topActionIcon, taLp);
        UiKit.addPressFeedback(rightBtn);
        rightBtn.setOnClickListener(v -> {
            if (KeepService.hasActiveSession()) {
                startService(new Intent(this, KeepService.class).setAction(KeepService.ACTION_STOP));
            } else {
                showAppPicker();
            }
        });
        bar.addView(rightBtn, new LinearLayout.LayoutParams(circ, circ));
        col.addView(bar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // Tall rounded live virtual-screen card
        heroCard = new FrameLayout(this);
        heroCard.setBackgroundColor(0xFF0A0E13);
        heroCard.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), UiKit.dpf(MainActivity.this, 28));
            }
        });
        heroCard.setClipToOutline(true);
        final GestureDetector cardGestures = new GestureDetector(this, new GestureDetector.SimpleOnGestureListener() {
            @Override
            public boolean onDown(MotionEvent e) {
                return true;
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

        // Subtle top & bottom gradient scrims for crisp overlay contrast
        View topScrim = new View(this);
        topScrim.setBackground(new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM, new int[]{0x8A06090D, 0x0006090D}));
        FrameLayout.LayoutParams tsLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, UiKit.dp(this, 88));
        tsLp.gravity = Gravity.TOP;
        heroCard.addView(topScrim, tsLp);

        View botScrim = new View(this);
        botScrim.setBackground(new GradientDrawable(
                GradientDrawable.Orientation.BOTTOM_TOP, new int[]{0xE006090D, 0x7A06090D, 0x0006090D}));
        FrameLayout.LayoutParams bsLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, UiKit.dp(this, 190));
        bsLp.gravity = Gravity.BOTTOM;
        heroCard.addView(botScrim, bsLp);

        // Top live pill & subtle tap hint (shown while running)
        liveTopBadge = hRow();
        liveTopBadge.setBackground(UiKit.roundRectStroke(0x9E0B1016, UiKit.dpf(this, 14), 1, 0x2AFFFFFF));
        liveTopBadge.setPadding(UiKit.dp(this, 10), UiKit.dp(this, 5), UiKit.dp(this, 10), UiKit.dp(this, 5));
        View liveDot = new View(this);
        liveDot.setBackground(UiKit.roundRect(UiKit.ACCENT, UiKit.dpf(this, 3.5f)));
        LinearLayout.LayoutParams ldLp = new LinearLayout.LayoutParams(UiKit.dp(this, 7), UiKit.dp(this, 7));
        ldLp.rightMargin = UiKit.dp(this, 6);
        liveTopBadge.addView(liveDot, ldLp);
        liveFpsText = text("LIVE", 11.2f, UiKit.TEXT, TF_MED);
        liveFpsText.setFontFeatureSettings("tnum");
        liveTopBadge.addView(liveFpsText);
        FrameLayout.LayoutParams ltbLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ltbLp.gravity = Gravity.TOP | Gravity.START;
        ltbLp.leftMargin = UiKit.dp(this, 16);
        ltbLp.topMargin = UiKit.dp(this, 16);
        heroCard.addView(liveTopBadge, ltbLp);

        liveHintChip = text("Double-tap", 11.2f, 0xCCEEF2F5, TF_REG);
        liveHintChip.setBackground(UiKit.roundRect(0x7A0B1016, UiKit.dpf(this, 14)));
        liveHintChip.setPadding(UiKit.dp(this, 10), UiKit.dp(this, 5), UiKit.dp(this, 10), UiKit.dp(this, 5));
        FrameLayout.LayoutParams lhcLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lhcLp.gravity = Gravity.TOP | Gravity.END;
        lhcLp.rightMargin = UiKit.dp(this, 16);
        lhcLp.topMargin = UiKit.dp(this, 16);
        heroCard.addView(liveHintChip, lhcLp);

        // Idle center content (shown when no session is active)
        idleOverlay = vStack();
        idleOverlay.setGravity(Gravity.CENTER_HORIZONTAL);
        idleOverlay.setPadding(UiKit.dp(this, 28), 0, UiKit.dp(this, 28), UiKit.dp(this, 64));

        LinearLayout shBadge = hRow();
        shBadge.setBackground(UiKit.roundRectStroke(0x9410161D, UiKit.dpf(this, 14), 1, 0x24FFFFFF));
        shBadge.setPadding(UiKit.dp(this, 12), UiKit.dp(this, 6), UiKit.dp(this, 12), UiKit.dp(this, 6));
        idleShDot = new View(this);
        LinearLayout.LayoutParams isdLp = new LinearLayout.LayoutParams(UiKit.dp(this, 6.5f), UiKit.dp(this, 6.5f));
        isdLp.rightMargin = UiKit.dp(this, 7);
        shBadge.addView(idleShDot, isdLp);
        idleShText = text("Checking Shizuku", 12f, UiKit.TEXT_DIM, TF_MED);
        shBadge.addView(idleShText);
        shBadge.setOnClickListener(v -> handleShizukuTap());
        LinearLayout.LayoutParams shbLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        shbLp.bottomMargin = UiKit.dp(this, 18);
        idleOverlay.addView(shBadge, shbLp);

        TextView idleTitle = text("Virtual screen idle", 21f, UiKit.TEXT, TF_MED);
        idleTitle.setLetterSpacing(-0.02f);
        idleTitle.setGravity(Gravity.CENTER);
        idleOverlay.addView(idleTitle, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView idleDesc = text("Keep one app alive in the background with Shizuku.", 13f, 0xB8A6B2C0, TF_REG);
        idleDesc.setGravity(Gravity.CENTER);
        idleDesc.setPadding(0, UiKit.dp(this, 6), 0, UiKit.dp(this, 22));
        idleOverlay.addView(idleDesc, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        idlePrimaryBtn = pillButton("Choose an app", UiKit.ACCENT, UiKit.ACCENT_INK, this::launchPrimaryLibraryApp);
        idlePrimaryBtn.setPadding(UiKit.dp(this, 24), UiKit.dp(this, 11), UiKit.dp(this, 24), UiKit.dp(this, 11));
        idleOverlay.addView(idlePrimaryBtn, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        idleQuickRow = hRow();
        idleQuickRow.setGravity(Gravity.CENTER);
        idleQuickRow.setPadding(0, UiKit.dp(this, 24), 0, 0);
        idleOverlay.addView(idleQuickRow, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        FrameLayout.LayoutParams ioLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ioLp.gravity = Gravity.CENTER;
        heroCard.addView(idleOverlay, ioLp);

        // Bottom info bar inside the card (mirrors Seaphone bottom-left title/timer/pill + bottom-right gear)
        cardFoot = hRow();
        cardFoot.setGravity(Gravity.BOTTOM);
        cardFoot.setPadding(UiKit.dp(this, 18), 0, UiKit.dp(this, 16), UiKit.dp(this, 18));

        LinearLayout footLeft = vStack();
        LinearLayout titleRow = hRow();
        cardAppIcon = roundedIconView(6);
        LinearLayout.LayoutParams caiLp = new LinearLayout.LayoutParams(UiKit.dp(this, 22), UiKit.dp(this, 22));
        caiLp.rightMargin = UiKit.dp(this, 8);
        titleRow.addView(cardAppIcon, caiLp);
        cardTitle = text("Aurora Virtual 1", 17f, UiKit.TEXT, TF_MED);
        cardTitle.setSingleLine(true);
        cardTitle.setEllipsize(TextUtils.TruncateAt.END);
        titleRow.addView(cardTitle, weight1());
        footLeft.addView(titleRow);

        LinearLayout metaRow = hRow();
        metaRow.setPadding(0, UiKit.dp(this, 4), 0, UiKit.dp(this, 11));
        UiKit.GlyphView clk = new UiKit.GlyphView(this, UiKit.Glyph.CLOCK, 0xCCE2E8F0, 13f);
        LinearLayout.LayoutParams clkLp = new LinearLayout.LayoutParams(UiKit.dp(this, 14), UiKit.dp(this, 14));
        clkLp.rightMargin = UiKit.dp(this, 5);
        metaRow.addView(clk, clkLp);
        cardMeta = text("Ready · 1 active slot", 12.2f, 0xCCE2E8F0, TF_REG);
        cardMeta.setFontFeatureSettings("tnum");
        cardMeta.setSingleLine(true);
        metaRow.addView(cardMeta);
        footLeft.addView(metaRow);

        LinearLayout pillRow = hRow();
        cardPrimaryPill = text("Fullscreen", 12.8f, UiKit.TEXT, TF_MED);
        cardPrimaryPill.setBackground(UiKit.roundRectStroke(0x4AFFFFFF, UiKit.dpf(this, 16), 1, 0x33FFFFFF));
        cardPrimaryPill.setPadding(UiKit.dp(this, 16), UiKit.dp(this, 7), UiKit.dp(this, 16), UiKit.dp(this, 7));
        UiKit.addPressFeedback(cardPrimaryPill);
        cardPrimaryPill.setOnClickListener(v -> {
            if (KeepService.hasActiveSession()) openFullscreenViewer();
            else launchPrimaryLibraryApp();
        });
        pillRow.addView(cardPrimaryPill);

        cardStopPill = text("Stop", 12.8f, 0xFFFFB4B4, TF_MED);
        cardStopPill.setBackground(UiKit.roundRectStroke(0x47EA5A5A, UiKit.dpf(this, 16), 1, 0x38FF8C8C));
        cardStopPill.setPadding(UiKit.dp(this, 14), UiKit.dp(this, 7), UiKit.dp(this, 14), UiKit.dp(this, 7));
        UiKit.addPressFeedback(cardStopPill);
        cardStopPill.setOnClickListener(v ->
                startService(new Intent(this, KeepService.class).setAction(KeepService.ACTION_STOP)));
        LinearLayout.LayoutParams cspLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cspLp.leftMargin = UiKit.dp(this, 8);
        pillRow.addView(cardStopPill, cspLp);
        footLeft.addView(pillRow);

        cardFoot.addView(footLeft, weight1());

        FrameLayout gearBtn = new FrameLayout(this);
        gearBtn.setBackground(UiKit.roundRectStroke(0x42FFFFFF, circ * 0.5f, 1, 0x2EFFFFFF));
        UiKit.GlyphView gIv = new UiKit.GlyphView(this, UiKit.Glyph.GEAR, UiKit.TEXT, 19.5f);
        FrameLayout.LayoutParams giLp = new FrameLayout.LayoutParams(UiKit.dp(this, 24), UiKit.dp(this, 24));
        giLp.gravity = Gravity.CENTER;
        gearBtn.addView(gIv, giLp);
        UiKit.addPressFeedback(gearBtn);
        gearBtn.setOnClickListener(v -> selectTab(TAB_SETTINGS));
        cardFoot.addView(gearBtn, new LinearLayout.LayoutParams(circ, circ));

        FrameLayout.LayoutParams cfLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cfLp.gravity = Gravity.BOTTOM;
        heroCard.addView(cardFoot, cfLp);

        // Crisp subtle frame outline sitting above content
        View cardBorder = new View(this);
        cardBorder.setBackground(UiKit.roundRectStroke(Color.TRANSPARENT, UiKit.dpf(this, 28), 1, 0x24FFFFFF));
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
        col.setPadding(side, UiKit.dp(this, 4), side, UiKit.dp(this, 20));

        col.addView(sectionHeader("INSTALLED IN LIBRARY"));
        LinearLayout libGroup = makeGroup();
        libraryContainer = vStack();
        libGroup.addView(libraryContainer);
        libGroup.addView(fullDivider());

        LinearLayout addRow = tapRow(this::showAppPicker);
        UiKit.GlyphView plus = new UiKit.GlyphView(this, UiKit.Glyph.PLUS, UiKit.ACCENT, 19f);
        LinearLayout.LayoutParams pLp = new LinearLayout.LayoutParams(UiKit.dp(this, 24), UiKit.dp(this, 24));
        pLp.rightMargin = UiKit.dp(this, 13);
        addRow.addView(plus, pLp);
        addRow.addView(text("Add apps", 14.5f, UiKit.ACCENT, TF_MED), weight1());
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
        col.setPadding(side, UiKit.dp(this, 4), side, UiKit.dp(this, 20));

        col.addView(sectionHeader("ACCESS"));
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
        shizukuAction = text("", 12.5f, UiKit.ACCENT, TF_MED);
        shRow.addView(shizukuAction);
        permGroup.addView(shRow);

        permGroup.addView(insetDivider());

        LinearLayout batRow = tapRow(this::requestBatteryExemption);
        batRow.addView(leadingIcon(UiKit.Glyph.BATTERY_KEEP));
        LinearLayout batCol = vStack();
        batCol.addView(text("Unrestricted battery", 14.5f, UiKit.TEXT, TF_REG));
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

        col.addView(sectionHeader("SESSION"));
        LinearLayout cfgGroup = makeGroup();

        LinearLayout scRow = segRow("Resolution");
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
        cfgGroup.addView(scRow);

        cfgGroup.addView(fullDivider());

        LinearLayout fpsRow = segRow("Active FPS");
        LinearLayout fpsTrack = segTrack();
        fps30 = segOpt("30", () -> { prefs.setActiveFps(30); updateSegments(); });
        fps60 = segOpt("60", () -> { prefs.setActiveFps(60); updateSegments(); });
        fpsAuto = segOpt("Auto", () -> { prefs.setActiveFps(0); updateSegments(); });
        fpsTrack.addView(fps30, segW(46));
        fpsTrack.addView(fps60, segW(46));
        fpsTrack.addView(fpsAuto, segW(54));
        fpsRow.addView(fpsTrack);
        cfgGroup.addView(fpsRow);

        cfgGroup.addView(fullDivider());

        LinearLayout afkRow = segRow("Background FPS");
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
        cfgGroup.addView(afkRow);

        cfgGroup.addView(fullDivider());

        autoRotSwitch = new UiKit.ToggleSwitch(this);
        cfgGroup.addView(toggleRow("Auto-rotate", "Follow orientation requested by the app", autoRotSwitch, () -> {
            boolean next = !prefs.isAutoRotate();
            prefs.setAutoRotate(next);
            autoRotSwitch.setChecked(next, true);
            if (KeepService.hasActiveSession()) {
                startService(new Intent(this, KeepService.class).setAction(KeepService.ACTION_PREFS));
            }
        }));

        cfgGroup.addView(fullDivider());

        perfSwitch = new UiKit.ToggleSwitch(this);
        cfgGroup.addView(toggleRow("Performance mode", "Doze whitelist and game mode via Shizuku", perfSwitch, () -> {
            boolean next = !prefs.isPerfMode();
            prefs.setPerfMode(next);
            perfSwitch.setChecked(next, true);
        }));

        cfgGroup.addView(fullDivider());

        fpsSwitch = new UiKit.ToggleSwitch(this);
        cfgGroup.addView(toggleRow("FPS overlay", "Count frames delivered by the virtual display", fpsSwitch, () -> {
            boolean next = !prefs.isShowFps();
            prefs.setShowFps(next);
            fpsSwitch.setChecked(next, true);
        }));
        col.addView(cfgGroup);

        ramFootnote = text("", 12f, UiKit.TEXT_MUTED, TF_REG);
        ramFootnote.setLineSpacing(UiKit.dpf(this, 2.4f), 1f);
        ramFootnote.setPadding(UiKit.dp(this, 6), UiKit.dp(this, 10), UiKit.dp(this, 6), 0);
        col.addView(ramFootnote);

        col.addView(sectionHeader("UPDATES"));
        LinearLayout updGroup = makeGroup();
        LinearLayout updRow = tapRow(() -> {
            if (availableUpdate != null) showUpdateDialog(availableUpdate);
            else checkForUpdates(true);
        });
        updRow.addView(leadingIcon(UiKit.Glyph.DOWNLOAD_UPD));
        LinearLayout updCol = vStack();
        updCol.addView(text("App updates", 14.5f, UiKit.TEXT, TF_REG));
        updateSub = text("Version " + AppUpdater.getCurrentVersion(this), 12f, UiKit.TEXT_DIM, TF_REG);
        updateSub.setPadding(0, UiKit.dp(this, 2), 0, 0);
        updCol.addView(updateSub);
        updRow.addView(updCol, weight1());
        updRow.addView(chevron());
        updGroup.addView(updRow);
        col.addView(updGroup);

        sv.addView(col);
        return sv;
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
        applyChromeDensity(false);
    }

    private void applyChromeDensity(boolean land) {
        if (brandBar != null) brandBar.setVisibility(View.VISIBLE);
        if (deviceToolbar != null) deviceToolbar.setPadding(0, 0, 0, UiKit.dp(this, 14));
        if (navWrap != null && navPill != null) {
            int side = UiKit.dp(this, 22);
            navWrap.setPadding(side, UiKit.dp(this, 10), side, UiKit.dp(this, 16));
            ViewGroup.LayoutParams np = navPill.getLayoutParams();
            int h = UiKit.dp(this, 56);
            if (np.height != h) {
                np.height = h;
                navPill.setLayoutParams(np);
            }
        }
        if (cardFoot != null) {
            cardFoot.setPadding(UiKit.dp(this, 18), 0, UiKit.dp(this, 16), UiKit.dp(this, 18));
        }
    }

    /** Keeps Home strictly portrait: vertical streams fill the card; horizontal games render full-width centered. */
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
        autoRotSwitch.setChecked(prefs.isAutoRotate(), animate);
        perfSwitch.setChecked(prefs.isPerfMode(), animate);
        fpsSwitch.setChecked(prefs.isShowFps(), animate);
        updDotBadge.setVisibility(availableUpdate != null ? View.VISIBLE : View.GONE);
        syncHomeOrientation();

        boolean shAlive = false, shPerm = false;
        try {
            shAlive = Shizuku.pingBinder();
            if (shAlive) shPerm = Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED;
        } catch (Throwable ignored) {}
        if (shAlive && shPerm) {
            setDot(shizukuDot, UiKit.OK);
            setDot(idleShDot, UiKit.OK);
            String st = KeepService.isAgentConnected() ? "Shizuku connected" : "Shizuku ready";
            shizukuSub.setText(st);
            idleShText.setText(st);
            shizukuAction.setText("");
        } else if (shAlive) {
            setDot(shizukuDot, UiKit.WARN);
            setDot(idleShDot, UiKit.WARN);
            shizukuSub.setText("Permission required");
            idleShText.setText("Tap to grant Shizuku");
            shizukuAction.setText("Grant");
        } else {
            setDot(shizukuDot, UiKit.DANGER);
            setDot(idleShDot, UiKit.DANGER);
            shizukuSub.setText("Not running");
            idleShText.setText("Start Shizuku first");
            shizukuAction.setText("Open");
        }

        PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
        boolean batOk = pm != null && pm.isIgnoringBatteryOptimizations(getPackageName());
        setDot(batteryDot, batOk ? UiKit.OK : UiKit.WARN);
        batterySub.setText(batOk ? "Allowed" : "Recommended with screen off");

        if (Build.VERSION.SDK_INT >= 33) {
            boolean nOk = checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED;
            setDot(notifDot, nOk ? UiKit.OK : UiKit.WARN);
            notifSub.setText(nOk ? "Allowed" : "Required for session controls");
        }

        boolean active = KeepService.hasActiveSession();
        KeepProtocol.Snapshot sn = KeepService.getSnapshot();
        List<String> saved = validLibraryApps();

        setDot(topPillDot, active ? UiKit.ACCENT : UiKit.TEXT_MUTED);
        String activeLabel = KeepService.getActiveLabel();
        topPillLabel.setText(active && activeLabel != null ? activeLabel : "All apps (" + saved.size() + ")");
        topActionIcon.setTint(active ? UiKit.DANGER : UiKit.TEXT);
        rebuildTopActionGlyph(active);

        main.removeCallbacks(uiTicker);
        if (active) {
            boolean showBackdrop = (sn == null || sn.landscape);
            ambientBg.setVisibility(showBackdrop ? View.VISIBLE : View.GONE);
            idleOverlay.setVisibility(View.GONE);
            previewTv.setVisibility(View.VISIBLE);
            liveTopBadge.setVisibility(View.VISIBLE);
            liveHintChip.setVisibility(View.VISIBLE);
            cardStopPill.setVisibility(View.VISIBLE);
            cardPrimaryPill.setText("Fullscreen");
            cardTitle.setText(activeLabel != null ? activeLabel : "Active session");
            String pkg = KeepService.getActivePackage();
            cardAppIcon.setVisibility(View.VISIBLE);
            if (pkg != null) {
                try { cardAppIcon.setImageDrawable(getPackageManager().getApplicationIcon(pkg)); }
                catch (Throwable ignored) {}
            }
            if (sn != null && activeTab == TAB_DEVICE) maybeAttachPreview();
            updateLiveCardStats();
            if (activeTab == TAB_DEVICE) main.postDelayed(uiTicker, 600L);
        } else {
            previewBound = false;
            previewTv.setVisibility(View.INVISIBLE);
            ambientBg.setVisibility(View.VISIBLE);
            idleOverlay.setVisibility(View.VISIBLE);
            liveTopBadge.setVisibility(View.GONE);
            liveHintChip.setVisibility(View.GONE);
            cardStopPill.setVisibility(View.GONE);
            cardAppIcon.setVisibility(View.GONE);
            cardTitle.setText("Aurora Device 1");
            cardMeta.setText("Idle · 1 slot");
            if (!saved.isEmpty()) {
                String firstName = appLabel(saved.get(0));
                idlePrimaryBtn.setText("Launch " + firstName);
                cardPrimaryPill.setText("Open " + firstName);
            } else {
                idlePrimaryBtn.setText("Choose an app");
                cardPrimaryPill.setText("Add app");
            }
            rebuildIdleQuickRow(saved);
        }

        rebuildLibrary(saved);
        updateRamFootnote();
    }

    private void rebuildTopActionGlyph(boolean active) {
        ViewGroup parent = (ViewGroup) topActionIcon.getParent();
        if (parent == null) return;
        Object tag = parent.getTag();
        if (tag instanceof Boolean && ((Boolean) tag) == active) return;
        parent.setTag(active);
        parent.removeAllViews();
        topActionIcon = new UiKit.GlyphView(this, active ? UiKit.Glyph.STOP : UiKit.Glyph.PLUS,
                active ? UiKit.DANGER : UiKit.TEXT, 18.5f);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(UiKit.dp(this, 24), UiKit.dp(this, 24));
        lp.gravity = Gravity.CENTER;
        parent.addView(topActionIcon, lp);
    }

    private void rebuildIdleQuickRow(List<String> saved) {
        idleQuickRow.removeAllViews();
        PackageManager pm = getPackageManager();
        int max = Math.min(4, saved.size());
        int sz = UiKit.dp(this, 44);
        for (int i = 0; i < max; i++) {
            final String pkg = saved.get(i);
            ImageView iv = roundedIconView(13);
            try { iv.setImageDrawable(pm.getApplicationIcon(pkg)); } catch (Throwable ignored) { continue; }
            UiKit.addPressFeedback(iv);
            iv.setOnClickListener(v -> requestLaunchApp(pkg));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(sz, sz);
            if (i > 0) lp.leftMargin = UiKit.dp(this, 12);
            idleQuickRow.addView(iv, lp);
        }
        FrameLayout add = new FrameLayout(this);
        add.setBackground(UiKit.roundRectStroke(0x42FFFFFF, UiKit.dpf(this, 13), 1, 0x2CFFFFFF));
        UiKit.GlyphView p = new UiKit.GlyphView(this, UiKit.Glyph.PLUS, UiKit.TEXT, 19f);
        FrameLayout.LayoutParams plp = new FrameLayout.LayoutParams(UiKit.dp(this, 24), UiKit.dp(this, 24));
        plp.gravity = Gravity.CENTER;
        add.addView(p, plp);
        UiKit.addPressFeedback(add);
        add.setOnClickListener(v -> showAppPicker());
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(sz, sz);
        if (max > 0) alp.leftMargin = UiKit.dp(this, 12);
        idleQuickRow.addView(add, alp);
    }

    private void updateLiveCardStats() {
        KeepProtocol.Snapshot sn = KeepService.getSnapshot();
        if (sn == null) {
            liveFpsText.setText("STARTING");
            cardMeta.setText("Starting Shizuku display...");
            return;
        }
        if (prefs.isShowFps()) {
            String spd = sampleNetSpeed();
            liveFpsText.setText("LIVE · " + readPreviewFps() + " FPS" + (spd != null ? " · " + spd : ""));
        } else {
            liveFpsText.setText("LIVE");
        }
        syncHomeOrientation();
        long sec = KeepService.getElapsedMs() / 1000L;
        long d = sec / 86400L, h = (sec % 86400L) / 3600L, m = (sec % 3600L) / 60L, s = sec % 60L;
        String dur = d > 0
                ? String.format(Locale.US, "%dd %02dh %02dm", d, h, m)
                : (h > 0 ? String.format(Locale.US, "%dh %02dm %02ds", h, m, s)
                         : String.format(Locale.US, "%02dm %02ds", m, s));
        String tap = sn.autoTapRunning ? (" · Auto-tap (" + sn.tapCount + ")") : "";
        cardMeta.setText(dur + (sn.landscape ? " · Landscape" : " · Portrait") + tap);
        applyPreviewTransform();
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
            ImageView iv = roundedIconView(10);
            try { iv.setImageDrawable(pm.getApplicationIcon(pkg)); } catch (Throwable ignored) {}
            LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(UiKit.dp(this, 38), UiKit.dp(this, 38));
            ilp.rightMargin = UiKit.dp(this, 12);
            row.addView(iv, ilp);

            LinearLayout meta = vStack();
            TextView name = text(appLabel(pkg), 14.5f, UiKit.TEXT, TF_MED);
            name.setMaxLines(1);
            name.setEllipsize(TextUtils.TruncateAt.END);
            TextView sub = text(isActive ? "Running live" : "Ready", 12f,
                    isActive ? UiKit.ACCENT : UiKit.TEXT_DIM, TF_REG);
            meta.addView(name);
            meta.addView(sub);
            row.addView(meta, weight1());

            TextView badge = text(isActive ? "Open" : "Launch", 12.2f,
                    isActive ? UiKit.ACCENT_INK : UiKit.ACCENT, TF_MED);
            badge.setBackground(UiKit.roundRect(isActive ? UiKit.ACCENT : UiKit.ACCENT_SOFT, UiKit.dpf(this, 12)));
            badge.setPadding(UiKit.dp(this, 12), UiKit.dp(this, 5), UiKit.dp(this, 12), UiKit.dp(this, 5));
            row.addView(badge);

            UiKit.GlyphView rm = new UiKit.GlyphView(this, UiKit.Glyph.CLOSE, UiKit.TEXT_MUTED, 14f);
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
            TextView empty = text("No apps added yet. Add a game or app below to launch it inside Aurora Keep.",
                    13f, UiKit.TEXT_DIM, TF_REG);
            empty.setLineSpacing(UiKit.dpf(this, 2.4f), 1f);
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
        sheet.setBackground(UiKit.roundRectStroke(UiKit.SURFACE, UiKit.dpf(this, 24), 1, UiKit.BORDER));
        sheet.setPadding(UiKit.dp(this, 20), UiKit.dp(this, 20), UiKit.dp(this, 20), UiKit.dp(this, 14));
        sheet.addView(text("Switch active app?", 17f, UiKit.TEXT, TF_MED));
        TextView msg = text("Only one session runs at a time. Stop " + runningName + " and open " + appLabel(nextPkg) + "?",
                13.5f, UiKit.TEXT_DIM, TF_REG);
        msg.setLineSpacing(UiKit.dpf(this, 2.4f), 1f);
        msg.setPadding(0, UiKit.dp(this, 8), 0, UiKit.dp(this, 16));
        sheet.addView(msg);
        LinearLayout foot = hRow();
        foot.setGravity(Gravity.END);
        TextView cancel = text("Cancel", 14f, UiKit.TEXT_DIM, TF_MED);
        cancel.setPadding(UiKit.dp(this, 16), UiKit.dp(this, 9), UiKit.dp(this, 16), UiKit.dp(this, 9));
        cancel.setOnClickListener(v -> dlg.dismiss());
        TextView go = pillButton("Switch", UiKit.ACCENT, UiKit.ACCENT_INK, () -> {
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
        try {
            if (!Shizuku.pingBinder()) {
                Toast.makeText(this, "Start Shizuku first.", Toast.LENGTH_SHORT).show();
                handleShizukuTap();
                return;
            }
            if (Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
                Shizuku.requestPermission(REQ_SHIZUKU);
                return;
            }
        } catch (Throwable t) {
            Toast.makeText(this, "Shizuku is not available.", Toast.LENGTH_SHORT).show();
            return;
        }
        handoffToFullscreen = true;
        detachPreview(false);
        selectTab(TAB_DEVICE);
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
        try {
            if (Shizuku.pingBinder()) {
                if (Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
                    Shizuku.requestPermission(REQ_SHIZUKU);
                } else {
                    syncWithDaemon();
                }
                return;
            }
        } catch (Throwable ignored) {}
        Intent launch = getPackageManager().getLaunchIntentForPackage("moe.shizuku.privileged.api");
        if (launch != null) startActivity(launch);
        else Toast.makeText(this, "Install and start Shizuku to use Aurora Keep.", Toast.LENGTH_LONG).show();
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
                updateSub.setText("Version " + info.version + " available");
                updateSub.setTextColor(UiKit.ACCENT);
                showUpdateDialog(info);
            }

            @Override
            public void onUpToDate(String cur) {
                if (isFinishing() || isDestroyed()) return;
                availableUpdate = null;
                updDotBadge.setVisibility(View.GONE);
                updateSub.setText(manual ? "Up to date (" + cur + ")" : "Version " + cur);
                updateSub.setTextColor(UiKit.TEXT_DIM);
                if (manual && activeTab != TAB_SETTINGS) {
                    Toast.makeText(MainActivity.this, "Up to date (" + cur + ")", Toast.LENGTH_SHORT).show();
                }
            }

            @Override
            public void onError(String reason) {
                if (isFinishing() || isDestroyed() || !manual) return;
                updateSub.setText("Could not reach GitHub");
                updateSub.setTextColor(UiKit.WARN);
                if (activeTab != TAB_SETTINGS) {
                    Toast.makeText(MainActivity.this, "Could not reach GitHub", Toast.LENGTH_SHORT).show();
                }
            }
        });
    }

    private void showUpdateDialog(AppUpdater.ReleaseInfo info) {
        dismissUpdateDialog();
        Dialog dlg = new Dialog(this);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dlg.setCanceledOnTouchOutside(false);

        LinearLayout sheet = vStack();
        sheet.setBackground(UiKit.roundRectStroke(UiKit.SURFACE, UiKit.dpf(this, 24), 1, UiKit.BORDER));
        sheet.setPadding(UiKit.dp(this, 20), UiKit.dp(this, 20), UiKit.dp(this, 20), UiKit.dp(this, 14));
        sheet.addView(text("Update available", 17.5f, UiKit.TEXT, TF_MED));

        String sz = AppUpdater.formatBytes(info.sizeBytes);
        String meta = AppUpdater.getCurrentVersion(this) + "  →  " + info.version + (sz.isEmpty() ? "" : "  ·  " + sz);
        TextView metaTv = text(meta, 12.5f, UiKit.ACCENT, TF_MED);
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
        fill.setBackground(UiKit.roundRect(UiKit.ACCENT, UiKit.dpf(this, 3)));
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
        TextView action = pillButton("Update", UiKit.ACCENT, UiKit.ACCENT_INK, () -> handleUpdateTap(info));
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
            setUpdateDialogStatus("Allow Aurora Keep to install updates, then return here.", UiKit.WARN);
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
                    setUpdateDialogStatus("Downloading " + pct + "%", UiKit.TEXT_DIM);
                } else {
                    setUpdateDialogStatus("Downloading " + AppUpdater.formatBytes(done), UiKit.TEXT_DIM);
                }
            }

            @Override
            public void onInstalling() {
                if (isFinishing() || isDestroyed()) return;
                setUpdateBarFraction(1f);
                if (updateDlgAction != null) updateDlgAction.setText("Installing");
                setUpdateDialogStatus("Opening installer...", UiKit.ACCENT);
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
        sheet.setBackground(UiKit.roundRectStroke(UiKit.SURFACE, UiKit.dpf(this, 24), 1, UiKit.BORDER));
        sheet.setPadding(UiKit.dp(this, 16), UiKit.dp(this, 18), UiKit.dp(this, 16), UiKit.dp(this, 12));

        LinearLayout head = hRow();
        head.setPadding(UiKit.dp(this, 4), 0, UiKit.dp(this, 4), UiKit.dp(this, 12));
        head.addView(text("Choose apps", 17f, UiKit.TEXT, TF_MED), weight1());
        TextView countTv = text(selected.size() + " selected", 12f, UiKit.TEXT_DIM, TF_REG);
        head.addView(countTv);
        sheet.addView(head);

        LinearLayout searchWrap = hRow();
        searchWrap.setBackground(UiKit.roundRect(UiKit.SURFACE_HIGH, UiKit.dpf(this, 14)));
        searchWrap.setPadding(UiKit.dp(this, 12), UiKit.dp(this, 2), UiKit.dp(this, 12), UiKit.dp(this, 2));
        UiKit.GlyphView sIcon = new UiKit.GlyphView(this, UiKit.Glyph.SEARCH, UiKit.TEXT_MUTED, 16f);
        LinearLayout.LayoutParams siLp = new LinearLayout.LayoutParams(UiKit.dp(this, 20), UiKit.dp(this, 20));
        siLp.rightMargin = UiKit.dp(this, 8);
        searchWrap.addView(sIcon, siLp);
        EditText search = new EditText(this);
        search.setHint("Filter installed apps");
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
                ImageView iv = roundedIconView(9);
                iv.setImageDrawable(ri.loadIcon(pm));
                LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(UiKit.dp(this, 34), UiKit.dp(this, 34));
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
        TextView save = pillButton("Save", UiKit.ACCENT, UiKit.ACCENT_INK, () -> {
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
            wlp.dimAmount = 0.62f;
            w.setAttributes(wlp);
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

    private void updateRamFootnote() {
        ramFootnote.setText("Resolution applies to new sessions. Closing Aurora Keep from Recents keeps the Shizuku daemon running until you tap Stop.");
    }

    private LinearLayout makeGroup() {
        LinearLayout g = vStack();
        g.setBackground(UiKit.roundRectStroke(UiKit.SURFACE, UiKit.dpf(this, 20), 1, UiKit.BORDER));
        return g;
    }

    private TextView sectionHeader(String label) {
        TextView tv = text(label, 11f, UiKit.TEXT_MUTED, TF_MED);
        tv.setLetterSpacing(0.08f);
        tv.setPadding(UiKit.dp(this, 6), UiKit.dp(this, 16), UiKit.dp(this, 6), UiKit.dp(this, 8));
        return tv;
    }

    private LinearLayout tapRow(Runnable onClick) {
        LinearLayout r = hRow();
        r.setPadding(UiKit.dp(this, 16), UiKit.dp(this, 13), UiKit.dp(this, 16), UiKit.dp(this, 13));
        r.setOnClickListener(v -> onClick.run());
        return r;
    }

    private LinearLayout toggleRow(String title, String sub, UiKit.ToggleSwitch sw, Runnable onToggle) {
        LinearLayout r = tapRow(onToggle);
        r.setPadding(UiKit.dp(this, 16), UiKit.dp(this, 12), UiKit.dp(this, 16), UiKit.dp(this, 12));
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
        r.setPadding(UiKit.dp(this, 16), UiKit.dp(this, 11), UiKit.dp(this, 14), UiKit.dp(this, 11));
        r.addView(text(label, 14f, UiKit.TEXT, TF_REG), weight1());
        return r;
    }

    private LinearLayout segTrack() {
        LinearLayout t = hRow();
        int p = UiKit.dp(this, 3);
        t.setPadding(p, p, p, p);
        t.setBackground(UiKit.roundRect(UiKit.SURFACE_HIGH, UiKit.dpf(this, 11)));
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
        tv.setBackground(active
                ? UiKit.roundRectStroke(UiKit.SEG_ACTIVE, UiKit.dpf(this, 8.5f), 1, 0x22FFFFFF)
                : null);
        tv.setTextColor(active ? UiKit.TEXT : UiKit.TEXT_DIM);
    }

    private void styleCheck(View dot, boolean on) {
        float r = UiKit.dpf(this, 9);
        dot.setBackground(on
                ? UiKit.roundRectStroke(UiKit.ACCENT, r, UiKit.dp(this, 4), 0xFF152921)
                : UiKit.roundRectStroke(Color.TRANSPARENT, r, UiKit.dp(this, 1.5f), 0x3DFFFFFF));
    }

    private TextView pillButton(String label, int bg, int fg, Runnable onClick) {
        TextView tv = text(label, 13.5f, fg, TF_MED);
        tv.setGravity(Gravity.CENTER);
        tv.setBackground(UiKit.roundRect(bg, UiKit.dpf(this, 16)));
        tv.setPadding(UiKit.dp(this, 14), UiKit.dp(this, 9), UiKit.dp(this, 14), UiKit.dp(this, 9));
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
        UiKit.GlyphView gv = new UiKit.GlyphView(this, g, UiKit.TEXT_DIM, 19f);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(UiKit.dp(this, 24), UiKit.dp(this, 24));
        lp.rightMargin = UiKit.dp(this, 13);
        gv.setLayoutParams(lp);
        return gv;
    }

    private View chevron() {
        UiKit.GlyphView gv = new UiKit.GlyphView(this, UiKit.Glyph.CHEVRON, UiKit.TEXT_MUTED, 15f);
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

    /** Calm atmospheric slate-aurora backdrop displayed inside the idle virtual-device frame. */
    private static final class AmbientCanvas extends View {
        private final Paint base = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint glowA = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint glowB = new Paint(Paint.ANTI_ALIAS_FLAG);

        AmbientCanvas(Context ctx) { super(ctx); }

        @Override
        protected void onSizeChanged(int w, int h, int oldw, int oldh) {
            if (w <= 0 || h <= 0) return;
            base.setShader(new LinearGradient(0, 0, w * 0.8f, h,
                    new int[]{0xFF101B20, 0xFF0D141C, 0xFF141322},
                    new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP));
            glowA.setShader(new RadialGradient(w * 0.22f, h * 0.20f, Math.max(w, h) * 0.68f,
                    new int[]{0x4262E8AA, 0x1652C5F2, 0x00000000},
                    new float[]{0f, 0.48f, 1f}, Shader.TileMode.CLAMP));
            glowB.setShader(new RadialGradient(w * 0.86f, h * 0.72f, Math.max(w, h) * 0.62f,
                    new int[]{0x387B8CFF, 0x1252C5F2, 0x00000000},
                    new float[]{0f, 0.52f, 1f}, Shader.TileMode.CLAMP));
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

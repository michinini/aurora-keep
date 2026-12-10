package com.local.aurorakeep;

import android.animation.ValueAnimator;
import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.Outline;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.DisplayCutout;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.Locale;

/**
 * Optional floating Dynamic Island pill hugging the top display cutout while a session
 * stays alive in the background. Renders pure pitch-black smoked liquid glass with
 * spring expansion into Open / Stop quick controls.
 */
public final class DynamicIslandController {
    public interface Callbacks {
        void onOpenSession();
        void onStopSession();
    }

    private static final long AUTO_COLLAPSE_MS = 5500L;
    private static final Typeface TF_MED = Typeface.create("sans-serif-medium", Typeface.NORMAL);
    private static final Typeface TF_REG = Typeface.create("sans-serif", Typeface.NORMAL);

    private final Context ctx;
    private final WindowManager wm;
    private final Callbacks cb;
    private final Handler main = new Handler(Looper.getMainLooper());

    private FrameLayout root;
    private UiKit.GlassDrawable bg;
    private LinearLayout compactRow;
    private ImageView miniIcon;
    private TextView miniTime;

    private LinearLayout expandedRow;
    private ImageView bigIcon;
    private TextView bigTitle;
    private TextView bigSub;

    private WindowManager.LayoutParams lp;
    private ValueAnimator morphAnim;
    private boolean attached = false;
    private boolean expanded = false;
    private boolean dismissedForHop = false;
    private float morphFrac = 0f;
    private String loadedPkg;

    private final Runnable collapseTask = () -> setExpanded(false, true);

    public DynamicIslandController(Context ctx, Callbacks cb) {
        this.ctx = ctx.getApplicationContext();
        this.wm = (WindowManager) this.ctx.getSystemService(Context.WINDOW_SERVICE);
        this.cb = cb;
    }

    public void resetDismissal() {
        dismissedForHop = false;
    }

    public void sync(boolean enabled, boolean visibleNow, String pkg, String label, long elapsedMs,
                     int parkedFps, boolean autoTapRunning) {
        if (!enabled || !visibleNow || dismissedForHop || wm == null || !canDraw()) {
            hide();
            return;
        }
        if (!attached) {
            attach();
        }
        if (!attached) return;

        if (pkg != null && !pkg.equals(loadedPkg)) {
            loadedPkg = pkg;
            try {
                Drawable icon = ctx.getPackageManager().getApplicationIcon(pkg);
                miniIcon.setImageDrawable(icon);
                bigIcon.setImageDrawable(icon);
            } catch (PackageManager.NameNotFoundException ignored) {}
        }

        miniTime.setText(formatCompact(elapsedMs));
        bigTitle.setText(label != null && !label.isEmpty() ? label : "Active");
        StringBuilder sub = new StringBuilder(KeepService.formatDuration(elapsedMs));
        if (parkedFps >= 0) sub.append(" · ").append(parkedFps).append(" FPS");
        if (autoTapRunning) sub.append(" · Auto-tap");
        bigSub.setText(sub.toString());
    }

    public void hide() {
        main.removeCallbacks(collapseTask);
        if (morphAnim != null) {
            morphAnim.cancel();
            morphAnim = null;
        }
        expanded = false;
        morphFrac = 0f;
        if (attached && root != null && wm != null) {
            try { wm.removeViewImmediate(root); } catch (Throwable ignored) {}
        }
        attached = false;
        root = null;
        lp = null;
        loadedPkg = null;
    }

    private boolean canDraw() {
        try { return Settings.canDrawOverlays(ctx); } catch (Throwable t) { return false; }
    }

    private int computeTopOffsetPx() {
        int fallback = UiKit.dp(ctx, 8);
        try {
            if (wm != null) {
                WindowInsets insets = wm.getCurrentWindowMetrics().getWindowInsets();
                DisplayCutout cutout = insets.getDisplayCutout();
                if (cutout != null) {
                    for (Rect r : cutout.getBoundingRects()) {
                        if (r.top >= 0 && r.height() > 0 && r.top < UiKit.dp(ctx, 28)) {
                            int ch = UiKit.dp(ctx, 30);
                            int centered = r.top + (r.height() - ch) / 2;
                            return Math.max(UiKit.dp(ctx, 4), centered);
                        }
                    }
                }
            }
        } catch (Throwable ignored) {}
        return fallback;
    }

    private int compactW() { return UiKit.dp(ctx, 152); }
    private int compactH() { return UiKit.dp(ctx, 30); }
    private int expandedW() {
        int screenW = ctx.getResources().getDisplayMetrics().widthPixels;
        return Math.min(UiKit.dp(ctx, 324), Math.max(UiKit.dp(ctx, 256), screenW - UiKit.dp(ctx, 32)));
    }
    private int expandedH() { return UiKit.dp(ctx, 78); }

    private void attach() {
        root = new FrameLayout(ctx);
        bg = (UiKit.GlassDrawable) UiKit.glassIsland(ctx, 15);
        root.setBackground(bg);
        root.setElevation(UiKit.dpf(ctx, 10));
        root.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline outline) {
                float r = lerp(compactH() * 0.5f, UiKit.dpf(ctx, 28), morphFrac);
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), r);
            }
        });
        root.setClipToOutline(true);

        // Compact pill flanking centered front camera punch-hole with left icon & right timer
        compactRow = new LinearLayout(ctx);
        compactRow.setOrientation(LinearLayout.HORIZONTAL);
        compactRow.setGravity(Gravity.CENTER_VERTICAL);
        compactRow.setPadding(UiKit.dp(ctx, 6), 0, UiKit.dp(ctx, 10), 0);

        miniIcon = roundedIcon(9);
        int mSz = UiKit.dp(ctx, 18);
        compactRow.addView(miniIcon, new LinearLayout.LayoutParams(mSz, mSz));
        compactRow.addView(new View(ctx), new LinearLayout.LayoutParams(0, 1, 1f));

        View dot = new View(ctx);
        dot.setBackground(UiKit.roundRect(UiKit.OK, UiKit.dpf(ctx, 3)));
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(UiKit.dp(ctx, 5.5f), UiKit.dp(ctx, 5.5f));
        dlp.rightMargin = UiKit.dp(ctx, 5);
        compactRow.addView(dot, dlp);

        miniTime = new TextView(ctx);
        miniTime.setText("00m");
        miniTime.setTextSize(10.8f);
        miniTime.setTextColor(UiKit.TEXT);
        miniTime.setTypeface(TF_MED);
        miniTime.setFontFeatureSettings("tnum");
        miniTime.setSingleLine(true);
        compactRow.addView(miniTime);
        root.addView(compactRow, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // Expanded capsule with icon, live meta, Open & Stop droplet buttons
        expandedRow = new LinearLayout(ctx);
        expandedRow.setOrientation(LinearLayout.HORIZONTAL);
        expandedRow.setGravity(Gravity.CENTER_VERTICAL);
        expandedRow.setPadding(UiKit.dp(ctx, 14), UiKit.dp(ctx, 12), UiKit.dp(ctx, 14), UiKit.dp(ctx, 12));
        expandedRow.setAlpha(0f);
        expandedRow.setVisibility(View.GONE);

        bigIcon = roundedIcon(12);
        int bSz = UiKit.dp(ctx, 42);
        LinearLayout.LayoutParams bilp = new LinearLayout.LayoutParams(bSz, bSz);
        bilp.rightMargin = UiKit.dp(ctx, 12);
        expandedRow.addView(bigIcon, bilp);

        LinearLayout meta = new LinearLayout(ctx);
        meta.setOrientation(LinearLayout.VERTICAL);
        bigTitle = new TextView(ctx);
        bigTitle.setTextSize(14.5f);
        bigTitle.setTextColor(UiKit.TEXT);
        bigTitle.setTypeface(TF_MED);
        bigTitle.setSingleLine(true);
        bigTitle.setEllipsize(TextUtils.TruncateAt.END);
        meta.addView(bigTitle);

        LinearLayout subRow = new LinearLayout(ctx);
        subRow.setOrientation(LinearLayout.HORIZONTAL);
        subRow.setGravity(Gravity.CENTER_VERTICAL);
        subRow.setPadding(0, UiKit.dp(ctx, 2), 0, 0);
        View bDot = new View(ctx);
        bDot.setBackground(UiKit.roundRect(UiKit.OK, UiKit.dpf(ctx, 3)));
        LinearLayout.LayoutParams bdlp = new LinearLayout.LayoutParams(UiKit.dp(ctx, 6), UiKit.dp(ctx, 6));
        bdlp.rightMargin = UiKit.dp(ctx, 6);
        subRow.addView(bDot, bdlp);
        bigSub = new TextView(ctx);
        bigSub.setTextSize(11.8f);
        bigSub.setTextColor(UiKit.TEXT_DIM);
        bigSub.setTypeface(TF_REG);
        bigSub.setFontFeatureSettings("tnum");
        bigSub.setSingleLine(true);
        bigSub.setEllipsize(TextUtils.TruncateAt.END);
        subRow.addView(bigSub);
        meta.addView(subRow);
        expandedRow.addView(meta, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        int btnSz = UiKit.dp(ctx, 38);
        FrameLayout openBtn = circleAction(UiKit.Glyph.EXPAND, UiKit.ACCENT_INK, UiKit.glassWhitePill(ctx, 19), 16.5f);
        openBtn.setOnClickListener(v -> {
            setExpanded(false, false);
            cb.onOpenSession();
        });
        LinearLayout.LayoutParams olp = new LinearLayout.LayoutParams(btnSz, btnSz);
        olp.leftMargin = UiKit.dp(ctx, 8);
        olp.rightMargin = UiKit.dp(ctx, 8);
        expandedRow.addView(openBtn, olp);

        FrameLayout stopBtn = circleAction(UiKit.Glyph.STOP, UiKit.DANGER, UiKit.glassDangerPill(ctx, 19), 15.5f);
        stopBtn.setOnClickListener(v -> {
            hide();
            cb.onStopSession();
        });
        expandedRow.addView(stopBtn, new LinearLayout.LayoutParams(btnSz, btnSz));

        root.addView(expandedRow, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        final int slop = ViewConfiguration.get(ctx).getScaledTouchSlop();
        root.setOnTouchListener(new View.OnTouchListener() {
            float downY;
            boolean swiped;

            @Override
            public boolean onTouch(View v, MotionEvent ev) {
                int act = ev.getActionMasked();
                if (act == MotionEvent.ACTION_OUTSIDE) {
                    if (expanded) setExpanded(false, true);
                    return false;
                }
                if (act == MotionEvent.ACTION_DOWN) {
                    downY = ev.getRawY();
                    swiped = false;
                    return true;
                }
                if (act == MotionEvent.ACTION_MOVE) {
                    if (downY - ev.getRawY() > slop * 2.2f) {
                        swiped = true;
                    }
                    return true;
                }
                if (act == MotionEvent.ACTION_UP) {
                    if (swiped) {
                        if (expanded) {
                            setExpanded(false, true);
                        } else {
                            dismissedForHop = true;
                            hide();
                        }
                    } else if (!expanded) {
                        setExpanded(true, true);
                    } else {
                        setExpanded(false, false);
                        cb.onOpenSession();
                    }
                    return true;
                }
                return false;
            }
        });

        lp = new WindowManager.LayoutParams(
                compactW(), compactH(),
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                        | WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
        lp.y = computeTopOffsetPx();
        lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
        UiKit.applyOverlayBlur(lp, ctx, 18);

        try {
            wm.addView(root, lp);
            attached = true;
        } catch (Throwable ignored) {
            attached = false;
            root = null;
            lp = null;
        }
    }

    private void setExpanded(boolean open, boolean animate) {
        if (!attached || root == null || lp == null) return;
        main.removeCallbacks(collapseTask);
        if (open) main.postDelayed(collapseTask, AUTO_COLLAPSE_MS);
        if (expanded == open && animate) return;
        expanded = open;
        if (morphAnim != null) morphAnim.cancel();
        float target = open ? 1f : 0f;
        if (!animate) {
            applyMorph(target);
            return;
        }
        morphAnim = ValueAnimator.ofFloat(morphFrac, target);
        morphAnim.setDuration(open ? 310L : 220L);
        morphAnim.setInterpolator(open ? new OvershootInterpolator(1.35f) : new DecelerateInterpolator(2.2f));
        morphAnim.addUpdateListener(a -> applyMorph((float) a.getAnimatedValue()));
        morphAnim.start();
    }

    private void applyMorph(float raw) {
        if (!attached || root == null || lp == null) return;
        morphFrac = Math.max(0f, Math.min(1f, raw));
        int w = Math.max(compactW(), Math.round(lerp(compactW(), expandedW(), raw)));
        int h = Math.max(compactH(), Math.round(lerp(compactH(), expandedH(), raw)));
        lp.width = w;
        lp.height = h;
        bg.setCornerRadius(lerp(compactH() * 0.5f, UiKit.dpf(ctx, 28), morphFrac));
        root.invalidateOutline();

        float cAlpha = Math.max(0f, 1f - morphFrac * 2.4f);
        compactRow.setAlpha(cAlpha);
        compactRow.setVisibility(cAlpha > 0.02f ? View.VISIBLE : View.GONE);

        float eAlpha = Math.max(0f, (morphFrac - 0.35f) / 0.65f);
        expandedRow.setAlpha(eAlpha);
        expandedRow.setVisibility(eAlpha > 0.02f ? View.VISIBLE : View.GONE);

        try { wm.updateViewLayout(root, lp); } catch (Throwable ignored) {}
    }

    private ImageView roundedIcon(float radiusDp) {
        ImageView iv = new ImageView(ctx);
        iv.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), UiKit.dpf(ctx, radiusDp));
            }
        });
        iv.setClipToOutline(true);
        return iv;
    }

    private FrameLayout circleAction(UiKit.Glyph g, int tint, Drawable background, float iconDp) {
        FrameLayout f = new FrameLayout(ctx);
        f.setBackground(background);
        UiKit.GlyphView gv = new UiKit.GlyphView(ctx, g, tint, iconDp);
        FrameLayout.LayoutParams glp = new FrameLayout.LayoutParams(UiKit.dp(ctx, 22), UiKit.dp(ctx, 22));
        glp.gravity = Gravity.CENTER;
        f.addView(gv, glp);
        UiKit.addPressFeedback(f);
        return f;
    }

    private static float lerp(float a, float b, float t) {
        return a + (b - a) * t;
    }

    private static String formatCompact(long ms) {
        long sec = Math.max(0L, ms / 1000L);
        long h = sec / 3600L;
        long m = (sec % 3600L) / 60L;
        long s = sec % 60L;
        if (h > 0) return String.format(Locale.US, "%dh%02d", h, m);
        if (m > 0) return m + "m";
        return s + "s";
    }
}

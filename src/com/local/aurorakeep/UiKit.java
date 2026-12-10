package com.local.aurorakeep;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.util.TypedValue;
import android.view.MotionEvent;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;

/**
 * OLED Black + Smoked Liquid Glass design tokens, specular refraction drawables,
 * spring touch micro-interactions, and redrawn optical 24x24 vector glyphs.
 */
public final class UiKit {
    public static final int BG           = 0xFF000000;
    public static final int SURFACE      = 0xFF0E1014;
    public static final int SURFACE_HIGH = 0xFF1A1D24;
    public static final int SEG_ACTIVE   = 0xFF2B303A;
    public static final int POPOVER_BG   = 0xE80D0F14;

    public static final int ACCENT       = 0xFFF5F6F8;
    public static final int ACCENT_SOFT  = 0x20FFFFFF;
    public static final int ACCENT_INK   = 0xFF07080A;

    // Semantic status colors kept strictly for compact live/health indicators and destructive actions
    public static final int OK           = 0xFF34D399;
    public static final int OK_SOFT      = 0x2434D399;
    public static final int WARN         = 0xFFF5B74F;
    public static final int DANGER       = 0xFFF26D6D;
    public static final int DANGER_FILL  = 0x34E84D4D;

    public static final int TEXT         = 0xFFF4F5F7;
    public static final int TEXT_DIM     = 0xFF8E95A2;
    public static final int TEXT_MUTED   = 0xFF565C68;
    public static final int HAIRLINE     = 0x13FFFFFF;
    public static final int BORDER       = 0x24FFFFFF;

    public static int dp(Context ctx, float value) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, value, ctx.getResources().getDisplayMetrics()));
    }

    public static float dpf(Context ctx, float value) {
        return TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, value, ctx.getResources().getDisplayMetrics());
    }

    public static GradientDrawable roundRect(int fill, float radiusPx) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.RECTANGLE);
        d.setColor(fill);
        d.setCornerRadius(radiusPx);
        return d;
    }

    public static GradientDrawable roundRectStroke(int fill, float radiusPx, int strokePx, int strokeColor) {
        GradientDrawable d = roundRect(fill, radiusPx);
        d.setStroke(strokePx, strokeColor);
        return d;
    }

    /** Deep smoked glass panel used for grouped cards and bottom sheets. */
    public static Drawable glassCard(Context ctx, float radiusDp) {
        return new GlassDrawable(
                dpf(ctx, radiusDp), dpf(ctx, 1.0f),
                0xE6161920, 0xEC0E1015, 0xF20A0C10,
                0x16FFFFFF, 0x0AFFFFFF,
                0x48FFFFFF, 0x12FFFFFF, 0x08FFFFFF, 0x22FFFFFF);
    }

    /** Elevated floating smoked capsule for the bottom dock and fullscreen control strip. */
    public static Drawable glassDock(Context ctx, float radiusDp) {
        return new GlassDrawable(
                dpf(ctx, radiusDp), dpf(ctx, 1.05f),
                0xD91F232C, 0xE312151B, 0xEB0B0D12,
                0x28FFFFFF, 0x12FFFFFF,
                0x6CFFFFFF, 0x1AFFFFFF, 0x0DFFFFFF, 0x34FFFFFF);
    }

    /** Translucent liquid-droplet fill for sliding active tab thumbs and frosted media controls. */
    public static Drawable glassDroplet(Context ctx, float radiusDp) {
        return new GlassDrawable(
                dpf(ctx, radiusDp), dpf(ctx, 1.0f),
                0x3CFFFFFF, 0x20FFFFFF, 0x18FFFFFF,
                0x44FFFFFF, 0x1CFFFFFF,
                0x88FFFFFF, 0x24FFFFFF, 0x12FFFFFF, 0x42FFFFFF);
    }

    /** Darker droplet button sitting on high-contrast OLED areas (toolbar pills, circles). */
    public static Drawable glassChip(Context ctx, float radiusDp) {
        return new GlassDrawable(
                dpf(ctx, radiusDp), dpf(ctx, 1.0f),
                0xD01C2028, 0xDC11141A, 0xE60B0D11,
                0x20FFFFFF, 0x0EFFFFFF,
                0x56FFFFFF, 0x16FFFFFF, 0x0AFFFFFF, 0x2BFFFFFF);
    }

    /** Pure pitch-black glossy Dynamic Island capsule with tight machined silver edge refraction. */
    public static Drawable glassIsland(Context ctx, float radiusDp) {
        return new GlassDrawable(
                dpf(ctx, radiusDp), dpf(ctx, 1.0f),
                0xFA0B0C10, 0xFE040406, 0xFF000000,
                0x18FFFFFF, 0x09FFFFFF,
                0x54FFFFFF, 0x1CFFFFFF, 0x10FFFFFF, 0x30FFFFFF);
    }

    /** Frosted platinum-white primary pill button. */
    public static Drawable glassWhitePill(Context ctx, float radiusDp) {
        return new GlassDrawable(
                dpf(ctx, radiusDp), dpf(ctx, 1.0f),
                0xFFFFFFFF, 0xFFF1F3F6, 0xFFDFE3EA,
                0x60FFFFFF, 0x00000000,
                0xFFFFFFFF, 0x80FFFFFF, 0x30FFFFFF, 0x60FFFFFF);
    }

    /** Tinted smoked coral droplet pill for destructive stop actions. */
    public static Drawable glassDangerPill(Context ctx, float radiusDp) {
        return new GlassDrawable(
                dpf(ctx, radiusDp), dpf(ctx, 1.0f),
                0x4EE85050, 0x38B92E2E, 0x348F1F1F,
                0x28FFBDBD, 0x12FF7878,
                0x6CFFB0B0, 0x26FF7C7C, 0x12FF6060, 0x38FF9494);
    }

    /** Tinted emerald glass highlight used sparingly for active auto-tap chips. */
    public static Drawable glassOkChip(Context ctx, float radiusDp) {
        return new GlassDrawable(
                dpf(ctx, radiusDp), dpf(ctx, 1.0f),
                0x3634D399, 0x2410B981, 0x1F059669,
                0x26A7F3D0, 0x1034D399,
                0x766EE7B7, 0x2C34D399, 0x1634D399, 0x406EE7B7);
    }

    /** Enables native Android 12+ compositor blur behind floating dialogs when permitted by the device. */
    public static void applyDialogBlur(Window w, Context ctx, int blurRadiusDp) {
        if (w == null || Build.VERSION.SDK_INT < 31) return;
        try {
            WindowManager wm = (WindowManager) ctx.getSystemService(Context.WINDOW_SERVICE);
            if (wm != null && wm.isCrossWindowBlurEnabled()) {
                w.addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND);
                WindowManager.LayoutParams lp = w.getAttributes();
                lp.setBlurBehindRadius(dp(ctx, blurRadiusDp));
                w.setAttributes(lp);
            }
        } catch (Throwable ignored) {}
    }

    /** Enables native Android 12+ background blur on a WindowManager overlay when supported. */
    public static void applyOverlayBlur(WindowManager.LayoutParams lp, Context ctx, int blurRadiusDp) {
        if (lp == null || Build.VERSION.SDK_INT < 31) return;
        try {
            WindowManager wm = (WindowManager) ctx.getSystemService(Context.WINDOW_SERVICE);
            if (wm != null && wm.isCrossWindowBlurEnabled()) {
                lp.flags |= WindowManager.LayoutParams.FLAG_BLUR_BEHIND;
                lp.setBlurBehindRadius(dp(ctx, blurRadiusDp));
            }
        } catch (Throwable ignored) {}
    }

    /** Liquid spring squash-and-bounce feedback for tappable pills and glass buttons. */
    public static void addPressFeedback(View v) {
        v.setOnTouchListener((view, ev) -> {
            switch (ev.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    view.animate().cancel();
                    view.animate().scaleX(0.93f).scaleY(0.93f).alpha(0.84f)
                            .setDuration(75)
                            .setInterpolator(new DecelerateInterpolator(2f))
                            .start();
                    break;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    view.animate().cancel();
                    view.animate().scaleX(1f).scaleY(1f).alpha(1f)
                            .setDuration(260)
                            .setInterpolator(new OvershootInterpolator(2.3f))
                            .start();
                    break;
            }
            return false;
        });
    }

    /** Procedural convex liquid-glass surface with top specular refraction, caustics, and beveled rim. */
    public static final class GlassDrawable extends Drawable {
        private float radius;
        private final float strokeW;
        private final int topFill, midFill, botFill;
        private final int topSheen, botBounce;
        private final int rim0, rim1, rim2, rim3;

        private final Paint bodyPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint sheenPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint bouncePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint rimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rf = new RectF();
        private final RectF rimRf = new RectF();
        private final Path clip = new Path();
        private int lastW = -1, lastH = -1;

        public GlassDrawable(float radius, float strokeW,
                             int topFill, int midFill, int botFill,
                             int topSheen, int botBounce,
                             int rim0, int rim1, int rim2, int rim3) {
            this.radius = radius;
            this.strokeW = strokeW;
            this.topFill = topFill;
            this.midFill = midFill;
            this.botFill = botFill;
            this.topSheen = topSheen;
            this.botBounce = botBounce;
            this.rim0 = rim0;
            this.rim1 = rim1;
            this.rim2 = rim2;
            this.rim3 = rim3;
            rimPaint.setStyle(Paint.Style.STROKE);
            rimPaint.setStrokeWidth(strokeW);
        }

        public void setCornerRadius(float r) {
            if (Math.abs(this.radius - r) > 0.25f) {
                this.radius = r;
                rebuildClip(getBounds());
                invalidateSelf();
            }
        }

        @Override
        protected void onBoundsChange(Rect b) {
            super.onBoundsChange(b);
            int w = b.width(), h = b.height();
            if (w <= 0 || h <= 0) return;
            rf.set(b.left, b.top, b.right, b.bottom);
            float half = strokeW * 0.5f;
            rimRf.set(b.left + half, b.top + half, b.right - half, b.bottom - half);
            rebuildClip(b);
            if (w == lastW && h == lastH) return;
            lastW = w;
            lastH = h;

            bodyPaint.setShader(new LinearGradient(
                    0, b.top, 0, b.bottom,
                    new int[]{topFill, midFill, botFill},
                    new float[]{0f, 0.48f, 1f}, Shader.TileMode.CLAMP));

            if (Color.alpha(topSheen) > 0) {
                float sr = Math.max(w * 0.62f, h * 0.95f);
                sheenPaint.setShader(new RadialGradient(
                        b.left + w * 0.34f, b.top - h * 0.22f, Math.max(1f, sr),
                        new int[]{topSheen, 0x00FFFFFF},
                        new float[]{0f, 1f}, Shader.TileMode.CLAMP));
            } else {
                sheenPaint.setShader(null);
            }

            if (Color.alpha(botBounce) > 0) {
                float br = Math.max(w * 0.48f, h * 0.72f);
                bouncePaint.setShader(new RadialGradient(
                        b.left + w * 0.68f, b.bottom + h * 0.25f, Math.max(1f, br),
                        new int[]{botBounce, 0x00FFFFFF},
                        new float[]{0f, 1f}, Shader.TileMode.CLAMP));
            } else {
                bouncePaint.setShader(null);
            }

            rimPaint.setShader(new LinearGradient(
                    b.left + w * 0.35f, b.top, b.left + w * 0.65f, b.bottom,
                    new int[]{rim0, rim1, rim2, rim3},
                    new float[]{0f, 0.34f, 0.78f, 1f}, Shader.TileMode.CLAMP));
        }

        private void rebuildClip(Rect b) {
            float r = Math.min(radius, Math.min(b.width(), b.height()) * 0.5f);
            clip.reset();
            clip.addRoundRect(rf, r, r, Path.Direction.CW);
        }

        @Override
        public void draw(Canvas c) {
            if (rf.isEmpty()) return;
            float r = Math.min(radius, Math.min(rf.width(), rf.height()) * 0.5f);
            c.drawRoundRect(rf, r, r, bodyPaint);
            if (sheenPaint.getShader() != null || bouncePaint.getShader() != null) {
                int save = c.save();
                c.clipPath(clip);
                if (sheenPaint.getShader() != null) c.drawRect(rf, sheenPaint);
                if (bouncePaint.getShader() != null) c.drawRect(rf, bouncePaint);
                c.restoreToCount(save);
            }
            float rr = Math.max(0f, r - strokeW * 0.5f);
            c.drawRoundRect(rimRf, rr, rr, rimPaint);
        }

        @Override public void setAlpha(int alpha) { bodyPaint.setAlpha(alpha); rimPaint.setAlpha(alpha); }
        @Override public void setColorFilter(ColorFilter cf) { bodyPaint.setColorFilter(cf); }
        @Override @SuppressWarnings("deprecation")
        public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    /** Subtle monochrome silver zenith glow against true OLED black. */
    public static final class TopGlow extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        public TopGlow(Context ctx) { super(ctx); }

        @Override
        protected void onSizeChanged(int w, int h, int oldw, int oldh) {
            if (w > 0 && h > 0) {
                paint.setShader(new RadialGradient(
                        w * 0.50f, -h * 0.28f, Math.max(w, h) * 0.96f,
                        new int[]{0x1DFFFFFF, 0x08D2D8E2, 0x00000000},
                        new float[]{0f, 0.46f, 1f}, Shader.TileMode.CLAMP));
            }
        }

        @Override
        protected void onDraw(Canvas c) { c.drawRect(0, 0, getWidth(), getHeight(), paint); }
    }

    /** Smooth monochrome liquid capsule toggle switch. */
    public static final class ToggleSwitch extends View {
        private final Paint track = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint knob = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rf = new RectF();
        private boolean checked;
        private float frac;
        private ValueAnimator anim;

        public ToggleSwitch(Context ctx) {
            super(ctx);
            stroke.setStyle(Paint.Style.STROKE);
            stroke.setStrokeWidth(dpf(ctx, 1f));
        }

        public void setChecked(boolean val, boolean animate) {
            if (checked == val && (!animate || anim == null)) {
                frac = val ? 1f : 0f;
                invalidate();
                return;
            }
            checked = val;
            if (anim != null) anim.cancel();
            if (!animate) {
                frac = val ? 1f : 0f;
                invalidate();
                return;
            }
            anim = ValueAnimator.ofFloat(frac, val ? 1f : 0f);
            anim.setDuration(210);
            anim.setInterpolator(new OvershootInterpolator(1.3f));
            anim.addUpdateListener(a -> {
                frac = Math.max(0f, Math.min(1f, (float) a.getAnimatedValue()));
                invalidate();
            });
            anim.start();
        }

        @Override
        protected void onMeasure(int ws, int hs) {
            setMeasuredDimension(dp(getContext(), 46), dp(getContext(), 27));
        }

        @Override
        protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight(), r = h * 0.5f;
            track.setColor(blend(0xFF1F232C, 0xFFF4F5F7, frac));
            rf.set(0.5f, 0.5f, w - 0.5f, h - 0.5f);
            c.drawRoundRect(rf, r, r, track);
            stroke.setColor(blend(0x36FFFFFF, 0x60FFFFFF, frac));
            c.drawRoundRect(rf, r, r, stroke);

            float pad = dpf(getContext(), 3f);
            float kr = r - pad;
            float cx = pad + kr + (w - 2f * pad - 2f * kr) * frac;
            knob.setColor(blend(0xFFC8CED9, 0xFF0A0B0E, frac));
            c.drawCircle(cx, r, kr, knob);
        }

        private static int blend(int c1, int c2, float t) {
            return Color.argb(
                    (int) (Color.alpha(c1) + (Color.alpha(c2) - Color.alpha(c1)) * t),
                    (int) (Color.red(c1) + (Color.red(c2) - Color.red(c1)) * t),
                    (int) (Color.green(c1) + (Color.green(c2) - Color.green(c1)) * t),
                    (int) (Color.blue(c1) + (Color.blue(c2) - Color.blue(c1)) * t));
        }
    }

    public enum Glyph {
        DAEMON_BRIDGE,
        BATTERY_KEEP,
        NOTIF_BELL,
        ISLAND,
        DOWNLOAD_UPD,
        PLUS,
        SEARCH,
        CHEVRON,
        CLOSE,
        BACK,
        ROTATE,
        HIDE_BG,
        STOP,
        TARGET,
        FPS_METER,
        HOME,
        GEAR,
        PHONE,
        GRID,
        CLOCK,
        EXPAND
    }

    /** Crisp SF-Symbols-inspired 24x24 optical glyphs with balanced geometry and machined precision. */
    public static final class GlyphView extends View {
        private final Glyph glyph;
        private final Paint st = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint stThin = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint fl = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint soft = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private final RectF rf = new RectF();
        private final float sizeDp;
        private int tint;
        private boolean filled;

        public GlyphView(Context ctx, Glyph glyph, int tint, float sizeDp) {
            super(ctx);
            this.glyph = glyph;
            this.tint = tint;
            this.sizeDp = sizeDp;
            st.setStyle(Paint.Style.STROKE);
            st.setStrokeCap(Paint.Cap.ROUND);
            st.setStrokeJoin(Paint.Join.ROUND);
            st.setStrokeWidth(1.85f);
            stThin.setStyle(Paint.Style.STROKE);
            stThin.setStrokeCap(Paint.Cap.ROUND);
            stThin.setStrokeJoin(Paint.Join.ROUND);
            stThin.setStrokeWidth(1.55f);
            fl.setStyle(Paint.Style.FILL);
            soft.setStyle(Paint.Style.FILL);
        }

        public void setTint(int color) {
            if (this.tint != color) {
                this.tint = color;
                invalidate();
            }
        }

        public void setFilled(boolean on) {
            if (this.filled != on) {
                this.filled = on;
                invalidate();
            }
        }

        @Override
        protected void onDraw(Canvas c) {
            float sz = dpf(getContext(), sizeDp);
            c.save();
            c.translate((getWidth() - sz) * 0.5f, (getHeight() - sz) * 0.5f);
            c.scale(sz / 24f, sz / 24f);
            st.setColor(tint);
            stThin.setColor(tint);
            fl.setColor(tint);
            soft.setColor((tint & 0x00FFFFFF) | (filled ? 0x38000000 : 0x1A000000));
            path.reset();
            path.setFillType(Path.FillType.WINDING);

            switch (glyph) {
                case DAEMON_BRIDGE:
                    // Isometric stacked twin layers symbolizing the persistent virtual display host
                    path.moveTo(12f, 4.2f);
                    path.lineTo(20.0f, 8.7f);
                    path.lineTo(12f, 13.2f);
                    path.lineTo(4.0f, 8.7f);
                    path.close();
                    c.drawPath(path, soft);
                    c.drawPath(path, st);
                    path.reset();
                    path.moveTo(4.4f, 12.8f);
                    path.lineTo(12f, 17.0f);
                    path.lineTo(19.6f, 12.8f);
                    c.drawPath(path, st);
                    path.reset();
                    path.moveTo(6.0f, 16.6f);
                    path.lineTo(12f, 19.9f);
                    path.lineTo(18.0f, 16.6f);
                    stThin.setColor((tint & 0x00FFFFFF) | 0xA6000000);
                    c.drawPath(path, stThin);
                    break;

                case BATTERY_KEEP:
                    // Sleek capsule battery housing with solid rounded charge cells and terminal nub
                    rf.set(2.8f, 6.7f, 18.8f, 17.3f);
                    c.drawRoundRect(rf, 3.2f, 3.2f, soft);
                    c.drawRoundRect(rf, 3.2f, 3.2f, st);
                    rf.set(20.2f, 9.7f, 21.8f, 14.3f);
                    c.drawRoundRect(rf, 0.9f, 0.9f, fl);
                    rf.set(5.4f, 9.3f, 14.8f, 14.7f);
                    c.drawRoundRect(rf, 1.4f, 1.4f, fl);
                    break;

                case NOTIF_BELL:
                    // Smooth Bezier dome bell with gentle flared skirt and detached clapper pill
                    path.moveTo(12f, 4.0f);
                    path.cubicTo(8.3f, 4.0f, 6.4f, 6.6f, 6.4f, 10.3f);
                    path.cubicTo(6.4f, 13.2f, 5.4f, 14.5f, 4.5f, 15.4f);
                    path.quadTo(4.0f, 16.0f, 4.8f, 16.3f);
                    path.lineTo(19.2f, 16.3f);
                    path.quadTo(20.0f, 16.0f, 19.5f, 15.4f);
                    path.cubicTo(18.6f, 14.5f, 17.6f, 13.2f, 17.6f, 10.3f);
                    path.cubicTo(17.6f, 6.6f, 15.7f, 4.0f, 12f, 4.0f);
                    path.close();
                    c.drawPath(path, soft);
                    c.drawPath(path, st);
                    rf.set(9.7f, 18.1f, 14.3f, 19.9f);
                    c.drawRoundRect(rf, 0.9f, 0.9f, fl);
                    break;

                case ISLAND:
                    // Rounded phone bezel upper silhouette with floating Dynamic Island capsule
                    rf.set(4.0f, 5.2f, 20.0f, 18.8f);
                    c.drawRoundRect(rf, 4.4f, 4.4f, soft);
                    c.drawRoundRect(rf, 4.4f, 4.4f, st);
                    rf.set(7.6f, 8.2f, 16.4f, 11.4f);
                    c.drawRoundRect(rf, 1.6f, 1.6f, fl);
                    break;

                case DOWNLOAD_UPD:
                    // Minimal arrow dropping cleanly into an open curved dock tray
                    c.drawLine(12f, 4.4f, 12f, 14.6f, st);
                    path.moveTo(8.1f, 10.9f);
                    path.lineTo(12f, 14.9f);
                    path.lineTo(15.9f, 10.9f);
                    c.drawPath(path, st);
                    path.reset();
                    path.moveTo(4.8f, 15.2f);
                    path.lineTo(4.8f, 17.0f);
                    path.quadTo(4.8f, 19.2f, 7.0f, 19.2f);
                    path.lineTo(17.0f, 19.2f);
                    path.quadTo(19.2f, 19.2f, 19.2f, 17.0f);
                    path.lineTo(19.2f, 15.2f);
                    c.drawPath(path, st);
                    break;

                case PLUS:
                    st.setStrokeWidth(2.05f);
                    c.drawLine(12f, 5.6f, 12f, 18.4f, st);
                    c.drawLine(5.6f, 12f, 18.4f, 12f, st);
                    st.setStrokeWidth(1.85f);
                    break;

                case SEARCH:
                    c.drawCircle(10.8f, 10.8f, 6.0f, soft);
                    c.drawCircle(10.8f, 10.8f, 6.0f, st);
                    c.drawLine(15.3f, 15.3f, 19.5f, 19.5f, st);
                    break;

                case CHEVRON:
                    path.moveTo(9.4f, 6.5f);
                    path.lineTo(14.9f, 12f);
                    path.lineTo(9.4f, 17.5f);
                    c.drawPath(path, st);
                    break;

                case CLOSE:
                    c.drawLine(6.6f, 6.6f, 17.4f, 17.4f, st);
                    c.drawLine(17.4f, 6.6f, 6.6f, 17.4f, st);
                    break;

                case BACK:
                    path.moveTo(14.8f, 6.0f);
                    path.lineTo(8.8f, 12f);
                    path.lineTo(14.8f, 18.0f);
                    c.drawPath(path, st);
                    break;

                case ROTATE:
                    // Sleek tilted screen indicator paired with curved directional flip arc
                    rf.set(4.5f, 4.5f, 19.5f, 19.5f);
                    c.drawArc(rf, -52f, 272f, false, st);
                    path.moveTo(15.4f, 3.3f);
                    path.lineTo(17.1f, 7.2f);
                    path.lineTo(13.0f, 7.6f);
                    c.drawPath(path, st);
                    rf.set(9.1f, 9.5f, 14.9f, 14.5f);
                    c.drawRoundRect(rf, 1.3f, 1.3f, soft);
                    break;

                case HIDE_BG:
                    // Picture frame tucked down-left into background tray
                    rf.set(3.8f, 4.8f, 20.2f, 19.2f);
                    c.drawRoundRect(rf, 3.6f, 3.6f, soft);
                    c.drawRoundRect(rf, 3.6f, 3.6f, st);
                    rf.set(7.0f, 12.2f, 12.8f, 16.0f);
                    c.drawRoundRect(rf, 1.2f, 1.2f, fl);
                    c.drawLine(16.4f, 8.2f, 13.6f, 11.0f, stThin);
                    break;

                case STOP:
                    // Bold Apple-style soft squircle stop mark
                    rf.set(6.0f, 6.0f, 18.0f, 18.0f);
                    c.drawRoundRect(rf, 3.4f, 3.4f, fl);
                    break;

                case TARGET:
                    c.drawCircle(12f, 12f, 6.2f, soft);
                    c.drawCircle(12f, 12f, 6.2f, st);
                    c.drawCircle(12f, 12f, 2.0f, fl);
                    c.drawLine(12f, 2.8f, 12f, 5.4f, st);
                    c.drawLine(12f, 18.6f, 12f, 21.2f, st);
                    c.drawLine(2.8f, 12f, 5.4f, 12f, st);
                    c.drawLine(18.6f, 12f, 21.2f, 12f, st);
                    break;

                case FPS_METER:
                    // Clean precision radial gauge arc with angled needle
                    rf.set(4.0f, 5.4f, 20.0f, 21.4f);
                    c.drawArc(rf, 168f, 204f, false, st);
                    c.drawLine(12f, 14.0f, 16.1f, 9.6f, st);
                    c.drawCircle(12f, 14.0f, 1.85f, fl);
                    c.drawLine(8.2f, 18.2f, 15.8f, 18.2f, stThin);
                    break;

                case HOME:
                    // Sculpted smooth-peaked house mark
                    path.moveTo(4.2f, 10.7f);
                    path.quadTo(4.2f, 9.8f, 4.9f, 9.2f);
                    path.lineTo(11.1f, 4.3f);
                    path.quadTo(12.0f, 3.6f, 12.9f, 4.3f);
                    path.lineTo(19.1f, 9.2f);
                    path.quadTo(19.8f, 9.8f, 19.8f, 10.7f);
                    path.lineTo(19.8f, 17.7f);
                    path.quadTo(19.8f, 19.6f, 17.9f, 19.6f);
                    path.lineTo(6.1f, 19.6f);
                    path.quadTo(4.2f, 19.6f, 4.2f, 17.7f);
                    path.close();
                    c.drawPath(path, soft);
                    c.drawPath(path, st);
                    c.drawLine(9.8f, 15.8f, 14.2f, 15.8f, st);
                    break;

                case GEAR:
                    // True scalloped 8-tooth precision machined cog with even-odd center bore
                    buildGearPath(path, 12f, 12f, 8.9f, 6.75f, 8);
                    path.addCircle(12f, 12f, 2.85f, Path.Direction.CCW);
                    path.setFillType(Path.FillType.EVEN_ODD);
                    if (filled) {
                        c.drawPath(path, fl);
                    } else {
                        c.drawPath(path, soft);
                        st.setStrokeWidth(1.6f);
                        c.drawPath(path, st);
                        st.setStrokeWidth(1.85f);
                    }
                    break;

                case PHONE:
                    // Modern thin-bezel smartphone silhouette featuring a tiny Dynamic Island pill
                    rf.set(6.1f, 2.9f, 17.9f, 21.1f);
                    c.drawRoundRect(rf, 3.4f, 3.4f, soft);
                    c.drawRoundRect(rf, 3.4f, 3.4f, st);
                    rf.set(9.7f, 5.2f, 14.3f, 6.8f);
                    c.drawRoundRect(rf, 0.8f, 0.8f, fl);
                    break;

                case GRID:
                    // Four optical rounded squircles (solid-filled when tab is selected)
                    Paint gp = filled ? fl : soft;
                    float gRad = 2.4f;
                    rf.set(3.8f, 3.8f, 10.6f, 10.6f);
                    c.drawRoundRect(rf, gRad, gRad, gp);
                    if (!filled) c.drawRoundRect(rf, gRad, gRad, st);
                    rf.set(13.4f, 3.8f, 20.2f, 10.6f);
                    c.drawRoundRect(rf, gRad, gRad, gp);
                    if (!filled) c.drawRoundRect(rf, gRad, gRad, st);
                    rf.set(3.8f, 13.4f, 10.6f, 20.2f);
                    c.drawRoundRect(rf, gRad, gRad, gp);
                    if (!filled) c.drawRoundRect(rf, gRad, gRad, st);
                    rf.set(13.4f, 13.4f, 20.2f, 20.2f);
                    c.drawRoundRect(rf, gRad, gRad, gp);
                    if (!filled) c.drawRoundRect(rf, gRad, gRad, st);
                    break;

                case CLOCK:
                    c.drawCircle(12f, 12f, 8.2f, soft);
                    c.drawCircle(12f, 12f, 8.2f, st);
                    path.moveTo(12f, 7.6f);
                    path.lineTo(12f, 12.2f);
                    path.lineTo(15.2f, 14.1f);
                    c.drawPath(path, st);
                    c.drawCircle(12f, 12.2f, 1.0f, fl);
                    break;

                case EXPAND:
                    // Twin opposing diagonal corner arrows for entering fullscreen
                    path.moveTo(14.2f, 4.8f);
                    path.lineTo(19.2f, 4.8f);
                    path.lineTo(19.2f, 9.8f);
                    c.drawPath(path, st);
                    c.drawLine(19.0f, 5.0f, 13.6f, 10.4f, st);
                    path.reset();
                    path.moveTo(9.8f, 19.2f);
                    path.lineTo(4.8f, 19.2f);
                    path.lineTo(4.8f, 14.2f);
                    c.drawPath(path, st);
                    c.drawLine(5.0f, 19.0f, 10.4f, 13.6f, st);
                    break;
            }
            c.restore();
        }

        private static void buildGearPath(Path out, float cx, float cy, float rOuter, float rInner, int teeth) {
            int steps = teeth * 4;
            float[] xs = new float[steps];
            float[] ys = new float[steps];
            float sector = (float) (Math.PI * 2.0 / teeth);
            for (int i = 0; i < teeth; i++) {
                float base = i * sector - (float) (Math.PI * 0.5);
                float[] angles = {
                        base - sector * 0.24f,
                        base - sector * 0.14f,
                        base + sector * 0.14f,
                        base + sector * 0.24f
                };
                float[] radii = {rInner, rOuter, rOuter, rInner};
                for (int k = 0; k < 4; k++) {
                    int idx = i * 4 + k;
                    xs[idx] = cx + (float) Math.cos(angles[k]) * radii[k];
                    ys[idx] = cy + (float) Math.sin(angles[k]) * radii[k];
                }
            }
            out.moveTo((xs[steps - 1] + xs[0]) * 0.5f, (ys[steps - 1] + ys[0]) * 0.5f);
            for (int i = 0; i < steps; i++) {
                int next = (i + 1) % steps;
                out.quadTo(xs[i], ys[i], (xs[i] + xs[next]) * 0.5f, (ys[i] + ys[next]) * 0.5f);
            }
            out.close();
        }
    }

    /** Subtle silver-chrome liquid glass halo ring used inside the pause resume card. */
    public static final class PulseRing extends View {
        private final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);

        public PulseRing(Context ctx) {
            super(ctx);
            ring.setStyle(Paint.Style.STROKE);
            ring.setStrokeWidth(dpf(ctx, 1.5f));
            fill.setColor(0xE0111318);
        }

        @Override
        protected void onSizeChanged(int w, int h, int oldw, int oldh) {
            if (w > 0 && h > 0) {
                ring.setShader(new LinearGradient(
                        0, 0, w, h,
                        new int[]{0x9EFFFFFF, 0x26FFFFFF, 0x52FFFFFF},
                        new float[]{0f, 0.52f, 1f}, Shader.TileMode.CLAMP));
            }
        }

        @Override
        protected void onDraw(Canvas c) {
            float r = Math.min(getWidth(), getHeight()) * 0.5f - ring.getStrokeWidth();
            c.drawCircle(getWidth() * 0.5f, getHeight() * 0.5f, r, fill);
            c.drawCircle(getWidth() * 0.5f, getHeight() * 0.5f, r, ring);
        }
    }
}

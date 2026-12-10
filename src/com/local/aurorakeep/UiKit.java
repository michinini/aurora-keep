package com.local.aurorakeep;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.MotionEvent;
import android.view.View;
import android.view.animation.DecelerateInterpolator;

/** Design tokens, subtle duotone 24x24 vector glyphs, and custom controls for Aurora Keep. */
public final class UiKit {
    public static final int BG           = 0xFF0A0D10;
    public static final int SURFACE      = 0xFF12161B;
    public static final int SURFACE_HIGH = 0xFF1B2129;
    public static final int SEG_ACTIVE   = 0xFF27303C;
    public static final int POPOVER_BG   = 0xF2141A21;

    public static final int ACCENT       = 0xFF62E8AA;
    public static final int ACCENT_SOFT  = 0x2062E8AA;
    public static final int ACCENT_BLUE  = 0xFF52C5F2;
    public static final int ACCENT_INK   = 0xFF071610;

    public static final int OK           = 0xFF62E8AA;
    public static final int WARN         = 0xFFE9B468;
    public static final int DANGER       = 0xFFEA7F7F;
    public static final int DANGER_FILL  = 0x2EEA7F7F;

    public static final int TEXT         = 0xFFEEF2F5;
    public static final int TEXT_DIM     = 0xFF8B95A3;
    public static final int TEXT_MUTED   = 0xFF5B6472;
    public static final int HAIRLINE     = 0x14FFFFFF;
    public static final int BORDER       = 0x20FFFFFF;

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

    public static void addPressFeedback(View v) {
        v.setOnTouchListener((view, ev) -> {
            switch (ev.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    view.animate().scaleX(0.95f).scaleY(0.95f).alpha(0.75f).setDuration(60).start();
                    break;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    view.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(115).start();
                    break;
            }
            return false;
        });
    }

    public static final class TopGlow extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        public TopGlow(Context ctx) { super(ctx); }

        @Override
        protected void onSizeChanged(int w, int h, int oldw, int oldh) {
            if (w > 0 && h > 0) {
                paint.setShader(new RadialGradient(
                        w * 0.22f, -h * 0.14f, Math.max(w, h) * 0.92f,
                        new int[]{0x2262E8AA, 0x0D52C5F2, 0x00000000},
                        new float[]{0f, 0.44f, 1f}, Shader.TileMode.CLAMP));
            }
        }

        @Override
        protected void onDraw(Canvas c) { c.drawRect(0, 0, getWidth(), getHeight(), paint); }
    }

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
            anim.setDuration(165);
            anim.setInterpolator(new DecelerateInterpolator(2f));
            anim.addUpdateListener(a -> { frac = (float) a.getAnimatedValue(); invalidate(); });
            anim.start();
        }

        @Override
        protected void onMeasure(int ws, int hs) {
            setMeasuredDimension(dp(getContext(), 44), dp(getContext(), 26));
        }

        @Override
        protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight(), r = h * 0.5f;
            track.setColor(blend(0xFF222933, ACCENT, frac));
            rf.set(0.5f, 0.5f, w - 0.5f, h - 0.5f);
            c.drawRoundRect(rf, r, r, track);
            stroke.setColor(blend(0x28FFFFFF, 0x00000000, frac));
            c.drawRoundRect(rf, r, r, stroke);

            float pad = dp(getContext(), 3);
            float kr = r - pad;
            float cx = pad + kr + (w - 2 * pad - 2 * kr) * frac;
            knob.setColor(blend(0xFFD8DFE8, ACCENT_INK, frac));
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
        CLOCK
    }

    /** Duotone-backed 24x24 optical icons with uniform 1.75px rounded stroke weight. */
    public static final class GlyphView extends View {
        private final Glyph glyph;
        private final Paint st = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint fl = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint wash = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private final RectF rf = new RectF();
        private final float sizeDp;
        private int tint;

        public GlyphView(Context ctx, Glyph glyph, int tint, float sizeDp) {
            super(ctx);
            this.glyph = glyph;
            this.tint = tint;
            this.sizeDp = sizeDp;
            st.setStyle(Paint.Style.STROKE);
            st.setStrokeCap(Paint.Cap.ROUND);
            st.setStrokeJoin(Paint.Join.ROUND);
            st.setStrokeWidth(1.75f);
            fl.setStyle(Paint.Style.FILL);
            wash.setStyle(Paint.Style.FILL);
        }

        public void setTint(int color) {
            this.tint = color;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas c) {
            float sz = dpf(getContext(), sizeDp);
            c.save();
            c.translate((getWidth() - sz) * 0.5f, (getHeight() - sz) * 0.5f);
            c.scale(sz / 24f, sz / 24f);
            st.setColor(tint);
            fl.setColor(tint);
            wash.setColor((tint & 0x00FFFFFF) | 0x20000000);
            path.reset();

            switch (glyph) {
                case DAEMON_BRIDGE:
                    rf.set(8.8f, 4.4f, 19.6f, 14.0f);
                    c.drawRoundRect(rf, 2.8f, 2.8f, wash);
                    c.drawRoundRect(rf, 2.8f, 2.8f, st);
                    rf.set(4.4f, 10.0f, 15.2f, 19.6f);
                    c.drawRoundRect(rf, 2.8f, 2.8f, st);
                    c.drawCircle(9.8f, 14.8f, 1.35f, fl);
                    break;
                case BATTERY_KEEP:
                    rf.set(3.4f, 6.8f, 18.6f, 17.2f);
                    c.drawRoundRect(rf, 2.8f, 2.8f, wash);
                    c.drawRoundRect(rf, 2.8f, 2.8f, st);
                    rf.set(19.9f, 9.8f, 21.5f, 14.2f);
                    c.drawRoundRect(rf, 0.8f, 0.8f, fl);
                    rf.set(6.2f, 9.6f, 13.0f, 14.4f);
                    c.drawRoundRect(rf, 1.2f, 1.2f, fl);
                    break;
                case NOTIF_BELL:
                    path.moveTo(6.2f, 15.6f);
                    path.lineTo(17.8f, 15.6f);
                    path.lineTo(16.4f, 13.3f);
                    path.lineTo(16.4f, 10.0f);
                    path.arcTo(new RectF(7.6f, 5.6f, 16.4f, 14.4f), 0f, -180f, false);
                    path.lineTo(7.6f, 13.3f);
                    path.close();
                    c.drawPath(path, wash);
                    c.drawPath(path, st);
                    c.drawArc(new RectF(9.9f, 16.2f, 14.1f, 19.8f), 10f, 160f, false, st);
                    break;
                case DOWNLOAD_UPD:
                    c.drawCircle(12f, 12f, 8.8f, wash);
                    c.drawLine(12f, 6.8f, 12f, 14.5f, st);
                    path.moveTo(8.8f, 11.4f);
                    path.lineTo(12f, 14.8f);
                    path.lineTo(15.2f, 11.4f);
                    c.drawPath(path, st);
                    c.drawLine(8.2f, 17.4f, 15.8f, 17.4f, st);
                    break;
                case PLUS:
                    c.drawCircle(12f, 12f, 8.8f, wash);
                    c.drawLine(12f, 8f, 12f, 16f, st);
                    c.drawLine(8f, 12f, 16f, 12f, st);
                    break;
                case SEARCH:
                    c.drawCircle(10.6f, 10.6f, 5.7f, wash);
                    c.drawCircle(10.6f, 10.6f, 5.7f, st);
                    c.drawLine(15f, 15f, 19.2f, 19.2f, st);
                    break;
                case CHEVRON:
                    path.moveTo(9.4f, 6.6f);
                    path.lineTo(14.8f, 12f);
                    path.lineTo(9.4f, 17.4f);
                    c.drawPath(path, st);
                    break;
                case CLOSE:
                    c.drawLine(7f, 7f, 17f, 17f, st);
                    c.drawLine(17f, 7f, 7f, 17f, st);
                    break;
                case BACK:
                    path.moveTo(14.6f, 6.0f);
                    path.lineTo(8.6f, 12f);
                    path.lineTo(14.6f, 18.0f);
                    c.drawPath(path, st);
                    break;
                case ROTATE:
                    rf.set(5f, 5f, 19f, 19f);
                    c.drawArc(rf, -50f, 280f, false, st);
                    path.moveTo(15.3f, 3.8f);
                    path.lineTo(16.7f, 7.6f);
                    path.lineTo(12.7f, 7.8f);
                    c.drawPath(path, st);
                    break;
                case HIDE_BG:
                    rf.set(4f, 5.2f, 20f, 18.8f);
                    c.drawRoundRect(rf, 3.2f, 3.2f, wash);
                    c.drawRoundRect(rf, 3.2f, 3.2f, st);
                    c.drawLine(8.2f, 14.6f, 15.8f, 14.6f, st);
                    break;
                case STOP:
                    rf.set(6.4f, 6.4f, 17.6f, 17.6f);
                    c.drawRoundRect(rf, 3.0f, 3.0f, wash);
                    c.drawRoundRect(rf, 3.0f, 3.0f, st);
                    break;
                case TARGET:
                    c.drawCircle(12f, 12f, 6.6f, wash);
                    c.drawCircle(12f, 12f, 6.6f, st);
                    c.drawCircle(12f, 12f, 1.7f, fl);
                    c.drawLine(12f, 3.0f, 12f, 6.0f, st);
                    c.drawLine(12f, 18.0f, 12f, 21.0f, st);
                    c.drawLine(3.0f, 12f, 6.0f, 12f, st);
                    c.drawLine(18.0f, 12f, 21.0f, 12f, st);
                    break;
                case FPS_METER:
                    rf.set(3.8f, 5.8f, 20.2f, 18.2f);
                    c.drawRoundRect(rf, 3.0f, 3.0f, wash);
                    c.drawRoundRect(rf, 3.0f, 3.0f, st);
                    path.moveTo(6.8f, 14.2f);
                    path.lineTo(9.8f, 10.6f);
                    path.lineTo(12.4f, 13.0f);
                    path.lineTo(15.2f, 9.2f);
                    path.lineTo(17.4f, 11.4f);
                    c.drawPath(path, st);
                    break;
                case HOME:
                    path.moveTo(4.2f, 11.2f);
                    path.lineTo(12f, 4.6f);
                    path.lineTo(19.8f, 11.2f);
                    path.lineTo(19.8f, 18.4f);
                    path.quadTo(19.8f, 19.6f, 18.6f, 19.6f);
                    path.lineTo(5.4f, 19.6f);
                    path.quadTo(4.2f, 19.6f, 4.2f, 18.4f);
                    path.close();
                    c.drawPath(path, wash);
                    c.drawPath(path, st);
                    c.drawLine(9.8f, 19.6f, 9.8f, 14.4f, st);
                    c.drawLine(14.2f, 19.6f, 14.2f, 14.4f, st);
                    c.drawLine(9.8f, 14.4f, 14.2f, 14.4f, st);
                    break;
                case GEAR:
                    c.drawCircle(12f, 12f, 6.2f, wash);
                    c.drawCircle(12f, 12f, 3.0f, st);
                    for (int a = 0; a < 360; a += 45) {
                        double rad = Math.toRadians(a);
                        float x1 = 12f + (float) Math.cos(rad) * 6.0f;
                        float y1 = 12f + (float) Math.sin(rad) * 6.0f;
                        float x2 = 12f + (float) Math.cos(rad) * 8.6f;
                        float y2 = 12f + (float) Math.sin(rad) * 8.6f;
                        c.drawLine(x1, y1, x2, y2, st);
                    }
                    c.drawCircle(12f, 12f, 6.0f, st);
                    break;
                case PHONE:
                    rf.set(6.4f, 3.2f, 17.6f, 20.8f);
                    c.drawRoundRect(rf, 2.8f, 2.8f, wash);
                    c.drawRoundRect(rf, 2.8f, 2.8f, st);
                    c.drawLine(10.0f, 17.6f, 14.0f, 17.6f, st);
                    break;
                case GRID:
                    rf.set(4.2f, 4.2f, 10.4f, 10.4f);
                    c.drawRoundRect(rf, 2.1f, 2.1f, wash);
                    c.drawRoundRect(rf, 2.1f, 2.1f, st);
                    rf.set(13.6f, 4.2f, 19.8f, 10.4f);
                    c.drawRoundRect(rf, 2.1f, 2.1f, st);
                    rf.set(4.2f, 13.6f, 10.4f, 19.8f);
                    c.drawRoundRect(rf, 2.1f, 2.1f, st);
                    rf.set(13.6f, 13.6f, 19.8f, 19.8f);
                    c.drawRoundRect(rf, 2.1f, 2.1f, wash);
                    c.drawRoundRect(rf, 2.1f, 2.1f, st);
                    break;
                case CLOCK:
                    c.drawCircle(12f, 12f, 8.0f, st);
                    path.moveTo(12f, 7.6f);
                    path.lineTo(12f, 12.2f);
                    path.lineTo(15.2f, 14.0f);
                    c.drawPath(path, st);
                    break;
            }
            c.restore();
        }
    }

    public static final class PulseRing extends View {
        private final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);

        public PulseRing(Context ctx) {
            super(ctx);
            ring.setStyle(Paint.Style.STROKE);
            ring.setStrokeWidth(dpf(ctx, 1.75f));
            fill.setColor(0xD411171D);
        }

        @Override
        protected void onSizeChanged(int w, int h, int oldw, int oldh) {
            if (w > 0 && h > 0) {
                ring.setShader(new LinearGradient(
                        0, 0, w, h,
                        new int[]{ACCENT, ACCENT_BLUE, 0xFF7B8CFF},
                        new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP));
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

package com.local.aurorakeep;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** Persistent settings and saved AFK app library for Aurora Keep. */
public final class Prefs {
    public static final String ROBLOX_PKG = "com.roblox.client";

    private static final String FILE = "aurora_keep_prefs";
    private static final String KEY_APPS = "library_apps";
    private static final String KEY_APPS_INIT = "library_init";
    private static final String KEY_SCALE = "render_scale_pct";
    private static final String KEY_ACTIVE_FPS = "active_fps";
    private static final String KEY_AFK_FPS = "afk_fps";
    private static final String KEY_AUTO_ROTATE = "auto_rotate";
    private static final String KEY_PERF_MODE = "perf_mode";
    private static final String KEY_SHOW_FPS = "show_fps";
    private static final String KEY_DYNAMIC_PILL = "dynamic_pill";
    private static final String KEY_ISOLATE_DISPLAY = "isolate_display";
    private static final String KEY_MUTE_BG = "mute_bg";
    private static final String KEY_TAP_INTERVAL = "tap_interval_sec";
    private static final String KEY_TAP_X = "tap_norm_x";
    private static final String KEY_TAP_Y = "tap_norm_y";

    private final Context ctx;
    private final SharedPreferences sp;

    public Prefs(Context ctx) {
        this.ctx = ctx.getApplicationContext();
        this.sp = this.ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }

    /** Resolution scale relative to physical screen (45, 60, 75, or 100%). Default 60% balances clarity & RAM/GPU. */
    public int getScalePct() { return clamp(sp.getInt(KEY_SCALE, 60), 40, 100); }
    public void setScalePct(int pct) { sp.edit().putInt(KEY_SCALE, clamp(pct, 40, 100)).apply(); }

    /** Requested display refresh rate while viewing actively (30, 60, or 0 = Auto). */
    public int getActiveFps() { return clamp(sp.getInt(KEY_ACTIVE_FPS, 60), 0, 120); }
    public void setActiveFps(int fps) { sp.edit().putInt(KEY_ACTIVE_FPS, clamp(fps, 0, 120)).apply(); }

    /** Requested display refresh rate while parked in the background (5, 10, 15, or 30). */
    public int getAfkFps() { return clamp(sp.getInt(KEY_AFK_FPS, 10), 5, 60); }
    public void setAfkFps(int fps) { sp.edit().putInt(KEY_AFK_FPS, clamp(fps, 5, 60)).apply(); }

    public boolean isAutoRotate() { return sp.getBoolean(KEY_AUTO_ROTATE, true); }
    public void setAutoRotate(boolean v) { sp.edit().putBoolean(KEY_AUTO_ROTATE, v).apply(); }

    public boolean isPerfMode() { return sp.getBoolean(KEY_PERF_MODE, true); }
    public void setPerfMode(boolean v) { sp.edit().putBoolean(KEY_PERF_MODE, v).apply(); }

    public boolean isShowFps() { return sp.getBoolean(KEY_SHOW_FPS, true); }
    public void setShowFps(boolean v) { sp.edit().putBoolean(KEY_SHOW_FPS, v).apply(); }

    /** Optional system-wide Dynamic Island pill hugging the top cutout while running in the background. */
    public boolean isDynamicPill() { return sp.getBoolean(KEY_DYNAMIC_PILL, false); }
    public void setDynamicPill(boolean v) { sp.edit().putBoolean(KEY_DYNAMIC_PILL, v).apply(); }

    /** Opt-in OWN_DISPLAY_GROUP flag for screen-off testing (off by default to prevent black screens on stricter ROMs). */
    public boolean isIsolateDisplay() { return sp.getBoolean(KEY_ISOLATE_DISPLAY, false); }
    public void setIsolateDisplay(boolean v) { sp.edit().putBoolean(KEY_ISOLATE_DISPLAY, v).apply(); }

    /** Mutes the target package's PLAY_AUDIO / TAKE_AUDIO_FOCUS appops while hidden, closed, or screen-off. */
    public boolean isMuteBg() { return sp.getBoolean(KEY_MUTE_BG, true); }
    public void setMuteBg(boolean v) { sp.edit().putBoolean(KEY_MUTE_BG, v).apply(); }

    /** Interval in seconds for the optional anti-idle / auto-tap marker (default 10 min = 600 s). */
    public int getTapIntervalSec() { return clamp(sp.getInt(KEY_TAP_INTERVAL, 600), 2, 1800); }
    public void setTapIntervalSec(int sec) { sp.edit().putInt(KEY_TAP_INTERVAL, clamp(sec, 2, 1800)).apply(); }

    public float getTapNormX() { return clampF(sp.getFloat(KEY_TAP_X, 0.50f), 0.03f, 0.97f); }
    public float getTapNormY() { return clampF(sp.getFloat(KEY_TAP_Y, 0.50f), 0.05f, 0.95f); }
    public void setTapNorm(float x, float y) {
        sp.edit().putFloat(KEY_TAP_X, clampF(x, 0.03f, 0.97f))
                .putFloat(KEY_TAP_Y, clampF(y, 0.05f, 0.95f)).apply();
    }

    public List<String> getLibraryApps() {
        if (!sp.getBoolean(KEY_APPS_INIT, false)) {
            List<String> initial = new ArrayList<>();
            PackageManager pm = ctx.getPackageManager();
            if (pm.getLaunchIntentForPackage(ROBLOX_PKG) != null) {
                initial.add(ROBLOX_PKG);
            }
            setLibraryApps(initial);
            return initial;
        }
        String raw = sp.getString(KEY_APPS, "");
        List<String> out = new ArrayList<>();
        if (!raw.isEmpty()) {
            for (String part : raw.split(",")) {
                String p = part.trim();
                if (!p.isEmpty() && !out.contains(p)) out.add(p);
            }
        }
        return out;
    }

    public Set<String> getLibrarySet() {
        return new LinkedHashSet<>(getLibraryApps());
    }

    public void setLibraryApps(List<String> pkgs) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < pkgs.size(); i++) {
            if (i > 0) sb.append(',');
            sb.append(pkgs.get(i));
        }
        sp.edit().putBoolean(KEY_APPS_INIT, true).putString(KEY_APPS, sb.toString()).apply();
    }

    public void removeApp(String pkg) {
        List<String> list = getLibraryApps();
        if (list.remove(pkg)) setLibraryApps(list);
    }

    private static int clamp(int v, int lo, int hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    private static float clampF(float v, float lo, float hi) {
        return Math.max(lo, Math.min(hi, v));
    }
}

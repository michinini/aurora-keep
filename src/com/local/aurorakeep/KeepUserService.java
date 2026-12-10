package com.local.aurorakeep;

import android.content.ComponentName;
import android.content.Context;
import android.content.pm.ActivityInfo;
import android.graphics.PixelFormat;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.Image;
import android.media.ImageReader;
import android.os.Binder;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.Looper;
import android.os.Parcel;
import android.os.PowerManager;
import android.os.SystemClock;
import android.os.WorkSource;
import android.view.Display;
import android.view.InputDevice;
import android.view.InputEvent;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.Surface;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Persistent Shizuku UserService daemon (uid=2000, daemon=true).
 * Holds authoritative session state, VirtualDisplay (ALWAYS_UNLOCKED), offscreen draining ImageReader,
 * CPU partial wake lock, background auto-tap schedule, and empty-display watchdog so the active app
 * keeps running even if Aurora Keep is swiped out of Recents and killed.
 */
public final class KeepUserService extends Binder {
    // PUBLIC | OWN_CONTENT_ONLY | SUPPORTS_TOUCH | DESTROY_CONTENT_ON_REMOVAL | TRUSTED
    private static final int VD_FLAGS_BASE = 1 | 8 | 64 | 256 | 1024;
    // Default safe flag set (matches Aurora Float): stays in DisplayGroup 0 so games always boot awake and focused.
    private static final int[] VD_FLAG_CANDIDATES_DEFAULT = {
            VD_FLAGS_BASE
    };
    // Opt-in isolated display group for screen-off testing; some ROMs leave isolated groups asleep or black on games.
    private static final int[] VD_FLAG_CANDIDATES_ISOLATED = {
            VD_FLAGS_BASE | KeepProtocol.VD_FLAG_OWN_DISPLAY_GROUP | KeepProtocol.VD_FLAG_ALWAYS_UNLOCKED,
            VD_FLAGS_BASE | KeepProtocol.VD_FLAG_OWN_DISPLAY_GROUP,
            VD_FLAGS_BASE | KeepProtocol.VD_FLAG_ALWAYS_UNLOCKED,
            VD_FLAGS_BASE
    };

    private static final int AUDIO_RESET = 0;
    private static final int AUDIO_MUTE  = 1;
    private static final int AUDIO_ALLOW = 2;
    private static final long MUTE_HANDOFF_DELAY_MS = 650L;
    private static final File MUTED_MARKER = new File("/data/local/tmp/aurora_keep_muted_pkg");

    private static final Set<String> PROTECTED_PKGS = new HashSet<>(Arrays.asList(
            "android",
            "com.android.systemui",
            "com.android.phone",
            "com.miui.home",
            "com.local.aurorakeep",
            "com.local.oneedge",
            "moe.shizuku.privileged.api"
    ));

    private static final class Session {
        final int displayId;
        final VirtualDisplay vd;
        final String pkg;
        final String act;
        final int baseShortPx;
        final int baseLongPx;
        final int baseDpi;
        final int activeFps;
        final int afkFps;
        final boolean perfMode;
        final int vdFlags;
        final boolean isolated;
        final long startedAtMs;
        volatile boolean displayWakeHeld;
        volatile long lastWakeAttemptMs;
        volatile boolean muteInBg;
        boolean audioMuted;

        Surface clientSurface;
        ImageReader parkingReader;
        Surface parkingSurface;

        volatile int bufW;
        volatile int bufH;
        volatile boolean landscape;
        volatile boolean autoRotate;
        volatile int rotation;
        volatile long leftViewerAtMs;

        volatile boolean autoTapRunning;
        volatile int autoTapIntervalSec;
        volatile float tapNormX;
        volatile float tapNormY;
        volatile long tapCount;
        volatile long nextTapAtMs;

        boolean everSawTask;
        int emptyPolls;
        long lastRecoverAtMs;
        final AtomicInteger parkedFrames = new AtomicInteger(0);
        long parkedWindowStartMs = SystemClock.elapsedRealtime();
        int lastParkedFps = 0;

        Session(int displayId, VirtualDisplay vd, int vdFlags, boolean isolated, String pkg, String act,
                int shortPx, int longPx, int dpi,
                boolean landscape, int activeFps, int afkFps, boolean perfMode, boolean autoRotate,
                float tapX, float tapY, int tapIntervalSec, Surface clientSurface) {
            this.displayId = displayId;
            this.vd = vd;
            this.vdFlags = vdFlags;
            this.isolated = isolated;
            this.pkg = pkg;
            this.act = act;
            this.baseShortPx = shortPx;
            this.baseLongPx = longPx;
            this.baseDpi = dpi;
            this.landscape = landscape;
            this.bufW = landscape ? longPx : shortPx;
            this.bufH = landscape ? shortPx : longPx;
            this.activeFps = activeFps;
            this.afkFps = afkFps;
            this.perfMode = perfMode;
            this.autoRotate = autoRotate;
            this.tapNormX = clampF(tapX, 0.03f, 0.97f);
            this.tapNormY = clampF(tapY, 0.05f, 0.95f);
            this.autoTapIntervalSec = clamp(tapIntervalSec, 2, 1800);
            this.clientSurface = clientSurface;
            this.startedAtMs = SystemClock.elapsedRealtime();
            this.leftViewerAtMs = clientSurface != null ? 0L : this.startedAtMs;
            this.rotation = Surface.ROTATION_0;
        }
    }

    private final Object lock = new Object();
    private final ExecutorService ioExec = Executors.newSingleThreadExecutor(r -> daemonThread(r, "keepd-io"));
    private final ExecutorService policyExec = Executors.newSingleThreadExecutor(r -> daemonThread(r, "keepd-policy"));
    private final ScheduledExecutorService tapExec = Executors.newSingleThreadScheduledExecutor(r -> daemonThread(r, "keepd-tap"));
    private final ScheduledExecutorService watchExec = Executors.newSingleThreadScheduledExecutor(r -> daemonThread(r, "keepd-watch"));
    private final ScheduledExecutorService audioExec = Executors.newSingleThreadScheduledExecutor(r -> daemonThread(r, "keepd-audio"));

    private HandlerThread parkThread;
    private Handler parkHandler;
    private Context shellCtx;
    private Object dmGlobal;
    private Method dmgCreate;
    private Object imGlobal;
    private Method imInject;
    private Method setDisplayIdMethod;
    private boolean initialized;

    private Session active;
    private ScheduledFuture<?> tapFuture;
    private ScheduledFuture<?> watchFuture;
    private ScheduledFuture<?> pendingMuteFuture;
    private PowerManager.WakeLock daemonWakeLock;
    private PowerManager.WakeLock displayWakeLock;
    private IBinder displayWakeToken;
    private DisplayManager.DisplayListener displayListener;

    private IBinder clientToken;
    private final DeathRecipient clientDeath = () -> {
        // Aurora Keep process exited or was swiped from Recents: immediately swap to draining offscreen surface
        // so the VirtualDisplay never stalls against a dead BufferQueue consumer.
        synchronized (lock) {
            clientToken = null;
            if (active != null) {
                if (active.leftViewerAtMs <= 0L) {
                    active.leftViewerAtMs = SystemClock.elapsedRealtime();
                }
                attachSurfaceLocked(active, null, active.afkFps);
                syncAudioMuteLocked(active, true);
            }
        }
    };

    public KeepUserService() { ensureInit(); }
    public KeepUserService(Context context) { this.shellCtx = context; ensureInit(); }

    private static Thread daemonThread(Runnable r, String name) {
        Thread t = new Thread(r, name);
        t.setDaemon(true);
        return t;
    }

    private synchronized void ensureInit() {
        if (initialized) return;
        try {
            if (Looper.getMainLooper() == null) Looper.prepareMainLooper();
            if (shellCtx == null) {
                Class<?> atCls = Class.forName("android.app.ActivityThread");
                Object at = atCls.getDeclaredMethod("currentActivityThread").invoke(null);
                if (at == null) at = atCls.getDeclaredMethod("systemMain").invoke(null);
                Context sysCtx = (Context) atCls.getDeclaredMethod("getSystemContext").invoke(at);
                shellCtx = sysCtx.createPackageContext("com.android.shell", 0);
            } else {
                try { shellCtx = shellCtx.createPackageContext("com.android.shell", 0); } catch (Throwable ignored) {}
            }
            Class<?> dmCls = Class.forName("android.hardware.display.DisplayManagerGlobal");
            dmGlobal = dmCls.getMethod("getInstance").invoke(null);
            for (Method m : dmCls.getDeclaredMethods()) {
                if ("createVirtualDisplay".equals(m.getName())) {
                    Class<?>[] pts = m.getParameterTypes();
                    if (pts.length >= 3 && pts[2].getName().endsWith("VirtualDisplayConfig")) {
                        m.setAccessible(true);
                        dmgCreate = m;
                        break;
                    }
                }
            }
            Class<?> imCls;
            try { imCls = Class.forName("android.hardware.input.InputManagerGlobal"); }
            catch (ClassNotFoundException e) { imCls = Class.forName("android.hardware.input.InputManager"); }
            imGlobal = imCls.getMethod("getInstance").invoke(null);
            imInject = imCls.getMethod("injectInputEvent", InputEvent.class, int.class);
            setDisplayIdMethod = InputEvent.class.getMethod("setDisplayId", int.class);
            initialized = dmgCreate != null;
            if (initialized) {
                audioExec.execute(KeepUserService::recoverStaleMutedPkg);
            }
            if (initialized && displayListener == null && shellCtx != null) {
                try {
                    DisplayManager dm = (DisplayManager) shellCtx.getSystemService(Context.DISPLAY_SERVICE);
                    if (dm != null) {
                        displayListener = new DisplayManager.DisplayListener() {
                            @Override public void onDisplayAdded(int displayId) {}
                            @Override public void onDisplayRemoved(int displayId) {}
                            @Override public void onDisplayChanged(int displayId) {
                                Session s;
                                synchronized (lock) {
                                    s = active;
                                    if (s != null && displayId == Display.DEFAULT_DISPLAY) {
                                        syncAudioMuteLocked(s, true);
                                    }
                                }
                                if (s != null && s.isolated && s.displayId == displayId) {
                                    maybeWakeIsolatedDisplay(s);
                                }
                            }
                        };
                        dm.registerDisplayListener(displayListener, ensureParkingHandler());
                    }
                } catch (Throwable ignored) {}
            }
        } catch (Throwable ignored) {}
    }

    private synchronized Handler ensureParkingHandler() {
        if (parkHandler == null) {
            parkThread = new HandlerThread("keepd-park");
            parkThread.setDaemon(true);
            parkThread.start();
            parkHandler = new Handler(parkThread.getLooper());
        }
        return parkHandler;
    }

    private Surface getOrCreateParkingLocked(Session s) {
        if (s.parkingSurface != null && s.parkingSurface.isValid()) return s.parkingSurface;
        releaseParkingLocked(s);
        try {
            ImageReader reader = ImageReader.newInstance(64, 64, PixelFormat.RGBA_8888, 2);
            reader.setOnImageAvailableListener(r -> {
                Image img = null;
                try {
                    img = r.acquireLatestImage();
                    if (img != null) s.parkedFrames.incrementAndGet();
                } catch (Throwable ignored) {
                } finally {
                    if (img != null) try { img.close(); } catch (Throwable ignored) {}
                }
            }, ensureParkingHandler());
            s.parkingReader = reader;
            s.parkingSurface = reader.getSurface();
            return s.parkingSurface;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static void releaseParkingLocked(Session s) {
        s.parkingSurface = null;
        if (s.parkingReader != null) {
            try { s.parkingReader.setOnImageAvailableListener(null, null); } catch (Throwable ignored) {}
            try { s.parkingReader.close(); } catch (Throwable ignored) {}
            s.parkingReader = null;
        }
    }

    private void attachSurfaceLocked(Session s, Surface newSurface, int targetFps) {
        Surface oldClient = s.clientSurface;
        if (newSurface != null && newSurface.isValid()) {
            s.clientSurface = newSurface;
            try { s.vd.setSurface(newSurface); } catch (Throwable ignored) {}
            if (oldClient != null && oldClient != newSurface) {
                try { oldClient.release(); } catch (Throwable ignored) {}
            }
            releaseParkingLocked(s);
        } else {
            if (newSurface != null) try { newSurface.release(); } catch (Throwable ignored) {}
            Surface park = getOrCreateParkingLocked(s);
            s.parkedFrames.set(0);
            s.parkedWindowStartMs = SystemClock.elapsedRealtime();
            s.lastParkedFps = 0;
            s.clientSurface = null;
            try { s.vd.setSurface(park); } catch (Throwable ignored) {}
            if (oldClient != null) {
                try { oldClient.release(); } catch (Throwable ignored) {}
            }
        }
        if (targetFps >= 0) {
            try { s.vd.getClass().getMethod("setRequestedRefreshRate", float.class).invoke(s.vd, (float) targetFps); }
            catch (Throwable ignored) {}
        }
    }

    @Override
    protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) throws android.os.RemoteException {
        try {
            switch (code) {
                case KeepProtocol.TX_REGISTER_CLIENT: {
                    data.enforceInterface(KeepProtocol.DESCRIPTOR);
                    registerClient(data.readStrongBinder());
                    reply.writeNoException();
                    return true;
                }
                case KeepProtocol.TX_START_SESSION: {
                    data.enforceInterface(KeepProtocol.DESCRIPTOR);
                    String selfPkg = data.readString();
                    String targetPkg = data.readString();
                    String activity = data.readString();
                    int shortPx = evenClamp(data.readInt(), 240, 2400);
                    int longPx = evenClamp(data.readInt(), 360, 2400);
                    int dpi = clamp(data.readInt(), 96, 560);
                    boolean initLand = data.readInt() != 0;
                    int activeFps = clamp(data.readInt(), 0, 120);
                    int afkFps = clamp(data.readInt(), 5, 60);
                    boolean perfMode = data.readInt() != 0;
                    boolean autoRot = data.readInt() != 0;
                    float tapX = data.readFloat();
                    float tapY = data.readFloat();
                    int tapSec = data.readInt();
                    Surface s = data.readInt() != 0 ? Surface.CREATOR.createFromParcel(data) : null;
                    boolean isolateDisplay = data.dataAvail() >= 4 && data.readInt() != 0;
                    boolean muteInBg = data.dataAvail() < 4 || data.readInt() != 0;
                    int did = startSession(selfPkg, targetPkg, activity, shortPx, longPx, dpi,
                            initLand, activeFps, afkFps, perfMode, autoRot, tapX, tapY, tapSec, s,
                            isolateDisplay, muteInBg);
                    reply.writeNoException();
                    reply.writeInt(did);
                    return true;
                }
                case KeepProtocol.TX_GET_SNAPSHOT: {
                    data.enforceInterface(KeepProtocol.DESCRIPTOR);
                    reply.writeNoException();
                    writeSnapshot(reply);
                    return true;
                }
                case KeepProtocol.TX_SET_SURFACE: {
                    data.enforceInterface(KeepProtocol.DESCRIPTOR);
                    Surface s = data.readInt() != 0 ? Surface.CREATOR.createFromParcel(data) : null;
                    int fps = clamp(data.readInt(), 0, 120);
                    boolean markLeft = data.readInt() != 0;
                    synchronized (lock) {
                        if (active == null) {
                            if (s != null) try { s.release(); } catch (Throwable ignored) {}
                        } else {
                            if (s != null && s.isValid()) {
                                active.leftViewerAtMs = 0L;
                            } else if (markLeft && active.leftViewerAtMs <= 0L) {
                                active.leftViewerAtMs = SystemClock.elapsedRealtime();
                            }
                            attachSurfaceLocked(active, s, fps);
                            syncAudioMuteLocked(active, markLeft);
                        }
                    }
                    reply.writeNoException();
                    return true;
                }
                case KeepProtocol.TX_SET_LANDSCAPE: {
                    data.enforceInterface(KeepProtocol.DESCRIPTOR);
                    boolean land = data.readInt() != 0;
                    boolean disableAuto = data.readInt() != 0;
                    synchronized (lock) {
                        if (active != null) {
                            if (disableAuto && active.autoRotate) {
                                active.autoRotate = false;
                                configureRotationPolicy(active.displayId, false);
                            }
                            if (active.landscape != land) {
                                active.landscape = land;
                                active.bufW = land ? active.baseLongPx : active.baseShortPx;
                                active.bufH = land ? active.baseShortPx : active.baseLongPx;
                                active.rotation = Surface.ROTATION_0;
                                try { active.vd.resize(active.bufW, active.bufH, active.baseDpi); } catch (Throwable ignored) {}
                            }
                        }
                    }
                    reply.writeNoException();
                    return true;
                }
                case KeepProtocol.TX_SET_AUTO_ROT: {
                    data.enforceInterface(KeepProtocol.DESCRIPTOR);
                    boolean auto = data.readInt() != 0;
                    int did = -1;
                    synchronized (lock) {
                        if (active != null) {
                            active.autoRotate = auto;
                            did = active.displayId;
                        }
                    }
                    if (did > 0) configureRotationPolicy(did, auto);
                    return true;
                }
                case KeepProtocol.TX_SET_AUTOTAP: {
                    data.enforceInterface(KeepProtocol.DESCRIPTOR);
                    boolean run = data.readInt() != 0;
                    float nx = clampF(data.readFloat(), 0.03f, 0.97f);
                    float ny = clampF(data.readFloat(), 0.05f, 0.95f);
                    int sec = clamp(data.readInt(), 2, 1800);
                    synchronized (lock) {
                        if (active != null) {
                            boolean wasRunning = active.autoTapRunning;
                            boolean intervalChanged = active.autoTapIntervalSec != sec;
                            active.tapNormX = nx;
                            active.tapNormY = ny;
                            active.autoTapIntervalSec = sec;
                            active.autoTapRunning = run;
                            if (run && (!wasRunning || intervalChanged)) {
                                if (!wasRunning) active.tapCount = 0L;
                                rescheduleTapLocked(active);
                            } else if (!run && wasRunning) {
                                cancelTapLocked(active);
                            }
                        }
                    }
                    reply.writeNoException();
                    return true;
                }
                case KeepProtocol.TX_FIRE_TAP_NOW: {
                    data.enforceInterface(KeepProtocol.DESCRIPTOR);
                    dispatchTap(false);
                    return true;
                }
                case KeepProtocol.TX_INJECT_MOTION: {
                    data.enforceInterface(KeepProtocol.DESCRIPTOR);
                    MotionEvent ev = MotionEvent.CREATOR.createFromParcel(data);
                    try { injectMotion(ev); } finally { ev.recycle(); }
                    return true;
                }
                case KeepProtocol.TX_INJECT_KEY: {
                    data.enforceInterface(KeepProtocol.DESCRIPTOR);
                    int key = data.readInt();
                    ioExec.execute(() -> injectKey(key));
                    return true;
                }
                case KeepProtocol.TX_SET_MUTE_BG: {
                    data.enforceInterface(KeepProtocol.DESCRIPTOR);
                    boolean mute = data.readInt() != 0;
                    synchronized (lock) {
                        if (active != null) {
                            active.muteInBg = mute;
                            syncAudioMuteLocked(active, true);
                        }
                    }
                    return true;
                }
                case KeepProtocol.TX_STOP_SESSION: {
                    data.enforceInterface(KeepProtocol.DESCRIPTOR);
                    boolean force = data.readInt() != 0;
                    stopActiveSession(force);
                    reply.writeNoException();
                    return true;
                }
            }
            return super.onTransact(code, data, reply, flags);
        } catch (Throwable t) {
            if (reply != null && (flags & IBinder.FLAG_ONEWAY) == 0) {
                reply.writeException(new IllegalStateException(t.toString()));
            }
            return true;
        }
    }

    private void registerClient(IBinder token) {
        synchronized (lock) {
            if (clientToken != null) {
                try { clientToken.unlinkToDeath(clientDeath, 0); } catch (Throwable ignored) {}
                clientToken = null;
            }
            if (token != null) {
                try {
                    token.linkToDeath(clientDeath, 0);
                    clientToken = token;
                } catch (Throwable ignored) {}
            }
        }
    }

    private int startSession(String selfPkg, String targetPkg, String act,
                             int shortPx, int longPx, int dpi, boolean initLand,
                             int activeFps, int afkFps, boolean perfMode, boolean autoRot,
                             float tapX, float tapY, int tapSec, Surface initialSurface,
                             boolean isolateDisplay, boolean muteInBg) {
        ensureInit();
        if (!initialized || dmgCreate == null) {
            if (initialSurface != null) try { initialSurface.release(); } catch (Throwable ignored) {}
            return -1;
        }
        stopActiveSession(true);

        int w = initLand ? longPx : shortPx;
        int h = initLand ? shortPx : longPx;
        // Always boot the virtual display at the active refresh target so initial app startup is not choked to AFK FPS.
        int fps = activeFps;

        ImageReader bootReader = null;
        final AtomicInteger bootCounter = new AtomicInteger(0);
        Surface attachSurface = (initialSurface != null && initialSurface.isValid()) ? initialSurface : null;
        if (attachSurface == null) {
            try {
                // Aspect-matched bootstrap buffer prevents GPU swapchain glitches while waiting for the viewer Surface.
                int bw = evenClamp(w / 2, 180, 540);
                int bh = evenClamp(h / 2, 180, 540);
                bootReader = ImageReader.newInstance(bw, bh, PixelFormat.RGBA_8888, 2);
                bootReader.setOnImageAvailableListener(r -> {
                    Image img = null;
                    try {
                        img = r.acquireLatestImage();
                        if (img != null) bootCounter.incrementAndGet();
                    } catch (Throwable ignored) {
                    } finally {
                        if (img != null) try { img.close(); } catch (Throwable ignored) {}
                    }
                }, ensureParkingHandler());
                attachSurface = bootReader.getSurface();
            } catch (Throwable ignored) {}
        }

        VirtualDisplay vd = null;
        int acceptedFlags = 0;
        int[] candidates = isolateDisplay ? VD_FLAG_CANDIDATES_ISOLATED : VD_FLAG_CANDIDATES_DEFAULT;
        try {
            Class<?> bCls = Class.forName("android.hardware.display.VirtualDisplayConfig$Builder");
            Constructor<?> ctor = bCls.getConstructor(String.class, int.class, int.class, int.class);
            String label = "AuroraKeep_" + (targetPkg != null ? targetPkg : "session");
            for (int fl : candidates) {
                try {
                    Object b = ctor.newInstance(label, w, h, dpi);
                    bCls.getMethod("setFlags", int.class).invoke(b, fl);
                    if (fps > 0) {
                        try { bCls.getMethod("setRequestedRefreshRate", float.class).invoke(b, (float) fps); }
                        catch (Throwable ignored) {}
                    }
                    if (attachSurface != null) bCls.getMethod("setSurface", Surface.class).invoke(b, attachSurface);
                    Object cfg = bCls.getMethod("build").invoke(b);
                    Object[] args = new Object[dmgCreate.getParameterCount()];
                    args[0] = shellCtx;
                    args[2] = cfg;
                    vd = (VirtualDisplay) dmgCreate.invoke(dmGlobal, args);
                    if (vd != null && vd.getDisplay() != null) {
                        acceptedFlags = fl;
                        break;
                    }
                } catch (Throwable ignored) {}
            }
        } catch (Throwable ignored) {}

        if (vd == null || vd.getDisplay() == null) {
            if (initialSurface != null) try { initialSurface.release(); } catch (Throwable ignored) {}
            if (bootReader != null) try { bootReader.close(); } catch (Throwable ignored) {}
            return -1;
        }

        Display createdDisplay = vd.getDisplay();
        int did = createdDisplay.getDisplayId();
        int groupState = resolveDisplayGroupState(createdDisplay, acceptedFlags);
        boolean isolated = (groupState == 1);
        final boolean wakeBeforeLaunch = (groupState != 0);
        int effectiveFlags = isolated ? acceptedFlags : (acceptedFlags & ~KeepProtocol.VD_FLAG_OWN_DISPLAY_GROUP);
        Session s = new Session(did, vd, effectiveFlags, isolated, targetPkg != null ? targetPkg : "", act != null ? act : "",
                shortPx, longPx, dpi, initLand, activeFps, afkFps, perfMode, autoRot,
                tapX, tapY, tapSec, bootReader == null ? attachSurface : null);
        if (bootReader != null) {
            s.parkingReader = bootReader;
            s.parkingSurface = attachSurface;
        }
        s.muteInBg = muteInBg;
        synchronized (lock) {
            active = s;
            acquireWakeLockLocked(s);
            startWatchdogLocked();
            syncAudioMuteLocked(s, false);
        }
        configureRotationPolicy(did, autoRot);
        // Launch immediately without waiting behind shell policy commands; wake isolated display groups first.
        ioExec.execute(() -> {
            if (wakeBeforeLaunch) wakeIsolatedDisplay(did);
            launchApp(did, targetPkg, act);
        });
        policyExec.execute(() -> applyPolicies(selfPkg, targetPkg, perfMode));
        return did;
    }

    private void writeSnapshot(Parcel reply) {
        Session s;
        int parkedFps = -1;
        synchronized (lock) {
            s = active;
            if (s == null) {
                reply.writeInt(-1);
                return;
            }
            if (s.clientSurface == null) {
                long now = SystemClock.elapsedRealtime();
                long elapsed = now - s.parkedWindowStartMs;
                if (elapsed >= 400L) {
                    s.lastParkedFps = Math.round(s.parkedFrames.getAndSet(0) * 1000f / elapsed);
                    s.parkedWindowStartMs = now;
                }
                parkedFps = s.lastParkedFps;
            }
        }
        int desiredOrient = s.autoRotate ? queryDesiredOrientation(s) : 0;
        reply.writeInt(s.displayId);
        reply.writeString(s.pkg);
        reply.writeInt(s.baseShortPx);
        reply.writeInt(s.baseLongPx);
        reply.writeInt(s.baseDpi);
        reply.writeInt(s.bufW);
        reply.writeInt(s.bufH);
        reply.writeInt(s.landscape ? 1 : 0);
        reply.writeInt(s.autoRotate ? 1 : 0);
        reply.writeInt(s.perfMode ? 1 : 0);
        reply.writeLong(s.startedAtMs);
        reply.writeLong(s.leftViewerAtMs);
        reply.writeInt(s.autoTapRunning ? 1 : 0);
        reply.writeInt(s.autoTapIntervalSec);
        reply.writeFloat(s.tapNormX);
        reply.writeFloat(s.tapNormY);
        reply.writeLong(s.tapCount);
        reply.writeLong(s.nextTapAtMs);
        reply.writeInt(parkedFps);
        reply.writeInt(desiredOrient);
        reply.writeInt(s.vdFlags);
        reply.writeInt(s.displayWakeHeld ? 1 : 0);
    }

    private void rescheduleTapLocked(Session s) {
        cancelTapLocked(s);
        if (!s.autoTapRunning) return;
        final long periodMs = s.autoTapIntervalSec * 1000L;
        s.nextTapAtMs = SystemClock.elapsedRealtime() + periodMs;
        tapFuture = tapExec.scheduleAtFixedRate(() -> dispatchTap(true), periodMs, periodMs, TimeUnit.MILLISECONDS);
    }

    private void cancelTapLocked(Session s) {
        if (s != null) s.nextTapAtMs = 0L;
        if (tapFuture != null) {
            try { tapFuture.cancel(false); } catch (Throwable ignored) {}
            tapFuture = null;
        }
    }

    private void dispatchTap(boolean scheduled) {
        final float cx;
        final float cy;
        synchronized (lock) {
            if (active == null || active.bufW <= 0 || active.bufH <= 0) return;
            if (scheduled && !active.autoTapRunning) return;
            cx = active.tapNormX * active.bufW;
            cy = active.tapNormY * active.bufH;
            if (scheduled) {
                active.tapCount++;
                active.nextTapAtMs = SystemClock.elapsedRealtime() + active.autoTapIntervalSec * 1000L;
            }
        }
        tapExec.execute(() -> {
            long downTime = SystemClock.uptimeMillis();
            MotionEvent down = MotionEvent.obtain(downTime, downTime, MotionEvent.ACTION_DOWN, cx, cy, 0);
            try { injectMotion(down); } finally { down.recycle(); }
            tapExec.schedule(() -> {
                MotionEvent up = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, cx, cy, 0);
                try { injectMotion(up); } finally { up.recycle(); }
            }, 55L, TimeUnit.MILLISECONDS);
        });
    }

    private void startWatchdogLocked() {
        stopWatchdogLocked();
        watchFuture = watchExec.scheduleWithFixedDelay(() -> {
            try {
                Session s;
                synchronized (lock) {
                    s = active;
                    if (s != null) syncAudioMuteLocked(s, true);
                }
                if (s == null) return;
                if (s.isolated) maybeWakeIsolatedDisplay(s);
                int live = queryLiveTask(s.displayId);
                if (live == 1) {
                    s.everSawTask = true;
                    s.emptyPolls = 0;
                } else if (live == 0) {
                    s.emptyPolls++;
                    long now = SystemClock.elapsedRealtime();
                    long age = now - s.startedAtMs;
                    if (s.everSawTask && !s.pkg.isEmpty() && (now - s.lastRecoverAtMs) >= 4500L) {
                        if (moveRunningTaskFromDefault(s.displayId, s.pkg)) {
                            s.lastRecoverAtMs = now;
                            s.emptyPolls = 0;
                            return;
                        }
                        if (s.emptyPolls >= 2 && isProcessAlive(s.pkg)) {
                            s.lastRecoverAtMs = now;
                            ioExec.execute(() -> launchApp(s.displayId, s.pkg, s.act));
                            return;
                        }
                    }
                    if ((s.everSawTask && s.emptyPolls >= 7) || (!s.everSawTask && age >= 25_000L && s.emptyPolls >= 4)) {
                        stopActiveSession(false);
                    }
                }
            } catch (Throwable ignored) {}
        }, 3500L, 1500L, TimeUnit.MILLISECONDS);
    }

    private void stopWatchdogLocked() {
        if (watchFuture != null) {
            try { watchFuture.cancel(false); } catch (Throwable ignored) {}
            watchFuture = null;
        }
    }

    private void stopActiveSession(boolean forceStop) {
        Session s;
        boolean restoreAudio = false;
        synchronized (lock) {
            s = active;
            active = null;
            cancelPendingMuteLocked();
            cancelTapLocked(s);
            stopWatchdogLocked();
            releaseWakeLockLocked();
            if (s != null) {
                restoreAudio = s.audioMuted;
                s.audioMuted = false;
            }
        }
        if (s == null) return;
        if (!s.pkg.isEmpty() && (restoreAudio || MUTED_MARKER.exists())) {
            final String pkgToRestore = s.pkg;
            audioExec.execute(() -> applyAudioAppOps(pkgToRestore, AUDIO_RESET));
        }
        Set<String> toStop = new LinkedHashSet<>();
        if (forceStop) {
            if (!s.pkg.isEmpty()) toStop.add(s.pkg);
            removeTasksOnDisplay(s.displayId, toStop);
        }
        synchronized (s) {
            try { s.vd.setSurface(null); } catch (Throwable ignored) {}
            try { s.vd.release(); } catch (Throwable ignored) {}
            if (s.clientSurface != null) {
                try { s.clientSurface.release(); } catch (Throwable ignored) {}
                s.clientSurface = null;
            }
            releaseParkingLocked(s);
        }
        policyExec.execute(() -> {
            if (s.perfMode) revertPolicies(s.pkg);
            if (forceStop) {
                for (String p : toStop) {
                    if (!PROTECTED_PKGS.contains(p)) {
                        execQuiet(new String[]{"/system/bin/am", "force-stop", "--user", "0", p});
                    }
                }
            }
        });
    }

    private void acquireWakeLockLocked(Session s) {
        releaseWakeLockLocked();
        try {
            PowerManager pm = shellCtx != null ? (PowerManager) shellCtx.getSystemService(Context.POWER_SERVICE) : null;
            if (pm != null) {
                daemonWakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "AuroraKeep::Daemon");
                daemonWakeLock.setReferenceCounted(false);
                daemonWakeLock.acquire();
                if (s != null && s.isolated && s.displayId > 0) {
                    s.displayWakeHeld = acquireDisplayWakeLockLocked(pm, s.displayId);
                }
            }
        } catch (Throwable ignored) {}
    }

    @SuppressWarnings("deprecation")
    private boolean acquireDisplayWakeLockLocked(PowerManager pm, int displayId) {
        if (displayId <= 0) return false;
        final int level = PowerManager.SCREEN_DIM_WAKE_LOCK;
        try {
            Method m = PowerManager.class.getMethod("newWakeLock", int.class, String.class, int.class);
            PowerManager.WakeLock wl = (PowerManager.WakeLock) m.invoke(pm, level, "AuroraKeep::VDisplay", displayId);
            if (wl != null) {
                wl.setReferenceCounted(false);
                wl.acquire();
                displayWakeLock = wl;
                return true;
            }
        } catch (Throwable ignored) {}
        try {
            Object ipm = getSystemInterface("power", "android.os.IPowerManager$Stub");
            if (ipm != null) {
                for (Method m : ipm.getClass().getMethods()) {
                    if (!"acquireWakeLock".equals(m.getName())) continue;
                    Class<?>[] pts = m.getParameterTypes();
                    if (pts.length < 7 || pts.length > 8) continue;
                    if (pts[0] != IBinder.class || pts[1] != int.class || pts[2] != String.class
                            || pts[3] != String.class || pts[4] != WorkSource.class
                            || pts[5] != String.class || pts[6] != int.class) continue;
                    if (pts.length == 8 && pts[7].isPrimitive()) continue;
                    IBinder token = new Binder();
                    Object[] args = new Object[pts.length];
                    args[0] = token;
                    args[1] = level;
                    args[2] = "AuroraKeep::VDisplay";
                    args[3] = "com.android.shell";
                    args[4] = null;
                    args[5] = null;
                    args[6] = displayId;
                    m.invoke(ipm, args);
                    displayWakeToken = token;
                    return true;
                }
            }
        } catch (Throwable ignored) {}
        return false;
    }

    private void releaseWakeLockLocked() {
        if (daemonWakeLock != null) {
            try { if (daemonWakeLock.isHeld()) daemonWakeLock.release(); } catch (Throwable ignored) {}
            daemonWakeLock = null;
        }
        if (displayWakeLock != null) {
            try { if (displayWakeLock.isHeld()) displayWakeLock.release(); } catch (Throwable ignored) {}
            displayWakeLock = null;
        }
        if (displayWakeToken != null) {
            IBinder tok = displayWakeToken;
            displayWakeToken = null;
            try {
                Object ipm = getSystemInterface("power", "android.os.IPowerManager$Stub");
                if (ipm != null) {
                    ipm.getClass().getMethod("releaseWakeLock", IBinder.class, int.class).invoke(ipm, tok, 0);
                }
            } catch (Throwable ignored) {}
        }
    }

    /** Returns 1 if confirmed displayGroupId > 0, 0 if shared default group, or -1 if OWN_DISPLAY_GROUP was accepted but unreadable. */
    private int resolveDisplayGroupState(Display d, int acceptedFlags) {
        if ((acceptedFlags & KeepProtocol.VD_FLAG_OWN_DISPLAY_GROUP) == 0 || d == null) return 0;
        try {
            Class<?> diCls = Class.forName("android.view.DisplayInfo");
            Object di = diCls.getConstructor().newInstance();
            Object ok = Display.class.getMethod("getDisplayInfo", diCls).invoke(d, di);
            if (Boolean.TRUE.equals(ok)) {
                return diCls.getField("displayGroupId").getInt(di) > 0 ? 1 : 0;
            }
        } catch (Throwable ignored) {}
        try {
            if (dmGlobal != null) {
                Object di = dmGlobal.getClass().getMethod("getDisplayInfo", int.class).invoke(dmGlobal, d.getDisplayId());
                if (di != null) {
                    return di.getClass().getField("displayGroupId").getInt(di) > 0 ? 1 : 0;
                }
            }
        } catch (Throwable ignored) {}
        return -1;
    }

    private void maybeWakeIsolatedDisplay(Session s) {
        if (s == null || !s.isolated || s.displayId <= 0) return;
        try {
            Display d = s.vd.getDisplay();
            if (d == null || d.getState() == Display.STATE_ON) return;
        } catch (Throwable ignored) {
            return;
        }
        long now = SystemClock.elapsedRealtime();
        if ((now - s.lastWakeAttemptMs) < 1500L) return;
        s.lastWakeAttemptMs = now;
        final int did = s.displayId;
        policyExec.execute(() -> wakeIsolatedDisplay(did));
    }

    private void wakeIsolatedDisplay(int displayId) {
        if (displayId <= 0) return;
        try {
            Object ipm = getSystemInterface("power", "android.os.IPowerManager$Stub");
            if (ipm != null) {
                for (Method m : ipm.getClass().getMethods()) {
                    if (!"userActivity".equals(m.getName())) continue;
                    Class<?>[] pts = m.getParameterTypes();
                    if (pts.length == 4 && pts[0] == int.class && pts[1] == long.class
                            && pts[2] == int.class && pts[3] == int.class) {
                        m.invoke(ipm, displayId, SystemClock.uptimeMillis(), 0, 0);
                        break;
                    }
                }
            }
        } catch (Throwable ignored) {}
        execQuiet(new String[]{"/system/bin/cmd", "display", "power-on", String.valueOf(displayId)});
    }

    private boolean moveRunningTaskFromDefault(int displayId, String pkg) {
        if (pkg == null || pkg.isEmpty()) return false;
        boolean moved = false;
        try {
            Object atm = getSystemInterface("activity_task", "android.app.IActivityTaskManager$Stub");
            if (atm != null) {
                List<?> infos = (List<?>) atm.getClass().getMethod("getAllRootTaskInfosOnDisplay", int.class).invoke(atm, 0);
                if (infos != null) {
                    Method move = atm.getClass().getMethod("moveRootTaskToDisplay", int.class, int.class);
                    Method remove = atm.getClass().getMethod("removeTask", int.class);
                    for (Object info : infos) {
                        ComponentName top = null, base = null;
                        try { top = (ComponentName) info.getClass().getField("topActivity").get(info); } catch (Throwable ignored) {}
                        try { base = (ComponentName) info.getClass().getField("baseActivity").get(info); } catch (Throwable ignored) {}
                        boolean match = (top != null && pkg.equals(top.getPackageName()))
                                || (base != null && pkg.equals(base.getPackageName()));
                        if (!match) continue;
                        int taskId = info.getClass().getField("taskId").getInt(info);
                        boolean running = false;
                        try { running = info.getClass().getField("isRunning").getBoolean(info); } catch (Throwable ignored) {}
                        if (running && !moved) {
                            move.invoke(atm, taskId, displayId);
                            moved = true;
                        } else {
                            try { remove.invoke(atm, taskId); } catch (Throwable ignored) {}
                        }
                    }
                }
            }
        } catch (Throwable ignored) {}
        return moved;
    }

    private void launchApp(int displayId, String pkg, String act) {
        if (pkg == null || pkg.isEmpty() || act == null || act.isEmpty()) return;
        if (moveRunningTaskFromDefault(displayId, pkg)) {
            // Ensure a task migrated from display 0 resumes and draws immediately on the virtual display.
            execQuiet(new String[]{
                    "/system/bin/am", "start",
                    "--user", "0",
                    "--display", String.valueOf(displayId),
                    "-f", "0x10020000",
                    "-n", pkg + "/" + act
            });
            return;
        }

        // FLAG_ACTIVITY_NEW_TASK | FLAG_ACTIVITY_RESET_TASK_IF_NEEDED | FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS | FLAG_ACTIVITY_NO_ANIMATION
        execQuiet(new String[]{
                "/system/bin/am", "start",
                "--user", "0",
                "--display", String.valueOf(displayId),
                "--windowingMode", "1",
                "-a", "android.intent.action.MAIN",
                "-c", "android.intent.category.LAUNCHER",
                "-f", "0x10A10000",
                "-n", pkg + "/" + act
        });
    }

    private static boolean isProcessAlive(String pkg) {
        if (!isSafePkg(pkg)) return false;
        Process proc = null;
        try {
            proc = Runtime.getRuntime().exec(new String[]{"/system/bin/pidof", pkg});
            byte[] buf = new byte[32];
            int n = proc.getInputStream().read(buf);
            proc.waitFor();
            return n > 0 && new String(buf, 0, n).trim().length() > 0;
        } catch (Throwable t) {
            return false;
        } finally {
            if (proc != null) try { proc.destroy(); } catch (Throwable ignored) {}
        }
    }

    private static boolean isSafePkg(String p) {
        if (p == null || p.isEmpty() || p.length() > 160) return false;
        for (int i = 0; i < p.length(); i++) {
            char c = p.charAt(i);
            boolean ok = (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')
                    || (c >= '0' && c <= '9') || c == '.' || c == '_';
            if (!ok) return false;
        }
        return true;
    }

    private void configureRotationPolicy(int displayId, boolean autoRotate) {
        try {
            Object iwm = getSystemInterface("window", "android.view.IWindowManager$Stub");
            if (iwm == null) return;
            try { iwm.getClass().getMethod("setIgnoreOrientationRequest", int.class, boolean.class).invoke(iwm, displayId, !autoRotate); }
            catch (Throwable ignored) {}
            try { iwm.getClass().getMethod("setFixedToUserRotation", int.class, int.class).invoke(iwm, displayId, autoRotate ? 0 : 2); }
            catch (Throwable ignored) {}
            if (autoRotate) {
                try { iwm.getClass().getMethod("thawDisplayRotation", int.class, String.class).invoke(iwm, displayId, "AuroraKeep"); }
                catch (Throwable t) {
                    try { iwm.getClass().getMethod("thawDisplayRotation", int.class).invoke(iwm, displayId); } catch (Throwable ignored) {}
                }
            } else {
                try { iwm.getClass().getMethod("freezeDisplayRotation", int.class, int.class, String.class).invoke(iwm, displayId, Surface.ROTATION_0, "AuroraKeep"); }
                catch (Throwable t) {
                    try { iwm.getClass().getMethod("freezeDisplayRotation", int.class, int.class).invoke(iwm, displayId, Surface.ROTATION_0); } catch (Throwable ignored) {}
                }
            }
        } catch (Throwable ignored) {}
    }

    private void applyPolicies(String selfPkg, String targetPkg, boolean perfMode) {
        StringBuilder sb = new StringBuilder();
        for (String p : new String[]{selfPkg, targetPkg, "moe.shizuku.privileged.api"}) {
            if (!isSafePkg(p)) continue;
            sb.append("dumpsys deviceidle whitelist +").append(p).append(" >/dev/null 2>&1; ");
            sb.append("cmd appops set --user 0 ").append(p).append(" RUN_IN_BACKGROUND allow >/dev/null 2>&1; ");
            sb.append("cmd appops set --user 0 ").append(p).append(" RUN_ANY_IN_BACKGROUND allow >/dev/null 2>&1; ");
            sb.append("am set-standby-bucket --user 0 ").append(p).append(" active >/dev/null 2>&1; ");
            sb.append("cmd app_hibernation set-state --user 0 ").append(p).append(" false >/dev/null 2>&1; ");
        }
        if (perfMode) {
            if (isSafePkg(targetPkg)) {
                sb.append("cmd game mode performance ").append(targetPkg).append(" >/dev/null 2>&1; ");
            }
            sb.append("cmd power set-fixed-performance-mode-enabled true >/dev/null 2>&1; ");
        }
        if (sb.length() > 0) {
            execQuiet(new String[]{"/system/bin/sh", "-c", sb.toString()});
        }
    }

    private void revertPolicies(String targetPkg) {
        execQuiet(new String[]{"/system/bin/cmd", "power", "set-fixed-performance-mode-enabled", "false"});
        if (targetPkg != null && !targetPkg.isEmpty()) {
            execQuiet(new String[]{"/system/bin/cmd", "game", "mode", "standard", targetPkg});
        }
    }

    private void injectMotion(MotionEvent ev) {
        Session s;
        synchronized (lock) { s = active; }
        if (s == null || !initialized || imInject == null || setDisplayIdMethod == null) return;
        MotionEvent toSend = ev;
        try {
            if (ev.getActionMasked() == MotionEvent.ACTION_DOWN) {
                s.rotation = s.vd.getDisplay().getRotation();
            }
            int rot = s.rotation;
            if (rot != Surface.ROTATION_0 && s.bufW > 0 && s.bufH > 0) {
                toSend = rotateMotion(ev, rot, s.bufW, s.bufH);
            }
            toSend.setSource(InputDevice.SOURCE_TOUCHSCREEN);
            setDisplayIdMethod.invoke(toSend, s.displayId);
            imInject.invoke(imGlobal, toSend, 0);
        } catch (Throwable ignored) {
        } finally {
            if (toSend != ev) toSend.recycle();
        }
    }

    private void injectKey(int keyCode) {
        Session s;
        synchronized (lock) { s = active; }
        if (s == null || !initialized || imInject == null || setDisplayIdMethod == null) return;
        try {
            long t = SystemClock.uptimeMillis();
            KeyEvent down = new KeyEvent(t, t, KeyEvent.ACTION_DOWN, keyCode, 0, 0, -1, 0, KeyEvent.FLAG_FROM_SYSTEM, InputDevice.SOURCE_KEYBOARD);
            setDisplayIdMethod.invoke(down, s.displayId);
            imInject.invoke(imGlobal, down, 0);
            KeyEvent up = new KeyEvent(t, t + 24, KeyEvent.ACTION_UP, keyCode, 0, 0, -1, 0, KeyEvent.FLAG_FROM_SYSTEM, InputDevice.SOURCE_KEYBOARD);
            setDisplayIdMethod.invoke(up, s.displayId);
            imInject.invoke(imGlobal, up, 0);
        } catch (Throwable ignored) {}
    }

    private int queryLiveTask(int displayId) {
        try {
            Object atm = getSystemInterface("activity_task", "android.app.IActivityTaskManager$Stub");
            if (atm == null) return -1;
            List<?> infos = (List<?>) atm.getClass().getMethod("getAllRootTaskInfosOnDisplay", int.class).invoke(atm, displayId);
            if (infos == null) return -1;
            for (Object info : infos) {
                try { if (!info.getClass().getField("isRunning").getBoolean(info)) continue; }
                catch (NoSuchFieldException ignored) {}
                try { if (info.getClass().getField("topActivity").get(info) != null) return 1; }
                catch (NoSuchFieldException ignored) { return 1; }
            }
            return 0;
        } catch (Throwable t) {
            return -1;
        }
    }

    private int queryDesiredOrientation(Session s) {
        try {
            int rot = s.vd.getDisplay().getRotation();
            if (rot == Surface.ROTATION_90 || rot == Surface.ROTATION_270) {
                return (s.bufW <= s.bufH) ? 2 : 1;
            }
        } catch (Throwable ignored) {}
        try {
            Object atm = getSystemInterface("activity_task", "android.app.IActivityTaskManager$Stub");
            if (atm == null) return 0;
            List<?> infos = (List<?>) atm.getClass().getMethod("getAllRootTaskInfosOnDisplay", int.class).invoke(atm, s.displayId);
            if (infos == null) return 0;
            for (Object info : infos) {
                try { if (!info.getClass().getField("isRunning").getBoolean(info)) continue; }
                catch (NoSuchFieldException ignored) {}
                ActivityInfo ai = (ActivityInfo) info.getClass().getField("topActivityInfo").get(info);
                if (ai == null) continue;
                switch (ai.screenOrientation) {
                    case ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE:
                    case ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE:
                    case ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE:
                    case ActivityInfo.SCREEN_ORIENTATION_USER_LANDSCAPE:
                        return 2;
                    case ActivityInfo.SCREEN_ORIENTATION_PORTRAIT:
                    case ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT:
                    case ActivityInfo.SCREEN_ORIENTATION_REVERSE_PORTRAIT:
                    case ActivityInfo.SCREEN_ORIENTATION_USER_PORTRAIT:
                        return 1;
                }
            }
        } catch (Throwable ignored) {}
        return 0;
    }

    private void removeTasksOnDisplay(int displayId, Set<String> outPkgs) {
        try {
            Object atm = getSystemInterface("activity_task", "android.app.IActivityTaskManager$Stub");
            if (atm == null) return;
            List<?> infos = (List<?>) atm.getClass().getMethod("getAllRootTaskInfosOnDisplay", int.class).invoke(atm, displayId);
            if (infos == null) return;
            Method rm = atm.getClass().getMethod("removeTask", int.class);
            for (Object info : infos) {
                try {
                    ComponentName cn = (ComponentName) info.getClass().getField("topActivity").get(info);
                    if (cn != null && cn.getPackageName() != null) outPkgs.add(cn.getPackageName());
                } catch (Throwable ignored) {}
                try { rm.invoke(atm, info.getClass().getField("taskId").getInt(info)); } catch (Throwable ignored) {}
            }
        } catch (Throwable ignored) {}
    }

    private static Object getSystemInterface(String service, String stubName) throws Exception {
        IBinder b = (IBinder) Class.forName("android.os.ServiceManager").getMethod("getService", String.class).invoke(null, service);
        return b == null ? null : Class.forName(stubName).getMethod("asInterface", IBinder.class).invoke(null, b);
    }

    private static MotionEvent rotateMotion(MotionEvent src, int rot, int bw, int bh) {
        int n = src.getPointerCount();
        MotionEvent.PointerProperties[] props = new MotionEvent.PointerProperties[n];
        MotionEvent.PointerCoords[] coords = new MotionEvent.PointerCoords[n];
        for (int i = 0; i < n; i++) {
            props[i] = new MotionEvent.PointerProperties();
            coords[i] = new MotionEvent.PointerCoords();
            src.getPointerProperties(i, props[i]);
            src.getPointerCoords(i, coords[i]);
            float x = coords[i].x, y = coords[i].y;
            if (rot == Surface.ROTATION_90) { coords[i].x = y; coords[i].y = bw - x; }
            else if (rot == Surface.ROTATION_180) { coords[i].x = bw - x; coords[i].y = bh - y; }
            else if (rot == Surface.ROTATION_270) { coords[i].x = bh - y; coords[i].y = x; }
        }
        return MotionEvent.obtain(src.getDownTime(), src.getEventTime(), src.getAction(),
                n, props, coords, src.getMetaState(), src.getButtonState(),
                1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0);
    }

    private void cancelPendingMuteLocked() {
        if (pendingMuteFuture != null) {
            try { pendingMuteFuture.cancel(false); } catch (Throwable ignored) {}
            pendingMuteFuture = null;
        }
    }

    private void syncAudioMuteLocked(Session s, boolean immediate) {
        if (s == null || !isSafePkg(s.pkg) || PROTECTED_PKGS.contains(s.pkg)) return;
        boolean screenOn = isMainScreenOn();
        boolean wantMute = s.muteInBg && (s.clientSurface == null || !screenOn);
        cancelPendingMuteLocked();
        if (wantMute == s.audioMuted) return;
        if (!wantMute || immediate || !screenOn) {
            s.audioMuted = wantMute;
            final String pkg = s.pkg;
            final int mode = wantMute ? AUDIO_MUTE : AUDIO_ALLOW;
            audioExec.execute(() -> applyAudioAppOps(pkg, mode));
        } else {
            // Brief grace window avoids an audible dip when switching between Home preview and fullscreen viewer.
            final Session target = s;
            pendingMuteFuture = audioExec.schedule(() -> {
                String pkgToMute = null;
                synchronized (lock) {
                    pendingMuteFuture = null;
                    if (active == target && target.muteInBg
                            && (target.clientSurface == null || !isMainScreenOn())
                            && !target.audioMuted) {
                        target.audioMuted = true;
                        pkgToMute = target.pkg;
                    }
                }
                if (pkgToMute != null) {
                    applyAudioAppOps(pkgToMute, AUDIO_MUTE);
                }
            }, MUTE_HANDOFF_DELAY_MS, TimeUnit.MILLISECONDS);
        }
    }

    private boolean isMainScreenOn() {
        if (shellCtx == null) return true;
        try {
            PowerManager pm = (PowerManager) shellCtx.getSystemService(Context.POWER_SERVICE);
            if (pm != null && !pm.isInteractive()) return false;
        } catch (Throwable ignored) {}
        try {
            DisplayManager dm = (DisplayManager) shellCtx.getSystemService(Context.DISPLAY_SERVICE);
            Display d0 = dm != null ? dm.getDisplay(Display.DEFAULT_DISPLAY) : null;
            if (d0 != null) {
                int st = d0.getState();
                if (st != Display.STATE_ON && st != Display.STATE_UNKNOWN) return false;
            }
        } catch (Throwable ignored) {}
        return true;
    }

    private static void applyAudioAppOps(String pkg, int mode) {
        if (!isSafePkg(pkg) || PROTECTED_PKGS.contains(pkg)) return;
        if (mode == AUDIO_MUTE) {
            writeMutedMarker(pkg);
            execQuiet(new String[]{
                    "/system/bin/sh", "-c",
                    "cmd appops set --user 0 " + pkg + " PLAY_AUDIO ignore >/dev/null 2>&1; "
                            + "cmd appops set --user 0 " + pkg + " TAKE_AUDIO_FOCUS ignore >/dev/null 2>&1"
            });
        } else {
            String playMode = (mode == AUDIO_ALLOW) ? "allow" : "default";
            execQuiet(new String[]{
                    "/system/bin/sh", "-c",
                    "cmd appops set --user 0 " + pkg + " PLAY_AUDIO " + playMode + " >/dev/null 2>&1; "
                            + "cmd appops set --user 0 " + pkg + " TAKE_AUDIO_FOCUS default >/dev/null 2>&1"
            });
            clearMutedMarker(pkg);
        }
    }

    private static void recoverStaleMutedPkg() {
        if (!MUTED_MARKER.isFile()) return;
        try (FileInputStream in = new FileInputStream(MUTED_MARKER)) {
            byte[] buf = new byte[192];
            int n = in.read(buf);
            String pkg = n > 0 ? new String(buf, 0, n, StandardCharsets.UTF_8).trim() : "";
            if (isSafePkg(pkg) && !PROTECTED_PKGS.contains(pkg)) {
                applyAudioAppOps(pkg, AUDIO_RESET);
            } else {
                try { MUTED_MARKER.delete(); } catch (Throwable ignored) {}
            }
        } catch (Throwable ignored) {}
    }

    private static void writeMutedMarker(String pkg) {
        try (FileOutputStream out = new FileOutputStream(MUTED_MARKER, false)) {
            out.write(pkg.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable ignored) {}
    }

    private static void clearMutedMarker(String pkg) {
        if (!MUTED_MARKER.isFile()) return;
        try {
            byte[] buf = new byte[192];
            int n;
            try (FileInputStream in = new FileInputStream(MUTED_MARKER)) {
                n = in.read(buf);
            }
            String cur = n > 0 ? new String(buf, 0, n, StandardCharsets.UTF_8).trim() : "";
            if (cur.isEmpty() || cur.equals(pkg)) {
                MUTED_MARKER.delete();
            }
        } catch (Throwable ignored) {}
    }

    private static void execQuiet(String[] cmd) {
        try { Runtime.getRuntime().exec(cmd).waitFor(); } catch (Throwable ignored) {}
    }

    private static int clamp(int v, int lo, int hi) { return Math.max(lo, Math.min(hi, v)); }
    private static float clampF(float v, float lo, float hi) { return Math.max(lo, Math.min(hi, v)); }
    private static int evenClamp(int v, int lo, int hi) { return clamp(v, lo, hi) & ~1; }
}

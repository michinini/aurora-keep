package com.local.aurorakeep;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.ComponentName;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.pm.ServiceInfo;
import android.net.wifi.WifiManager;
import android.os.Binder;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.util.DisplayMetrics;
import android.view.MotionEvent;
import android.view.Surface;
import android.view.WindowManager;
import android.widget.Toast;
import java.util.Locale;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import rikka.shizuku.Shizuku;

/**
 * App-side controller bound to the persistent Shizuku daemon (KeepUserService, daemon=true).
 * Swiping Aurora Keep out of Recents detaches the surface and unbinds WITHOUT stopping the daemon,
 * so reopening the app seamlessly reconnects to the live background session.
 */
public final class KeepService extends Service {
    public static final String ACTION_START_APP  = "com.local.aurorakeep.action.START_APP";
    public static final String ACTION_SYNC       = "com.local.aurorakeep.action.SYNC";
    public static final String ACTION_STOP       = "com.local.aurorakeep.action.STOP";
    public static final String ACTION_PREFS      = "com.local.aurorakeep.action.PREFS";
    public static final String EXTRA_PKG         = "pkg";
    public static final String EXTRA_OPEN_VIEWER = "open_viewer";
    public static final String BROADCAST_STATE   = "com.local.aurorakeep.action.STATE";
    public static final String BROADCAST_STATS   = "com.local.aurorakeep.action.STATS";

    public static final long CURTAIN_DELAY_MS = 30_000L;
    private static final long SHIZUKU_BIND_TIMEOUT_MS = 14_000L;
    private static final String CHANNEL_ID = "aurora_keep_session";
    private static final int NOTIF_ID = 4101;
    private static final long ORIENT_COOLDOWN_MS = 1800L;

    private static volatile KeepService instance;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final IBinder clientToken = new Binder();
    private Prefs prefs;
    private Shizuku.UserServiceArgs serviceArgs;
    private volatile KeepProtocol.Client agent;
    private boolean binding = false;
    private boolean inForeground = false;
    private final Runnable bindTimeout = () -> {
        if (!binding || (agent != null && agent.isAlive())) return;
        binding = false;
        failLaunch("Shizuku daemon timed out. Restart Shizuku and try again.");
    };

    private PowerManager.WakeLock cpuLock;
    private WifiManager.WifiLock wifiLock;
    private ScheduledExecutorService syncExec;

    private volatile KeepProtocol.Snapshot snap;
    private volatile String activeLabel;
    private volatile String pendingPkg;
    private volatile boolean pendingStop = false;
    private volatile boolean explicitStop = false;
    private static final int OWNER_NONE = 0;
    private static final int OWNER_HOME = 1;
    private static final int OWNER_FULLSCREEN = 2;
    private volatile int surfaceOwner = OWNER_NONE;
    private volatile boolean mainForeground = false;
    private volatile boolean viewerAttached = false;
    private volatile boolean curtainPending = false;
    private volatile long lastOrientFlipMs = 0L;
    private Surface waitingSurface;
    private Surface lastPushedSurface;
    private DynamicIslandController island;

    private final ServiceConnection conn = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder binder) {
            main.removeCallbacks(bindTimeout);
            binding = false;
            KeepProtocol.Client c = new KeepProtocol.Client(binder);
            c.registerClient(clientToken);
            agent = c;
            if (pendingStop) {
                pendingStop = false;
                stopSessionExplicit(true);
                return;
            }
            String toStart = pendingPkg;
            pendingPkg = null;
            if (toStart != null) {
                runOnSync(() -> startPackageInternal(toStart));
                return;
            }
            pullSnapshotNow();
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            main.removeCallbacks(bindTimeout);
            binding = false;
            agent = null;
            snap = null;
            activeLabel = null;
            stopForegroundSafely();
            main.post(KeepService.this::syncDynamicIsland);
            notifyState();
        }
    };

    private final Shizuku.OnBinderReceivedListener binderRx = this::ensureAgentBound;
    private final Shizuku.OnBinderDeadListener binderDead = () -> main.post(() -> {
        main.removeCallbacks(bindTimeout);
        binding = false;
        agent = null;
        clearLocalState();
        stopForegroundSafely();
        notifyState();
    });

    public static KeepService get() { return instance; }
    public static boolean isAgentConnected() {
        KeepService s = instance;
        return s != null && s.agent != null && s.agent.isAlive();
    }
    public static boolean hasActiveSession() {
        KeepService s = instance;
        return s != null && (s.snap != null || s.pendingPkg != null);
    }
    public static KeepProtocol.Snapshot getSnapshot() {
        KeepService s = instance;
        return s != null ? s.snap : null;
    }
    public static String getActivePackage() {
        KeepService s = instance;
        if (s == null) return null;
        KeepProtocol.Snapshot sn = s.snap;
        return sn != null ? sn.pkg : s.pendingPkg;
    }
    public static String getActiveLabel() {
        KeepService s = instance;
        return s != null ? s.activeLabel : null;
    }
    public static long getElapsedMs() {
        KeepProtocol.Snapshot sn = getSnapshot();
        return (sn != null && sn.startedAtMs > 0L) ? Math.max(0L, SystemClock.elapsedRealtime() - sn.startedAtMs) : 0L;
    }

    public static String formatDuration(long ms) {
        long sec = Math.max(0L, ms / 1000L);
        long h = sec / 3600L;
        long m = (sec % 3600L) / 60L;
        long s = sec % 60L;
        return h > 0 ? String.format(Locale.US, "%d:%02d:%02d", h, m, s)
                     : String.format(Locale.US, "%02d:%02d", m, s);
    }

    public static String formatInterval(int sec) {
        if (sec < 60) return sec + " s";
        int m = sec / 60;
        int r = sec % 60;
        return r == 0 ? (m + " m") : (m + "m " + r + "s");
    }

    public boolean isCurtainPending() { return curtainPending; }

    @Override
    public void onCreate() {
        super.onCreate();
        instance = this;
        prefs = new Prefs(this);
        // daemon(true) keeps KeepUserService (and the VirtualDisplay + auto-tap timer) running
        // inside Shizuku even when Aurora Keep is dismissed from Android Recents.
        serviceArgs = new Shizuku.UserServiceArgs(new ComponentName(getPackageName(), KeepUserService.class.getName()))
                .daemon(true)
                .processNameSuffix("keepd")
                .debuggable(false)
                .version(7);
        createChannel();
        UpdateCheckJob.schedule(this);
        island = new DynamicIslandController(this, new DynamicIslandController.Callbacks() {
            @Override public void onOpenSession() { launchViewer(); }
            @Override public void onStopSession() { stopSessionExplicit(true); }
        });
        Shizuku.addBinderReceivedListenerSticky(binderRx);
        Shizuku.addBinderDeadListener(binderDead);
        startSyncLoop();
        ensureAgentBound();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent != null ? intent.getAction() : null;
        if (ACTION_STOP.equals(action)) {
            if (agent != null && agent.isAlive()) {
                stopSessionExplicit(true);
            } else {
                pendingStop = true;
                pendingPkg = null;
                ensureAgentBound();
                if (!binding) {
                    clearLocalState();
                    stopForegroundSafely();
                    stopSelf();
                }
            }
            return START_NOT_STICKY;
        }
        if (ACTION_PREFS.equals(action)) {
            KeepProtocol.Client ag = agent;
            if (ag != null && ag.isAlive() && snap != null) {
                ag.setAutoRotate(prefs.isAutoRotate());
                ag.setMuteBg(prefs.isMuteBg());
                pullSnapshotNow();
            }
            main.post(KeepService.this::syncDynamicIsland);
            return START_NOT_STICKY;
        }
        if (ACTION_SYNC.equals(action)) {
            if (agent != null && agent.isAlive()) {
                pullSnapshotNow();
            } else {
                ensureAgentBound();
            }
            return START_NOT_STICKY;
        }
        if (ACTION_START_APP.equals(action)) {
            String pkg = intent.getStringExtra(EXTRA_PKG);
            boolean openViewer = intent.getBooleanExtra(EXTRA_OPEN_VIEWER, true);
            if (pkg != null && !pkg.isEmpty()) {
                explicitStop = false;
                pendingStop = false;
                activeLabel = resolveLabel(pkg);
                ensureForeground();
                KeepProtocol.Snapshot cur = snap;
                if (cur != null && pkg.equals(cur.pkg)) {
                    if (openViewer) launchViewer();
                    return START_NOT_STICKY;
                }
                pendingPkg = pkg;
                notifyState();
                if (openViewer) launchViewer();
                if (agent != null && agent.isAlive()) {
                    final String launchPkg = pkg;
                    runOnSync(() -> {
                        pendingPkg = null;
                        startPackageInternal(launchPkg);
                    });
                } else {
                    ensureAgentBound();
                    verifyShizukuReady();
                }
                return START_NOT_STICKY;
            }
        }
        return START_NOT_STICKY;
    }

    @Override
    public void onTaskRemoved(Intent rootIntent) {
        // Park the display onto the daemon's draining ImageReader without terminating the running app.
        parkAnySurface();
        super.onTaskRemoved(rootIntent);
    }

    @Override
    public void onDestroy() {
        stopSyncLoop();
        if (island != null) island.hide();
        releaseWakeLocks();
        Shizuku.removeBinderReceivedListener(binderRx);
        Shizuku.removeBinderDeadListener(binderDead);
        if (!explicitStop) {
            parkAnySurface();
        }
        if (agent != null || binding) {
            // Only remove the Shizuku daemon process when the user explicitly stopped the session.
            try { Shizuku.unbindUserService(serviceArgs, conn, explicitStop); } catch (Throwable ignored) {}
        }
        agent = null;
        binding = false;
        instance = null;
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }

    private void ensureAgentBound() {
        if (binding || (agent != null && agent.isAlive())) return;
        try {
            if (Shizuku.pingBinder() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) {
                binding = true;
                Shizuku.bindUserService(serviceArgs, conn);
                main.removeCallbacks(bindTimeout);
                main.postDelayed(bindTimeout, SHIZUKU_BIND_TIMEOUT_MS);
            }
        } catch (Throwable ignored) {
            main.removeCallbacks(bindTimeout);
            binding = false;
        }
    }

    private void verifyShizukuReady() {
        try {
            if (!Shizuku.pingBinder()) {
                failLaunch("Start Shizuku first.");
            } else if (Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
                failLaunch("Grant Shizuku access in Aurora Keep.");
            }
        } catch (Throwable t) {
            failLaunch("Could not reach Shizuku.");
        }
    }

    private void failLaunch(String msg) {
        main.post(() -> {
            Toast.makeText(this, msg, Toast.LENGTH_LONG).show();
            pendingPkg = null;
            if (snap == null) {
                activeLabel = null;
                stopForegroundSafely();
                stopSelf();
            }
            notifyState();
        });
    }

    public int[] getPlannedDisplaySize() {
        return computeScaledDisplay();
    }

    private int[] computeScaledDisplay() {
        WindowManager wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        DisplayMetrics dm = new DisplayMetrics();
        if (wm != null) wm.getDefaultDisplay().getRealMetrics(dm);
        else dm = getResources().getDisplayMetrics();
        int physShort = Math.min(dm.widthPixels, dm.heightPixels);
        int physLong = Math.max(dm.widthPixels, dm.heightPixels);
        int physDpi = dm.densityDpi > 0 ? dm.densityDpi : 320;
        float scale = prefs.getScalePct() / 100f;
        int shortPx = Math.max(280, Math.round(physShort * scale)) & ~1;
        int longPx = Math.max(480, Math.round(physLong * scale)) & ~1;
        int dpi = Math.max(110, Math.min(480, Math.round(physDpi * scale)));
        return new int[]{shortPx, longPx, dpi};
    }

    private void startPackageInternal(String pkg) {
        KeepProtocol.Client ag = agent;
        if (ag == null || !ag.isAlive()) {
            failLaunch("Shizuku service disconnected.");
            return;
        }
        PackageManager pm = getPackageManager();
        Intent launch = pm.getLaunchIntentForPackage(pkg);
        if (launch == null || launch.getComponent() == null) {
            ResolveInfo ri = pm.resolveActivity(
                    new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(pkg), 0);
            if (ri == null) {
                failLaunch("No launch activity found for this app.");
                return;
            }
            launch = new Intent().setClassName(pkg, ri.activityInfo.name);
        }
        boolean initLand = false;
        try {
            int so = pm.getActivityInfo(launch.getComponent(), 0).screenOrientation;
            initLand = (so == ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                    || so == ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                    || so == ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE
                    || so == ActivityInfo.SCREEN_ORIENTATION_USER_LANDSCAPE);
        } catch (Throwable ignored) {}

        int[] m = computeScaledDisplay();
        final Surface initialSurface;
        synchronized (this) {
            initialSurface = (viewerAttached && waitingSurface != null && waitingSurface.isValid() && !curtainPending)
                    ? waitingSurface : null;
        }
        int did = ag.startSession(
                getPackageName(), pkg, launch.getComponent().getClassName(),
                m[0], m[1], m[2], initLand,
                prefs.getActiveFps(), prefs.getAfkFps(),
                prefs.isPerfMode(), prefs.isAutoRotate(),
                prefs.getTapNormX(), prefs.getTapNormY(), prefs.getTapIntervalSec(),
                initialSurface, prefs.isIsolateDisplay(), prefs.isMuteBg());
        if (did <= 0) {
            failLaunch("Could not start virtual display. Check Shizuku.");
            return;
        }
        activeLabel = resolveLabel(pkg);
        curtainPending = false;
        lastOrientFlipMs = SystemClock.elapsedRealtime();
        synchronized (this) {
            lastPushedSurface = initialSurface;
            if (viewerAttached && waitingSurface != null && waitingSurface.isValid()
                    && waitingSurface != lastPushedSurface) {
                ag.setSurface(waitingSurface, prefs.getActiveFps(), false);
                lastPushedSurface = waitingSurface;
            }
        }
        acquireWakeLocks();
        // Pull first snapshot synchronously on the worker thread so the viewer gets dimensions with zero wait.
        pollDaemonOnce();
    }

    public boolean evaluateResumeCurtain() {
        KeepProtocol.Snapshot sn = snap;
        if (sn == null) {
            curtainPending = false;
            return false;
        }
        if (curtainPending) return true;
        if (sn.leftViewerAtMs > 0L && (SystemClock.elapsedRealtime() - sn.leftViewerAtMs) >= CURTAIN_DELAY_MS) {
            curtainPending = true;
            return true;
        }
        return false;
    }

    public boolean isFullscreenActive() { return surfaceOwner == OWNER_FULLSCREEN; }

    public void setMainForeground(boolean fg) {
        mainForeground = fg;
        if (!fg && island != null) island.resetDismissal();
        main.post(this::syncDynamicIsland);
    }

    private void syncDynamicIsland() {
        DynamicIslandController ctrl = island;
        if (ctrl == null) return;
        KeepProtocol.Snapshot sn = snap;
        boolean inApp = mainForeground || surfaceOwner != OWNER_NONE;
        boolean show = (sn != null || pendingPkg != null) && !inApp;
        String pkg = sn != null ? sn.pkg : pendingPkg;
        int fps = sn != null ? sn.parkedFps : -1;
        boolean tap = sn != null && sn.autoTapRunning;
        ctrl.sync(prefs.isDynamicPill(), show, pkg, activeLabel, getElapsedMs(), fps, tap);
    }

    public synchronized void attachHomeSurface(Surface surface) {
        if (surfaceOwner == OWNER_FULLSCREEN || surface == null || !surface.isValid()) return;
        surfaceOwner = OWNER_HOME;
        viewerAttached = true;
        waitingSurface = surface;
        curtainPending = false;
        main.post(this::syncDynamicIsland);
        KeepProtocol.Client ag = agent;
        if (snap != null && ag != null && ag.isAlive() && surface != lastPushedSurface) {
            ag.setSurface(surface, prefs.getActiveFps(), false);
            lastPushedSurface = surface;
            pullSnapshotNow();
        }
    }

    public synchronized void detachHomeSurface(boolean markLeftNow) {
        if (surfaceOwner != OWNER_HOME) return;
        surfaceOwner = OWNER_NONE;
        viewerAttached = false;
        waitingSurface = null;
        lastPushedSurface = null;
        KeepProtocol.Client ag = agent;
        if (snap != null && ag != null && ag.isAlive()) {
            ag.setSurface(null, prefs.getAfkFps(), markLeftNow);
            pullSnapshotNow();
        }
        if (markLeftNow && island != null) island.resetDismissal();
        main.post(this::syncDynamicIsland);
    }

    /** Returns true only when the surface was pushed to an active daemon session. */
    public synchronized boolean attachViewerSurface(Surface surface, boolean allowImmediate) {
        surfaceOwner = OWNER_FULLSCREEN;
        waitingSurface = surface;
        viewerAttached = (surface != null && surface.isValid());
        main.post(this::syncDynamicIsland);
        if (!viewerAttached) return false;
        if (allowImmediate) {
            curtainPending = false;
            KeepProtocol.Client ag = agent;
            if (snap != null && ag != null && ag.isAlive()) {
                if (surface == lastPushedSurface) return true;
                ag.setSurface(surface, prefs.getActiveFps(), false);
                lastPushedSurface = surface;
                pullSnapshotNow();
                return true;
            }
        }
        return false;
    }

    public synchronized void revealFromCurtain(Surface surface) {
        curtainPending = false;
        surfaceOwner = OWNER_FULLSCREEN;
        if (surface != null && surface.isValid()) {
            waitingSurface = surface;
            viewerAttached = true;
            KeepProtocol.Client ag = agent;
            if (snap != null && ag != null && ag.isAlive()) {
                ag.setSurface(surface, prefs.getActiveFps(), false);
                lastPushedSurface = surface;
            }
        }
        pullSnapshotNow();
    }

    public synchronized void releaseFullscreenForHome() {
        if (surfaceOwner == OWNER_FULLSCREEN) {
            surfaceOwner = OWNER_NONE;
        }
        viewerAttached = false;
        waitingSurface = null;
        lastPushedSurface = null;
        curtainPending = false;
        KeepProtocol.Client ag = agent;
        if (snap != null && ag != null && ag.isAlive()) {
            ag.setSurface(null, prefs.getActiveFps(), false);
            pullSnapshotNow();
        }
    }

    public synchronized void parkViewerToBackground() {
        if (surfaceOwner != OWNER_FULLSCREEN) return;
        surfaceOwner = OWNER_NONE;
        viewerAttached = false;
        waitingSurface = null;
        lastPushedSurface = null;
        KeepProtocol.Client ag = agent;
        if (snap != null && ag != null && ag.isAlive()) {
            ag.setSurface(null, prefs.getAfkFps(), true);
            pullSnapshotNow();
        }
        if (island != null) island.resetDismissal();
        main.post(this::syncDynamicIsland);
    }

    public synchronized void parkAnySurface() {
        surfaceOwner = OWNER_NONE;
        viewerAttached = false;
        waitingSurface = null;
        lastPushedSurface = null;
        KeepProtocol.Client ag = agent;
        if (snap != null && ag != null && ag.isAlive()) {
            ag.setSurface(null, prefs.getAfkFps(), true);
        }
    }

    public void toggleManualRotation() {
        KeepProtocol.Snapshot sn = snap;
        KeepProtocol.Client ag = agent;
        if (sn == null || ag == null || !ag.isAlive()) return;
        lastOrientFlipMs = SystemClock.elapsedRealtime();
        ag.setLandscape(!sn.landscape, true);
        pullSnapshotNow();
    }

    public void setAutoTap(boolean running, float nx, float ny, int intervalSec) {
        prefs.setTapNorm(nx, ny);
        prefs.setTapIntervalSec(intervalSec);
        KeepProtocol.Client ag = agent;
        if (ag != null && ag.isAlive() && snap != null) {
            ag.setAutoTap(running, nx, ny, intervalSec);
            pullSnapshotNow();
        }
    }

    public void fireSingleTapNow() {
        KeepProtocol.Client ag = agent;
        if (ag != null && ag.isAlive() && snap != null) {
            ag.fireTapNow();
        }
    }

    public void injectMotion(MotionEvent ev) {
        KeepProtocol.Client ag = agent;
        if (snap != null && ag != null && !curtainPending) {
            ag.injectMotion(ev);
        }
    }

    public void injectKey(int keyCode) {
        KeepProtocol.Client ag = agent;
        if (snap != null && ag != null) {
            ag.injectKey(keyCode);
        }
    }

    public void stopSessionExplicit(boolean forceStop) {
        explicitStop = true;
        KeepProtocol.Client ag = agent;
        clearLocalState();
        if (ag != null && ag.isAlive()) {
            ag.stopSession(forceStop);
        }
        stopForegroundSafely();
        notifyState();
        stopSelf();
    }

    private void clearLocalState() {
        snap = null;
        pendingPkg = null;
        activeLabel = null;
        surfaceOwner = OWNER_NONE;
        viewerAttached = false;
        curtainPending = false;
        waitingSurface = null;
        lastPushedSurface = null;
        releaseWakeLocks();
        main.post(this::syncDynamicIsland);
    }

    private void startSyncLoop() {
        stopSyncLoop();
        syncExec = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "aurora-keep-sync");
            t.setDaemon(true);
            return t;
        });
        syncExec.scheduleWithFixedDelay(this::pollDaemonOnce, 1000L, 1000L, TimeUnit.MILLISECONDS);
    }

    private void stopSyncLoop() {
        ScheduledExecutorService exec = syncExec;
        syncExec = null;
        if (exec != null) {
            try { exec.shutdownNow(); } catch (Throwable ignored) {}
        }
    }

    private void runOnSync(Runnable task) {
        ScheduledExecutorService exec = syncExec;
        if (exec != null && !exec.isShutdown()) {
            exec.execute(task);
        }
    }

    private void pullSnapshotNow() {
        runOnSync(this::pollDaemonOnce);
    }

    private void pollDaemonOnce() {
        try {
            KeepProtocol.Client ag = agent;
            if (ag == null || !ag.isAlive()) return;
            KeepProtocol.Snapshot prev = snap;
            KeepProtocol.Snapshot next = ag.getSnapshot();
            if (next == null) {
                if (prev != null && pendingPkg == null) {
                    main.post(() -> {
                        clearLocalState();
                        stopForegroundSafely();
                        notifyState();
                    });
                }
                return;
            }
            snap = next;
            synchronized (this) {
                if (viewerAttached && !curtainPending && waitingSurface != null
                        && waitingSurface.isValid() && waitingSurface != lastPushedSurface) {
                    ag.setSurface(waitingSurface, prefs.getActiveFps(), false);
                    lastPushedSurface = waitingSurface;
                }
            }
            if (activeLabel == null || prev == null || !next.pkg.equals(prev.pkg)) {
                activeLabel = resolveLabel(next.pkg);
            }
            if (viewerAttached && !curtainPending && next.autoRotate && next.desiredOrient != 0) {
                long now = SystemClock.elapsedRealtime();
                boolean wantLand = (next.desiredOrient == 2);
                if (wantLand != next.landscape && (now - lastOrientFlipMs) >= ORIENT_COOLDOWN_MS) {
                    lastOrientFlipMs = now;
                    ag.setLandscape(wantLand, false);
                    next = ag.getSnapshot();
                    if (next != null) snap = next;
                }
            }
            final boolean structural = (prev == null)
                    || (next != null && (prev.displayId != next.displayId
                    || prev.landscape != next.landscape
                    || prev.vdW != next.vdW
                    || prev.vdH != next.vdH
                    || prev.autoTapRunning != next.autoTapRunning
                    || prev.vdFlags != next.vdFlags
                    || prev.displayWakeHeld != next.displayWakeHeld));
            main.post(() -> {
                acquireWakeLocks();
                ensureForeground();
                updateNotification();
                syncDynamicIsland();
                if (structural) notifyState();
                else notifyStats();
            });
        } catch (Throwable ignored) {}
    }

    private void acquireWakeLocks() {
        if (cpuLock == null) {
            try {
                PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
                if (pm != null) {
                    cpuLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "AuroraKeep::AppLock");
                    cpuLock.setReferenceCounted(false);
                    cpuLock.acquire();
                }
            } catch (Throwable ignored) {}
        }
        if (wifiLock == null) {
            try {
                WifiManager wm = (WifiManager) getApplicationContext().getSystemService(WIFI_SERVICE);
                if (wm != null) {
                    int mode = Build.VERSION.SDK_INT >= 29
                            ? WifiManager.WIFI_MODE_FULL_LOW_LATENCY
                            : WifiManager.WIFI_MODE_FULL_HIGH_PERF;
                    wifiLock = wm.createWifiLock(mode, "AuroraKeep::WifiLock");
                    wifiLock.setReferenceCounted(false);
                    wifiLock.acquire();
                }
            } catch (Throwable ignored) {}
        }
    }

    private void releaseWakeLocks() {
        if (cpuLock != null) {
            try { if (cpuLock.isHeld()) cpuLock.release(); } catch (Throwable ignored) {}
            cpuLock = null;
        }
        if (wifiLock != null) {
            try { if (wifiLock.isHeld()) wifiLock.release(); } catch (Throwable ignored) {}
            wifiLock = null;
        }
    }

    private void launchViewer() {
        Intent i = new Intent(this, SessionActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        startActivity(i);
    }

    private String resolveLabel(String pkg) {
        try {
            PackageManager pm = getPackageManager();
            return pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString();
        } catch (Throwable t) {
            return pkg;
        }
    }

    private void createChannel() {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm != null && nm.getNotificationChannel(CHANNEL_ID) == null) {
            NotificationChannel ch = new NotificationChannel(CHANNEL_ID, "Active session", NotificationManager.IMPORTANCE_LOW);
            ch.setShowBadge(false);
            ch.setDescription("Status and quick controls for the running virtual display.");
            nm.createNotificationChannel(ch);
        }
    }

    private Notification buildNotification() {
        KeepProtocol.Snapshot sn = snap;
        String title = activeLabel != null ? activeLabel : "Aurora Keep";
        String body;
        if (sn == null) {
            body = "Starting session...";
        } else {
            String tap = sn.autoTapRunning ? (" · Auto-tap " + formatInterval(sn.autoTapIntervalSec)) : "";
            String state = (viewerAttached && !curtainPending) ? "Viewing" : "Running in background";
            body = state + " · " + formatDuration(getElapsedMs()) + tap;
        }
        Intent openIntent = new Intent(this, SessionActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent openPi = PendingIntent.getActivity(
                this, 1, openIntent, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Intent stopIntent = new Intent(this, KeepService.class).setAction(ACTION_STOP);
        PendingIntent stopPi = PendingIntent.getService(
                this, 2, stopIntent, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        return new Notification.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_keep)
                .setContentTitle(title)
                .setContentText(body)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setContentIntent(openPi)
                .addAction(new Notification.Action.Builder(null, "Open", openPi).build())
                .addAction(new Notification.Action.Builder(null, "Stop", stopPi).build())
                .build();
    }

    private void ensureForeground() {
        if (inForeground) return;
        try {
            Notification n = buildNotification();
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
            } else {
                startForeground(NOTIF_ID, n);
            }
            inForeground = true;
        } catch (Throwable ignored) {}
    }

    private void updateNotification() {
        if (!inForeground) return;
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm != null) nm.notify(NOTIF_ID, buildNotification());
    }

    private void stopForegroundSafely() {
        if (!inForeground) return;
        inForeground = false;
        try { stopForeground(STOP_FOREGROUND_REMOVE); } catch (Throwable ignored) {}
    }

    private void notifyState() {
        Intent i = new Intent(BROADCAST_STATE);
        i.setPackage(getPackageName());
        sendBroadcast(i);
    }

    private void notifyStats() {
        Intent i = new Intent(BROADCAST_STATS);
        i.setPackage(getPackageName());
        sendBroadcast(i);
    }
}

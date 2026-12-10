package com.local.aurorakeep;

import android.os.IBinder;
import android.os.Parcel;
import android.view.MotionEvent;
import android.view.Surface;

/**
 * Binder protocol between KeepService (UI app) and KeepUserService (persistent Shizuku daemon, uid=2000).
 * The daemon owns session state, background auto-tap scheduling, and automatic surface parking on client death.
 */
public final class KeepProtocol {
    public static final String DESCRIPTOR = "com.local.aurorakeep.IKeepDaemon";

    public static final int TX_REGISTER_CLIENT = IBinder.FIRST_CALL_TRANSACTION + 1;
    public static final int TX_START_SESSION   = IBinder.FIRST_CALL_TRANSACTION + 2;
    public static final int TX_GET_SNAPSHOT    = IBinder.FIRST_CALL_TRANSACTION + 3;
    public static final int TX_SET_SURFACE     = IBinder.FIRST_CALL_TRANSACTION + 4;
    public static final int TX_SET_LANDSCAPE   = IBinder.FIRST_CALL_TRANSACTION + 5;
    public static final int TX_SET_AUTO_ROT    = IBinder.FIRST_CALL_TRANSACTION + 6;
    public static final int TX_SET_AUTOTAP     = IBinder.FIRST_CALL_TRANSACTION + 7;
    public static final int TX_FIRE_TAP_NOW    = IBinder.FIRST_CALL_TRANSACTION + 8;
    public static final int TX_INJECT_MOTION   = IBinder.FIRST_CALL_TRANSACTION + 9;
    public static final int TX_INJECT_KEY      = IBinder.FIRST_CALL_TRANSACTION + 10;
    public static final int TX_STOP_SESSION    = IBinder.FIRST_CALL_TRANSACTION + 11;
    public static final int TX_SET_MUTE_BG     = IBinder.FIRST_CALL_TRANSACTION + 12;

    public static final int VD_FLAG_OWN_DISPLAY_GROUP = 1 << 11; // 2048
    public static final int VD_FLAG_ALWAYS_UNLOCKED   = 1 << 12; // 4096

    public static final class Snapshot {
        public final int displayId;
        public final String pkg;
        public final int baseShortPx;
        public final int baseLongPx;
        public final int baseDpi;
        public final int vdW;
        public final int vdH;
        public final boolean landscape;
        public final boolean autoRotate;
        public final boolean perfMode;
        public final long startedAtMs;
        public final long leftViewerAtMs;
        public final boolean autoTapRunning;
        public final int autoTapIntervalSec;
        public final float tapNormX;
        public final float tapNormY;
        public final long tapCount;
        public final long nextTapAtMs;
        public final int parkedFps;
        public final int desiredOrient; // 0 = keep, 1 = portrait, 2 = landscape
        public final int vdFlags;
        public final boolean displayWakeHeld;

        Snapshot(int displayId, String pkg, int baseShortPx, int baseLongPx, int baseDpi,
                 int vdW, int vdH, boolean landscape, boolean autoRotate, boolean perfMode,
                 long startedAtMs, long leftViewerAtMs, boolean autoTapRunning,
                 int autoTapIntervalSec, float tapNormX, float tapNormY,
                 long tapCount, long nextTapAtMs, int parkedFps, int desiredOrient,
                 int vdFlags, boolean displayWakeHeld) {
            this.displayId = displayId;
            this.pkg = pkg;
            this.baseShortPx = baseShortPx;
            this.baseLongPx = baseLongPx;
            this.baseDpi = baseDpi;
            this.vdW = vdW;
            this.vdH = vdH;
            this.landscape = landscape;
            this.autoRotate = autoRotate;
            this.perfMode = perfMode;
            this.startedAtMs = startedAtMs;
            this.leftViewerAtMs = leftViewerAtMs;
            this.autoTapRunning = autoTapRunning;
            this.autoTapIntervalSec = autoTapIntervalSec;
            this.tapNormX = tapNormX;
            this.tapNormY = tapNormY;
            this.tapCount = tapCount;
            this.nextTapAtMs = nextTapAtMs;
            this.parkedFps = parkedFps;
            this.desiredOrient = desiredOrient;
            this.vdFlags = vdFlags;
            this.displayWakeHeld = displayWakeHeld;
        }

        public boolean hasOwnDisplayGroup() { return (vdFlags & VD_FLAG_OWN_DISPLAY_GROUP) != 0; }
        public boolean isAlwaysUnlocked() { return (vdFlags & VD_FLAG_ALWAYS_UNLOCKED) != 0; }
    }

    private KeepProtocol() {}

    public static final class Client {
        private final IBinder remote;

        public Client(IBinder remote) { this.remote = remote; }
        public boolean isAlive() { return remote != null && remote.isBinderAlive(); }

        /** Links a death recipient in the daemon so swiping Aurora Keep from Recents safely parks the display. */
        public void registerClient(IBinder clientToken) {
            Parcel data = Parcel.obtain();
            Parcel reply = Parcel.obtain();
            try {
                data.writeInterfaceToken(DESCRIPTOR);
                data.writeStrongBinder(clientToken);
                remote.transact(TX_REGISTER_CLIENT, data, reply, 0);
                reply.readException();
            } catch (Throwable ignored) {
            } finally {
                data.recycle();
                reply.recycle();
            }
        }

        public int startSession(String selfPkg, String targetPkg, String activity,
                                int shortPx, int longPx, int dpi, boolean initialLandscape,
                                int activeFps, int afkFps, boolean perfMode, boolean autoRotate,
                                float tapX, float tapY, int tapIntervalSec, Surface surface,
                                boolean isolateDisplay, boolean muteInBg) {
            Parcel data = Parcel.obtain();
            Parcel reply = Parcel.obtain();
            try {
                data.writeInterfaceToken(DESCRIPTOR);
                data.writeString(selfPkg);
                data.writeString(targetPkg);
                data.writeString(activity);
                data.writeInt(shortPx);
                data.writeInt(longPx);
                data.writeInt(dpi);
                data.writeInt(initialLandscape ? 1 : 0);
                data.writeInt(activeFps);
                data.writeInt(afkFps);
                data.writeInt(perfMode ? 1 : 0);
                data.writeInt(autoRotate ? 1 : 0);
                data.writeFloat(tapX);
                data.writeFloat(tapY);
                data.writeInt(tapIntervalSec);
                if (surface != null && surface.isValid()) {
                    data.writeInt(1);
                    surface.writeToParcel(data, 0);
                } else {
                    data.writeInt(0);
                }
                data.writeInt(isolateDisplay ? 1 : 0);
                data.writeInt(muteInBg ? 1 : 0);
                remote.transact(TX_START_SESSION, data, reply, 0);
                reply.readException();
                return reply.readInt();
            } catch (Throwable t) {
                return -1;
            } finally {
                data.recycle();
                reply.recycle();
            }
        }

        public Snapshot getSnapshot() {
            Parcel data = Parcel.obtain();
            Parcel reply = Parcel.obtain();
            try {
                data.writeInterfaceToken(DESCRIPTOR);
                remote.transact(TX_GET_SNAPSHOT, data, reply, 0);
                reply.readException();
                int did = reply.readInt();
                if (did <= 0) return null;
                return new Snapshot(
                        did,
                        reply.readString(),
                        reply.readInt(),
                        reply.readInt(),
                        reply.readInt(),
                        reply.readInt(),
                        reply.readInt(),
                        reply.readInt() != 0,
                        reply.readInt() != 0,
                        reply.readInt() != 0,
                        reply.readLong(),
                        reply.readLong(),
                        reply.readInt() != 0,
                        reply.readInt(),
                        reply.readFloat(),
                        reply.readFloat(),
                        reply.readLong(),
                        reply.readLong(),
                        reply.readInt(),
                        reply.readInt(),
                        reply.dataAvail() >= 4 ? reply.readInt() : 0,
                        reply.dataAvail() >= 4 && reply.readInt() != 0
                );
            } catch (Throwable t) {
                return null;
            } finally {
                data.recycle();
                reply.recycle();
            }
        }

        public void setSurface(Surface surface, int targetFps, boolean markLeftNow) {
            Parcel data = Parcel.obtain();
            Parcel reply = Parcel.obtain();
            try {
                data.writeInterfaceToken(DESCRIPTOR);
                if (surface != null && surface.isValid()) {
                    data.writeInt(1);
                    surface.writeToParcel(data, 0);
                } else {
                    data.writeInt(0);
                }
                data.writeInt(targetFps);
                data.writeInt(markLeftNow ? 1 : 0);
                remote.transact(TX_SET_SURFACE, data, reply, 0);
                reply.readException();
            } catch (Throwable ignored) {
            } finally {
                data.recycle();
                reply.recycle();
            }
        }

        public void setLandscape(boolean landscape, boolean disableAutoRotate) {
            Parcel data = Parcel.obtain();
            Parcel reply = Parcel.obtain();
            try {
                data.writeInterfaceToken(DESCRIPTOR);
                data.writeInt(landscape ? 1 : 0);
                data.writeInt(disableAutoRotate ? 1 : 0);
                remote.transact(TX_SET_LANDSCAPE, data, reply, 0);
                reply.readException();
            } catch (Throwable ignored) {
            } finally {
                data.recycle();
                reply.recycle();
            }
        }

        public void setAutoRotate(boolean autoRotate) {
            Parcel data = Parcel.obtain();
            try {
                data.writeInterfaceToken(DESCRIPTOR);
                data.writeInt(autoRotate ? 1 : 0);
                remote.transact(TX_SET_AUTO_ROT, data, null, IBinder.FLAG_ONEWAY);
            } catch (Throwable ignored) {
            } finally {
                data.recycle();
            }
        }

        public void setAutoTap(boolean running, float normX, float normY, int intervalSec) {
            Parcel data = Parcel.obtain();
            Parcel reply = Parcel.obtain();
            try {
                data.writeInterfaceToken(DESCRIPTOR);
                data.writeInt(running ? 1 : 0);
                data.writeFloat(normX);
                data.writeFloat(normY);
                data.writeInt(intervalSec);
                remote.transact(TX_SET_AUTOTAP, data, reply, 0);
                reply.readException();
            } catch (Throwable ignored) {
            } finally {
                data.recycle();
                reply.recycle();
            }
        }

        public void fireTapNow() {
            Parcel data = Parcel.obtain();
            try {
                data.writeInterfaceToken(DESCRIPTOR);
                remote.transact(TX_FIRE_TAP_NOW, data, null, IBinder.FLAG_ONEWAY);
            } catch (Throwable ignored) {
            } finally {
                data.recycle();
            }
        }

        public void injectMotion(MotionEvent ev) {
            Parcel data = Parcel.obtain();
            try {
                data.writeInterfaceToken(DESCRIPTOR);
                ev.writeToParcel(data, 0);
                remote.transact(TX_INJECT_MOTION, data, null, IBinder.FLAG_ONEWAY);
            } catch (Throwable ignored) {
            } finally {
                data.recycle();
            }
        }

        public void injectKey(int keyCode) {
            Parcel data = Parcel.obtain();
            try {
                data.writeInterfaceToken(DESCRIPTOR);
                data.writeInt(keyCode);
                remote.transact(TX_INJECT_KEY, data, null, IBinder.FLAG_ONEWAY);
            } catch (Throwable ignored) {
            } finally {
                data.recycle();
            }
        }

        public void setMuteBg(boolean muteInBg) {
            Parcel data = Parcel.obtain();
            try {
                data.writeInterfaceToken(DESCRIPTOR);
                data.writeInt(muteInBg ? 1 : 0);
                remote.transact(TX_SET_MUTE_BG, data, null, IBinder.FLAG_ONEWAY);
            } catch (Throwable ignored) {
            } finally {
                data.recycle();
            }
        }

        public void stopSession(boolean forceStop) {
            Parcel data = Parcel.obtain();
            Parcel reply = Parcel.obtain();
            try {
                data.writeInterfaceToken(DESCRIPTOR);
                data.writeInt(forceStop ? 1 : 0);
                remote.transact(TX_STOP_SESSION, data, reply, 0);
                reply.readException();
            } catch (Throwable ignored) {
            } finally {
                data.recycle();
                reply.recycle();
            }
        }
    }
}

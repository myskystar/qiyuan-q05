package com.qiyuanq05.cube.ai;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.IBinder;
import android.os.Looper;
import android.os.Parcel;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Official Binder client for Q05 `WT_IncallCommonService` (`SettingGlobalService`).
 *
 * Verified from Q05 OEM firmware (`SettingDataInterface$Stub` & `MyCarLowSeepManager`):
 * - Service package: `com.incall.apps.commonservice` (runs as `android.uid.system`, exported=true)
 * - Service action:  `com.incall.apps.start.SettingGlobalService`
 * - Interface token: `com.incall.apps.commoninterface.settingservice.SettingDataInterface`
 * - Transaction 20:  `int getSpeedTone()`  (0=OFF, 1..3=OEM tone 1..3)
 * - Transaction 21:  `void setSpeedTone(int level)`
 *
 * Calling `setSpeedTone(0)` executes inside UID 1000 (`WT_IncallCommonService`), legally updating
 * `Settings.System` (`low_seep_key=0`, `firstLowSeep=0`), stopping OEM's `MediaPlayer`, and writing
 * VHAL `0x294034C2[area=2]=0` without Android 9 third-party `Settings.System.putInt` restrictions.
 */
public final class OemLowSpeedBinder {

    private static final String SERVICE_PKG = "com.incall.apps.commonservice";
    private static final String SERVICE_ACTION = "com.incall.apps.start.SettingGlobalService";
    private static final String SERVICE_CLASS = "com.incall.apps.commonservice.settingservice.SettingGlobalService";
    private static final String INTERFACE_DESCRIPTOR =
            "com.incall.apps.commoninterface.settingservice.SettingDataInterface";

    private static final int TRANSACTION_GET_SPEED_TONE = 20;
    private static final int TRANSACTION_SET_SPEED_TONE = 21;

    private static volatile OemLowSpeedBinder sInstance;

    public static OemLowSpeedBinder getInstance() {
        OemLowSpeedBinder cur = sInstance;
        if (cur == null) {
            synchronized (OemLowSpeedBinder.class) {
                cur = sInstance;
                if (cur == null) {
                    cur = new OemLowSpeedBinder();
                    sInstance = cur;
                }
            }
        }
        return cur;
    }

    private final Object lock = new Object();
    private volatile IBinder remoteBinder;
    private volatile boolean bindingInFlight = false;
    private volatile CountDownLatch connectLatch;
    private volatile String lastError = "";

    private final IBinder.DeathRecipient deathRecipient = new IBinder.DeathRecipient() {
        @Override
        public void binderDied() {
            synchronized (lock) {
                remoteBinder = null;
                bindingInFlight = false;
            }
        }
    };

    private final ServiceConnection serviceConnection = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder service) {
            CountDownLatch latch;
            synchronized (lock) {
                remoteBinder = service;
                bindingInFlight = false;
                latch = connectLatch;
                if (service != null) {
                    try {
                        service.linkToDeath(deathRecipient, 0);
                    } catch (Throwable ignored) {
                    }
                }
            }
            if (latch != null) latch.countDown();
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            synchronized (lock) {
                remoteBinder = null;
                bindingInFlight = false;
            }
        }

        @Override
        public void onBindingDied(ComponentName name) {
            synchronized (lock) {
                remoteBinder = null;
                bindingInFlight = false;
            }
        }
    };

    private OemLowSpeedBinder() {}

    public String getLastError() {
        return lastError;
    }

    /** Triggers asynchronous binding without blocking the calling thread. */
    public void warmupAsync(Context ctx) {
        if (ctx == null) return;
        ensureBound(ctx.getApplicationContext(), 0L);
    }

    private IBinder ensureBound(Context app, long waitMs) {
        if (app == null) return null;
        IBinder existing = remoteBinder;
        if (existing != null && existing.isBinderAlive()) {
            return existing;
        }
        CountDownLatch latch;
        boolean shouldBind = false;
        synchronized (lock) {
            existing = remoteBinder;
            if (existing != null && existing.isBinderAlive()) {
                return existing;
            }
            remoteBinder = null;
            if (!bindingInFlight) {
                bindingInFlight = true;
                connectLatch = new CountDownLatch(1);
                shouldBind = true;
            }
            latch = connectLatch;
        }
        if (shouldBind) {
            boolean ok = false;
            try {
                Intent intent = new Intent(SERVICE_ACTION);
                intent.setPackage(SERVICE_PKG);
                ok = app.bindService(intent, serviceConnection, Context.BIND_AUTO_CREATE);
                if (!ok) {
                    Intent explicit = new Intent(SERVICE_ACTION);
                    explicit.setComponent(new ComponentName(SERVICE_PKG, SERVICE_CLASS));
                    ok = app.bindService(explicit, serviceConnection, Context.BIND_AUTO_CREATE);
                }
            } catch (Throwable t) {
                lastError = "bind:" + t.getClass().getSimpleName() + ":" + t.getMessage();
                ok = false;
            }
            if (!ok) {
                synchronized (lock) {
                    bindingInFlight = false;
                    if (connectLatch != null) connectLatch.countDown();
                }
                if (lastError.isEmpty()) lastError = "bindService returned false";
                return null;
            }
        }
        if (waitMs <= 0L || Looper.myLooper() == Looper.getMainLooper()) {
            return remoteBinder;
        }
        try {
            if (latch != null) {
                latch.await(waitMs, TimeUnit.MILLISECONDS);
            }
        } catch (InterruptedException ignored) {
        }
        IBinder b = remoteBinder;
        if (b == null || !b.isBinderAlive()) {
            lastError = "binder wait timeout(" + waitMs + "ms)";
            return null;
        }
        return b;
    }

    /** Queries OEM speed-tone level via `SettingDataInterface.getSpeedTone()`. Returns -1 if unavailable. */
    public int getSpeedTone(Context ctx) {
        if (ctx == null) return -1;
        IBinder b = ensureBound(ctx.getApplicationContext(), 1000L);
        if (b == null) return -1;
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(INTERFACE_DESCRIPTOR);
            boolean ok = b.transact(TRANSACTION_GET_SPEED_TONE, data, reply, 0);
            if (!ok) {
                lastError = "getSpeedTone transact=false";
                return -1;
            }
            reply.readException();
            int val = reply.readInt();
            lastError = "";
            return val;
        } catch (Throwable t) {
            lastError = "getSpeedTone:" + t.getClass().getSimpleName() + ":" + t.getMessage();
            synchronized (lock) {
                if (remoteBinder == b) remoteBinder = null;
            }
            return -1;
        } finally {
            reply.recycle();
            data.recycle();
        }
    }

    /** Sets OEM speed-tone level (`0=OFF`, `1..3=OEM tone`) via official `SettingDataInterface.setSpeedTone(int)`. */
    public boolean setSpeedTone(Context ctx, int level) {
        if (ctx == null) return false;
        int clamped = (level < 0) ? 0 : Math.min(3, level);
        IBinder b = ensureBound(ctx.getApplicationContext(), 1200L);
        if (b == null) return false;
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(INTERFACE_DESCRIPTOR);
            data.writeInt(clamped);
            boolean ok = b.transact(TRANSACTION_SET_SPEED_TONE, data, reply, 0);
            if (!ok) {
                lastError = "setSpeedTone transact=false";
                return false;
            }
            reply.readException();
            lastError = "";
            return true;
        } catch (Throwable t) {
            lastError = "setSpeedTone:" + t.getClass().getSimpleName() + ":" + t.getMessage();
            synchronized (lock) {
                if (remoteBinder == b) remoteBinder = null;
            }
            return false;
        } finally {
            reply.recycle();
            data.recycle();
        }
    }
}

package com.nueng.prismallauncher;

import android.app.Application;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.UserManager;
import android.util.Log;

import io.github.libxposed.service.XposedService;
import io.github.libxposed.service.XposedServiceHelper;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Module-app side of libxposed Service. The service writes the module settings into the
 * framework-owned remote preference group, which hooked launcher processes read-only.
 */
public final class PrismalApplication extends Application
        implements XposedServiceHelper.OnServiceListener {
    private static final String TAG = "PrismalLauncher";
    private static final long SYNC_DELAY_MS = 140L;

    private final CopyOnWriteArrayList<XposedService> services = new CopyOnWriteArrayList<>();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private SharedPreferences localPreferences;
    private SharedPreferences.OnSharedPreferenceChangeListener preferenceListener;
    private boolean listenerRegistered;
    private BroadcastReceiver unlockReceiver;

    private final Runnable syncAllRunnable = this::syncAll;

    @Override
    public void onCreate() {
        super.onCreate();
        UserManager userManager = (UserManager) getSystemService(Context.USER_SERVICE);
        if (Build.VERSION.SDK_INT >= 24 && userManager != null && !userManager.isUserUnlocked()) {
            registerUnlockReceiver();
        } else {
            initializeServiceBridge();
        }
    }

    private synchronized void initializeServiceBridge() {
        if (listenerRegistered) return;
        listenerRegistered = true;
        localPreferences = GlassConfig.prefs(this);
        preferenceListener = (preferences, key) -> {
            if (key != null && key.endsWith("_progress")) return;
            mainHandler.removeCallbacks(syncAllRunnable);
            mainHandler.postDelayed(syncAllRunnable, SYNC_DELAY_MS);
        };
        localPreferences.registerOnSharedPreferenceChangeListener(preferenceListener);
        try {
            XposedServiceHelper.registerListener(this);
            Log.i(TAG, "libxposed service listener registered");
        } catch (Throwable t) {
            Log.e(TAG, "Could not register libxposed service listener", t);
        }
    }

    private void registerUnlockReceiver() {
        if (unlockReceiver != null) return;
        unlockReceiver = new BroadcastReceiver() {
            @Override public void onReceive(Context context, Intent intent) {
                if (Intent.ACTION_USER_UNLOCKED.equals(intent.getAction())) {
                    try {
                        unregisterReceiver(this);
                    } catch (Throwable ignored) { }
                    unlockReceiver = null;
                    initializeServiceBridge();
                }
            }
        };
        IntentFilter filter = new IntentFilter(Intent.ACTION_USER_UNLOCKED);
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(unlockReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(unlockReceiver, filter);
        }
    }

    @Override
    public void onServiceBind(XposedService service) {
        if (service == null) return;
        if (!services.contains(service)) services.add(service);
        Log.i(TAG, "Connected to " + service.getFrameworkName()
                + " API " + service.getAPIVersion());
        mainHandler.removeCallbacks(syncAllRunnable);
        mainHandler.post(syncAllRunnable);
    }

    @Override
    public void onServiceDied(XposedService service) {
        services.remove(service);
        Log.w(TAG, "libxposed service disconnected");
    }

    private void syncAll() {
        SharedPreferences source = localPreferences;
        if (source == null) return;
        for (XposedService service : services) {
            try {
                SharedPreferences remote = service.getRemotePreferences(GlassConfig.PREFS);
                SharedPreferences.Editor editor = remote.edit();
                editor.putBoolean("enabled", source.getBoolean("enabled", true));
                editor.putBoolean("dock", source.getBoolean("dock", true));
                editor.putBoolean("folders", source.getBoolean("folders", true));
                editor.putBoolean("search", source.getBoolean("search", true));
                editor.putBoolean("widgets", source.getBoolean("widgets", true));
                editor.putBoolean("drawer", source.getBoolean("drawer", true));
                editor.putBoolean("icons", source.getBoolean("icons", true));
                editor.putFloat("blur", source.getFloat("blur", 4.2f));
                editor.putFloat("refraction", source.getFloat("refraction", 13.0f));
                editor.putFloat("tint", source.getFloat("tint", 0.14f));
                editor.putFloat("chroma", source.getFloat("chroma", 0.012f));
                editor.apply();
            } catch (Throwable t) {
                Log.e(TAG, "Remote preference sync failed", t);
            }
        }
    }

    public boolean isFrameworkConnected() {
        return !services.isEmpty();
    }

    public String getFrameworkStatus() {
        if (services.isEmpty()) return "LSPosed service not connected";
        XposedService service = services.get(0);
        try {
            return service.getFrameworkName() + " • API " + service.getAPIVersion();
        } catch (Throwable t) {
            services.remove(service);
            return "LSPosed service reconnecting";
        }
    }
}

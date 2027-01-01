package com.nueng.prismallauncher;

import android.app.Activity;
import android.app.Instrumentation;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import io.github.libxposed.api.XposedModule;
import io.github.libxposed.api.XposedInterface;
import io.github.libxposed.api.XposedInterface.HookHandle;
import io.github.libxposed.api.XposedModuleInterface.ModuleLoadedParam;
import io.github.libxposed.api.XposedModuleInterface.PackageLoadedParam;
import java.lang.reflect.Method;
import java.util.Collections;
import java.util.Map;
import java.util.WeakHashMap;

/** Modern libxposed entry point. The module is statically scoped to XOS Launcher only. */
public final class LauncherHook extends XposedModule {
    private static final String TARGET_PACKAGE = "com.transsion.XOSLauncher";
    private static final String TAG = "PrismalLauncher";
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final Map<Activity, GlassController> CONTROLLERS =
            Collections.synchronizedMap(new WeakHashMap<>());
    private static volatile boolean hooksInstalled;
    private boolean targetProcess;

    @Override
    public void onModuleLoaded(ModuleLoadedParam param) {
        super.onModuleLoaded(param);
        String process = param.getProcessName();
        targetProcess = process != null && (TARGET_PACKAGE.equals(process) || process.startsWith(TARGET_PACKAGE + ":"));
        if (targetProcess) {
            ModuleLog.bind((priority, message) -> log(priority, TAG, message));
            ModuleLog.i("Modern API " + getApiVersion() + " loaded in " + process);
            try {
                if ((getFrameworkProperties() & XposedInterface.PROP_CAP_REMOTE) != 0L) {
                    GlassConfig.attachRemotePreferences(getRemotePreferences(GlassConfig.PREFS));
                    ModuleLog.i("Remote renderer preferences attached");
                } else {
                    ModuleLog.w("Framework does not advertise remote preference support; defaults will be used");
                }
            } catch (Throwable t) {
                ModuleLog.e("Could not attach remote renderer preferences", t);
            }
        } else {
            detach();
        }
    }

    @Override
    public void onPackageLoaded(PackageLoadedParam param) {
        super.onPackageLoaded(param);
        if (!targetProcess || !TARGET_PACKAGE.equals(param.getPackageName()) || hooksInstalled) return;
        synchronized (LauncherHook.class) {
            if (hooksInstalled) return;
            HookHandle resumeHandle = null;
            try {
                ClassLoader loader = param.getDefaultClassLoader();
                Class<?> instrumentationClass = Class.forName("android.app.Instrumentation", false, loader);
                Method resume = instrumentationClass.getDeclaredMethod("callActivityOnResume", Activity.class);
                Method pause = instrumentationClass.getDeclaredMethod("callActivityOnPause", Activity.class);

                resumeHandle = hook(resume).intercept(chain -> {
                    Object result = chain.proceed();
                    Object candidate = chain.getArg(0);
                    if (candidate instanceof Activity) {
                        Activity activity = (Activity) candidate;
                        if (!activity.isFinishing() && !activity.isDestroyed()) MAIN.post(() -> attach(activity));
                    }
                    return result;
                });

                hook(pause).intercept(chain -> {
                    Object result = chain.proceed();
                    Object candidate = chain.getArg(0);
                    if (candidate instanceof Activity) MAIN.post(() -> detach((Activity) candidate));
                    return result;
                });

                hooksInstalled = true;
                ModuleLog.i("Lifecycle hooks installed for " + param.getPackageName());
            } catch (Throwable t) {
                if (resumeHandle != null) {
                    try { resumeHandle.unhook(); } catch (Throwable ignored) { }
                }
                ModuleLog.e("Could not install launcher lifecycle hooks", t);
            }
        }
    }

    private static void attach(Activity activity) {
        try {
            if (activity.isFinishing() || activity.isDestroyed()) return;
            GlassController controller;
            synchronized (CONTROLLERS) {
                controller = CONTROLLERS.get(activity);
                if (controller == null) {
                    controller = new GlassController(activity);
                    CONTROLLERS.put(activity, controller);
                }
            }
            controller.start();
        } catch (Throwable t) {
            ModuleLog.e("Activity attach failed", t);
        }
    }

    private static void detach(Activity activity) {
        try {
            GlassController controller;
            synchronized (CONTROLLERS) {
                controller = CONTROLLERS.remove(activity);
            }
            if (controller != null) controller.stop();
        } catch (Throwable t) {
            ModuleLog.e("Activity detach failed", t);
        }
    }

    private static void detach() {
        synchronized (CONTROLLERS) {
            for (GlassController controller : CONTROLLERS.values()) {
                if (controller != null) controller.stop();
            }
            CONTROLLERS.clear();
        }
    }
}

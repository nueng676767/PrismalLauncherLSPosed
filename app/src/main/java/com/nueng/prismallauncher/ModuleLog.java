package com.nueng.prismallauncher;

import android.util.Log;
import java.util.function.BiConsumer;

/** Single logging bridge: uses the framework log when injected and logcat otherwise. */
final class ModuleLog {
    private static volatile BiConsumer<Integer, String> frameworkLogger;
    private static final String TAG = "PrismalLauncher";

    private ModuleLog() { }

    static void bind(BiConsumer<Integer, String> logger) {
        frameworkLogger = logger;
    }

    static void i(String message) { write(Log.INFO, message, null); }
    static void w(String message) { write(Log.WARN, message, null); }
    static void e(String message, Throwable error) { write(Log.ERROR, message, error); }

    private static void write(int priority, String message, Throwable error) {
        try {
            BiConsumer<Integer, String> logger = frameworkLogger;
            String full = error == null ? message : message + ": " + Log.getStackTraceString(error);
            if (logger != null) {
                try { logger.accept(priority, full); }
                catch (Throwable ignored) { Log.println(priority, TAG, full); }
            } else {
                Log.println(priority, TAG, full);
            }
        } catch (Throwable ignored) { }
    }
}

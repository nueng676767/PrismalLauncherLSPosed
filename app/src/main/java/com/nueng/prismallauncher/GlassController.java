package com.nueng.prismallauncher;

import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.FrameLayout;
import java.lang.ref.WeakReference;

/** Owns discovery, backdrop capture and the non-interactive glass overlay for one launcher window. */
final class GlassController {
    private static final String TAG = "[PrismalLauncher] ";
    private final WeakReference<Activity> activityRef;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private GlassOverlayView overlay;
    private ViewGroup decor;
    private boolean running;
    private final Runnable refresh = new Runnable() {
        @Override public void run() {
            if (!running) return;
            try {
                Activity a = activityRef.get();
                if (a == null || a.isFinishing() || a.isDestroyed()) {
                    stop();
                    return;
                }
                ensureOverlay(a);
                if (overlay != null && overlay.getParent() != null) overlay.refreshFrame();
            } catch (Throwable t) {
                ModuleLog.e(TAG + "refresh error", t);
            }
            handler.postDelayed(this, 1250L);
        }
    };

    GlassController(Activity activity) { activityRef = new WeakReference<>(activity); }

    void start() {
        if (running) {
            ensureOverlay(activityRef.get());
            return;
        }
        running = true;
        handler.removeCallbacks(refresh);
        handler.post(refresh);
        ModuleLog.i(TAG + "renderer started");
    }

    void stop() {
        running = false;
        handler.removeCallbacks(refresh);
        if (overlay != null) {
            try {
                if (overlay.getParent() instanceof ViewGroup) ((ViewGroup) overlay.getParent()).removeView(overlay);
            } catch (Throwable ignored) { }
            overlay.dispose();
            overlay = null;
        }
        decor = null;
    }

    private void ensureOverlay(Activity activity) {
        if (activity == null) return;
        Window window = activity.getWindow();
        if (window == null) return;
        View root = window.getDecorView();
        if (!(root instanceof ViewGroup)) return;
        ViewGroup newDecor = (ViewGroup) root;
        if (overlay != null && overlay.getParent() == newDecor) {
            overlay.bringToFront();
            return;
        }
        if (overlay != null) {
            if (overlay.getParent() instanceof ViewGroup) {
                ((ViewGroup) overlay.getParent()).removeView(overlay);
            }
            overlay.dispose();
            overlay = null;
        }
        decor = newDecor;
        overlay = new GlassOverlayView(activity, decor);
        overlay.setTag("prismal_launcher_overlay");
        overlay.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        overlay.setClickable(false);
        overlay.setFocusable(false);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        try {
            decor.addView(overlay, lp);
            overlay.bringToFront();
            ModuleLog.i(TAG + "overlay attached to decor " + decor.getClass().getName());
        } catch (Throwable t) {
            ModuleLog.e(TAG + "overlay attach failed", t);
            overlay = null;
        }
    }
}

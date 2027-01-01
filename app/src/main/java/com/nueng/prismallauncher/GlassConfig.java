package com.nueng.prismallauncher;

import android.content.Context;
import android.content.SharedPreferences;

/** Read-only renderer settings supplied by the modern libxposed remote-preferences bridge. */
public final class GlassConfig {
    static final String PREFS = "glass_config";
    private static volatile SharedPreferences remotePreferences;

    public boolean enabled = true;
    public boolean dock = true;
    public boolean folders = true;
    public boolean search = true;
    public boolean widgets = true;
    public boolean drawer = true;
    public boolean icons = true;
    public float blur = 4.2f;
    public float refraction = 13.0f;
    public float tint = 0.14f;
    public float chroma = 0.012f;

    static void attachRemotePreferences(SharedPreferences preferences) {
        remotePreferences = preferences;
    }

    public static GlassConfig load() {
        GlassConfig c = new GlassConfig();
        SharedPreferences p = remotePreferences;
        if (p == null) return c;
        try {
            c.enabled = p.getBoolean("enabled", c.enabled);
            c.dock = p.getBoolean("dock", c.dock);
            c.folders = p.getBoolean("folders", c.folders);
            c.search = p.getBoolean("search", c.search);
            c.widgets = p.getBoolean("widgets", c.widgets);
            c.drawer = p.getBoolean("drawer", c.drawer);
            c.icons = p.getBoolean("icons", c.icons);
            c.blur = clamp(p.getFloat("blur", c.blur), 0f, 12f);
            c.refraction = clamp(p.getFloat("refraction", c.refraction), 0f, 30f);
            c.tint = clamp(p.getFloat("tint", c.tint), 0f, 0.4f);
            c.chroma = clamp(p.getFloat("chroma", c.chroma), 0f, 0.04f);
        } catch (Throwable t) {
            ModuleLog.w("Remote settings read failed; using defaults: " + t.getClass().getSimpleName());
        }
        return c;
    }

    public static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private static float clamp(float v, float min, float max) {
        return Math.max(min, Math.min(max, v));
    }
}

package com.nueng.prismallauncher;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;
import android.content.SharedPreferences;
import android.util.TypedValue;

public final class SettingsActivity extends Activity {
    private SharedPreferences prefs;
    private LinearLayout content;
    private TextView serviceStatus;
    private final Handler statusHandler = new Handler(Looper.getMainLooper());
    private int statusPolls;
    private final Runnable statusPoll = new Runnable() {
        @Override public void run() {
            updateServiceStatus();
            if (statusPolls++ < 24 && !((PrismalApplication) getApplication()).isFrameworkConnected()) {
                statusHandler.postDelayed(this, 500L);
            }
        }
    };

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().setStatusBarColor(Color.rgb(16, 17, 22));
        getWindow().setNavigationBarColor(Color.rgb(16, 17, 22));
        prefs = GlassConfig.prefs(this);

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(dp(22), dp(26), dp(22), dp(32));
        page.setBackgroundColor(Color.rgb(16, 17, 22));
        scroll.addView(page);
        setContentView(scroll);
        content = page;

        TextView title = text("PRISMAL", 13, 0xFF9CAEFF, true);
        title.setLetterSpacing(0.18f);
        page.addView(title);
        TextView heading = text("Launcher Liquid Glass", 27, Color.WHITE, true);
        heading.setPadding(0, dp(5), 0, dp(4));
        page.addView(heading);
        TextView subtitle = text("AGSL backdrop • XOS 16 • LSPosed", 13, 0xFFA6A8B2, false);
        page.addView(subtitle);
        serviceStatus = text("Checking LSPosed service…", 12, 0xFF9CAEFF, true);
        serviceStatus.setPadding(0, dp(12), 0, 0);
        page.addView(serviceStatus);

        section("EFFECTS");
        addSwitch("Enable Prismal", "enabled", true, "Turn the glass renderer on or off.");
        section("SURFACES");
        addSwitch("Dock", "dock", true, "Bottom hotseat / dock background.");
        addSwitch("Folders", "folders", true, "Open folder and folder popup surfaces.");
        addSwitch("Search", "search", true, "Launcher search field and search panels.");
        addSwitch("Widgets", "widgets", true, "Widget containers recognized by the launcher.");
        addSwitch("App drawer", "drawer", true, "All-apps / app-drawer panels.");
        addSwitch("App icon tiles", "icons", true, "Glass bubbles behind recognized launcher icon containers.");

        section("LIQUID GLASS TUNING");
        addSlider("Backdrop blur", "blur", 0, 120, 42, "%.1f dp", 10f);
        addSlider("Edge refraction", "refraction", 0, 300, 130, "%.1f dp", 10f);
        addSlider("Glass tint", "tint", 0, 40, 14, "%.0f%%", 100f);
        addSlider("Chromatic dispersion", "chroma", 0, 40, 12, "%.3f", 1000f);

        section("INSTALL");
        TextView instructions = text("1. Enable Prismal Launcher in LSPosed.\n2. Keep its scope limited to XOS Launcher (com.transsion.XOSLauncher).\n3. Open this app once so libxposed Service can sync settings.\n4. Force-stop XOS Launcher, then return to Home.\n\nSettings are synced through libxposed remote preferences and are read by the hooked launcher process.", 13, 0xFFBEC1CB, false);
        instructions.setLineSpacing(dp(4), 1f);
        instructions.setPadding(dp(14), dp(14), dp(14), dp(14));
        instructions.setBackground(roundBg(0xFF20232C, dp(16)));
        page.addView(instructions, matchWrap());

        TextView reset = text("Reset to defaults", 13, 0xFFFFA9A9, true);
        reset.setGravity(Gravity.CENTER);
        reset.setPadding(0, dp(18), 0, dp(10));
        reset.setOnClickListener(v -> {
            prefs.edit().clear().apply();
            recreate();
        });
        page.addView(reset, matchWrap());

        TextView footer = text("PrismalAGSL 1.0.9 • LSPosed Modern API", 11, 0xFF777B88, false);
        footer.setGravity(Gravity.CENTER);
        footer.setPadding(0, dp(24), 0, 0);
        page.addView(footer, matchWrap());
    }

    @Override protected void onResume() {
        super.onResume();
        statusHandler.removeCallbacks(statusPoll);
        statusPolls = 0;
        statusPoll.run();
    }

    @Override protected void onPause() {
        statusHandler.removeCallbacks(statusPoll);
        super.onPause();
    }

    private void updateServiceStatus() {
        if (serviceStatus == null) return;
        PrismalApplication app = (PrismalApplication) getApplication();
        boolean connected = app.isFrameworkConnected();
        serviceStatus.setText(connected ? "●  " + app.getFrameworkStatus()
                : "○  Waiting for LSPosed service…");
        serviceStatus.setTextColor(connected ? 0xFF7CE0AD : 0xFFFFC078);
    }

    private void section(String name) {
        TextView t = text(name, 11, 0xFF9CAEFF, true);
        t.setLetterSpacing(0.12f);
        t.setPadding(0, dp(27), 0, dp(9));
        content.addView(t, matchWrap());
    }

    private void addSwitch(String label, String key, boolean defaultValue, String desc) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(14), dp(10), dp(12), dp(10));
        row.setBackground(roundBg(0xFF20232C, dp(15)));
        LinearLayout textBox = new LinearLayout(this);
        textBox.setOrientation(LinearLayout.VERTICAL);
        TextView name = text(label, 15, Color.WHITE, true);
        TextView detail = text(desc, 11, 0xFF9296A3, false);
        detail.setPadding(0, dp(3), 0, 0);
        textBox.addView(name, matchWrap());
        textBox.addView(detail, matchWrap());
        row.addView(textBox, new LinearLayout.LayoutParams(0, -2, 1f));
        Switch sw = new Switch(this);
        sw.setButtonTintList(null);
        sw.setChecked(prefs.getBoolean(key, defaultValue));
        sw.setOnCheckedChangeListener((button, checked) -> prefs.edit().putBoolean(key, checked).apply());
        row.addView(sw);
        LinearLayout.LayoutParams lp = matchWrap();
        lp.bottomMargin = dp(7);
        content.addView(row, lp);
    }

    private void addSlider(String label, String key, int min, int max, int fallback, String format, float divisor) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(14), dp(10), dp(14), dp(10));
        card.setBackground(roundBg(0xFF20232C, dp(15)));
        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        TextView name = text(label, 14, Color.WHITE, true);
        TextView value = text("", 12, 0xFF9CAEFF, true);
        top.addView(name, new LinearLayout.LayoutParams(0, -2, 1f));
        top.addView(value);
        card.addView(top, matchWrap());
        SeekBar seek = new SeekBar(this);
        seek.setMax(max - min);
        int progress = prefs.getInt(key + "_progress", fallback - min);
        progress = Math.max(0, Math.min(max - min, progress));
        seek.setProgress(progress);
        value.setText(String.format(java.util.Locale.US, format, (min + progress) / divisor));
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar bar, int p, boolean fromUser) {
                float v = (min + p) / divisor;
                value.setText(String.format(java.util.Locale.US, format, v));
                String prefKey = key;
                prefs.edit().putInt(prefKey + "_progress", p).putFloat(prefKey, v).apply();
            }
            @Override public void onStartTrackingTouch(SeekBar bar) { }
            @Override public void onStopTrackingTouch(SeekBar bar) { }
        });
        card.addView(seek, matchWrap());
        LinearLayout.LayoutParams lp = matchWrap();
        lp.bottomMargin = dp(7);
        content.addView(card, lp);
    }

    private TextView text(String s, int sp, int color, boolean bold) {
        TextView v = new TextView(this);
        v.setText(s);
        v.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        v.setTextColor(color);
        if (bold) v.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        return v;
    }

    private android.graphics.drawable.Drawable roundBg(int color, float radius) {
        android.graphics.drawable.GradientDrawable d = new android.graphics.drawable.GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(radius);
        return d;
    }

    private LinearLayout.LayoutParams matchWrap() { return new LinearLayout.LayoutParams(-1, -2); }
    private int dp(float v) { return (int) (v * getResources().getDisplayMetrics().density + 0.5f); }
}

package com.nueng.prismallauncher;

import android.annotation.TargetApi;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.RenderEffect;
import android.graphics.RenderNode;
import android.graphics.RuntimeShader;
import android.graphics.Shader;
import android.os.Build;
import android.view.SurfaceView;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Backdrop glass adapter for the View-based XOS Launcher.
 * It uses PrismalAGSL's original rounded-rectangle dispersion shader and an AGSL blur child.
 * The target surface is temporarily hidden for one synchronous hierarchy capture; its children
 * are then revealed through clip-out paths, so icons/text remain crisp and clickable.
 */
final class GlassOverlayView extends View {
    private static final String TAG = "[PrismalLauncher] ";
    private static final int MAX_NODES = 2600;
    private static final int MAX_REGIONS = 48;
    private static final int MAX_ICON_REGIONS = 28;
    private static final long MAX_GLASS_PIXELS = 4_000_000L;
    private static final long LOG_INTERVAL_MS = 10_000L;
    private static final String BLUR_SHADER_SOURCE =
            "uniform shader source;\n" +
            "uniform float2 radius;\n" +
            "half4 main(float2 p) {\n" +
            "  half4 c = source.eval(p) * 0.25;\n" +
            "  c += source.eval(p + float2(radius.x, 0.0)) * 0.125;\n" +
            "  c += source.eval(p + float2(-radius.x, 0.0)) * 0.125;\n" +
            "  c += source.eval(p + float2(0.0, radius.y)) * 0.125;\n" +
            "  c += source.eval(p + float2(0.0, -radius.y)) * 0.125;\n" +
            "  c += source.eval(p + radius) * 0.0625;\n" +
            "  c += source.eval(p - radius) * 0.0625;\n" +
            "  c += source.eval(p + float2(radius.x, -radius.y)) * 0.0625;\n" +
            "  c += source.eval(p + float2(-radius.x, radius.y)) * 0.0625;\n" +
            "  return c;\n" +
            "}\n";

    private final ViewGroup root;
    private final float density;
    private final String prismalShaderSource;
    private final String prismalSpecularSource;
    private final Paint shaderPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint tintPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint sheenPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint specularPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint borderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Map<View, GlassRegion> regionCache = new HashMap<>();
    private final List<GlassRegion> regions = new ArrayList<>();
    private Bitmap snapshot;
    private GlassConfig config = new GlassConfig();
    private long lastNoMatchLog;
    private int lastLoggedTargetCount = -1;
    private long lastHierarchyDiagnostic;
    private boolean disposed;

    GlassOverlayView(Context context, ViewGroup root) {
        super(context);
        this.root = root;
        this.density = context.getResources().getDisplayMetrics().density;
        this.prismalShaderSource = loadPrismalShader(context);
        this.prismalSpecularSource = loadPrismalSpecular(context);
        setWillNotDraw(false);
        setBackgroundColor(Color.TRANSPARENT);
        setAlpha(1f);
        setClickable(false);
        setFocusable(false);
        setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        tintPaint.setStyle(Paint.Style.FILL);
        sheenPaint.setStyle(Paint.Style.FILL);
        borderPaint.setStyle(Paint.Style.STROKE);
        borderPaint.setStrokeWidth(Math.max(1f, density));
        borderPaint.setColor(0x66FFFFFF);
    }

    void refreshFrame() {
        if (disposed || root.getWidth() <= 0 || root.getHeight() <= 0) return;
        config = GlassConfig.load();
        if (!config.enabled) {
            clearRegions();
            invalidate();
            return;
        }

        List<Target> targets = discoverTargets();
        if (targets.isEmpty()) {
            if (System.currentTimeMillis() - lastNoMatchLog > LOG_INTERVAL_MS) {
                ModuleLog.i(TAG + "no recognized launcher glass surfaces yet; waiting for layout");
                lastNoMatchLog = System.currentTimeMillis();
            }
            if (System.currentTimeMillis() - lastHierarchyDiagnostic > 30_000L) {
                logHierarchyHint();
                lastHierarchyDiagnostic = System.currentTimeMillis();
            }
            clearRegions();
            invalidate();
            return;
        }

        captureBackdrop(targets);
        rebuildRegions(targets);
        if (targets.size() != lastLoggedTargetCount) {
            StringBuilder b = new StringBuilder(TAG).append("surface targets=").append(targets.size());
            for (Target t : targets) {
                b.append(" | ").append(t.kind.name).append(":")
                        .append(t.view.getClass().getName())
                        .append("#").append(resourceName(t.view))
                        .append("[").append(t.bounds.width()).append('x').append(t.bounds.height())
                        .append(",children=").append(((ViewGroup) t.view).getChildCount()).append(']');
            }
            ModuleLog.i(b.toString());
            lastLoggedTargetCount = targets.size();
        }
        invalidate();
    }

    private List<Target> discoverTargets() {
        final int rootW = root.getWidth();
        final int rootH = root.getHeight();
        final int[] rootPos = new int[2];
        root.getLocationOnScreen(rootPos);
        final ArrayList<Candidate> candidates = new ArrayList<>();
        final int[] visited = {0};
        scan(root, 0, rootPos, rootW, rootH, candidates, visited);

        // The launcher frequently uses anonymous containers for the hotseat. Detect the lower
        // horizontal row by geometry only when no named dock/hotseat view was exposed.
        boolean hasDock = false;
        for (Candidate c : candidates) if (c.kind == Kind.DOCK) hasDock = true;
        if (!hasDock) {
            Candidate genericDock = findGenericDock(root, rootPos, rootW, rootH);
            if (genericDock != null) candidates.add(genericDock);
        }

        // Keep the largest useful panel for each exact view and sort parent surfaces before
        // nested panels so a folder can render above an app-drawer backdrop.
        Map<View, Candidate> unique = new HashMap<>();
        for (Candidate c : candidates) {
            Candidate old = unique.get(c.view);
            if (old == null || c.score > old.score) unique.put(c.view, c);
        }
        ArrayList<Candidate> ordered = new ArrayList<>(unique.values());
        Collections.sort(ordered, Comparator.comparingInt((Candidate c) -> c.depth)
                .thenComparingInt(c -> c.score));

        ArrayList<Target> result = new ArrayList<>();
        ArrayList<Candidate> accepted = new ArrayList<>();
        int acceptedIcons = 0;
        for (Candidate c : ordered) {
            if (result.size() >= MAX_REGIONS) break;
            if (c.kind == Kind.ICON && acceptedIcons >= MAX_ICON_REGIONS) continue;
            if (!c.view.isShown() || c.view.getVisibility() != VISIBLE) continue;
            boolean nestedDuplicate = false;
            for (Candidate a : accepted) {
                if (a.kind == c.kind && isDescendantOf(c.view, a.view)) {
                    nestedDuplicate = true;
                    break;
                }
            }
            if (nestedDuplicate) continue;
            Rect bounds = boundsInRoot(c.view, rootPos);
            int minimumWidth = c.kind == Kind.ICON ? dp(38) : dp(64);
            int minimumHeight = c.kind == Kind.ICON ? dp(38) : dp(24);
            if (bounds == null || bounds.width() < minimumWidth || bounds.height() < minimumHeight) continue;
            if (bounds.left < -rootW || bounds.top < -rootH || bounds.right > rootW * 2 || bounds.bottom > rootH * 2) continue;
            result.add(new Target(c.view, c.kind, bounds, buildExclusionPath(c.view, bounds, rootPos)));
            accepted.add(c);
            if (c.kind == Kind.ICON) acceptedIcons++;
        }
        return result;
    }


    /** Logs a compact, privacy-safe view-tree sample when no known XOS surface was matched. */
    private void logHierarchyHint() {
        try {
            int[] rootPos = new int[2];
            root.getLocationOnScreen(rootPos);
            StringBuilder out = new StringBuilder(TAG).append("view-tree sample:");
            int[] count = {0};
            appendHierarchyHint(root, rootPos, out, count, 0);
            ModuleLog.i(out.toString());
        } catch (Throwable t) {
            ModuleLog.w(TAG + "could not inspect launcher hierarchy: " + t.getClass().getSimpleName());
        }
    }

    private void appendHierarchyHint(View view, int[] rootPos, StringBuilder out, int[] count, int depth) {
        if (view == null || count[0] >= 22 || depth > 12) return;
        if (view != root && view instanceof ViewGroup && view.getVisibility() == VISIBLE) {
            Rect r = boundsInRoot(view, rootPos);
            if (r != null && r.width() > dp(48) && r.height() > dp(20)) {
                out.append("\n  ").append(view.getClass().getName())
                        .append("#").append(resourceName(view))
                        .append(" ").append(r.width()).append('x').append(r.height())
                        .append(" children=").append(((ViewGroup) view).getChildCount());
                count[0]++;
            }
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            int n = Math.min(group.getChildCount(), 100);
            for (int i = 0; i < n && count[0] < 22; i++) {
                appendHierarchyHint(group.getChildAt(i), rootPos, out, count, depth + 1);
            }
        }
    }

    private boolean isDescendantOf(View child, View possibleAncestor) {
        while (child != null && child.getParent() instanceof View) {
            child = (View) child.getParent();
            if (child == possibleAncestor) return true;
        }
        return false;
    }

    private void scan(View view, int depth, int[] rootPos, int rootW, int rootH,
                      ArrayList<Candidate> out, int[] visited) {
        if (view == null || depth > 24 || visited[0]++ > MAX_NODES) return;
        if (view == this || "prismal_launcher_overlay".equals(view.getTag())) return;
        if (view.getVisibility() != VISIBLE || view.getAlpha() <= 0.01f) return;

        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            Rect bounds = boundsInRoot(view, rootPos);
            if (bounds != null) {
                String cls = view.getClass().getName().toLowerCase(java.util.Locale.ROOT);
                String id = resourceName(view).toLowerCase(java.util.Locale.ROOT);
                String desc = String.valueOf(view.getContentDescription()).toLowerCase(java.util.Locale.ROOT);
                String clues = cls + " " + id + " " + desc;
                Kind kind = classify(clues);
                if (kind == null) {
                    if (looksLikeSearchPanel(group, bounds, rootW, rootH)) kind = Kind.SEARCH;
                    else if (looksLikeAppDrawer(group, bounds, rootW, rootH)) kind = Kind.DRAWER;
                    else if (looksLikeFolderPanel(group, bounds, rootW, rootH)) kind = Kind.FOLDER;
                    else if (looksLikeIconWrapper(group, bounds)) kind = Kind.ICON;
                }
                if (kind != null && enabled(kind) && suitable(kind, bounds, rootW, rootH)) {
                    out.add(new Candidate(group, kind, depth, score(kind)));
                }
            }
            int count = Math.min(group.getChildCount(), 180);
            for (int i = 0; i < count; i++) scan(group.getChildAt(i), depth + 1, rootPos, rootW, rootH, out, visited);
        }
    }

    private Kind classify(String clue) {
        if (containsAny(clue, "folder", "folderview", "folder_view", "foldercontainer")) return Kind.FOLDER;
        if (containsAny(clue, "search", "qsb", "quicksearch", "search_bar", "searchbar")) return Kind.SEARCH;
        if (containsAny(clue, "allapps", "all_apps", "appdrawer", "app_drawer", "appscontainer", "apps_container")) return Kind.DRAWER;
        if (containsAny(clue, "hotseat", "dockview", "dock_view", "dockcontainer", "dock_container")) return Kind.DOCK;
        if (containsAny(clue, "appwidget", "app_widget", "widgethost", "widget_host", "widgetcontainer", "widget_container")) return Kind.WIDGET;
        if (containsAny(clue, "appicon", "app_icon", "iconcontainer", "icon_container",
                "shortcutview", "shortcut_view", "bubbletextview", "workspaceicon", "workspace_icon")) return Kind.ICON;
        return null;
    }


    /** Finds the small wrapper around leaf TextView/ImageView launcher icons. */
    private boolean looksLikeIconWrapper(ViewGroup view, Rect r) {
        float w = r.width() / density;
        float h = r.height() / density;
        float aspect = w / Math.max(1f, h);
        if (w < 38 || w > 116 || h < 38 || h > 138 || aspect < 0.55f || aspect > 1.55f) return false;
        int childCount = Math.min(view.getChildCount(), 4);
        if (childCount < 1 || childCount > 3) return false;
        for (int i = 0; i < childCount; i++) {
            View child = view.getChildAt(i);
            if (child == null || child.getVisibility() != VISIBLE) continue;
            String childClues = (child.getClass().getName() + " " + resourceName(child) + " "
                    + String.valueOf(child.getContentDescription())).toLowerCase(java.util.Locale.ROOT);
            if (containsAny(childClues, "appicon", "app_icon", "iconview", "icon_view", "shortcut",
                    "bubbletextview", "workspaceicon", "workspace_icon", "foldericon", "folder_icon")) {
                return true;
            }
        }
        return false;
    }

    private boolean looksLikeSearchPanel(ViewGroup view, Rect r, int rootW, int rootH) {
        float w = r.width() / (float) rootW;
        float h = r.height() / density;
        float top = r.top / (float) rootH;
        return w > 0.52f && h >= 30f && h <= 105f && top < 0.72f &&
                containsMarkerText(view, new String[]{"search", "ค้นหา"}, 0, new int[]{0});
    }

    private boolean looksLikeAppDrawer(ViewGroup view, Rect r, int rootW, int rootH) {
        float w = r.width() / (float) rootW;
        float h = r.height() / (float) rootH;
        return w > 0.78f && h > 0.68f &&
                containsMarkerText(view, new String[]{"all apps", "allapps", "แอปทั้งหมด"}, 0, new int[]{0});
    }

    private boolean looksLikeFolderPanel(ViewGroup view, Rect r, int rootW, int rootH) {
        float w = r.width() / (float) rootW;
        float h = r.height() / (float) rootH;
        float centerX = (r.left + r.right) / (2f * rootW);
        float centerY = (r.top + r.bottom) / (2f * rootH);
        return w > 0.28f && w < 0.82f && h > 0.16f && h < 0.72f &&
                centerX > 0.2f && centerX < 0.8f && centerY > 0.2f && centerY < 0.8f &&
                containsMarkerText(view, new String[]{"folder", "โฟลเดอร์"}, 0, new int[]{0});
    }

    private boolean containsMarkerText(View view, String[] markers, int depth, int[] visited) {
        if (view == null || depth > 5 || visited[0]++ > 50) return false;
        String content = String.valueOf(view.getContentDescription()).toLowerCase(java.util.Locale.ROOT);
        if (containsAny(content, markers)) return true;
        if (view instanceof TextView) {
            TextView text = (TextView) view;
            String value = String.valueOf(text.getText()).toLowerCase(java.util.Locale.ROOT);
            String hint = String.valueOf(text.getHint()).toLowerCase(java.util.Locale.ROOT);
            if (containsAny(value, markers) || containsAny(hint, markers)) return true;
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            int count = Math.min(group.getChildCount(), 20);
            for (int i = 0; i < count; i++) {
                if (containsMarkerText(group.getChildAt(i), markers, depth + 1, visited)) return true;
            }
        }
        return false;
    }

    private boolean suitable(Kind kind, Rect r, int rootW, int rootH) {
        float w = r.width() / density;
        float h = r.height() / density;
        if (kind == Kind.DRAWER) return w > 180 && h > 150;
        if (kind == Kind.WIDGET) return w > 72 && h > 52;
        if (kind == Kind.FOLDER) return w > 110 && h > 90;
        if (kind == Kind.SEARCH) return w > 110 && h > 28 && h < rootH / density * 0.65f;
        if (kind == Kind.DOCK) return w > 150 && h > 35 && h < rootH / density * 0.35f;
        if (kind == Kind.ICON) {
            float aspect = w / Math.max(1f, h);
            return w >= 38 && w <= 116 && h >= 38 && h <= 138 && aspect >= 0.55f && aspect <= 1.55f;
        }
        return false;
    }

    private Candidate findGenericDock(View view, int[] rootPos, int rootW, int rootH) {
        if (view == null || view.getVisibility() != VISIBLE || view.getAlpha() <= 0.01f) return null;
        if (!(view instanceof ViewGroup) || view == root) {
            if (view instanceof ViewGroup) {
                ViewGroup g = (ViewGroup) view;
                for (int i = 0; i < g.getChildCount(); i++) {
                    Candidate c = findGenericDock(g.getChildAt(i), rootPos, rootW, rootH);
                    if (c != null) return c;
                }
            }
            return null;
        }
        ViewGroup group = (ViewGroup) view;
        Rect r = boundsInRoot(view, rootPos);
        if (r != null) {
            float w = r.width() / (float) rootW;
            float h = r.height() / density;
            float bottom = r.bottom / (float) rootH;
            int clickable = 0;
            for (int i = 0; i < Math.min(group.getChildCount(), 20); i++) {
                View child = group.getChildAt(i);
                if (child != null && child.getVisibility() == VISIBLE && (child.isClickable() || child instanceof TextView || child instanceof ImageView)) clickable++;
            }
            if (w > 0.58f && bottom > 0.78f && h >= 42 && h <= 190 && group.getChildCount() >= 3 && clickable >= 2) {
                return new Candidate(group, Kind.DOCK, depthOf(group), 15);
            }
        }
        for (int i = 0; i < group.getChildCount(); i++) {
            Candidate c = findGenericDock(group.getChildAt(i), rootPos, rootW, rootH);
            if (c != null) return c;
        }
        return null;
    }

    private int depthOf(View v) {
        int d = 0;
        View p = v;
        while (p.getParent() instanceof View) { d++; p = (View) p.getParent(); }
        return d;
    }

    private boolean enabled(Kind kind) {
        switch (kind) {
            case DOCK: return config.dock;
            case FOLDER: return config.folders;
            case SEARCH: return config.search;
            case WIDGET: return config.widgets;
            case DRAWER: return config.drawer;
            case ICON: return config.icons;
            default: return false;
        }
    }

    private int score(Kind kind) {
        switch (kind) {
            case DRAWER: return 50;
            case FOLDER: return 45;
            case SEARCH: return 40;
            case DOCK: return 35;
            case WIDGET: return 30;
            case ICON: return 10;
            default: return 0;
        }
    }

    private void captureBackdrop(List<Target> targets) {
        final int w = root.getWidth();
        final int h = root.getHeight();
        if (w <= 0 || h <= 0) return;
        try {
            if (snapshot == null || snapshot.getWidth() != w || snapshot.getHeight() != h) {
                if (snapshot != null && !snapshot.isRecycled()) snapshot.recycle();
                snapshot = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            }
            ArrayList<VisibilityState> states = new ArrayList<>(targets.size());
            for (Target t : targets) {
                states.add(new VisibilityState(t.view, t.view.getVisibility(), t.view.getAlpha()));
                // INVISIBLE keeps its layout slot but removes the entire subtree from the snapshot.
                t.view.setVisibility(INVISIBLE);
            }
            int oldOverlayVisibility = getVisibility();
            setVisibility(GONE);
            try {
                snapshot.eraseColor(Color.TRANSPARENT);
                Canvas c = new Canvas(snapshot);
                // Capture the launcher-owned window content. Wallpaper owned by a separate
                // WallpaperService surface is intentionally not fetched: Android restricts
                // third-party wallpaper reads on modern releases.
                root.draw(c);
            } finally {
                for (VisibilityState state : states) {
                    if (state.view.getParent() != null) {
                        state.view.setAlpha(state.alpha);
                        state.view.setVisibility(state.visibility);
                    }
                }
                setVisibility(oldOverlayVisibility);
            }
        } catch (Throwable t) {
            ModuleLog.e(TAG + "backdrop capture failed", t);
        }
    }

    private void rebuildRegions(List<Target> targets) {
        ArrayList<GlassRegion> next = new ArrayList<>();
        Set<View> used = new HashSet<>();
        long allocatedPixels = 0L;
        for (Target target : targets) {
            Rect b = target.bounds;
            if (snapshot == null || b.width() <= 0 || b.height() <= 0) continue;
            int left = Math.max(0, b.left);
            int top = Math.max(0, b.top);
            int right = Math.min(snapshot.getWidth(), b.right);
            int bottom = Math.min(snapshot.getHeight(), b.bottom);
            if (right <= left || bottom <= top) continue;
            int w = right - left;
            int h = bottom - top;
            long area = (long) w * (long) h;
            if (allocatedPixels + area > MAX_GLASS_PIXELS) continue;
            allocatedPixels += area;
            GlassRegion region = regionCache.get(target.view);
            if (region == null || region.bitmap.getWidth() != w || region.bitmap.getHeight() != h || region.kind != target.kind) {
                region = new GlassRegion(target.view, target.kind, w, h, density, prismalShaderSource, prismalSpecularSource);
                regionCache.put(target.view, region);
            }
            region.left = left;
            region.top = top;
            region.width = w;
            region.height = h;
            region.updateGeometry(radiusFor(target.kind, w, h));
            region.exclusions = target.exclusions;
            region.updateSource(snapshot, left, top);
            region.updateUniforms(config);
            next.add(region);
            used.add(target.view);
        }
        ArrayList<View> remove = new ArrayList<>();
        for (Map.Entry<View, GlassRegion> e : regionCache.entrySet()) {
            if (!used.contains(e.getKey())) {
                remove.add(e.getKey());
            }
        }
        for (View v : remove) regionCache.remove(v);
        regions.clear();
        regions.addAll(next);
    }

    private Path buildExclusionPath(View target, Rect targetBounds, int[] rootPos) {
        Path path = new Path();
        if (!(target instanceof ViewGroup)) return path;
        collectContentHoles((ViewGroup) target, targetBounds, rootPos, path, 0, new int[]{0});
        return path;
    }

    private void collectContentHoles(ViewGroup parent, Rect targetBounds, int[] rootPos, Path path, int depth, int[] nodes) {
        if (depth > 14 || nodes[0] > 220) return;
        int count = Math.min(parent.getChildCount(), 160);
        for (int i = 0; i < count; i++) {
            View child = parent.getChildAt(i);
            if (child == null || child.getVisibility() != VISIBLE || child.getAlpha() < 0.05f) continue;
            nodes[0]++;
            Rect r = boundsInRoot(child, rootPos);
            if (r == null || r.width() <= dp(3) || r.height() <= dp(3)) continue;
            if (child instanceof ViewGroup && !isContentLeaf(child)) {
                collectContentHoles((ViewGroup) child, targetBounds, rootPos, path, depth + 1, nodes);
                continue;
            }
            Rect clipped = new Rect(r);
            if (!clipped.intersect(targetBounds)) continue;
            float l = clipped.left - targetBounds.left - dp(1.5f);
            float t = clipped.top - targetBounds.top - dp(1.5f);
            float rr = clipped.right - targetBounds.left + dp(1.5f);
            float bb = clipped.bottom - targetBounds.top + dp(1.5f);
            if (rr <= l || bb <= t) continue;
            float rad = Math.min(dp(7), Math.min(rr - l, bb - t) * 0.22f);
            path.addRoundRect(new RectF(l, t, rr, bb), rad, rad, Path.Direction.CW);
        }
    }

    private boolean isContentLeaf(View v) {
        return v instanceof TextView || v instanceof ImageView || v instanceof SurfaceView || v instanceof TextureView ||
                v.isClickable() || v.isLongClickable();
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (!config.enabled || regions.isEmpty()) return;
        for (GlassRegion region : regions) {
            if (region.bitmap == null || region.bitmap.isRecycled()) continue;
            int save = canvas.save();
            canvas.translate(region.left, region.top);
            RectF rect = region.rect;
            canvas.clipPath(region.roundPath);
            if (region.exclusions != null && !region.exclusions.isEmpty()) canvas.clipOutPath(region.exclusions);
            if (region.agsl != null && region.agsl.glassShader != null) {
                shaderPaint.setShader(region.agsl.glassShader);
                shaderPaint.setAlpha(255);
                canvas.drawRoundRect(rect, region.radius, region.radius, shaderPaint);
                shaderPaint.setShader(null);
            } else {
                shaderPaint.setShader(region.bitmapShader);
                if (config.blur > 0.01f && canvas.isHardwareAccelerated()) {
                    // Paint has no RenderEffect; blur is applied through a RenderNode instead.
                    float blurRadius = Math.max(0.1f, config.blur * density * 0.72f);
                    region.blurNode.setPosition(0, 0, region.width, region.height);
                    region.blurNode.setRenderEffect(RenderEffect.createBlurEffect(
                            blurRadius, blurRadius, Shader.TileMode.CLAMP));
                    Canvas recording = region.blurNode.beginRecording();
                    try {
                        recording.drawRect(rect, shaderPaint);
                    } finally {
                        region.blurNode.endRecording();
                    }
                    canvas.drawRenderNode(region.blurNode);
                } else {
                    canvas.drawRoundRect(rect, region.radius, region.radius, shaderPaint);
                }
                shaderPaint.setShader(null);
            }

            tintPaint.setColor(Color.argb(Math.round(config.tint * 255f), 245, 249, 255));
            canvas.drawRoundRect(rect, region.radius, region.radius, tintPaint);

            sheenPaint.setShader(region.sheenShader);
            canvas.drawRoundRect(rect, region.radius, region.radius, sheenPaint);
            if (region.agsl != null && region.agsl.specularShader != null) {
                specularPaint.setShader(region.agsl.specularShader);
                canvas.drawRect(rect, specularPaint);
                specularPaint.setShader(null);
            }

            borderPaint.setStrokeWidth(Math.max(1f, density * 0.8f));
            borderPaint.setColor(0x66FFFFFF);
            canvas.drawRoundRect(region.borderRect, region.radius, region.radius, borderPaint);
            canvas.restoreToCount(save);
        }
    }

    private float radiusFor(Kind kind, int w, int h) {
        float base;
        switch (kind) {
            case DOCK: base = 29f; break;
            case FOLDER: base = 30f; break;
            case SEARCH: base = 23f; break;
            case WIDGET: base = 22f; break;
            case ICON: base = 17f; break;
            case DRAWER: base = 34f; break;
            default: base = 22f;
        }
        return Math.min(dp(base), Math.min(w, h) * 0.48f);
    }

    private Rect boundsInRoot(View view, int[] rootPos) {
        if (view == null || view.getWidth() <= 0 || view.getHeight() <= 0) return null;
        int[] pos = new int[2];
        view.getLocationOnScreen(pos);
        return new Rect(pos[0] - rootPos[0], pos[1] - rootPos[1],
                pos[0] - rootPos[0] + view.getWidth(), pos[1] - rootPos[1] + view.getHeight());
    }

    private String resourceName(View view) {
        try {
            int id = view.getId();
            if (id != View.NO_ID) return view.getResources().getResourceEntryName(id);
        } catch (Throwable ignored) { }
        return "";
    }

    private boolean containsAny(String value, String... needles) {
        for (String n : needles) if (value.contains(n)) return true;
        return false;
    }

    private int dp(float value) { return Math.round(value * density); }

    private void clearRegions() {
        regionCache.clear();
        regions.clear();
    }

    void dispose() {
        disposed = true;
        clearRegions();
        if (snapshot != null && !snapshot.isRecycled()) snapshot.recycle();
        snapshot = null;
    }

    private String loadPrismalShader(Context launcherContext) {
        return ShaderSources.GLASS;
    }

    private String loadPrismalSpecular(Context launcherContext) {
        return ShaderSources.SPECULAR;
    }

    private enum Kind {
        DOCK("Dock"), FOLDER("Folder"), SEARCH("Search"), WIDGET("Widget"), DRAWER("Drawer"), ICON("Icon");
        final String name;
        Kind(String name) { this.name = name; }
    }

    private static final class Candidate {
        final ViewGroup view;
        final Kind kind;
        final int depth;
        final int score;
        Candidate(ViewGroup view, Kind kind, int depth, int score) {
            this.view = view; this.kind = kind; this.depth = depth; this.score = score;
        }
    }

    private static final class Target {
        final View view;
        final Kind kind;
        final Rect bounds;
        final Path exclusions;
        Target(View view, Kind kind, Rect bounds, Path exclusions) {
            this.view = view; this.kind = kind; this.bounds = bounds; this.exclusions = exclusions;
        }
    }

    private static final class VisibilityState {
        final View view;
        final int visibility;
        final float alpha;
        VisibilityState(View view, int visibility, float alpha) {
            this.view = view; this.visibility = visibility; this.alpha = alpha;
        }
    }

    private static final class GlassRegion {
        final View owner;
        final Kind kind;
        final Bitmap bitmap;
        final BitmapShader bitmapShader;
        final float density;
        final RectF rect;
        final RectF borderRect;
        final Path roundPath = new Path();
        final RenderNode blurNode = new RenderNode("prismalBlur");
        int left, top, width, height;
        float radius;
        Path exclusions;
        Shader sheenShader;
        Api33Shaders agsl;

        GlassRegion(View owner, Kind kind, int width, int height, float density,
                    String prismalShaderSource, String prismalSpecularSource) {
            this.owner = owner;
            this.kind = kind;
            this.width = width;
            this.height = height;
            this.density = density;
            this.rect = new RectF(0, 0, width, height);
            this.borderRect = new RectF(0.5f, 0.5f, width - 0.5f, height - 0.5f);
            bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
            bitmapShader = new BitmapShader(bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
            if (Build.VERSION.SDK_INT >= 33) {
                try {
                    agsl = new Api33Shaders(width, height, density, prismalShaderSource, prismalSpecularSource);
                } catch (Throwable t) {
                    ModuleLog.e(TAG + "AGSL compile failed, using bitmap fallback", t);
                    agsl = null;
                }
            }
        }

        void updateGeometry(float nextRadius) {
            if (Math.abs(radius - nextRadius) < 0.5f && sheenShader != null) return;
            radius = nextRadius;
            roundPath.reset();
            roundPath.addRoundRect(rect, radius, radius, Path.Direction.CW);
            sheenShader = new LinearGradient(0, 0, width * 0.18f, height,
                    new int[]{0x36FFFFFF, 0x0EFFFFFF, 0x03FFFFFF, 0x18FFFFFF},
                    new float[]{0f, 0.28f, 0.72f, 1f}, Shader.TileMode.CLAMP);
        }

        void updateSource(Bitmap snapshot, int left, int top) {
            Canvas c = new Canvas(bitmap);
            Rect src = new Rect(left, top, left + width, top + height);
            Rect dst = new Rect(0, 0, width, height);
            c.drawBitmap(snapshot, src, dst, null);
            if (agsl != null) agsl.updateSource(bitmapShader);
        }

        void updateUniforms(GlassConfig config) {
            if (agsl != null) agsl.updateUniforms(config, radius);
        }

        private void dispose() {
            // Bitmap resources are released with this region. Avoid recycling while a GPU display
            // list might still reference the BitmapShader from the preceding frame.
        }
    }

    /** Kept in an API-33-only class so Android 12/12L never resolves RuntimeShader references. */
    @TargetApi(33)
    private static final class Api33Shaders {
        final RuntimeShader blurShader;
        final RuntimeShader glassShader;
        final RuntimeShader specularShader;
        final float density;
        final int width;
        final int height;

        Api33Shaders(int width, int height, float density,
                     String prismalShaderSource, String prismalSpecularSource) {
            this.width = width;
            this.height = height;
            this.density = density;
            if (prismalShaderSource == null || prismalShaderSource.trim().isEmpty()) {
                throw new IllegalStateException("Prismal shader source unavailable");
            }
            blurShader = new RuntimeShader(BLUR_SHADER_SOURCE);
            glassShader = new RuntimeShader(prismalShaderSource);
            glassShader.setInputShader("content", blurShader);
            RuntimeShader specular = null;
            if (prismalSpecularSource != null && !prismalSpecularSource.trim().isEmpty()) {
                specular = new RuntimeShader(prismalSpecularSource);
            }
            specularShader = specular;
        }

        void updateSource(BitmapShader bitmapShader) {
            blurShader.setInputShader("source", bitmapShader);
        }

        void updateUniforms(GlassConfig config, float radius) {
            float blur = Math.max(0.15f, config.blur * density * 0.72f);
            blurShader.setFloatUniform("radius", blur, blur);
            glassShader.setFloatUniform("size", width, height);
            glassShader.setFloatUniform("offset", 0f, 0f);
            glassShader.setFloatUniform("cornerRadii", radius, radius, radius, radius);
            glassShader.setFloatUniform("refractionHeight", Math.max(dp(10), config.refraction * density * 1.25f));
            glassShader.setFloatUniform("refractionAmount", config.refraction * density);
            glassShader.setFloatUniform("depthEffect", 0.16f);
            glassShader.setFloatUniform("chromaticAberration", config.chroma);
            if (specularShader != null) {
                specularShader.setFloatUniform("size", width, height);
                specularShader.setFloatUniform("cornerRadii", radius, radius, radius, radius);
                specularShader.setFloatUniform("angle", -1.25f);
                specularShader.setFloatUniform("falloff", 2.2f);
                specularShader.setColorUniform("color", 0x28FFFFFF);
            }
        }

        private float dp(float value) { return value * density; }
    }
}

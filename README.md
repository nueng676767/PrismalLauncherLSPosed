# Prismal Launcher — LSPosed for XOS 16

**Target:** `com.transsion.XOSLauncher`  
**Module:** `com.nueng.prismallauncher`  
**Version:** `1.2.1`  
**Xposed API:** libxposed Modern API 102 (minimum framework API 101)  
**Minimum Android:** 12L / API 31 (full Prismal AGSL refraction on API 33+)

## What it does

This is a View-system adapter for XOS Launcher, not a Compose app and not a SystemUI module. It embeds the original PrismalAGSL 1.0.9 rounded-rectangle SDF, refraction / dispersion, and specular AGSL shader sources and uses Android `RuntimeShader` to render glass surfaces in the launcher process.

The detector looks for these launcher regions:

- Dock / Hotseat
- Folders
- Search field / search panels
- App widgets / widget hosts
- All Apps / app drawer
- Recognized app-icon containers / shortcut tiles, including small wrapper groups around leaf icon views

For each detected panel, the adapter captures the launcher backdrop, applies the glass shader, and leaves descendant icons, text, and interactive content visible through exclusion masks. The settings app controls each surface (including icon tiles) and the blur, refraction, tint, and chromatic dispersion amounts. Icon containers are class/resource-name heuristics and are capped per pass to keep rendering bounded.

## Xposed integration

This project uses the modern `io.github.libxposed:api:102.0.0` API and the `io.github.libxposed:service:102.0.0` framework communication library. It does not use legacy `XposedBridge`, `XposedHelpers`, or `XSharedPreferences`.

- `META-INF/xposed/java_init.list` registers `LauncherHook`.
- `META-INF/xposed/scope.list` limits injection to `com.transsion.XOSLauncher`.
- `META-INF/xposed/module.prop` declares modern API compatibility and static scope.
- `LauncherHook` hooks `Instrumentation.callActivityOnResume` / `callActivityOnPause` with the interceptor-chain API.
- `PrismalApplication` registers the official libxposed service listener and transfers settings from the module app to framework-owned remote preferences.
- `LauncherHook` reads those preferences with `getRemotePreferences()` inside the injected launcher process. The custom exported settings provider has been removed.

## Build

Requirements: JDK 17, Android SDK Platform 37, Build Tools 36.0.0, and network access for Gradle dependencies.

```bash
./gradlew --no-daemon assembleDebug
```

APK output:

```text
app/build/outputs/apk/debug/app-debug.apk
```

GitHub Actions is configured to build the debug APK, verify the LSPosed metadata in the APK, and upload it as `PrismalLauncher-debug`.

## Install

1. Build and install `app-debug.apk` as a normal Android app.
2. Enable **Prismal Launcher** in LSPosed.
3. Keep its scope limited to **XOS Launcher** (`com.transsion.XOSLauncher`).
4. Open Prismal Launcher settings once and confirm that the LSPosed service reports connected.
5. Force-stop XOS Launcher, then return to Home.

Do not add SystemUI or unrelated apps to the scope. The module is intended to modify the XOS Launcher process only.

## Diagnostics and compatibility

```bash
adb logcat -s PrismalLauncher
```

The module logs hook installation, overlay attachment, recognized surfaces, and shader failures. Detection is heuristic because the exact XOS 16 Launcher view tree has not been captured on the target device in this build environment. XOS point releases can rename private view classes and resource IDs; any unmatched surface requires its actual class / resource ID to be added to the detector.

- API 33+ uses the AGSL `RuntimeShader` refraction path.
- API 31–32 uses a bitmap backdrop with `RenderEffect` blur fallback.
- Hardware-only `SurfaceView` content and wallpaper pixels owned by a separate WallpaperService surface may be absent from software hierarchy capture; Android 14+ restricts direct third-party wallpaper reads.
- Backdrop refresh is throttled to about once every 1.25 seconds. It is not intended to render a continuously animated blur.
- The software snapshot contains launcher-window pixels only; separate wallpaper-service or hardware surfaces may not appear in the captured backdrop.
- The selected candidate is covered by a rounded glass surface; icon/text leaf views are clipped out so they remain sharp and touchable.
- If no matching view is detected, the module logs a compact sample of view class names, resource IDs, and geometry (not view text) to help tune the detector.

The source package includes the original PrismalAGSL shader assets and their MIT attribution. This adapter is a best-effort integration layer and needs on-device testing before daily use.

#!/usr/bin/env python3
"""Fast structural checks for the Prismal Launcher LSPosed source package."""
from pathlib import Path
import sys
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[1]
APP = ROOT / "app/src/main"
ERRORS = []

def require(condition: bool, message: str) -> None:
    if not condition:
        ERRORS.append(message)

manifest_path = APP / "AndroidManifest.xml"
try:
    root = ET.parse(manifest_path).getroot()
    ns = {"a": "http://schemas.android.com/apk/res/android"}
    application = root.find("application")
    require(application is not None, "Application element missing")
    if application is not None:
        app_name = application.attrib.get("{" + ns["a"] + "}name")
        require(app_name == ".PrismalApplication", "PrismalApplication is not registered")
        providers = application.findall("provider")
        require(not any("ConfigProvider" in p.attrib.get("{" + ns["a"] + "}name", "") for p in providers),
                "Old custom ConfigProvider must be removed")
except Exception as exc:
    ERRORS.append(f"Manifest XML invalid: {exc}")

resources = APP / "resources/META-INF/xposed"
entry = resources / "java_init.list"
scope = resources / "scope.list"
prop = resources / "module.prop"
require(entry.is_file() and "com.nueng.prismallauncher.LauncherHook" in entry.read_text(), "Modern Java entry not registered")
require(scope.is_file() and scope.read_text().strip() == "com.transsion.XOSLauncher", "Scope must be only XOS Launcher")
require(prop.is_file() and "minApiVersion=101" in prop.read_text() and "targetApiVersion=101" in prop.read_text(), "Modern Xposed module properties missing")

java_root = APP / "java/com/nueng/prismallauncher"
hook = java_root / "LauncherHook.java"
app_class = java_root / "PrismalApplication.java"
config = java_root / "GlassConfig.java"
require(hook.is_file() and "extends XposedModule" in hook.read_text(), "Modern XposedModule entry implementation missing")
require(app_class.is_file() and "XposedServiceHelper.registerListener(this)" in app_class.read_text(), "libxposed service listener missing")
require(app_class.is_file() and "getRemotePreferences(GlassConfig.PREFS)" in app_class.read_text(), "Module-app remote preference writer missing")
require(config.is_file() and "attachRemotePreferences" in config.read_text() and "getBoolean(\"enabled\"" in config.read_text(), "Hook-process remote preference reader missing")
require(config.is_file() and 'getBoolean("icons"' in config.read_text(), "App-icon surface preference missing")
require(app_class.is_file() and 'putBoolean("icons"' in app_class.read_text(), "App-icon preference sync missing")
overlay = (java_root / "GlassOverlayView.java").read_text() if (java_root / "GlassOverlayView.java").is_file() else ""
require("Kind.ICON" in overlay and "if (kind == Kind.ICON)" in overlay, "App-icon glass surface detector/sizing missing")
require("RenderEffect.createBlurEffect" in overlay, "API 31–32 blur fallback missing")
require("MAX_ICON_REGIONS" in overlay and "acceptedIcons" in overlay, "App icon region cap missing")
require("looksLikeIconWrapper" in overlay, "Leaf icon wrapper detector missing")
require(not (java_root / "ConfigProvider.java").exists(), "Legacy custom ConfigProvider source still exists")

java_files = list((APP / "java").rglob("*.java"))
legacy_refs = []
for path in java_files:
    text = path.read_text(errors="replace")
    if "de.robv.android.xposed" in text or "XSharedPreferences" in text or "XposedBridge" in text:
        legacy_refs.append(str(path.relative_to(ROOT)))
require(not legacy_refs, "Legacy Xposed API references remain: " + ", ".join(legacy_refs))

shader_assets = [
    "prismal_rect_refraction_dispersion.agsl",
    "prismal_default_specular.agsl",
    "prismal_rounded_rect_sdf.agsl",
]
for asset in shader_assets:
    require((APP / "assets" / asset).is_file(), f"Missing Prismal shader asset: {asset}")
require((ROOT / "PRISMAL-LICENSE-MIT.txt").is_file(), "Upstream Prismal MIT license missing")

build_gradle = (ROOT / "app/build.gradle").read_text()
require("io.github.libxposed:api:102.0.0" in build_gradle, "Modern libxposed API dependency missing")
require("io.github.libxposed:service:102.0.0" in build_gradle, "Modern libxposed service dependency missing")
require("compileSdk 37" in build_gradle, "Compile SDK 37 required by libxposed service AAR")
require("versionCode 5" in build_gradle and "versionName '1.2.1'" in build_gradle, "Unexpected module version")
require("version '9.1.1'" in (ROOT / "build.gradle").read_text(), "Android Gradle Plugin 9.1.1 missing")
require("gradle-9.3.1-bin.zip" in (ROOT / "gradle/wrapper/gradle-wrapper.properties").read_text(), "Gradle 9.3.1 wrapper missing")
require((ROOT / "tools/build_debug.sh").is_file(), "Local build script missing")
require("RuntimeShader" in "\n".join(p.read_text(errors="replace") for p in java_files), "AGSL RuntimeShader renderer missing")

if ERRORS:
    print("SOURCE CHECK FAILED")
    for error in ERRORS:
        print(" - " + error)
    sys.exit(1)

print("Prismal Launcher source checks: PASS")
print(f"Checked {len(java_files)} Java files, Xposed metadata, manifest, remote preferences, AGSL assets and dependencies.")

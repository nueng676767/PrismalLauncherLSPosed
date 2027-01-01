#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT"
python3 tools/verify_project.py
./gradlew --no-daemon --stacktrace assembleDebug
APK="app/build/outputs/apk/debug/app-debug.apk"
test -s "$APK"
unzip -p "$APK" META-INF/xposed/java_init.list | grep -q 'com.nueng.prismallauncher.LauncherHook'
unzip -p "$APK" META-INF/xposed/scope.list | grep -q '^com.transsion.XOSLauncher$'
printf 'APK ready: %s\n' "$ROOT/$APK"

#!/usr/bin/env bash
set -euo pipefail

MODE="${1:-debug}" # debug | release
ROOT_DIR="$(cd "$(dirname "$0")/.." && pwd)"
WEB_DIR="$ROOT_DIR/web"
OUT_DIR="$ROOT_DIR/dist-app"

if [[ "$MODE" != "debug" && "$MODE" != "release" ]]; then
  echo "用法: $0 [debug|release]" >&2
  exit 1
fi

cd "$WEB_DIR"

if [[ ! -d node_modules ]]; then
  echo "[1/5] 安装前端依赖..."
  npm ci
fi

if [[ ! -d node_modules/@capacitor/android || ! -d node_modules/@capacitor/local-notifications ]]; then
  echo "[1/5] 安装 Capacitor Android 与本地通知依赖..."
  npm install @capacitor/core @capacitor/cli @capacitor/android @capacitor/app @capacitor/haptics @capacitor/splash-screen @capacitor/local-notifications
fi

echo "[2/5] 构建前端产物 (dist/)..."
npm run build

if [[ ! -d "$WEB_DIR/android" ]]; then
  echo "[3/5] 初始化 Android 工程..."
  npx cap add android
fi

# 允许局域网 http:// 自托管后端访问 + Android 13+ 本地通知权限
MANIFEST="$WEB_DIR/android/app/src/main/AndroidManifest.xml"
if [[ -f "$MANIFEST" ]]; then
  python3 - "$MANIFEST" << 'PY'
import sys
from pathlib import Path
p = Path(sys.argv[1])
s = p.read_text(encoding="utf-8")
changed = False
if "android:usesCleartextTraffic" not in s:
    s = s.replace("<application", '<application android:usesCleartextTraffic="true"', 1)
    changed = True
if "android.permission.POST_NOTIFICATIONS" not in s:
    perm = '    <uses-permission android:name="android.permission.POST_NOTIFICATIONS" />\n'
    s = s.replace("<application", perm + "    <application", 1)
    changed = True
if changed:
    p.write_text(s, encoding="utf-8")
PY
fi

echo "[4/5] 同步前端到 Android 工程..."
if [[ -d "$WEB_DIR/assets/android-res" ]]; then
  echo "[4/5] 写入正式 Android 桌面图标资源..."
  cp -R "$WEB_DIR/assets/android-res/." "$WEB_DIR/android/app/src/main/res/"
fi
npx cap sync android

echo "[5/5] 使用 Gradle 编译 Android ($MODE)..."
cd "$WEB_DIR/android"
if [[ "$MODE" == "release" ]]; then
  ./gradlew assembleRelease
  APK_SRC="$(find app/build/outputs/apk/release -name '*.apk' | head -n 1)"
else
  ./gradlew assembleDebug
  APK_SRC="$WEB_DIR/android/app/build/outputs/apk/debug/app-debug.apk"
fi

if [[ -z "${APK_SRC:-}" || ! -f "$APK_SRC" ]]; then
  echo "未找到生成的 APK 文件，请检查 Gradle 输出。" >&2
  exit 1
fi

mkdir -p "$OUT_DIR"
OUT_APK="$OUT_DIR/AutoSinin-android-$MODE.apk"
cp "$APK_SRC" "$OUT_APK"

echo ""
echo "✅ Android APK 已生成:"
echo "   $OUT_APK"
ls -lh "$OUT_APK"

#!/usr/bin/env bash
set -euo pipefail

MODE="${1:-ipa}" # ipa | open
ROOT_DIR="$(cd "$(dirname "$0")/.." && pwd)"
WEB_DIR="$ROOT_DIR/web"
OUT_DIR="$ROOT_DIR/dist-app"

if [[ "$(uname -s)" != "Darwin" ]]; then
  echo "iOS 打包需要在 macOS + Xcode 环境下运行。" >&2
  exit 1
fi

if [[ "$MODE" != "ipa" && "$MODE" != "open" ]]; then
  echo "用法: $0 [ipa|open]" >&2
  exit 1
fi

cd "$WEB_DIR"

if [[ ! -d node_modules ]]; then
  echo "[1/5] 安装前端依赖..."
  npm ci
fi

if [[ ! -d node_modules/@capacitor/ios || ! -d node_modules/@capacitor/local-notifications ]]; then
  echo "[1/5] 安装 Capacitor iOS 与本地通知依赖..."
  npm install @capacitor/core @capacitor/cli @capacitor/ios @capacitor/app @capacitor/haptics @capacitor/splash-screen @capacitor/local-notifications
fi

echo "[2/5] 构建前端产物 (dist/)..."
npm run build

if [[ ! -d "$WEB_DIR/ios" ]]; then
  echo "[3/5] 初始化 iOS 工程..."
  npx cap add ios
fi

# 允许局域网 http:// 自托管后端访问
PLIST="$WEB_DIR/ios/App/App/Info.plist"
if [[ -f "$PLIST" ]] && command -v /usr/libexec/PlistBuddy >/dev/null 2>&1; then
  /usr/libexec/PlistBuddy -c "Add :NSAppTransportSecurity dict" "$PLIST" 2>/dev/null || true
  /usr/libexec/PlistBuddy -c "Set :NSAppTransportSecurity:NSAllowsArbitraryLoads true" "$PLIST" 2>/dev/null \
    || /usr/libexec/PlistBuddy -c "Add :NSAppTransportSecurity:NSAllowsArbitraryLoads bool true" "$PLIST"
fi

echo "[4/5] 同步前端到 iOS 工程..."
if [[ -d "$WEB_DIR/assets" ]]; then
  npx --yes @capacitor/assets generate --ios >/dev/null 2>&1 || true
fi
npx cap sync ios

if [[ "$MODE" == "open" ]]; then
  echo "[5/5] 打开 Xcode 工程..."
  npx cap open ios
  exit 0
fi

echo "[5/5] 编译并打包未签名 IPA（可用 AltStore / SideStore / Sideloadly / 巨魔签名安装）..."
IOS_APP_DIR="$WEB_DIR/ios/App"
DERIVED_DIR="$WEB_DIR/ios/.build-derived"
rm -rf "$DERIVED_DIR"

WORKSPACE="$IOS_APP_DIR/App.xcworkspace"
PROJECT="$IOS_APP_DIR/App.xcodeproj"

if [[ -d "$WORKSPACE" ]]; then
  xcodebuild \
    -workspace "$WORKSPACE" \
    -scheme App \
    -configuration Release \
    -sdk iphoneos \
    -derivedDataPath "$DERIVED_DIR" \
    CODE_SIGNING_ALLOWED=NO \
    CODE_SIGNING_REQUIRED=NO \
    CODE_SIGN_IDENTITY="" \
    clean build
else
  xcodebuild \
    -project "$PROJECT" \
    -scheme App \
    -configuration Release \
    -sdk iphoneos \
    -derivedDataPath "$DERIVED_DIR" \
    CODE_SIGNING_ALLOWED=NO \
    CODE_SIGNING_REQUIRED=NO \
    CODE_SIGN_IDENTITY="" \
    clean build
fi

APP_BUNDLE="$DERIVED_DIR/Build/Products/Release-iphoneos/App.app"
if [[ ! -d "$APP_BUNDLE" ]]; then
  echo "未找到编译后的 App.app，请检查 xcodebuild 输出。" >&2
  exit 1
fi

mkdir -p "$OUT_DIR"
TMP_PAYLOAD="$(mktemp -d)"
trap 'rm -rf "$TMP_PAYLOAD"' EXIT
mkdir -p "$TMP_PAYLOAD/Payload"
cp -R "$APP_BUNDLE" "$TMP_PAYLOAD/Payload/"

OUT_IPA="$OUT_DIR/AutoSinin-ios-unsigned.ipa"
rm -f "$OUT_IPA"
(cd "$TMP_PAYLOAD" && zip -qry "$OUT_IPA" Payload)

echo ""
echo "✅ iOS IPA 已生成:"
echo "   $OUT_IPA"
ls -lh "$OUT_IPA"

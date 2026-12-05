param(
  [ValidateSet("debug", "release")]
  [string]$Mode = "debug"
)

$ErrorActionPreference = "Stop"
$RootDir = Split-Path -Parent $PSScriptRoot
$WebDir = Join-Path $RootDir "web"
$OutDir = Join-Path $RootDir "dist-app"

Push-Location $WebDir
try {
  if (-not (Test-Path "node_modules")) {
    Write-Host "[1/5] 安装前端依赖..."
    npm ci
  }

  if (-not (Test-Path "node_modules/@capacitor/android") -or -not (Test-Path "node_modules/@capacitor/local-notifications")) {
    Write-Host "[1/5] 安装 Capacitor Android 与本地通知依赖..."
    npm install @capacitor/core @capacitor/cli @capacitor/android @capacitor/app @capacitor/haptics @capacitor/splash-screen @capacitor/local-notifications
  }

  Write-Host "[2/5] 构建前端产物 (dist/)..."
  npm run build

  if (-not (Test-Path "android")) {
    Write-Host "[3/5] 初始化 Android 工程..."
    npx cap add android
  }

  # 允许局域网 http:// 自托管后端访问 + Android 13+ 本地通知权限
  $Manifest = Join-Path $WebDir "android\app\src\main\AndroidManifest.xml"
  if (Test-Path $Manifest) {
    $Content = Get-Content $Manifest -Raw -Encoding UTF8
    $Changed = $false
    if ($Content -notmatch "android:usesCleartextTraffic") {
      Write-Host "[3/5] 开启 Android 明文 HTTP 支持（兼容局域网后端）..."
      $Content = $Content -replace "<application", '<application android:usesCleartextTraffic="true"', 1
      $Changed = $true
    }
    if ($Content -notmatch "android\.permission\.POST_NOTIFICATIONS") {
      Write-Host "[3/5] 写入 Android 13+ 本地通知权限..."
      $Perm = '    <uses-permission android:name="android.permission.POST_NOTIFICATIONS" />' + "`r`n    <application"
      $Content = $Content -replace "<application", $Perm, 1
      $Changed = $true
    }
    if ($Changed) {
      Set-Content -Path $Manifest -Value $Content -Encoding UTF8
    }
  }

  Write-Host "[4/5] 同步前端到 Android 工程..."
  $AndroidResSrc = Join-Path $WebDir "assets\android-res"
  if (Test-Path $AndroidResSrc) {
    Write-Host "[4/5] 写入正式 Android 桌面图标资源..."
    $AndroidResDst = Join-Path $WebDir "android\app\src\main\res"
    Copy-Item -Path (Join-Path $AndroidResSrc "*") -Destination $AndroidResDst -Recurse -Force
  }
  npx cap sync android

  Write-Host "[5/5] 使用 Gradle 编译 Android ($Mode)..."
  Push-Location (Join-Path $WebDir "android")
  try {
    if ($Mode -eq "release") {
      .\gradlew.bat assembleRelease
      $ApkSrc = Get-ChildItem "app\build\outputs\apk\release\*.apk" | Select-Object -First 1 -ExpandProperty FullName
    } else {
      .\gradlew.bat assembleDebug
      $ApkSrc = Join-Path (Get-Location) "app\build\outputs\apk\debug\app-debug.apk"
    }
  } finally {
    Pop-Location
  }

  if (-not $ApkSrc -or -not (Test-Path $ApkSrc)) {
    throw "未找到生成的 APK 文件，请检查 Gradle 输出。"
  }

  New-Item -ItemType Directory -Force -Path $OutDir | Out-Null
  $OutApk = Join-Path $OutDir "AutoSinin-android-$Mode.apk"
  Copy-Item -Path $ApkSrc -Destination $OutApk -Force

  Write-Host ""
  Write-Host "✅ Android APK 已生成: $OutApk" -ForegroundColor Green
} finally {
  Pop-Location
}

<#
.SYNOPSIS
  MY-MONEY Android Collector APK 설치 실패 진단 스크립트 (기본 READ-ONLY).
  실제 설치(-Install)는 명시적으로 옵션을 준 경우에만 실행하며, 앱 삭제/데이터 초기화는 절대 수행하지 않습니다.

.EXAMPLE
  # 1) READ-ONLY 점검 (연결 기기, 기존 패키지/서명 정보 확인)
  .\scripts\diagnose-android-install.ps1

  # 2) 업데이트 설치 시도 + INSTALL_FAILED_* 코드 및 PackageManager 로그 수집
  .\scripts\diagnose-android-install.ps1 -Install
#>
param(
    [string]$ApkPath = "C:\dev\my-money\android\app\build\outputs\apk\release\app-release.apk",
    [string]$PackageName = "com.mymoney.collector",
    [switch]$Install
)

$ErrorActionPreference = "Stop"

$sdkRoot = if ($env:ANDROID_HOME) { $env:ANDROID_HOME } else { Join-Path $env:LOCALAPPDATA "Android\Sdk" }
$adb = Join-Path $sdkRoot "platform-tools\adb.exe"

if (-not (Test-Path $adb)) {
    Write-Error "adb.exe not found at: $adb"
    exit 1
}

Write-Host "=== 1. ADB Version & Connected Devices ===" -ForegroundColor Cyan
& $adb version
& $adb devices -l

$deviceLines = (& $adb devices | Select-Object -Skip 1 | Where-Object { $_ -match "\tdevice$" })
if (-not $deviceLines) {
    Write-Warning "연결된 Android 기기가 없습니다. USB 디버깅 또는 무선 디버깅 연결 후 다시 실행하세요."
    exit 2
}

Write-Host "`n=== 2. APK Info ===" -ForegroundColor Cyan
if (-not (Test-Path $ApkPath)) {
    Write-Error "APK not found at: $ApkPath"
    exit 1
}
$apkFile = Get-Item $ApkPath
$apkHash = (Get-FileHash $ApkPath -Algorithm SHA256).Hash
Write-Host "Path   : $($apkFile.FullName)"
Write-Host "Size   : $($apkFile.Length) bytes"
Write-Host "SHA256 : $apkHash"

Write-Host "`n=== 3. Existing Package Check (READ-ONLY) ===" -ForegroundColor Cyan
$existing = & $adb shell pm list packages $PackageName 2>&1
if ($existing -match $PackageName) {
    Write-Host "설치됨: $existing" -ForegroundColor Yellow
    & $adb shell dumpsys package $PackageName | Select-String "versionCode|versionName|signatures|pkgFlags|targetSdk|minSdk|firstInstallTime|lastUpdateTime"
} else {
    Write-Host "미설치 상태 (동일 패키지명 미발견)"
}

Write-Host "`n=== 4. Device Android Version & ABI ===" -ForegroundColor Cyan
& $adb shell getprop ro.build.version.release
& $adb shell getprop ro.build.version.sdk
& $adb shell getprop ro.product.cpu.abilist

if (-not $Install) {
    Write-Host "`n[READ-ONLY 완료] 설치 오류 코드까지 확인하려면 -Install 옵션을 붙여 실행하세요." -ForegroundColor Green
    exit 0
}

Write-Host "`n=== 5. Install Attempt (adb install -r) & Logcat Capture ===" -ForegroundColor Cyan
& $adb logcat -c
$installOutput = & $adb install -r $ApkPath 2>&1
$installExit = $LASTEXITCODE
Write-Host "adb install -r exit=$installExit"
$installOutput | ForEach-Object { Write-Host $_ }

Write-Host "`n=== 6. PackageManager / Install Error Logs ===" -ForegroundColor Cyan
$pmLogs = & $adb logcat -d -s PackageManager:W PackageInstaller:W Finsky:W Verifier:W ActivityTaskManager:W 2>&1
$pmLogs | Select-String "mymoney|INSTALL_FAILED|INSTALL_PARSE|signature|blocked|protect|verify|REJECT" | Select-Object -Last 40 | ForEach-Object { Write-Host $_ }

if ($installExit -ne 0) {
    Write-Host "`n[참고: 주요 INSTALL_FAILED 코드]" -ForegroundColor Yellow
    Write-Host "  INSTALL_FAILED_UPDATE_INCOMPATIBLE : 기존 앱(Debug 등)과 서명 인증서 불일치"
    Write-Host "  INSTALL_FAILED_VERSION_DOWNGRADE   : 기존 설치 versionCode가 더 높음"
    Write-Host "  INSTALL_FAILED_USER_RESTRICTED     : Play Protect / Samsung Auto Blocker / 개발자 옵션 제한"
    Write-Host "  INSTALL_FAILED_VERIFICATION_FAILURE: Google Play Protect 앱 검증 차단"
    Write-Host "  INSTALL_FAILED_NO_MATCHING_ABIS    : 기기 ABI 미지원"
    Write-Host "  INSTALL_FAILED_INVALID_APK         : APK 파싱/서명/정렬 오류"
}
exit $installExit

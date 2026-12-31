param(
    [Parameter(Mandatory = $true)]
    [int]$VersionCode,

    [Parameter(Mandatory = $true)]
    [string]$VersionName,

    [string]$ChangelogZh = "",
    [string]$ChangelogEn = "",
    [switch]$ForceUpdate
)

$ErrorActionPreference = 'Stop'
$repoRoot = Split-Path -Parent $PSScriptRoot

if (-not $env:JAVA_HOME) {
    $defaultJdk = Join-Path $env:LOCALAPPDATA "Programs\jdk-17"
    if (Test-Path $defaultJdk) { $env:JAVA_HOME = $defaultJdk }
}
if (-not $env:ANDROID_HOME) {
    $defaultSdk = Join-Path $env:LOCALAPPDATA "Android\Sdk"
    if (Test-Path $defaultSdk) {
        $env:ANDROID_HOME = $defaultSdk
        $env:ANDROID_SDK_ROOT = $defaultSdk
    }
}

Write-Host "=== [1/2] Running unit tests & building signed Release APK v$VersionName (#$VersionCode) ===" -ForegroundColor Cyan
Push-Location (Join-Path $repoRoot "android-app")
try {
    .\gradlew.bat :app:testDebugUnitTest :app:assembleRelease `
        "-PappVersionCode=$VersionCode" `
        "-PappVersionName=$VersionName" `
        --console=plain
    if ($LASTEXITCODE -ne 0) { throw "Gradle release build or unit tests failed." }
} finally {
    Pop-Location
}

$apkFile = Join-Path $repoRoot "android-app\app\build\outputs\apk\release\app-release.apk"
if (-not (Test-Path $apkFile)) {
    throw "Signed release APK not found at $apkFile"
}

Write-Host "=== [2/2] Uploading APK to Cloudflare R2 & publishing metadata to D1 ===" -ForegroundColor Cyan
$nodeArgs = @(
    (Join-Path $repoRoot "backend-worker\scripts\publish-apk-release.mjs"),
    "--apk", $apkFile,
    "--version-code", "$VersionCode",
    "--version-name", $VersionName
)
if ($ChangelogZh) { $nodeArgs += @("--changelog-zh", $ChangelogZh) }
if ($ChangelogEn) { $nodeArgs += @("--changelog-en", $ChangelogEn) }
if ($ForceUpdate) { $nodeArgs += @("--force-update", "true") }

& node @nodeArgs
if ($LASTEXITCODE -ne 0) { throw "Cloudflare R2 release publish failed." }

param([switch]$Production)

$ErrorActionPreference = 'Stop'
$env:PSModulePath = "$PSHOME\Modules;$env:PSModulePath"
$root = Split-Path $PSScriptRoot -Parent
$version = (Get-Content -Raw (Join-Path $root 'package.json') | ConvertFrom-Json).version
$release = Join-Path $root "dist/CompassLink-V$version"
$windows = 'CompassLink-Setup.exe'
$installer = Join-Path $release $windows
if (!(Test-Path -LiteralPath $installer -PathType Leaf)) { throw "Missing installer: $installer" }
$versionInfo = (Get-Item -LiteralPath $installer).VersionInfo
if ("$($versionInfo.ProductMajorPart).$($versionInfo.ProductMinorPart).$($versionInfo.ProductBuildPart)" -ne $version) {
    throw 'Windows installer version does not match CompassLink.'
}
if (!(Test-Path -LiteralPath (Join-Path $release 'LICENSES/CompassLink-LICENSE.txt') -PathType Leaf)) {
    throw 'The Windows license bundle is missing.'
}
$android = "CompassLink-Android-v$version"
$files = @($windows)
if ($Production) {
    . "$PSScriptRoot/toolchain.ps1"
    Initialize-AndroidBuild
    $gradle = Get-Content -Raw (Join-Path $root 'android/app/build.gradle.kts')
    $buildTools = [regex]::Match($gradle, 'buildToolsVersion\s*=\s*"([\d.]+)"').Groups[1].Value
    $versionCode = [regex]::Match($gradle, 'versionCode\s*=\s*(\d+)').Groups[1].Value
    $signer = Join-Path $env:ANDROID_HOME "build-tools/$buildTools/apksigner.bat"
    $candidate = Join-Path $release "$android.apk"
    if (!(Test-Path -LiteralPath $candidate -PathType Leaf)) { throw "Missing production-signed APK: $candidate" }
    $signature = & $signer verify --verbose --print-certs $candidate
    if ($LASTEXITCODE -ne 0) { throw 'Production signature verification failed.' }
    if ($signature -match 'certificate DN: .*CN=Android Debug') { throw 'A debug-signed APK cannot be included in the production manifest.' }
    $signature | Write-Host
    $badging = & (Join-Path $env:ANDROID_HOME "build-tools/$buildTools/aapt2.exe") dump badging $candidate
    $expected = "^package: name='com\.compasslink3d' versionCode='$versionCode' versionName='$([regex]::Escape($version))'"
    if ($LASTEXITCODE -ne 0 -or !($badging -match $expected)) { throw 'Production APK metadata does not match CompassLink.' }
    $apkFiles = @("$android.apk")
    $manifest = 'SHA256SUMS.txt'
} else {
    $apkFiles = @("$android-unsigned.apk", "$android-debug.apk")
    $manifest = 'SHA256SUMS-CANDIDATES.txt'
}
$files += $apkFiles
$lines = foreach ($file in $files) {
    $path = Join-Path $release $file
    $hash = (Get-FileHash -LiteralPath $path -Algorithm SHA256).Hash.ToLowerInvariant()
    "$hash  $file"
}
[IO.File]::WriteAllLines((Join-Path $release $manifest), [string[]]$lines, [Text.UTF8Encoding]::new($false))
Write-Output $lines

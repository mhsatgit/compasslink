param([switch]$Production)

$ErrorActionPreference = 'Stop'
$env:PSModulePath = "$PSHOME\Modules;$env:PSModulePath"
$root = Split-Path $PSScriptRoot -Parent
$version = (Get-Content -Raw (Join-Path $root 'package.json') | ConvertFrom-Json).version
$dist = Join-Path $root 'dist'
$windows = "CompassLink-Windows-v$version-x64-Portable.zip"
$android = "CompassLink-Android-v$version"
$files = @($windows)
Add-Type -AssemblyName System.IO.Compression.FileSystem
$zip = [IO.Compression.ZipFile]::OpenRead((Resolve-Path -LiteralPath (Join-Path $dist $windows)).Path)
try {
    foreach ($required in 'CompassLink.exe', 'START-HERE.txt', 'setup-network.ps1', 'LICENSE', 'runtime/node.exe',
        'app/pc/desktop-runtime.js', 'app/pc/index.html', 'app/pc/compass.svg', 'app/native/InputEngine.exe',
        'app/native/Bluetooth/BluetoothHost.exe', 'app/native/USB/CompassLink.GamepadHost.exe',
        'notices/Node.js-LICENSE.txt', 'notices/dotnet-THIRD-PARTY-NOTICES.txt', 'notices/HIDMaestro-LICENSE.txt') {
        if (!$zip.GetEntry($required.Replace('/', '\')) -and !$zip.GetEntry($required)) {
            throw "The Windows archive is missing $required."
        }
    }
} finally { $zip.Dispose() }
if ($Production) {
    . "$PSScriptRoot/toolchain.ps1"
    Initialize-AndroidBuild
    $gradle = Get-Content -Raw (Join-Path $root 'android/app/build.gradle.kts')
    $buildTools = [regex]::Match($gradle, 'buildToolsVersion\s*=\s*"([\d.]+)"').Groups[1].Value
    $signer = Join-Path $env:ANDROID_HOME "build-tools/$buildTools/apksigner.bat"
    $candidate = Join-Path $dist "$android.apk"
    if (!(Test-Path -LiteralPath $candidate -PathType Leaf)) { throw "Missing production-signed APK: $candidate" }
    $signature = & $signer verify --verbose --print-certs $candidate
    if ($LASTEXITCODE -ne 0) { throw 'Production signature verification failed.' }
    if ($signature -match 'certificate DN: .*CN=Android Debug') { throw 'A debug-signed APK cannot be included in the production manifest.' }
    $signature | Write-Host
    $badging = & (Join-Path $env:ANDROID_HOME "build-tools/$buildTools/aapt2.exe") dump badging $candidate
    $expected = "^package: name='com\.compasslink3d' versionCode='\d+' versionName='$([regex]::Escape($version))'"
    if ($LASTEXITCODE -ne 0 -or !($badging -match $expected)) { throw 'Production APK metadata does not match CompassLink.' }
    $files += "$android.apk"
    $manifest = 'SHA256SUMS.txt'
} else {
    $files += "$android-unsigned.apk", "$android-debug.apk"
    $manifest = 'SHA256SUMS-CANDIDATES.txt'
}
$lines = foreach ($file in $files) {
    $path = Join-Path $dist $file
    if (!(Test-Path -LiteralPath $path -PathType Leaf)) { throw "Missing artifact: $path" }
    $hash = (Get-FileHash -LiteralPath $path -Algorithm SHA256).Hash.ToLowerInvariant()
    "$hash  $file"
}
[IO.File]::WriteAllLines((Join-Path $dist $manifest), [string[]]$lines, [Text.UTF8Encoding]::new($false))
Write-Output $lines

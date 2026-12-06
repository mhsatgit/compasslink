param([switch]$Check, [switch]$Package, [switch]$Stacktrace, [switch]$Info)

$ErrorActionPreference = 'Stop'
$projectRoot = Split-Path $PSScriptRoot -Parent
. "$PSScriptRoot/toolchain.ps1"
Initialize-AndroidBuild
$gradle = Join-Path $projectRoot 'android/gradlew.bat'
if (!(Test-Path -LiteralPath $gradle -PathType Leaf)) { throw 'The checked-in Gradle wrapper is missing.' }
$tasks = @('assembleDebug')
if ($Check -or $Package) { $tasks += @('lintDebug', 'testDebugUnitTest') }
$diagnostics = @()
if ($Stacktrace) { $diagnostics += '--stacktrace' }
if ($Info) { $diagnostics += '--info' }
Write-Host "Using JDK: $env:JAVA_HOME"
Write-Host "Using external Android SDK: $env:ANDROID_HOME"
Write-Host "Using checked-in Gradle wrapper: $gradle"
& $gradle -p "$projectRoot/android" --no-daemon --console=plain @diagnostics @tasks
if ($LASTEXITCODE -ne 0) { throw 'Android build failed' }
$apk = Join-Path $projectRoot 'android/app/build/outputs/apk/debug/app-debug.apk'
Write-Host "APK: $apk"
if (!$Package) { return }

$metadata = Get-Content -LiteralPath (Join-Path $projectRoot 'package.json') -Raw | ConvertFrom-Json
$version = $metadata.version
$gradleConfig = Get-Content -LiteralPath (Join-Path $projectRoot 'android/app/build.gradle.kts') -Raw
if ($version -notmatch '^\d+\.\d+\.\d+$' -or $gradleConfig -notmatch ('versionName = "' + [regex]::Escape($version) + '"')) {
    throw 'Android and desktop versions must match for packaging.'
}
$buildTools = [regex]::Match($gradleConfig, 'buildToolsVersion\s*=\s*"([\d.]+)"').Groups[1].Value
if (!$buildTools) { throw 'The app build configuration must specify an SDK Build-Tools version for packaging.' }
$signer = Join-Path $env:ANDROID_HOME "build-tools/$buildTools/apksigner.bat"
if (!(Test-Path -LiteralPath $signer -PathType Leaf)) {
    throw "apksigner is missing. Install Android SDK Build-Tools $buildTools in Android Studio's SDK Manager."
}
& $signer verify $apk
if ($LASTEXITCODE -ne 0) { throw 'APK signature verification failed.' }

$artifactDir = Join-Path $projectRoot "dist/CompassLink-V$version"
[void][IO.Directory]::CreateDirectory($artifactDir)
$artifact = Join-Path $artifactDir "CompassLink-Android-v$version-debug.apk"
$digest = (Get-FileHash -LiteralPath $apk -Algorithm SHA256).Hash.ToLowerInvariant()
$pending = Join-Path $artifactDir ([guid]::NewGuid().ToString() + '.apk')
try {
    [IO.File]::Copy($apk, $pending)
    if (Test-Path -LiteralPath $artifact) {
        [IO.File]::Replace($pending, $artifact, [NullString]::Value)
    } else {
        [IO.File]::Move($pending, $artifact)
    }
} finally {
    [IO.File]::Delete($pending)
}
[IO.File]::WriteAllText("$artifact.sha256", "$digest  $([IO.Path]::GetFileName($artifact))`r`n", [Text.UTF8Encoding]::new($false))
Write-Host "Verified debug package: $artifact"

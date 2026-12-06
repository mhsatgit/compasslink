param(
    [string]$Keystore = $env:COMPASSLINK_ANDROID_KEYSTORE,
    [string]$KeyAlias = $env:COMPASSLINK_ANDROID_KEY_ALIAS
)

$ErrorActionPreference = 'Stop'
$root = Split-Path $PSScriptRoot -Parent
. "$PSScriptRoot/toolchain.ps1"
Initialize-AndroidBuild
if ([bool]$Keystore -ne [bool]$KeyAlias) { throw 'Supply both the release keystore and its alias.' }
if ($Keystore) { $Keystore = (Resolve-Path -LiteralPath $Keystore).Path }
$config = Get-Content -Raw (Join-Path $root 'android/app/build.gradle.kts')
$version = (Get-Content -Raw (Join-Path $root 'package.json') | ConvertFrom-Json).version
$buildTools = [regex]::Match($config, 'buildToolsVersion\s*=\s*"([\d.]+)"').Groups[1].Value
$versionCode = [regex]::Match($config, 'versionCode\s*=\s*(\d+)').Groups[1].Value
if (!$buildTools -or !$versionCode -or $config -notmatch ('versionName\s*=\s*"' + [regex]::Escape($version) + '"')) {
    throw 'Android and desktop versions and the Android Build Tools must be configured.'
}
$signer = Join-Path $env:ANDROID_HOME "build-tools/$buildTools/apksigner.bat"
$aapt = Join-Path $env:ANDROID_HOME "build-tools/$buildTools/aapt2.exe"
$aligner = Join-Path $env:ANDROID_HOME "build-tools/$buildTools/zipalign.exe"
foreach ($tool in $signer, $aapt, $aligner) {
    if (!(Test-Path -LiteralPath $tool -PathType Leaf)) { throw "Android SDK Build Tools $buildTools are required." }
}
function Assert-Code([string]$Operation) {
    if ($LASTEXITCODE -ne 0) { throw "$Operation failed with exit code $LASTEXITCODE." }
}
function Verify-Apk([string]$Apk) {
    & $aligner -c -P 16 4 $Apk
    Assert-Code 'APK alignment check'
    $badging = & $aapt dump badging $Apk
    Assert-Code 'APK metadata check'
    $package = $badging | Select-String "^package: name='com\.compasslink3d' versionCode='$versionCode' versionName='$([regex]::Escape($version))'"
    if (!$package) { throw 'APK package identity or version does not match the project.' }
    Write-Host $package.Line
}
function Publish-Apk([string]$Source, [string]$Name) {
    $target = Join-Path $dist "CompassLink-Android-v$version$Name.apk"
    if (Test-Path -LiteralPath $target) { [IO.File]::Replace($Source, $target, [NullString]::Value) }
    else { [IO.File]::Move($Source, $target) }
    Write-Host "$(Get-FileHash -LiteralPath $target | Select-Object -ExpandProperty Hash)  $target"
}

& (Join-Path $root 'android/gradlew.bat') -p "$root/android" --no-daemon --console=plain :app:assembleRelease :app:lintRelease :app:assembleDebug :app:lintDebug :app:testDebugUnitTest
Assert-Code 'Android release and debug builds, lint and JVM tests'
$dist = Join-Path $root "dist/CompassLink-V$version"
[void][IO.Directory]::CreateDirectory($dist)
$pending = Join-Path $dist ('.' + [guid]::NewGuid().ToString('N') + '.apk')
$unsigned = Join-Path $root 'android/app/build/outputs/apk/release/app-release-unsigned.apk'
try {
    if ($Keystore) {
        $signArgs = @('sign', '--ks', $Keystore, '--ks-key-alias', $KeyAlias, '--v4-signing-enabled', 'false', '--out', $pending)
        if ($env:COMPASSLINK_ANDROID_STORE_PASS) { $signArgs += @('--ks-pass', 'env:COMPASSLINK_ANDROID_STORE_PASS') }
        if ($env:COMPASSLINK_ANDROID_KEY_PASS) { $signArgs += @('--key-pass', 'env:COMPASSLINK_ANDROID_KEY_PASS') }
        & $signer @signArgs $unsigned
        Assert-Code 'APK signing'
        $signature = & $signer verify --verbose --print-certs $pending
        Assert-Code 'Release signature verification'
        if ($signature -match 'certificate DN: .*CN=Android Debug') { throw 'Use the production signing key for a production-named APK.' }
        $signature | Write-Host
        Verify-Apk $pending
        Publish-Apk $pending ''
    } else {
        Verify-Apk $unsigned
        [IO.File]::Copy($unsigned, $pending)
        Publish-Apk $pending '-unsigned'
        Write-Warning 'No production keystore supplied. The unsigned APK is a build artifact and cannot be installed.'
    }
    $debug = Join-Path $root 'android/app/build/outputs/apk/debug/app-debug.apk'
    & $signer verify $debug
    Assert-Code 'Debug signature verification'
    Verify-Apk $debug
    [IO.File]::Copy($debug, $pending)
    Publish-Apk $pending '-debug'
} finally {
    [IO.File]::Delete($pending)
    [IO.File]::Delete("$pending.idsig")
}

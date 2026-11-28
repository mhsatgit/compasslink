# Resolve the external Android tools used by the build and connection scripts.
# npm can pass PowerShell 7's module path to Windows PowerShell. Keep its built-in
# modules available so packaging can use Get-FileHash in either launch context.
$env:PSModulePath = "$PSHOME\Modules;$env:PSModulePath"
$compassProjectRoot = [IO.Path]::GetFullPath((Split-Path $PSScriptRoot -Parent))

function Resolve-AndroidSdk {
    $localProperties = Join-Path $compassProjectRoot 'android/local.properties'
    if (Test-Path -LiteralPath $localProperties -PathType Leaf) {
        $sdkProperty = Select-String -LiteralPath $localProperties -Pattern '^\s*sdk\.dir\s*[=:]\s*(.+)$' |
            Select-Object -Last 1
        if ($sdkProperty) {
            # Android Studio writes the SDK path using Java properties escapes.
            $sdkPath = [regex]::Replace($sdkProperty.Matches[0].Groups[1].Value, '\\(?:u([a-fA-F0-9]{4})|(.))', {
                param($escape)
                if ($escape.Groups[1].Success) { return [char][Convert]::ToInt32($escape.Groups[1].Value, 16) }
                return $escape.Groups[2].Value
            })
            return [IO.Path]::GetFullPath($sdkPath)
        }
    }
    if ($env:ANDROID_HOME) { return [IO.Path]::GetFullPath($env:ANDROID_HOME) }
    if ($env:ANDROID_SDK_ROOT) { return [IO.Path]::GetFullPath($env:ANDROID_SDK_ROOT) }
    if (!$env:LOCALAPPDATA) { throw 'Set ANDROID_HOME to the folder containing platform-tools.' }
    return Join-Path $env:LOCALAPPDATA 'Android/Sdk'
}

function Resolve-AndroidJdk {
    if ($env:ANDROID_STUDIO_JBR) { return [IO.Path]::GetFullPath($env:ANDROID_STUDIO_JBR) }
    $studioJbr = Join-Path $env:ProgramFiles 'Android/Android Studio/jbr'
    if (Test-Path -LiteralPath (Join-Path $studioJbr 'bin/java.exe') -PathType Leaf) { return $studioJbr }
    if ($env:JAVA_HOME) { return [IO.Path]::GetFullPath($env:JAVA_HOME) }
    throw 'Set ANDROID_STUDIO_JBR to the jbr folder in your Android Studio installation, or set JAVA_HOME to a JDK 25 installation.'
}

function Install-PlatformTools([string]$InstallDirectory, [string]$Version) {
    $cacheRoot = Split-Path -Parent $InstallDirectory
    [void][IO.Directory]::CreateDirectory($cacheRoot)
    $stage = Join-Path $cacheRoot ('install-' + [guid]::NewGuid().ToString('N'))
    [void][IO.Directory]::CreateDirectory($stage)
    $stage = (Resolve-Path -LiteralPath $stage).Path
    if ((Split-Path -Parent $stage) -ne (Resolve-Path -LiteralPath $cacheRoot).Path) {
        throw 'The Platform-Tools staging path is outside the user cache.'
    }
    $archive = Join-Path $stage 'platform-tools.zip'
    $tools = Join-Path $stage 'platform-tools'
    $url = "https://dl.google.com/android/repository/platform-tools_r${Version}-win.zip"
    $sha256 = '89D108360A3BF2924D3BEA837239EDACCC22FD6FF5BEFD3787C4348A9FE4F09D'
    try {
        Write-Host "Downloading Android SDK Platform-Tools $Version from Google."
        & node (Join-Path $compassProjectRoot 'scripts/download.cjs') $url $archive | Out-Host
        if ($LASTEXITCODE -ne 0) { throw 'Could not download ADB from Google. Check your internet connection and retry.' }
        if ((Get-FileHash -LiteralPath $archive -Algorithm SHA256).Hash -ne $sha256) {
            throw 'The Platform-Tools download did not match its pinned SHA-256 checksum.'
        }
        Expand-Archive -LiteralPath $archive -DestinationPath $stage
        foreach ($file in 'adb.exe', 'AdbWinApi.dll', 'AdbWinUsbApi.dll') {
            if (!(Test-Path -LiteralPath (Join-Path $tools $file) -PathType Leaf)) {
                throw "The Platform-Tools archive is missing $file."
            }
        }
        try {
            [IO.Directory]::Move($tools, $InstallDirectory)
        } catch [IO.IOException] {
            # Another connection may have published the same version while we downloaded it.
            if (!(Test-Path -LiteralPath (Join-Path $InstallDirectory 'adb.exe') -PathType Leaf)) { throw }
        }
    } finally {
        [IO.Directory]::Delete($stage, $true)
    }
}

function Resolve-Adb {
    param([switch]$Bootstrap)

    $candidate = Join-Path (Resolve-AndroidSdk) 'platform-tools/adb.exe'
    if (Test-Path -LiteralPath $candidate -PathType Leaf) { return $candidate }
    $onPath = Get-Command adb.exe -CommandType Application -ErrorAction SilentlyContinue
    if ($onPath) { return $onPath.Source }

    if (!$env:LOCALAPPDATA) { throw 'The Windows user cache is unavailable. Install Platform-Tools or add an existing ADB to PATH.' }
    $version = '37.0.3'
    $directory = Join-Path ([IO.Path]::GetFullPath($env:LOCALAPPDATA)) "CompassLink3D/platform-tools/$version"
    $cached = Join-Path $directory 'adb.exe'
    if (Test-Path -LiteralPath $cached -PathType Leaf) { return $cached }
    if (!$Bootstrap) { throw 'ADB is unavailable. Run a CompassLink connection command to set it up.' }
    Install-PlatformTools $directory $version
    return $cached
}

function Initialize-AndroidBuild {
    $env:JAVA_HOME = Resolve-AndroidJdk
    $env:ANDROID_HOME = Resolve-AndroidSdk
    if ($env:ANDROID_SDK_ROOT) { $env:ANDROID_SDK_ROOT = $env:ANDROID_HOME }
    $release = Join-Path $env:JAVA_HOME 'release'
    if (!(Test-Path -LiteralPath (Join-Path $env:JAVA_HOME 'bin/java.exe') -PathType Leaf) -or
        !(Test-Path -LiteralPath (Join-Path $env:JAVA_HOME 'bin/javac.exe') -PathType Leaf) -or
        !(Test-Path -LiteralPath $release -PathType Leaf) -or
        !(Select-String -LiteralPath $release -Pattern '^JAVA_VERSION="25[."-]' -Quiet)) {
        throw "JDK 25 was not found at $env:JAVA_HOME. Set ANDROID_STUDIO_JBR to Android Studio's bundled JBR 25 folder."
    }
}

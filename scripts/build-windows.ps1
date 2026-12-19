#requires -Version 5.1
param([string]$InnoCompiler = $env:COMPASSLINK_ISCC, [switch]$Candidate, [switch]$Offline)

$ErrorActionPreference = 'Stop'
$env:PSModulePath = "$PSHOME\Modules;$env:PSModulePath"
$root = Split-Path $PSScriptRoot -Parent
if ([Runtime.InteropServices.RuntimeInformation]::OSArchitecture -ne 'X64') { throw 'Build the Windows x64 installer on x64 Windows.' }
$version = (Get-Content -Raw (Join-Path $root 'package.json') | ConvertFrom-Json).version
if ($version -notmatch '^\d+\.\d+\.\d+$') { throw 'Invalid release version.' }
$cache = Join-Path $root '.tools/windows-release'
$release = Join-Path $root "dist/CompassLink-V$version"
if ($Candidate) { $release += '-optimized' }
if ($Offline) { $env:npm_config_offline = 'true' }
[void][IO.Directory]::CreateDirectory($cache)
[void][IO.Directory]::CreateDirectory($release)
if (!$InnoCompiler) {
    $candidates = @(
        (Join-Path $root '.tools/inno-compiler/tool/ISCC.exe'),
        (Join-Path $env:ProgramFiles 'Inno Setup 7/ISCC.exe'),
        (Join-Path ([Environment]::GetEnvironmentVariable('ProgramFiles(x86)')) 'Inno Setup 6/ISCC.exe'),
        (Get-Command ISCC.exe -ErrorAction SilentlyContinue | Select-Object -ExpandProperty Source)
    )
    $InnoCompiler = $candidates | Where-Object { $_ -and (Test-Path -LiteralPath $_ -PathType Leaf) } | Select-Object -First 1
}
if (!$InnoCompiler) { throw 'Inno Setup 6.4+ or 7 is required on the build machine. Set COMPASSLINK_ISCC to ISCC.exe.' }
$InnoCompiler = (Resolve-Path -LiteralPath $InnoCompiler).Path
$stage = Join-Path (Resolve-Path -LiteralPath $cache).Path ([guid]::NewGuid().ToString('N'))
$payload = Join-Path $stage 'payload'
$app = Join-Path $payload 'app'
$nodeRoot = Join-Path $payload 'runtime'
$notices = Join-Path $payload 'LICENSES'
$native = Join-Path $app 'native'
$usb = Join-Path $stage 'USB'
$archive = Join-Path $cache 'node-v24.19.0-win-x64.zip'
$powershell = Join-Path $env:SystemRoot 'System32/WindowsPowerShell/v1.0/powershell.exe'

function Assert-Exit([string]$Operation) {
    if ($LASTEXITCODE -ne 0) { throw "$Operation failed with exit code $LASTEXITCODE." }
}

try {
    foreach ($directory in @($app, $nodeRoot, $notices, $native, $usb, (Join-Path $app 'android/app/src/main/assets'))) {
        [void][IO.Directory]::CreateDirectory($directory)
    }
    if (!(Test-Path -LiteralPath $archive -PathType Leaf)) {
        if ($Offline) { throw 'The pinned Node.js archive is missing from the local cache.' }
        & node (Join-Path $PSScriptRoot 'download.cjs') 'https://nodejs.org/dist/v24.19.0/node-v24.19.0-win-x64.zip' $archive
        Assert-Exit 'Download of Node.js'
    }
    if ((Get-FileHash -LiteralPath $archive -Algorithm SHA256).Hash -ine '57f71ab3652e797d84acddc79c81cc9ff1c6ddb2a1974cdb83f00fee9bff4c73') {
        throw 'The Node.js archive does not match the pinned upstream SHA-256.'
    }
    Add-Type -AssemblyName System.IO.Compression.FileSystem
    $zip = [IO.Compression.ZipFile]::OpenRead($archive)
    try {
        [IO.Compression.ZipFileExtensions]::ExtractToFile($zip.GetEntry('node-v24.19.0-win-x64/node.exe'), (Join-Path $nodeRoot 'node.exe'))
        [IO.Compression.ZipFileExtensions]::ExtractToFile($zip.GetEntry('node-v24.19.0-win-x64/LICENSE'), (Join-Path $notices 'Node.js-LICENSE.txt'))
    } finally { $zip.Dispose() }

    Copy-Item -LiteralPath (Join-Path $root 'package.json'), (Join-Path $root 'package-lock.json') -Destination $app
    $pc = Join-Path $app 'pc'
    [void][IO.Directory]::CreateDirectory($pc)
    foreach ($file in 'desktop-ipc.js', 'desktop-runtime.js', 'server.js', 'input-capture.js', 'controller.js',
        'controller-profile.js', 'gyroscope.js', 'motion-diagnostics.js', 'windows-input.js') {
        Copy-Item -LiteralPath (Join-Path $root "pc/$file") -Destination $pc
    }
    foreach ($directory in 'gamepad', 'network') {
        Copy-Item -LiteralPath (Join-Path $root "pc/$directory") -Destination $pc -Recurse
    }
    Copy-Item -LiteralPath (Join-Path $root 'android/app/src/main/assets/controller-keys.json') -Destination (Join-Path $app 'android/app/src/main/assets')
    & npm.cmd ci --prefix $app --omit=dev --ignore-scripts --no-audit --no-fund
    Assert-Exit 'Installation of locked production dependencies'
    foreach ($module in Get-ChildItem -LiteralPath (Join-Path $app 'node_modules') -Filter package.json -Recurse -File) {
        $moduleName = (Get-Content -LiteralPath $module.FullName -Raw | ConvertFrom-Json).name
        if (!$moduleName) { continue }
        $safeName = $moduleName -replace '[^A-Za-z0-9_.-]', '_'
        foreach ($notice in Get-ChildItem -LiteralPath $module.DirectoryName -File | Where-Object { $_.Name -match '^(LICENSE|LICENCE|COPYING|NOTICE)([.-].*)?$' }) {
            Copy-Item -LiteralPath $notice.FullName -Destination (Join-Path $notices "npm-$safeName-$($notice.Name)")
        }
    }

    & $powershell -NoProfile -NonInteractive -ExecutionPolicy Bypass -File (Join-Path $root 'pc/windows/InputEngine.ps1') -OutputPath (Join-Path $native 'InputEngine.exe')
    Assert-Exit 'Compilation of Windows input engine'
    $gamepadOptions = @('-BuildOnly')
    if ($Offline) { $gamepadOptions += '-Offline' }
    & $powershell -NoProfile -NonInteractive -ExecutionPolicy Bypass -File (Join-Path $PSScriptRoot 'start-gamepad.ps1') @gamepadOptions
    Assert-Exit 'Preparation of pinned HIDMaestro and .NET SDK'
    $dotnetRoot = Join-Path $root '.tools/gamepad/dotnet'
    $dotnet = Join-Path $dotnetRoot 'dotnet.exe'
    $env:DOTNET_CLI_HOME = Join-Path $root '.tools'
    if (!$env:NUGET_PACKAGES) { $env:NUGET_PACKAGES = Join-Path $root '.tools/.nuget/packages' }
    $env:DOTNET_CLI_TELEMETRY_OPTOUT = '1'
    $env:DOTNET_GENERATE_ASPNET_CERTIFICATE = 'false'
    $nativeBuild = Join-Path $cache 'native-build'
    $icon = Join-Path $cache 'CompassLink.ico'
    & $powershell -NoProfile -NonInteractive -ExecutionPolicy Bypass -File (Join-Path $PSScriptRoot 'build-windows-icon.ps1') -OutputPath $icon
    Assert-Exit 'Build of the CompassLink icon'
    $publish = @('-c', 'Release', '-r', 'win-x64', '--self-contained', 'true', '--artifacts-path', $nativeBuild,
        '--source', 'https://api.nuget.org/v3/index.json', '-p:DebugType=None', '-p:NuGetAudit=false')
    if ($Offline) { $publish += '--no-restore' }
    & $dotnet publish (Join-Path $root 'pc/windows/desktop/CompassLink.csproj') @publish "-p:ApplicationIcon=$icon" "-p:Version=$version" -o $payload
    Assert-Exit 'Self-contained WPF publish'
    & $dotnet publish (Join-Path $root 'pc/windows/bluetooth-host/BluetoothHost.csproj') @publish -o (Join-Path $native 'Bluetooth')
    Assert-Exit 'Self-contained Bluetooth publish'
    & $dotnet publish (Join-Path $root 'pc/windows/gamepad-host/GamepadHost.csproj') @publish -p:UseAppHost=true -o $usb
    Assert-Exit 'Self-contained USB input publish'
    Copy-Item -LiteralPath (Join-Path $root '.tools/gamepad/HIDMaestro-LICENSE.txt'), (Join-Path $root '.tools/gamepad/HIDMaestro-THIRD-PARTY-NOTICES.txt') -Destination $notices
    Copy-Item -LiteralPath (Join-Path $dotnetRoot 'LICENSE.txt') -Destination (Join-Path $notices 'dotnet-LICENSE.txt')
    Copy-Item -LiteralPath (Join-Path $dotnetRoot 'ThirdPartyNotices.txt') -Destination (Join-Path $notices 'dotnet-THIRD-PARTY-NOTICES.txt')
    Copy-Item -LiteralPath (Join-Path $root 'LICENSE') -Destination (Join-Path $notices 'CompassLink-LICENSE.txt')
    Get-ChildItem -LiteralPath (Join-Path $root 'android/app/src/main/assets/notices') -File | Copy-Item -Destination $notices
    Copy-Item -LiteralPath (Join-Path $root 'android/app/src/main/assets/pairing/OPAQUE-LICENSE.txt') -Destination $notices

    & $InnoCompiler '/Qp' "/DStage=$stage" "/DAppVersion=$version" "/DAppIcon=$icon" "/O$stage" (Join-Path $root 'pc/windows/installer/CompassLink.iss')
    Assert-Exit 'Inno Setup compilation'
    $artifact = Join-Path $release 'CompassLink-Setup.exe'
    $stagedInstaller = Join-Path $stage 'CompassLink-Setup.exe'
    if (Test-Path -LiteralPath $artifact) { [IO.File]::Replace($stagedInstaller, $artifact, [NullString]::Value) }
    else { [IO.File]::Move($stagedInstaller, $artifact) }
    $releaseLicenses = Join-Path $release 'LICENSES'
    [void][IO.Directory]::CreateDirectory($releaseLicenses)
    Get-ChildItem -LiteralPath $notices -File | Copy-Item -Destination $releaseLicenses -Force
    Copy-Item -LiteralPath (Join-Path $root 'docs/RELEASE-NOTES.md') -Destination $release
    # Keep the filename linked by the packaged release notes.
    Copy-Item -LiteralPath (Join-Path $root 'docs/native-windows-verification.md') -Destination (Join-Path $release 'phase-3-native-verification.md')
    Write-Output "Offline Windows installer: $artifact"
} finally {
    if (Test-Path -LiteralPath $stage) {
        $resolved = (Resolve-Path -LiteralPath $stage).Path
        $expectedParent = (Resolve-Path -LiteralPath $cache).Path
        if ((Split-Path $resolved -Parent) -ne $expectedParent -or (Split-Path $resolved -Leaf) -notmatch '^[a-f0-9]{32}$') {
            throw 'Refusing to clean a staging directory outside the release cache.'
        }
        Remove-Item -LiteralPath $resolved -Recurse -Force
    }
}

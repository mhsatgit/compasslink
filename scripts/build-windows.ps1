#requires -Version 5.1
$ErrorActionPreference = 'Stop'
$env:PSModulePath = "$PSHOME\Modules;$env:PSModulePath"
$root = Split-Path $PSScriptRoot -Parent
if ([Runtime.InteropServices.RuntimeInformation]::OSArchitecture -ne 'X64') { throw 'Build the Windows x64 package on x64 Windows.' }
$version = (Get-Content -Raw (Join-Path $root 'package.json') | ConvertFrom-Json).version
if ($version -notmatch '^\d+\.\d+\.\d+$') { throw 'Invalid release version.' }
$cache = Join-Path $root '.tools/windows-release'
$dist = Join-Path $root 'dist'
[void][IO.Directory]::CreateDirectory($cache)
[void][IO.Directory]::CreateDirectory($dist)
$stage = Join-Path (Resolve-Path -LiteralPath $cache).Path ([guid]::NewGuid().ToString('N'))
$app = Join-Path $stage 'app'
$nodeRoot = Join-Path $stage 'runtime'
$notices = Join-Path $stage 'notices'
$native = Join-Path $app 'native'
$archive = Join-Path $cache 'node-v24.19.0-win-x64.zip'
$artifact = Join-Path $dist "CompassLink-Windows-v$version-x64-Portable.zip"
$pendingZip = Join-Path $dist ('.' + [guid]::NewGuid().ToString('N') + '.zip')
$powershell = Join-Path $env:SystemRoot 'System32/WindowsPowerShell/v1.0/powershell.exe'

function Assert-Exit([string]$Operation) {
    if ($LASTEXITCODE -ne 0) { throw "$Operation failed with exit code $LASTEXITCODE." }
}

try {
    foreach ($directory in @($app, $nodeRoot, $notices, $native, (Join-Path $app 'android/app/src/main/assets'))) {
        [void][IO.Directory]::CreateDirectory($directory)
    }
    if (!(Test-Path -LiteralPath $archive -PathType Leaf)) {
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
    foreach ($directory in @('', 'gamepad', 'network')) {
        $target = Join-Path $pc $directory
        [void][IO.Directory]::CreateDirectory($target)
        Get-ChildItem -LiteralPath (Join-Path (Join-Path $root 'pc') $directory) -File |
            Where-Object Extension -in '.js', '.html', '.css', '.svg' |
            Copy-Item -Destination $target
    }
    Copy-Item -LiteralPath (Join-Path $root 'android/app/src/main/assets/controller-keys.json') -Destination (Join-Path $app 'android/app/src/main/assets')
    & npm.cmd ci --prefix $app --omit=dev --ignore-scripts --no-audit --no-fund
    Assert-Exit 'Installation of locked production dependencies'

    & $powershell -NoProfile -NonInteractive -ExecutionPolicy Bypass -File (Join-Path $root 'pc/windows/InputEngine.ps1') -OutputPath (Join-Path $native 'InputEngine.exe')
    Assert-Exit 'Compilation of the Windows input engine'
    & $powershell -NoProfile -NonInteractive -ExecutionPolicy Bypass -File (Join-Path $PSScriptRoot 'start-gamepad.ps1') -BuildOnly
    Assert-Exit 'Preparation of the pinned HIDMaestro and .NET SDK'
    $dotnetRoot = Join-Path $root '.tools/gamepad/dotnet'
    $dotnet = Join-Path $dotnetRoot 'dotnet.exe'
    $env:DOTNET_CLI_HOME = Join-Path $root '.tools'
    $env:DOTNET_CLI_TELEMETRY_OPTOUT = '1'
    $env:DOTNET_GENERATE_ASPNET_CERTIFICATE = 'false'
    $nativeBuild = Join-Path $cache 'native-build'
    & $dotnet publish (Join-Path $root 'pc/windows/bluetooth-host/BluetoothHost.csproj') -c Release -r win-x64 --self-contained true --artifacts-path $nativeBuild -o (Join-Path $native 'Bluetooth')
    Assert-Exit 'Self-contained Bluetooth publish'
    & $dotnet publish (Join-Path $root 'pc/windows/gamepad-host/GamepadHost.csproj') -c Release -r win-x64 --self-contained true -p:UseAppHost=true --artifacts-path $nativeBuild -o (Join-Path $native 'USB')
    Assert-Exit 'Self-contained USB input publish'
    Copy-Item -LiteralPath (Join-Path $root '.tools/gamepad/HIDMaestro-LICENSE.txt'), (Join-Path $root '.tools/gamepad/HIDMaestro-THIRD-PARTY-NOTICES.txt') -Destination $notices
    Copy-Item -LiteralPath (Join-Path $dotnetRoot 'LICENSE.txt') -Destination (Join-Path $notices 'dotnet-LICENSE.txt')
    Copy-Item -LiteralPath (Join-Path $dotnetRoot 'ThirdPartyNotices.txt') -Destination (Join-Path $notices 'dotnet-THIRD-PARTY-NOTICES.txt')
    Copy-Item -LiteralPath (Join-Path $root 'LICENSE') -Destination $stage
    Copy-Item -LiteralPath (Join-Path $root 'pc/windows/desktop/START-HERE.txt') -Destination $stage
    Copy-Item -LiteralPath (Join-Path $PSScriptRoot 'setup-network.ps1') -Destination $stage

    $compiler = Join-Path $env:SystemRoot 'Microsoft.NET/Framework64/v4.0.30319/csc.exe'
    $icon = Join-Path $cache 'CompassLink.ico'
    & $powershell -NoProfile -NonInteractive -ExecutionPolicy Bypass -File (Join-Path $PSScriptRoot 'build-windows-icon.ps1') -OutputPath $icon
    Assert-Exit 'Build of the CompassLink icon'
    & $compiler /nologo /target:winexe /platform:x64 /optimize+ /codepage:65001 /reference:System.Windows.Forms.dll /reference:System.Drawing.dll "/win32icon:$icon" "/out:$stage/CompassLink.exe" (Join-Path $root 'pc/windows/desktop/Launcher.cs')
    Assert-Exit 'Compilation of the Windows launcher'

    [IO.Compression.ZipFile]::CreateFromDirectory($stage, $pendingZip, [IO.Compression.CompressionLevel]::Optimal, $false)
    if (Test-Path -LiteralPath $artifact) { [IO.File]::Replace($pendingZip, $artifact, [NullString]::Value) }
    else { [IO.File]::Move($pendingZip, $artifact) }
    Write-Output "Windows portable package: $artifact"
} finally {
    if (Test-Path -LiteralPath $stage) {
        $resolved = (Resolve-Path -LiteralPath $stage).Path
        $expectedParent = (Resolve-Path -LiteralPath $cache).Path
        if ((Split-Path $resolved -Parent) -ne $expectedParent -or (Split-Path $resolved -Leaf) -notmatch '^[a-f0-9]{32}$') {
            throw 'Refusing to clean a staging directory outside the release cache.'
        }
        Remove-Item -LiteralPath $resolved -Recurse -Force
    }
    [IO.File]::Delete($pendingZip)
}

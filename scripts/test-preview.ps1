#requires -Version 5.1
$ErrorActionPreference = 'Stop'
$root = Split-Path $PSScriptRoot -Parent
$dotnet = Join-Path $root '.tools/gamepad/dotnet/dotnet.exe'
$env:DOTNET_CLI_HOME = Join-Path $root '.tools'
$env:DOTNET_CLI_TELEMETRY_OPTOUT = '1'
$env:DOTNET_GENERATE_ASPNET_CERTIFICATE = 'false'
$node = (Get-Command node.exe -CommandType Application | Select-Object -First 1).Source
$build = Join-Path $root '.tools/preview-replay'
& $dotnet build (Join-Path $root 'tests/preview/MotionReplay.csproj') -c Release --artifacts-path $build `
    "-p:NodeExecutable=$node" "-p:RestoreConfigFile=$root/pc/windows/gamepad-host/NuGet.Config"
if ($LASTEXITCODE) { throw 'Preview replay build failed.' }
& $dotnet (Join-Path $build 'bin/MotionReplay/release/MotionReplay.dll')
if ($LASTEXITCODE) { throw 'Preview replay failed.' }

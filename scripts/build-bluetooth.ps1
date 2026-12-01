[CmdletBinding()]
param()
$ErrorActionPreference = 'Stop'
$root = Split-Path $PSScriptRoot -Parent
$project = Join-Path $root 'pc/windows/bluetooth-host/BluetoothHost.csproj'
$output = Join-Path $root '.tools/bluetooth-host'
$cached = Join-Path $root '.tools/gamepad/dotnet/dotnet.exe'
$dotnet = if (Test-Path -LiteralPath $cached) { $cached } else { (Get-Command dotnet.exe -ErrorAction Stop).Source }
$env:DOTNET_CLI_HOME = Join-Path $root '.tools'
$env:DOTNET_CLI_TELEMETRY_OPTOUT = '1'
$env:DOTNET_GENERATE_ASPNET_CERTIFICATE = 'false'
& $dotnet publish $project -c Release -r win-x64 --self-contained true -o $output
if ($LASTEXITCODE -ne 0) { throw 'Bluetooth helper build failed.' }
Write-Output "Bluetooth helper: $output"

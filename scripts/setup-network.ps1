[CmdletBinding(SupportsShouldProcess, ConfirmImpact = 'High')]
param(
    [ValidateSet('Inspect', 'Add', 'Remove')][string]$Action = 'Inspect',
    [ValidateRange(1, 65535)][int]$Port = 8766,
    [string]$InterfaceAlias,
    [switch]$AllowPublic,
    [switch]$Discovery
)

$ErrorActionPreference = 'Stop'
$group = 'CompassLink Secure Network'
$scope = if ($InterfaceAlias) { $InterfaceAlias } else { 'all-private' }
$sha = [Security.Cryptography.SHA256]::Create()
try {
    $scopeId = ([BitConverter]::ToString($sha.ComputeHash([Text.Encoding]::UTF8.GetBytes($scope)))).Replace('-', '').Substring(0, 16)
} finally { $sha.Dispose() }
$tcpName = "CompassLink-Secure-TCP-$Port-$scopeId"
$udpName = "CompassLink-Discovery-UDP-5353-$scopeId"
$rules = @(Get-NetFirewallRule -Group $group -ErrorAction SilentlyContinue)

if ($Action -eq 'Inspect') {
    Get-NetIPAddress -AddressFamily IPv4 | Where-Object { $_.IPAddress -ne '127.0.0.1' } |
        Select-Object InterfaceAlias, IPAddress, PrefixLength | Format-Table -AutoSize
    Get-NetConnectionProfile | Select-Object InterfaceAlias, NetworkCategory | Format-Table -AutoSize
    $listeners = @(Get-NetTCPConnection -LocalPort $Port -State Listen -ErrorAction SilentlyContinue)
    if ($listeners.Count) {
        $listeners | Select-Object LocalAddress, LocalPort, OwningProcess | Format-Table -AutoSize
    } else { Write-Output "No TCP listener on $Port." }
    if ($rules.Count) {
        $rules | Select-Object Name, Profile, Enabled, Direction, Action | Format-Table -AutoSize
    } else { Write-Output 'No CompassLink network firewall rules were found.' }
    Write-Output 'Enable local connections in CompassLink Settings. If discovery is blocked, scan the pairing QR code or try Bluetooth.'
    return
}

$principal = [Security.Principal.WindowsPrincipal]::new([Security.Principal.WindowsIdentity]::GetCurrent())
if (!$WhatIfPreference -and !$principal.IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)) {
    throw 'Run this action from an administrator PowerShell terminal.'
}

if ($Action -eq 'Remove') {
    foreach ($rule in $rules | Where-Object { $_.Name -eq $tcpName -or ($Discovery -and $_.Name -eq $udpName) }) {
        if ($PSCmdlet.ShouldProcess($rule.Name, 'Remove CompassLink firewall rule')) {
            Remove-NetFirewallRule -InputObject $rule -Confirm:$false
        }
    }
    return
}

if ($AllowPublic -and !$InterfaceAlias) {
    throw 'Specify the exact trusted adapter with -InterfaceAlias when using -AllowPublic.'
}
if ($InterfaceAlias -and !(Get-NetAdapter -IncludeHidden | Where-Object { $_.Name -eq $InterfaceAlias })) {
    throw "No adapter matches '$InterfaceAlias'. Run -Action Inspect for adapter names."
}
$bundledNode = Join-Path $PSScriptRoot 'runtime/node.exe'
$program = if (Test-Path -LiteralPath $bundledNode -PathType Leaf) {
    (Resolve-Path -LiteralPath $bundledNode).Path
} else { (Get-Command node.exe -CommandType Application).Source }
$params = @{
    Group = $group
    Direction = 'Inbound'
    Action = 'Allow'
    Profile = if ($AllowPublic) { @('Private', 'Public') } else { 'Private' }
    RemoteAddress = 'LocalSubnet'
    Program = $program
    Enabled = 'True'
}
if ($InterfaceAlias) { $params.InterfaceAlias = $InterfaceAlias }

function Add-CompassRule($Name, $DisplayName, $Protocol, $LocalPort) {
    if (!$PSCmdlet.ShouldProcess($Name, "Apply $Protocol firewall rule for port $LocalPort")) { return }
    $existing = Get-NetFirewallRule -Name $Name -ErrorAction SilentlyContinue
    if ($existing) {
        if ($existing.Group -ne $group) { throw "Firewall rule '$Name' is owned by another application." }
        $update = $params.Clone()
        $update.Remove('Group')
        Set-NetFirewallRule -Name $Name @update -NewDisplayName $DisplayName -Protocol $Protocol -LocalPort $LocalPort -Confirm:$false
    } else {
        New-NetFirewallRule -Name $Name @params -DisplayName $DisplayName -Protocol $Protocol -LocalPort $LocalPort -Confirm:$false | Out-Null
    }
    Get-NetFirewallRule -Name $Name | Select-Object Name, Profile, Enabled, Direction, Action
}

Add-CompassRule $tcpName 'CompassLink secure receiver' TCP $Port
if ($Discovery) { Add-CompassRule $udpName 'CompassLink local discovery' UDP @(5353, 8766) }

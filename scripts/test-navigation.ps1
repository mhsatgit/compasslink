param([string]$Serial, [switch]$Gyroscope, [switch]$VerifyPreview, [switch]$QrScanner, [switch]$ConnectionSettings)

$ErrorActionPreference = 'Stop'
. "$PSScriptRoot/toolchain.ps1"
$adb = Resolve-Adb
$device = if ($Serial) { @('-s', $Serial) } else { @('-d') }
$dump = '/data/local/tmp/compasslink-navigation.xml'

function Read-Screen {
    $result = & $adb @device shell uiautomator dump $dump 2>&1
    if ($LASTEXITCODE -ne 0 -or "$result" -notmatch 'dumped to') {
        throw "Cannot read a stable screen. $result"
    }
    [xml]$xml = (& $adb @device shell cat $dump) -join [Environment]::NewLine
    return $xml.SelectNodes('//node[@package="com.compasslink3d"]')
}

function Find-Action([string]$Label) {
    $nodes = Read-Screen
    $found = $nodes | Where-Object { $_.text -eq $Label -or $_.'content-desc' -eq $Label } | Select-Object -Last 1
    if (!$found) { throw "Expected '$Label'. Visible labels: $(($nodes.text | Where-Object { $_ }) -join ', ')" }
    return $found
}

function Tap([string]$Label) {
    $bounds = (Find-Action $Label).bounds
    if ($bounds -notmatch '^\[(\d+),(\d+)\]\[(\d+),(\d+)\]$') { throw "Invalid bounds for $Label" }
    $x = [int](([int]$Matches[1] + [int]$Matches[3]) / 2)
    $y = [int](([int]$Matches[2] + [int]$Matches[4]) / 2)
    & $adb @device shell input tap $x $y
    if ($LASTEXITCODE -ne 0) { throw "Tap failed for $Label" }
    Start-Sleep -Milliseconds 450
}

function Back {
    & $adb @device shell input keyevent 4
    Start-Sleep -Milliseconds 450
}

function Scroll-Connections([switch]$Up) {
    $scroll = Read-Screen | Where-Object { $_.scrollable -eq 'true' } | Select-Object -First 1
    if (!$scroll -or $scroll.bounds -notmatch '^\[(\d+),(\d+)\]\[(\d+),(\d+)\]$') {
        throw 'No scrollable Connections page is visible.'
    }
    $x = [int](([int]$Matches[1] + [int]$Matches[3]) / 2)
    $height = [int]$Matches[4] - [int]$Matches[2]
    $from = [int]([int]$Matches[2] + $height * $(if ($Up) { .30 } else { .70 }))
    $to = [int]([int]$Matches[2] + $height * $(if ($Up) { .70 } else { .30 }))
    & $adb @device shell input swipe $x $from $x $to 320
    if ($LASTEXITCODE -ne 0) { throw 'Scrolling Connections failed.' }
    Start-Sleep -Milliseconds 450
}

if ($ConnectionSettings) {
    [void](Find-Action 'Connections')
    for ($step = 0; $step -lt 3; $step++) {
        if (Read-Screen | Where-Object { $_.text -eq 'Play controller' }) { break }
        Scroll-Connections
    }
    [void](Find-Action 'Play controller')
    if (!(Read-Screen | Where-Object { $_.'content-desc' -like '*layout preview of*' })) {
        throw 'The controller layout preview is missing from Connections.'
    }
    for ($step = 0; $step -lt 3; $step++) {
        if (Read-Screen | Where-Object { $_.'content-desc' -eq 'Advanced connection settings' }) { break }
        Scroll-Connections -Up
    }
    Tap 'Advanced connection settings'
    Tap 'Connect by IP address'
    $fields = @(Read-Screen | Where-Object { $_.class -eq 'android.widget.EditText' })
    if ($fields.Count -ne 3 -or $fields[1].text -ne '8766') {
        throw 'Direct connect must show IP address, port 8766, and pairing code fields.'
    }
    Tap 'Cancel'
    Tap 'Advanced connection settings'
    Tap 'Legacy ADB'
    [void](Find-Action 'Legacy ADB')
    Tap 'Done'
    [void](Find-Action 'Scan QR code')
    for ($step = 0; $step -lt 3; $step++) {
        if (Read-Screen | Where-Object { $_.text -eq 'Connection help' }) { break }
        Scroll-Connections
    }
    Tap 'Connection help'
    Tap 'Bluetooth performance'
    [void](Find-Action 'Bluetooth may be less responsive or consistent for gaming. For smoother control, try Wi-Fi, a mobile hotspot, or USB tethering. USB tethering performed especially well during our testing.')
    Tap 'Done'
    Write-Output 'Passed Connections preview, direct IP form, Legacy ADB navigation and Bluetooth performance guidance.'
    return
}

if ($QrScanner) {
    # Start on Connect with camera permission already allowed in Android Settings.
    $arrow = [char]0x2192
    Tap 'Scan QR code'
    [void](Find-Action 'Scan PC pairing code')
    [void](Find-Action "Point the camera at the QR code in Devices $arrow Pair new phone on your PC.")
    Back
    [void](Find-Action 'Scan QR code')
    Tap 'Scan QR code'
    Tap 'Back to Connect'
    [void](Find-Action 'Scan QR code')
    Write-Output 'Passed in-task QR camera launch and both paths back to Connect.'
    return
}

if ($Gyroscope) {
    # Start on Connect in portrait. This draft is discarded at the end.
    $dot = [char]0xB7
    [void](Find-Action 'Scan QR code')
    Tap 'Controllers'
    Tap 'New profile'
    Tap 'Create'
    Tap 'Add control'
    Tap 'Gyroscope'
    Tap 'Open editor tools'
    Tap 'Input bindings'
    Tap 'Axis mappings'
    Tap "Pitch $dot 0 mappings"
    Tap 'Positive direction'
    Tap 'Add mapping'
    Tap 'Mouse movement'
    Tap 'X'
    Tap 'Cancel'
    [void](Find-Action 'Motion output')
    Back
    [void](Find-Action 'Unassigned')
    Tap 'Add mapping'
    Tap 'Mouse movement'
    Tap 'X'
    Tap 'Apply'
    [void](Find-Action "Mouse movement $dot X $dot +")
    Back
    Back
    [void](Find-Action "Pitch $dot 1 mapping")
    Back
    Back
    Tap 'Undo and redo'
    Tap 'Undo'
    Tap 'Input bindings'
    Tap 'Axis mappings'
    [void](Find-Action "Pitch $dot 0 mappings")
    Back
    Back
    Tap 'Undo and redo'
    Tap 'Redo'
    Tap 'Input bindings'
    Tap 'Axis mappings'
    [void](Find-Action "Pitch $dot 1 mapping")
    Back
    Back
    if ($VerifyPreview) {
        Tap 'Input bindings'
        Tap 'Calibration and live preview'
        Tap 'Set neutral'
        $preview = Read-Screen
        if (!($preview | Where-Object { $_.text -like '*Neutral set*' })) {
            throw 'The rotation sensor preview did not report a calibrated neutral pose.'
        }
        Tap 'Cancel'
        Back
        Write-Output 'Passed physical rotation-vector preview and neutral calibration.'
    }
    Tap 'Resume editing'
    Back
    Tap 'Discard'
    [void](Find-Action 'New profile')
    Back
    [void](Find-Action 'Scan QR code')
    Write-Output 'Passed gyroscope add, nested axis navigation, Cancel, Apply, undo, redo and draft discard.'
    return
}

# Start on Connect with the phone unlocked. Only the new, unsaved draft is discarded.
[void](Find-Action 'Scan QR code')
Tap 'Enter pairing code'
[void](Find-Action 'Case-sensitive pairing code')
Back
if (!(Read-Screen | Where-Object { $_.text -eq 'Scan QR code' })) { Back }
[void](Find-Action 'Scan QR code')
Tap 'Sensors'
[void](Find-Action 'Manage connection')
Back
[void](Find-Action 'Scan QR code')
Tap 'Controllers'
Tap 'Play'
[void](Find-Action 'Pause')
Back
[void](Find-Action 'Release All Inputs')
Tap 'Resume Play'
& $adb @device shell input keyevent 111
Tap 'End session'
Tap 'New profile'
Tap 'Create'
Tap 'Add control'
Tap 'Button'
Tap 'Open editor tools'
Tap 'Control properties'
Tap 'Position and size'
Back
if (!(Read-Screen | Where-Object { $_.text -eq 'Button behavior' })) { Back }
[void](Find-Action 'Input bindings')
Tap 'Button behavior'
[void](Find-Action 'Default activation mode')
Tap 'Hold'
Tap 'Toggle'
Tap 'Show mini mode switch during Play'
Tap 'Apply'
Tap 'Control properties'
Tap 'Button behavior'
[void](Find-Action 'Toggle')
if ((Find-Action 'Show mini mode switch during Play').checked -ne 'true') {
    throw 'The mini mode switch setting did not survive editor navigation.'
}
Tap 'Cancel'
Back
Tap 'Resume editing'
Back
Tap 'Keep editing'
Back
Tap 'Discard'
[void](Find-Action 'New profile')
Back
[void](Find-Action 'Scan QR code')
Write-Output 'Passed connection form, Sensors, Play, Back, Escape, Resume, Release All access, saved-in-draft button behavior and draft discard.'

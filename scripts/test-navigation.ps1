param([string]$Serial, [switch]$Gyroscope, [switch]$VerifyPreview, [switch]$QrScanner, [switch]$ConnectionSettings, [switch]$EditorGeometry, [switch]$ButtonSettings)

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

function Find-Action([string]$Label, [switch]$StartsWith) {
    $nodes = Read-Screen
    $found = $nodes | Where-Object {
        if ($StartsWith) { $_.text -like "$Label*" -or $_.'content-desc' -like "$Label*" }
        else { $_.text -eq $Label -or $_.'content-desc' -eq $Label }
    } | Select-Object -Last 1
    if (!$found) { throw "Expected '$Label'. Visible labels: $(($nodes.text | Where-Object { $_ }) -join ', ')" }
    return $found
}

function Find-Bounds([string]$Label, [switch]$StartsWith) {
    $bounds = (Find-Action $Label -StartsWith:$StartsWith).bounds
    if ($bounds -notmatch '^\[(\d+),(\d+)\]\[(\d+),(\d+)\]$') { throw "Invalid bounds for $Label" }
    return ,([int[]]@($Matches[1], $Matches[2], $Matches[3], $Matches[4]))
}

function Tap([string]$Label, [switch]$StartsWith) {
    $bounds = Find-Bounds $Label -StartsWith:$StartsWith
    $x = [int](($bounds[0] + $bounds[2]) / 2)
    $y = [int](($bounds[1] + $bounds[3]) / 2)
    & $adb @device shell input tap $x $y
    if ($LASTEXITCODE -ne 0) { throw "Tap failed for $Label" }
    Start-Sleep -Milliseconds 450
}

function Back {
    & $adb @device shell input keyevent 4
    Start-Sleep -Milliseconds 450
}

if ($EditorGeometry) {
    # A blank draft has one control at the first editor placement. All gestures are relative to the canvas.
    Tap 'Controllers'
    Tap 'New profile'
    Tap 'Create'
    Tap 'Add control'
    Tap 'Button'
    $area = Find-Bounds 'Controller layout canvas'
    $w = $area[2] - $area[0]
    $h = $area[3] - $area[1]
    $rawDensity = (& $adb @device shell wm density | Select-String 'density:\s*(\d+)' | Select-Object -Last 1)
    if (!$rawDensity -or $w -le 0 -or $h -le 0) { throw 'The editor canvas or device density is unavailable.' }
    $density = [double]$rawDensity.Matches[0].Groups[1].Value / 160
    $originX = [int]($area[0] + .48 * $w)
    $originY = [int]($area[1] + .52 * $h)
    $centerX = [int]($originX + .12 * $w)
    $centerY = [int]($originY + .08 * $h)
    $before = Find-Bounds 'Delete Button'
    & $adb @device shell input swipe $originX $originY $centerX $centerY 325
    $moved = Find-Bounds 'Delete Button'
    if ($moved[0] -le $before[0] -or $moved[1] -le $before[1]) { throw 'Dragging did not move the control.' }

    $halfWidth = [Math]::Max(.14 * $w, 48 * $density) / 2
    $halfHeight = [Math]::Max(.30 * $h, 48 * $density) / 2
    $resizeX = [int]($centerX + $halfWidth - 10 * $density)
    $resizeY = [int]($centerY + $halfHeight - 10 * $density)
    & $adb @device shell input swipe $resizeX $resizeY ([int]($resizeX + .08 * $w)) $resizeY 325
    $resized = Find-Bounds 'Delete Button'
    if ($resized[0] -ge $moved[0]) { throw 'Dragging the resize handle did not widen the control.' }

    $rotateY = [int]($centerY - $halfHeight + 10 * $density)
    & $adb @device shell input swipe $centerX $rotateY ([int]($centerX + .16 * $w)) $centerY 325
    $rotated = Find-Bounds 'Delete Button'
    if (($rotated -join ',') -eq ($resized -join ',')) { throw 'Dragging the rotation handle did not rotate the control.' }

    Tap 'Open editor tools'
    Tap 'Undo and redo'
    Tap 'Undo'
    Tap 'Resume editing'
    if (((Find-Bounds 'Delete Button') -join ',') -ne ($resized -join ',')) { throw 'Undo did not restore the previous geometry.' }
    Tap 'Open editor tools'
    Tap 'Undo and redo'
    Tap 'Redo'
    Tap 'Resume editing'
    if (((Find-Bounds 'Delete Button') -join ',') -ne ($rotated -join ',')) { throw 'Redo did not restore the rotated geometry.' }
    Tap 'Delete Button'
    if (Read-Screen | Where-Object { $_.'content-desc' -eq 'Delete Button' }) { throw 'The deleted control remains on the canvas.' }
    Tap 'Open editor tools'
    Tap 'Undo and redo'
    Tap 'Undo'
    Tap 'Resume editing'
    [void](Find-Action 'Delete Button')
    Back
    Tap 'Discard'
    [void](Find-Action 'New profile')
    Back
    [void](Find-Action 'Scan QR code')
    Write-Output 'Passed canvas move, resize, rotate, delete, geometry undo/redo and draft discard.'
    return
}

function Scroll-Screen([switch]$Up) {
    $scroll = Read-Screen | Where-Object { $_.scrollable -eq 'true' } | Select-Object -First 1
    if (!$scroll -or $scroll.bounds -notmatch '^\[(\d+),(\d+)\]\[(\d+),(\d+)\]$') {
        throw 'No scrollable page is visible.'
    }
    $x = [int](([int]$Matches[1] + [int]$Matches[3]) / 2)
    $height = [int]$Matches[4] - [int]$Matches[2]
    $from = [int]([int]$Matches[2] + $height * $(if ($Up) { .30 } else { .70 }))
    $to = [int]([int]$Matches[2] + $height * $(if ($Up) { .70 } else { .30 }))
    & $adb @device shell input swipe $x $from $x $to 320
    if ($LASTEXITCODE -ne 0) { throw 'Scrolling the current screen failed.' }
    Start-Sleep -Milliseconds 450
}

function Reveal-Action([string]$Label, [switch]$StartsWith) {
    for ($step = 0; $step -lt 3; $step++) {
        if (Read-Screen | Where-Object {
            if ($StartsWith) { $_.text -like "$Label*" }
            else { $_.text -eq $Label }
        }) { return }
        Scroll-Screen
    }
    [void](Find-Action $Label -StartsWith:$StartsWith)
}

if ($ConnectionSettings) {
    [void](Find-Action 'Connections')
    for ($step = 0; $step -lt 3; $step++) {
        if (Read-Screen | Where-Object { $_.text -eq 'Play controller' }) { break }
        Scroll-Screen
    }
    [void](Find-Action 'Play controller')
    if (!(Read-Screen | Where-Object { $_.'content-desc' -like '*layout preview of*' })) {
        throw 'The controller layout preview is missing from Connections.'
    }
    for ($step = 0; $step -lt 3; $step++) {
        if (Read-Screen | Where-Object { $_.'content-desc' -eq 'Advanced connection settings' }) { break }
        Scroll-Screen -Up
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
        Scroll-Screen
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
        Tap 'Set neutral' -StartsWith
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
if ($ButtonSettings) {
    Tap 'Controllers'
} else {
    [void](Find-Action 'Scan QR code')
    Tap 'Enter pairing code'
    [void](Find-Action 'Case-sensitive pairing code')
    Back
    if (!(Read-Screen | Where-Object { $_.text -eq 'Scan QR code' })) { Back }
    [void](Find-Action 'Scan QR code')
    Tap 'Sensors'
    if (Read-Screen | Where-Object { $_.text -eq 'Connections' }) { Tap 'Sensors' }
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
}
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
Tap 'Vibrate when latching or unlatching'
Tap 'Apply'
Tap 'Control properties'
Tap 'Button behavior'
[void](Find-Action 'Toggle')
if ((Find-Action 'Show mini mode switch during Play').checked -ne 'true') {
    throw 'The mini mode switch setting did not survive editor navigation.'
}
if ((Find-Action 'Vibrate when latching or unlatching').checked -ne 'true') {
    throw 'The per-button haptic setting did not survive editor navigation.'
}
Tap 'Cancel'
Back
Tap 'Input bindings'
Tap 'Press' -StartsWith
Tap 'Mouse button'
Tap 'RIGHT'
Tap 'Input bindings'
$press = Find-Action 'Press' -StartsWith
if ($press.text -notlike '*Mouse right*') { throw 'The right mouse binding did not survive editor navigation.' }
Back
Tap 'Button behavior'
Reveal-Action 'Move cursor while pressing'
Tap 'Move cursor while pressing'
Reveal-Action 'Drag cursor sensitivity' -StartsWith
Reveal-Action 'Invert horizontal drag'
Tap 'Invert horizontal drag'
Tap 'Apply'
Tap 'Control properties'
Tap 'Button behavior'
Reveal-Action 'Move cursor while pressing'
$dragEnabled = (Find-Action 'Move cursor while pressing').checked -eq 'true'
Reveal-Action 'Invert horizontal drag'
if (!$dragEnabled -or (Find-Action 'Invert horizontal drag').checked -ne 'true') {
    throw 'The mouse drag settings did not survive editor navigation.'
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
Write-Output 'Passed navigation, Release All access, in-draft Hold/Toggle, haptics, mouse drag settings and draft discard.'

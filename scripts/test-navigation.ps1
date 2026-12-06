param(
    [string]$Serial, [switch]$Gyroscope, [switch]$VerifyPreview, [switch]$QrScanner,
    [switch]$ConnectionSettings, [switch]$EditorGeometry, [switch]$ButtonSettings,
    [switch]$PackagedFlow, [string]$EvidenceDirectory
)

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

function Reveal-Action([string]$Label, [switch]$StartsWith, [switch]$Up) {
    for ($step = 0; $step -lt 8; $step++) {
        if (Read-Screen | Where-Object {
            if ($StartsWith) { $_.text -like "$Label*" }
            else { $_.text -eq $Label }
        }) { return }
        Scroll-Screen -Up:$Up
    }
    [void](Find-Action $Label -StartsWith:$StartsWith)
}

function Capture-Phase([string]$Name) {
    if (!$EvidenceDirectory) { return }
    [void][IO.Directory]::CreateDirectory($EvidenceDirectory)
    $path = Join-Path (Resolve-Path -LiteralPath $EvidenceDirectory).Path "$Name.png"
    $capture = Start-Process -FilePath $adb -ArgumentList ($device + @('exec-out', 'screencap', '-p')) `
        -RedirectStandardOutput $path -PassThru -Wait -WindowStyle Hidden
    if ($capture.ExitCode) { throw "Could not capture $Name." }
}

if ($PackagedFlow) {
    if (!$Serial) { throw 'Pass the phone serial when testing the packaged receiver.' }
    $dashboard = 'http://127.0.0.1:8000'
    if (& $adb @device reverse --list) { throw 'Remove ADB port forwarding before checking secure IP transport.' }
    for ($attempt = 0; $attempt -lt 20; $attempt++) {
        $devices = Invoke-RestMethod "$dashboard/api/devices"
        if ($devices.active.transport -eq 'network') { break }
        Start-Sleep -Seconds 1
    }
    if ($devices.active.transport -ne 'network') { throw 'Open Connect and select the saved PC using the secure IP connection.' }
    if ($EvidenceDirectory) {
        Reveal-Action 'Connections' -Up
        Capture-Phase 'android-connected'
    }
    Tap 'Sensors'
    Tap 'Start streaming'
    try {
        $initial = Invoke-RestMethod "$dashboard/api/state"
        Start-Sleep -Seconds 2
        $next = Invoke-RestMethod "$dashboard/api/state"
        if (!$next.connected -or $next.count -le $initial.count -or $null -eq $next.age -or $next.age -gt 1) {
            throw 'The packaged receiver did not receive fresh physical sensor samples.'
        }
        Write-Output "Secure sensor streaming passed. Samples increased from $($initial.count) to $($next.count)."
        Capture-Phase 'android-sensors'
    } finally {
        # The continuously updated sensor labels prevent an idle hierarchy dump during streaming.
        & $adb @device shell input keyevent KEYCODE_HOME
        & $adb @device shell am start -W -n com.compasslink3d/.MainActivity | Out-Null
    }
    [void](Find-Action 'Start streaming')
    Write-Output 'Backgrounding Android stopped live streaming.'
    Tap 'Controllers'
    Capture-Phase 'android-controller-library'
    Tap 'Play'
    [void](Find-Action 'Pause')
    $controller = (Invoke-RestMethod "$dashboard/api/state").controller
    if (!$controller.active -or !$controller.profileRevision -or $controller.connectionMode -ne 'network') {
        throw 'Play did not synchronize a controller profile with the secure packaged receiver.'
    }
    Capture-Phase 'android-play'
    Back
    Tap 'Release All Inputs'
    [void](Find-Action 'Windows confirmed that all inputs were released. The controller is paused.')
    Capture-Phase 'android-release-all'
    Tap 'End session'
    Tap 'Connect'
    Write-Output 'Packaged Android to Windows play, pause and confirmed release passed.'
    return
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
    $required = @('PC IPv4 address', 'Port', 'Case-sensitive pairing code')
    $visible = @()
    $defaultPort = $false
    for ($step = 0; $step -lt 3; $step++) {
        $form = Read-Screen
        $visible += $form.text
        $defaultPort = $defaultPort -or ($null -ne ($form | Where-Object { $_.class -eq 'android.widget.EditText' -and $_.text -eq '8766' }))
        if ($defaultPort -and !($required | Where-Object { $_ -notin $visible })) { break }
        if ($step -lt 2) { Scroll-Screen }
    }
    if (!$defaultPort -or ($required | Where-Object { $_ -notin $visible })) {
        throw "The direct IP form must expose all three fields and port 8766. Observed: $(($visible | Where-Object { $_ } | Select-Object -Unique) -join ', ')"
    }
    Capture-Phase 'android-direct-ip'
    Tap 'Cancel'
    Tap 'Advanced connection settings'
    Tap 'Legacy ADB'
    [void](Find-Action 'Legacy ADB')
    Tap 'Done'
    [void](Find-Action 'Scan QR code')
    Reveal-Action 'Connection help'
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

if ($Gyroscope -or $VerifyPreview) {
    # Start on Connect in portrait. This draft is discarded at the end.
    $dot = [char]0xB7
    [void](Find-Action 'Scan QR code')
    Tap 'Controllers'
    Tap 'New profile'
    Tap 'Create'
    Tap 'Add control'
    Reveal-Action 'Gyroscope'
    Tap 'Gyroscope'
    Tap 'Open editor tools'
    if ($Gyroscope) {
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
        Write-Output 'Passed gyroscope add, nested axis navigation, Cancel, Apply, undo and redo.'
    }
    if ($VerifyPreview) {
        Tap 'Input bindings'
        Tap 'Calibration and live preview'
        Reveal-Action 'Set neutral'
        Tap 'Set neutral'
        $preview = Read-Screen
        if (!($preview | Where-Object { $_.text -cmatch 'Neutral set( for this sensor session)?\s*Neutral -?\d' })) {
            throw 'The rotation sensor preview did not report a calibrated neutral pose.'
        }
        Capture-Phase 'android-motion-calibration'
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
    Write-Output 'Passed gyroscope editor draft discard.'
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

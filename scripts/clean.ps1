param([switch]$BuildCaches)

$ErrorActionPreference = 'Stop'
$projectRoot = [System.IO.Path]::GetFullPath((Split-Path $PSScriptRoot -Parent))
$projectPrefix = $projectRoot.TrimEnd('\') + '\'

# Background builds and IDE syncs should be stopped before running cleanup.
$targets = @(
    'android/app/build/generated',
    'android/app/build/intermediates',
    'android/app/build/kotlin',
    'android/app/build/tmp',
    'android/app/build/reports'
)
if ($BuildCaches) {
    $targets = @(
        '.gradle', '.kotlin', 'android/.gradle', 'android/.kotlin',
        'android/.externalNativeBuild', 'android/.cxx', 'android/app/.externalNativeBuild',
        'android/app/.cxx', 'android/build', 'android/app/build'
    )
}
# Runtime helpers are published under .tools. Only remove SDK output from the known projects.
foreach ($project in @('desktop', 'bluetooth-host', 'gamepad-host')) {
    $targets += "pc/windows/$project/bin", "pc/windows/$project/obj"
}
$freed = 0
foreach ($relativePath in $targets) {
    $target = [System.IO.Path]::GetFullPath((Join-Path $projectRoot $relativePath))
    if (!$target.StartsWith($projectPrefix, [System.StringComparison]::OrdinalIgnoreCase)) {
        throw "Cleanup target escaped the project: $target"
    }
    if (!(Test-Path -LiteralPath $target)) { continue }
    # Never follow a junction or symbolic link out of the workspace during cleanup.
    $ancestor = $target
    while ($ancestor -ne $projectRoot) {
        $entry = Get-Item -LiteralPath $ancestor -Force
        if ($entry.Attributes -band [System.IO.FileAttributes]::ReparsePoint) {
            throw "Refusing to clean a linked path: $ancestor"
        }
        $ancestor = Split-Path $ancestor -Parent
    }
    $children = @(Get-ChildItem -LiteralPath $target -Force -Recurse -ErrorAction Stop)
    if ($children | Where-Object { $_.Attributes -band [System.IO.FileAttributes]::ReparsePoint }) {
        throw "Refusing to clean a directory containing links: $target"
    }
    $freed += ($children | Where-Object { !$_.PSIsContainer } | Measure-Object -Property Length -Sum).Sum
    Remove-Item -LiteralPath $target -Recurse -Force
    Write-Host "Removed $relativePath"
}

Write-Host ('Freed: {0:N2} MiB' -f ($freed / 1MB))

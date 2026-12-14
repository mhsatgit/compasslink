param([Parameter(Mandatory = $true)][string]$OutputPath)
$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.Drawing

# Generate native-size PNG frames so shortcuts and the taskbar stay sharp at high DPI.
function New-CompassIconFrame([int]$Size) {
    $bitmap = [Drawing.Bitmap]::new($Size, $Size)
    $draw = [Drawing.Graphics]::FromImage($bitmap)
    $png = [IO.MemoryStream]::new()
    $red = [Drawing.ColorTranslator]::FromHtml('#FF3931')
    $accent = [Drawing.SolidBrush]::new($red)
    $rim = [Drawing.Pen]::new([Drawing.ColorTranslator]::FromHtml('#6E6E76'), 2.5)
    $arc = [Drawing.Pen]::new($red, 3)
    $background = [Drawing.SolidBrush]::new([Drawing.ColorTranslator]::FromHtml('#101012'))
    try {
        $draw.SmoothingMode = [Drawing.Drawing2D.SmoothingMode]::AntiAlias
        $draw.ScaleTransform(($Size / 64.0), ($Size / 64.0))
        $draw.FillEllipse($background, 1, 1, 62, 62)
        $draw.DrawEllipse($rim, 3, 3, 58, 58)
        $draw.DrawArc($arc, 3, 3, 58, 58, 180, 90)
        $left = [Drawing.Point]::new(24, 24)
        $right = [Drawing.Point]::new(40, 40)
        $draw.FillPolygon($accent, [Drawing.Point[]]@([Drawing.Point]::new(49, 9), $right, $left))
        $draw.FillPolygon([Drawing.Brushes]::WhiteSmoke, [Drawing.Point[]]@([Drawing.Point]::new(15, 55), $left, $right))
        $bitmap.Save($png, [Drawing.Imaging.ImageFormat]::Png)
        return ,$png.ToArray()
    } finally {
        $background.Dispose()
        $arc.Dispose()
        $rim.Dispose()
        $accent.Dispose()
        $png.Dispose()
        $draw.Dispose()
        $bitmap.Dispose()
    }
}

$sizes = @(16, 20, 24, 32, 40, 48, 64, 128, 256)
$frames = foreach ($size in $sizes) { New-CompassIconFrame $size }
$writer = [IO.BinaryWriter]::new([IO.File]::Create($OutputPath))
try {
    $writer.Write([uint16]0)
    $writer.Write([uint16]1)
    $writer.Write([uint16]$sizes.Count)
    $offset = 6 + 16 * $sizes.Count
    for ($index = 0; $index -lt $sizes.Count; $index++) {
        $side = $sizes[$index] % 256
        $writer.Write([byte[]]@($side, $side, 0, 0, 1, 0, 32, 0))
        $writer.Write([int]$frames[$index].Length)
        $writer.Write([int]$offset)
        $offset += $frames[$index].Length
    }
    foreach ($frame in $frames) { $writer.Write([byte[]]$frame) }
} finally { $writer.Dispose() }

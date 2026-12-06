param([Parameter(Mandatory = $true)][string]$OutputPath)
$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.Drawing
$bitmap = New-Object Drawing.Bitmap(48,48)
$draw = [Drawing.Graphics]::FromImage($bitmap)
$png = New-Object IO.MemoryStream
try {
    $draw.SmoothingMode = [Drawing.Drawing2D.SmoothingMode]::AntiAlias
    $draw.FillRectangle((New-Object Drawing.SolidBrush([Drawing.ColorTranslator]::FromHtml('#101012'))),0,0,48,48)
    $red = [Drawing.Point[]]@((New-Object Drawing.Point(34,10)),(New-Object Drawing.Point(27,29)),(New-Object Drawing.Point(13,37)),(New-Object Drawing.Point(20,18)))
    $white = [Drawing.Point[]]@($red[2],$red[3],$red[1])
    $draw.FillPolygon((New-Object Drawing.SolidBrush([Drawing.ColorTranslator]::FromHtml('#FF3B4E'))),$red)
    $draw.FillPolygon([Drawing.Brushes]::WhiteSmoke,$white)
    $bitmap.Save($png,[Drawing.Imaging.ImageFormat]::Png)
    $writer = New-Object IO.BinaryWriter([IO.File]::Create($OutputPath))
    try {
        $writer.Write([byte[]]@(0,0,1,0,1,0,48,48,0,0,1,0,32,0))
        $writer.Write([int]$png.Length)
        $writer.Write([int]22)
        $writer.Write($png.ToArray())
    } finally { $writer.Dispose() }
} finally { $png.Dispose(); $draw.Dispose(); $bitmap.Dispose() }

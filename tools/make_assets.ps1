# Generates drtsTV launcher icons and TV banner (System.Drawing, ASCII only).
Add-Type -AssemblyName System.Drawing

$root = Join-Path $PSScriptRoot "..\app\src\main\res"
$accent = [System.Drawing.Color]::FromArgb(255, 62, 166, 255)
$bg = [System.Drawing.Color]::FromArgb(255, 11, 13, 16)
$card = [System.Drawing.Color]::FromArgb(255, 21, 24, 28)
$textCol = [System.Drawing.Color]::FromArgb(255, 241, 243, 245)

function New-RoundRect($x, $y, $w, $h, $r) {
    $p = New-Object System.Drawing.Drawing2D.GraphicsPath
    $d = $r * 2
    $p.AddArc([float]$x, [float]$y, [float]$d, [float]$d, 180, 90)
    $p.AddArc([float]($x + $w - $d), [float]$y, [float]$d, [float]$d, 270, 90)
    $p.AddArc([float]($x + $w - $d), [float]($y + $h - $d), [float]$d, [float]$d, 0, 90)
    $p.AddArc([float]$x, [float]($y + $h - $d), [float]$d, [float]$d, 90, 90)
    $p.CloseFigure()
    return $p
}

function Save-Png($bmp, $path) {
    $dir = Split-Path $path -Parent
    if (!(Test-Path $dir)) { New-Item -ItemType Directory -Path $dir -Force | Out-Null }
    $bmp.Save($path, [System.Drawing.Imaging.ImageFormat]::Png)
    $bmp.Dispose()
}

# ---- launcher icon ----
function New-Icon($size, $path) {
    $bmp = New-Object System.Drawing.Bitmap($size, $size)
    $g = [System.Drawing.Graphics]::FromImage($bmp)
    $g.SmoothingMode = [System.Drawing.Drawing2D.SmoothingMode]::AntiAlias
    $g.Clear([System.Drawing.Color]::Transparent)

    $pad = $size * 0.04
    $bgPath = New-RoundRect $pad $pad ($size - 2 * $pad) ($size - 2 * $pad) ($size * 0.22)
    $bgBrush = New-Object System.Drawing.SolidBrush($bg)
    $g.FillPath($bgBrush, $bgPath)

    # TV body
    $tw = $size * 0.70; $th = $size * 0.46
    $tx = ($size - $tw) / 2; $ty = $size * 0.20
    $tvPath = New-RoundRect $tx $ty $tw $th ($size * 0.07)
    $accentPen = New-Object System.Drawing.Pen($accent, [float]($size * 0.055))
    $accentPen.LineJoin = [System.Drawing.Drawing2D.LineJoin]::Round
    $g.DrawPath($accentPen, $tvPath)

    # play triangle inside
    $pts = @(
        (New-Object System.Drawing.PointF([float]($size * 0.44), [float]($size * 0.33))),
        (New-Object System.Drawing.PointF([float]($size * 0.62), [float]($size * 0.43))),
        (New-Object System.Drawing.PointF([float]($size * 0.44), [float]($size * 0.53)))
    )
    $accentBrush = New-Object System.Drawing.SolidBrush($accent)
    $g.FillPolygon($accentBrush, $pts)

    # stand
    $sw = $size * 0.10
    $g.FillRectangle($accentBrush, [float](($size - $sw) / 2), [float]($size * 0.66), [float]$sw, [float]($size * 0.05))
    $bw = $size * 0.34
    $g.FillRectangle($accentBrush, [float](($size - $bw) / 2), [float]($size * 0.71), [float]$bw, [float]($size * 0.05))

    # antenna
    $antPen = New-Object System.Drawing.Pen($textCol, [float]($size * 0.035))
    $antPen.StartCap = [System.Drawing.Drawing2D.LineCap]::Round
    $antPen.EndCap = [System.Drawing.Drawing2D.LineCap]::Round
    $g.DrawLine($antPen, [float]($size * 0.38), [float]($size * 0.11), [float]($size * 0.50), [float]($size * 0.20))
    $g.DrawLine($antPen, [float]($size * 0.62), [float]($size * 0.11), [float]($size * 0.50), [float]($size * 0.20))

    Save-Png $bmp $path
}

$dens = @{ "mdpi" = 48; "hdpi" = 72; "xhdpi" = 96; "xxhdpi" = 144; "xxxhdpi" = 192 }
foreach ($k in $dens.Keys) {
    New-Icon $dens[$k] (Join-Path $root "mipmap-$k\ic_launcher.png")
}

# ---- TV banner 640x360 (320x180dp xhdpi) ----
$w = 640; $h = 360
$bmp = New-Object System.Drawing.Bitmap($w, $h)
$g = [System.Drawing.Graphics]::FromImage($bmp)
$g.SmoothingMode = [System.Drawing.Drawing2D.SmoothingMode]::AntiAlias
$rect = New-Object System.Drawing.Rectangle(0, 0, $w, $h)
$lg = New-Object System.Drawing.Drawing2D.LinearGradientBrush($rect, [System.Drawing.Color]::FromArgb(255, 11, 13, 16), [System.Drawing.Color]::FromArgb(255, 27, 39, 52), 90.0)
$g.FillRectangle($lg, $rect)

$tw = 190; $th = 128; $tx = 60; $ty = 100
$tvPath = New-RoundRect $tx $ty $tw $th 18
$accentPen = New-Object System.Drawing.Pen($accent, 12)
$accentPen.LineJoin = [System.Drawing.Drawing2D.LineJoin]::Round
$g.DrawPath($accentPen, $tvPath)
$accentBrush = New-Object System.Drawing.SolidBrush($accent)
$pts = @(
    (New-Object System.Drawing.PointF(130, 140)),
    (New-Object System.Drawing.PointF(184, 164)),
    (New-Object System.Drawing.PointF(130, 188))
)
$g.FillPolygon($accentBrush, $pts)
$g.FillRectangle($accentBrush, 137, 244, 36, 14)
$g.FillRectangle($accentBrush, 108, 258, 94, 14)

$font = New-Object System.Drawing.Font("Segoe UI", 56, [System.Drawing.FontStyle]::Bold, [System.Drawing.GraphicsUnit]::Pixel)
$tbBrush = New-Object System.Drawing.SolidBrush($textCol)
$g.DrawString("drtsTV", $font, $tbBrush, 292, 132)

Save-Png $bmp (Join-Path $root "drawable-xhdpi\banner.png")
Write-Output "icons and banner written"

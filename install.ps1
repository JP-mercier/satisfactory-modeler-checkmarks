# Installs (or re-installs after a Steam update) the checkmark overlay into Satisfactory Modeler.
#   .\install.ps1                 copy checkmarks.jar into the Modeler and point its launcher at it
#   .\install.ps1 -Uninstall      point the launcher back at the original jar and remove checkmarks.jar
#   .\install.ps1 -Build          rebuild checkmarks.jar from src first (needs a JDK 21+ on PATH)
#   .\install.ps1 -Path "D:\Games\Satisfactory Modeler"   use this install folder instead of searching Steam
param([switch]$Uninstall, [switch]$Build, [string]$Path)
$ErrorActionPreference = 'Stop'
$here = $PSScriptRoot

function Find-Modeler {
    $roots = @()
    foreach ($key in 'HKCU:\Software\Valve\Steam', 'HKLM:\SOFTWARE\WOW6432Node\Valve\Steam', 'HKLM:\SOFTWARE\Valve\Steam') {
        try {
            $p = Get-ItemProperty $key -ErrorAction Stop
            foreach ($v in $p.SteamPath, $p.InstallPath) { if ($v) { $roots += ($v -replace '/', '\') } }
        } catch {}
    }
    $roots += 'C:\Program Files (x86)\Steam'
    $libs = @()
    foreach ($r in ($roots | Select-Object -Unique)) {
        $libs += $r
        $vdf = [IO.Path]::Combine($r, 'steamapps', 'libraryfolders.vdf')
        if (Test-Path -LiteralPath $vdf) {
            foreach ($m in [regex]::Matches((Get-Content $vdf -Raw), '"path"\s+"([^"]+)"')) {
                $libs += ($m.Groups[1].Value -replace '\\\\', '\')
            }
        }
    }
    foreach ($l in ($libs | Select-Object -Unique)) {
        # Libraries can point at drives that are no longer there: no Join-Path (it throws on those)
        $dir = [IO.Path]::Combine($l, 'steamapps', 'common', 'Satisfactory Modeler')
        if (Test-Path -LiteralPath ([IO.Path]::Combine($dir, 'app', 'satisfactory_modeler.cfg'))) { return $dir }
    }
    return $null
}

if (-not $Path) { $Path = Find-Modeler }
if (-not $Path -or -not (Test-Path (Join-Path $Path 'app\satisfactory_modeler.cfg'))) {
    throw 'Satisfactory Modeler not found. Run again with -Path "<folder that contains satisfactory_modeler.exe>".'
}
$app = Join-Path $Path 'app'
$cfg = Join-Path $app 'satisfactory_modeler.cfg'
"Satisfactory Modeler: $Path"

if ($Uninstall) {
    $text = Get-Content $cfg -Raw
    $text = $text -replace 'app\.mainjar=.*', 'app.mainjar=$APPDIR\satisfactory_modeler.jar'
    Set-Content $cfg $text -NoNewline
    Remove-Item (Join-Path $app 'checkmarks.jar') -ErrorAction SilentlyContinue
    'Uninstalled. checkmarks.txt (saved ticks) was left in the Modeler folder.'
    return
}

$jar = Join-Path $here 'checkmarks.jar'
if ($Build -or -not (Test-Path $jar)) {
    $classes = Join-Path $here 'classes'
    Remove-Item $classes -Recurse -Force -ErrorAction SilentlyContinue
    javac --release 21 -d $classes (Get-ChildItem (Join-Path $here 'src') -Recurse -Filter *.java).FullName
    if ($LASTEXITCODE -ne 0) { throw 'javac failed' }
    jar --create --file $jar --manifest (Join-Path $here 'manifest.txt') -C $classes .
    if ($LASTEXITCODE -ne 0) { throw 'jar failed' }
    Remove-Item $classes -Recurse -Force
}

Copy-Item $jar (Join-Path $app 'checkmarks.jar') -Force
$text = Get-Content $cfg -Raw
if ($text -notmatch 'checkmarks\.jar') {
    $text = $text -replace 'app\.mainjar=.*', 'app.mainjar=$APPDIR\checkmarks.jar'
    Set-Content $cfg $text -NoNewline
}
'Installed. Restart Satisfactory Modeler.'

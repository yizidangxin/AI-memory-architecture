[CmdletBinding()]
param(
    [string]$Destination,
    [switch]$IncludeReports
)

# Source backup. Never deletes anything; refuses to overwrite an existing destination.
# Default destination: a sibling folder named "<project>_backup_yyyyMMdd_HHmm".
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot

if (-not $Destination) {
    $stamp = Get-Date -Format 'yyyyMMdd_HHmm'
    $name = (Split-Path $root -Leaf) + '_backup_' + $stamp
    $Destination = Join-Path (Split-Path $root -Parent) $name
}
if (Test-Path $Destination) { throw "backup destination already exists: $Destination" }
New-Item -ItemType Directory -Force $Destination | Out-Null

$items = @('src', 'test', 'config', 'integration', 'scripts', 'data', 'pom.xml')
foreach ($item in $items) {
    $source = Join-Path $root $item
    if (Test-Path $source) {
        Copy-Item -LiteralPath $source -Destination $Destination -Recurse -Force
    }
}

# Root documents and the offline gson jar
Get-ChildItem $root -File | Where-Object {
    $_.Extension -in '.md', '.txt', '.jar'
} | ForEach-Object {
    Copy-Item -LiteralPath $_.FullName -Destination $Destination -Force
}

if ($IncludeReports) {
    $reports = Join-Path $root 'build/reports'
    if (Test-Path $reports) {
        $target = Join-Path $Destination 'build/reports'
        New-Item -ItemType Directory -Force $target | Out-Null
        Copy-Item -LiteralPath (Join-Path $reports '*') -Destination $target -Recurse -Force
    }
}

$files = @(Get-ChildItem $Destination -Recurse -File)
$bytes = ($files | Measure-Object -Property Length -Sum).Sum
Write-Host ("backup created: {0}" -f $Destination)
Write-Host ("files={0} size={1:N1} MB" -f $files.Count, ($bytes / 1MB))
exit 0

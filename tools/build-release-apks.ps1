[CmdletBinding()]
param(
    [switch]$SkipClean
)

$ErrorActionPreference = 'Stop'
if (-not $env:ANDROID_HOME) { throw 'Load tools/enter-android-env.ps1 first.' }

$repoRoot = Split-Path -Parent $PSScriptRoot
Push-Location $repoRoot
try {
    $gradleArgs = @()
    if (-not $SkipClean) { $gradleArgs += ':app:clean' }
    $gradleArgs += ':app:assembleRelease'
    $gradleArgs += '-PftsSplitApks=true'
    $gradleArgs += '--no-daemon'

    Write-Host "Running: ./gradlew.bat $($gradleArgs -join ' ')"
    & .\gradlew.bat @gradleArgs
    if ($LASTEXITCODE -ne 0) { throw 'Release APK build failed.' }

    $releaseDir = Join-Path $repoRoot 'app\build\outputs\apk\release'
    $apks = Get-ChildItem -Path $releaseDir -Filter '*.apk' | Sort-Object Name
    if ($apks.Count -eq 0) { throw "No Release APKs found in $releaseDir" }

    Add-Type -AssemblyName System.IO.Compression.FileSystem
    $sumLines = New-Object System.Collections.Generic.List[string]
    Write-Host ""
    Write-Host "=== FTS File Manager Release APK Verification ==="
    foreach ($apk in $apks) {
        $hash = (Get-FileHash -Path $apk.FullName -Algorithm SHA256).Hash.ToLowerInvariant()
        $sizeMb = [Math]::Round($apk.Length / 1MB, 2)
        $zip = [System.IO.Compression.ZipFile]::OpenRead($apk.FullName)
        try {
            $soEntries = $zip.Entries | Where-Object { $_.FullName -like 'lib/*/*.so' } | Select-Object -ExpandProperty FullName
        } finally {
            $zip.Dispose()
        }
        $abis = ($soEntries | ForEach-Object { ($_ -split '/')[1] } | Select-Object -Unique) -join ', '
        Write-Host ("{0,-36} {1,6} MB  ABIs=[{2}]  SHA256={3}" -f $apk.Name, $sizeMb, $abis, $hash.Substring(0, 16) + '...')
        $sumLines.Add("$hash  $($apk.Name)")
    }

    $sumsFile = Join-Path $releaseDir 'SHA256SUMS.txt'
    $sumLines | Set-Content -Path $sumsFile -Encoding ascii
    Write-Host "Wrote checksums to: $sumsFile"
} finally {
    Pop-Location
}

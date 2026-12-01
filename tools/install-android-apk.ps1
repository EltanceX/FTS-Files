[CmdletBinding()]
param(
    [Parameter(Mandatory)][string]$Serial,
    [Parameter(Mandatory)][string]$Apk,
    [switch]$UseRoot
)

$ErrorActionPreference = 'Stop'
if (-not $env:ANDROID_HOME) { throw 'Load tools/enter-android-env.ps1 first.' }
$adb = Join-Path $env:ANDROID_HOME 'platform-tools/adb.exe'
if (-not (Test-Path -LiteralPath $adb -PathType Leaf)) { throw "ADB not found: $adb" }
$apkFile = Get-Item -LiteralPath $Apk
if ($apkFile.PSIsContainer -or $apkFile.Extension -ne '.apk') {
    throw 'Specify a built APK file.'
}

if (-not $UseRoot) {
    & $adb -s $Serial install -r $apkFile.FullName
    if ($LASTEXITCODE -ne 0) { throw 'ADB installation failed.' }
    return
}

$stagedApk = '/data/local/tmp/fts-filemanager-install-' + [Guid]::NewGuid().ToString('N') + '.apk'
try {
    & $adb -s $Serial push $apkFile.FullName $stagedApk
    if ($LASTEXITCODE -ne 0) { throw 'Could not stage the APK on the device.' }

    $output = & $adb -s $Serial shell "su -c 'pm install -r $stagedApk'"
    $installExit = $LASTEXITCODE
    $output | Write-Output
    if ($installExit -ne 0 -or ($output -join [char]10) -notmatch '(?m)^Success\s*$') {
        throw 'Root installation failed.'
    }
} finally {
    & $adb -s $Serial shell rm -f $stagedApk
    if ($LASTEXITCODE -ne 0) {
        Write-Warning "Could not clean the staged APK at $stagedApk"
    }
}

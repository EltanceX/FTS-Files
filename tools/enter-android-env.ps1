[CmdletBinding()]
param(
    [string]$AndroidSdk = $(if ($env:ANDROID_HOME) { $env:ANDROID_HOME } else { 'I:\Software\Android\SDK' }),
    [string]$Jdk = $(if ($env:JAVA_HOME) { $env:JAVA_HOME } else { 'D:\Software Environment\java21' })
)

$ErrorActionPreference = 'Stop'
$resolvedAndroidSdk = (Resolve-Path -LiteralPath $AndroidSdk).Path
$resolvedJdk = (Resolve-Path -LiteralPath $Jdk).Path

$requiredExecutables = @(
    (Join-Path $resolvedAndroidSdk 'platform-tools/adb.exe'),
    (Join-Path $resolvedJdk 'bin/java.exe')
)
foreach ($requiredExecutable in $requiredExecutables) {
    if (-not (Test-Path -LiteralPath $requiredExecutable -PathType Leaf)) {
        throw "Required executable not found: $requiredExecutable"
    }
}

$env:ANDROID_HOME = $resolvedAndroidSdk
$env:ANDROID_SDK_ROOT = $resolvedAndroidSdk
$env:JAVA_HOME = $resolvedJdk

$androidToolPaths = @(
    (Join-Path $resolvedAndroidSdk 'platform-tools'),
    (Join-Path $resolvedAndroidSdk 'cmdline-tools/latest/bin'),
    (Join-Path $resolvedJdk 'bin')
)
$remainingPaths = $env:PATH -split ';' | Where-Object { $_ -and $_ -notin $androidToolPaths }
$env:PATH = ($androidToolPaths + $remainingPaths) -join ';'

Write-Output "Android environment configured: SDK=$resolvedAndroidSdk, JDK=$resolvedJdk"

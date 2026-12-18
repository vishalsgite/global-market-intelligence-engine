[CmdletBinding()]
param([switch]$Offline)
$ErrorActionPreference = 'Stop'
if ((git rev-parse --show-toplevel | Split-Path -Leaf) -ne 'global-market-intelligence-engine' -or
    !(Test-Path -LiteralPath 'docker/runtime-apk.sha256' -PathType Leaf)) {
    throw 'Run from the GMIE root.'
}
$directory = Join-Path (Get-Location).Path 'target/runtime-apk'
[void][IO.Directory]::CreateDirectory($directory)
$names = @()
foreach ($entry in (Get-Content -LiteralPath 'docker/runtime-apk.sha256')) {
    if ($entry -notmatch '^([a-f0-9]{64})  ([a-zA-Z0-9._-]+\.apk)$') { throw 'Invalid APK lock entry.' }
    $expected = $Matches[1]
    $name = $Matches[2]
    if ($name -in $names) { throw 'Duplicate APK lock entry.' }
    $names += $name
    $destination = Join-Path $directory $name
    if (!(Test-Path -LiteralPath $destination -PathType Leaf)) {
        if ($Offline) { throw "Missing locked APK $name." }
        $pending = Join-Path $directory "$name.download"
        Invoke-WebRequest -UseBasicParsing -Uri "https://dl-cdn.alpinelinux.org/alpine/v3.24/main/x86_64/$name" -OutFile $pending -TimeoutSec 45
        if ((Get-FileHash -LiteralPath $pending -Algorithm SHA256).Hash -ine $expected) { throw "Locked APK changed for $name." }
        Move-Item -LiteralPath $pending -Destination $destination
    }
    if ((Get-FileHash -LiteralPath $destination -Algorithm SHA256).Hash -ine $expected) { throw "Locked APK changed for $name." }
}
Write-Output "GMIE verified $($names.Count) locked Alpine packages."

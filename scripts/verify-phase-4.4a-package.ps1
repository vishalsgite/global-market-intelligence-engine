[CmdletBinding()]
param([string]$FixtureLabel = ([Guid]::NewGuid().ToString('N')), [switch]$Advisories, [switch]$PreLive, [switch]$Operational, [switch]$Inventory, [switch]$ExportArchive)
$ErrorActionPreference = 'Stop'
if ($FixtureLabel -notmatch '^[a-f0-9]{32}$' -or
    (git rev-parse --show-toplevel | Split-Path -Leaf) -ne 'global-market-intelligence-engine') {
    throw 'Run from the GMIE repository root.'
}
$image = "gmie:verification-$FixtureLabel"
$container = $null
try {
    docker build --platform linux/amd64 --pull=false --network none --label "gmie.fixture=$FixtureLabel" --tag "$image" .
    if ($LASTEXITCODE -ne 0) { throw 'GMIE image build failed.' }
    $options = @('run','-d','--pull=never','--name',"gmie-44a-app-$FixtureLabel",'--label',"gmie.fixture=$FixtureLabel",
        '--network','none','--read-only','--tmpfs','/tmp','--memory','512m','--cpus','1','--cap-drop','ALL',
        '--security-opt','no-new-privileges')
    if ($PreLive -and $Operational) { throw 'Select only one GMIE packaged profile.' }
    if ($PreLive) { $options += @('--env','SPRING_PROFILES_ACTIVE=prelive') }
    if ($Operational) { $options += @('--env','SPRING_PROFILES_ACTIVE=operational') }
    $options += $image
    $startupWatch = [Diagnostics.Stopwatch]::StartNew()
    $container = docker @options
    if ($LASTEXITCODE -ne 0 -or !$container) { throw 'GMIE packaged container failed to start.' }
    $probe = "printf 'GET /actuator/health/liveness HTTP/1.0\r\n\r\n' | nc -w 2 127.0.0.1 18084 | grep -q '^HTTP/1.[01] 200 '"
    $healthy = $false
    for ($attempt = 0; $attempt -lt 30; $attempt++) {
        docker exec "$container" sh -c "$probe" 2>$null
        if ($LASTEXITCODE -eq 0) { $healthy = $true; break }
        Start-Sleep -Seconds 1
    }
    if (!$healthy) { throw 'GMIE packaged liveness check failed.' }
    $startupWatch.Stop()
    if ($PreLive -or $Operational) {
        $readyProbe = "printf 'GET /actuator/health/readiness HTTP/1.0\r\n\r\n' | nc -w 2 127.0.0.1 18084 | grep -q '^HTTP/1.[01] 503 '"
        docker exec "$container" sh -c "$readyProbe"
        if ($LASTEXITCODE -ne 0) { throw 'GMIE readiness should remain unavailable while acquisition is disabled.' }
        Write-Output 'GMIE packaged profile reported HTTP 503 for disabled acquisition readiness.'
    }
    $mode = docker inspect --format '{{.HostConfig.NetworkMode}}' "$container"
    $user = docker inspect --format '{{.Config.User}}' "$container"
    if ($mode -ne 'none' -or $user -ne '10001:10001') { throw 'Packaged isolation checks failed.' }
    if ($Inventory) {
        $packageInventory = Join-Path $env:TEMP "gmie-package-$FixtureLabel-apk.txt"
        docker exec "$container" cat /lib/apk/db/installed | Set-Content -Encoding utf8 -LiteralPath $packageInventory
        if ($LASTEXITCODE -ne 0) { throw 'GMIE installed package inventory failed.' }
        $imageId = docker image inspect --format '{{.Id}}' "$image"
        if ($LASTEXITCODE -ne 0 -or $imageId -notmatch '^sha256:[0-9a-f]{64}$') { throw 'GMIE image identity missing.' }
        docker exec "$container" sh -c 'java -version 2>&1'
        if ($LASTEXITCODE -ne 0) { throw 'GMIE installed Java version is unavailable.' }
        Write-Output "GMIE image $imageId package inventory $packageInventory"
    }
    $shutdownWatch = [Diagnostics.Stopwatch]::StartNew()
    docker stop --time 15 "$container" | Out-Null
    $shutdownWatch.Stop()
    if ($LASTEXITCODE -ne 0) { throw 'GMIE packaged shutdown failed.' }
    $exitCode = docker inspect --format '{{.State.ExitCode}}' "$container"
    if ($exitCode -notin @('0','143')) { throw 'GMIE packaged shutdown did not complete before its deadline.' }
    Write-Output "GMIE packaged image built. Network mode $mode, user $user, liveness passed, SIGTERM exit $exitCode."
    Write-Output "GMIE package cold_liveness_ms=$($startupWatch.ElapsedMilliseconds) shutdown_ms=$($shutdownWatch.ElapsedMilliseconds)"
    if ($ExportArchive) {
        $archive = Join-Path $env:TEMP "gmie-package-$FixtureLabel.tar"
        if (Test-Path -LiteralPath $archive) { throw 'GMIE image archive already exists.' }
        docker image save --output $archive "$image"
        if ($LASTEXITCODE -ne 0) { throw 'GMIE image archive failed.' }
        Write-Output "GMIE packaged image archive $archive"
    }
    if ($Advisories) {
        try {
            docker scout cves "local://$image"
            if ($LASTEXITCODE -ne 0) { Write-Output "GMIE vulnerability verification unavailable (Scout exit $LASTEXITCODE)." }
        } catch {
            Write-Output 'GMIE vulnerability verification unavailable from the local scanner.'
        }
    }
}
finally {
    $filter = "label=gmie.fixture=$FixtureLabel"
    if ($container) {
        $owned = docker ps -aq --no-trunc --filter "id=$container" --filter $filter
        if ($LASTEXITCODE -eq 0 -and $owned -eq $container) { docker rm -f "$container" | Out-Null }
    }
    $ownedImage = docker image ls -q --filter "reference=$image" --filter $filter
    if ($LASTEXITCODE -eq 0 -and $ownedImage) { docker image rm "$image" | Out-Null }
    $left = @(docker ps -aq --filter $filter; docker image ls -q --filter $filter)
    Write-Output "GMIE package fixture $FixtureLabel remaining resources $($left.Count)"
    if ($left.Count) { throw 'GMIE package fixture cleanup incomplete.' }
}

# Run from the GMIE checkout with Docker Desktop and Maven available.
[CmdletBinding()]
param([switch]$Offline, [ValidateSet('1', '2')][string]$DatabaseCpus = '1')
$ErrorActionPreference = 'Stop'
if (!(Test-Path 'src/main/resources/db/gmie-fixture/V1__fixture_evidence.sql') -or
    (git rev-parse --show-toplevel | Split-Path -Leaf) -ne 'global-market-intelligence-engine') {
    throw 'Run this verifier from the GMIE repository root.'
}
$run = [guid]::NewGuid().ToString('N')
$fixtureName = "gmie-41d-$run"
$fixtureImage = 'postgres:16-alpine@sha256:74da1b01945a2d0fa0970e7fdcb172e5b8efc45f87d0ead19be6f95f0c0e663d'
$containers = @()
$network = $null
$volumes = @()
$variables = 'GMIE_FIXTURE_IT_PORT', 'GMIE_FIXTURE_IT_INSTANCE', 'GMIE_FIXTURE_IT_MIGRATOR', 'GMIE_FIXTURE_IT_RUNTIME'
$peerVariables = $variables | ForEach-Object { $_ -replace 'GMIE_FIXTURE_IT_','GMIE_FIXTURE_IT_PEER_' }
$verificationVariables = $variables | ForEach-Object { $_ -replace 'GMIE_FIXTURE_IT_','GMIE_FIXTURE_IT_VERIFICATION_' }
$operationalVariables = 'GMIE_OPS_IT_PORT', 'GMIE_OPS_IT_MARKER', 'GMIE_OPS_IT_MIGRATOR',
    'GMIE_OPS_IT_RUNTIME', 'GMIE_OPS_IT_JANITOR', 'GMIE_OPS_IT_CONTAINER', 'GMIE_OPS_IT_LABEL'
$allVariables = $variables + $peerVariables + $verificationVariables + $operationalVariables
foreach ($variable in $allVariables) {
    if ([Environment]::GetEnvironmentVariable($variable)) { throw 'Existing GMIE fixture environment is already set.' }
}
try {
    $network = docker network create --label "gmie.fixture=$run" "$fixtureName"
    if ($LASTEXITCODE -ne 0 -or !$network) { throw 'Could not create the isolated GMIE fixture network.' }
    # Separate journals can each admit their own assertion without bypassing uniqueness or revision rules.
    foreach ($name in @($fixtureName, "$fixtureName-peer", "$fixtureName-verification")) {
        $instance = [guid]::NewGuid().ToString()
        $admin = [guid]::NewGuid().ToString('N')
        $migrator = [guid]::NewGuid().ToString('N')
        $runtime = [guid]::NewGuid().ToString('N')
        $environment = switch ($name) {
            "$fixtureName" { $variables }
            "$fixtureName-peer" { $peerVariables }
            "$fixtureName-verification" { $verificationVariables }
        }
        $volume = docker volume create --label "gmie.fixture=$run" "$name"
        if ($LASTEXITCODE -ne 0 -or !$volume) { throw 'Could not create the isolated GMIE fixture volume.' }
        $volumes += $volume
        $dockerOptions = @('run','-d','--pull=never','--name',"$name",'--label',"gmie.fixture=$run",
            '--network',"$network",'--memory','384m','--cpus',$DatabaseCpus,'--publish','127.0.0.1::5432',
            '--mount',"type=volume,source=$volume,destination=/var/lib/postgresql/data",
            '--env','POSTGRES_DB=gmie_fixture','--env',"POSTGRES_PASSWORD=$admin","$fixtureImage")
        if ($name -eq "$fixtureName-peer") { $dockerOptions += @('-c','track_commit_timestamp=on') }
        $container = docker @dockerOptions
        if ($LASTEXITCODE -ne 0 -or !$container) { throw 'Could not start the isolated GMIE PostgreSQL fixture.' }
        $containers += $container
        if ($name -eq "$fixtureName-verification") {
            [Environment]::SetEnvironmentVariable('GMIE_VERIFICATION_PG_CONTAINER', $container)
            [Environment]::SetEnvironmentVariable('GMIE_VERIFICATION_PG_LABEL', $run)
        }
        $ready = $false
        for ($attempt = 0; $attempt -lt 30; $attempt++) {
            docker exec "$container" pg_isready -q -h 127.0.0.1 -U postgres -d gmie_fixture
            if ($LASTEXITCODE -eq 0) { $ready = $true; break }
            Start-Sleep -Seconds 1
        }
        if (!$ready) { throw 'GMIE fixture did not become ready.' }
        $provision = @"
CREATE ROLE gmie_fixture_migrator LOGIN PASSWORD '$migrator';
CREATE ROLE gmie_fixture_runtime LOGIN PASSWORD '$runtime';
REVOKE ALL ON DATABASE gmie_fixture FROM PUBLIC;
GRANT CONNECT ON DATABASE gmie_fixture TO gmie_fixture_migrator, gmie_fixture_runtime;
REVOKE CREATE ON SCHEMA public FROM PUBLIC;
CREATE TABLE public.gmie_fixture_guard(instance uuid PRIMARY KEY);
INSERT INTO public.gmie_fixture_guard VALUES ('$instance');
GRANT SELECT ON public.gmie_fixture_guard TO gmie_fixture_migrator, gmie_fixture_runtime;
CREATE SCHEMA gmie_fixture AUTHORIZATION gmie_fixture_migrator;
"@
        $provision | docker exec -i "$container" psql -Xq -v ON_ERROR_STOP=1 -U postgres -d gmie_fixture
        if ($LASTEXITCODE -ne 0) { throw 'GMIE fixture provisioning failed.' }
        $bound = docker port "$container" 5432/tcp
        if ($LASTEXITCODE -ne 0 -or $bound -notmatch '^127\.0\.0\.1:(\d+)$') { throw 'Unexpected GMIE fixture binding.' }
        $values = @($Matches[1], $instance, $migrator, $runtime)
        for ($index = 0; $index -lt $environment.Count; $index++) {
            [Environment]::SetEnvironmentVariable($environment[$index], $values[$index])
        }
        if ($name -eq "$fixtureName-peer") {
            $opsMarker = [guid]::NewGuid().ToString()
            $opsMigrator = [guid]::NewGuid().ToString('N')
            $opsRuntime = [guid]::NewGuid().ToString('N')
            $opsJanitor = [guid]::NewGuid().ToString('N')
            $createOperational = @"
CREATE ROLE gmie_ops_migrator LOGIN PASSWORD '$opsMigrator';
CREATE ROLE gmie_ops_runtime LOGIN PASSWORD '$opsRuntime';
CREATE ROLE gmie_ops_janitor LOGIN PASSWORD '$opsJanitor';
CREATE ROLE gmie_ops_authorizer NOLOGIN;
CREATE ROLE gmie_ops_rights NOLOGIN;
CREATE DATABASE gmie_operational;
REVOKE ALL ON DATABASE gmie_operational FROM PUBLIC;
GRANT CONNECT ON DATABASE gmie_operational TO gmie_ops_migrator, gmie_ops_runtime, gmie_ops_janitor;
\connect gmie_operational
REVOKE CREATE ON SCHEMA public FROM PUBLIC;
CREATE TABLE public.gmie_operational_installation(installation uuid PRIMARY KEY, environment text NOT NULL);
INSERT INTO public.gmie_operational_installation VALUES ('$opsMarker','VERIFICATION');
GRANT SELECT ON public.gmie_operational_installation TO gmie_ops_migrator, gmie_ops_runtime, gmie_ops_janitor;
CREATE SCHEMA gmie_operational AUTHORIZATION gmie_ops_migrator;
"@
            $createOperational | docker exec -i "$container" psql -Xq -v ON_ERROR_STOP=1 -U postgres -d gmie_fixture
            if ($LASTEXITCODE -ne 0) { throw 'GMIE operational verification database provisioning failed.' }
            $opsValues = @($values[0], $opsMarker, $opsMigrator, $opsRuntime, $opsJanitor, $container, $run)
            for ($index = 0; $index -lt $operationalVariables.Count; $index++) {
                [Environment]::SetEnvironmentVariable($operationalVariables[$index], $opsValues[$index])
            }
        }
        Write-Output "GMIE fixture $name using $bound ($DatabaseCpus CPU cap)"
        docker exec "$container" postgres --version
        docker exec "$container" psql -XAt -U postgres -d gmie_fixture -c "SELECT 'GMIE PostgreSQL fsync=' || current_setting('fsync') || ', synchronous_commit=' || current_setting('synchronous_commit')"
        if ($LASTEXITCODE -ne 0) { throw 'GMIE fixture could not report durability settings.' }
    }
    $mavenOptions = @('-B', '-ntp', '-Dgmie.fixture.it=true')
    if ($Offline) { $mavenOptions += '-o' }
    mvn @mavenOptions clean verify
    if ($LASTEXITCODE -ne 0) { throw 'GMIE Maven verification failed.' }
}
finally {
    foreach ($variable in ($allVariables + @('GMIE_VERIFICATION_PG_CONTAINER','GMIE_VERIFICATION_PG_LABEL'))) {
        Remove-Item "Env:$variable" -ErrorAction SilentlyContinue
    }
    foreach ($container in $containers) {
        $scope = (docker inspect --format '{{json .Config.Labels}}' "$container" | ConvertFrom-Json).'gmie.fixture'
        if ($LASTEXITCODE -eq 0 -and $scope -eq $run) {
            docker rm -f -v "$container" | Out-Null
            if ($LASTEXITCODE -ne 0) { Write-Warning "GMIE fixture container cleanup failed for $fixtureName" }
        }
    }
    foreach ($volume in $volumes) {
        $scope = (docker volume inspect --format '{{json .Labels}}' "$volume" | ConvertFrom-Json).'gmie.fixture'
        if ($LASTEXITCODE -eq 0 -and $scope -eq $run) {
            docker volume rm "$volume" | Out-Null
            if ($LASTEXITCODE -ne 0) { Write-Warning "GMIE fixture volume cleanup failed for $fixtureName" }
        }
    }
    if ($network) {
        $scope = (docker network inspect --format '{{json .Labels}}' "$network" | ConvertFrom-Json).'gmie.fixture'
        if ($LASTEXITCODE -eq 0 -and $scope -eq $run) {
            docker network rm "$network" | Out-Null
            if ($LASTEXITCODE -ne 0) { Write-Warning "GMIE fixture network cleanup failed for $fixtureName" }
        }
    }
}

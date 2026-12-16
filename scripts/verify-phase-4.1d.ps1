# Run from the GMIE checkout with Docker Desktop and Maven available.
[CmdletBinding()]
param([switch]$Offline)
$ErrorActionPreference = 'Stop'
if (!(Test-Path 'src/main/resources/db/gmie-fixture/V1__fixture_evidence.sql') -or
    (git rev-parse --show-toplevel | Split-Path -Leaf) -ne 'global-market-intelligence-engine') {
    throw 'Run this verifier from the GMIE repository root.'
}
$run = [guid]::NewGuid().ToString('N')
$instance = [guid]::NewGuid().ToString()
$fixtureName = "gmie-41d-$run"
$fixtureImage = 'postgres:16-alpine@sha256:74da1b01945a2d0fa0970e7fdcb172e5b8efc45f87d0ead19be6f95f0c0e663d'
$admin = [guid]::NewGuid().ToString('N')
$migrator = [guid]::NewGuid().ToString('N')
$runtime = [guid]::NewGuid().ToString('N')
$container = $null
$network = $null
$volume = $null
$variables = 'GMIE_FIXTURE_IT_PORT', 'GMIE_FIXTURE_IT_INSTANCE', 'GMIE_FIXTURE_IT_MIGRATOR', 'GMIE_FIXTURE_IT_RUNTIME'
foreach ($variable in $variables) {
    if ([Environment]::GetEnvironmentVariable($variable)) { throw 'Existing GMIE fixture environment is already set.' }
}
try {
    $network = docker network create --label "gmie.fixture=$run" "$fixtureName"
    if ($LASTEXITCODE -ne 0 -or !$network) { throw 'Could not create the isolated GMIE fixture network.' }
    $volume = docker volume create --label "gmie.fixture=$run" "$fixtureName"
    if ($LASTEXITCODE -ne 0 -or !$volume) { throw 'Could not create the isolated GMIE fixture volume.' }
    $dockerOptions = @('run','-d','--pull=never','--name',"$fixtureName",'--label',"gmie.fixture=$run",
        '--network',"$network",'--memory','384m','--cpus','1','--publish','127.0.0.1::5432',
        '--mount',"type=volume,source=$volume,destination=/var/lib/postgresql/data",
        '--env','POSTGRES_DB=gmie_fixture','--env',"POSTGRES_PASSWORD=$admin","$fixtureImage")
    $container = docker @dockerOptions
    if ($LASTEXITCODE -ne 0 -or !$container) { throw 'Could not start the isolated GMIE PostgreSQL fixture.' }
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
    $env:GMIE_FIXTURE_IT_PORT = $Matches[1]
    $env:GMIE_FIXTURE_IT_INSTANCE = $instance
    $env:GMIE_FIXTURE_IT_MIGRATOR = $migrator
    $env:GMIE_FIXTURE_IT_RUNTIME = $runtime
    Write-Output "GMIE fixture $fixtureName using $bound"
    docker exec "$container" postgres --version
    docker exec "$container" psql -XAt -U postgres -d gmie_fixture -c "SELECT 'GMIE PostgreSQL fsync=' || current_setting('fsync') || ', synchronous_commit=' || current_setting('synchronous_commit')"
    if ($LASTEXITCODE -ne 0) { throw 'GMIE fixture could not report durability settings.' }
    $mavenOptions = @('-B', '-ntp', '-Dgmie.fixture.it=true')
    if ($Offline) { $mavenOptions += '-o' }
    mvn @mavenOptions clean verify
    if ($LASTEXITCODE -ne 0) { throw 'GMIE Maven verification failed.' }
}
finally {
    foreach ($variable in $variables) { Remove-Item "Env:$variable" -ErrorAction SilentlyContinue }
    if ($container) {
        $scope = (docker inspect --format '{{json .Config.Labels}}' "$container" | ConvertFrom-Json).'gmie.fixture'
        if ($LASTEXITCODE -eq 0 -and $scope -eq $run) {
            docker rm -f -v "$container" | Out-Null
            if ($LASTEXITCODE -ne 0) { Write-Warning "GMIE fixture container cleanup failed for $fixtureName" }
        }
    }
    if ($volume) {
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

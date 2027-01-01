# Run from the GMIE checkout with Docker Desktop and Maven available.
[CmdletBinding()]
param([switch]$Offline, [ValidateSet('1', '2')][string]$DatabaseCpus = '1', [switch]$Broker, [switch]$ReaderOnly)
$ErrorActionPreference = 'Stop'
if (!(Test-Path 'src/main/resources/db/gmie-fixture/V1__fixture_evidence.sql') -or
    (git rev-parse --show-toplevel | Split-Path -Leaf) -ne 'global-market-intelligence-engine') {
    throw 'Run this verifier from the GMIE repository root.'
}
if ($ReaderOnly) {
    $databaseProbe = $env:MAVEN_ARGS -match '^-Dtest=Mbdc(Pending|WitnessGrowth)IT( |$)'
    $brokerProbe = $Broker -and $env:MAVEN_ARGS -match '^-Dtest=Mbdc(FreshCapacity|Rate|Parallel|Process|Interruption|Network|WitnessUpgrade|ClockRefusal|Recovery|Suspend)IT( |$)'
    if (!$databaseProbe -and !$brokerProbe) { throw 'ReaderOnly requires an explicit reader selector and its dependencies.' }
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
$productionShapeVariables = $operationalVariables | ForEach-Object { $_ -replace 'GMIE_OPS_IT_','GMIE_OPS_IT_PRODUCTION_' }
$brokerVariables = 'GMIE_FIXTURE_BROKER_PORT', 'GMIE_FIXTURE_BROKER_SECRET', 'GMIE_FIXTURE_BROKER_TLS_PORT', 'GMIE_FIXTURE_BROKER_TLS_CA'
$brokerTls = $null
$allVariables = $variables + $peerVariables + $verificationVariables + $operationalVariables + $productionShapeVariables + $brokerVariables
foreach ($variable in $allVariables) {
    if ([Environment]::GetEnvironmentVariable($variable)) { throw 'Existing GMIE fixture environment is already set.' }
}
try {
    $network = docker network create --label "gmie.fixture=$run" "$fixtureName"
    if ($LASTEXITCODE -ne 0 -or !$network) { throw 'Could not create the isolated GMIE fixture network.' }
    # Separate journals preserve exact assertions. Operational restart must leave the peer's loopback binding intact.
    foreach ($name in @($fixtureName, "$fixtureName-peer", "$fixtureName-verification", "$fixtureName-operational", "$fixtureName-production-contract")) {
        $productionShape = $name -eq "$fixtureName-production-contract"
        if ($ReaderOnly -and !$productionShape) { continue }
        $operational = $productionShape -or $name -eq "$fixtureName-operational"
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
        # The refusal selector uses a new, empty PostgreSQL installation with the server default.
        # No verification or application project is reconfigured to run without commit evidence.
        $clockRefusal = $ReaderOnly -and $env:MAVEN_ARGS -match '^-Dtest=MbdcClockRefusalIT( |$)'
        if (!$clockRefusal -and ($operational -or $name -eq "$fixtureName-peer")) {
            $dockerOptions += @('-c','track_commit_timestamp=on')
        }
        if ($ReaderOnly -and $env:MAVEN_ARGS -match '^-Dtest=MbdcRecoveryIT( |$)') {
            # Independent PGDATA directories, one task container. All recovery artifacts die with it.
            $dockerOptions = $dockerOptions -replace '^384m$', '896m'
            $dockerOptions = @($dockerOptions[0..2]) + @('--publish','127.0.0.1::5541',
                '--publish','127.0.0.1::5542','--publish','127.0.0.1::5543') + $dockerOptions[3..($dockerOptions.Length-1)]
            $dockerOptions += @('-c','archive_mode=on','-c','archive_command=test -f /tmp/gmie-dr/wal/%f || cp %p /tmp/gmie-dr/wal/%f')
        }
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
        if ($operational) {
            $installationEnvironment = if ($productionShape) { 'PRODUCTION' } else { 'VERIFICATION' }
            $targetVariables = if ($productionShape) { $productionShapeVariables } else { $operationalVariables }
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
INSERT INTO public.gmie_operational_installation VALUES ('$opsMarker','$installationEnvironment');
GRANT SELECT ON public.gmie_operational_installation TO gmie_ops_migrator, gmie_ops_runtime, gmie_ops_janitor;
CREATE SCHEMA gmie_operational AUTHORIZATION gmie_ops_migrator;
"@
            $createOperational | docker exec -i "$container" psql -Xq -v ON_ERROR_STOP=1 -U postgres -d gmie_fixture
            if ($LASTEXITCODE -ne 0) { throw 'GMIE operational verification database provisioning failed.' }
            if (!$ReaderOnly -or $env:MAVEN_ARGS -notmatch '^-Dtest=MbdcWitnessGrowthIT( |$)') {
                Get-Content -Raw -LiteralPath scripts/operational-continuity.sql | docker exec -i "$container" psql -Xq -v ON_ERROR_STOP=1 -U postgres -d gmie_operational
                if ($LASTEXITCODE -ne 0) { throw 'Continuity provisioning failed.' }
            }
            $opsValues = @($values[0], $opsMarker, $opsMigrator, $opsRuntime, $opsJanitor, $container, $run)
            for ($index = 0; $index -lt $targetVariables.Count; $index++) {
                [Environment]::SetEnvironmentVariable($targetVariables[$index], $opsValues[$index])
            }
        }
        Write-Output "GMIE fixture $name using $bound ($DatabaseCpus CPU cap)"
        docker exec "$container" postgres --version
        docker exec "$container" psql -XAt -U postgres -d gmie_fixture -c "SELECT 'GMIE PostgreSQL fsync=' || current_setting('fsync') || ', synchronous_commit=' || current_setting('synchronous_commit')"
        if ($LASTEXITCODE -ne 0) { throw 'GMIE fixture could not report durability settings.' }
    }
    if ($Broker) {
        $brokerName = "$fixtureName-broker"
        $brokerImage = 'apache/kafka:4.3.2@sha256:852a0d49fc4e656b022e7f23785411802c9a088c78a7c5e39f33969de9c227a7'
        $reservation = [Net.Sockets.TcpListener]::new([Net.IPAddress]::Loopback, 0)
        $tlsReservation = [Net.Sockets.TcpListener]::new([Net.IPAddress]::Loopback, 0)
        try {
            $reservation.Start()
            $tlsReservation.Start()
            $port = $reservation.LocalEndpoint.Port
            $tlsPort = $tlsReservation.LocalEndpoint.Port
        } finally {
            $reservation.Stop()
            $tlsReservation.Stop()
        }
        $brokerTls = Join-Path ([IO.Path]::GetFullPath($env:TEMP)) "$brokerName-tls"
        if (Test-Path -LiteralPath $brokerTls) { throw 'Broker fixture TLS path already exists.' }
        [void][IO.Directory]::CreateDirectory($brokerTls)
        $key = Join-Path $brokerTls 'server.p12'
        $certificate = Join-Path $brokerTls 'root.pem'
        $keystorePassword = [guid]::NewGuid().ToString('N')
        $keytool = (Get-Command keytool -ErrorAction Stop).Source
        & $keytool -genkeypair -alias gmie-kafka -keyalg RSA -keysize 2048 -dname CN=localhost -ext SAN=IP:127.0.0.1 -validity 1 -storetype PKCS12 -keystore $key -storepass $keystorePassword
        if ($LASTEXITCODE -ne 0) { throw 'Could not generate the isolated GMIE Kafka key.' }
        & $keytool -exportcert -rfc -alias gmie-kafka -keystore $key -storepass $keystorePassword -file $certificate
        if ($LASTEXITCODE -ne 0) { throw 'Could not export the isolated GMIE Kafka trust anchor.' }
        # JAAS must parse the invented value as a word regardless of the random digits.
        $secret = 'a' + [guid]::NewGuid().ToString('N').Substring(1)
        $volume = docker volume create --label "gmie.fixture=$run" $brokerName
        if ($LASTEXITCODE -ne 0 -or !$volume) { throw 'Could not allocate isolated Kafka storage.' }
        $volumes += $volume
        # The suspension fixture shares the broker's isolated network namespace.
        # Keep its loopback TLS endpoint identical inside and outside Docker.
        $tlsListener = if ($ReaderOnly -and $env:MAVEN_ARGS -match '^-Dtest=Mbdc(Suspend|Recovery)IT( |$)') { $tlsPort } else { 9192 }
        $brokerArgs = @('run','-d','--pull=never','--name',$brokerName,'--label',"gmie.fixture=$run",'--network',$network,
            '--cpus','2','--memory','850m','--publish',"127.0.0.1:$($port):9092",'--publish',"127.0.0.1:$($tlsPort):$tlsListener",
            '--mount',"type=volume,source=$volume,destination=/var/lib/kafka/data",
            '--mount',"type=bind,source=$brokerTls,destination=/run/gmie-kafka-tls,readonly",
            '--env','KAFKA_PROCESS_ROLES=broker,controller','--env','KAFKA_NODE_ID=1',
            '--env','KAFKA_CONTROLLER_QUORUM_VOTERS=1@localhost:29093','--env','KAFKA_CONTROLLER_LISTENER_NAMES=CONTROLLER',
            '--env','KAFKA_INTER_BROKER_LISTENER_NAME=INTERNAL',
            '--env',"KAFKA_LISTENERS=INTERNAL://:29092,CONTROLLER://:29093,CLIENT://:9092,CLIENTTLS://:$tlsListener",
            '--env',"KAFKA_ADVERTISED_LISTENERS=INTERNAL://localhost:29092,CLIENT://127.0.0.1:$port,CLIENTTLS://127.0.0.1:$tlsPort",
            '--env','KAFKA_LISTENER_SECURITY_PROTOCOL_MAP=INTERNAL:PLAINTEXT,CONTROLLER:PLAINTEXT,CLIENT:SASL_PLAINTEXT,CLIENTTLS:SASL_SSL',
            '--env','KAFKA_LISTENER_NAME_CLIENTTLS_SSL_KEYSTORE_TYPE=PKCS12',
            '--env','KAFKA_LISTENER_NAME_CLIENTTLS_SSL_KEYSTORE_LOCATION=/run/gmie-kafka-tls/server.p12',
            '--env',"KAFKA_LISTENER_NAME_CLIENTTLS_SSL_KEYSTORE_PASSWORD=$keystorePassword",
            '--env',"KAFKA_LISTENER_NAME_CLIENTTLS_SSL_KEY_PASSWORD=$keystorePassword",
            '--env','KAFKA_LISTENER_NAME_CLIENTTLS_SASL_ENABLED_MECHANISMS=PLAIN',
            '--env',"KAFKA_LISTENER_NAME_CLIENTTLS_PLAIN_SASL_JAAS_CONFIG=org.apache.kafka.common.security.plain.PlainLoginModule required user_gmie_fixture=$secret;",
            '--env','KAFKA_LISTENER_NAME_CLIENT_SASL_ENABLED_MECHANISMS=PLAIN',
            '--env',"KAFKA_LISTENER_NAME_CLIENT_PLAIN_SASL_JAAS_CONFIG=org.apache.kafka.common.security.plain.PlainLoginModule required user_gmie_fixture=$secret;",
            '--env','KAFKA_OFFSETS_TOPIC_REPLICATION_FACTOR=1','--env','KAFKA_TRANSACTION_STATE_LOG_REPLICATION_FACTOR=1',
            '--env','KAFKA_TRANSACTION_STATE_LOG_MIN_ISR=1','--env','KAFKA_GROUP_INITIAL_REBALANCE_DELAY_MS=0',
            '--env','KAFKA_AUTO_CREATE_TOPICS_ENABLE=false','--env','KAFKA_LOG_DIRS=/var/lib/kafka/data',
            '--env','KAFKA_HEAP_OPTS=-Xms256m -Xmx480m',$brokerImage)
        $brokerContainer = docker @brokerArgs
        if ($LASTEXITCODE -ne 0 -or !$brokerContainer) { throw 'Could not start isolated Kafka.' }
        $containers += $brokerContainer
        # Keep the original 9 x (4 s probe + 1 s pause) budget. Let one client
        # retry metadata instead of repeatedly killing its JVM during startup.
        $brokerState = docker inspect --format '{{.State.Status}}' "$brokerContainer"
        if ($LASTEXITCODE -ne 0 -or $brokerState -ne 'running') { throw 'Isolated GMIE Kafka exited before readiness.' }
        $probe = [Diagnostics.Stopwatch]::StartNew()
        docker exec --env 'KAFKA_HEAP_OPTS=-Xms32m -Xmx96m' "$brokerContainer" sh -c 'timeout 45 /opt/kafka/bin/kafka-topics.sh --bootstrap-server 127.0.0.1:29092 --list >/dev/null 2>&1'
        $probeExit = $LASTEXITCODE
        $probe.Stop()
        Write-Output "GMIE fixture broker metadata probe exit=$probeExit elapsed_ms=$($probe.ElapsedMilliseconds)"
        if ($probeExit -ne 0) { throw 'Isolated GMIE Kafka did not become ready.' }
        $env:GMIE_FIXTURE_BROKER_PORT = $port.ToString()
        $env:GMIE_FIXTURE_BROKER_SECRET = $secret
        $env:GMIE_FIXTURE_BROKER_TLS_PORT = $tlsPort.ToString()
        $env:GMIE_FIXTURE_BROKER_TLS_CA = $certificate
        Write-Output "GMIE fixture $brokerName using 127.0.0.1:$port and TLS 127.0.0.1:$tlsPort (authenticated loopback Kafka)"
    }
    $mavenOptions = @('-B', '-ntp', '-Dgmie.fixture.it=true')
    if ($Broker) { $mavenOptions += '-Dgmie.broker.it=true' }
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
    if ($brokerTls -and (Split-Path -Leaf $brokerTls) -eq "$fixtureName-broker-tls" -and
            (Split-Path -Parent $brokerTls) -eq [IO.Path]::GetFullPath($env:TEMP)) {
        foreach ($file in @('server.p12','root.pem')) {
            $item = Join-Path $brokerTls $file
            if (Test-Path -LiteralPath $item -PathType Leaf) { Remove-Item -LiteralPath $item }
        }
        if ((Test-Path -LiteralPath $brokerTls) -and @(Get-ChildItem -LiteralPath $brokerTls -Force).Count -eq 0) {
            Remove-Item -LiteralPath $brokerTls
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

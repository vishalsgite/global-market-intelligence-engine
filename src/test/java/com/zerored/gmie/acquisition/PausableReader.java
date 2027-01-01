package com.zerored.gmie.acquisition;

import static com.zerored.gmie.acquisition.MbdcReplayPostgresTest.FIXTURE;
import static com.zerored.gmie.acquisition.MbdcSupervisorPostgresTest.TRUST;
import static com.zerored.gmie.acquisition.OperationalQuotePostgresTest.docker;
import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Path;
import java.util.*;

/** A single disposable packaged JVM. Never accepts a PID, container or target from the caller. */
final class PausableReader implements AutoCloseable {
    private static final String IMAGE="eclipse-temurin@sha256:29a28010cbba870b62ada5c495c258393aef8476c9ba886059de4901024bbd6b";
    private final String label=System.getenv(FIXTURE+"LABEL");
    private final String token=UUID.randomUUID().toString();
    private String id;

    List<String> create(ProcessBuilder builder,Path jar) throws Exception {
        assertNull(id);
        assertTrue(label.matches("[a-f0-9]{32}"));
        String broker=docker("ps","-q","--no-trunc","--filter","label=gmie.fixture="+label,
                "--filter","name=^/gmie-41d-"+label+"-broker$");
        assertTrue(broker.matches("[a-f0-9]{64}"));
        var args=new ArrayList<>(List.of("create","--pull=never","-i","--network","container:"+broker,
                "--label","gmie.fixture="+label,"--label","gmie.reader="+token,"--memory","256m",
                "--cpus","2","--workdir","/app","--entrypoint","java",
                "--mount","type=bind,source="+jar+",target=/app/reader-fixture.jar,readonly",
                "--mount","type=bind,source="+Path.of("target/test-classes").toAbsolutePath()+",target=/app/target/test-classes,readonly",
                "--mount","type=bind,source="+TRUST+",target=/run/fixture/ca.pem,readonly"));
        var settings=builder.command();
        for(String key:List.of(FIXTURE+"LABEL",FIXTURE+"MARKER",FIXTURE+"RUNTIME","GMIE_FIXTURE_BROKER_SECRET"))
            args.addAll(List.of("--env",key));
        args.add(IMAGE);
        args.add("-Dgmie.fixture.container=true");
        for(String option:settings.subList(1,settings.size())) args.add(option.equals(jar.toString())?"reader-fixture.jar":option);
        // Environment names only on the command line. Scope credentials to this disposable child.
        var command=new ArrayList<>(List.of("docker"));
        command.addAll(args);
        var launch=new ProcessBuilder(command);
        launch.environment().putAll(builder.environment());
        var created=launch.start();
        assertTrue(created.waitFor(30,java.util.concurrent.TimeUnit.SECONDS));
        assertEquals(0,created.exitValue());
        id=new String(created.getInputStream().readAllBytes(),java.nio.charset.StandardCharsets.US_ASCII).trim();
        verify();
        return List.of("docker","start","-ai",id);
    }

    private void verify() throws Exception {
        assertTrue(id.matches("[a-f0-9]{64}"));
        assertEquals(id,docker("ps","-aq","--no-trunc","--filter","id="+id,
                "--filter","label=gmie.fixture="+label,"--filter","label=gmie.reader="+token));
    }

    AutoCloseable pause() throws Exception {
        verify();
        docker("pause",id);
        assertEquals("true",docker("inspect","--format","{{.State.Paused}}",id));
        return () -> {
            verify();
            docker("unpause",id);
            assertEquals("false",docker("inspect","--format","{{.State.Paused}}",id));
        };
    }

    @Override public void close() throws Exception {
        if(id==null) return;
        verify();
        if("true".equals(docker("inspect","--format","{{.State.Paused}}",id))) docker("unpause",id);
        docker("rm","-f",id);
        id=null;
    }
}

package com.zerored.gmie.acquisition;

import static com.zerored.gmie.acquisition.MbdcReplayPostgresTest.FIXTURE;
import static com.zerored.gmie.acquisition.OperationalQuotePostgresTest.db;
import static com.zerored.gmie.acquisition.OperationalQuotePostgresTest.docker;
import static org.junit.jupiter.api.Assertions.*;

import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;
import org.postgresql.ds.PGSimpleDataSource;

/** One verifier-owned container. No owner-supplied hosts, archives, paths or shared ports. */
final class RecoveryFixture {
    private final String id=System.getenv(FIXTURE+"CONTAINER");
    private final String label=System.getenv(FIXTURE+"LABEL");

    RecoveryFixture() throws Exception {
        assertTrue(id.matches("[a-f0-9]{64}") && label.matches("[a-f0-9]{32}"));
        assertEquals("127.0.0.1:"+System.getenv(FIXTURE+"PORT"),bound(5432));
        for(int port=5541;port<=5543;port++) bound(port);
        exec("mkdir -m 700 /tmp/gmie-dr /tmp/gmie-dr/wal");
    }

    private String bound(int port) throws Exception {
        assertEquals(id,docker("ps","-q","--no-trunc","--filter","id="+id,"--filter","label=gmie.fixture="+label,
                "--filter","name=^/gmie-41d-"+label+"-production-contract$"));
        var address=docker("port",id,port+"/tcp");
        assertTrue(address.matches("127[.]0[.]0[.]1:[0-9]+"));
        return address;
    }

    PGSimpleDataSource source(int port,String role) throws Exception {
        var ds=db(role,FIXTURE);
        ds.setPortNumbers(new int[]{Integer.parseInt(bound(port).split(":")[1])});
        return ds;
    }

    String exec(String commands) throws Exception {
        bound(5432);
        var job=new ProcessBuilder("docker","exec","-i","--user","postgres",id,"sh","-eu")
                .redirectErrorStream(true).start();
        try(var input=job.getOutputStream()) {
            input.write(("umask 077\ncd /tmp\nexport PGUSER=postgres\n"+commands+"\n").getBytes(StandardCharsets.UTF_8));
        }
        assertTrue(job.waitFor(100,TimeUnit.SECONDS),"Timed out in isolated backup tool");
        var result=new String(job.getInputStream().readAllBytes(),StandardCharsets.UTF_8).strip();
        assertEquals(0,job.exitValue(),() -> result.replaceAll("(?i).*(password|scram|digest).*","[redacted]"));
        return result;
    }

    String scalar(int port,String sql) throws Exception {
        return exec("psql -XqAt -v ON_ERROR_STOP=1 -p "+port+" -d gmie_operational <<'SQL'\n"
                +"SET search_path=gmie_operational,pg_catalog;\n"+sql+";\nSQL");
    }

    String control(int port,String operation) throws Exception {
        String controls=java.nio.file.Files.readString(java.nio.file.Path.of("scripts","operational-recovery.sql"));
        return scalar(port,controls+"\n"+operation);
    }

    void refuseBlockedBackup() throws Exception {
        try(var connection=db("migrator",FIXTURE).getConnection();var statement=connection.createStatement()) {
            connection.setAutoCommit(false);
            statement.setQueryTimeout(5);
            statement.execute("LOCK gmie_operational.normalized_evidence IN ACCESS EXCLUSIVE MODE");
            try {
                exec("""
                    cd gmie-dr
                    if pg_dump -Fc --lock-wait-timeout=500 -f blocked.dump gmie_operational 2>blocked.log; then exit 3; fi
                    grep -q 'timeout' blocked.log
                    """);
            } finally {
                connection.rollback();
            }
        }
    }

    void dump() throws Exception {
        exec("""
                cd gmie-dr
                pg_dump -Fc -f operational.dump gmie_operational
                pg_restore -l operational.dump >/dev/null
                head -c 256 operational.dump > truncated.dump
                if pg_restore -l truncated.dump >/dev/null 2>&1; then exit 2; fi
                pg_dumpall --roles-only | grep 'ROLE gmie_ops_' > roles.sql
                """);
    }

    void physicalBackup() throws Exception {
        exec("""
                cd gmie-dr
                pg_basebackup -D seed -c fast -X stream
                pg_verifybackup seed
                cp -a seed physical
                cp -a seed pitr
                cp -a seed incomplete
                rm incomplete/PG_VERSION
                if pg_verifybackup incomplete >/dev/null 2>&1; then exit 2; fi
                """);
    }

    void archive(boolean retired) throws Exception {
        String point=retired?"gmie_retired":"gmie_dr";
        assertFalse(scalar(5432,"SELECT pg_create_restore_point('"+point+"')").isEmpty());
        String segment=scalar(5432,"SELECT pg_walfile_name(pg_switch_wal())");
        assertTrue(segment.matches("[0-9A-F]{24}"));
        exec("""
                cd gmie-dr
                for i in $(seq 1 30); do
                    if test -s wal/%s; then exit 0; fi
                    sleep 1
                done
                exit 2
                """.formatted(segment));
    }

    void rewindFromSeed() throws Exception {
        exec("""
                cd gmie-dr
                pg_ctl -D pitr -w -m fast stop
                mv pitr preflight
                cp -a seed pitr
                """);
        recover(5543,false);
    }

    void recover(int port,boolean restart) throws Exception {
        assertTrue(port==5542 || port==5543);
        String name=port==5542?"physical":"pitr";
        if (port==5543 && !restart) exec("""
                cd gmie-dr
                cat >> pitr/postgresql.auto.conf <<'END'
                restore_command = 'cp /tmp/gmie-dr/wal/%f %p'
                recovery_target_name = 'gmie_dr'
                recovery_target_action = 'promote'
                END
                if test -d preflight; then echo "recovery_target_name = 'gmie_retired'" >> pitr/postgresql.auto.conf; fi
                touch pitr/recovery.signal
                """);
        exec("""
                cd gmie-dr
                pg_ctl -D %1$s -l %1$s.log -m fast -w -t 50 -o "-p %2$d -c listen_addresses=* -c shared_buffers=32MB -c archive_mode=off -c track_commit_timestamp=on" %3$s || { tail -12 %1$s.log; exit 1; }
                for i in $(seq 1 25); do
                    if test "$(psql -XqAt -p %2$d -d postgres -c 'SELECT pg_is_in_recovery()')" = f; then exit 0; fi
                    sleep 1
                done
                exit 2
                """.formatted(name,port,restart?"restart":"start"));
        scalar(port,"CHECKPOINT");
    }

    void logical() throws Exception {
        exec("""
                cd gmie-dr
                initdb -D logical --auth-local=trust --auth-host=scram-sha-256 >/dev/null
                echo 'host all all all scram-sha-256' >> logical/pg_hba.conf
                pg_ctl -D logical -l logical.log -o "-p 5541 -c listen_addresses=* -c shared_buffers=32MB -c track_commit_timestamp=on" -w start
                psql -Xq -v ON_ERROR_STOP=1 -p 5541 -d postgres -f roles.sql
                createdb -p 5541 gmie_incomplete
                n=$(wc -c < operational.dump)
                head -c "$((n * 3 / 4))" operational.dump > interrupted.dump
                if pg_restore -p 5541 -1 --exit-on-error -d gmie_incomplete interrupted.dump >/dev/null 2>&1; then exit 3; fi
                test "$(psql -XqAt -p 5541 -d gmie_incomplete -c "SELECT to_regnamespace('gmie_operational') IS NULL")" = t
                pg_restore -p 5541 --exit-on-error --create -d postgres operational.dump
                """);
    }
}

package com.zerored.gmie.evidence;

import static com.zerored.gmie.source.SourceCatalog.identifier;

import com.zerored.gmie.source.SourceCatalog.DatasetId;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Objects;

public final class ObservationIdentity {
    public enum Namespace { LIVE, HISTORICAL, SYNTHETIC }
    public enum Kind { SOURCE_OBSERVATION, SOURCE_DOCUMENT, LOGICAL_OBSERVATION, REVISION, EVENT, ASSESSMENT, PUBLICATION }

    public record Scope(DatasetId dataset, Namespace namespace) {
        public Scope {
            Objects.requireNonNull(dataset);
            Objects.requireNonNull(namespace);
            if (dataset.provider().synthetic() != (namespace == Namespace.SYNTHETIC)) {
                throw new IllegalArgumentException("Observation namespace does not match source");
            }
        }

        public Id id(Kind kind, String nativeComponent) {
            return digest(kind, namespace.name(), dataset.provider().family().name(), dataset.provider().name(),
                    dataset.name(), identifier(nativeComponent));
        }

        public Id revision(Id observation, String nativeRevision) {
            if (observation.kind() != Kind.LOGICAL_OBSERVATION) {
                throw new IllegalArgumentException("Expected logical observation identifier");
            }
            return digest(Kind.REVISION, namespace.name(), dataset.provider().family().name(),
                    dataset.provider().name(), dataset.name(), observation.key(), identifier(nativeRevision));
        }
    }

    public static final class Id {
        private final Kind kind;
        private final String key;

        private Id(Kind kind, String key) {
            this.kind = kind;
            this.key = key;
        }

        public Kind kind() {
            return kind;
        }

        public String key() {
            return key;
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof Id id && kind == id.kind && key.equals(id.key);
        }

        @Override
        public int hashCode() {
            return Objects.hash(kind, key);
        }

        @Override
        public String toString() {
            return "gmie:v1:" + kind.name() + ":" + key;
        }
    }

    private ObservationIdentity() { }

    /** Frames identity coordinates. These are identifiers and definition metadata, never market values. */
    public static String versionedSourceKey(String version, String... coordinates) {
        return identifier(version) + ":" + hash("gmie.source-coordinates." + version, coordinates);
    }

    private static Id digest(Kind kind, String... fields) {
        return new Id(kind, hash("gmie.identity.v1." + kind.name(), fields));
    }

    // Package-private. Callers outside evidence cannot fingerprint payloads directly.
    static String hash(String domain, String... parts) {
        try {
            var buffer = new ByteArrayOutputStream();
            try (var canonical = new DataOutputStream(buffer)) {
                writeComponent(canonical, domain);
                canonical.writeInt(parts.length);
                for (var part : parts) {
                    writeComponent(canonical, part);
                }
            }
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(buffer.toByteArray()));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 unavailable", impossible);
        } catch (IOException impossibleForMemory) {
            throw new UncheckedIOException(impossibleForMemory);
        }
    }

    private static void writeComponent(DataOutputStream output, String value) throws IOException {
        var bytes = value.getBytes(StandardCharsets.UTF_8);
        output.writeInt(bytes.length);
        output.write(bytes);
    }
}

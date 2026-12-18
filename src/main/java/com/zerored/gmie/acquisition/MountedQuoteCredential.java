package com.zerored.gmie.acquisition;

import java.io.IOException;
import java.nio.channels.Channels;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFileAttributes;
import java.nio.file.attribute.PosixFilePermission;
import java.util.Optional;
import java.util.Set;

/** Resolves only the approved opaque credential edition from a restricted POSIX mount. */
public final class MountedQuoteCredential implements OperationalQuoteWorker.Credential {
    private final Path directory;

    public MountedQuoteCredential(Path directory) {
        if (!directory.isAbsolute() || !directory.normalize().equals(directory)) {
            throw new IllegalArgumentException("Credential directory requires an absolute normalized path");
        }
        this.directory = directory;
    }

    @Override
    public Optional<String> resolve(String edition) {
        if (edition == null || !edition.matches("[A-Za-z0-9][A-Za-z0-9_-]{0,79}")) return Optional.empty();
        var file = directory.resolve(edition);
        try {
            if (!directory.toRealPath().equals(directory)) return Optional.empty();
            var folder = Files.readAttributes(directory, PosixFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
            if (!folder.isDirectory() || writableByOthers(folder.permissions())
                    || folder.permissions().contains(PosixFilePermission.OTHERS_EXECUTE)) return Optional.empty();
            var entry = Files.readAttributes(file, PosixFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
            if (!entry.isRegularFile() || entry.size() > 4098 || writableByOthers(entry.permissions())
                    || entry.permissions().contains(PosixFilePermission.OTHERS_READ)) return Optional.empty();
            try (var contents = Channels.newInputStream(Files.newByteChannel(file,
                    Set.of(StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS)))) {
                return token(contents.readNBytes(4099));
            }
        } catch (IOException | UnsupportedOperationException | SecurityException blocked) {
            return Optional.empty();
        }
    }

    static Optional<String> token(byte[] bytes) {
        if (bytes.length < 1 || bytes.length > 4098) return Optional.empty();
        var value = new String(bytes, StandardCharsets.US_ASCII);
        if (value.endsWith("\n")) value = value.substring(0, value.length() - 1);
        if (value.endsWith("\r")) value = value.substring(0, value.length() - 1);
        return ProviderHttpTransport.validToken(value) ? Optional.of(value) : Optional.empty();
    }

    private static boolean writableByOthers(Set<PosixFilePermission> permissions) {
        return permissions.contains(PosixFilePermission.OTHERS_WRITE) || permissions.contains(PosixFilePermission.GROUP_WRITE);
    }

    @Override public String toString() { return "Mounted quote credentials"; }
}

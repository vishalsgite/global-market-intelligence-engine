package com.zerored.gmie.verification;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "gmie-verification", ignoreUnknownFields = false)
public record VerificationSettings(Instant anchor, boolean acquisitionEnabled, Duration pollInterval,
        Duration newsPollInterval, int newsBatchSize, String featureTokenHash, String constituentTokenHash) {
    public VerificationSettings {
        Objects.requireNonNull(anchor, "A stable verification scenario anchor is required");
        Objects.requireNonNull(pollInterval);
        Objects.requireNonNull(newsPollInterval);
        if (pollInterval.compareTo(Duration.ofSeconds(1)) < 0 || pollInterval.compareTo(Duration.ofMinutes(1)) > 0
                || newsPollInterval.compareTo(Duration.ofSeconds(1)) < 0 || newsPollInterval.compareTo(Duration.ofMinutes(2)) > 0
                || newsBatchSize < 1 || newsBatchSize > 30 || !validHash(featureTokenHash)
                || !validHash(constituentTokenHash) || featureTokenHash.equals(constituentTokenHash)) {
            throw new IllegalArgumentException("Invalid isolated verification settings");
        }
    }

    private static boolean validHash(String input) { return input != null && input.matches("[0-9a-f]{64}"); }

    @Override public String toString() { return "GMIE isolated verification settings"; }
}

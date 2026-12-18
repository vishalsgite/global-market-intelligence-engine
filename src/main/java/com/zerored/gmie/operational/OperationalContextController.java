package com.zerored.gmie.operational;

import com.zerored.gmie.config.GmieProperties;
import com.zerored.gmie.evidence.Eligibility;
import com.zerored.gmie.storage.OperationalRepository;
import com.zerored.gmie.storage.OperationalRepository.Audience;
import jakarta.servlet.http.HttpServletRequest;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Semaphore;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Independent access to permitted global context for either recipient. */
@RestController
@Profile("operational")
@ConditionalOnProperty(prefix = "gmie-operational", name = {"enabled", "output-enabled"}, havingValue = "true")
@RequestMapping("/v1/operational")
final class OperationalContextController {
    private static final String SCHEMA = "gmie-operational-global-context-v1";
    private static final Set<String> PARAMETERS = Set.of("schema", "route", "decision", "horizon");
    private final OperationalRepository repository;
    private final GmieProperties properties;
    private final Eligibility.RolePolicy freshness;
    private final Semaphore requests = new Semaphore(4);

    OperationalContextController(OperationalRepository repository, GmieProperties properties,
                                 @org.springframework.beans.factory.annotation.Value("${gmie-operational.current-quote-age-seconds:60}") int seconds) {
        this.repository = repository;
        this.properties = properties;
        this.freshness = quotePolicy(seconds);
    }

    static Eligibility.RolePolicy quotePolicy(int seconds) {
        if (seconds < 1 || seconds > 3600) throw new IllegalArgumentException("Invalid current quote age policy");
        return new Eligibility.RolePolicy(Duration.ZERO, Optional.of(Duration.ofSeconds(seconds)));
    }

    @GetMapping("/features/global-context")
    ResponseEntity<?> features(HttpServletRequest request) {
        return read(request, Audience.SERVICE_3);
    }

    @GetMapping("/constituents/global-context")
    ResponseEntity<?> constituents(HttpServletRequest request) {
        return read(request, Audience.CONSTITUENT_ENGINE);
    }

    private ResponseEntity<?> read(HttpServletRequest request, Audience audience) {
        if (!request.isSecure()) return error(403, "TLS_REQUIRED");
        if (!requests.tryAcquire()) return error(429, "BUSY");
        try {
            var authorization = List.copyOf(java.util.Collections.list(request.getHeaders(HttpHeaders.AUTHORIZATION)));
            if (authorization.size() != 1 || !authorization.getFirst().matches("Bearer [A-Za-z0-9_-]{43,128}")) {
                return error(401, "AUTHORIZATION_DENIED");
            }
            if (request.getQueryString() == null || request.getQueryString().length() > 512
                    || request.getContentLengthLong() > 0 || request.getHeader("Transfer-Encoding") != null) {
                return error(400, "INVALID_REQUEST");
            }
            var params = request.getParameterMap();
            if (!params.keySet().equals(PARAMETERS) || params.values().stream().anyMatch(values -> values.length != 1)
                    || !SCHEMA.equals(request.getParameter("schema"))) return error(400, "INVALID_REQUEST");
            var text = request.getParameter("route");
            var route = UUID.fromString(text);
            if (!route.toString().equals(text)) return error(400, "INVALID_REQUEST");
            var decision = Instant.parse(request.getParameter("decision"));
            int horizon = Integer.parseInt(request.getParameter("horizon"));
            if (!properties.forecastMinutes().contains(horizon) || decision.isAfter(Instant.now())) return error(400, "INVALID_REQUEST");
            var quote = repository.recipientCurrentQuote(audience, digest(authorization.getFirst().substring(7)), route, decision, freshness);
            if (quote.isEmpty()) return error(401, "AUTHORIZATION_DENIED");
            var permitted = quote.orElseThrow();
            var generated = Instant.now();
            if (permitted.expires() != null && !generated.isBefore(permitted.expires())) return error(503, "EXPIRED");
            var assessment = com.zerored.gmie.evidence.ObservationIdentity.versionedSourceKey("operational-context-assessment-v1",
                    audience.name(), permitted.recipient().toString(), route.toString(), decision.toString(), Integer.toString(horizon),
                    permitted.state().name(), java.util.Objects.toString(permitted.revisionId(), ""),
                    java.util.Objects.toString(permitted.expires(), ""), Boolean.toString(permitted.amount() != null));
            return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(
                    new Reply(SCHEMA, "NIFTY", audience, decision, horizon, assessment, generated, permitted));
        } catch (OperationalRepository.Unavailable unavailable) {
            return error(503, "STORAGE_UNAVAILABLE");
        } catch (IllegalArgumentException | java.time.DateTimeException invalid) {
            return error(400, "INVALID_REQUEST");
        } finally {
            requests.release();
        }
    }

    static String digest(String credential) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(credential.getBytes(StandardCharsets.US_ASCII)));
        } catch (NoSuchAlgorithmException unavailable) {
            throw new IllegalStateException("Operational authentication unavailable", unavailable);
        }
    }

    private static ResponseEntity<Map<String, String>> error(int status, String state) {
        return ResponseEntity.status(status).cacheControl(CacheControl.noStore()).body(Map.of("state", state));
    }

    record Reply(String schema, String underlying, Audience audience, Instant decision, int horizon,
                 String assessmentId, Instant generated, OperationalRepository.ReleasedQuote context) { }
}

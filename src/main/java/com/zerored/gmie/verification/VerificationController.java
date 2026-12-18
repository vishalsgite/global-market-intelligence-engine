package com.zerored.gmie.verification;

import com.zerored.gmie.constituent.ConstituentAuthority;
import com.zerored.gmie.constituent.ConstituentPlan;
import com.zerored.gmie.consumer.ConsumerContract;
import com.zerored.gmie.event.EventModel;
import com.zerored.gmie.integration.IntelligenceWire;
import com.zerored.gmie.news.NewsPlanning.Target;
import com.zerored.gmie.source.SourceCatalog;
import com.zerored.gmie.storage.FixtureDatabase;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.Semaphore;
import org.springframework.context.annotation.Profile;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@RestController
@Profile("verification")
@RequestMapping("/v1/verification")
final class VerificationController {
    private static final int MAX_REQUEST_BYTES = 8192;
    private static final Set<String> REQUIRED = Set.of("schema", "attempt", "decision", "effectiveFrom", "horizon");
    private static final JsonMapper JSON = JsonMapper.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
    private final VerificationRuntime runtime;
    private final byte[] featureHash;
    private final byte[] constituentHash;
    private final Semaphore requests = new Semaphore(4);

    VerificationController(VerificationRuntime runtime) {
        this.runtime = runtime;
        featureHash = HexFormat.of().parseHex(runtime.settings.featureTokenHash());
        constituentHash = HexFormat.of().parseHex(runtime.settings.constituentTokenHash());
    }

    @GetMapping("/status")
    Map<String, Object> status() {
        return Map.of("mode", "SYNTHETIC", "runtime", runtime.state().name(), "acquisitionOwner", runtime.ownsAcquisition(),
                "schedulerEnabled", runtime.settings.acquisitionEnabled(), "newsEditionsAdmitted", runtime.scenario.news.editionsAdmitted(),
                "economicReleaseAdmitted", runtime.scenario.economics.ready(), "providerConnectivity", "FIXTURE_ONLY",
                "upstreamEligibility", "FIXTURE_ONLY", "predictiveQualification", "UNQUALIFIED");
    }

    @PostMapping(path = "/features", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<byte[]> features(HttpServletRequest request) {
        return retrieve(request, false);
    }

    @PostMapping(path = "/constituents", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<byte[]> constituents(HttpServletRequest request) {
        return retrieve(request, true);
    }

    private ResponseEntity<byte[]> retrieve(HttpServletRequest request, boolean constituent) {
        var lane = constituent ? "constituent" : "features";
        if (!authenticate(request, constituent ? constituentHash : featureHash)) return error(lane, 401, "AUTHENTICATION_REQUIRED");
        if (!requests.tryAcquire()) return error(lane, 429, "BUSY");
        long started = System.nanoTime();
        try {
            if (request.getContentLengthLong() > MAX_REQUEST_BYTES) return error(lane, 413, "REQUEST_LIMIT");
            var bytes = request.getInputStream().readNBytes(MAX_REQUEST_BYTES + 1);
            if (bytes.length > MAX_REQUEST_BYTES) return error(lane, 413, "REQUEST_LIMIT");
            var input = parse(JSON.readTree(bytes), constituent);
            var result = runtime.meters.timer("gmie.verification.assessment", "audience", lane).record(() ->
                    runtime.scenario.readSnapshot(() -> constituent ? constituent(input) : runtime.scenario.exchange.features(IntelligenceWire.VERSION,
                            VerificationScenario.FEATURE_RECIPIENT, input.attempt(), VerificationScenario.features(input.decision(),
                                    input.effective(), input.horizon(), input.comparison()), Optional.of(runtime.scenario.policyRate(
                                            input.attempt(), input.decision(), input.horizon(), input.comparison())))));
            if (result.state() == IntelligenceWire.State.AUTHORIZATION_DENIED) return error(lane, 403, "AUTHORIZATION_DENIED");
            if (result.state() == IntelligenceWire.State.LIMIT_EXCEEDED) return error(lane, 422, "RESPONSE_LIMIT");
            if (result.state() == IntelligenceWire.State.INCOMPATIBLE) return error(lane, 400, "INCOMPATIBLE");
            byte[] response = runtime.meters.timer("gmie.verification.serialization", "audience", lane)
                    .record(() -> IntelligenceWire.encode(result));
            count(lane, result.state().name());
            return json(200, response);
        } catch (Forbidden excluded) {
            return error(lane, 403, "AUTHORIZATION_DENIED");
        } catch (FixtureDatabase.StorageUnavailable outage) {
            return error(lane, 503, "STORAGE_UNAVAILABLE");
        } catch (IOException | IllegalArgumentException | java.time.DateTimeException | tools.jackson.core.JacksonException invalid) {
            return error(lane, 400, "INVALID_REQUEST");
        } finally {
            runtime.meters.timer("gmie.verification.http.total", "audience", lane)
                    .record(System.nanoTime() - started, java.util.concurrent.TimeUnit.NANOSECONDS);
            requests.release();
        }
    }

    private IntelligenceWire.Frame constituent(Query input) {
        var selections = input.targets().stream().map(target -> new ConsumerContract.Selection(target, Optional.empty())).toList();
        var query = new ConsumerContract.Request(ConsumerContract.VERSION, VerificationNews.POLICY, input.attempt(),
                ConsumerContract.Role.CONSTITUENT_ENGINE, ConsumerContract.Purpose.HISTORICAL_FEATURE_RESEARCH,
                ConstituentAuthority.INDEX, selections, VerificationRights.cut(input.decision()),
                new ConstituentPlan.EventSpan(input.effective(), input.decision()), input.comparison().map(VerificationRights::cut), input.horizon(),
                Set.of(ConsumerContract.Category.COMPANY_NEWS, ConsumerContract.Category.SECTOR_NEWS),
                ConsumerContract.CoverageRequirement.BEST_EFFORT, Optional.empty());
        return runtime.scenario.exchange.constituent(IntelligenceWire.VERSION, VerificationScenario.CONSTITUENT_RECIPIENT, query);
    }

    private Query parse(JsonNode node, boolean constituent) {
        if (node == null || !node.isObject()) throw new IllegalArgumentException("Invalid request");
        var allowed = new HashSet<>(REQUIRED);
        allowed.add("comparison");
        if (constituent) allowed.add("targets");
        if (!allowed.containsAll(node.propertyNames()) || !node.propertyNames().containsAll(REQUIRED)
                || !IntelligenceWire.VERSION.equals(string(node, "schema"))) throw new IllegalArgumentException("Invalid schema");
        var attempt = SourceCatalog.identifier(string(node, "attempt"));
        var decision = Instant.parse(string(node, "decision"));
        var effective = Instant.parse(string(node, "effectiveFrom"));
        var earlier = node.has("comparison") ? Optional.of(Instant.parse(string(node, "comparison"))) : Optional.<Instant>empty();
        if (decision.isAfter(runtime.clock.instant()) || effective.isAfter(decision) || Duration.between(effective, decision).compareTo(Duration.ofDays(1)) > 0
                || earlier.filter(at -> !at.isBefore(decision)).isPresent()) throw new IllegalArgumentException("Invalid decision bounds");
        var value = string(node, "horizon");
        EventModel.Horizon horizon;
        if (value.matches("MINUTES:(1|3|5|10|15|25)")) {
            int minutes = Integer.parseInt(value.substring(8));
            if (!runtime.properties.forecastMinutes().contains(minutes)) throw new IllegalArgumentException("Unsupported horizon");
            horizon = new EventModel.Forecast(minutes);
        } else {
            var window = com.zerored.gmie.config.GmieProperties.ResearchWindow.valueOf(value);
            if (!runtime.properties.researchWindows().contains(window)) throw new IllegalArgumentException("Unsupported window");
            horizon = new EventModel.Research(window);
        }
        var targets = new ArrayList<Target>();
        if (constituent) {
            var ids = node.path("targets");
            if (!ids.isArray() || ids.isEmpty() || ids.size() > 2) throw new IllegalArgumentException("Invalid target scope");
            for (var id : ids) {
                if (!id.isString()) throw new IllegalArgumentException("Invalid target");
                Target target = switch (id.stringValue()) {
                    case "company" -> VerificationNews.COMPANY;
                    case "sector" -> VerificationNews.SECTOR;
                    default -> throw new Forbidden();
                };
                if (targets.contains(target)) throw new IllegalArgumentException("Duplicate target");
                targets.add(target);
            }
        }
        return new Query(attempt, decision, effective, earlier, horizon, List.copyOf(targets));
    }

    private static String string(JsonNode node, String key) {
        var value = node.path(key);
        if (!value.isString() || value.stringValue().isEmpty() || value.stringValue().length() > 120) {
            throw new IllegalArgumentException("Invalid request field");
        }
        return value.stringValue();
    }

    private static boolean authenticate(HttpServletRequest request, byte[] expected) {
        var headers = request.getHeaders(HttpHeaders.AUTHORIZATION);
        if (!headers.hasMoreElements()) return false;
        var value = headers.nextElement();
        if (headers.hasMoreElements() || !value.matches("Bearer [a-f0-9]{64}")) return false;
        try {
            return MessageDigest.isEqual(expected, MessageDigest.getInstance("SHA-256").digest(
                    value.substring(7).getBytes(StandardCharsets.US_ASCII)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 unavailable", impossible);
        }
    }

    private void count(String lane, String disposition) {
        runtime.meters.counter("gmie.verification.http", "audience", lane, "outcome", disposition).increment();
    }

    private ResponseEntity<byte[]> error(String lane, int code, String state) {
        count(lane, state);
        var response = ResponseEntity.status(code).cacheControl(CacheControl.noStore()).contentType(MediaType.APPLICATION_JSON);
        if (code == 401) response.header(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
        return response.body(JSON.writeValueAsBytes(Map.of("state", state)));
    }

    private static ResponseEntity<byte[]> json(int status, byte[] body) {
        return ResponseEntity.status(status).cacheControl(CacheControl.noStore()).contentType(MediaType.APPLICATION_JSON)
                .header("X-GMIE-Mode", "SYNTHETIC").body(body);
    }

    private record Query(String attempt, Instant decision, Instant effective, Optional<Instant> comparison,
            EventModel.Horizon horizon, List<Target> targets) { }
    private static final class Forbidden extends RuntimeException { }
}

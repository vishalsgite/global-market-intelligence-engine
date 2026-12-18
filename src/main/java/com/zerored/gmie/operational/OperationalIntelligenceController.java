package com.zerored.gmie.operational;

import com.zerored.gmie.config.GmieProperties;
import com.zerored.gmie.integration.IntelligenceWire;
import com.zerored.gmie.storage.OperationalRepository;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Semaphore;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Bounded access to installed intelligence plans. Each audience has its own operational grant. */
@RestController
@Profile("operational")
@ConditionalOnProperty(prefix = "gmie-operational", name = {"enabled", "output-enabled"}, havingValue = "true")
@RequestMapping("/v1/operational")
final class OperationalIntelligenceController {
    private static final Set<String> PARAMETERS = Set.of("schema", "plan", "decision", "horizon", "attempt");
    private final OperationalRepository repository;
    private final ObjectProvider<OperationalIntelligencePlans> plans;
    private final ObjectProvider<ApprovedIntelligencePlans> approved;
    private final GmieProperties settings;
    private final Clock clock = Clock.systemUTC();
    private final Semaphore parallel = new Semaphore(4);

    OperationalIntelligenceController(OperationalRepository repository, ObjectProvider<OperationalIntelligencePlans> plans,
                                       ObjectProvider<ApprovedIntelligencePlans> approved, GmieProperties settings) {
        this.repository = repository;
        this.plans = plans;
        this.approved = approved;
        this.settings = settings;
    }

    @GetMapping(path = "/features/intelligence", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> features(HttpServletRequest request) { return respond(request, IntelligenceWire.Audience.SERVICE_3); }

    @GetMapping(path = "/constituents/intelligence", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> constituents(HttpServletRequest request) { return respond(request, IntelligenceWire.Audience.CONSTITUENT_ENGINE); }

    private ResponseEntity<?> respond(HttpServletRequest request, IntelligenceWire.Audience audience) {
        if (!request.isSecure()) return error(403, "TLS_REQUIRED");
        if (!parallel.tryAcquire()) return error(429, "BUSY");
        try {
            var bearer = List.copyOf(java.util.Collections.list(request.getHeaders(HttpHeaders.AUTHORIZATION)));
            if (bearer.size() != 1 || !bearer.getFirst().matches("Bearer [A-Za-z0-9_-]{43,128}")) {
                return error(401, "AUTHORIZATION_DENIED");
            }
            if (request.getQueryString() == null || request.getQueryString().length() > 1024
                    || request.getContentLengthLong() > 0 || request.getHeader("Transfer-Encoding") != null) {
                return error(400, "INVALID_REQUEST");
            }
            var parameters = request.getParameterMap();
            var schema = request.getParameter("schema");
            if (!parameters.keySet().equals(PARAMETERS) || parameters.values().stream().anyMatch(values -> values.length != 1)
                    || !(IntelligenceWire.VERSION.equals(schema) || IntelligenceWire.APPROVED_VERSION.equals(schema))) {
                return error(400, "INVALID_REQUEST");
            }
            var planId = UUID.fromString(request.getParameter("plan"));
            if (!request.getParameter("plan").equals(planId.toString())) return error(400, "INVALID_REQUEST");
            var cut = Instant.parse(request.getParameter("decision"));
            var horizon = Integer.parseInt(request.getParameter("horizon"));
            var attempt = com.zerored.gmie.source.SourceCatalog.identifier(request.getParameter("attempt"));
            if (cut.isAfter(clock.instant()) || !settings.forecastMinutes().contains(horizon)) return error(400, "INVALID_REQUEST");
            var digest = OperationalContextController.digest(bearer.getFirst().substring(7));
            if (IntelligenceWire.APPROVED_VERSION.equals(schema)) {
                var approvedPlans = approved.getIfAvailable();
                var frame = approvedPlans == null ? Optional.<IntelligenceWire.Frame>empty()
                        : approvedPlans.evaluate(planId, audience, digest, cut, horizon, attempt);
                if (frame.isEmpty()) return error(403, "APPROVED_PLAN_UNAVAILABLE");
                var result = frame.orElseThrow();
                if (!clock.instant().isBefore(Instant.parse(result.expires()))) return error(403, "APPROVED_PLAN_UNAVAILABLE");
                return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(MediaType.APPLICATION_JSON)
                        .body(IntelligenceWire.encode(result));
            }
            var grant = repository.intelligenceAccess(planId, audience.name(), digest);
            if (grant.isEmpty()) return error(401, "AUTHORIZATION_DENIED");

            var installed = plans.getIfAvailable();
            var plan = installed == null ? Optional.<OperationalIntelligencePlans.Plan>empty() : installed.find(planId, audience);
            if (plan.isEmpty() || repository.environment() != OperationalRepository.Environment.VERIFICATION) {
                return error(503, "PLAN_UNAVAILABLE");
            }
            var authorized = grant.orElseThrow();
            var response = repository.readSnapshot(() -> plan.orElseThrow().evaluate(
                    new OperationalIntelligencePlans.Query(authorized.recipient(), attempt, cut, horizon)));
            if (!repository.intelligenceAccess(planId, audience.name(), digest).equals(grant)
                    || !clock.instant().isBefore(authorized.expires())) return error(401, "AUTHORIZATION_DENIED");
            if (response.audience() != audience || !response.recipient().equals(authorized.recipient())
                    || !response.decision().equals(cut.toString()) || !response.attempt().equals(attempt)
                    || !response.horizon().equals("MINUTES:" + horizon)) return error(503, "PLAN_UNAVAILABLE");
            var bounded = IntelligenceWire.capExpiry(response, authorized.expires());
            if (bounded.state() == IntelligenceWire.State.AUTHORIZATION_DENIED) return error(403, "AUTHORIZATION_DENIED");
            if (bounded.expires() == null || !clock.instant().isBefore(Instant.parse(bounded.expires()))) {
                return error(503, bounded.state().name());
            }
            return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(MediaType.APPLICATION_JSON)
                    .body(IntelligenceWire.encode(bounded));
        } catch (OperationalRepository.Unavailable unavailable) {
            return error(503, "EVIDENCE_UNAVAILABLE");
        } catch (IllegalArgumentException | java.time.DateTimeException invalid) {
            return error(400, "INVALID_REQUEST");
        } finally {
            parallel.release();
        }
    }

    private static ResponseEntity<Map<String, String>> error(int code, String state) {
        return ResponseEntity.status(code).cacheControl(CacheControl.noStore()).body(Map.of("state", state));
    }
}

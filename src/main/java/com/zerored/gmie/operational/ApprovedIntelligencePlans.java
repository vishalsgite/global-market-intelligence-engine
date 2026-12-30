package com.zerored.gmie.operational;

import com.zerored.gmie.integration.IntelligenceWire;
import com.zerored.gmie.storage.OperationalRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** Deployment selects the exact approved editions. PostgreSQL resolves authority, scope and rights. */
public final class ApprovedIntelligencePlans {
    private final OperationalRepository repository;
    private final Clock clock;
    private final Map<OperationalIntelligencePlans.Key, UUID> editions;

    public ApprovedIntelligencePlans(OperationalRepository repository, Clock clock, String selection) {
        this.repository = java.util.Objects.requireNonNull(repository);
        this.clock = java.util.Objects.requireNonNull(clock);
        var values = selection.split(",", -1);
        if (values.length > 64) throw new IllegalArgumentException("Too many operational intelligence plans");
        var bindings = new HashMap<OperationalIntelligencePlans.Key, UUID>();
        for (var value : values) {
            var parts = value.strip().split(":", -1);
            if (parts.length != 3) throw new IllegalArgumentException("Invalid approved intelligence plan binding");
            var key = new OperationalIntelligencePlans.Key(uuid(parts[0]), IntelligenceWire.Audience.valueOf(parts[1]));
            if (bindings.putIfAbsent(key, uuid(parts[2])) != null) {
                throw new IllegalArgumentException("Ambiguous approved intelligence plan");
            }
        }
        editions = Map.copyOf(bindings);
    }

    private static UUID uuid(String value) {
        var id = UUID.fromString(value);
        if (!id.toString().equals(value)) throw new IllegalArgumentException("Noncanonical plan identity");
        return id;
    }

    public Optional<IntelligenceWire.Frame> evaluate(UUID plan, IntelligenceWire.Audience audience, String digest,
                                                     Instant decision, int horizon, String attempt) {
        var edition = editions.get(new OperationalIntelligencePlans.Key(plan, audience));
        if (edition == null) return Optional.empty();
        var quotes = repository.intelligenceQuotes(plan, edition, audience.name(), digest, decision, horizon);
        if (quotes.isEmpty()) return Optional.empty();
        var now = clock.instant();
        var authority = quotes.getFirst();
        var expires = authority.planExpiry();
        var rows = new ArrayList<IntelligenceWire.Row>();
        for (var quote : quotes) {
            if (quote.expires() != null && quote.expires().isBefore(expires)) expires = quote.expires();
            if (quote.revision() != null && (quote.subjectId() == null
                    || (quote.predecessor() == null) != (quote.parentRevision() == null))) return Optional.empty();
            rows.add(project(quote));
        }
        // All values came from a single statement at the fixed cut. A second authorization/visibility
        // read rejects a changed source scope, disclosure, retention deadline or recipient grant.
        if (!quotes.equals(repository.intelligenceQuotes(plan, edition, audience.name(), digest, decision, horizon))
                || !clock.instant().isBefore(expires)) return Optional.empty();
        // The approved scope in this edition contains market context. Additional categories
        // remain explicitly unavailable until their own authority and evidence are installed.
        rows.add(new IntelligenceWire.Row("COVERAGE", "unbound-intelligence-categories", edition.toString(), null,
                "UNAVAILABLE", Map.of("kind", audience == IntelligenceWire.Audience.SERVICE_3
                        ? "MACRO_POLICY_SURPRISE_COMPANY_SECTOR" : "COMPANY_SECTOR_RELATIONSHIP"), List.of()));
        return Optional.of(IntelligenceWire.approvedFrame(repository.environment() == OperationalRepository.Environment.PRODUCTION,
                audience, authority.recipient(), authority.policy(), decision, "MINUTES:" + horizon, edition.toString(),
                attempt, now, expires, rows));
    }

    private static IntelligenceWire.Row project(OperationalRepository.PlanQuote quote) {
        var fields = new java.util.TreeMap<String, String>();
        var evidence = List.<IntelligenceWire.Evidence>of();
        if (quote.revision() != null) {
            fields.put("logicalObservationV1", quote.subjectId());
            if (quote.parentRevision() != null) fields.put("parentRevisionV1",quote.parentRevision());
            fields.put("calendarVersion", quote.calendar());
            fields.put("definition", quote.definition());
            fields.put("role", "CURRENT_MARKET");
            if (quote.amount() != null) {
                fields.put("value", quote.amount().stripTrailingZeros().toPlainString());
                fields.put("unit", quote.unit());
                fields.put("basis", quote.basis());
            } else if (!quote.discloseValue()) {
                fields.put("valueState", "AUTHORIZATION_DENIED");
            }
            evidence = List.of(new IntelligenceWire.Evidence(quote.revision(), quote.predecessor(), List.of(),
                    quote.visible().toString(), Map.of("source", quote.source().toString(), "generated", quote.generated().toString(),
                    "received", quote.received().toString(), "committed", quote.committed().toString())));
        }
        return new IntelligenceWire.Row("GLOBAL_CONTEXT", quote.cell() == null ? "unbound-market-context" : quote.cell(),
                quote.revision() == null ? "unavailable" : quote.revision(), quote.predecessor(), quote.state(), fields, evidence);
    }
}

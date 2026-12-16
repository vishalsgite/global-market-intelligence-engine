package com.zerored.gmie.source.india;

import static com.zerored.gmie.evidence.Observation.Unit.BASIS_POINTS;
import static com.zerored.gmie.evidence.Observation.Unit.PERCENT;
import static com.zerored.gmie.source.SourceCatalog.identifier;

import com.zerored.gmie.evidence.Observation;
import com.zerored.gmie.source.SourceCatalog;
import com.zerored.gmie.source.india.OfflineEconomicRelease.DecimalField;
import com.zerored.gmie.source.india.OfflineEconomicRelease.Edition;
import com.zerored.gmie.source.india.OfflineEconomicRelease.Expectation;
import com.zerored.gmie.source.india.OfflineEconomicRelease.Normalized;
import com.zerored.gmie.source.india.OfflineEconomicRelease.Publication;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Objects;
import java.util.Optional;

/** Mapping boundary for explicitly extracted and invented MPC resolution fields. */
public final class RbiMpcOfflineMapper {
    public static final String SCHEMA = "fixture-mpc-fields-v1";

    public enum DocumentKind { MPC_RESOLUTION, MEETING_SCHEDULE, MINUTES, SPEECH, LIQUIDITY_OPERATION, OTHER_RELEASE }
    public enum Instrument { LAF_POLICY_REPO }

    public record Meeting(LocalDate from, LocalDate through, String scheduleReference) {
        public Meeting {
            Objects.requireNonNull(from);
            Objects.requireNonNull(through);
            scheduleReference = identifier(scheduleReference);
            if (through.isBefore(from)) {
                throw new IllegalArgumentException("Invalid MPC meeting window");
            }
        }
    }

    public record ExtractedDecision(Publication publication, Edition edition, DocumentKind kind, String decisionId,
            Instrument instrument, LocalDate announcementDate, Optional<Meeting> scheduledMeeting,
            DecimalField announcedRate, Optional<DecimalField> previousRate, Optional<DecimalField> announcedMove,
            Optional<String> stance, Optional<LocalDate> effectiveDate, Optional<String> effectiveDateReference) { }

    public record Decision(Publication release, Edition edition, DocumentKind stage, String decisionId,
            Instrument instrument, LocalDate announcementDate, Optional<Meeting> scheduledMeeting,
            BigDecimal announcedPercent, Optional<BigDecimal> previousPercent, Optional<BigDecimal> announcedBasisPoints,
            Optional<String> stance, Optional<LocalDate> effectiveDate, Optional<String> effectiveDateReference,
            Expectation expectation) { }

    private final SourceCatalog.Dataset dataset;

    public RbiMpcOfflineMapper(SourceCatalog.Dataset dataset) {
        this.dataset = OfflineEconomicRelease.bind(dataset, SCHEMA);
    }

    public Normalized<Decision> map(ExtractedDecision input) {
        var release = input.publication();
        OfflineEconomicRelease.check(dataset, release);
        if (input.kind() != DocumentKind.MPC_RESOLUTION || input.instrument() != Instrument.LAF_POLICY_REPO) {
            throw new IllegalArgumentException("Expected an MPC policy repo resolution");
        }
        var id = identifier(input.decisionId());
        var day = Objects.requireNonNull(input.announcementDate());
        if (input.announcedRate() == null) {
            throw new IllegalArgumentException("Announced policy repo rate is required");
        }
        var actual = input.announcedRate().in(PERCENT);
        var previous = input.previousRate().map(field -> field.in(PERCENT));
        var move = input.announcedMove().map(field -> field.in(BASIS_POINTS));
        if (previous.isPresent() && move.isPresent()
                && actual.subtract(previous.orElseThrow()).movePointRight(2).compareTo(move.orElseThrow()) != 0) {
            throw new IllegalArgumentException("Reported repo move is inconsistent with supplied rates");
        }
        var stance = input.stance().map(RbiMpcOfflineMapper::stanceLabel);
        var effectiveReference = input.effectiveDateReference().map(SourceCatalog::identifier);
        if (input.effectiveDate().isPresent() != effectiveReference.isPresent()) {
            throw new IllegalArgumentException("Effective date and its evidence reference must occur together");
        }
        var decision = new Decision(release, input.edition(), input.kind(), id, input.instrument(), day,
                Objects.requireNonNull(input.scheduledMeeting()), actual, previous, move, stance, input.effectiveDate(),
                effectiveReference, Expectation.UNAVAILABLE);
        var facts = new ArrayList<Observation>(3);
        facts.add(rate(decision, "announced", actual, PERCENT));
        previous.ifPresent(value -> facts.add(rate(decision, "previous", value, PERCENT)));
        move.ifPresent(value -> facts.add(rate(decision, "announced-move", value, BASIS_POINTS)));
        return new Normalized<>(decision, facts);
    }

    private static Observation rate(Decision decision, String field, BigDecimal value, Observation.Unit unit) {
        return OfflineEconomicRelease.fact(decision.release(), decision.edition(), decision.decisionId() + ":" + field,
                new Observation.EconomicValue("laf-policy-repo:" + field, decision.announcementDate(), value, unit));
    }

    private static String stanceLabel(String value) {
        if (value.length() > 80 || !value.matches("[A-Za-z][A-Za-z -]*")) {
            throw new IllegalArgumentException("Expected a bounded, explicitly stated stance label");
        }
        return value;
    }
}

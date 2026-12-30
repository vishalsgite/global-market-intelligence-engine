package com.zerored.gmie.storage;

import com.zerored.gmie.evidence.EvidenceValidator;
import com.zerored.gmie.evidence.Observation;
import com.zerored.gmie.evidence.ObservationIdentity.Id;
import com.zerored.gmie.evidence.ObservationIdentity.Kind;
import com.zerored.gmie.evidence.ObservationIdentity.Namespace;
import com.zerored.gmie.evidence.RevisionRules;
import com.zerored.gmie.source.SourceCatalog.Category;
import com.zerored.gmie.source.SourceCatalog.Dataset;
import com.zerored.gmie.temporal.TemporalEvidence;
import com.zerored.gmie.temporal.TemporalEvidence.Field;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.EnumMap;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;

/** Durable normalized evidence, separate from the external transport and from the fixture journal. */
public final class OperationalEvidenceJournal {
    public record Stream(UUID id, Dataset dataset, Category category, Namespace namespace) {
        public Stream {
            Objects.requireNonNull(id);
            Objects.requireNonNull(dataset);
            Objects.requireNonNull(category);
            Objects.requireNonNull(namespace);
            if (!dataset.categories().contains(category) || dataset.id().provider().synthetic() != (namespace == Namespace.SYNTHETIC)) {
                throw new IllegalArgumentException("Invalid operational evidence stream");
            }
        }

        private String[] key() {
            var source = dataset.id().provider();
            return new String[]{source.family().name(), source.name(), dataset.id().name(), dataset.route().name(),
                    category.name(), dataset.definitionVersion(), dataset.entitlementReference(), namespace.name()};
        }
    }

    public enum Disposition { VISIBLE, MISSING, LATER, EXPIRED, UNRESOLVED, CONFLICT }
    public record Entry(String revision, Disposition disposition, Optional<Instant> visible, Optional<Instant> expires,
                        Optional<Observation> observation) { }

    private static final Set<Field> DELIVERY_CLOCKS = Set.of(Field.RESPONSE_GENERATED, Field.RECEIPT, Field.FIRST_OBSERVED,
            Field.FIRST_KNOWN, Field.QUALIFICATION, Field.AVAILABILITY, Field.ASSESSMENT, Field.PRODUCER_DURABLE, Field.CONSUMER_DURABLE);
    private final OperationalRepository repository;
    private final Clock clock;

    public OperationalEvidenceJournal(OperationalRepository repository, Clock clock) {
        this.repository = Objects.requireNonNull(repository);
        this.clock = Objects.requireNonNull(clock);
    }

    public OperationalRepository.Environment environment() { return repository.environment(); }

    public record BrokerPin(UUID subscription, String cluster, String topicId, String topic, int partition) {
        public BrokerPin {
            Objects.requireNonNull(subscription);
            if (cluster == null || !cluster.matches("[A-Za-z0-9_-]{16,64}") || topicId == null
                    || !topicId.matches("[A-Za-z0-9_-]{16,64}") || partition < 0 || !Set.of("marketdata.ticks.normalized",
                        "marketdata.candles.1m", "marketdata.candles.5m", "marketdata.candles.15m",
                        "marketdata.candles.corrected").contains(topic)) throw new IllegalArgumentException("Invalid MBDC binding");
        }
    }

    public Optional<Long> nextPosition(Stream stream, BrokerPin pin) {
        requireEnvironment(stream);
        return repository.query("SELECT gmie_operational.mbdc_position_at(?,?,?,?,?,?)", row -> row.getObject(1, Long.class),
                pin.subscription(), stream.id(), pin.cluster(), pin.topicId(), pin.topic(), pin.partition());
    }

    public Optional<Instant> calendarAccess(Stream stream, String segment, String origin, String calendar, String venue, String version) {
        requireEnvironment(stream);
        return repository.query("SELECT gmie_operational.mbdc_calendar_access(?,?::text[],?,?,?,?,?)",
                row -> { var value=row.getObject(1, java.time.OffsetDateTime.class); return value==null ? null : value.toInstant(); },
                stream.id(),stream.key(),segment,origin,calendar,venue,version);
    }

    public enum BrokerScope { INCLUDED, EXCLUDED, CONTRADICTORY, UNKNOWN }

    public BrokerScope brokerScope(Stream stream, BrokerPin pin, String provider, UUID instrument, long token,
                                   Instant source, Instant receipt) {
        requireEnvironment(stream);
        if (nextPosition(stream, pin).isEmpty()) return BrokerScope.UNKNOWN;
        return repository.query("SELECT gmie_operational.mbdc_scope_at(?,?,?,?,?,?)",
                row -> BrokerScope.valueOf(row.getString(1)), pin.subscription(), provider, instrument, token,
                OperationalRepository.sqlTime(source), OperationalRepository.sqlTime(receipt)).orElseThrow();
    }

    public boolean excludeBroker(Stream stream, BrokerPin pin, long offset, String provider, UUID instrument, long token,
                                 Instant source, Instant receipt) {
        requireEnvironment(stream);
        if (offset < 0 || token < 1 || stream.category() != Category.MARKET) return false;
        return repository.query("SELECT gmie_operational.exclude_mbdc(?,?,?,?,?,?,?,?,?,?,?,?)",
                row -> row.getBoolean(1), pin.subscription(), stream.id(), pin.cluster(), pin.topicId(), pin.topic(), pin.partition(),
                offset, provider, instrument, token, OperationalRepository.sqlTime(source), OperationalRepository.sqlTime(receipt))
                .orElse(false);
    }

    public OperationalRepository.Admission append(Stream stream, Observation observation) {
        return append(stream, observation, Optional.empty(), 0, Optional.empty(), List.of());
    }

    public OperationalRepository.Admission appendBroker(Stream stream, Observation observation, BrokerPin pin, long offset) {
        if (offset < 0 || stream.category() != Category.MARKET) return OperationalRepository.Admission.INCOMPATIBLE;
        return append(stream, observation, Optional.of(pin), offset, Optional.empty(), List.of());
    }

    public record BrokerMarketIdentity(String provider, UUID instrument, long token, Instant receipt) {
        public BrokerMarketIdentity {
            Objects.requireNonNull(instrument);
            Objects.requireNonNull(receipt);
            if (provider==null || !provider.matches("[A-Z][A-Z0-9_-]{0,31}") || token<1) throw new IllegalArgumentException("Invalid broker market identity");
        }
    }

    public OperationalRepository.Admission appendAuthenticatedBroker(Stream stream, Observation observation, BrokerPin pin, long offset,
                                                                      BrokerMarketIdentity authority) {
        if (offset<0 || stream.category()!=Category.MARKET || environment()!=OperationalRepository.Environment.PRODUCTION) {
            return OperationalRepository.Admission.INCOMPATIBLE;
        }
        return append(stream,observation,Optional.of(pin),offset,Optional.of(authority),List.of());
    }

    public OperationalRepository.Admission appendCalendar(Stream stream, Observation observation, String segment, String origin,
                                                          String calendar, String venue, String version) {
        return append(stream,observation,Optional.empty(),0,Optional.empty(),List.of(segment,origin,calendar,venue,version));
    }

    // A broker read may finish on the same clock tick as qualification. Only a new
    // observation of the clock can establish order. Never advance a supplied decision cut.
    static Instant admissionTime(Clock clock, TemporalEvidence clocks, boolean broker) {
        var at = clock.instant();
        var stamp = clocks.clocks().get(Field.QUALIFICATION);
        if (broker && stamp != null && stamp.bounds().map(TemporalEvidence.Bounds::latest).filter(at::equals).isPresent()) {
            java.util.concurrent.locks.LockSupport.parkNanos(Duration.ofMillis(1).toNanos());
            return clock.instant();
        }
        return at;
    }

    private OperationalRepository.Admission append(Stream stream, Observation observation, Optional<BrokerPin> broker, long offset,
                                                     Optional<BrokerMarketIdentity> authority, List<String> calendarScope) {
        requireEnvironment(stream);
        var claim = observation.claim();
        var clocks = observation.temporal();
        var at = admissionTime(clock, clocks, authority.isPresent());
        var cutoff = new TemporalEvidence.Cut(at, at, mode(stream), TemporalEvidence.Use.KNOWN_CONTEXT, Optional.empty());
        var sourceAt = sourceClock(observation);
        // The database confers consumer durability. A delivery's declaration cannot do that.
        var processing = new EnumMap<Field, TemporalEvidence.Stamp>(Field.class);
        processing.putAll(clocks.clocks());
        processing.remove(Field.CONSUMER_DURABLE);
        var acceptedClock = new TemporalEvidence(processing, clocks.valid(), clocks.effective());
        var validationMode = stream.namespace() == Namespace.SYNTHETIC ? TemporalEvidence.Mode.SYNTHETIC
                : TemporalEvidence.Mode.HISTORICAL_RESEARCH;
        if (!claim.revision().scope().dataset().equals(stream.dataset().id()) || claim.revision().scope().namespace() != stream.namespace()
                || observation.category() != stream.category() || !EvidenceValidator.validate(observation, stream.dataset()).valid()
                || sourceAt.isEmpty() || !sourceAt.orElseThrow().isBefore(at)
                || !hasProcessingEvidence(processing, cutoff)
                || !new TemporalEvidence(processing, Optional.empty(), Optional.empty()).at(
                        new TemporalEvidence.Cut(at, at, validationMode, cutoff.use(), cutoff.position()), Duration.ZERO).eligible()
                || (stream.namespace() != Namespace.SYNTHETIC && processing.get(Field.PRODUCER_DURABLE) == null)) {
            return OperationalRepository.Admission.INCOMPATIBLE;
        }
        var normalized = withClocks(observation, acceptedClock);
        processing.keySet().removeAll(DELIVERY_CLOCKS);
        var assertion = withClocks(observation, new TemporalEvidence(processing, clocks.valid(), clocks.effective()));
        var arguments = new java.util.ArrayList<>();
        var sql = "SELECT gmie_operational.admit_normalized(?,?::text[],?,?,?,?,?,?::jsonb,?::jsonb)";
        if (broker.isPresent()) {
            var pin = broker.orElseThrow();
            arguments.addAll(List.of(pin.subscription(), pin.cluster(), pin.topicId(), pin.topic(), pin.partition(), offset));
            sql = authority.isEmpty() ? "SELECT gmie_operational.admit_mbdc(?,?,?,?,?,?,?,?::text[],?,?,?,?,?,?::jsonb,?::jsonb)"
                    : "SELECT gmie_operational.admit_authenticated_mbdc(?,?,?,?,?,?,?,?::text[],?,?,?,?,?,?::jsonb,?::jsonb,?,?,?,?)";
        }
        arguments.addAll(java.util.Arrays.asList(stream.id(), stream.key(), claim.revision().logicalId().key(),
                claim.revision().revisionId().key(), claim.predecessor().map(ref -> ref.revisionId().key()).orElse(null),
                claim.change().name(), OperationalRepository.sqlTime(sourceAt.orElseThrow()),
                EvidenceDocument.encode(normalized), EvidenceDocument.encode(assertion)));
        authority.ifPresent(value -> arguments.addAll(List.of(value.provider(),value.instrument(),value.token(),
                OperationalRepository.sqlTime(value.receipt()))));
        if (!calendarScope.isEmpty()) {
            sql = "SELECT gmie_operational.admit_mbdc_calendar(?,?::text[],?,?,?,?,?,?::jsonb,?::jsonb,?,?,?,?,?)";
            arguments.addAll(calendarScope);
        }
        return repository.query(sql, row -> OperationalRepository.Admission.valueOf(row.getString(1)), arguments.toArray()).orElseThrow();
    }

    public int witness(Stream stream) {
        requireEnvironment(stream);
        return repository.query("SELECT gmie_operational.witness_normalized(?,?)", row -> row.getInt(1), stream.id(), 256).orElseThrow();
    }

    public List<Entry> history(Stream stream, Id subject, TemporalEvidence.Cut cut) {
        requireEnvironment(stream);
        if (subject.kind() != Kind.LOGICAL_OBSERVATION || cut.mode() != mode(stream) || cut.use() != TemporalEvidence.Use.KNOWN_CONTEXT) {
            throw new IllegalArgumentException("Incompatible normalized read");
        }
        return repository.memoizedRead(new HistoryRead(stream.id(), subject, cut), () -> readHistory(stream, subject, cut));
    }

    private record HistoryRead(UUID stream, Id subject, TemporalEvidence.Cut cut) { }

    private List<Entry> readHistory(Stream stream, Id subject, TemporalEvidence.Cut cut) {
        var scope = new com.zerored.gmie.evidence.ObservationIdentity.Scope(stream.dataset().id(), stream.namespace());
        var entries = repository.normalizedRead(stream.id(), """
                SELECT history.*, version.generation FROM gmie_operational.normalized_read_versions(ARRAY[?]::uuid[]) version
                LEFT JOIN LATERAL gmie_operational.normalized_history(?,?::text[],?,?) history ON true
                """, row -> {
            var disposition = row.getString("disposition");
            if (disposition == null) return null;
            var revision = row.getString("revision");
            var body = row.getString("document");
            var visible = Optional.ofNullable(OperationalRepository.optionalTime(row, "visible"));
            var observation = Optional.ofNullable(body).map(raw -> withDurable(EvidenceDocument.decode(raw, scope), mode(stream), visible.orElseThrow()));
            if (observation.isPresent()) {
                var ref = observation.orElseThrow().claim().revision();
                if (!subject.equals(ref.logicalId()) || !ref.revisionId().key().equals(revision)) {
                    throw new OperationalRepository.Unavailable("normalized revision binding", null);
                }
            }
            var expires = Optional.ofNullable(OperationalRepository.optionalTime(row, "expires"));
            if (observation.isPresent()) expires.ifPresent(repository::boundReadUntil);
            return new Entry(revision, Disposition.valueOf(disposition), visible, expires, observation);
        }, stream.id(), stream.id(), stream.key(), subject.key(), OperationalRepository.sqlTime(cut.decisionAt()));
        if (entries.size() > RevisionRules.MAX_HISTORY) throw new OperationalRepository.Unavailable("normalized history bound", null);
        return entries;
    }

    public <T> T snapshot(Supplier<T> read) { return repository.readSnapshot(read); }

    private void requireEnvironment(Stream stream) {
        if ((environment() == OperationalRepository.Environment.VERIFICATION) != (stream.namespace() == Namespace.SYNTHETIC)) {
            throw new IllegalArgumentException("Evidence namespace differs from operational installation");
        }
    }

    private static TemporalEvidence.Mode mode(Stream stream) {
        return switch (stream.namespace()) {
            case SYNTHETIC -> TemporalEvidence.Mode.SYNTHETIC;
            case LIVE -> TemporalEvidence.Mode.LIVE;
            case HISTORICAL -> TemporalEvidence.Mode.HISTORICAL_RESEARCH;
        };
    }

    private static Optional<Instant> sourceClock(Observation fact) {
        var choices = switch (fact.category()) {
            case MARKET -> List.of(Field.PROVIDER_OBSERVATION);
            case ECONOMIC -> List.of(Field.ACTUAL_RELEASE, Field.SOURCE_PUBLICATION);
            case PUBLICATION, SCHEDULE, DELAYED_REPORT -> List.of(Field.SOURCE_PUBLICATION, Field.PROVIDER_OBSERVATION);
        };
        return choices.stream().map(fact.temporal().clocks()::get).filter(Objects::nonNull).findFirst()
                .flatMap(TemporalEvidence.Stamp::bounds).map(TemporalEvidence.Bounds::earliest);
    }

    private static boolean hasProcessingEvidence(EnumMap<Field, TemporalEvidence.Stamp> processing, TemporalEvidence.Cut cut) {
        for (var field : List.of(Field.RECEIPT, Field.FIRST_OBSERVED, Field.FIRST_KNOWN, Field.QUALIFICATION, Field.AVAILABILITY)) {
            var stamp = processing.get(field);
            if (stamp == null || !TemporalEvidence.check(field, stamp, cut, Duration.ZERO).eligible()) return false;
        }
        return true;
    }

    private static Observation withDurable(Observation fact, TemporalEvidence.Mode mode, Instant actual) {
        var stamp = TemporalEvidence.Stamp.exact(actual, mode == TemporalEvidence.Mode.SYNTHETIC
                ? TemporalEvidence.Origin.SYNTHETIC : TemporalEvidence.Origin.CONTEMPORANEOUS, "gmie-normalized-commit");
        var clocks = new EnumMap<Field, TemporalEvidence.Stamp>(Field.class);
        clocks.putAll(fact.temporal().clocks());
        clocks.put(Field.CONSUMER_DURABLE, stamp);
        return withClocks(fact, new TemporalEvidence(clocks, fact.temporal().valid(), fact.temporal().effective()));
    }

    private static Observation withClocks(Observation source, TemporalEvidence temporal) {
        return new Observation(source.claim(), source.category(), source.role(), source.value(), temporal,
                source.provenance(), source.quality(), source.coverage());
    }
}

package com.zerored.gmie.storage;

import static com.zerored.gmie.storage.OperationalRepository.exclusiveBound;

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

    private final Lease lease;

    /** Last actual clock samples for one owned journal. Never persisted, logged or used to infer eligibility. */
    public record AdmissionTiming(Instant qualification, Instant firstSample, Instant resample) { }
    private volatile AdmissionTiming timing;
    public AdmissionTiming timing() { return timing; }

    public record Lease(UUID subscription, UUID instance, UUID incarnation, long generation) {
        public Lease {
            Objects.requireNonNull(subscription);
            Objects.requireNonNull(instance);
            Objects.requireNonNull(incarnation);
            if (generation<1) throw new IllegalArgumentException("Invalid reader generation");
        }
        @Override public String toString() { return "MBDC lease generation " + generation; }
    }

    public static final class Fenced extends RuntimeException {
        public Fenced() { super("MBDC reader lost ownership"); }
    }

    private static final String PLAN = "gmie_operational.mbdc_reader_plan(?,?,?::text[],?,?::uuid[],?::text[],?::text[])";
    private static final String POSITION = "SELECT * FROM gmie_operational.mbdc_reader_position(?,?,?,?,?,?) WHERE resume IS NOT NULL";

    public boolean approved(Stream stream, BrokerPin pin, UUID permission, Set<UUID> scopes, List<String> bindings, List<String> exclusions) {
        requireEnvironment(stream);
        return repository.query("SELECT "+PLAN,
                row -> row.getBoolean(1),pin.subscription(),stream.id(),stream.key(),permission,
                scopes.toArray(UUID[]::new),bindings.toArray(String[]::new),exclusions.toArray(String[]::new)).orElse(false);
    }

    /** Empty denotes contention. A fresh random incarnation is never reused after reconnect. */
    public Optional<Lease> acquire(BrokerPin pin, UUID instance, Duration duration) {
        var nonce=UUID.randomUUID();
        long next=ownership(pin.subscription(),instance,nonce,0,ttl(duration));
        if (next<0) throw new Fenced();
        return next==0 ? Optional.empty() : Optional.of(new Lease(pin.subscription(),instance,nonce,next));
    }

    public boolean renew(Lease owner, Duration duration) {
        return ownership(owner.subscription(),owner.instance(),owner.incarnation(),owner.generation(),ttl(duration))
                ==owner.generation();
    }

    public boolean release(Lease owner) {
        return ownership(owner.subscription(),owner.instance(),owner.incarnation(),owner.generation(),0)==owner.generation();
    }

    private static int ttl(Duration value) {
        if (value.toMillis()<100 || value.toMillis()>300000) throw new IllegalArgumentException("Invalid ownership duration");
        return Math.toIntExact(value.toMillis());
    }

    private long ownership(UUID subscription, UUID instance, UUID incarnation, long generation, int millis) {
        return repository.query("SELECT gmie_operational.mbdc_reader_lease_at(?,?,?,?,?)",row -> row.getLong(1),
                subscription,Objects.requireNonNull(instance),incarnation,generation,millis).orElseThrow();
    }

    public OperationalEvidenceJournal owned(Lease owner) {
        return new OperationalEvidenceJournal(repository,clock,Objects.requireNonNull(owner));
    }

    public boolean ownsPin(BrokerPin pin) {
        return lease!=null && lease.subscription().equals(pin.subscription());
    }

    public OperationalEvidenceJournal(OperationalRepository repository, Clock clock) {
        this(repository,clock,null);
    }

    private OperationalEvidenceJournal(OperationalRepository repository, Clock clock, Lease lease) {
        this.lease=lease;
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

    public record ReaderPosition(long next, boolean completePrefix) { }

    public Optional<ReaderPosition> readerPosition(Stream stream, BrokerPin pin) {
        requireEnvironment(stream);
        return repository.query(POSITION,
                row -> new ReaderPosition(row.getLong(1),row.getBoolean(2)),
                pin.subscription(),stream.id(),pin.cluster(),pin.topicId(),pin.topic(),pin.partition());
    }

    /** One read-only poll preflight. Neither result replaces the locked checks at each write. */
    public Optional<ReaderPosition> approvedPosition(Stream stream, BrokerPin pin, UUID permission, Set<UUID> scopes,
                                                     List<String> bindings, List<String> exclusions) {
        requireEnvironment(stream);
        return repository.query(POSITION+" AND "+PLAN,
                row -> new ReaderPosition(row.getLong(1),row.getBoolean(2)),
                pin.subscription(),stream.id(),pin.cluster(),pin.topicId(),pin.topic(),pin.partition(),
                pin.subscription(),stream.id(),stream.key(),permission,scopes.toArray(UUID[]::new),
                bindings.toArray(String[]::new),exclusions.toArray(String[]::new));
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
        if (source.isAfter(receipt) || nextPosition(stream, pin).isEmpty()) return BrokerScope.UNKNOWN;
        return repository.query("SELECT gmie_operational.mbdc_scope_at(?,?,?,?,?,?)",
                row -> BrokerScope.valueOf(row.getString(1)), pin.subscription(), provider, instrument, token,
                sessionPoint(source), exclusiveBound(receipt)).orElseThrow();
    }

    public record BrokerDecision(BrokerScope scope, UUID scopeEdition, UUID permissionEdition) {
        public BrokerDecision {
            Objects.requireNonNull(scope);
            if ((scopeEdition==null)!=(permissionEdition==null)
                    || (scope==BrokerScope.INCLUDED || scope==BrokerScope.EXCLUDED)!=(scopeEdition!=null)) {
                throw new IllegalArgumentException("Incomplete authority decision");
            }
        }
    }

    public BrokerDecision brokerDecision(Stream stream, BrokerPin pin, BrokerMarketIdentity identity, Instant start,
                                         Instant end, String exclusion) {
        requireEnvironment(stream);
        if (start.isAfter(end) || end.isAfter(identity.receipt()) || stream.category()!=Category.MARKET) {
            return new BrokerDecision(BrokerScope.UNKNOWN,null,null);
        }
        return repository.query("SELECT * FROM gmie_operational.mbdc_decision(?,?,?,?,?,?,?,?,?)",
                row -> new BrokerDecision(BrokerScope.valueOf(row.getString(1)),row.getObject(2,UUID.class),row.getObject(3,UUID.class)),
                pin.subscription(),identity.provider(),identity.instrument(),identity.token(),
                sessionPoint(start),start.equals(end) ? sessionPoint(end) : exclusiveBound(end),exclusiveBound(identity.receipt()),
                identity.reference(),exclusion).orElseThrow();
    }

    public boolean excludeBroker(Stream stream, BrokerPin pin, long offset, BrokerMarketIdentity identity, Instant start,
                                 Instant end, String exclusion) {
        requireEnvironment(stream);
        if (offset<0 || start.isAfter(end) || end.isAfter(identity.receipt()) || stream.category()!=Category.MARKET) return false;
        var decision=identity.decision().orElseGet(() -> brokerDecision(stream,pin,identity,start,end,exclusion));
        if (decision.scope()!=BrokerScope.EXCLUDED) return false;
        if (environment()==OperationalRepository.Environment.PRODUCTION && !ownsPin(pin)) throw new Fenced();
        return repository.query("SELECT gmie_operational.exclude_owned_mbdc(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
                row -> row.getBoolean(1), pin.subscription(), stream.id(), pin.cluster(), pin.topicId(), pin.topic(), pin.partition(),
                offset, identity.provider(),identity.instrument(),identity.token(),sessionPoint(start),
                start.equals(end) ? sessionPoint(end) : exclusiveBound(end),exclusiveBound(identity.receipt()),exclusion,
                decision.scopeEdition(),decision.permissionEdition(),lease==null ? null : lease.incarnation(),
                lease==null ? null : lease.generation())
                .orElse(false);
    }

    /** Only a synthetic point can be excluded without source-instance proof. */
    public boolean excludeBroker(Stream stream, BrokerPin pin, long offset, String provider, UUID instrument, long token,
                                 Instant source, Instant receipt) {
        return environment()==OperationalRepository.Environment.VERIFICATION && token>0
                && excludeBroker(stream,pin,offset,new BrokerMarketIdentity(provider,instrument,token,receipt),source,source,"");
    }

    public OperationalRepository.Admission append(Stream stream, Observation observation) {
        return append(stream, observation, Optional.empty(), 0, Optional.empty(), List.of());
    }

    public OperationalRepository.Admission appendBroker(Stream stream, Observation observation, BrokerPin pin, long offset) {
        if (offset < 0 || stream.category() != Category.MARKET) return OperationalRepository.Admission.INCOMPATIBLE;
        return append(stream, observation, Optional.of(pin), offset, Optional.empty(), List.of());
    }

    public record BrokerMarketIdentity(String provider, UUID instrument, long token, Instant receipt, String reference,
                                       Optional<BrokerDecision> decision) {
        public BrokerMarketIdentity(String provider, UUID instrument, long token, Instant receipt, String reference) {
            this(provider,instrument,token,receipt,reference,Optional.empty());
        }

        public BrokerMarketIdentity pinned(BrokerDecision approval) {
            return new BrokerMarketIdentity(provider,instrument,token,receipt,reference,Optional.of(approval));
        }

        public BrokerMarketIdentity(String provider, UUID instrument, long token, Instant receipt) {
            this(provider,instrument,token,receipt,"");
        }

        public BrokerMarketIdentity {
            Objects.requireNonNull(instrument);
            Objects.requireNonNull(receipt);
            Objects.requireNonNull(reference);
            Objects.requireNonNull(decision);
            if (provider==null || !provider.matches("[A-Z][A-Z0-9_-]{0,31}") || token<1) throw new IllegalArgumentException("Invalid broker market identity");
        }
    }

    public OperationalRepository.Admission appendAuthenticatedBroker(Stream stream, Observation observation, BrokerPin pin, long offset,
                                                                      BrokerMarketIdentity authority) {
        if (offset<0 || stream.category()!=Category.MARKET || environment()!=OperationalRepository.Environment.PRODUCTION) {
            return OperationalRepository.Admission.INCOMPATIBLE;
        }
        var receipt = observation.temporal().clocks().get(Field.RECEIPT);
        if (receipt == null || receipt.bounds().filter(bounds -> bounds.earliest().equals(authority.receipt())
                && bounds.latest().equals(authority.receipt())).isEmpty()) return OperationalRepository.Admission.INCOMPATIBLE;
        return append(stream,observation,Optional.of(pin),offset,Optional.of(authority),List.of());
    }

    public OperationalRepository.Admission appendCalendar(Stream stream, Observation observation, String segment, String origin,
                                                          String calendar, String venue, String version) {
        return append(stream,observation,Optional.empty(),0,Optional.empty(),List.of(segment,origin,calendar,venue,version));
    }

    // A broker read may finish on the same clock tick as qualification. Only a new
    // observation of the clock can establish order. Never advance a supplied decision cut.
    static Instant admissionTime(Clock clock, TemporalEvidence clocks, boolean broker) {
        return admissionTime(clock.instant(), clock, clocks, broker);
    }

    private static Instant admissionTime(Instant first, Clock clock, TemporalEvidence clocks, boolean broker) {
        return broker && tied(first, clocks) ? clock.instant() : first;
    }

    private static boolean tied(Instant at, TemporalEvidence clocks) {
        var stamp = clocks.clocks().get(Field.QUALIFICATION);
        return stamp != null && stamp.bounds().map(TemporalEvidence.Bounds::latest).filter(at::equals).isPresent();
    }

    private OperationalRepository.Admission append(Stream stream, Observation observation, Optional<BrokerPin> broker, long offset,
                                                     Optional<BrokerMarketIdentity> authority, List<String> calendarScope) {
        requireEnvironment(stream);
        var claim = observation.claim();
        var clocks = observation.temporal();
        var at = clock.instant();
        Instant qualification=null;
        if (lease!=null) {
            qualification=Optional.ofNullable(clocks.clocks().get(Field.QUALIFICATION))
                    .flatMap(TemporalEvidence.Stamp::bounds).map(TemporalEvidence.Bounds::latest).orElse(null);
            timing=new AdmissionTiming(qualification,at,null);
        }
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
                || sourceAt.isEmpty() || sourceAt.orElseThrow().isAfter(at)
                || (stream.namespace() != Namespace.SYNTHETIC && processing.get(Field.PRODUCER_DURABLE) == null)) {
            return OperationalRepository.Admission.INCOMPATIBLE;
        }
        var check = new TemporalEvidence(processing, Optional.empty(), Optional.empty());
        boolean retryClock = authority.isPresent() && tied(at, clocks);
        if (!retryClock && !admissible(check, at, mode(stream), validationMode)) return OperationalRepository.Admission.INCOMPATIBLE;
        var normalized = withClocks(observation, acceptedClock);
        processing.keySet().removeAll(DELIVERY_CLOCKS);
        var assertion = withClocks(observation, new TemporalEvidence(processing, clocks.valid(), clocks.effective()));
        var arguments = new java.util.ArrayList<>();
        var sql = "SELECT gmie_operational.admit_independent_evidence(?,?::text[],?,?,?,?,?,?::jsonb,?::jsonb)";
        if (broker.isPresent()) {
            var pin = broker.orElseThrow();
            arguments.addAll(List.of(pin.subscription(), pin.cluster(), pin.topicId(), pin.topic(), pin.partition(), offset));
            sql = authority.isEmpty() ? "SELECT gmie_operational.admit_mbdc(?,?,?,?,?,?,?,?::text[],?,?,?,?,?,?::jsonb,?::jsonb)"
                    : "SELECT gmie_operational.admit_authenticated_mbdc(?,?,?,?,?,?,?,?::text[],?,?,?,?,?,?::jsonb,?::jsonb,?,?,?,?)";
            if (authority.filter(a -> !a.reference().isEmpty()).isPresent()) {
                if (!ownsPin(pin)) throw new Fenced();
                sql = "SELECT gmie_operational.admit_owned_mbdc(?,?,?,?,?,?,?,?::text[],?,?,?,?,?,?::jsonb,?::jsonb,?,?,?,?,?,?,?,?,?,?,?)";
            }
        }
        arguments.addAll(java.util.Arrays.asList(stream.id(), stream.key(), claim.revision().logicalId().key(),
                claim.revision().revisionId().key(), claim.predecessor().map(ref -> ref.revisionId().key()).orElse(null),
                claim.change().name(), authority.isPresent() ? sessionPoint(sourceAt.orElseThrow())
                        : OperationalRepository.sqlTime(sourceAt.orElseThrow()),
                EvidenceDocument.encode(normalized), EvidenceDocument.encode(assertion)));
        authority.ifPresent(value -> arguments.addAll(List.of(value.provider(),value.instrument(),value.token(),
                exclusiveBound(value.receipt()))));
        if (authority.filter(a -> !a.reference().isEmpty()).isPresent()) {
            var start = Optional.ofNullable(processing.get(Field.CANDLE_START)).flatMap(TemporalEvidence.Stamp::bounds)
                    .map(TemporalEvidence.Bounds::earliest).orElse(sourceAt.orElseThrow());
            var end = sourceAt.orElseThrow();
            if (start.isAfter(end) || end.isAfter(authority.get().receipt())) return OperationalRepository.Admission.DENIED;
            var approval = authority.get().decision();
            if (approval.isPresent() && approval.get().scope()!=BrokerScope.INCLUDED) return OperationalRepository.Admission.DENIED;
            arguments.addAll(List.of(sessionPoint(start),start.equals(end) ? sessionPoint(end) : exclusiveBound(end),authority.get().reference()));
            // Direct journal writes have no prior decision. SQL selects current authority under the write locks.
            arguments.add(approval.map(BrokerDecision::scopeEdition).orElse(null));
            arguments.add(approval.map(BrokerDecision::permissionEdition).orElse(null));
            arguments.add(lease.incarnation());
            arguments.add(lease.generation());
        }
        if (!calendarScope.isEmpty()) {
            sql = "SELECT gmie_operational.admit_mbdc_calendar(?,?::text[],?,?,?,?,?,?::jsonb,?::jsonb,?,?,?,?,?)";
            arguments.addAll(calendarScope);
        }
        if (retryClock) {
            var qualified=qualification;
            return repository.admitAfterClockTie(sql, arguments.toArray(), () -> {
                var observed = admissionTime(at, clock, clocks, true);
                if (lease!=null) timing=new AdmissionTiming(qualified,at,observed);
                return observed.isAfter(at) && admissible(check, observed, mode(stream), validationMode);
            });
        }
        return repository.query(sql, row -> OperationalRepository.Admission.valueOf(row.getString(1)), arguments.toArray()).orElseThrow();
    }

    public int witness(Stream stream) {
        requireEnvironment(stream);
        if (lease!=null) return repository.query("SELECT gmie_operational.witness_owned_mbdc(?,?,?,?,?)",
                row -> row.getInt(1),lease.subscription(),stream.id(),lease.incarnation(),lease.generation(),256).orElseThrow();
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
        }, stream.id(), stream.id(), stream.key(), subject.key(), exclusiveBound(cut.decisionAt()));
        if (entries.size() > RevisionRules.MAX_HISTORY) throw new OperationalRepository.Unavailable("normalized history bound", null);
        return entries;
    }

    // For [from, until) on the database's microsecond grid, membership of the original
    // instant is exactly membership of its floor. Never use that projection as source evidence.
    private static java.time.OffsetDateTime sessionPoint(Instant source) {
        return OperationalRepository.sqlTime(source.truncatedTo(java.time.temporal.ChronoUnit.MICROS));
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

    private static boolean admissible(TemporalEvidence check, Instant at, TemporalEvidence.Mode mode,
                                      TemporalEvidence.Mode validationMode) {
        var cut = new TemporalEvidence.Cut(at, at, mode, TemporalEvidence.Use.KNOWN_CONTEXT, Optional.empty());
        for (var field : List.of(Field.RECEIPT, Field.FIRST_OBSERVED, Field.FIRST_KNOWN, Field.QUALIFICATION, Field.AVAILABILITY)) {
            var stamp = check.clocks().get(field);
            if (stamp == null || !TemporalEvidence.check(field, stamp, cut, Duration.ZERO).eligible()) return false;
        }
        return check.at(new TemporalEvidence.Cut(at, at, validationMode, cut.use(), cut.position()), Duration.ZERO).eligible();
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

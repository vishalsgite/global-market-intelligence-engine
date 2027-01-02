package com.zerored.gmie.source.global;

import static com.zerored.gmie.source.SourceCatalog.identifier;
import static com.zerored.gmie.temporal.TemporalEvidence.Field.CANDLE_END;
import static com.zerored.gmie.temporal.TemporalEvidence.Field.CANDLE_START;

import com.zerored.gmie.evidence.MarketContext;
import com.zerored.gmie.evidence.Observation;
import com.zerored.gmie.evidence.ObservationIdentity;
import com.zerored.gmie.source.SourceCatalog;
import com.zerored.gmie.temporal.TemporalEvidence;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Currency;
import java.util.EnumMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/** Invented structured market inputs only. Projects onto the reviewed synthetic market evidence contract. */
public final class GlobalMarketOfflineMapper {
    public static final String SCHEMA = MarketContext.NATIVE_SCHEMA;
    private static final Currency USD = Currency.getInstance("USD");
    private static final Currency INR = Currency.getInstance("INR");

    public enum Basis { CASH_INDEX, FUTURES_CONTRACT, SPOT_FX, CONTINUOUS_INDICATOR, YIELD_PERCENT, UNQUALIFIED }
    public enum Use { CURRENT, OVERNIGHT, VERIFIED_CLOSE }
    public enum Category { QUOTE, COMPLETED_CANDLE_CLOSE, OFFICIAL_CLOSE, UNSUPPORTED }
    public enum Disposition {
        MAPPED, SOURCE_MISMATCH, UNKNOWN_INSTRUMENT, UNSUPPORTED_BASIS, UNIT_MISMATCH, UNSUPPORTED_CATEGORY,
        MISSING_VALUE, COVERAGE_WITHHELD, MISSING_CLOCK, CONTRADICTORY_CLOCKS, SESSION_MISMATCH,
        VERIFIED_CLOSE_REQUIRED, AMBIGUOUS_EDITION
    }

    public record Instrument(String id, String venue, String calendarVersion, Basis basis, Observation.Unit unit,
            Optional<Currency> currency, String identityEvidence) {
        public Instrument {
            id = boundedId(id);
            venue = identifier(venue);
            calendarVersion = identifier(calendarVersion);
            identityEvidence = identifier(identityEvidence);
            Objects.requireNonNull(basis);
            Objects.requireNonNull(unit);
            Objects.requireNonNull(currency);
            if (!unitMatches(basis, unit, currency)) {
                throw new IllegalArgumentException("Synthetic instrument basis, unit or quote currency is unqualified");
            }
        }

        private static boolean unitMatches(Basis basis, Observation.Unit unit, Optional<Currency> currency) {
            return switch (basis) {
                case YIELD_PERCENT -> unit == Observation.Unit.PERCENT && currency.isPresent();
                case CASH_INDEX -> unit == Observation.Unit.INDEX_POINTS && currency.isEmpty();
                case SPOT_FX -> unit == Observation.Unit.INR_PER_USD && currency.filter(INR::equals).isPresent();
                case FUTURES_CONTRACT -> unit == Observation.Unit.INDEX_POINTS && currency.isPresent()
                        || unit == Observation.Unit.USD_PER_BARREL && currency.filter(USD::equals).isPresent();
                case CONTINUOUS_INDICATOR -> switch (unit) {
                    case INDEX_POINTS -> true;
                    case INR_PER_USD -> currency.filter(INR::equals).isPresent();
                    case USD_PER_BARREL -> currency.filter(USD::equals).isPresent();
                    default -> false;
                };
                case UNQUALIFIED -> false;
            };
        }
    }

    public record Candle(Instant start, Instant end) {
        public Candle {
            Objects.requireNonNull(start);
            Objects.requireNonNull(end);
            if (!start.isBefore(end)) {
                throw new IllegalArgumentException("Invalid completed candle interval");
            }
        }
    }

    public record Edition(String id, Observation.Change change, Optional<String> predecessor) {
        public Edition {
            id = identifier(id);
            Objects.requireNonNull(change);
            predecessor = predecessor.map(SourceCatalog::identifier);
        }

        boolean valid(GlobalMarketClocks clocks) {
            return switch (change) {
                case ORIGINAL -> predecessor.isEmpty() && clocks.revision().isEmpty();
                case CORRECTION, REVISION -> predecessor.isPresent() && predecessor.filter(id::equals).isEmpty()
                        && clocks.revision().isPresent();
                default -> false;
            };
        }
    }

    public record Sample(SourceCatalog.DatasetId dataset, String schema, String instrument, Basis basis,
            Observation.Unit unit, Optional<Currency> currency, Category category, Use use, String sourceEvent,
            Edition edition, Optional<BigDecimal> value, Observation.Coverage coverage, String sessionId,
            LocalDate sessionDate, Optional<Candle> candle, Optional<String> closingEvidence, GlobalMarketClocks clocks) {
        public Sample {
            Objects.requireNonNull(dataset);
            schema = identifier(schema);
            instrument = boundedId(instrument);
            Objects.requireNonNull(basis);
            Objects.requireNonNull(unit);
            Objects.requireNonNull(currency);
            Objects.requireNonNull(category);
            Objects.requireNonNull(use);
            sourceEvent = boundedId(sourceEvent);
            Objects.requireNonNull(edition);
            Objects.requireNonNull(value);
            Objects.requireNonNull(coverage);
            sessionId = identifier(sessionId);
            Objects.requireNonNull(sessionDate);
            Objects.requireNonNull(candle);
            closingEvidence = closingEvidence.map(SourceCatalog::identifier);
            Objects.requireNonNull(clocks);
        }
    }

    public record Normalized(Sample sample, Instrument instrument, GlobalSession session, Observation observation) {
        public NativeBinding binding() {
            return new NativeBinding(instrument, session, sample.category(), sample.sourceEvent(), sample.candle());
        }
    }

    /** Approved definition coordinates needed to prove the native subject after a journal read. */
    public record NativeBinding(Instrument instrument, GlobalSession session, Category category, String sourceEvent,
            Optional<Candle> candle) {
        public NativeBinding {
            Objects.requireNonNull(instrument);
            Objects.requireNonNull(session);
            Objects.requireNonNull(category);
            Objects.requireNonNull(candle);
            sourceEvent = boundedId(sourceEvent);
            if (!instrument.venue().equals(session.venue()) || !instrument.calendarVersion().equals(session.calendarVersion())
                    || session.window().isEmpty() || category == Category.UNSUPPORTED
                    || (category == Category.COMPLETED_CANDLE_CLOSE) != candle.isPresent()) {
                throw new IllegalArgumentException("Invalid native market binding");
            }
        }

        public String subject() {
            var window = session.window().orElseThrow();
            return ObservationIdentity.versionedSourceKey("global-v2", instrument.id(), instrument.basis().name(),
                    instrument.unit().name(), instrument.currency().map(Currency::getCurrencyCode).orElse(""),
                    instrument.venue(), instrument.identityEvidence(), session.calendarVersion(), session.id(),
                    session.zone().getId(), session.sessionDate().toString(), session.segment().name(),
                    window.from().toString(), window.until().toString(), category.name(), sourceEvent,
                    candle.map(c -> c.start().toString()).orElse(""), candle.map(c -> c.end().toString()).orElse(""));
        }

        public boolean matches(Observation fact) {
            return fact.claim().revision().sourceObservation().equals(subject()) && fact.category() == SourceCatalog.Category.MARKET
                    && fact.value().orElse(null) instanceof Observation.MarketValue market
                    && market.instrument().equals(instrument.id()) && market.unit() == instrument.unit()
                    && (market.basis() == Observation.PriceBasis.VERIFIED_CLOSE) == (category == Category.OFFICIAL_CLOSE)
                    && fact.provenance().filter(p -> p.schemaVersion().equals(SCHEMA)
                            && p.documentReference().equals(Optional.of(session.id()))).isPresent()
                    && fact.temporal().valid().equals(session.window()) && observedWithinSession(fact)
                    && (candle.isEmpty() ? !fact.temporal().clocks().containsKey(CANDLE_START)
                            && !fact.temporal().clocks().containsKey(CANDLE_END)
                            : exactClock(fact, CANDLE_START, candle.orElseThrow().start())
                                    && exactClock(fact, CANDLE_END, candle.orElseThrow().end())
                                    && exactClock(fact, TemporalEvidence.Field.PROVIDER_OBSERVATION, candle.orElseThrow().end()))
                    && (category != Category.OFFICIAL_CLOSE || market.basisEvidence().isPresent()
                            && exactClock(fact, TemporalEvidence.Field.PROVIDER_OBSERVATION, session.window().orElseThrow().until()));
        }

        private boolean observedWithinSession(Observation fact) {
            var window = session.window().orElseThrow();
            return Optional.ofNullable(fact.temporal().clocks().get(TemporalEvidence.Field.PROVIDER_OBSERVATION))
                    .flatMap(TemporalEvidence.Stamp::bounds).filter(bounds -> !bounds.earliest().isBefore(window.from())
                            && (category == Category.QUOTE ? bounds.latest().isBefore(window.until())
                                    : !bounds.latest().isAfter(window.until()))).isPresent();
        }

        private static boolean exactClock(Observation fact, TemporalEvidence.Field field, Instant instant) {
            return Optional.ofNullable(fact.temporal().clocks().get(field)).flatMap(TemporalEvidence.Stamp::bounds)
                    .filter(bounds -> bounds.earliest().equals(instant) && bounds.latest().equals(instant)).isPresent();
        }
    }
    public record Result(Disposition disposition, Observation.Coverage coverage, Optional<Normalized> normalized) { }

    private final SourceCatalog.Dataset dataset;
    private final Map<String, Instrument> instruments;
    private final Map<String, GlobalSession> sessions;
    private final boolean live;

    public GlobalMarketOfflineMapper(SourceCatalog.Dataset dataset, Map<String, Instrument> instruments,
            Map<String, GlobalSession> sessions) {
        this(dataset, instruments, sessions, false);
    }

    /** Native MBDC normalization. Broker, calendar and storage authority are separately checked at the input boundary. */
    public static GlobalMarketOfflineMapper mbdc(SourceCatalog.Dataset dataset, Map<String, Instrument> instruments,
                                                 Map<String, GlobalSession> sessions) {
        return new GlobalMarketOfflineMapper(dataset, instruments, sessions, true);
    }

    private GlobalMarketOfflineMapper(SourceCatalog.Dataset dataset, Map<String, Instrument> instruments,
                                     Map<String, GlobalSession> sessions, boolean live) {
        boolean supported = live ? dataset.id().provider().family() == SourceCatalog.Family.MBDC
                && dataset.route() == SourceCatalog.Route.STREAM && dataset.qualification() == SourceCatalog.Qualification.CONDITIONAL
                : dataset.id().provider().synthetic() && dataset.route() == SourceCatalog.Route.IN_MEMORY
                    && dataset.qualification() == SourceCatalog.Qualification.QUALIFIED;
        if (!supported || !dataset.categories().contains(SourceCatalog.Category.MARKET)
                || !dataset.definitionVersion().equals(SCHEMA) || !dataset.id().name().endsWith("-v2")) {
            throw new IllegalArgumentException("Market mapper requires its configured source contract");
        }
        this.live = live;
        this.dataset = dataset;
        this.instruments = Map.copyOf(instruments);
        this.sessions = Map.copyOf(sessions);
        if (this.instruments.isEmpty() || this.instruments.size() > 64 || this.sessions.isEmpty() || this.sessions.size() > 2048
                || this.instruments.entrySet().stream().anyMatch(row -> !row.getKey().equals(row.getValue().id()))
                || this.sessions.entrySet().stream().anyMatch(row -> !row.getKey().equals(row.getValue().id()))) {
            throw new IllegalArgumentException("Invalid configured instrument or session evidence");
        }
    }

    public Result map(Sample sample) {
        if (!dataset.id().equals(sample.dataset()) || !dataset.definitionVersion().equals(sample.schema())) {
            return withheld(sample, Disposition.SOURCE_MISMATCH);
        }
        var instrument = instruments.get(sample.instrument());
        if (instrument == null) {
            return withheld(sample, Disposition.UNKNOWN_INSTRUMENT);
        }
        if (instrument.basis() != sample.basis()) {
            return withheld(sample, Disposition.UNSUPPORTED_BASIS);
        }
        if (instrument.unit() != sample.unit() || !instrument.currency().equals(sample.currency())) {
            return withheld(sample, Disposition.UNIT_MISMATCH);
        }
        if (sample.category() == Category.UNSUPPORTED || (sample.category() == Category.COMPLETED_CANDLE_CLOSE)
                != sample.candle().isPresent()) {
            return withheld(sample, Disposition.UNSUPPORTED_CATEGORY);
        }
        if (!sample.edition().valid(sample.clocks())) {
            return withheld(sample, Disposition.AMBIGUOUS_EDITION);
        }
        if (sample.value().isEmpty()) {
            return withheld(sample, Disposition.MISSING_VALUE);
        }
        if (sample.coverage() != Observation.Coverage.OBSERVED) {
            return withheld(sample, Disposition.COVERAGE_WITHHELD);
        }
        if (!sample.clocks().knownWithOrigin(origin())) {
            return withheld(sample, Disposition.MISSING_CLOCK);
        }
        if (!sample.clocks().consistent()) {
            return withheld(sample, Disposition.CONTRADICTORY_CLOCKS);
        }
        var session = sessions.get(sample.sessionId());
        if (session == null || !session.venue().equals(instrument.venue())
                || !session.calendarVersion().equals(instrument.calendarVersion())
                || !session.sessionDate().equals(sample.sessionDate()) || session.window().isEmpty()) {
            return withheld(sample, Disposition.SESSION_MISMATCH);
        }
        var window = session.window().orElseThrow();
        var observed = sample.clocks().observed().orElseThrow().bounds().orElseThrow();
        var qualification = sample.clocks().qualified().bounds().orElseThrow();
        if (sample.use() == Use.VERIFIED_CLOSE) {
            if (sample.category() != Category.OFFICIAL_CLOSE || sample.closingEvidence().isEmpty()
                    || !observed.earliest().equals(window.until()) || !observed.latest().equals(window.until())) {
                return withheld(sample, Disposition.VERIFIED_CLOSE_REQUIRED);
            }
        } else if (sample.category() == Category.OFFICIAL_CLOSE || sample.closingEvidence().isPresent()) {
            return withheld(sample, Disposition.VERIFIED_CLOSE_REQUIRED);
        } else if (observed.earliest().isBefore(window.from())
                || (sample.use() == Use.CURRENT || sample.candle().isEmpty()
                        ? !observed.latest().isBefore(window.until()) : observed.latest().isAfter(window.until()))
                || sample.candle().filter(c -> c.start().isBefore(window.from()) || c.end().isAfter(window.until())
                        || !observed.earliest().equals(c.end()) || !observed.latest().equals(c.end())).isPresent()
                || sample.use() == Use.CURRENT && !qualification.latest().isBefore(window.until())
                || sample.use() == Use.OVERNIGHT && qualification.earliest().isBefore(window.until())) {
            return withheld(sample, Disposition.SESSION_MISMATCH);
        }
        var observation = project(sample, instrument, session, window);
        return new Result(Disposition.MAPPED, sample.coverage(), Optional.of(new Normalized(sample, instrument, session, observation)));
    }

    private Observation project(Sample sample, Instrument instrument, GlobalSession session, TemporalEvidence.Window window) {
        var scope = new ObservationIdentity.Scope(dataset.id(), live ? ObservationIdentity.Namespace.LIVE : ObservationIdentity.Namespace.SYNTHETIC);
        var subject = new NativeBinding(instrument, session, sample.category(), sample.sourceEvent(), sample.candle()).subject();
        var edition = sample.edition();
        var claim = new Observation.Claim(new Observation.RevisionRef(scope, subject, edition.id()), edition.change(),
                edition.predecessor().map(id -> new Observation.RevisionRef(scope, subject, id)), live ? "mbdc-native-edition" : "fixture-global-edition");
        var role = switch (sample.use()) {
            case CURRENT -> Observation.Role.CURRENT_MARKET;
            case OVERNIGHT -> Observation.Role.OVERNIGHT;
            case VERIFIED_CLOSE -> Observation.Role.LAST_VERIFIED_CLOSE;
        };
        var basis = sample.use() == Use.VERIFIED_CLOSE ? Observation.PriceBasis.VERIFIED_CLOSE : Observation.PriceBasis.OBSERVATION;
        var value = new Observation.MarketValue(instrument.id(), sample.value().orElseThrow(), sample.unit(), basis, sample.closingEvidence());
        var temporal = sample.clocks().temporal(Optional.of(window));
        if (sample.candle().isPresent()) {
            var candle = sample.candle().orElseThrow();
            var stamps = new EnumMap<TemporalEvidence.Field, TemporalEvidence.Stamp>(TemporalEvidence.Field.class);
            stamps.putAll(temporal.clocks());
            stamps.put(CANDLE_START, TemporalEvidence.Stamp.exact(candle.start(), origin(), session.id()));
            stamps.put(CANDLE_END, TemporalEvidence.Stamp.exact(candle.end(), origin(), session.id()));
            temporal = new TemporalEvidence(stamps, temporal.valid(), temporal.effective());
        }
        var provenance = new Observation.Provenance(dataset.route(), Optional.of(session.id()), SCHEMA,
                live ? "mbdc-native-market" : "fixture-global-market", Optional.of(SCHEMA));
        return new Observation(claim, SourceCatalog.Category.MARKET, role, Optional.of(value), temporal,
                Optional.of(provenance), new Observation.Quality(Set.of()), sample.coverage());
    }

    private TemporalEvidence.Origin origin() {
        return live ? TemporalEvidence.Origin.CONTEMPORANEOUS : TemporalEvidence.Origin.SYNTHETIC;
    }

    private static Result withheld(Sample sample, Disposition disposition) {
        return new Result(disposition, sample.coverage(), Optional.empty());
    }

    private static String boundedId(String id) {
        var value = identifier(id);
        if (value.length() > 42) {
            throw new IllegalArgumentException("Identifier exceeds the synthetic market projection bound");
        }
        return value;
    }
}

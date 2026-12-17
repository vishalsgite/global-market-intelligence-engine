package com.zerored.gmie.context;

import static com.zerored.gmie.source.SourceCatalog.identifier;

import com.zerored.gmie.evidence.Eligibility.Edition;
import com.zerored.gmie.evidence.Eligibility.RolePolicy;
import com.zerored.gmie.evidence.Observation;
import com.zerored.gmie.evidence.Observation.Coverage;
import com.zerored.gmie.evidence.Observation.Role;
import com.zerored.gmie.evidence.Observation.Unit;
import com.zerored.gmie.evidence.ObservationIdentity;
import com.zerored.gmie.event.EventEvidence.GrantWitness;
import com.zerored.gmie.event.EventEvidence.Pointer;
import com.zerored.gmie.event.EventModel.Horizon;
import com.zerored.gmie.event.SurpriseModel;
import com.zerored.gmie.source.SourceCatalog.Category;
import com.zerored.gmie.source.SourceCatalog.DatasetId;
import com.zerored.gmie.source.global.GlobalMarketOfflineMapper.NativeBinding;
import com.zerored.gmie.source.global.GlobalSession;
import com.zerored.gmie.temporal.TemporalEvidence;
import com.zerored.gmie.temporal.TemporalEvidence.Cut;
import com.zerored.gmie.temporal.TemporalEvidence.Field;
import com.zerored.gmie.temporal.TemporalEvidence.Window;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/** Approved synthetic recipes and immutable, ephemeral knowledge at a single cut. */
public final class ContextModel {
    public static final String VERSION = "fixture-context-v1";
    static final int MAX_CELLS = 64;

    private ContextModel() { }

    public enum State {
        QUALIFIED, MISSING, UNAUTHORIZED, TEMPORAL, PRECISION, STALE, CONFLICT, WITHDRAWN, SUPERSEDED, EXPIRED,
        UNSUPPORTED_ROLE, INCOMPATIBLE, SESSION_CLOSED, UNRESOLVED, SUPPORT_CHANGED
    }
    public enum Domain { DOMESTIC, GLOBAL, INDIA_MACRO }
    public enum Connection { CONNECTED, DISCONNECTED, DISABLED, UNKNOWN }
    public enum MarketState { OPEN, CLOSED, UNKNOWN }
    public enum SessionRelation { OVERLAPS_TARGET, BEFORE_TARGET, AFTER_TARGET, UNKNOWN }
    public enum HorizonFit { BEFORE_TARGET, WITHIN_TARGET, REACHES_OR_CROSSES_CLOSE, RESEARCH_WINDOW, UNKNOWN }
    public enum MarketOrigin { EXTERNAL, S1_NIFTY_SPOT, S1_NIFTY_FUTURES, S1_INDIA_VIX }
    public enum Access { RELEASED_FIXTURE, UNAVAILABLE, PRIVATE }
    public enum Measure { IMPLIED_VOLATILITY, FUTURES_BASIS, OPEN_INTEREST, LIQUIDITY }
    public enum ReportStage { PROVISIONAL, CONFIRMED }

    public sealed interface Description permits Market, Basic, Institutional, Analytics {
        Category category();
        String version();
    }

    public record Market(NativeBinding binding, String sourceCalendar, MarketOrigin origin) implements Description {
        public Market {
            Objects.requireNonNull(binding);
            sourceCalendar = identifier(sourceCalendar);
            Objects.requireNonNull(origin);
            scope(binding.instrument().id());
            if (origin == MarketOrigin.S1_NIFTY_FUTURES
                    && binding.instrument().basis() != com.zerored.gmie.source.global.GlobalMarketOfflineMapper.Basis.FUTURES_CONTRACT
                    || (origin == MarketOrigin.S1_NIFTY_SPOT || origin == MarketOrigin.S1_INDIA_VIX)
                    && binding.instrument().basis() != com.zerored.gmie.source.global.GlobalMarketOfflineMapper.Basis.CASH_INDEX) {
                throw new IllegalArgumentException("Incompatible synthetic domestic price basis");
            }
        }

        @Override public Category category() { return Category.MARKET; }

        @Override public String version() { return key("ctx-market-v1", binding.subject(), sourceCalendar, origin.name()); }

        public MonitoringScope monitoringScope() { return MonitoringScope.market(binding); }
    }

    public enum Basic implements Description {
        MACRO(Category.ECONOMIC), SCHEDULE(Category.SCHEDULE);
        private final Category category;
        Basic(Category category) { this.category = category; }
        @Override public Category category() { return category; }
        @Override public String version() { return name(); }
    }

    /** The initial institutional scope is aggregate. No intraday or index execution inference is represented. */
    public record Institutional(String marketScope, String series, LocalDate period, ReportStage stage) implements Description {
        public Institutional {
            marketScope = identifier(marketScope);
            if (!marketScope.equals("MARKET_AGGREGATE")) throw new IllegalArgumentException("Only aggregate fixture reports are supported");
            series = identifier(series);
            Objects.requireNonNull(period);
            Objects.requireNonNull(stage);
        }

        @Override public Category category() { return Category.DELAYED_REPORT; }

        @Override public String version() { return key("ctx-report-v1", marketScope, series, period.toString(), stage.name()); }
    }

    /** Optional synthetic S2 summary. Definition binding is part of its authorized document evidence. */
    public record Analytics(Access access, Measure measure, String definition, String instrument, Unit unit,
            Instant observedThrough, Instant computedAt, String calculationVersion, Optional<String> authorityReference) implements Description {
        public Analytics(Access access, Measure measure, String definition, String instrument, Unit unit,
                Instant observedThrough, Instant computedAt, String calculationVersion) {
            this(access, measure, definition, instrument, unit, observedThrough, computedAt, calculationVersion, Optional.empty());
        }

        public Analytics {
            Objects.requireNonNull(access);
            Objects.requireNonNull(measure);
            definition = identifier(definition);
            instrument = scope(instrument);
            Objects.requireNonNull(unit);
            Objects.requireNonNull(observedThrough);
            Objects.requireNonNull(computedAt);
            calculationVersion = identifier(calculationVersion);
            authorityReference = authorityReference.map(com.zerored.gmie.source.SourceCatalog::identifier);
            if (computedAt.isBefore(observedThrough)) throw new IllegalArgumentException("Computation precedes its input cutoff");
        }

        @Override public Category category() { return Category.ECONOMIC; }

        @Override public String version() {
            return key("ctx-s2-v1", access.name(), measure.name(), definition, instrument, unit.name(),
                    observedThrough.toString(), computedAt.toString(), calculationVersion, authorityReference.orElse(""));
        }
    }

    /** Complete venue coverage within an explicitly evidenced interval. No calendar is generated. */
    public record Calendar(String name, Window covered, List<GlobalSession> sessions, Pointer proof) {
        public Calendar {
            name = identifier(name);
            Objects.requireNonNull(covered);
            Objects.requireNonNull(proof);
            if (sessions.size() > 128 || proof.category() != Category.PUBLICATION || proof.role().isPresent()) {
                throw new IllegalArgumentException("Invalid calendar evidence bounds or type");
            }
            sessions = sessions.stream().sorted(Comparator.comparing(GlobalSession::id)).toList();
        }

        public String reference() {
            var parts = new ArrayList<>(List.of(name, covered.from().toString(), covered.until().toString()));
            sessions.stream().map(GlobalSession::toString).forEach(parts::add);
            return key("ctx-calendar-v1", parts.toArray(String[]::new));
        }
    }

    /** A monitor identifies the exact observed population, separate from its connection state. */
    public record MonitoringScope(Category category, String entity, String definition) {
        public MonitoringScope {
            Objects.requireNonNull(category);
            entity = scope(entity);
            definition = identifier(definition);
        }

        public static MonitoringScope market(NativeBinding binding) {
            var instrument = binding.instrument();
            return new MonitoringScope(Category.MARKET, instrument.id(),
                    key("ctx-market-scope-v1", instrument.toString(), binding.category().name()));
        }
    }

    /** Bounded check inventory. The referenced subject need not be an output context cell. */
    public record MarketWitness(NativeBinding binding, Pointer pointer) {
        public MarketWitness {
            Objects.requireNonNull(binding);
            Objects.requireNonNull(pointer);
            if (pointer.category() != Category.MARKET || !binding.subject().equals(pointer.revision().sourceObservation())
                    || pointer.role().isPresent()) {
                throw new IllegalArgumentException("Invalid native monitoring witness");
            }
        }
    }

    public enum MonitoringTime { SOURCE_OBSERVATION, RECEIPT, QUALIFYING_EVENT }
    public enum Completeness { COMPLETE, PARTIAL, UNKNOWN }

    public record Monitoring(String version, MonitoringScope scope, MonitoringTime time,
            Completeness completeness, Optional<Instant> lastSuccessfulRetrieval, List<MarketWitness> witnesses) {
        public Monitoring(String version, MonitoringScope scope, MonitoringTime time,
                Completeness completeness, Optional<Instant> lastSuccessfulRetrieval) {
            this(version, scope, time, completeness, lastSuccessfulRetrieval, List.of());
        }

        public Monitoring {
            version = identifier(version);
            Objects.requireNonNull(scope);
            Objects.requireNonNull(time);
            Objects.requireNonNull(completeness);
            Objects.requireNonNull(lastSuccessfulRetrieval);
            if (witnesses.size() > 64 || witnesses.stream().anyMatch(witness -> !scope.equals(MonitoringScope.market(witness.binding())))) {
                throw new IllegalArgumentException("Unbounded or incompatible monitoring witnesses");
            }
            witnesses = witnesses.stream().distinct().sorted(Comparator.comparing(witness ->
                    witness.pointer().revision().revisionId().key())).toList();
        }
    }

    /** An independently authorized check. An unscoped check cannot attest an empty market interval. */
    public record Health(DatasetId dataset, Coverage coverage, Connection connection, Optional<Instant> lastSuccessfulCheck,
            Optional<Instant> lastObserved, Optional<Window> checkedInterval, Pointer proof, Optional<Monitoring> monitoring) {
        public Health(DatasetId dataset, Coverage coverage, Connection connection, Optional<Instant> lastSuccessfulCheck,
                Optional<Instant> lastObserved, Optional<Window> checkedInterval, Pointer proof) {
            this(dataset, coverage, connection, lastSuccessfulCheck, lastObserved, checkedInterval, proof, Optional.empty());
        }

        public Health {
            Objects.requireNonNull(dataset);
            Objects.requireNonNull(coverage);
            Objects.requireNonNull(connection);
            Objects.requireNonNull(lastSuccessfulCheck);
            Objects.requireNonNull(lastObserved);
            Objects.requireNonNull(checkedInterval);
            Objects.requireNonNull(proof);
            Objects.requireNonNull(monitoring);
            if (!dataset.provider().synthetic() || proof.category() != Category.PUBLICATION || proof.role().isPresent()
                    || !proof.key().dataset().equals(dataset)
                    || monitoring.stream().flatMap(value -> value.witnesses().stream())
                            .anyMatch(witness -> !witness.pointer().key().dataset().equals(dataset))
                    || lastSuccessfulCheck.isPresent() && lastObserved.filter(lastSuccessfulCheck.orElseThrow()::isBefore).isPresent()
                    || coverage == Coverage.NO_NEW_OBSERVATION && (connection != Connection.CONNECTED
                            || checkedInterval.isEmpty() || lastSuccessfulCheck.isEmpty()
                            || lastSuccessfulCheck.orElseThrow().isBefore(checkedInterval.orElseThrow().until())
                            || lastObserved.filter(at -> !at.isBefore(checkedInterval.orElseThrow().from())).isPresent())) {
                throw new IllegalArgumentException("Invalid or unqualified coverage check evidence");
            }
        }

        public String reference() {
            return monitoring.map(scope -> key("ctx-health-v2", dataset.toString(), coverage.name(), connection.name(),
                    lastSuccessfulCheck.toString(), lastObserved.toString(), checkedInterval.toString(), scope.toString()))
                    .orElseGet(() -> key("ctx-health-v1", dataset.toString(), coverage.name(), connection.name(),
                            lastSuccessfulCheck.toString(), lastObserved.toString(), checkedInterval.toString()));
        }
    }

    /** A cell lists bounded exact editions of one native observation; it cannot search an unbounded feed. */
    public record Recipe(String key, Role role, Description description, List<Pointer> editions, Optional<Health> health) {
        public Recipe {
            key = scope(key);
            Objects.requireNonNull(role);
            Objects.requireNonNull(description);
            Objects.requireNonNull(health);
            if (editions.size() > 16) throw new IllegalArgumentException("Too many native editions for one cell");
            editions = editions.stream().distinct().sorted(Comparator.comparing(pointer -> pointer.revision().revisionId().key())).toList();
            if (!editions.isEmpty()) {
                var root = editions.getFirst().revision();
                if (editions.stream().anyMatch(pointer -> !root.sameSubject(pointer.revision())
                        || pointer.category() != description.category()
                        || pointer.role().filter(requested -> requested != role).isPresent())
                        || health.filter(check -> !check.dataset().equals(root.scope().dataset())).isPresent()) {
                    throw new IllegalArgumentException("Cell references must describe one native observation and context role");
                }
            }
        }
    }

    public record Policy(String version, String domesticCalendar, List<Calendar> calendars, List<Recipe> recipes,
            Map<Role, RolePolicy> roles, Optional<DomesticAuthority.Registry> domesticAuthority) {
        public Policy(String version, String domesticCalendar, List<Calendar> calendars, List<Recipe> recipes,
                Map<Role, RolePolicy> roles) {
            this(version, domesticCalendar, calendars, recipes, roles, Optional.empty());
        }

        public Policy {
            version = identifier(version);
            domesticCalendar = identifier(domesticCalendar);
            Objects.requireNonNull(domesticAuthority);
            if (calendars.size() > 64 || recipes.size() > MAX_CELLS) throw new IllegalArgumentException("Unbounded context configuration");
            calendars = calendars.stream().sorted(Comparator.comparing(Calendar::name)
                    .thenComparing(calendar -> calendar.proof().revision().revisionId().key())).toList();
            recipes = recipes.stream().sorted(Comparator.comparing(Recipe::key)).toList();
            if (recipes.stream().map(Recipe::key).distinct().count() != recipes.size()) {
                throw new IllegalArgumentException("Duplicate context key");
            }
            validateAnalyticsScope(recipes, calendars);
            roles = Map.copyOf(roles);
            com.zerored.gmie.evidence.Eligibility.validatePolicies(roles);
        }
    }

    private static void validateAnalyticsScope(List<Recipe> recipes, List<Calendar> calendars) {
        var accessByDataset = new java.util.HashMap<DatasetId, Access>();
        for (var recipe : recipes) {
            if (!(recipe.description() instanceof Analytics analytics)) continue;
            for (var edition : recipe.editions()) {
                var access = accessByDataset.putIfAbsent(edition.key().dataset(), analytics.access());
                if (access != null && access != analytics.access()) {
                    throw new IllegalArgumentException("Mixed release authority across a synthetic analytics dataset");
                }
            }
        }
        if (recipes.stream().filter(recipe -> !(recipe.description() instanceof Analytics)).anyMatch(recipe ->
                    recipe.editions().stream().anyMatch(pointer -> accessByDataset.containsKey(pointer.key().dataset()))
                    || recipe.health().filter(check -> accessByDataset.containsKey(check.dataset())).isPresent())
                || calendars.stream().anyMatch(calendar -> accessByDataset.containsKey(calendar.proof().key().dataset()))) {
            throw new IllegalArgumentException("A synthetic analytics dataset cannot be used through a different context boundary");
        }
    }

    /** The optional independent surprise request must use this exact cut and horizon. */
    public record Request(String attempt, Cut cut, Horizon horizon, Optional<SurpriseModel.Request> surprise) {
        public Request {
            attempt = identifier(attempt);
            Objects.requireNonNull(cut);
            Objects.requireNonNull(horizon);
            Objects.requireNonNull(surprise);
            if (cut.mode() != TemporalEvidence.Mode.SYNTHETIC || cut.use() != TemporalEvidence.Use.KNOWN_CONTEXT
                    || cut.validAt().isAfter(cut.decisionAt())
                    || surprise.filter(input -> !input.cut().equals(cut) || !input.horizon().equals(horizon)).isPresent()) {
                throw new IllegalArgumentException("The context request requires a common authorized synthetic cutoff");
            }
        }
    }

    /** Reuses the qualified observation for native identity, clocks, quality, validity and value. */
    public record Support(Observation fact, List<Edition> lineage, List<GrantWitness> grants, Optional<Instant> journalVisibleAt) {
        public Support {
            lineage = List.copyOf(lineage);
            grants = List.copyOf(grants);
        }
    }

    /** Age of the earliest source clock and of the latest qualified availability bound. */
    public record Age(Field anchor, Duration sourceAge, Duration availableAge, Optional<Instant> maximumAgeBoundary) { }

    public record CalendarView(State state, Optional<Calendar> definition, Optional<Support> support,
            MarketState marketState, Optional<GlobalSession> active) { }

    public record Target(CalendarView calendar, Optional<GlobalSession> session, HorizonFit fit) { }

    public record CoverageView(State state, Optional<Health> health, Optional<Support> proof) { }

    public record Alignment(State state, Optional<CalendarView> source, Optional<GlobalSession> sourceSession,
            Optional<GlobalSession> target, SessionRelation relationship) { }

    public record Cell(String key, String version, Role role, Category category, State state,
            List<Pointer> requestedEditions, Optional<Description> description, Optional<Support> evidence,
            Optional<Age> age, Alignment alignment, CoverageView coverage, Optional<DomesticAuthority.Proof> domesticAuthority) {
        public Cell {
            requestedEditions = List.copyOf(requestedEditions);
        }
    }

    public record Manifest(String id, String policy, Cut decision, Horizon horizon, Target domestic,
            List<Cell> cells, State surpriseState, Optional<SurpriseModel.Assessment> surprise) {
        public Manifest {
            cells = List.copyOf(cells);
        }
    }

    public record Evaluation(String attempt, Manifest manifest) { }

    static String key(String version, String... fields) {
        return ObservationIdentity.versionedSourceKey(version, fields);
    }

    private static String scope(String identifier) {
        var name = identifier(identifier);
        var folded = name.toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]", "");
        if (folded.contains("BANKNIFTY") || folded.contains("NIFTYBANK")) {
            throw new IllegalArgumentException("BANKNIFTY is outside the synthetic context boundary");
        }
        return name;
    }
}

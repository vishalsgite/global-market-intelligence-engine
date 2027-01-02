package com.zerored.gmie.context;

import static com.zerored.gmie.context.ContextModel.key;

import com.zerored.gmie.config.GmieProperties;
import com.zerored.gmie.context.ContextModel.*;
import com.zerored.gmie.context.ContextModel.Calendar;
import com.zerored.gmie.evidence.Observation;
import com.zerored.gmie.evidence.Observation.Role;
import com.zerored.gmie.evidence.ObservationIdentity;
import com.zerored.gmie.evidence.RevisionRules;
import com.zerored.gmie.event.EventEvidence;
import com.zerored.gmie.event.EventEvidence.Pointer;
import com.zerored.gmie.event.EventEvidence.Read;
import com.zerored.gmie.event.EventEvidence.Status;
import com.zerored.gmie.event.EventModel;
import com.zerored.gmie.event.SurpriseEngine;
import com.zerored.gmie.source.global.GlobalMarketOfflineMapper;
import com.zerored.gmie.source.global.GlobalMarketOfflineMapper.NativeBinding;
import com.zerored.gmie.source.global.GlobalSession;
import com.zerored.gmie.temporal.TemporalEvidence;
import com.zerored.gmie.temporal.TemporalEvidence.Cut;
import com.zerored.gmie.temporal.TemporalEvidence.Field;
import com.zerored.gmie.temporal.TemporalEvidence.Stamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

/** Read-only synthetic context. All source reads use their existing authorization and as-of boundaries. */
public final class MarketContextEngine {
    private final GmieProperties settings;
    private final Policy policy;
    private final Map<EventEvidence.Key, EventEvidence> evidence;
    private final Optional<SurpriseEngine> surprises;

    public MarketContextEngine(GmieProperties settings, Policy policy, List<EventEvidence> evidence, Optional<SurpriseEngine> surprises) {
        this.settings = Objects.requireNonNull(settings);
        this.policy = Objects.requireNonNull(policy);
        this.surprises = Objects.requireNonNull(surprises);
        if (settings.underlying() != GmieProperties.Underlying.NIFTY || settings.enabledProviders() == null || !settings.enabledProviders().isEmpty()
                || evidence.size() > 256) {
            throw new IllegalArgumentException("Context requires bounded NIFTY synthetic configuration");
        }
        if (policy.recipes().stream().anyMatch(recipe -> recipe.description() instanceof Market market
                && market.origin() != MarketOrigin.EXTERNAL && !market.sourceCalendar().equals(policy.domesticCalendar()))) {
            throw new IllegalArgumentException("Domestic market cells require the configured S1 calendar");
        }
        this.evidence = evidence.stream().collect(Collectors.toUnmodifiableMap(EventEvidence::key, Function.identity()));
    }

    /** Configured domain metadata remains available when a cell's evidence is missing or denied. */
    /** Additional source limits accompany an otherwise authorized synthetic projection. */
    public Optional<java.time.Instant> releaseUntil(com.zerored.gmie.source.SourceCatalog.DatasetId dataset,
                                                   String recipient, java.time.Instant now) {
        var key = new EventEvidence.Key(dataset, com.zerored.gmie.source.SourceCatalog.Category.MARKET);
        if (evidence.get(key) instanceof EventEvidence.Journal journal && journal.sourceGuard().isPresent()) {
            return journal.sourceGuard().get().releaseUntil(recipient, now);
        }
        return Optional.of(java.time.Instant.MAX);
    }

    public ContextModel.Domain domain(String key) {
        var recipe = policy.recipes().stream().filter(candidate -> candidate.key().equals(key)).findFirst().orElseThrow();
        return switch (recipe.description()) {
            case Market market -> market.origin() == MarketOrigin.EXTERNAL ? ContextModel.Domain.GLOBAL : ContextModel.Domain.DOMESTIC;
            case Analytics ignored -> ContextModel.Domain.DOMESTIC;
            default -> ContextModel.Domain.INDIA_MACRO;
        };
    }

    public Evaluation evaluate(Request request) {
        var horizonAllowed = switch (request.horizon()) {
            case EventModel.Forecast forecast -> settings.forecastMinutes().contains(forecast.minutes());
            case EventModel.Research research -> settings.researchWindows().contains(research.window());
        };
        if (!horizonAllowed) throw new IllegalArgumentException("Unconfigured context horizon");
        var first = new Run(request).collect();
        var again = new Run(request).collect();
        if (first.equals(again)) return new Evaluation(request.attempt(), first);

        var target = first.domestic().equals(again.domestic()) ? first.domestic()
                : new Target(unavailableCalendar(State.SUPPORT_CHANGED), Optional.empty(), HorizonFit.UNKNOWN);
        var cells = new ArrayList<Cell>();
        for (int i = 0; i < first.cells().size(); i++) {
            var cell = first.cells().get(i);
            var next = again.cells().get(i);
            boolean stableValue = cell.state() == next.state() && cell.evidence().equals(next.evidence())
                    && cell.age().equals(next.age()) && cell.domesticAuthority().equals(next.domesticAuthority());
            boolean stableAlignment = target.equals(first.domestic()) && cell.alignment().equals(next.alignment());
            cells.add(cell(policy.recipes().get(i), stableValue ? cell.state() : State.SUPPORT_CHANGED,
                    stableValue ? cell.evidence() : Optional.empty(), stableValue ? cell.age() : Optional.empty(),
                    stableAlignment ? cell.alignment() : unaligned(State.SUPPORT_CHANGED),
                    cell.coverage().equals(next.coverage()) ? cell.coverage() : emptyCoverage(State.SUPPORT_CHANGED),
                    stableValue ? cell.domesticAuthority() : Optional.empty()));
        }
        boolean stableSurprise = first.surprise().equals(again.surprise()) && first.surpriseState() == again.surpriseState();
        return new Evaluation(request.attempt(), manifest(request, target, cells,
                stableSurprise ? first.surpriseState() : State.SUPPORT_CHANGED,
                stableSurprise ? first.surprise() : Optional.empty()));
    }

    private Manifest manifest(Request request, Target target, List<Cell> cells, State surpriseState,
            Optional<com.zerored.gmie.event.SurpriseModel.Assessment> surprise) {
        var fields = new ArrayList<>(List.of(policy.version(), request.cut().toString(), request.horizon().toString(),
                calendarKey(target.calendar()), target.session().toString(), target.fit().name(), surpriseState.name(),
                surprise.map(com.zerored.gmie.event.SurpriseModel.Assessment::id).orElse("")));
        cells.stream().map(Cell::version).forEach(fields::add);
        return new Manifest(key("ctx-manifest-v1", fields.toArray(String[]::new)), policy.version(), request.cut(), request.horizon(),
                target, cells, surpriseState, surprise);
    }

    private Cell cell(Recipe recipe, State state, Optional<Support> support, Optional<Age> age,
            Alignment alignment, CoverageView coverage) {
        return cell(recipe, state, support, age, alignment, coverage, Optional.empty());
    }

    private Cell cell(Recipe recipe, State state, Optional<Support> support, Optional<Age> age,
            Alignment alignment, CoverageView coverage, Optional<DomesticAuthority.Proof> authority) {
        var requested = recipe.editions().stream().map(pointer -> pointer.revision().revisionId().key()
                + ":" + pointer.category().name() + ":" + pointer.role()).toArray(String[]::new);
        var version = key("ctx-cell-v1", policy.version(), recipe.key(), recipe.role().name(), recipe.description().version(),
                key("ctx-requested-editions-v1", requested),
                Objects.toString(policy.roles().get(recipe.role()), ""), state.name(), support.map(MarketContextEngine::supportKey).orElse(""),
                age.toString(), alignment.state().name(), alignment.source().map(MarketContextEngine::calendarKey).orElse(""),
                alignment.sourceSession().toString(), alignment.target().toString(), alignment.relationship().name(),
                coverage.state().name(), coverage.health().map(Health::reference).orElse(""),
                coverage.proof().map(MarketContextEngine::supportKey).orElse(""),
                authority.map(value -> key("ctx-authority-view-v1", value.definition().reference(), supportKey(value.evidence()))).orElse(""));
        return new Cell(recipe.key(), version, recipe.role(), recipe.description().category(), state, recipe.editions(),
                support.map(ignored -> recipe.description()), support, age, alignment, coverage, authority);
    }

    private static String supportKey(Support support) {
        var fact = support.fact();
        var fields = new ArrayList<>(List.of(fact.claim().revision().revisionId().key(), fact.role().name(), fact.coverage().name(),
                fact.quality().findings().stream().map(Enum::name).sorted().toList().toString(), fact.provenance().toString(),
                fact.temporal().valid().toString(), fact.temporal().effective().toString(), support.journalVisibleAt().toString()));
        support.lineage().forEach(edition -> fields.add(key("ctx-edition-v1",
                edition.reference().revisionId().key(), edition.assertionFingerprint())));
        fact.temporal().clocks().entrySet().stream().sorted(Map.Entry.comparingByKey()).forEach(entry ->
                fields.add(key("ctx-clock-v1", entry.getKey().name(), entry.getValue().toString())));
        support.grants().stream().map(Object::toString).sorted().forEach(fields::add);
        return key("ctx-evidence-v1", fields.toArray(String[]::new));
    }

    private static String calendarKey(CalendarView calendar) {
        return key("ctx-calendar-view-v1", calendar.state().name(), calendar.marketState().name(), calendar.active().toString(),
                calendar.definition().map(Calendar::reference).orElse(""), calendar.support().map(MarketContextEngine::supportKey).orElse(""));
    }

    private static Optional<Support> support(Read read) {
        return read.observation().filter(fact -> read.status() == Status.AVAILABLE)
                .map(fact -> new Support(fact, read.lineage(), read.grants(), read.journalVisibleAt()));
    }

    private static State state(Read read, Role role) {
        if (read.revisionStatus().filter(reason -> reason == RevisionRules.Status.WITHDRAWN).isPresent()) return State.WITHDRAWN;
        if (read.revisionStatus().filter(reason -> reason == RevisionRules.Status.CONFLICT).isPresent()) return State.CONFLICT;
        return switch (read.status()) {
            case AVAILABLE -> State.QUALIFIED;
            case WITHDRAWAL -> State.WITHDRAWN;
            case MISSING -> State.MISSING;
            case UNAUTHORIZED -> State.UNAUTHORIZED;
            case SUPERSEDED, OTHER_EDITION -> State.SUPERSEDED;
            case STALE -> State.STALE;
            case UNRESOLVED -> State.UNRESOLVED;
            case IDENTITY_CONFLICT -> State.CONFLICT;
            case INCOMPATIBLE -> State.INCOMPATIBLE;
            case EXPIRED -> State.EXPIRED;
            case TEMPORAL -> switch (read.clockReason().orElse(TemporalEvidence.Reason.MISSING_EVIDENCE)) {
                case UNKNOWN_AVAILABILITY, INSUFFICIENT_PRECISION -> State.PRECISION;
                case OUTSIDE_VALIDITY -> role == Role.CURRENT_MARKET ? State.SESSION_CLOSED : State.TEMPORAL;
                case INVALID_CLOCK_ORDER -> State.CONFLICT;
                default -> State.TEMPORAL;
            };
        };
    }

    private static CalendarView unavailableCalendar(State state) {
        return new CalendarView(state, Optional.empty(), Optional.empty(), MarketState.UNKNOWN, Optional.empty());
    }

    private static Alignment unaligned(State state) {
        return new Alignment(state, Optional.empty(), Optional.empty(), Optional.empty(), SessionRelation.UNKNOWN);
    }

    private static CoverageView emptyCoverage(State state) {
        return new CoverageView(state, Optional.empty(), Optional.empty());
    }

    private static boolean durable(Observation fact, Cut cut) {
        return Optional.ofNullable(fact.temporal().clocks().get(Field.CONSUMER_DURABLE))
                .filter(clock -> clock.origin() == TemporalEvidence.Origin.SYNTHETIC && clock.bounds().isPresent())
                .filter(clock -> TemporalEvidence.check(Field.CONSUMER_DURABLE, clock, cut, Duration.ZERO).eligible())
                .isPresent();
    }

    private static boolean at(Observation fact, Field field, Instant instant) {
        return Optional.ofNullable(fact.temporal().clocks().get(field)).flatMap(Stamp::bounds)
                .filter(bounds -> bounds.earliest().equals(instant) && bounds.latest().equals(instant)).isPresent();
    }

    private static boolean marker(Observation fact, String reference) {
        return fact.role() == Role.PUBLICATION_REFERENCE && fact.value().orElse(null) instanceof Observation.PublicationReference value
                && value.document().equals(reference);
    }

    private static boolean compatible(Recipe recipe, Observation fact, Cut cut) {
        if (fact.role() != recipe.role() || fact.category() != recipe.description().category()) return false;
        return switch (recipe.description()) {
            case Market market -> market.binding().matches(fact)
                    && (market.origin() == MarketOrigin.EXTERNAL || durable(fact, cut));
            case Basic basic -> basic == Basic.MACRO ? fact.value().orElse(null) instanceof Observation.EconomicValue
                    : fact.value().orElse(null) instanceof Observation.ScheduleReference;
            case Institutional report -> document(fact, report.version())
                    && fact.value().orElse(null) instanceof Observation.ReportValue value
                    && value.series().equals(report.series()) && value.reportDate().equals(report.period());
            case Analytics analytics -> document(fact, analytics.version()) && durable(fact, cut)
                    && at(fact, Field.PROVIDER_OBSERVATION, analytics.observedThrough()) && at(fact, Field.PROVIDER_UPDATE, analytics.computedAt())
                    && !analytics.computedAt().isAfter(cut.decisionAt())
                    && fact.value().orElse(null) instanceof Observation.EconomicValue value
                    && value.series().equals(analytics.definition()) && value.unit() == analytics.unit();
        };
    }

    private static boolean document(Observation fact, String reference) {
        return fact.provenance().flatMap(Observation.Provenance::documentReference).filter(reference::equals).isPresent();
    }

    private static boolean supportedRole(Recipe recipe) {
        return switch (recipe.description()) {
            case Market market -> switch (recipe.role()) {
                case CURRENT_MARKET, OVERNIGHT -> market.binding().category() != GlobalMarketOfflineMapper.Category.OFFICIAL_CLOSE;
                case LAST_VERIFIED_CLOSE -> market.binding().category() == GlobalMarketOfflineMapper.Category.OFFICIAL_CLOSE;
                case HISTORICAL_RESEARCH -> true;
                default -> false;
            };
            case Basic basic -> recipe.role() == (basic == Basic.MACRO ? Role.MACRO_BACKGROUND : Role.SCHEDULED_EVENT);
            case Institutional ignored -> recipe.role() == Role.DELAYED_INSTITUTIONAL;
            case Analytics ignored -> recipe.role() == Role.MACRO_BACKGROUND;
        };
    }

    private static State failure(State first, State second) {
        var severity = List.of(State.CONFLICT, State.WITHDRAWN, State.UNAUTHORIZED, State.EXPIRED, State.PRECISION, State.TEMPORAL,
                State.STALE, State.SESSION_CLOSED, State.UNRESOLVED, State.INCOMPATIBLE, State.SUPERSEDED, State.MISSING);
        return severity.indexOf(first) <= severity.indexOf(second) ? first : second;
    }

    private static boolean contradictory(Calendar calendar) {
        var sessions = calendar.sessions();
        if (sessions.stream().map(GlobalSession::id).distinct().count() != sessions.size()
                || sessions.stream().map(GlobalSession::venue).distinct().count() > 1
                || sessions.stream().map(GlobalSession::zone).distinct().count() > 1
                || sessions.stream().map(GlobalSession::calendarVersion).distinct().count() > 1) return true;
        var open = sessions.stream().flatMap(session -> session.window().stream())
                .sorted(Comparator.comparing(TemporalEvidence.Window::from)).toList();
        for (int i = 0; i < open.size(); i++) {
            var window = open.get(i);
            if (window.from().isBefore(calendar.covered().from()) || window.until().isAfter(calendar.covered().until())
                    || i > 0 && window.from().isBefore(open.get(i - 1).until())) return true;
        }
        return sessions.stream().filter(session -> session.segment() == GlobalSession.Segment.CLOSED)
                .anyMatch(closed -> sessions.stream().anyMatch(other -> other.window().isPresent()
                        && closed.sessionDate().equals(other.sessionDate())));
    }

    private record AuthorityDecision(State state, Optional<DomesticAuthority.Proof> proof) { }

    private record CoverageRead(EventEvidence.Key source, ObservationIdentity.Id subject,
            Cut check, Instant intervalStart) { }

    private final class Run {
        private final Request request;
        private final Cut cut;
        private final Map<Pointer, Optional<Read>> reads = new LinkedHashMap<>();
        private final Map<CoverageRead, Optional<Read>> coverageReads = new LinkedHashMap<>();
        private final Map<String, CalendarView> calendars = new LinkedHashMap<>();

        private Run(Request request) { this.request = request; this.cut = request.cut(); }

        private Optional<Read> read(Pointer pointer) {
            return reads.computeIfAbsent(pointer, ref -> Optional.ofNullable(evidence.get(ref.key())).map(source -> source.readAt(ref, cut)));
        }

        Manifest collect() {
            var domestic = target();
            var cells = policy.recipes().stream().map(recipe -> build(recipe, domestic)).toList();
            var surprise = request.surprise().flatMap(input -> surprises.map(engine -> engine.evaluate(input)));
            var surpriseState = surprise.isPresent() ? State.QUALIFIED : State.MISSING;
            return manifest(request, domestic, cells, surpriseState, surprise);
        }

        private CalendarView calendar(String name) {
            return calendars.computeIfAbsent(name, this::loadCalendar);
        }

        private CalendarView loadCalendar(String name) {
            CalendarView accepted = null;
            State blocked = State.MISSING;
            for (var supplied : policy.calendars()) {
                if (!supplied.name().equals(name)) continue;
                var view = read(supplied.proof());
                if (view.isEmpty()) continue;
                var result = view.orElseThrow();
                var support = support(result);
                if (support.isEmpty()) {
                    if (!result.knownLater() && result.status() != Status.SUPERSEDED && result.status() != Status.OTHER_EDITION) {
                        blocked = failure(blocked, state(result, Role.PUBLICATION_REFERENCE));
                    }
                    continue;
                }
                var proof = support.orElseThrow().fact();
                if (!marker(proof, supplied.reference()) || name.equals(policy.domesticCalendar()) && !durable(proof, cut)
                        || contradictory(supplied)) return unavailableCalendar(State.CONFLICT);
                if (!supplied.covered().contains(cut.decisionAt())) continue;
                var active = supplied.sessions().stream().filter(session -> session.window()
                        .filter(window -> window.contains(cut.decisionAt())).isPresent()).findFirst();
                if (accepted != null && !accepted.definition().orElseThrow().equals(supplied)) return unavailableCalendar(State.CONFLICT);
                accepted = new CalendarView(State.QUALIFIED, Optional.of(supplied), support,
                        active.isPresent() ? MarketState.OPEN : MarketState.CLOSED, active);
            }
            if (blocked != State.MISSING) return unavailableCalendar(blocked);
            return accepted == null ? unavailableCalendar(blocked) : accepted;
        }

        private Target target() {
            var calendar = calendar(policy.domesticCalendar());
            boolean next = request.horizon() instanceof EventModel.Research research
                    && research.window() == GmieProperties.ResearchWindow.NEXT_SESSION_OPEN;
            var target = calendar.active().filter(MarketContextEngine::domesticTrading).filter(session -> !next)
                    .or(() -> calendar.definition().stream().flatMap(definition -> definition.sessions().stream())
                            .filter(MarketContextEngine::domesticTrading)
                            .filter(session -> session.window().orElseThrow().from().isAfter(cut.decisionAt()))
                            .min(Comparator.comparing(session -> session.window().orElseThrow().from())));
            var fit = target.map(session -> {
                var window = session.window().orElseThrow();
                if (cut.decisionAt().isBefore(window.from())) return HorizonFit.BEFORE_TARGET;
                if (request.horizon() instanceof EventModel.Forecast forecast) {
                    return Duration.between(cut.decisionAt(), window.until()).compareTo(Duration.ofMinutes(forecast.minutes())) > 0
                            ? HorizonFit.WITHIN_TARGET : HorizonFit.REACHES_OR_CROSSES_CLOSE;
                }
                return HorizonFit.RESEARCH_WINDOW;
            }).orElse(HorizonFit.UNKNOWN);
            return new Target(calendar, target, fit);
        }

        private Cell build(Recipe recipe, Target domestic) {
            if (recipe.description() instanceof Analytics analytics && analytics.access() != Access.RELEASED_FIXTURE) {
                var withheld = analytics.access() == Access.PRIVATE ? State.UNAUTHORIZED : State.MISSING;
                return cell(recipe, withheld, Optional.empty(), Optional.empty(), unaligned(withheld), emptyCoverage(withheld));
            }
            var coverage = coverage(recipe);
            var alignment = align(recipe, domestic);
            var rolePolicy = policy.roles().get(recipe.role());
            if (rolePolicy == null || !supportedRole(recipe)) {
                return cell(recipe, State.UNSUPPORTED_ROLE, Optional.empty(), Optional.empty(), alignment, coverage);
            }
            State blocked = State.MISSING;
            Support accepted = null;
            for (var edition : recipe.editions()) {
                var pointer = recipe.description() instanceof Market
                        ? new Pointer(edition.revision(), edition.category(), Optional.of(recipe.role())) : edition;
                var result = read(pointer);
                if (result.isEmpty()) continue;
                var view = result.orElseThrow();
                var support = support(view);
                if (support.isEmpty()) {
                    blocked = failure(blocked, state(view, recipe.role()));
                    continue;
                }
                var candidate = support.orElseThrow();
                if (accepted != null && !accepted.equals(candidate)) {
                    return cell(recipe, State.CONFLICT, Optional.empty(), Optional.empty(), alignment, coverage);
                }
                accepted = candidate;
            }
            if (accepted == null) {
                var missing = blocked == State.MISSING && recipe.role() == Role.CURRENT_MARKET
                        && alignment.source().filter(view -> view.marketState() == MarketState.CLOSED).isPresent()
                        ? State.SESSION_CLOSED : blocked;
                return cell(recipe, missing, Optional.empty(), Optional.empty(), alignment, coverage);
            }
            var fact = accepted.fact();
            if (fact.coverage() == Observation.Coverage.PROVIDER_UNAUTHORIZED || fact.coverage() == Observation.Coverage.LICENSING_BLOCKED) {
                return cell(recipe, State.UNAUTHORIZED, Optional.empty(), Optional.empty(), alignment, coverage);
            }
            if (!usableCoverage(fact.coverage())) {
                return cell(recipe, State.MISSING, Optional.empty(), Optional.empty(), alignment, coverage);
            }
            if (!compatible(recipe, fact, cut)) return cell(recipe, State.INCOMPATIBLE, Optional.empty(), Optional.empty(), alignment, coverage);
            var authority = authority(recipe, fact, domestic);
            if (authority.state() != State.QUALIFIED) {
                return cell(recipe, authority.state(), Optional.empty(), Optional.empty(), alignment, coverage);
            }
            var finding = fact.quality().findings();
            if (fact.coverage() == Observation.Coverage.STALE || finding.contains(Observation.Finding.STALE)) {
                return cell(recipe, State.STALE, Optional.empty(), Optional.empty(), alignment, coverage);
            }
            if (finding.contains(Observation.Finding.CONFLICTED)) {
                return cell(recipe, State.CONFLICT, Optional.empty(), Optional.empty(), alignment, coverage);
            }
            var field = switch (recipe.description()) {
                case Market ignored -> Field.PROVIDER_OBSERVATION;
                case Analytics ignored -> Field.PROVIDER_OBSERVATION;
                case Institutional ignored -> Field.SOURCE_PUBLICATION;
                case Basic basic -> basic == Basic.SCHEDULE && !fact.temporal().clocks().containsKey(Field.SOURCE_PUBLICATION)
                        ? Field.FIRST_KNOWN : Field.SOURCE_PUBLICATION;
            };
            var stamp = Optional.ofNullable(fact.temporal().clocks().get(field));
            if (stamp.isEmpty() || stamp.orElseThrow().bounds().isEmpty()) {
                return cell(recipe, State.PRECISION, Optional.empty(), Optional.empty(), alignment, coverage);
            }
            var clock = stamp.orElseThrow();
            if (clock.bounds().orElseThrow().width().compareTo(rolePolicy.maximumClockWidth()) > 0) {
                return cell(recipe, State.PRECISION, Optional.empty(), Optional.empty(), alignment, coverage);
            }
            var times = fact.temporal().at(cut, rolePolicy.maximumClockWidth());
            // Native session applicability is evaluated by the exact-role source read. Carry keeps that original window.
            if (recipe.description() instanceof Market && times.reason() == TemporalEvidence.Reason.OUTSIDE_VALIDITY) {
                times = new TemporalEvidence(fact.temporal().clocks(), Optional.empty(), fact.temporal().effective())
                        .at(cut, rolePolicy.maximumClockWidth());
            }
            if (!times.eligible()) return cell(recipe, State.TEMPORAL, Optional.empty(), Optional.empty(), alignment, coverage);
            var earliest = clock.bounds().orElseThrow().earliest();
            var qualified = fact.temporal().clocks().get(Field.AVAILABILITY).bounds().orElseThrow().latest();
            var known = accepted.journalVisibleAt().filter(at -> at.isAfter(qualified)).orElse(qualified);
            var sourceAge = Duration.between(earliest, cut.decisionAt());
            var ageBoundary = rolePolicy.maximumObservationAge().filter(limit ->
                    limit.compareTo(Duration.between(earliest, Instant.MAX)) <= 0).map(earliest::plus);
            var age = new Age(field, sourceAge, Duration.between(known, cut.decisionAt()), ageBoundary);
            if (rolePolicy.stale(sourceAge)) {
                return cell(recipe, State.STALE, Optional.empty(), Optional.of(age), alignment, coverage);
            }
            return cell(recipe, State.QUALIFIED, Optional.of(accepted), Optional.of(age), alignment, coverage, authority.proof());
        }

        private AuthorityDecision authority(Recipe recipe, Observation fact, Target domestic) {
            if (!(recipe.description() instanceof Market) && !(recipe.description() instanceof Analytics)) {
                return noAuthority(State.QUALIFIED);
            }
            var registry = policy.domesticAuthority();
            if (recipe.description() instanceof Market market && market.origin() == MarketOrigin.EXTERNAL) {
                boolean domesticSource = registry.stream().flatMap(value -> value.definitions().stream())
                        .filter(binding -> binding.marketDataset().equals(fact.claim().revision().scope().dataset())
                                && binding.instrument().id().equals(market.binding().instrument().id())
                                && binding.effective().contains(cut.validAt()))
                        .anyMatch(binding -> authorityProof(binding).isPresent());
                return noAuthority(domesticSource ? State.INCOMPATIBLE : State.QUALIFIED);
            }
            if (registry.isEmpty()) return noAuthority(State.MISSING);

            var instrumentId = recipe.description() instanceof Market market ? market.binding().instrument().id()
                    : ((Analytics) recipe.description()).instrument();
            var possible = registry.orElseThrow().definitions().stream()
                    .filter(binding -> binding.instrument().id().equals(instrumentId))
                    .filter(binding -> binding.effective().contains(cut.validAt())).toList();
            if (possible.isEmpty()) return noAuthority(State.MISSING);
            if (recipe.description() instanceof Market) {
                var marketDataset = fact.claim().revision().scope().dataset();
                possible = possible.stream().filter(binding -> binding.marketDataset().equals(marketDataset)).toList();
                if (possible.isEmpty()) return noAuthority(State.INCOMPATIBLE);
            }
            var known = possible.stream().map(this::authorityProof).flatMap(Optional::stream).toList();
            if (known.size() > 1) return noAuthority(State.CONFLICT);
            if (known.isEmpty()) return noAuthority(State.UNRESOLVED);
            var authority = known.getFirst();
            var definition = authority.definition();
            var calendar = domestic.calendar().definition();
            if (calendar.isEmpty()) return noAuthority(targetGap(domestic));
            if (!definition.calendar().equals(policy.domesticCalendar())
                    || !definition.calendarDataset().equals(calendar.orElseThrow().proof().key().dataset())) {
                return noAuthority(State.INCOMPATIBLE);
            }
            var marketClock = fact.temporal().clocks().get(Field.PROVIDER_OBSERVATION);
            if (marketClock == null || marketClock.bounds().filter(bounds -> definition.effective().contains(bounds.earliest())
                    && definition.effective().contains(bounds.latest())).isEmpty()) {
                return noAuthority(State.INCOMPATIBLE);
            }
            boolean matched = switch (recipe.description()) {
                case Market market -> definition.origin() == market.origin() && definition.instrument().equals(market.binding().instrument())
                        && definition.permittedRoles().contains(recipe.role())
                        && calendar.orElseThrow().sessions().contains(market.binding().session());
                case Analytics analytics -> definition.underlying() == DomesticAuthority.Underlying.NIFTY_50
                        && analytics.authorityReference().filter(definition.reference()::equals).isPresent()
                        && calendar.orElseThrow().sessions().stream().anyMatch(session ->
                                definition.instrument().venue().equals(session.venue())
                                && definition.instrument().calendarVersion().equals(session.calendarVersion())
                                && session.window().filter(window -> !analytics.observedThrough().isBefore(window.from())
                                        && !analytics.observedThrough().isAfter(window.until())).isPresent());
                default -> false;
            };
            return matched ? new AuthorityDecision(State.QUALIFIED, Optional.of(authority)) : noAuthority(State.INCOMPATIBLE);
        }

        private Optional<DomesticAuthority.Proof> authorityProof(DomesticAuthority binding) {
            return read(binding.proof()).flatMap(MarketContextEngine::support)
                    .filter(value -> marker(value.fact(), binding.reference()) && durable(value.fact(), cut))
                    .map(value -> new DomesticAuthority.Proof(binding, value));
        }

        private Alignment align(Recipe recipe, Target target) {
            if (!(recipe.description() instanceof Market market)) {
                var state = target.session().isEmpty() ? targetGap(target) : State.QUALIFIED;
                if (recipe.description() instanceof Institutional report
                        && target.session().filter(session -> !report.period().isBefore(session.sessionDate())).isPresent()) {
                    state = State.TEMPORAL;
                }
                return new Alignment(state, Optional.empty(), Optional.empty(), target.session(), SessionRelation.UNKNOWN);
            }
            var source = calendar(market.sourceCalendar());
            var nativeSession = market.binding().session();
            var current = Optional.of(source);
            if (source.definition().isEmpty()) {
                return new Alignment(source.state(), current, Optional.of(nativeSession), target.session(), SessionRelation.UNKNOWN);
            }
            if (!source.definition().orElseThrow().sessions().contains(nativeSession)) {
                return new Alignment(State.CONFLICT, current, Optional.of(nativeSession), target.session(), SessionRelation.UNKNOWN);
            }
            if (target.session().isEmpty()) {
                return new Alignment(targetGap(target), current, Optional.of(nativeSession), Optional.empty(), SessionRelation.UNKNOWN);
            }
            var window = nativeSession.window().orElseThrow();
            var domestic = target.session().orElseThrow().window().orElseThrow();
            var relationship = !window.until().isAfter(domestic.from()) ? SessionRelation.BEFORE_TARGET
                    : !window.from().isBefore(domestic.until()) ? SessionRelation.AFTER_TARGET : SessionRelation.OVERLAPS_TARGET;
            return new Alignment(State.QUALIFIED, current, Optional.of(nativeSession), target.session(), relationship);
        }

        private CoverageView coverage(Recipe recipe) {
            if (recipe.health().isEmpty()) return emptyCoverage(State.MISSING);
            var health = recipe.health().orElseThrow();
            var result = read(health.proof());
            if (result.isEmpty()) return emptyCoverage(State.MISSING);
            var view = result.orElseThrow();
            var support = support(view);
            if (support.isEmpty()) return emptyCoverage(state(view, Role.PUBLICATION_REFERENCE));
            var proof = support.orElseThrow().fact();
            var visibility = proof.temporal().clocks().get(Field.FIRST_KNOWN).bounds().orElseThrow().earliest();
            if (!marker(proof, health.reference()) || health.lastSuccessfulCheck().filter(visibility::isBefore).isPresent()
                    || health.lastObserved().filter(visibility::isBefore).isPresent()
                    || health.checkedInterval().filter(window -> visibility.isBefore(window.until())).isPresent()
                    || health.monitoring().flatMap(Monitoring::lastSuccessfulRetrieval).filter(visibility::isBefore).isPresent()) {
                return emptyCoverage(State.INCOMPATIBLE);
            }
            if (health.coverage() == Observation.Coverage.NO_NEW_OBSERVATION) {
                var monitor = health.monitoring();
                if (monitor.isEmpty() || !(recipe.description() instanceof Market market)
                        || monitor.orElseThrow().completeness() != Completeness.COMPLETE
                        || monitor.orElseThrow().time() == MonitoringTime.QUALIFYING_EVENT) {
                    return emptyCoverage(State.UNRESOLVED);
                }
                var contract = monitor.orElseThrow();
                if (!contract.scope().equals(market.monitoringScope())) return emptyCoverage(State.INCOMPATIBLE);
                var window = health.checkedInterval().orElseThrow();
                var checked = health.lastSuccessfulCheck().orElseThrow();
                if (contract.lastSuccessfulRetrieval().filter(at -> !at.isBefore(window.until()) && !at.isAfter(checked)).isEmpty()) {
                    return emptyCoverage(State.UNRESOLVED);
                }
                var reconciled = reconcile(health, contract, window, checked);
                if (reconciled != State.QUALIFIED) return emptyCoverage(reconciled);
            }
            return new CoverageView(State.QUALIFIED, Optional.of(health), support);
        }

        private State reconcile(Health health, Monitoring contract, TemporalEvidence.Window window, Instant checked) {
            var check = new Cut(checked, checked, cut.mode(), cut.use(), Optional.empty());
            var field = contract.time() == MonitoringTime.SOURCE_OBSERVATION ? Field.PROVIDER_OBSERVATION : Field.RECEIPT;
            var candidates = new LinkedHashMap<Pointer, NativeBinding>();
            contract.witnesses().forEach(witness -> candidates.put(witness.pointer(), witness.binding()));
            for (var candidate : policy.recipes()) {
                if (candidate.description() instanceof Market market && market.monitoringScope().equals(contract.scope())) {
                    candidate.editions().stream().filter(pointer -> pointer.key().dataset().equals(health.dataset()))
                            .forEach(pointer -> candidates.putIfAbsent(pointer, market.binding()));
                }
            }
            State blocked = State.MISSING;
            for (var candidate : candidates.entrySet()) {
                var pointer = candidate.getKey();
                var readKey = new CoverageRead(pointer.key(), pointer.revision().logicalId(), check, window.from());
                var result = coverageReads.computeIfAbsent(readKey, missing -> Optional.ofNullable(evidence.get(pointer.key()))
                        .map(source -> source.readForCoverage(pointer, check, window.from())));
                if (result.isEmpty()) {
                    blocked = failure(blocked, State.UNRESOLVED);
                    continue;
                }
                var view = result.orElseThrow();
                var status = state(view, Role.HISTORICAL_RESEARCH);
                if (view.knownLater() || status == State.MISSING || status == State.SUPERSEDED) continue;
                var fact = support(view).map(Support::fact);
                if (fact.isEmpty()) {
                    blocked = failure(blocked, status);
                    continue;
                }
                if (!candidate.getValue().matches(fact.orElseThrow())) {
                    blocked = failure(blocked, State.INCOMPATIBLE);
                    continue;
                }
                var stamp = Optional.ofNullable(fact.orElseThrow().temporal().clocks().get(field)).flatMap(Stamp::bounds);
                if (stamp.isEmpty()) {
                    blocked = failure(blocked, State.PRECISION);
                    continue;
                }
                var bounds = stamp.orElseThrow();
                if (bounds.latest().isBefore(window.from()) || !bounds.earliest().isBefore(window.until())) continue;
                if (window.contains(bounds.earliest()) && window.contains(bounds.latest())) return State.CONFLICT;
                blocked = failure(blocked, State.PRECISION);
            }
            return blocked == State.MISSING ? State.QUALIFIED : blocked;
        }
    }

    private static boolean usableCoverage(Observation.Coverage coverage) {
        return switch (coverage) {
            case OBSERVED, DELAYED, PARTIAL, STALE -> true;
            default -> false;
        };
    }

    private static AuthorityDecision noAuthority(State state) {
        return new AuthorityDecision(state, Optional.empty());
    }

    private static State targetGap(Target target) {
        return target.calendar().state() == State.QUALIFIED ? State.MISSING : target.calendar().state();
    }

    private static boolean domesticTrading(GlobalSession session) {
        return session.segment() == GlobalSession.Segment.REGULAR || session.segment() == GlobalSession.Segment.SPECIAL;
    }

}

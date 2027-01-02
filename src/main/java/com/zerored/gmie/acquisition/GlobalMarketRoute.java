package com.zerored.gmie.acquisition;

import static com.zerored.gmie.acquisition.IngestionMarket.withheld;
import static com.zerored.gmie.acquisition.OperationalIngestion.State;
import static com.zerored.gmie.acquisition.ProviderQualification.Use;
import static com.zerored.gmie.acquisition.ProviderRequest.Product;
import static com.zerored.gmie.acquisition.ProviderRequest.Unit;

import com.zerored.gmie.evidence.Observation;
import com.zerored.gmie.source.SourceCatalog;
import com.zerored.gmie.source.global.GlobalCalendar;
import com.zerored.gmie.source.global.GlobalMarketClocks;
import com.zerored.gmie.source.global.GlobalMarketOfflineMapper;
import com.zerored.gmie.source.global.GlobalMarketOfflineMapper.Basis;
import com.zerored.gmie.source.global.GlobalMarketOfflineMapper.Category;
import com.zerored.gmie.source.global.GlobalMarketOfflineMapper.Edition;
import com.zerored.gmie.source.global.GlobalMarketOfflineMapper.Instrument;
import com.zerored.gmie.source.global.GlobalMarketOfflineMapper.Sample;
import com.zerored.gmie.source.global.GlobalSession;
import com.zerored.gmie.source.global.GlobalPriceChange;
import com.zerored.gmie.storage.FixtureJournal;
import com.zerored.gmie.storage.JournalRequest;
import com.zerored.gmie.temporal.TemporalEvidence;
import com.zerored.gmie.temporal.TemporalEvidence.Stamp;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/** Immutable, independently provisioned market plan. No wire field creates an entitlement, final bar or calendar. */
public final class GlobalMarketRoute implements JournalRequest.SourceGuard {
    public enum Quality { CURRENT, DELAYED, STALE, CLOSED_SESSION, COMPLETED_BAR, OVERNIGHT_CONTEXT,
        UNAVAILABLE, UNAUTHORIZED, UNVERIFIED, CONTRADICTORY }

    public record Subscription(GlobalMaster.Definition definition, GlobalCalendar calendar, Duration fresh,
                               Duration delayed, Duration overnight, boolean signedPrice) {
        public Subscription {
            var instrument = definition.instrument();
            if (!calendar.version().equals(instrument.calendarVersion())
                    || calendar.sessions().stream().anyMatch(s -> !s.venue().equals(instrument.venue()))
                    || fresh.isNegative() || fresh.isZero() || delayed.compareTo(fresh) < 0 || overnight.isNegative()
                    || signedPrice && !(instrument.basis() == Basis.FUTURES_CONTRACT
                        && instrument.unit() == Observation.Unit.USD_PER_BARREL)) {
                throw new IllegalArgumentException("Invalid instrument calendar, age or signed-price authority");
            }
        }

        boolean accepts(BigDecimal value) {
            return value.signum() > 0 || signedPrice || definition.instrument().basis() == Basis.YIELD_PERCENT;
        }

        public Quality quality(Instant observed, Instant decision) {
            if (decision.isBefore(observed)) return Quality.CONTRADICTORY;
            if (calendar.knownAt().isAfter(decision) || definition.verified().isAfter(decision)) return Quality.UNVERIFIED;
            var session = calendar.active(observed);
            if (session.isEmpty()) return Quality.UNVERIFIED;
            var age = Duration.between(observed, decision);
            if (calendar.suspended(decision)) return Quality.CLOSED_SESSION;
            if (calendar.suspensions().stream().anyMatch(w -> w.from().isAfter(observed)
                    && !w.from().isAfter(decision))) return Quality.STALE;
            if (!session.equals(calendar.active(decision))) {
                if (decision.isBefore(session.get().window().orElseThrow().until())) return Quality.CLOSED_SESSION;
                boolean reopened = calendar.sessions().stream().flatMap(s -> s.window().stream())
                        .anyMatch(w -> w.from().isAfter(observed) && !w.from().isAfter(decision));
                if (reopened || age.compareTo(overnight) > 0) return Quality.CLOSED_SESSION;
                var last = session.get().window().orElseThrow().until().atZone(session.get().zone()).toLocalDate();
                var target = decision.atZone(session.get().zone()).toLocalDate();
                long days = java.time.temporal.ChronoUnit.DAYS.between(last, target);
                if (days > calendar.sessions().size()) return Quality.UNVERIFIED;
                for (long i = 1; i <= days; i++) {
                    var date = last.plusDays(i);
                    if (calendar.sessions().stream().noneMatch(s -> s.sessionDate().equals(date))) return Quality.UNVERIFIED;
                }
                return Quality.OVERNIGHT_CONTEXT;
            }
            if (age.compareTo(fresh) <= 0) return Quality.CURRENT;
            return age.compareTo(delayed) <= 0 ? Quality.DELAYED : Quality.STALE;
        }
    }

    /** Expected, witnessed interval, independent of the OHLC tuple. No inferred close from row adjacency. */
    public record Bucket(String key, Unit unit, OffsetDateTime start, Instant end, String event,
                         GlobalSession session, Instant finalized, Edition edition, Optional<Instant> revision) {
        public Bucket {
            ProviderRequest.checkGlobalKey(key);
            SourceCatalog.identifier(event);
            Objects.requireNonNull(edition);
            Objects.requireNonNull(unit);
            var window = session.window().orElseThrow();
            if (!start.toInstant().isBefore(end) || end.isAfter(finalized)
                    || !session.zone().getRules().getOffset(start.toInstant()).equals(start.getOffset())
                    || start.toInstant().isBefore(window.from()) || end.isAfter(window.until())
                    || revision.filter(r -> r.isBefore(end) || r.isAfter(finalized)).isPresent()) {
                throw new IllegalArgumentException("Invalid candle proof");
            }
            if (unit == Unit.MINUTES) {
                if (start.getSecond() != 0 || start.getNano() != 0 || !start.plusMinutes(1).toInstant().equals(end)) {
                    throw new IllegalArgumentException("Invalid one-minute bucket");
                }
            } else if (!window.from().equals(start.toInstant()) || !end.equals(window.until())) {
                throw new IllegalArgumentException("Incomplete historical bucket");
            }
        }
    }

    private final ProviderQualification directory;
    private final ProviderQualification permission;
    private final Supplier<GlobalMaster.Dated> versions;
    private final Map<String, Subscription> subscriptions;
    private final List<Bucket> buckets;
    private final GlobalMarketOfflineMapper mapper;

    public GlobalMarketRoute(ProviderQualification directory, ProviderQualification permission,
            Supplier<GlobalMaster.Dated> versions, List<Subscription> selected, List<Bucket> buckets) {
        this.directory = Objects.requireNonNull(directory);
        this.permission = Objects.requireNonNull(permission);
        this.versions = Objects.requireNonNull(versions);
        var scope = permission.scope();
        this.buckets = List.copyOf(buckets);
        if (directory.scope().product() != Product.UPSTOX_GLOBAL_MASTER
                || !scope.account().equals(directory.scope().account())
                || !directory.scope().instruments().containsAll(scope.instruments())
                || scope.product() == Product.UPSTOX_GLOBAL_MASTER || selected.isEmpty() || selected.size() > 64
                || buckets.size() > 256 || scope.product().historical() == buckets.isEmpty()) {
            throw new IllegalArgumentException("Inconsistent market plan");
        }
        var inputs = new HashMap<String, Subscription>();
        var instruments = new HashMap<String, Instrument>();
        var sessions = new HashMap<String, GlobalSession>();
        for (var sub : selected) {
            var definition = sub.definition();
            if (inputs.put(definition.key(), sub) != null
                    || instruments.put(definition.instrument().id(), definition.boundInstrument()) != null) {
                throw new IllegalArgumentException("Duplicate instrument or key");
            }
            sub.calendar().sessions().forEach(s -> register(sessions, s));
        }
        subscriptions = Map.copyOf(inputs);
        if (!scope.instruments().equals(subscriptions.keySet())) throw new IllegalArgumentException("Missing subscription");
        for (var bucket : buckets) {
            var sub = subscriptions.get(bucket.key());
            if (sub == null || (scope.product() == Product.UPSTOX_GLOBAL_INTRADAY) != (bucket.unit() == Unit.MINUTES)
                    || !validInterval(sub.calendar(), bucket)
                    || buckets.stream().anyMatch(b -> b != bucket && b.key().equals(bucket.key())
                        && b.start().toInstant().isBefore(bucket.end()) && b.end().isAfter(bucket.start().toInstant()))) {
                throw new IllegalArgumentException("Unknown, overlapping or incomplete bucket");
            }
            register(sessions, bucket.session());
        }
        if (buckets.stream().distinct().count() != buckets.size()) throw new IllegalArgumentException("Duplicate bucket");
        mapper = new GlobalMarketOfflineMapper(scope.dataset(), instruments, sessions);
    }

    private static void register(Map<String, GlobalSession> sessions, GlobalSession session) {
        if (!sessions.computeIfAbsent(session.id(), k -> session).equals(session)) {
            throw new IllegalArgumentException("Conflicting calendar identity");
        }
    }

    private static boolean validInterval(GlobalCalendar calendar, Bucket bucket) {
        var start = bucket.start().toInstant();
        var session = bucket.session();
        if (bucket.unit() == Unit.MINUTES) {
            return calendar.sessions().contains(session) && calendar.uninterrupted(start, bucket.end());
        }
        // A daily/weekly/monthly aggregate requires the complete dated roster including closed days.
        var date = session.sessionDate();
        var lower = switch (bucket.unit()) {
            case WEEKS -> date.with(java.time.DayOfWeek.MONDAY);
            case MONTHS -> date.withDayOfMonth(1);
            default -> date;
        };
        var upper = switch (bucket.unit()) {
            case WEEKS -> lower.plusWeeks(1);
            case MONTHS -> lower.plusMonths(1);
            default -> lower.plusDays(1);
        };
        var days = calendar.sessions().stream().filter(s -> !s.sessionDate().isBefore(lower)
                && s.sessionDate().isBefore(upper)).toList();
        var spans = days.stream().flatMap(s -> s.window().stream()).toList();
        return days.stream().map(GlobalSession::sessionDate).distinct().count() == upper.toEpochDay() - lower.toEpochDay()
                && days.stream().allMatch(s -> s.venue().equals(session.venue()) && s.zone().equals(session.zone())
                        && s.calendarVersion().equals(session.calendarVersion()))
                && spans.stream().map(TemporalEvidence.Window::from).min(Instant::compareTo).filter(start::equals).isPresent()
                && spans.stream().map(TemporalEvidence.Window::until).max(Instant::compareTo).filter(bucket.end()::equals).isPresent()
                && calendar.suspensions().stream().noneMatch(s -> s.from().isBefore(bucket.end()) && s.until().isAfter(start));
    }

    GlobalMarketOfflineMapper mapper() { return mapper; }

    public ProviderAcquisition.Plan plan(ProviderRequest request) {
        var scope = permission.scope();
        if (request.product() != scope.product()) throw new IllegalArgumentException("Wrong route");
        return new ProviderAcquisition.Plan(scope.dataset().id(), request, scope.account().environment(), Optional.of(this));
    }

    public OperationalIngestion.MarketLane lane(JournalRequest.Policy base, Optional<JournalRequest.Checkpoint> bootstrap) {
        if (!base.dataset().equals(permission.scope().dataset()) || base.guard().isPresent()) {
            throw new IllegalArgumentException("Cannot replace journal authority");
        }
        // The public age boundary must never outlast the strictest subscription in the lane.
        var policies = new java.util.EnumMap<Observation.Role, com.zerored.gmie.evidence.Eligibility.RolePolicy>(Observation.Role.class);
        policies.putAll(base.temporalPolicies());
        for (var role : List.of(Observation.Role.CURRENT_MARKET, Observation.Role.OVERNIGHT)) {
            policies.computeIfPresent(role, (key, old) -> {
                var limit = subscriptions.values().stream().map(key == Observation.Role.CURRENT_MARKET
                        ? Subscription::fresh : Subscription::overnight).min(Duration::compareTo).orElseThrow();
                if (limit.isZero()) return null;
                if (old.maximumObservationAge().filter(age -> age.compareTo(limit) <= 0).isPresent()) return old;
                return new com.zerored.gmie.evidence.Eligibility.RolePolicy(old.maximumClockWidth(), Optional.of(limit));
            });
        }
        var policy = new JournalRequest.Policy(base.dataset(), base.category(), base.rights(), policies, Optional.of(this));
        return new OperationalIngestion.MarketLane(policy, new IngestionMarket(mapper, List.of(), List.of(), Optional.of(this)), bootstrap);
    }

    boolean matches(ProviderQualification bound, JournalRequest.Policy policy) {
        return bound == permission && permission.scope().dataset().equals(policy.dataset())
                && policy.guard().orElse(null) == this;
    }

    boolean completeScope(List<String> keys) {
        return !permission.scope().product().historical() && Set.copyOf(keys).equals(subscriptions.keySet());
    }

    private List<Bucket> expected(ProviderRequest request) {
        return buckets.stream().filter(b -> request.keys().contains(b.key())
                && request.historyUnit().filter(b.unit()::equals).isPresent()
                && !b.start().toLocalDate().isBefore(request.from().orElseThrow())
                && !b.start().toLocalDate().isAfter(request.through().orElseThrow())).toList();
    }

    boolean matchesResponse(ProviderRequest request, List<ProviderPayloads.Item> items) {
        if (!request.product().historical()) return true;
        var required = expected(request);
        return required.size() == items.size() && required.stream().allMatch(b -> items.stream()
                .anyMatch(item -> item instanceof ProviderPayloads.Candle row && row.instrument().equals(b.key())
                        && row.start().equals(b.start())));
    }

    private Optional<GlobalMaster.Dated> master() {
        try {
            return Optional.ofNullable(versions.get());
        } catch (RuntimeException unavailable) {
            return Optional.empty();
        }
    }

    boolean approved(ProviderQualification product, ProviderQualification master, ProviderRequest request,
                     ProviderAcquisition.RoutePolicy settings, Instant now) {
        if (product != permission || directory != master || !directory.permits(Use.READ, now)
                || request.keys().size() > settings.maxItems()) return false;
        var history = master().orElse(null);
        if (history == null) return false;
        for (var key : request.keys()) {
            var sub = subscriptions.get(key);
            if (sub == null || sub.calendar().knownAt().isAfter(now)) return false;
            if (request.product().historical()) {
                var wanted = expected(request);
                if (wanted.isEmpty() || wanted.size() > settings.maxItems()
                        || wanted.stream().anyMatch(b -> b.finalized().isAfter(now)
                        || history.bind(sub.definition(), b.start().toInstant(), b.end(), now).isEmpty())) return false;
            } else {
                if (history.bind(sub.definition(), now, now, now).isEmpty()) return false;
                var entry = history.at(now, now).orElseThrow().master().entries().get(key);
                if (settings.pollInterval() != null && settings.pollInterval().compareTo(entry.refresh()) < 0) return false;
            }
        }
        return true;
    }

    @Override public boolean mayStore(Instant now, Duration retention) {
        return directory.permits(Use.READ, now) && permission.storageAllowed(now, retention)
                && permission.permits(Use.NORMALIZE, now) && master().filter(history ->
                permission.scope().product().historical()
                ? buckets.stream().allMatch(b -> history.bind(subscriptions.get(b.key()).definition(),
                    b.start().toInstant(), b.end(), now).isPresent())
                : subscriptions.values().stream().allMatch(s -> history.bind(s.definition(), now, now, now).isPresent())).isPresent();
    }

    @Override public boolean mayRead(Instant now) {
        return permission.permits(Use.READ, now) && permission.permits(Use.DERIVE, now)
                && directory.permits(Use.READ, now);
    }

    @Override public Optional<Instant> releaseUntil(String recipient, Instant now) {
        if (!permission.scope().account().recipient().equals(recipient) || !mayRead(now)
                || !permission.permits(Use.RELEASE, now)) return Optional.empty();
        return Optional.of(directory.expires().isBefore(permission.expires()) ? directory.expires() : permission.expires());
    }

    /** Persist the scope as a qualification reference, independently of the native economic identity. */
    private String proof(Subscription sub) {
        var scope = permission.scope();
        var account = scope.account();
        return com.zerored.gmie.evidence.ObservationIdentity.versionedSourceKey("source-grant-v1",
                account.installation(), account.account(), account.group(), account.recipient(), account.geography(),
                account.environment().name(), scope.dataset().id().name(), scope.product().name(),
                scope.permissionEdition(), directory.scope().dataset().id().name(), directory.scope().permissionEdition(),
                sub.definition().masterDigest(), sub.definition().boundInstrument().identityEvidence());
    }

    private Optional<Subscription> source(Observation fact) {
        var stamp = fact.temporal().clocks().get(TemporalEvidence.Field.QUALIFICATION);
        if (stamp == null || !(fact.value().orElse(null) instanceof Observation.MarketValue price)) return Optional.empty();
        return subscriptions.values().stream().filter(s -> s.definition().instrument().id().equals(price.instrument())
                && proof(s).equals(stamp.evidenceReference())).findFirst();
    }

    @Override public boolean matchesProof(Observation fact) {
        return source(fact).isPresent();
    }

    @Override public boolean mayProject(Observation fact, Observation.Role role, Instant decision) {
        var sub = source(fact).orElse(null);
        var history = master().orElse(null);
        if (sub == null || history == null || !mayRead(decision) || sub.calendar().knownAt().isAfter(decision)) return false;
        var observed = fact.temporal().clocks().get(TemporalEvidence.Field.PROVIDER_OBSERVATION)
                .bounds().orElseThrow().latest();
        var instrument = sub.definition().boundInstrument();
        if (permission.scope().product().historical()) {
            return role == Observation.Role.HISTORICAL_RESEARCH && buckets.stream().anyMatch(b ->
                    b.key().equals(sub.definition().key()) && b.end().equals(observed) && !b.finalized().isAfter(decision)
                    && history.bind(sub.definition(), b.start().toInstant(), observed, decision).isPresent()
                    && new GlobalMarketOfflineMapper.NativeBinding(instrument, b.session(), Category.COMPLETED_CANDLE_CLOSE,
                        b.event(), Optional.of(new GlobalMarketOfflineMapper.Candle(b.start().toInstant(), b.end()))).matches(fact));
        }
        var session = sub.calendar().active(observed);
        if (session.isEmpty() || history.bind(sub.definition(), observed, observed, decision).isEmpty()
                || !new GlobalMarketOfflineMapper.NativeBinding(instrument, session.get(), Category.QUOTE,
                    "quote-" + observed.toEpochMilli(), Optional.empty()).matches(fact)) return false;
        if (role == Observation.Role.HISTORICAL_RESEARCH) return true;
        if (history.bind(sub.definition(), decision, decision, decision).isEmpty()) return false;
        var quality = sub.quality(observed, decision);
        return role == Observation.Role.CURRENT_MARKET && quality == Quality.CURRENT
                || role == Observation.Role.OVERNIGHT && quality == Quality.OVERNIGHT_CONTEXT;
    }

    IngestionMarket.Outcome map(ProviderRequest request, ProviderPayloads.Item payload, Instant now) {
        var history = master().orElse(null);
        if (history == null || !directory.permits(Use.READ, now)
                || !permission.permits(Use.NORMALIZE, now)) return withheld(State.UNAUTHORIZED);
        if (request.product() != permission.scope().product()
                || payload instanceof ProviderPayloads.Quote quote && (request.product().historical()
                    || !request.keys().contains(quote.instrument()))
                || payload instanceof ProviderPayloads.Candle bar && (!request.product().historical()
                    || !request.keys().contains(bar.instrument()))) return withheld(State.MISSING_AUTHORITY);
        var dataset = permission.scope().dataset().id();
        if (payload instanceof ProviderPayloads.Quote q) {
            var sub = subscriptions.get(q.instrument());
            if (q.lastTrade().isEmpty() || q.generated().isEmpty()) return withheld(State.MISSING_CLOCK);
            var at = q.lastTrade().orElseThrow();
            if (sub == null || !sub.accepts(q.value()) || history.bind(sub.definition(), at, at, now).isEmpty()
                    || history.bind(sub.definition(), now, now, now).isEmpty()) return withheld(State.MISSING_AUTHORITY);
            var row = history.at(at, now).orElseThrow().master().entries().get(q.instrument());
            if (q.symbol().filter(row.tradingSymbol()::equals).isEmpty()) return withheld(State.MISSING_AUTHORITY);
            var quality = sub.quality(at, now);
            if (quality != Quality.CURRENT && quality != Quality.OVERNIGHT_CONTEXT) return withheld(State.WITHHELD);
            var binding = new FixtureQuoteNormalization.Binding(q.instrument(), sub.definition().boundInstrument(),
                    sub.calendar().active(at).orElseThrow(), quality == Quality.CURRENT
                    ? GlobalMarketOfflineMapper.Use.CURRENT : GlobalMarketOfflineMapper.Use.OVERNIGHT);
            return IngestionMarket.outcome(FixtureQuoteNormalization.map(dataset, mapper, binding, q, at, now, proof(sub)));
        }
        if (!(payload instanceof ProviderPayloads.Candle c)) return withheld(State.UNSUPPORTED);
        var sub = subscriptions.get(c.instrument());
        var proof = expected(request).stream().filter(b -> b.start().equals(c.start())).findFirst().orElse(null);
        if (proof == null || sub == null || !sub.accepts(c.low()) || proof.finalized().isAfter(c.received())
                || history.bind(sub.definition(), c.start().toInstant(), proof.end(), now).isEmpty()) {
            return withheld(State.MISSING_AUTHORITY);
        }
        var instrument = sub.definition().boundInstrument();
        var session = proof.session();
        var receipt = stamp(c.received(), "bar-receipt");
        var clocks = new GlobalMarketClocks(Optional.of(stamp(proof.end(), session.id())),
                proof.revision().map(at -> stamp(at, "bar-revision")), Optional.empty(), Optional.empty(),
                receipt, receipt, stamp(now, proof(sub)));
        var role = session.window().orElseThrow().contains(now)
                ? GlobalMarketOfflineMapper.Use.CURRENT : GlobalMarketOfflineMapper.Use.OVERNIGHT;
        return IngestionMarket.outcome(mapper.map(new Sample(dataset, GlobalMarketOfflineMapper.SCHEMA,
                instrument.id(), instrument.basis(), instrument.unit(), instrument.currency(), Category.COMPLETED_CANDLE_CLOSE,
                role, proof.event(), proof.edition(), Optional.of(c.close()), Observation.Coverage.OBSERVED, session.id(),
                session.sessionDate(), Optional.of(new GlobalMarketOfflineMapper.Candle(c.start().toInstant(), proof.end())),
                Optional.empty(), clocks)));
    }

    private static Stamp stamp(Instant at, String label) {
        return Stamp.exact(at, TemporalEvidence.Origin.SYNTHETIC, label);
    }

    /** A pointer to re-read. Values, role and availability cannot be asserted by callers. */
    public record Reference(OperationalIngestion.MarketLane lane, OperationalIngestion.Item item) { }

    public record Reading(Quality quality, Optional<Observation> observation) {
        static Reading missing(Quality quality) { return new Reading(quality, Optional.empty()); }
    }

    private Subscription subscription(Instrument instrument) {
        return subscriptions.values().stream().filter(s -> s.definition().boundInstrument().equals(instrument))
                .findFirst().orElseThrow();
    }

    public Reading read(FixtureJournal journal, Reference reference, TemporalEvidence.Cut cut) {
        var item = reference.item();
        var policy = reference.lane().retention();
        if (reference.lane().mapping().route().orElse(null) != this || !matches(permission, policy)
                || item.market().isEmpty() || item.edition().isEmpty()) return Reading.missing(Quality.UNAVAILABLE);
        var binding = item.market().get();
        var decision = cut.decisionAt();
        var sub = subscriptions.values().stream().filter(s -> s.definition().boundInstrument().equals(binding.instrument()))
                .findFirst().orElse(null);
        if (sub == null || sub.calendar().knownAt().isAfter(decision)
                || !permission.scope().dataset().id().equals(item.edition().get().scope().dataset())) {
            return Reading.missing(Quality.UNVERIFIED);
        }
        var view = journal.asOf(policy, new JournalRequest.AsOf(item.edition().get().logicalId(), cut),
                Observation.Role.HISTORICAL_RESEARCH);
        if (view.status() == FixtureJournal.QueryStatus.UNAUTHORIZED) {
            return Reading.missing(Quality.UNAUTHORIZED);
        }
        var fact = view.observation().filter(binding::matches).orElse(null);
        if (fact == null) return Reading.missing(Quality.UNAVAILABLE);
        var observed = fact.temporal().clocks().get(TemporalEvidence.Field.PROVIDER_OBSERVATION)
                .bounds().orElseThrow().latest();
        var start = binding.candle().map(GlobalMarketOfflineMapper.Candle::start).orElse(observed);
        if (master().flatMap(m -> m.bind(sub.definition(), start, observed, decision)).isEmpty()) {
            return Reading.missing(Quality.UNVERIFIED);
        }
        if (binding.category() == Category.COMPLETED_CANDLE_CLOSE) {
            // Completed bars are historical observations, never an attestation of an official fixing.
            return new Reading(Quality.COMPLETED_BAR, Optional.of(fact));
        }
        if (master().flatMap(m -> m.bind(sub.definition(), decision, decision, decision)).isEmpty()) {
            return Reading.missing(Quality.UNVERIFIED);
        }
        var status = sub.quality(observed, decision);
        if (status != Quality.CURRENT && status != Quality.OVERNIGHT_CONTEXT) return Reading.missing(status);
        var role = status == Quality.CURRENT ? Observation.Role.CURRENT_MARKET : Observation.Role.OVERNIGHT;
        var qualified = journal.asOf(policy, new JournalRequest.AsOf(item.edition().get().logicalId(), cut), role)
                .observation().filter(binding::matches).filter(o -> o.claim().equals(fact.claim()));
        return qualified.isPresent() ? new Reading(status, qualified) : Reading.missing(Quality.UNAVAILABLE);
    }

    /** Compare the prior session's independently completed close with this session's quote.
     * For an opening gap the observation must be at the exact authorized opening. */
    public Optional<GlobalPriceChange.Result> change(
            FixtureJournal journal, Reference previous, Reference current,
            TemporalEvidence.Cut cut, boolean openingGap) {
        var prior = previous.lane().mapping().route().orElse(null);
        if (prior == null || !prior.permission.scope().account().equals(permission.scope().account())) return Optional.empty();
        return journal.withReadSnapshot(() -> {
            var a = prior.read(journal, previous, cut);
            var b = read(journal, current, cut);
            if (a.quality() != Quality.COMPLETED_BAR || b.quality() != Quality.CURRENT) return Optional.empty();
            var before = previous.item().market().orElseThrow();
            var after = current.item().market().orElseThrow();
            var sub = subscription(after.instrument());
            var instant = b.observation().orElseThrow().temporal().clocks().get(TemporalEvidence.Field.PROVIDER_OBSERVATION)
                    .bounds().orElseThrow().latest();
            if (prior.buckets.stream().noneMatch(bk -> bk.unit() == Unit.DAYS && bk.session().equals(before.session())
                        && bk.event().equals(before.sourceEvent()) && bk.key().equals(sub.definition().key()))
                    || !sub.calendar().consecutive(before.session(), after.session())
                    || !before.candle().orElseThrow().end().equals(before.session().window().orElseThrow().until())
                    || openingGap && !instant.equals(after.session().window().orElseThrow().from())
                    || !permission.permits(Use.DERIVE, cut.decisionAt())
                    || !prior.permission.permits(Use.DERIVE, cut.decisionAt())) return Optional.empty();
            var first = (Observation.MarketValue) a.observation().orElseThrow().value().orElseThrow();
            var second = (Observation.MarketValue) b.observation().orElseThrow().value().orElseThrow();
            return GlobalPriceChange.compare(before.instrument(), first.value(),
                    after.instrument(), second.value());
        });
    }
}

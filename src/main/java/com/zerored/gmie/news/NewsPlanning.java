package com.zerored.gmie.news;

import static com.zerored.gmie.evidence.ObservationIdentity.versionedSourceKey;
import static com.zerored.gmie.source.SourceCatalog.identifier;

import com.zerored.gmie.constituent.ConstituentAuthority;
import com.zerored.gmie.constituent.ConstituentAuthority.CompanyId;
import com.zerored.gmie.constituent.ConstituentAuthority.Taxon;
import com.zerored.gmie.constituent.ConstituentPlan;
import com.zerored.gmie.constituent.ConstituentPlan.AliasText;
import com.zerored.gmie.constituent.ConstituentPlan.Company;
import com.zerored.gmie.constituent.ConstituentPlan.EventSpan;
import com.zerored.gmie.constituent.ConstituentPlan.Mention;
import com.zerored.gmie.constituent.ConstituentPlan.MentionRole;
import com.zerored.gmie.constituent.ConstituentPlanner;
import com.zerored.gmie.news.FinancialTextInterpreter.Component;
import com.zerored.gmie.news.NewsEvidence.Geography;
import com.zerored.gmie.news.NewsEvidence.TextField;
import com.zerored.gmie.policy.Entitlement;
import com.zerored.gmie.policy.Entitlement.Operation;
import com.zerored.gmie.source.SourceCatalog.Dataset;
import com.zerored.gmie.source.SourceCatalog.DatasetId;
import com.zerored.gmie.temporal.TemporalEvidence.Cut;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/** Bounded synthetic query descriptions. These scopes cannot dispatch acquisition. */
public final class NewsPlanning {
    public enum ScopeKind { COMPANY, ALIAS, SECTOR, RELATIONSHIP }

    public sealed interface Target permits CompanyTarget, SectorTarget { String key(); }
    public record CompanyTarget(CompanyId company) implements Target {
        public CompanyTarget { Objects.requireNonNull(company); }
        @Override public String key() { return company.value(); }
    }
    public record SectorTarget(String taxonomy, String version, Taxon taxon) implements Target {
        public SectorTarget {
            taxonomy = identifier(taxonomy);
            version = identifier(version);
            Objects.requireNonNull(taxon);
        }
        @Override public String key() {
            return versionedSourceKey("news-sector-v1", taxonomy, version, taxon.sector(), taxon.subsector().orElse(""));
        }
        String label() { return taxon.subsector().orElse(taxon.sector()); }
    }

    public sealed interface Watch permits CompanyWatch, SectorWatch, RelationshipWatch {
        ScopeKind kind();
        Target target();
        String key();
    }

    public record CompanyWatch(CompanyTarget target, Optional<String> alias) implements Watch {
        public CompanyWatch {
            Objects.requireNonNull(target);
            alias = alias.map(NewsPlanning::normalizedAlias);
        }
        @Override public ScopeKind kind() { return alias.isPresent() ? ScopeKind.ALIAS : ScopeKind.COMPANY; }
        @Override public String key() { return versionedSourceKey("news-watch-v1", kind().name(), target.key(), alias.orElse("")); }
    }

    public record SectorWatch(SectorTarget target, CompanyId membershipWitness) implements Watch {
        public SectorWatch {
            Objects.requireNonNull(target);
            Objects.requireNonNull(membershipWitness);
        }
        @Override public ScopeKind kind() { return ScopeKind.SECTOR; }
        @Override public String key() { return versionedSourceKey("news-watch-v1", kind().name(), target.key(), membershipWitness.value()); }
    }

    public record RelationshipWatch(String actorAlias, CompanyTarget target) implements Watch {
        public RelationshipWatch {
            actorAlias = normalizedAlias(actorAlias);
            Objects.requireNonNull(target);
        }
        @Override public ScopeKind kind() { return ScopeKind.RELATIONSHIP; }
        @Override public String key() { return versionedSourceKey("news-watch-v1", kind().name(), target.key(), actorAlias); }
    }

    public record OfficialScope(String publisher, Target subject, Component component) {
        public OfficialScope {
            publisher = identifier(publisher);
            Objects.requireNonNull(subject);
            Objects.requireNonNull(component);
        }
    }

    public record RoutePolicy(Dataset dataset, String version, Set<ScopeKind> scopes, Set<Geography> geographies,
            Set<String> languages, Set<TextField> fields, int maximumQueries, int maximumStories,
            Duration monitoringInterval, Duration maximumPublicationAge, Set<String> eventIssuers, Set<OfficialScope> official) {
        public RoutePolicy {
            version = identifier(version);
            scopes = Set.copyOf(scopes);
            geographies = Set.copyOf(geographies);
            languages = Set.copyOf(languages);
            fields = Set.copyOf(fields);
            eventIssuers = Set.copyOf(eventIssuers);
            official = Set.copyOf(official);
            languages.forEach(com.zerored.gmie.source.SourceCatalog::identifier);
            eventIssuers.forEach(com.zerored.gmie.source.SourceCatalog::identifier);
            if (!NewsEvidence.news(dataset) || scopes.isEmpty() || geographies.isEmpty() || languages.isEmpty()
                    || languages.size() > 16 || fields.isEmpty() || maximumQueries < 1 || maximumQueries > 64
                    || maximumStories < 1 || maximumStories > 128 || !positiveBounded(monitoringInterval)
                    || !positiveBounded(maximumPublicationAge) || eventIssuers.size() > 64 || official.size() > 128) {
                throw new IllegalArgumentException("Invalid synthetic news route policy");
            }
        }

        private static boolean positiveBounded(Duration value) {
            return value != null && !value.isZero() && !value.isNegative() && value.compareTo(Duration.ofDays(30)) <= 0;
        }
    }

    public record Scope(DatasetId dataset, Geography geography, Watch watch) {
        public Scope {
            Objects.requireNonNull(dataset);
            Objects.requireNonNull(geography);
            Objects.requireNonNull(watch);
        }
        String key() {
            return versionedSourceKey("news-query-scope-v1", dataset.provider().name(), dataset.name(), geography.name(), watch.key());
        }
    }

    public record Query(Scope scope, String policyVersion, Set<String> languages, Set<TextField> fields,
            int maximumStories, Duration monitorInterval, Duration publicationAge, ConstituentPlan.Result authority) {
        public Query {
            languages = Set.copyOf(languages);
            fields = Set.copyOf(fields);
        }
    }
    public record Plan(List<Query> queries, List<Scope> withheld) {
        public Plan {
            queries = List.copyOf(queries);
            withheld = List.copyOf(withheld);
        }
    }

    private final ConstituentPlanner planner;
    private final List<RoutePolicy> routes;
    private final Entitlement rights;

    public NewsPlanning(ConstituentPlanner planner, List<RoutePolicy> routes, Entitlement rights) {
        this.planner = Objects.requireNonNull(planner);
        this.rights = Objects.requireNonNull(rights);
        this.routes = List.copyOf(routes);
        if (routes.size() > 8 || routes.stream().map(route -> route.dataset().id()).distinct().count() != routes.size()) {
            throw new IllegalArgumentException("Duplicate or excessive synthetic news routes");
        }
    }

    public Plan plan(Cut cut, List<Watch> watches) {
        if (watches.size() > 32) throw new IllegalArgumentException("Too many requested news scopes");
        var queries = new ArrayList<Query>();
        var withheld = new ArrayList<Scope>();
        var now = new EventSpan(cut.decisionAt(), cut.decisionAt());
        for (var route : routes) {
            int count = 0;
            for (var watch : watches.stream().distinct().toList()) {
                var proof = authority(watch, querySubject(watch), cut, now);
                for (var geography : route.geographies().stream().sorted().toList()) {
                    var scope = new Scope(route.dataset().id(), geography, watch);
                    if (count >= route.maximumQueries() || !route.scopes().contains(watch.kind()) || proof.isEmpty()
                            || !canAcquire(route, cut)) {
                        withheld.add(scope);
                    } else {
                        queries.add(new Query(scope, route.version(), route.languages(), route.fields(), route.maximumStories(),
                                route.monitoringInterval(), route.maximumPublicationAge(), proof.orElseThrow()));
                        count++;
                    }
                }
            }
        }
        return new Plan(queries, withheld);
    }

    Optional<ConstituentPlan.Result> authority(Watch watch, Optional<String> rawSubject, Cut cut, EventSpan span) {
        return authorize(watch, rawSubject, cut, span).filter(proof -> supported(watch, proof));
    }

    Optional<ConstituentPlan.Result> authorize(Watch watch, Optional<String> rawSubject, Cut cut, EventSpan span) {
        if (span.through().isAfter(cut.decisionAt())) return Optional.empty();
        if (watch instanceof SectorWatch sector) {
            if (rawSubject.isPresent() && !sameLabel(rawSubject.orElseThrow(), sector.target().label())) return Optional.empty();
            return Optional.of(plan(cut, span, direct(new Company(sector.membershipWitness()))));
        }
        var subject = rawSubject.flatMap(NewsPlanning::exactAlias);
        if (rawSubject.isPresent() && subject.isEmpty()) return Optional.empty();
        if (watch instanceof RelationshipWatch relationship) {
            if (subject.isEmpty() || !subject.orElseThrow().text().equals(relationship.actorAlias())) return Optional.empty();
            return Optional.of(plan(cut, span, new Mention(subject.orElseThrow(), MentionRole.CONTEXTUAL_ACTOR,
                    Optional.of(relationship.target().company()))));
        }
        var company = (CompanyWatch) watch;
        var selector = subject.<ConstituentPlan.Selector>map(value -> value).orElseGet(() -> new Company(company.target().company()));
        return Optional.of(plan(cut, span, direct(selector)));
    }

    static boolean supported(Watch watch, ConstituentPlan.Result result) {
        return switch (watch) {
            case CompanyWatch company -> result.independentTargets().contains(company.target().company());
            case RelationshipWatch relationship -> result.contextualAssociations().stream()
                    .anyMatch(association -> association.affected().equals(relationship.target().company()));
            case SectorWatch sector -> result.independentTargets().contains(sector.membershipWitness())
                    && result.decisions().getFirst().sectors().state() == ConstituentPlan.State.QUALIFIED
                    && result.decisions().getFirst().sectors().assignments().stream().map(ConstituentPlan.Verified::definition)
                        .anyMatch(assignment -> assignment.taxonomy().equals(sector.target().taxonomy())
                                && assignment.version().equals(sector.target().version())
                                && assignment.taxon().equals(sector.target().taxon()));
        };
    }

    static Optional<String> querySubject(Watch watch) {
        return switch (watch) {
            case CompanyWatch company -> company.alias();
            case RelationshipWatch relationship -> Optional.of(relationship.actorAlias());
            case SectorWatch sector -> Optional.of(sector.target().label());
        };
    }

    private static boolean sameLabel(String first, String second) {
        return exactAlias(first).filter(label -> exactAlias(second).filter(label::equals).isPresent()).isPresent();
    }

    private static String normalizedAlias(String source) {
        return new AliasText(source, Optional.empty(), Optional.empty()).text();
    }

    private static Optional<AliasText> exactAlias(String source) {
        try {
            return Optional.of(new AliasText(source, Optional.empty(), Optional.empty()));
        } catch (IllegalArgumentException invalid) {
            return Optional.empty();
        }
    }

    private ConstituentPlan.Result plan(Cut cut, EventSpan span, Mention mention) {
        return planner.plan(new ConstituentPlan.Request(ConstituentAuthority.INDEX, cut, span, List.of(mention)));
    }

    private static Mention direct(ConstituentPlan.Selector selector) {
        return new Mention(selector, MentionRole.DIRECT_SUBJECT, Optional.empty());
    }

    private boolean canAcquire(RoutePolicy route, Cut cut) {
        return NewsEvidence.permits(route.dataset(), rights, cut, Operation.AUTO_ACQUIRE, "news-metadata")
                && route.fields().stream().allMatch(field ->
                        NewsEvidence.permits(route.dataset(), rights, cut, Operation.AUTO_ACQUIRE, NewsEvidence.artifact(field)));
    }
}

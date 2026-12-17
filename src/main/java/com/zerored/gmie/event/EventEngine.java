package com.zerored.gmie.event;

import com.zerored.gmie.config.GmieProperties;
import com.zerored.gmie.evidence.Observation;
import com.zerored.gmie.evidence.Observation.RevisionRef;
import com.zerored.gmie.evidence.ObservationIdentity;
import com.zerored.gmie.event.EventEvidence.Pointer;
import com.zerored.gmie.event.EventEvidence.Read;
import com.zerored.gmie.event.EventEvidence.Status;
import com.zerored.gmie.event.EventModel.*;
import com.zerored.gmie.event.EventTaxonomy.Family;
import com.zerored.gmie.event.EventTaxonomy.Field;
import com.zerored.gmie.event.EventTaxonomy.Kind;
import com.zerored.gmie.event.EventTaxonomy.Stage;
import com.zerored.gmie.source.SourceCatalog.Category;
import com.zerored.gmie.temporal.TemporalEvidence;
import com.zerored.gmie.temporal.TemporalEvidence.Bounds;
import com.zerored.gmie.temporal.TemporalEvidence.Cut;
import com.zerored.gmie.temporal.TemporalEvidence.Stamp;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.stream.Collectors;

/** Deterministic interpretation of bounded, rereadable synthetic evidence. No persistent graph or publication path. */
public final class EventEngine {
    private static final Comparator<Pointer> INPUT_ORDER = Comparator
            .comparing((Pointer p) -> p.revision().revisionId().key())
            .thenComparing(p -> p.category().name())
            .thenComparing(p -> p.role().map(Enum::name).orElse(""));

    private record ReadKey(Pointer pointer, Cut cut) { }
    private record Located(String id, Contributor contributor) { }
    private record Slot(Field field, String name, Stage stage, Optional<Measurement> measurement) { }
    private record ExposureView(Exposure exposure, List<RevisionRef> refs) { }
    private record Slice(Map<String, List<Contributor>> groups, Map<RevisionRef, Located> editions,
            List<Edge> links, List<EvidenceGap> gaps) { }

    private final GmieProperties settings;
    private final Policy policy;
    private final Map<EventEvidence.Key, EventEvidence> sources;

    public EventEngine(GmieProperties settings, Policy policy, List<EventEvidence> sources) {
        this.settings = Objects.requireNonNull(settings);
        this.policy = Objects.requireNonNull(policy);
        if (settings.underlying() != GmieProperties.Underlying.NIFTY || !Set.of().equals(settings.enabledProviders())
                || settings.forecastMinutes() == null || settings.forecastMinutes().isEmpty()
                || !settings.isForecastConfigurationValid() || settings.researchWindows() == null || sources.size() > 128) {
            throw new IllegalArgumentException("Event engine requires validated synthetic NIFTY configuration");
        }
        this.sources = sources.stream().collect(Collectors.toUnmodifiableMap(EventEvidence::key, Function.identity()));
    }

    public Assessment evaluate(Request request) {
        boolean horizonAllowed = switch (request.horizon()) {
            case Forecast forecast -> settings.forecastMinutes().contains(forecast.minutes());
            case Research research -> settings.researchWindows().contains(research.window());
        };
        if (!horizonAllowed || request.inputs().size() > policy.maximumInputs()) {
            throw new IllegalArgumentException("Unconfigured horizon or event inputs exceed policy bounds");
        }
        var reads = new LinkedHashMap<ReadKey, Read>();
        var inputs = request.inputs().stream().sorted(INPUT_ORDER).toList();
        var before = request.comparison().map(cut -> slice(inputs, cut, reads));
        var current = slice(inputs, request.cut(), reads);
        var edges = new LinkedHashSet<>(current.links());
        addCrossEventLinks(current, request.cut(), edges);
        var events = new ArrayList<Event>();
        for (var group : current.groups().entrySet()) {
            var contributors = group.getValue();
            var prior = before.map(previous -> previous.groups().getOrDefault(group.getKey(), List.of())).orElse(List.of());
            var components = components(contributors);
            classifyRelationships(contributors, edges);
            events.add(event(group.getKey(), components, contributors, prior, request.cut(), reads, edges));
        }
        // Check every contributing and compared view again before handing the ephemeral result to the caller.
        var changed = reads.entrySet().stream().filter(entry -> entry.getValue().observation().isPresent()
                && !entry.getValue().equals(read(entry.getKey()))).map(entry ->
                        new EvidenceGap(entry.getKey().pointer(), Status.UNRESOLVED)).distinct().toList();
        if (!changed.isEmpty()) {
            return assessment(request, List.of(), List.of(), changed);
        }
        return assessment(request, events, List.copyOf(edges), current.gaps());
    }

    private Assessment assessment(Request request, List<Event> events, List<Edge> edges, List<EvidenceGap> gaps) {
        return new Assessment(EventTaxonomy.VERSION, policy.version(), request.cut(), request.horizon(),
                List.copyOf(events), edges, gaps);
    }

    private Read read(ReadKey key) {
        var source = sources.get(key.pointer().key());
        return source == null ? Read.blocked(Status.MISSING) : source.read(key.pointer(), key.cut());
    }

    private Slice slice(List<Pointer> inputs, Cut cut, Map<ReadKey, Read> reads) {
        var editions = new LinkedHashMap<RevisionRef, Located>();
        var groups = new TreeMap<String, List<Contributor>>();
        var edges = new ArrayList<Edge>();
        var gaps = new ArrayList<EvidenceGap>();
        var deliveries = new LinkedHashMap<RevisionRef, Pointer>();
        for (var pointer : inputs) {
            var key = new ReadKey(pointer, cut);
            var resolved = reads.computeIfAbsent(key, this::read);
            if (resolved.observation().isEmpty()) {
                gaps.add(new EvidenceGap(pointer, resolved.status()));
                continue;
            }
            var evidence = resolved.observation().orElseThrow();
            var definition = policy.definitions().get(pointer.revision());
            if (definition == null || !compatible(definition, evidence)) {
                gaps.add(new EvidenceGap(pointer, Status.INCOMPATIBLE));
                continue;
            }
            var earlier = deliveries.putIfAbsent(pointer.revision(), pointer);
            if (earlier != null) {
                var relation = earlier.role().equals(pointer.role()) ? Relation.EXACT_REDELIVERY : Relation.SAME_NATIVE_CONTEXT;
                edges.add(edge(pointer.revision(), pointer.revision(), relation));
                continue;
            }
            var proof = identity(evidence, cut);
            var contributor = new Contributor(evidence, evidence.sourceDocumentId(), definition,
                    authoritative(evidence, definition), proof.map(IdentityProof::reference), resolved.grants());
            var id = proof.map(proven -> eventId(proven.coordinates()))
                    .orElseGet(() -> ObservationIdentity.versionedSourceKey("event-native-v1",
                            pointer.revision().logicalId().key()));
            editions.put(pointer.revision(), new Located(id, contributor));
            groups.computeIfAbsent(id, ignored -> new ArrayList<>()).add(contributor);
        }
        return new Slice(groups, editions, List.copyOf(edges), List.copyOf(gaps));
    }

    private Optional<IdentityProof> identity(Observation evidence, Cut cut) {
        if (evidence.category() == Category.MARKET) {
            return Optional.empty();
        }
        var claim = evidence.claim();
        // Source eligibility already established the exact predecessor. Its approved release binding still applies.
        return Optional.ofNullable(policy.identities().get(claim.revision())).filter(proven -> known(proven.known(), cut))
                .or(() -> claim.predecessor().map(policy.identities()::get).filter(proven -> known(proven.known(), cut)));
    }

    private static String eventId(Coordinates value) {
        return ObservationIdentity.versionedSourceKey("event-v1", value.issuer(), value.jurisdiction(), value.subject(),
                value.kind().name(), value.release(), value.decisionScope(), value.referencePeriod().map(Object::toString).orElse(""));
    }

    private boolean authoritative(Observation evidence, Definition definition) {
        var coordinates = definition.coordinates();
        return policy.authorities().contains(new Authority(evidence.claim().revision().scope().dataset(), coordinates.issuer(),
                coordinates.jurisdiction(), coordinates.kind(), definition.field(), definition.measurement().map(Measurement::series)));
    }

    private boolean compatible(Definition definition, Observation evidence) {
        if (!definition.field().accepts(evidence.category())) {
            return false;
        }
        var predecessor = evidence.claim().predecessor();
        if (predecessor.isPresent()) {
            var previous = policy.definitions().get(predecessor.orElseThrow());
            if (previous == null || !previous.coordinates().equals(definition.coordinates()) || previous.field() != definition.field()
                    || !previous.component().equals(definition.component()) || !previous.measurement().equals(definition.measurement())) {
                return false;
            }
        }
        if (withdrawn(evidence)) {
            return true;
        }
        var measurement = definition.measurement();
        if (definition.coordinates().referencePeriod().isPresent() && measurement.isPresent()
                && !definition.coordinates().referencePeriod().equals(measurement.orElseThrow().period())) {
            return false;
        }
        if (definition.coordinates().kind() == Kind.CPI_RELEASE && definition.field() != Field.CALENDAR
                && measurement.filter(value -> value.baseYear().isPresent() && value.period().isPresent()
                        && value.geography().equals("all-india") && value.basis().equals("as-published")
                        && value.series().startsWith("cpi:general:all-india:")
                        && value.series().contains(":" + value.baseYear().orElseThrow() + ":")
                        && value.series().endsWith(definition.field() == Field.CPI_INDEX ? ":index" : ":yoy")
                        && value.unit() == (definition.field() == Field.CPI_INDEX
                                ? Observation.Unit.INDEX_POINTS : Observation.Unit.PERCENT)).isEmpty()) {
            return false;
        }
        return switch (evidence.value().orElseThrow()) {
            case Observation.EconomicValue value -> measurement.filter(m -> m.series().equals(value.series())
                    && m.unit() == value.unit() && m.period().equals(Optional.of(value.period()))).isPresent();
            case Observation.ReportValue value -> measurement.filter(m -> m.series().equals(value.series())
                    && m.unit() == value.unit() && m.period().equals(Optional.of(value.reportDate()))).isPresent();
            case Observation.MarketValue value -> measurement.filter(m -> m.period().isEmpty()
                    && m.series().equals(value.instrument()) && m.unit() == value.unit()).isPresent();
            case Observation.PublicationReference ignored -> measurement.isEmpty() && definition.clause().isPresent();
            case Observation.ScheduleReference ignored -> measurement.isEmpty()
                    && evidence.temporal().clocks().containsKey(TemporalEvidence.Field.SCHEDULED);
        };
    }

    private static boolean known(Stamp evidence, Cut cut) {
        return TemporalEvidence.check(TemporalEvidence.Field.FIRST_KNOWN, evidence, cut, Duration.ZERO).eligible();
    }

    private static Slot slot(Contributor fact) {
        var classification = fact.classification();
        return new Slot(classification.field(), classification.component(), classification.stage(), classification.measurement());
    }

    private static String content(Contributor fact) {
        if (withdrawn(fact.evidence())) {
            return "withdrawal";
        }
        return switch (fact.evidence().value().orElseThrow()) {
            case Observation.EconomicValue value -> value.value().stripTrailingZeros().toPlainString();
            case Observation.ReportValue value -> value.value().stripTrailingZeros().toPlainString();
            case Observation.MarketValue value -> value.basis() + ":" + value.value().stripTrailingZeros().toPlainString();
            case Observation.PublicationReference ignored -> fact.classification().clause().orElseThrow();
            case Observation.ScheduleReference ignored -> {
                var time = fact.evidence().temporal().clocks().get(TemporalEvidence.Field.SCHEDULED);
                yield time.precision() + ":" + time.bounds() + ":" + time.sourceDate() + ":" + time.sourceZone();
            }
        };
    }

    private static List<Component> components(List<Contributor> contributors) {
        var slots = contributors.stream().collect(Collectors.groupingBy(EventEngine::slot, LinkedHashMap::new, Collectors.toList()));
        var components = new ArrayList<Component>();
        for (var entry : slots.entrySet()) {
            var claims = entry.getValue();
            var eligible = claims.stream().filter(claim -> !withdrawn(claim.evidence())).toList();
            var authorities = claims.stream().filter(Contributor::authoritative).toList();
            var authorityValues = authorities.stream().map(EventEngine::content).distinct().count();
            var values = claims.stream().map(EventEngine::content).distinct().count();
            ComponentState state;
            Optional<Contributor> preferred = Optional.empty();
            if (eligible.isEmpty()) {
                state = ComponentState.WITHDRAWN;
            } else if (authorityValues > 1 || authorities.isEmpty() && values > 1) {
                state = ComponentState.CONFLICTED;
            } else {
                var selected = authorities.isEmpty() ? eligible.getFirst() : authorities.getFirst();
                state = values > 1 ? ComponentState.AUTHORITY_WITH_DISSENT : ComponentState.AGREED;
                if (!withdrawn(selected.evidence())) {
                    preferred = Optional.of(selected);
                } else {
                    state = ComponentState.WITHDRAWN;
                }
            }
            var slot = entry.getKey();
            components.add(new Component(slot.field(), slot.name(), slot.stage(), slot.measurement(), List.copyOf(claims), preferred, state));
        }
        return List.copyOf(components);
    }

    private static void classifyRelationships(List<Contributor> claims, Set<Edge> edges) {
        for (int i = 0; i < claims.size(); i++) {
            var current = claims.get(i);
            if (current.authoritative() && isCorrection(current)) {
                edges.add(edge(current.evidence().claim().predecessor().orElseThrow(), current.revision(),
                        Relation.AUTHORITATIVE_CORRECTION));
            }
            for (var other : claims.subList(i + 1, claims.size())) {
                Relation relation;
                if (slot(current).equals(slot(other))) {
                    relation = content(current).equals(content(other)) ? Relation.AGREES : Relation.CONTRADICTS;
                } else if (current.classification().field() == other.classification().field()
                        && current.classification().component().equals(other.classification().component())) {
                    relation = Relation.INCOMPARABLE;
                } else {
                    relation = Relation.ADDITIONAL_COMPONENT;
                }
                edges.add(edge(current.revision(), other.revision(), relation));
            }
        }
    }

    private void addCrossEventLinks(Slice slice, Cut cut, Set<Edge> edges) {
        var located = List.copyOf(slice.editions().values());
        for (int i = 0; i < located.size(); i++) {
            var left = located.get(i);
            for (var right : located.subList(i + 1, located.size())) {
                if (!left.id().equals(right.id()) && left.contributor().classification().coordinates()
                        .equals(right.contributor().classification().coordinates())) {
                    edges.add(edge(left.contributor().revision(), right.contributor().revision(), Relation.POSSIBLE_DUPLICATE));
                }
            }
        }
        for (var link : policy.links()) {
            var left = slice.editions().get(link.left());
            var right = slice.editions().get(link.right());
            if (left == null || right == null || !known(link.known(), cut)) {
                continue;
            }
            boolean sameComponent = left.id().equals(right.id()) && slot(left.contributor()).equals(slot(right.contributor()))
                    && content(left.contributor()).equals(content(right.contributor()));
            if (isCopy(link.relation()) || link.relation() == Relation.CORROBORATES) {
                if (!sameComponent || withdrawn(left.contributor().evidence()) || withdrawn(right.contributor().evidence())) {
                    continue;
                }
            }
            edges.add(new Edge(link.left(), link.right(), link.relation(), Optional.of(policy.version() + ":" + link.reference())));
        }
        // An explicit dependence defeats any claim of independent corroboration for that pair.
        var copies = edges.stream().filter(edge -> isCopy(edge.relation())).toList();
        edges.removeIf(edge -> edge.relation() == Relation.CORROBORATES
                && copies.stream().anyMatch(copy -> copy.left().equals(edge.left()) && copy.right().equals(edge.right())
                    || copy.left().equals(edge.right()) && copy.right().equals(edge.left())));
    }

    private Event event(String id, List<Component> components, List<Contributor> contributors, List<Contributor> prior,
            Cut cut, Map<ReadKey, Read> reads, Set<Edge> edges) {
        var coordinates = contributors.getFirst().classification().coordinates();
        var active = components.stream().flatMap(c -> c.preferred().stream()).toList();
        var lifecycle = lifecycle(components, contributors, active);
        var novelty = novelty(components, prior, lifecycle, edges);
        var exposure = exposure(coordinates, active, cut, reads);
        var supporting = components.stream().filter(component -> component.preferred().isPresent()).flatMap(component -> {
            var contents = content(component.preferred().orElseThrow());
            return component.claims().stream().filter(claim -> content(claim).equals(contents));
        }).toList();
        var relevance = relevance(contributors, supporting, lifecycle, novelty, exposure);
        var hypotheses = active.stream().filter(fact -> fact.classification().stage() != Stage.SCHEDULED)
                .flatMap(fact -> fact.classification().mechanisms().stream()
                        .map(mechanism -> new Hypothesis(mechanism.channel(), mechanism.rationale(), fact.revision())))
                .distinct().toList();
        var revision = revision(id, contributors);
        return new Event(id, revision, Optional.of(prior).filter(list -> !list.isEmpty()).map(list -> revision(id, list))
                .filter(previous -> !previous.equals(revision)), coordinates, lifecycle, components, relevance, hypotheses);
    }

    private String revision(String id, List<Contributor> contributors) {
        var fields = new ArrayList<String>();
        fields.add(id);
        fields.add(policy.version());
        fields.add(EventTaxonomy.VERSION);
        contributors.stream().map(fact -> fact.revision().revisionId().key()).distinct().sorted().forEach(fields::add);
        return ObservationIdentity.versionedSourceKey("event-revision-v1", fields.toArray(String[]::new));
    }

    private static Lifecycle lifecycle(List<Component> components, List<Contributor> claims, List<Contributor> active) {
        var stages = active.stream().map(fact -> fact.classification().stage()).collect(Collectors.toUnmodifiableSet());
        boolean actual = stages.stream().anyMatch(stage -> stage != Stage.SCHEDULED);
        var state = EvidenceState.QUALIFIED;
        if (components.stream().anyMatch(component -> component.state() == ComponentState.CONFLICTED)) {
            state = EvidenceState.CONFLICTED;
        } else if (!actual && components.stream().anyMatch(component -> component.state() == ComponentState.WITHDRAWN)) {
            state = claims.stream().anyMatch(fact -> fact.authoritative() && withdrawn(fact.evidence()))
                    ? EvidenceState.WITHDRAWN : EvidenceState.INSUFFICIENT;
        }
        var legal = active.stream().flatMap(fact -> fact.evidence().temporal().effective().stream())
                .collect(Collectors.toUnmodifiableSet());
        var ancestry = claims.stream().flatMap(fact -> fact.evidence().claim().predecessor().stream()).distinct().toList();
        return new Lifecycle(stages, state, stages.contains(Stage.SCHEDULED), actual, legal, ancestry);
    }

    private static Set<Novelty> novelty(List<Component> current, List<Contributor> prior, Lifecycle lifecycle, Set<Edge> edges) {
        var result = EnumSet.noneOf(Novelty.class);
        if (lifecycle.evidence() == EvidenceState.CONFLICTED) {
            result.add(Novelty.CONFLICT);
        }
        if (current.stream().anyMatch(component -> component.state() == ComponentState.WITHDRAWN)) {
            result.add(Novelty.WITHDRAWAL);
        }
        var then = components(prior);
        var seen = prior.stream().map(Contributor::revision).collect(Collectors.toSet());
        for (var component : current) {
            if (component.preferred().isEmpty()) {
                continue;
            }
            var chosen = component.preferred().orElseThrow();
            if (prior.isEmpty()) {
                result.add(isCorrection(chosen) ? Novelty.CORRECTION : Novelty.FIRST_IN_VIEW);
            } else if (then.stream().noneMatch(previous -> sameSubstance(previous, component))) {
                result.add(isCorrection(chosen) ? Novelty.CORRECTION : Novelty.ADDITIONAL_COMPONENT);
            } else {
                for (var additional : component.claims()) {
                    if (seen.contains(additional.revision())) {
                        continue;
                    }
                    if (isCorrection(additional) && !withdrawn(additional.evidence())) {
                        result.add(Novelty.CORRECTION);
                    } else if (edges.stream().anyMatch(edge -> edge.relation() == Relation.CORROBORATES
                            && linksPreviouslySeen(edge, additional.revision(), seen))) {
                        result.add(Novelty.SUPPORT_ADDED);
                    } else if (edges.stream().anyMatch(edge -> isCopy(edge.relation())
                            && linksPreviouslySeen(edge, additional.revision(), seen))) {
                        result.add(Novelty.REPEATED);
                    }
                }
            }
        }
        return result.isEmpty() ? Set.of(Novelty.UNCHANGED) : Set.copyOf(result);
    }

    private static boolean linksPreviouslySeen(Edge edge, RevisionRef revision, Set<RevisionRef> seen) {
        return edge.left().equals(revision) && seen.contains(edge.right())
                || edge.right().equals(revision) && seen.contains(edge.left());
    }

    private static boolean isCopy(Relation relation) {
        return relation == Relation.REPRINT || relation == Relation.TRANSLATION;
    }

    private static boolean sameSubstance(Component left, Component right) {
        return left.preferred().isPresent() && right.preferred().isPresent()
                && slot(left.preferred().orElseThrow()).equals(slot(right.preferred().orElseThrow()))
                && content(left.preferred().orElseThrow()).equals(content(right.preferred().orElseThrow()));
    }

    private ExposureView exposure(Coordinates coordinates, List<Contributor> active, Cut cut, Map<ReadKey, Read> reads) {
        if (coordinates.kind().family() != Family.CORPORATE) {
            return new ExposureView(Exposure.NOT_APPLICABLE, List.of());
        }
        var anchors = active.stream().map(Contributor::evidence).map(EventEngine::occurrence).distinct().toList();
        if (anchors.size() != 1 || anchors.getFirst().isEmpty()) {
            return new ExposureView(Exposure.UNRESOLVED, List.of());
        }
        var eventTime = anchors.getFirst().orElseThrow();
        var validCut = new Cut(cut.decisionAt(), eventTime.earliest(), cut.mode(), cut.use(), cut.position());
        var support = new ArrayList<ExposureProof>();
        for (var proof : policy.exposures()) {
            if (!proof.subject().equals(coordinates.subject())) {
                continue;
            }
            var selected = reads.computeIfAbsent(new ReadKey(proof.pointer(), validCut), this::read);
            if (selected.status() == Status.AVAILABLE && selected.observation().orElseThrow().value().orElseThrow()
                    instanceof Observation.PublicationReference document && document.document().equals(proof.document())
                    && selected.observation().orElseThrow().temporal().valid()
                        .filter(window -> window.contains(eventTime.earliest()) && window.contains(eventTime.latest())).isPresent()) {
                support.add(proof);
            }
        }
        var choices = support.stream().map(ExposureProof::exposure).distinct().toList();
        return new ExposureView(choices.size() == 1 ? choices.getFirst() : Exposure.UNRESOLVED,
                support.stream().map(proof -> proof.pointer().revision()).distinct().toList());
    }

    private static Optional<Bounds> occurrence(Observation observation) {
        for (var field : List.of(TemporalEvidence.Field.OCCURRENCE, TemporalEvidence.Field.ACTUAL_RELEASE,
                TemporalEvidence.Field.SOURCE_PUBLICATION)) {
            var stamp = observation.temporal().clocks().get(field);
            if (stamp != null) {
                return stamp.bounds();
            }
        }
        return Optional.empty();
    }

    private Relevance relevance(List<Contributor> claims, List<Contributor> active, Lifecycle lifecycle,
            Set<Novelty> novelty, ExposureView exposure) {
        var scopes = claims.stream().map(fact -> fact.classification().scope()).collect(Collectors.toUnmodifiableSet());
        boolean direct = active.stream().anyMatch(this::niftyScope);
        boolean outside = active.stream().anyMatch(fact -> fact.authoritative() && fact.classification().scope() == Scope.OUTSIDE);
        var disposition = switch (lifecycle.evidence()) {
            case WITHDRAWN -> Disposition.WITHDRAWN;
            case CONFLICTED -> Disposition.CONFLICTED;
            default -> {
                if (direct && outside) yield Disposition.CONFLICTED;
                if (exposure.exposure() == Exposure.OUTSIDE || outside) yield Disposition.OUTSIDE;
                if (exposure.exposure() == Exposure.UNRESOLVED) yield Disposition.EXPOSURE_UNRESOLVED;
                if (exposure.exposure() == Exposure.VERIFIED_MEMBER || direct) yield Disposition.CONFIRMED_SCOPE;
                if (exposure.exposure() == Exposure.VERIFIED_SECTOR || scopes.contains(Scope.INDIA_WIDE)
                        || scopes.contains(Scope.GLOBAL)) yield Disposition.PLAUSIBLE;
                yield Disposition.INSUFFICIENT;
            }
        };
        return new Relevance(disposition, scopes,
                claims.stream().map(f -> f.classification().coordinates().jurisdiction()).collect(Collectors.toUnmodifiableSet()),
                claims.stream().map(f -> f.classification().coordinates().subject()).collect(Collectors.toUnmodifiableSet()),
                claims.stream().flatMap(f -> f.classification().sector().stream()).collect(Collectors.toUnmodifiableSet()),
                exposure.exposure(), exposure.refs(),
                claims.stream().map(f -> f.evidence().coverage()).collect(Collectors.toUnmodifiableSet()),
                novelty, claims.stream().anyMatch(Contributor::authoritative), lifecycle.evidence());
    }

    private boolean niftyScope(Contributor fact) {
        if (!fact.authoritative() || fact.classification().scope() != Scope.NIFTY_EXPLICIT
                || fact.classification().coordinates().kind().family() == Family.CORPORATE) {
            return false;
        }
        return fact.evidence().category() != Category.DELAYED_REPORT
                || fact.evidence().value().orElseThrow() instanceof Observation.ReportValue report
                && policy.niftyReports().contains(new ReportScope(fact.revision().scope().dataset(), report.series()));
    }

    private static boolean withdrawn(Observation observation) {
        return observation.claim().change() == Observation.Change.WITHDRAWAL;
    }

    private static boolean isCorrection(Contributor contributor) {
        var change = contributor.evidence().claim().change();
        return change == Observation.Change.CORRECTION || change == Observation.Change.REVISION;
    }

    private static Edge edge(RevisionRef left, RevisionRef right, Relation relation) {
        return new Edge(left, right, relation, Optional.empty());
    }
}

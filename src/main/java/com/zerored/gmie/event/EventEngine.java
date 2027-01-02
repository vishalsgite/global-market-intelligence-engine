package com.zerored.gmie.event;

import com.zerored.gmie.config.GmieProperties;
import com.zerored.gmie.evidence.Eligibility;
import com.zerored.gmie.evidence.Observation;
import com.zerored.gmie.evidence.ObservationIdentity.Id;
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
            List<Edge> links, List<EvidenceGap> gaps, Set<RevisionRef> knownLater) { }
    private record Compared(Comparison view, List<Contributor> contributors, Set<Edge> links) { }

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
        var earlierLinks = new LinkedHashSet<Edge>();
        before.ifPresent(previous -> addCrossEventLinks(previous, request.comparison().orElseThrow(), earlierLinks));
        var events = new ArrayList<Event>();
        for (var group : current.groups().entrySet()) {
            var contributors = group.getValue();
            var compared = compare(group.getKey(), contributors, current, before, earlierLinks, request.cut());
            var components = components(contributors);
            classifyRelationships(contributors, edges);
            events.add(event(group.getKey(), components, contributors, compared, request.cut(), reads, edges));
        }
        // Check every contributing and compared view again before handing the ephemeral result to the caller.
        var changed = reads.entrySet().stream().filter(entry -> (entry.getValue().observation().isPresent()
                || entry.getValue().knownLater()) && !entry.getValue().equals(read(entry.getKey()))).map(entry ->
                        new EvidenceGap(entry.getKey().pointer(), Status.UNRESOLVED)).distinct().toList();
        if (!changed.isEmpty()) {
            return assessment(request, List.of(), List.of(), changed, Set.of());
        }
        return assessment(request, events, List.copyOf(edges), current.gaps(), current.knownLater());
    }

    private Assessment assessment(Request request, List<Event> events, List<Edge> edges, List<EvidenceGap> gaps, Set<RevisionRef> knownLater) {
        var signature = new ArrayList<String>(List.of(policy.version(), EventTaxonomy.VERSION, request.cut().toString(),
                request.comparison().toString(), request.horizon().toString()));
        signature.add(frame("assessment-inputs-v1", request.inputs().stream().sorted(INPUT_ORDER).map(EventEngine::pointerKey).toList()));
        signature.add(frame("assessment-events-v1", events.stream().map(EventEngine::eventViewId).toList()));
        signature.add(frame("assessment-edges-v1", edges.stream().map(edge -> frame("assessment-edge-v1",
                List.of(edge.left().revisionId().key(), edge.right().revisionId().key(), edge.relation().name(),
                        edge.adjudication().orElse("")))).toList()));
        signature.add(frame("assessment-gaps-v1", gaps.stream().map(EventEngine::gapKey).toList()));
        var id = ObservationIdentity.versionedSourceKey("event-assessment-v1", signature.toArray(String[]::new));
        return new Assessment(id, EventTaxonomy.VERSION, policy.version(), request.cut(), request.comparison(), request.horizon(),
                List.copyOf(events), edges, gaps, Set.copyOf(knownLater));
    }

    private static String eventViewId(Event event) {
        var comparison = event.comparison();
        var relevance = event.relevance();
        var earlier = comparison.earlier().stream().map(prior -> frame("assessment-prior-v1", List.of(prior.id(),
                prior.revision(), frame("assessment-subjects-v1", prior.sharedSubjects().stream().map(Id::key).toList())))).toList();
        var contributors = event.components().stream().flatMap(component -> component.claims().stream()).map(EventEngine::contributorViewId).toList();
        return frame("assessment-event-v1", List.of(event.revision(), comparison.state().name(),
                frame("assessment-previous-v1", earlier),
                frame("assessment-compare-gaps-v1", comparison.gaps().stream().map(EventEngine::gapKey).toList()),
                frame("assessment-novelty-v1", relevance.novelty().stream().map(Enum::name).sorted().toList()),
                relevance.disposition().name(), relevance.exposure().name(),
                frame("assessment-exposure-v1", relevance.exposureEvidence().stream().map(ref -> ref.revisionId().key()).sorted().toList()),
                frame("assessment-contributors-v1", contributors)));
    }

    private static String contributorViewId(Contributor contributor) {
        var evidence = contributor.evidence();
        var clocks = evidence.temporal().clocks().entrySet().stream().sorted(Map.Entry.comparingByKey())
                .map(entry -> frame("assessment-clock-v1", List.of(entry.getKey().name(), entry.getValue().toString()))).toList();
        return frame("assessment-contributor-v1", List.of(contributor.revision().revisionId().key(),
                contributor.classification().toString(), contributor.identityProof().orElse(""),
                Boolean.toString(contributor.authoritative()), evidence.role().name(), evidence.coverage().name(),
                frame("assessment-clocks-v1", clocks),
                frame("assessment-grants-v1", contributor.permissionEvidence().stream().map(Object::toString).sorted().toList())));
    }

    private static String frame(String version, List<String> fields) {
        return ObservationIdentity.versionedSourceKey(version, fields.toArray(String[]::new));
    }

    private static String gapKey(EvidenceGap gap) {
        return pointerKey(gap.pointer()) + ":" + gap.status().name();
    }

    private static String pointerKey(Pointer pointer) {
        return pointer.revision().revisionId().key() + ":" + pointer.category().name() + ":"
                + pointer.role().map(Enum::name).orElse("");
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
        var knownLater = new LinkedHashSet<RevisionRef>();
        for (var pointer : inputs) {
            var key = new ReadKey(pointer, cut);
            var resolved = reads.computeIfAbsent(key, this::read);
            if (resolved.observation().isEmpty()) {
                gaps.add(new EvidenceGap(pointer, resolved.status()));
                if (resolved.knownLater()) {
                    knownLater.add(pointer.revision());
                }
                continue;
            }
            var evidence = resolved.observation().orElseThrow();
            var definition = policy.definitions().get(pointer.revision());
            var proofs = identityProofs(evidence, resolved.lineage(), cut);
            if (proofs.stream().map(IdentityProof::coordinates).distinct().count() > 1) {
                gaps.add(new EvidenceGap(pointer, Status.IDENTITY_CONFLICT));
                continue;
            }
            if (definition == null || !compatible(definition, evidence, resolved.lineage())) {
                gaps.add(new EvidenceGap(pointer, Status.INCOMPATIBLE));
                continue;
            }
            var earlier = deliveries.putIfAbsent(pointer.revision(), pointer);
            if (earlier != null) {
                var relation = earlier.role().equals(pointer.role()) ? Relation.EXACT_REDELIVERY : Relation.SAME_NATIVE_CONTEXT;
                edges.add(edge(pointer.revision(), pointer.revision(), relation));
                continue;
            }
            var proof = proofs.stream().findFirst();
            var contributor = new Contributor(evidence, evidence.sourceDocumentId(), definition,
                    authoritative(evidence, definition), proof.map(IdentityProof::reference), resolved.grants(), resolved.lineage(),
                    resolved.binding().orElseThrow());
            var id = proof.map(proven -> eventId(proven.coordinates()))
                    .orElseGet(() -> ObservationIdentity.versionedSourceKey("event-native-v1",
                            pointer.revision().logicalId().key()));
            editions.put(pointer.revision(), new Located(id, contributor));
            groups.computeIfAbsent(id, ignored -> new ArrayList<>()).add(contributor);
        }
        return new Slice(groups, editions, List.copyOf(edges), List.copyOf(gaps), Set.copyOf(knownLater));
    }

    private List<IdentityProof> identityProofs(Observation evidence, List<Eligibility.Edition> lineage, Cut cut) {
        if (evidence.category() == Category.MARKET) {
            return List.of();
        }
        return lineage.stream().map(edition -> policy.identities().get(edition.reference()))
                .filter(Objects::nonNull).filter(proof -> known(proof.known(), cut)).toList();
    }

    public static String eventId(Coordinates value) {
        return ObservationIdentity.versionedSourceKey("event-v1", value.issuer(), value.jurisdiction(), value.subject(),
                value.kind().name(), value.release(), value.decisionScope(), value.referencePeriod().map(Object::toString).orElse(""));
    }

    private boolean authoritative(Observation evidence, Definition definition) {
        var coordinates = definition.coordinates();
        return policy.authorities().contains(new Authority(evidence.claim().revision().scope().dataset(), coordinates.issuer(),
                coordinates.jurisdiction(), coordinates.kind(), definition.field(), definition.measurement().map(Measurement::series)));
    }

    private boolean compatible(Definition definition, Observation evidence, List<Eligibility.Edition> lineage) {
        if (!definition.field().accepts(evidence.category())) {
            return false;
        }
        for (var edition : lineage) {
            var previous = policy.definitions().get(edition.reference());
            if (previous == null || !previous.coordinates().equals(definition.coordinates()) || previous.field() != definition.field()
                    || !previous.component().equals(definition.component()) || !previous.measurement().equals(definition.measurement())) {
                return false;
            }
        }
        if (withdrawn(evidence)) {
            return true;
        }
        if (!domesticCompatible(definition, evidence)) return false;
        var measurement = definition.measurement();
        if (definition.coordinates().referencePeriod().isPresent() && measurement.isPresent()
                && !definition.coordinates().referencePeriod().equals(measurement.orElseThrow().period())) {
            return false;
        }
        if (definition.coordinates().kind() == Kind.CPI_RELEASE && definition.field() != Field.CALENDAR
                && measurement.filter(value -> value.baseYear().isPresent() && value.period().isPresent()
                        && value.geography().equals("all-india") && value.basis().equals("as-published")
                        && (value.series().startsWith("cpi:general:all-india:") || value.series().startsWith("cpi:food:all-india:"))
                        && value.series().contains(":" + value.baseYear().orElseThrow() + ":")
                        && value.series().endsWith(definition.field() == Field.CPI_INDEX ? ":index" : ":yoy")
                        && value.unit() == (definition.field() == Field.CPI_INDEX
                                ? Observation.Unit.INDEX_POINTS : Observation.Unit.PERCENT)).isEmpty()) {
            return false;
        }
        return switch (evidence.value().orElseThrow()) {
            case Observation.EconomicValue value -> measurement.filter(m -> m.series().equals(value.series())
                    && m.unit() == value.unit() && m.period().equals(Optional.of(value.period()))
                    && NativeReleaseSeries.eventCompatible(definition, m, evidence, value)).isPresent();
            case Observation.ReportValue value -> measurement.filter(m -> m.series().equals(value.series())
                    && m.unit() == value.unit() && m.period().equals(Optional.of(value.reportDate()))).isPresent();
            case Observation.MarketValue value -> measurement.filter(m -> m.period().isEmpty()
                    && m.series().equals(value.instrument()) && m.unit() == value.unit()).isPresent();
            case Observation.PublicationReference ignored -> measurement.isEmpty() && definition.clause().isPresent();
            case Observation.ScheduleReference ignored -> measurement.isEmpty()
                    && evidence.temporal().clocks().containsKey(TemporalEvidence.Field.SCHEDULED);
        };
    }

    /** A separate event declaration cannot promote a mirror, a proposal or a different original issuer. */
    private static boolean domesticCompatible(Definition definition, Observation evidence) {
        var provenance = evidence.provenance().orElseThrow();
        if (provenance.transformVersion().filter(v -> v.startsWith("domestic-doc-v1:")).isEmpty()) return true;
        var coordinates = definition.coordinates();
        if (!coordinates.jurisdiction().equals("IN")) return false;
        var issuer = coordinates.issuer();
        var kind = coordinates.kind();
        var stage = definition.stage();
        // Statistical releases can include a revision of an earlier period. Their native
        // coordinates are checked by NativeReleaseSeries, independently of the new press note.
        var schema = provenance.schemaVersion();
        if (schema.equals(com.zerored.gmie.source.india.MospiCpiOfflineMapper.SCHEMA)
                || schema.equals(com.zerored.gmie.source.india.MospiGdpOfflineMapper.SCHEMA)) return issuer.equals("MOSPI");
        if (!provenance.qualificationEvidence().equals(ObservationIdentity.versionedSourceKey(
                "domestic-event-v1", issuer, coordinates.release()))) return false;
        if (schema.equals(com.zerored.gmie.source.india.RbiMpcOfflineMapper.SCHEMA)) {
            return issuer.equals("RBI") && (kind == Kind.SCHEDULED_MPC || kind == Kind.OFF_CYCLE_MPC)
                    && stage == Stage.ANNOUNCED && definition.field() == Field.REPO
                    && definition.measurement().filter(m -> !m.series().equals("laf-policy-repo:previous")).isPresent();
        }
        if (!schema.equals(com.zerored.gmie.source.india.DomesticDocument.NOTICE_SCHEMA)) return false;
        return switch (evidence.claim().reason()) {
            case "domestic-CONSULTATION", "domestic-DRAFT" ->
                    kind == Kind.REGULATORY_RULE && stage == Stage.PROPOSAL;
            case "domestic-CIRCULAR", "domestic-FINAL_DECISION", "domestic-AMENDMENT", "domestic-EXTENSION",
                    "domestic-IMPLEMENTATION", "domestic-EFFECTIVE_DATE_CHANGE", "domestic-SUPERSESSION" ->
                    kind == Kind.REGULATORY_RULE && stage == Stage.NOTIFIED;
            case "domestic-ANNOUNCEMENT", "domestic-POLICY_DECISION" ->
                    issuer.startsWith("GOI.") && stage == Stage.ANNOUNCED
                            && (kind == Kind.FISCAL_MEASURE || kind == Kind.UNION_BUDGET || kind == Kind.SECTOR_DEVELOPMENT);
            default -> false;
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

    private Compared compare(String id, List<Contributor> contributors, Slice current, Optional<Slice> previous,
            Set<Edge> earlierLinks, Cut cut) {
        if (previous.isEmpty()) {
            return new Compared(new Comparison(ComparisonState.NOT_REQUESTED, List.of(), List.of()), List.of(), Set.of());
        }
        var before = previous.orElseThrow();
        var subjects = subjects(contributors);
        var prior = new ArrayList<Contributor>();
        var earlier = new ArrayList<PriorEvent>();
        for (var entry : before.groups().entrySet()) {
            var shared = subjects(entry.getValue()).stream().filter(subjects::contains).sorted(Comparator.comparing(Id::key)).toList();
            boolean fallback = entry.getValue().stream().noneMatch(fact -> fact.identityProof().isPresent());
            if (entry.getKey().equals(id) || fallback && !shared.isEmpty()
                    && contributors.stream().anyMatch(fact -> fact.identityProof().isPresent())) {
                prior.addAll(entry.getValue());
                earlier.add(new PriorEvent(entry.getKey(), revision(entry.getKey(), entry.getValue()), shared));
            }
        }
        var priorSubjects = subjects(prior);
        var gaps = new LinkedHashSet<EvidenceGap>();
        for (var fact : contributors) {
            if (!priorSubjects.contains(fact.revision().logicalId()) && !before.knownLater().contains(fact.revision())) {
                gaps.add(gapFor(before, fact));
            }
        }
        for (var fact : prior) {
            if (!subjects.contains(fact.revision().logicalId())) {
                gaps.add(gapFor(current, fact));
            }
        }
        // Include missing eligible bindings in either slice. An absent contributor cannot silently resolve a dispute.
        for (var gap : before.gaps()) {
            if (!priorSubjects.contains(gap.pointer().revision().logicalId())
                    && !before.knownLater().contains(gap.pointer().revision()) && boundTo(gap, id, cut)) {
                gaps.add(gap);
            }
        }
        for (var gap : current.gaps()) {
            if (!subjects.contains(gap.pointer().revision().logicalId())
                    && !current.knownLater().contains(gap.pointer().revision()) && boundTo(gap, id, cut)) {
                gaps.add(gap);
            }
        }
        var state = gaps.isEmpty() ? ComparisonState.COMPLETE : ComparisonState.UNAVAILABLE;
        return new Compared(new Comparison(state, earlier, List.copyOf(gaps)), List.copyOf(prior), earlierLinks);
    }

    private boolean boundTo(EvidenceGap gap, String id, Cut cut) {
        var proof = policy.identities().get(gap.pointer().revision());
        return proof != null && known(proof.known(), cut) && id.equals(eventId(proof.coordinates()));
    }

    private static Set<Id> subjects(List<Contributor> contributors) {
        return contributors.stream().map(fact -> fact.revision().logicalId()).collect(Collectors.toUnmodifiableSet());
    }

    private static EvidenceGap gapFor(Slice slice, Contributor fact) {
        return slice.gaps().stream().filter(gap -> gap.pointer().revision().equals(fact.revision())).findFirst().orElseGet(() ->
                new EvidenceGap(new Pointer(fact.revision(), fact.evidence().category(), Optional.of(fact.evidence().role())), Status.MISSING));
    }

    private Event event(String id, List<Component> components, List<Contributor> contributors, Compared compared,
            Cut cut, Map<ReadKey, Read> reads, Set<Edge> edges) {
        var coordinates = contributors.getFirst().classification().coordinates();
        var active = components.stream().flatMap(c -> c.preferred().stream()).toList();
        var lifecycle = lifecycle(components, contributors, active);
        var novelty = novelty(components, contributors, compared, edges);
        var exposure = exposure(coordinates, active, cut, reads);
        var relevance = relevance(contributors, supporting(components), lifecycle, novelty, exposure);
        var hypotheses = active.stream().filter(fact -> fact.classification().stage() != Stage.SCHEDULED)
                .flatMap(fact -> fact.classification().mechanisms().stream()
                        .map(mechanism -> new Hypothesis(mechanism.channel(), mechanism.rationale(), fact.revision())))
                .distinct().toList();
        return new Event(id, revision(id, contributors), compared.view(), coordinates, lifecycle, components, relevance, hypotheses);
    }

    private String revision(String id, List<Contributor> contributors) {
        var fields = new ArrayList<String>();
        fields.add(id);
        fields.add(policy.version());
        fields.add(EventTaxonomy.VERSION);
        contributors.stream().sorted(Comparator.comparing(fact -> fact.revision().revisionId().key())).forEach(fact -> {
            fields.add(fact.revision().revisionId().key());
            fields.add(Integer.toString(fact.verifiedLineage().size()));
            fact.verifiedLineage().forEach(edition -> {
                fields.add(edition.reference().revisionId().key());
                fields.add(edition.assertionFingerprint());
            });
        });
        return ObservationIdentity.versionedSourceKey("event-revision-v2", fields.toArray(String[]::new));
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

    private Set<Novelty> novelty(List<Component> current, List<Contributor> contributors, Compared comparison, Set<Edge> edges) {
        if (comparison.view().state() == ComparisonState.NOT_REQUESTED) {
            return Set.of(Novelty.COMPARISON_NOT_REQUESTED);
        }
        if (comparison.view().state() == ComparisonState.UNAVAILABLE) {
            return Set.of(Novelty.COMPARISON_UNAVAILABLE);
        }
        if (comparison.contributors().isEmpty()) {
            return Set.of(Novelty.FIRST_IN_VIEW);
        }
        var prior = comparison.contributors();
        var result = EnumSet.noneOf(Novelty.class);
        var seen = prior.stream().map(Contributor::revision).collect(Collectors.toSet());
        var then = components(prior);
        conflictTransitions(then, current, result);
        if (contributors.stream().anyMatch(fact -> fact.authoritative() && withdrawn(fact.evidence()) && !seen.contains(fact.revision()))) {
            result.add(Novelty.WITHDRAWAL);
        }
        for (var component : current) {
            if (component.preferred().isEmpty()) {
                continue;
            }
            for (var fact : component.claims()) {
                if (seen.contains(fact.revision()) || withdrawn(fact.evidence())) {
                    continue;
                }
                var parentInView = prior.stream().filter(old -> fact.revision().sameSubject(old.revision())).findFirst();
                if (isCorrection(fact) && parentInView.filter(old -> !sameSubstance(old, fact)).isPresent()) {
                    result.add(Novelty.CORRECTION);
                } else if (prior.stream().noneMatch(old -> sameSubstance(old, fact))) {
                    result.add(prior.stream().anyMatch(old -> slot(old).equals(slot(fact)))
                            ? Novelty.DISAGREEMENT_ADDED : Novelty.ADDITIONAL_COMPONENT);
                } else {
                    agreementTransition(result, fact.revision(), seen, edges);
                }
            }
        }
        var now = contributors.stream().map(Contributor::revision).collect(Collectors.toSet());
        if (edges.stream().anyMatch(edge -> edge.relation() == Relation.CORROBORATES
                && seen.contains(edge.left()) && seen.contains(edge.right()) && now.contains(edge.left()) && now.contains(edge.right())
                && !comparison.links().contains(edge))) {
            result.add(Novelty.SUPPORT_ADDED);
        }
        return result.isEmpty() ? Set.of(Novelty.UNCHANGED) : Set.copyOf(result);
    }

    private static void agreementTransition(Set<Novelty> result, RevisionRef edition, Set<RevisionRef> seen, Set<Edge> edges) {
        var links = edges.stream().filter(edge -> linksPreviouslySeen(edge, edition, seen)).map(Edge::relation).toList();
        if (links.stream().anyMatch(EventEngine::isCopy)) {
            result.add(Novelty.REPEATED);
        } else if (links.contains(Relation.CORROBORATES)) {
            result.add(Novelty.SUPPORT_ADDED);
        } else if (links.contains(Relation.AGREES)) {
            result.add(Novelty.AGREEMENT_ADDED);
        }
    }

    private void conflictTransitions(List<Component> before, List<Component> current, Set<Novelty> result) {
        var old = conflicts(before);
        var present = conflicts(current);
        if (present.entrySet().stream().anyMatch(entry -> !entry.getValue().equals(old.get(entry.getKey())))) {
            result.add(Novelty.CONFLICT);
        }
        if (current.stream().anyMatch(component -> old.containsKey(slot(component)) && !present.containsKey(slot(component)))) {
            result.add(Novelty.CONFLICT_RESOLVED);
        }
        var priorScope = conflictingScope(before);
        var currentScope = conflictingScope(current);
        if (!currentScope.isEmpty() && !currentScope.equals(priorScope)) {
            result.add(Novelty.CONFLICT);
        } else if (currentScope.isEmpty() && !priorScope.isEmpty()) {
            result.add(Novelty.CONFLICT_RESOLVED);
        }
    }

    private static Map<Slot, Set<RevisionRef>> conflicts(List<Component> components) {
        return components.stream().filter(component -> component.state() == ComponentState.CONFLICTED)
                .collect(Collectors.toMap(EventEngine::slot, component -> component.claims().stream()
                        .map(Contributor::revision).collect(Collectors.toUnmodifiableSet())));
    }

    private Set<RevisionRef> conflictingScope(List<Component> components) {
        var supported = supporting(components);
        if (supported.stream().noneMatch(this::niftyScope) || supported.stream().noneMatch(EventEngine::outsideScope)) {
            return Set.of();
        }
        return supported.stream().filter(fact -> niftyScope(fact) || outsideScope(fact))
                .map(Contributor::revision).collect(Collectors.toUnmodifiableSet());
    }

    private static Slot slot(Component component) {
        return new Slot(component.field(), component.name(), component.stage(), component.measurement());
    }

    private static List<Contributor> supporting(List<Component> components) {
        return components.stream().filter(component -> component.preferred().isPresent()).flatMap(component -> {
            var contents = content(component.preferred().orElseThrow());
            return component.claims().stream().filter(claim -> content(claim).equals(contents));
        }).toList();
    }

    private static boolean outsideScope(Contributor fact) {
        return fact.authoritative() && fact.classification().scope() == Scope.OUTSIDE;
    }

    private static boolean linksPreviouslySeen(Edge edge, RevisionRef revision, Set<RevisionRef> seen) {
        return edge.left().equals(revision) && seen.contains(edge.right())
                || edge.right().equals(revision) && seen.contains(edge.left());
    }

    private static boolean isCopy(Relation relation) {
        return relation == Relation.REPRINT || relation == Relation.TRANSLATION;
    }

    private static boolean sameSubstance(Contributor first, Contributor second) {
        return slot(first).equals(slot(second)) && content(first).equals(content(second))
                && first.evidence().temporal().effective().equals(second.evidence().temporal().effective());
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
        boolean outside = active.stream().anyMatch(EventEngine::outsideScope);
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

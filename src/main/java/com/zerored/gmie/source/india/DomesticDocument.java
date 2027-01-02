package com.zerored.gmie.source.india;

import static com.zerored.gmie.evidence.ObservationIdentity.versionedSourceKey;
import static com.zerored.gmie.source.SourceCatalog.identifier;

import com.zerored.gmie.evidence.Observation;
import com.zerored.gmie.evidence.ObservationIdentity;
import com.zerored.gmie.source.SourceCatalog;
import com.zerored.gmie.source.india.OfflineEconomicRelease.Publication;
import com.zerored.gmie.temporal.TemporalEvidence;
import com.zerored.gmie.temporal.TemporalEvidence.Field;
import java.net.URI;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.EnumMap;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Reviewed synthetic press-note fields. A channel and document identify a delivery.
 * Only an independently bound issuer and official reference identify a development.
 */
public record DomesticDocument(Publication publication, Channel channel, URI link, String language,
        String issuer, String officialReference, Kind kind, Relation relation, String edition,
        Optional<String> parentReference, Optional<LocalDate> effectiveDate, String segment,
        Optional<String> entity, Optional<String> sector) {
    public static final String NOTICE_SCHEMA = "fixture-domestic-notice-v1";
    public static final String RATES_SCHEMA = "fixture-rbi-policy-rates-v1";
    static final ZoneId INDIA = ZoneId.of("Asia/Kolkata");
    public enum Channel { RBI, MOSPI, PIB, SEBI }
    public enum Relation { ORIGINAL, TRANSLATION, REPUBLICATION }
    public enum Kind {
        MPC_RESOLUTION, MPC_MINUTES, POLICY_RATES, CPI, CFPI, NATIONAL_ACCOUNTS, POLICY_DECISION,
        ANNOUNCEMENT, CONSULTATION, DRAFT, FINAL_DECISION, CIRCULAR, AMENDMENT, CLARIFICATION,
        IMPLEMENTATION, EFFECTIVE_DATE_CHANGE, EXTENSION, SUPERSESSION, WITHDRAWAL, ENFORCEMENT
    }
    public enum Effect { COPY_ONLY, PROPOSED, INFORMATION, DATE_UNKNOWN, ANNOUNCED, EFFECTIVE_DATE_REACHED }
    public enum Rate { SDF, MSF, BANK_RATE, CRR, SLR }

    public DomesticDocument {
        Objects.requireNonNull(publication);
        Objects.requireNonNull(channel);
        Objects.requireNonNull(kind);
        Objects.requireNonNull(relation);
        language = identifier(language);
        issuer = identifier(issuer);
        officialReference = identifier(officialReference);
        edition = identifier(edition);
        segment = identifier(segment);
        entity = entity.map(SourceCatalog::identifier);
        sector = sector.map(SourceCatalog::identifier);
        parentReference = parentReference.map(SourceCatalog::identifier);
        Objects.requireNonNull(effectiveDate);
        var host = switch (channel) {
            case RBI -> "rbi.org.in";
            case PIB -> "pib.gov.in";
            case SEBI -> "sebi.gov.in";
            case MOSPI -> "mospi.gov.in";
        };
        if (!"https".equals(link.getScheme()) || link.getUserInfo() != null || link.getPort() != -1
                || link.getFragment() != null || link.toASCIIString().length() > 1024
                || !Set.of(host, "www." + host).contains(link.getHost()) || link.getPath().isBlank()
                || !link.normalize().equals(link)) {
            throw new IllegalArgumentException("Unbound domestic document");
        }
        boolean requiresParent = switch (kind) {
            case MPC_MINUTES, AMENDMENT, CLARIFICATION, IMPLEMENTATION, EFFECTIVE_DATE_CHANGE,
                    EXTENSION, SUPERSESSION, WITHDRAWAL -> true;
            default -> false;
        };
        boolean incompatible = switch (kind) {
            case MPC_RESOLUTION, MPC_MINUTES, POLICY_RATES -> !issuer.equals("RBI");
            case CPI, CFPI, NATIONAL_ACCOUNTS -> !issuer.equals("MOSPI");
            default -> false;
        };
        if (incompatible || requiresParent && parentReference.isEmpty()
                || parentReference.filter(officialReference::equals).isPresent()
                || channel != Channel.PIB && (!issuer.equals(channel.name()) || relation == Relation.REPUBLICATION)
                || channel == Channel.PIB && !(issuer.startsWith("GOI.") || relation == Relation.REPUBLICATION
                        && Set.of("RBI", "SEBI", "MOSPI").contains(issuer))
                || (kind == Kind.CONSULTATION || kind == Kind.DRAFT) && effectiveDate.isPresent()) {
            throw new IllegalArgumentException("Incompatible issuer, stage or document lineage");
        }
    }

    public String development() {
        return versionedSourceKey("domestic-event-v1", issuer, officialReference);
    }

    public String binding() {
        return versionedSourceKey("domestic-doc-v1", development(), publication.document(), publication.releaseId(),
                channel.name(), link.toASCIIString(), language, edition, relation.name(), kind.name(),
                parentReference.orElse(""), effectiveDate.map(LocalDate::toString).orElse(""), segment,
                entity.orElse(""), sector.orElse(""), publication.displayedDate().toString(),
                publication.embargoUntil().map(Instant::toString).orElse(""));
    }

    /** Civil date applicability only. A separate rule authority must establish intraday effect. */
    public Effect effect(LocalDate sessionDate) {
        if (relation != Relation.ORIGINAL) return Effect.COPY_ONLY;
        return switch (kind) {
            case CONSULTATION, DRAFT -> Effect.PROPOSED;
            case MPC_MINUTES, CPI, CFPI, NATIONAL_ACCOUNTS, ANNOUNCEMENT, CLARIFICATION -> Effect.INFORMATION;
            default -> effectiveDate.map(day -> sessionDate.isBefore(day) ? Effect.ANNOUNCED
                    : Effect.EFFECTIVE_DATE_REACHED).orElse(Effect.DATE_UNKNOWN);
        };
    }

    public boolean established(Instant now) {
        var bounds = publication.published().flatMap(TemporalEvidence.Stamp::bounds);
        return bounds.filter(b -> LocalDate.ofInstant(b.earliest(), INDIA).equals(publication.displayedDate())
                && LocalDate.ofInstant(b.latest(), INDIA).equals(publication.displayedDate())
                && publication.received().filter(t -> !t.isBefore(b.latest())).isPresent()).isPresent()
                && publication.qualified().filter(t -> !t.isAfter(now)).isPresent();
    }

    public record Cpi(MospiCpiOfflineMapper.ExtractedRelease fields) implements Body { }
    public record Accounts(MospiGdpOfflineMapper.ExtractedRelease fields) implements Body { }
    public record Repo(RbiMpcOfflineMapper.ExtractedDecision fields) implements Body { }
    public record Ratio(Rate rate, OfflineEconomicRelease.DecimalField level, OfflineEconomicRelease.Edition version)
            implements Body {
        public Ratio {
            Objects.requireNonNull(rate);
            Objects.requireNonNull(level);
            Objects.requireNonNull(version);
        }
    }
    public record Notice(Observation.Change change, Optional<String> predecessor) implements Body { }
    public record Retract(Observation.RevisionRef parent) implements Body { }
    public sealed interface Body permits Cpi, Accounts, Repo, Ratio, Notice, Retract { }

    /** Bind the press-note edition to all contributed rows, including any prior-period revision. */
    public List<Observation> extract(SourceCatalog.Dataset dataset, Body body, String grant) {
        OfflineEconomicRelease.check(dataset, publication);
        var originals = switch (body) {
            case Cpi cpi -> {
                var fields = cpi.fields();
                require((kind == Kind.CPI || kind == Kind.CFPI) && publication.equals(fields.publication())
                        && fields.headline().period().atEndOfMonth().isBefore(publication.displayedDate()));
                var mapper = new MospiCpiOfflineMapper(dataset, Set.of(2012, 2024));
                yield (kind == Kind.CPI ? mapper.map(fields) : mapper.mapFood(fields)).observations();
            }
            case Accounts accounts -> {
                require(kind == Kind.NATIONAL_ACCOUNTS && publication.equals(accounts.fields().publication()));
                yield new MospiGdpOfflineMapper(dataset, Set.of(2011, 2022)).map(accounts.fields()).observations();
            }
            case Repo repo -> {
                var fields = repo.fields();
                require(kind == Kind.MPC_RESOLUTION && publication.equals(fields.publication())
                        && fields.decisionId().equals(officialReference)
                        && fields.announcementDate().equals(publication.displayedDate())
                        && effectiveDate.equals(fields.effectiveDate()));
                yield new RbiMpcOfflineMapper(dataset).map(fields).observations();
            }
            case Ratio ratio -> {
                require(kind == Kind.POLICY_RATES && publication.schema().equals(RATES_SCHEMA));
                var level = ratio.level().in(Observation.Unit.PERCENT);
                require(level.signum() >= 0 && level.compareTo(java.math.BigDecimal.valueOf(100)) <= 0);
                var series = "rbi-policy:" + ratio.rate().name();
                yield List.of(OfflineEconomicRelease.fact(publication, ratio.version(), versionedSourceKey(
                        "domestic-rate-v1", development(), series), new Observation.EconomicValue(series,
                        publication.displayedDate(), level, Observation.Unit.PERCENT)));
            }
            case Notice notice -> List.of(reference(notice));
            case Retract retraction -> List.of(withdrawal(retraction.parent()));
        };
        require(body instanceof Notice || relation == Relation.ORIGINAL);
        return originals.stream().map(o -> qualify(o, body, grant)).toList();
    }

    private Observation reference(Notice notice) {
        require((kind != Kind.WITHDRAWAL || relation != Relation.ORIGINAL)
                && publication.schema().equals(NOTICE_SCHEMA)
                && (notice.change() == Observation.Change.ORIGINAL || notice.change() == Observation.Change.CORRECTION
                    || notice.change() == Observation.Change.REVISION));
        var version = new OfflineEconomicRelease.Edition(edition, notice.change(), notice.predecessor());
        var scope = new ObservationIdentity.Scope(publication.dataset(), ObservationIdentity.Namespace.SYNTHETIC);
        // Parallel language editions and mirrors are separate evidence for one development.
        var subject = versionedSourceKey("domestic-notice-v1", development(), relation.name(), language, channel.name());
        var ref = new Observation.RevisionRef(scope, subject, edition);
        return new Observation(new Observation.Claim(ref, version.change(),
                version.predecessor().map(v -> new Observation.RevisionRef(scope, subject, v)),
                relation == Relation.ORIGINAL ? "domestic-" + kind.name() : "domestic-copy"),
                SourceCatalog.Category.PUBLICATION, Observation.Role.PUBLICATION_REFERENCE,
                Optional.of(new Observation.PublicationReference(publication.document())), publication.temporal(),
                Optional.empty(), new Observation.Quality(Set.of()), Observation.Coverage.OBSERVED);
    }

    private Observation withdrawal(Observation.RevisionRef parent) {
        require(kind == Kind.WITHDRAWAL && parent.scope().dataset().equals(publication.dataset())
                && !parent.sourceEdition().equals(edition));
        var ref = new Observation.RevisionRef(parent.scope(), parent.sourceObservation(), edition);
        var notice = publication.schema().equals(NOTICE_SCHEMA);
        return new Observation(new Observation.Claim(ref, Observation.Change.WITHDRAWAL, Optional.of(parent),
                "domestic-withdrawal"), notice ? SourceCatalog.Category.PUBLICATION : SourceCatalog.Category.ECONOMIC,
                notice ? Observation.Role.PUBLICATION_REFERENCE : Observation.Role.MACRO_BACKGROUND,
                Optional.empty(), publication.temporal(), Optional.empty(),
                new Observation.Quality(Set.of()), Observation.Coverage.OBSERVED);
    }

    public String permissionProof(String grant) {
        return versionedSourceKey("source-grant-v1", grant, binding());
    }

    private Observation qualify(Observation source, Body body, String grant) {
        var previous = source.claim();
        var reason = previous.reason();
        if (body instanceof Cpi cpi) {
            var fields = cpi.fields();
            var period = ((Observation.EconomicValue) source.value().orElseThrow()).period();
            var row = fields.headline().period().atDay(1).equals(period)
                    ? fields.headline() : fields.previousPeriodRevision().orElseThrow();
            reason = "domestic-cpi-" + row.stage();
        }
        var claim = new Observation.Claim(previous.revision(), previous.change(), previous.predecessor(), reason);
        require(claim.change() != Observation.Change.REPRINT);
        var clocks = new EnumMap<Field, TemporalEvidence.Stamp>(source.temporal().clocks());
        var published = publication.published().orElseThrow();
        clocks.put(claim.change() == Observation.Change.ORIGINAL ? Field.ACTUAL_RELEASE : Field.SOURCE_REVISION, published);
        clocks.put(Field.QUALIFICATION, TemporalEvidence.Stamp.exact(publication.qualified().orElseThrow(),
                TemporalEvidence.Origin.SYNTHETIC, permissionProof(grant)));
        var provenance = new Observation.Provenance(SourceCatalog.Route.IN_MEMORY, Optional.of(publication.document()),
                publication.schema(), development(), Optional.of(binding()));
        return new Observation(claim, source.category(), source.role(), source.value(),
                new TemporalEvidence(clocks, Optional.empty(), Optional.empty()), Optional.of(provenance),
                source.quality(), source.coverage());
    }

    private static void require(boolean valid) {
        if (!valid) throw new IllegalArgumentException("Unqualified domestic release fields");
    }
}

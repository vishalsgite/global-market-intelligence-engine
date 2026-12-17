package com.zerored.gmie.constituent;

import static com.zerored.gmie.evidence.ObservationIdentity.versionedSourceKey;
import static com.zerored.gmie.source.SourceCatalog.identifier;

import com.zerored.gmie.event.EventEvidence.Pointer;
import com.zerored.gmie.source.SourceCatalog.Category;
import com.zerored.gmie.source.SourceCatalog.DatasetId;
import com.zerored.gmie.temporal.TemporalEvidence.Window;
import java.text.Normalizer;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;

/** Immutable fixture definitions supplied by the pinned read-only authority. */
public final class ConstituentAuthority {
    public static final String INDEX = "NIFTY_50";

    private ConstituentAuthority() { }

    public enum Kind { MEMBERSHIP, ENTITY, ALIAS, TAXONOMY, SECTOR, RELATIONSHIP }
    public enum Completeness { COMPLETE_DECLARED_FIXTURE_COHORT, PARTIAL }
    enum ManifestIntegrity { COMPLETE, INCOMPLETE, CONFLICT }
    public enum MembershipStatus { MEMBER, NON_MEMBER, UNKNOWN, INCOMPLETE, OUTSIDE_COVERAGE, TRANSITION, CONFLICT, UNAVAILABLE }
    public enum EntityKind { LEGAL_COMPANY, COMPANY_GROUP }
    public enum AliasKind { OFFICIAL_NAME, HISTORICAL_NAME, ABBREVIATION, TICKER, BRAND }
    public enum Classification { PRIMARY, BUSINESS_EXPOSURE }
    public enum RelationKind { SUPPLIER_TO, CUSTOMER_OF, COMPETITOR_OF, PARENT_OF, SUBSIDIARY_OF, OVERSEAS_PEER_OF, JOINT_VENTURE_WITH, OTHER }
    public enum Certainty { VERIFIED, UNRESOLVED }

    public record CompanyId(String value) {
        public CompanyId { value = identifier(value); }
    }

    public sealed interface Definition permits Membership, Entity, Alias, Taxonomy, SectorAssignment, Relationship {
        Kind kind();
        String subject();
        String reference();
    }

    /** A membership assertion describes the legal company, optionally scoped to a known security. */
    public record MembershipRow(CompanyId company, Optional<String> security, boolean member, Window effective) {
        public MembershipRow {
            Objects.requireNonNull(company);
            security = security.map(com.zerored.gmie.source.SourceCatalog::identifier);
            Objects.requireNonNull(effective);
        }

        String reference() {
            return versionedSourceKey("const-member-v1", company.value(), security.orElse(""), Boolean.toString(member),
                    effective.from().toString(), effective.until().toString());
        }
    }

    /** Closed classification only for a named synthetic cohort, over an explicitly covered interval. */
    public record Membership(String version, Window covered, Completeness completeness, Set<CompanyId> cohort,
            List<MembershipRow> rows) implements Definition {
        public Membership {
            version = identifier(version);
            Objects.requireNonNull(covered);
            Objects.requireNonNull(completeness);
            if (cohort.isEmpty() || cohort.size() > 128 || rows.size() > 512) {
                throw new IllegalArgumentException("Unbounded or empty fixture membership cohort");
            }
            cohort = Set.copyOf(cohort);
            for (var row : rows) {
                if (!cohort.contains(row.company()) || row.effective().from().isBefore(covered.from())
                        || row.effective().until().isAfter(covered.until())) {
                    throw new IllegalArgumentException("Membership row exceeds its declared company or interval scope");
                }
            }
            rows = rows.stream().sorted(Comparator.comparing(MembershipRow::reference)).toList();
        }

        @Override public Kind kind() { return Kind.MEMBERSHIP; }
        @Override public String subject() { return INDEX; }
        @Override public String reference() {
            return versionedSourceKey("const-membership-v1", INDEX, version, covered.from().toString(), covered.until().toString(),
                    completeness.name(), frame("const-cohort-v1", cohort.stream().map(CompanyId::value).sorted().toList()),
                    frame("const-rows-v1", rows.stream().map(MembershipRow::reference).toList()));
        }

        /** Validate globally so a contradiction elsewhere in a purported complete cohort cannot be ignored. */
        ManifestIntegrity integrity() {
            var changes = new TreeMap<Instant, Integer>();
            boolean gap = false;
            for (var company : cohort) {
                var expected = covered.from();
                for (var row : timeline(company)) {
                    if (row.effective().from().isBefore(expected)) return ManifestIntegrity.CONFLICT;
                    if (row.effective().from().isAfter(expected)) gap = true;
                    expected = row.effective().until();
                    if (row.member()) {
                        changes.merge(row.effective().from(), 1, Integer::sum);
                        changes.merge(row.effective().until(), -1, Integer::sum);
                    }
                }
                if (expected.isBefore(covered.until())) gap = true;
            }
            int count = 0;
            for (var change : changes.values()) {
                count += change;
                if (count > 50) return ManifestIntegrity.CONFLICT;
            }
            return gap || completeness == Completeness.PARTIAL ? ManifestIntegrity.INCOMPLETE : ManifestIntegrity.COMPLETE;
        }

        List<MembershipRow> timeline(CompanyId company) {
            return rows.stream().filter(row -> row.company().equals(company))
                    .sorted(Comparator.comparing(row -> row.effective().from())).toList();
        }
    }

    public record Listing(String id, String venue, Window effective) {
        public Listing {
            id = identifier(id);
            venue = identifier(venue);
            Objects.requireNonNull(effective);
        }

        String reference() {
            return versionedSourceKey("const-listing-v1", id, venue, effective.from().toString(), effective.until().toString());
        }
    }

    public record Security(String id, Optional<String> isin, Window effective, List<Listing> listings) {
        public Security {
            id = identifier(id);
            isin = isin.map(ConstituentAuthority::isin);
            Objects.requireNonNull(effective);
            if (listings.size() > 16) throw new IllegalArgumentException("Unbounded listing catalogue");
            listings = listings.stream().sorted(Comparator.comparing(Listing::id)).toList();
            if (listings.stream().anyMatch(listing -> !within(effective, listing.effective()))) {
                throw new IllegalArgumentException("Listing exceeds the security's effective interval");
            }
        }

        String reference() {
            return versionedSourceKey("const-security-v1", id, isin.orElse(""), effective.from().toString(),
                    effective.until().toString(), frame("const-listings-v1", listings.stream().map(Listing::reference).toList()));
        }
    }

    public record Entity(CompanyId company, EntityKind entityKind, Window effective, List<Security> securities) implements Definition {
        public Entity {
            Objects.requireNonNull(company);
            Objects.requireNonNull(entityKind);
            Objects.requireNonNull(effective);
            if (securities.size() > 16 || entityKind == EntityKind.COMPANY_GROUP && !securities.isEmpty()) {
                throw new IllegalArgumentException("Invalid fixture security scope");
            }
            securities = securities.stream().sorted(Comparator.comparing(Security::id)).toList();
            var listingIds = new HashSet<String>();
            if (securities.stream().map(Security::id).distinct().count() != securities.size()
                    || securities.stream().anyMatch(security -> !within(effective, security.effective())
                            || security.listings().stream().anyMatch(listing -> !listingIds.add(listing.id())))) {
                throw new IllegalArgumentException("Conflicting security or listing definitions");
            }
        }

        @Override public Kind kind() { return Kind.ENTITY; }
        @Override public String subject() { return company.value(); }
        @Override public String reference() {
            return versionedSourceKey("const-entity-v1", subject(), entityKind.name(), effective.from().toString(), effective.until().toString(),
                    frame("const-securities-v1", securities.stream().map(Security::reference).toList()));
        }
    }

    /** A ticker carries an exact listing ID. Non-ticker names remain company-level statements. */
    public record Alias(String subject, CompanyId company, AliasKind aliasKind, String label, Optional<String> listing,
            Window effective) implements Definition {
        public Alias {
            subject = identifier(subject);
            Objects.requireNonNull(company);
            Objects.requireNonNull(aliasKind);
            normalize(label);
            listing = listing.map(com.zerored.gmie.source.SourceCatalog::identifier);
            Objects.requireNonNull(effective);
            if ((aliasKind == AliasKind.TICKER) != listing.isPresent()) throw new IllegalArgumentException("A ticker needs an exact listing");
        }

        @Override public Kind kind() { return Kind.ALIAS; }
        public String normalized() { return normalize(label); }
        @Override public String reference() {
            return versionedSourceKey("const-alias-v1", subject, company.value(), aliasKind.name(), label, listing.orElse(""),
                    effective.from().toString(), effective.until().toString());
        }
    }

    public record Taxon(String sector, Optional<String> subsector) {
        public Taxon {
            sector = identifier(sector);
            subsector = subsector.map(com.zerored.gmie.source.SourceCatalog::identifier);
        }

        String reference() { return versionedSourceKey("const-taxon-v1", sector, subsector.orElse("")); }
    }

    public record Taxonomy(String name, String version, Set<Taxon> codes) implements Definition {
        public Taxonomy {
            name = identifier(name);
            version = identifier(version);
            if (codes.isEmpty() || codes.size() > 128) throw new IllegalArgumentException("Invalid taxonomy bounds");
            codes = Set.copyOf(codes);
        }

        @Override public Kind kind() { return Kind.TAXONOMY; }
        @Override public String subject() { return taxonomySubject(name, version); }
        @Override public String reference() {
            return versionedSourceKey("const-taxonomy-v1", name, version,
                    frame("const-taxa-v1", codes.stream().map(Taxon::reference).sorted().toList()));
        }
    }

    public record SectorAssignment(String subject, CompanyId company, String taxonomy, String version, Taxon taxon,
            Classification classification, Window effective) implements Definition {
        public SectorAssignment {
            subject = identifier(subject);
            Objects.requireNonNull(company);
            taxonomy = identifier(taxonomy);
            version = identifier(version);
            Objects.requireNonNull(taxon);
            Objects.requireNonNull(classification);
            Objects.requireNonNull(effective);
        }

        @Override public Kind kind() { return Kind.SECTOR; }
        public String taxonomySubject() { return ConstituentAuthority.taxonomySubject(taxonomy, version); }
        @Override public String reference() {
            return versionedSourceKey("const-sector-v1", subject, company.value(), taxonomy, version, taxon.reference(), classification.name(),
                    effective.from().toString(), effective.until().toString());
        }
    }

    /** Direction is the ordered entity pair. Only the expressly named endpoint may receive the context. */
    public record Relationship(String subject, CompanyId from, CompanyId to, CompanyId affected, RelationKind relation,
            Certainty certainty, String evidenceReference, Window effective) implements Definition {
        public Relationship {
            subject = identifier(subject);
            Objects.requireNonNull(from);
            Objects.requireNonNull(to);
            Objects.requireNonNull(affected);
            Objects.requireNonNull(relation);
            Objects.requireNonNull(certainty);
            evidenceReference = identifier(evidenceReference);
            Objects.requireNonNull(effective);
            if (from.equals(to) || !affected.equals(from) && !affected.equals(to)) {
                throw new IllegalArgumentException("Relationship requires distinct evidenced endpoints");
            }
        }

        public CompanyId contextualActor() { return affected.equals(from) ? to : from; }
        @Override public Kind kind() { return Kind.RELATIONSHIP; }
        @Override public String reference() {
            return versionedSourceKey("const-relationship-v1", subject, from.value(), to.value(), affected.value(), relation.name(),
                    certainty.name(), evidenceReference, effective.from().toString(), effective.until().toString());
        }
    }

    /** The marker publication's digest attests the supplied immutable payload. Withdrawals have no payload. */
    public record Edition(Pointer pointer, Optional<Definition> payload) {
        public Edition {
            Objects.requireNonNull(pointer);
            Objects.requireNonNull(payload);
            if (pointer.category() != Category.PUBLICATION || pointer.role().isPresent()) {
                throw new IllegalArgumentException("Constituent evidence requires an exact publication pointer");
            }
        }
    }

    public record Stream(Kind kind, String subject, List<Edition> editions) {
        public Stream {
            Objects.requireNonNull(kind);
            subject = identifier(subject);
            if (editions.isEmpty() || editions.size() > 16) throw new IllegalArgumentException("Invalid authority stream bounds");
            var expected = sourceSubject(kind, subject);
            for (var edition : editions) {
                if (!edition.pointer().revision().sourceObservation().equals(expected)
                        || (edition.payload().isPresent() && (edition.payload().orElseThrow().kind() != kind
                                || !edition.payload().orElseThrow().subject().equals(subject)))) {
                    throw new IllegalArgumentException("Publication does not bind to the same logical authority stream");
                }
            }
            editions = editions.stream().distinct().sorted(Comparator.comparing(value -> value.pointer().revision().revisionId().key())).toList();
            if (editions.stream().map(Edition::pointer).distinct().count() != editions.size()) {
                throw new IllegalArgumentException("Conflicting payloads for one reference edition");
            }
        }
    }

    public record Registry(String version, DatasetId publisher, List<Stream> streams) {
        public Registry {
            version = identifier(version);
            if (!publisher.provider().synthetic() || streams.size() > 256) {
                throw new IllegalArgumentException("Only the bounded synthetic constituent reference publisher is supported");
            }
            var unique = new HashSet<String>();
            for (var stream : streams) {
                if (!unique.add(sourceSubject(stream.kind(), stream.subject()))
                        || stream.kind() == Kind.MEMBERSHIP && !stream.subject().equals(INDEX)
                        || stream.editions().stream().anyMatch(edition -> !edition.pointer().key().dataset().equals(publisher))) {
                    throw new IllegalArgumentException("Untrusted or duplicate authority stream");
                }
            }
            streams = streams.stream().sorted(Comparator.comparing(Stream::kind).thenComparing(Stream::subject)).toList();
        }
    }

    public static String sourceSubject(Kind kind, String subject) {
        return versionedSourceKey("const-stream-v1", kind.name(), identifier(subject));
    }

    private static String taxonomySubject(String name, String version) {
        return versionedSourceKey("const-taxonomy-id-v1", name, version);
    }

    static String normalize(String label) {
        if (label == null || label.isBlank() || label.length() > 160 || label.matches("(?s).*\\p{C}.*")) {
            throw new IllegalArgumentException("Invalid exact alias input");
        }
        var normalized = Normalizer.normalize(label, Normalizer.Form.NFKC).strip().replaceAll("(?U)\\s+", " ").toUpperCase(Locale.ROOT);
        if (normalized.isBlank() || normalized.length() > 160) throw new IllegalArgumentException("Invalid normalized alias");
        return normalized;
    }

    static String isin(String value) {
        if (!value.matches("[A-Z]{2}[A-Z0-9]{9}[0-9]")) throw new IllegalArgumentException("Malformed authority ISIN");
        return value;
    }

    static boolean within(Window outer, Window inner) {
        return !inner.from().isBefore(outer.from()) && !inner.until().isAfter(outer.until());
    }

    private static String frame(String version, List<String> values) {
        return versionedSourceKey(version, values.toArray(String[]::new));
    }
}

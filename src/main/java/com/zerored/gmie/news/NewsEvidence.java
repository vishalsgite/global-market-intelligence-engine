package com.zerored.gmie.news;

import static com.zerored.gmie.evidence.ObservationIdentity.versionedSourceKey;
import static com.zerored.gmie.source.SourceCatalog.identifier;

import com.zerored.gmie.constituent.ConstituentPlan.EventSpan;
import com.zerored.gmie.evidence.Observation;
import com.zerored.gmie.event.EventEvidence.Pointer;
import com.zerored.gmie.event.EventModel.IdentityProof;
import com.zerored.gmie.policy.Entitlement;
import com.zerored.gmie.policy.Entitlement.Operation;
import com.zerored.gmie.source.SourceCatalog;
import com.zerored.gmie.source.SourceCatalog.Category;
import com.zerored.gmie.source.SourceCatalog.Dataset;
import com.zerored.gmie.source.SourceCatalog.Route;
import com.zerored.gmie.temporal.TemporalEvidence.Cut;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/** Invented news payloads are held by the fixture caller. The journal attests only an authorized reference digest. */
public final class NewsEvidence {
    private NewsEvidence() { }

    public enum Geography { DOMESTIC, INTERNATIONAL }
    public enum TextField { HEADLINE, BODY }
    public enum Reporting { ORIGINAL, SYNDICATED, TRANSLATED, REPRINT }
    public enum Authority { OFFICIAL_STATEMENT, INDEPENDENT_REPORT, ATTRIBUTED_COMMENTARY, OPINION, UNVERIFIED, RUMOUR }

    public record StoryId(String publisher, String nativeId) {
        public StoryId {
            publisher = identifier(publisher);
            nativeId = identifier(nativeId);
        }

        public String key() { return versionedSourceKey("news-story-v1", publisher, nativeId); }
    }

    public record Attribution(Reporting reporting, StoryId origin, String evidence) {
        public Attribution {
            Objects.requireNonNull(reporting);
            Objects.requireNonNull(origin);
            evidence = identifier(evidence);
        }
    }

    public record Article(Geography geography, String language, String headline, Optional<String> body, String document,
            EventSpan occurrence, Attribution attribution, Authority authority, Optional<IdentityProof> canonical) {
        public Article {
            Objects.requireNonNull(geography);
            language = identifier(language);
            headline = checkedText(headline, 512);
            body = body.map(value -> checkedText(value, 8192));
            document = identifier(document);
            Objects.requireNonNull(occurrence);
            Objects.requireNonNull(attribution);
            Objects.requireNonNull(authority);
            Objects.requireNonNull(canonical);
        }

        public String text(TextField field) {
            return switch (field) {
                case HEADLINE -> headline;
                case BODY -> body.orElse("");
            };
        }

        @Override public String toString() { return "Article[document=" + document + ", language=" + language + "]"; }
    }

    public record Edition(StoryId story, Pointer pointer, Optional<Article> article) {
        public Edition {
            Objects.requireNonNull(story);
            Objects.requireNonNull(pointer);
            Objects.requireNonNull(article);
            if (pointer.category() != Category.PUBLICATION || pointer.role().isPresent()
                    || !story.key().equals(pointer.revision().sourceObservation())
                    || article.filter(value -> story.equals(value.attribution().origin())
                            != (value.attribution().reporting() == Reporting.ORIGINAL)).isPresent()) {
                throw new IllegalArgumentException("News evidence must bind publisher, story and edition");
            }
        }

        /** The caller may admit this marker through the existing fixture journal; this grants no text retention. */
        public Optional<Observation.PublicationReference> marker(Dataset dataset, Entitlement rights, Cut cut) {
            if (!news(dataset) || !dataset.id().equals(pointer.key().dataset()) || article.isEmpty()
                    || !permits(dataset, rights, cut, Operation.FINGERPRINT, "news-metadata")
                    || !permits(dataset, rights, cut, Operation.FINGERPRINT, artifact(TextField.HEADLINE))
                    || article.orElseThrow().body().isPresent()
                            && !permits(dataset, rights, cut, Operation.FINGERPRINT, artifact(TextField.BODY))) {
                return Optional.empty();
            }
            var value = article.orElseThrow();
            var parts = new ArrayList<>(List.of(pointer.revision().revisionId().key(), value.geography().name(), value.language(),
                    digest(value.headline()), value.body().map(NewsEvidence::digest).orElse(""), value.document(),
                    value.occurrence().from().toString(), value.occurrence().through().toString(), value.authority().name(),
                    value.attribution().reporting().name(), value.attribution().origin().key(), value.attribution().evidence()));
            value.canonical().ifPresent(proof -> {
                parts.add(com.zerored.gmie.event.EventEngine.eventId(proof.coordinates()));
                parts.add(proof.reference());
                parts.add(proof.known().toString());
            });
            return Optional.of(new Observation.PublicationReference(versionedSourceKey("news-edition-v1", parts.toArray(String[]::new))));
        }
    }

    /** A transport grant alone cannot authorize comparing independent publisher evidence. */
    public static boolean canCompareHeadline(Dataset dataset, Entitlement rights, Cut cut) {
        return news(dataset) && permits(dataset, rights, cut, Operation.DERIVE, artifact(TextField.HEADLINE))
                && permits(dataset, rights, cut, Operation.DERIVE, "news-metadata");
    }

    static boolean news(Dataset dataset) {
        return dataset.id().provider().synthetic() && dataset.route() == Route.IN_MEMORY
                && dataset.categories().contains(Category.PUBLICATION) && dataset.qualification() == SourceCatalog.Qualification.QUALIFIED
                && SourceCatalog.NEWS_FIXTURE_SCHEMA.equals(dataset.definitionVersion());
    }

    public static String artifact(TextField field) {
        return switch (field) {
            case HEADLINE -> "news-headline";
            case BODY -> "news-body";
        };
    }

    static Optional<Entitlement.Decision> permission(Dataset dataset, Entitlement rights, Cut cut, Operation operation, String artifact) {
        var scope = new Entitlement.Scope(dataset.id(), dataset.route(), artifact, Entitlement.Environment.SYNTHETIC,
                Entitlement.Purpose.FIXTURE, Entitlement.Destination.IN_MEMORY, operation, dataset.entitlementReference());
        var decision = rights.evaluate(Entitlement.Request.withoutRetention(scope));
        return decision.allowed() && !cut.decisionAt().isAfter(decision.evaluatedAt()) ? Optional.of(decision) : Optional.empty();
    }

    static boolean permits(Dataset dataset, Entitlement rights, Cut cut, Operation operation, String artifact) {
        return permission(dataset, rights, cut, operation, artifact).isPresent();
    }

    static String digest(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException unavailable) {
            throw new IllegalStateException("SHA-256 unavailable", unavailable);
        }
    }

    private static String checkedText(String value, int maximum) {
        Objects.requireNonNull(value);
        if (value.isBlank() || value.length() > maximum || value.codePoints().anyMatch(code ->
                Character.isISOControl(code) && code != '\n' && code != '\r' && code != '\t'
                || Character.getType(code) == Character.SURROGATE)) {
            throw new IllegalArgumentException("Invalid bounded fixture text");
        }
        return value;
    }
}

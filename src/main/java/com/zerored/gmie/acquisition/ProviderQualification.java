package com.zerored.gmie.acquisition;

import static com.zerored.gmie.source.SourceCatalog.identifier;

import com.zerored.gmie.acquisition.ProviderRequest.Product;
import com.zerored.gmie.policy.Entitlement;
import com.zerored.gmie.source.SourceCatalog.Dataset;
import com.zerored.gmie.temporal.TemporalEvidence.Window;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;

/** Additional product-level restrictions. This never grants an Entitlement or selects a real transport. */
public final class ProviderQualification {
    public enum Field { MASTER, PRICE, CLOCKS, SYMBOL, PREVIOUS_CLOSE, OHLC, VOLUME, OPEN_INTEREST,
        NEWS_TAG, NEWS_URL, NEWS_PAGE, HEADLINE, SUMMARY }
    public enum Use { DISPATCH, NORMALIZE, FINGERPRINT, STORE, READ, DERIVE, RELEASE, HISTORY, BACKUP, TRAIN }

    public record Account(String installation, String account, String group, String geography, String recipient,
                          Entitlement.Environment environment) {
        public Account {
            identifier(installation);
            identifier(account);
            identifier(group);
            identifier(geography);
            identifier(recipient);
            Objects.requireNonNull(environment);
        }
    }

    /** Opaque edition references only. Secrets never participate in a permission comparison. */
    public record Credential(String account, String reference, Window validity, boolean revoked) {
        public Credential {
            identifier(account);
            identifier(reference);
            Objects.requireNonNull(validity);
        }
    }

    public record Scope(Account account, Dataset dataset, Product product, Set<String> instruments,
                        Optional<String> credential, String permissionEdition) {
        public Scope {
            Objects.requireNonNull(account);
            Objects.requireNonNull(dataset);
            Objects.requireNonNull(product);
            instruments = Set.copyOf(instruments);
            if (product == Product.UPSTOX_INSTRUMENT_NEWS) {
                if (instruments.size() != 50 || instruments.stream().anyMatch(key -> !key.matches("NSE_EQ\\|[A-Z0-9]{12}"))) {
                    throw new IllegalArgumentException("A qualified news cycle requires the exact NIFTY roster");
                }
            } else instruments.forEach(ProviderRequest::checkGlobalKey);
            credential.ifPresent(com.zerored.gmie.source.SourceCatalog::identifier);
            identifier(permissionEdition);
            if (product.requiresToken() != credential.isPresent() || !dataset.capabilities().contains(product.capability)
                    || !dataset.categories().contains(product.category) || !dataset.id().provider().synthetic()
                    || account.environment() != Entitlement.Environment.SYNTHETIC || instruments.size() > 64
                    || product.category == com.zerored.gmie.source.SourceCatalog.Category.MARKET && instruments.isEmpty()) {
                throw new IllegalArgumentException("Incompatible product scope");
            }
        }
    }

    public record Grant(Scope scope, Window effective, Instant known, Set<Field> fields, Set<Use> uses,
                        Duration retention, boolean revoked) {
        public Grant {
            Objects.requireNonNull(scope);
            Objects.requireNonNull(effective);
            Objects.requireNonNull(known);
            fields = Set.copyOf(fields);
            uses = Set.copyOf(uses);
            if (retention.isNegative() || uses.contains(Use.STORE) && retention.isZero()) {
                throw new IllegalArgumentException("Invalid retention bound");
            }
        }
    }

    private final Grant pinned;
    private final Supplier<Optional<Grant>> current;
    private final Supplier<Optional<Credential>> credentials;

    public ProviderQualification(Grant pinned, Supplier<Optional<Grant>> current,
                                 Supplier<Optional<Credential>> credentials) {
        this.pinned = Objects.requireNonNull(pinned);
        this.current = Objects.requireNonNull(current);
        this.credentials = Objects.requireNonNull(credentials);
    }

    Instant expires() { return pinned.effective().until(); }
    public Scope scope() { return pinned.scope(); }

    /** Revocation or replacement invalidates even buffered work. An old token is unnecessary for an authorized read. */
    public boolean permits(Use use, Instant now) {
        if (use == Use.READ && !readableFields()) return false;
        if (use == Use.TRAIN || use == Use.BACKUP || pinned.revoked() || !pinned.uses().contains(use)
                || !pinned.effective().contains(now) || now.isBefore(pinned.known())
                || scope().product().historical() && !pinned.uses().contains(Use.HISTORY)) return false;
        try {
            if (current.get().filter(pinned::equals).isEmpty()) return false;
            if (use != Use.DISPATCH || !scope().product().requiresToken()) return true;
            return credentials.get().filter(c -> c.account().equals(scope().account().account())
                    && scope().credential().filter(c.reference()::equals).isPresent()
                    && !c.revoked() && c.validity().contains(now)).isPresent();
        } catch (RuntimeException unavailable) {
            return false;
        }
    }

    String projection() {
        return pinned.fields().stream().sorted().map(Enum::name).collect(java.util.stream.Collectors.joining(","));
    }

    boolean includes(Field field) { return pinned.fields().contains(field); }

    private boolean readableFields() {
        var fields = pinned.fields();
        if (scope().product() == Product.UPSTOX_INSTRUMENT_NEWS) {
            return fields.containsAll(Set.of(Field.NEWS_TAG, Field.NEWS_URL, Field.NEWS_PAGE, Field.CLOCKS));
        }
        if (scope().product() == Product.UPSTOX_GLOBAL_MASTER) return fields.contains(Field.MASTER);
        return fields.contains(Field.CLOCKS) && fields.contains(Field.PRICE)
                && fields.contains(scope().product().historical() ? Field.OHLC : Field.SYMBOL);
    }

    boolean dispatch(ProviderAcquisition.Plan plan, Instant now) {
        var request = plan.request();
        if (scope().product() != request.product() || !scope().dataset().id().equals(plan.dataset())
                || plan.environment() != scope().account().environment()
                || !scope().instruments().containsAll(request.keys())
                || request.product() == Product.UPSTOX_INSTRUMENT_NEWS && !request.matchesNewsRoster(scope().instruments())
                || !permits(Use.DISPATCH, now) || !permits(Use.NORMALIZE, now)) return false;
        var fields = pinned.fields();
        if (scope().product() == Product.UPSTOX_GLOBAL_MASTER) {
            return fields.contains(Field.MASTER) && permits(Use.FINGERPRINT, now);
        }
        if (scope().product() == Product.UPSTOX_INSTRUMENT_NEWS) {
            return readableFields() && permits(Use.FINGERPRINT, now) && permits(Use.DERIVE, now);
        }
        if (scope().product().category != com.zerored.gmie.source.SourceCatalog.Category.MARKET) return false;
        return readableFields();
    }

    boolean accepts(ProviderPayloads.Item item) {
        var fields = pinned.fields();
        return switch (item) {
            case ProviderPayloads.Quote q -> (q.previousClose().isEmpty() || fields.contains(Field.PREVIOUS_CLOSE))
                    && (q.ohlc().isEmpty() || fields.contains(Field.OHLC))
                    && (q.volume().isEmpty() && q.ohlc().flatMap(ProviderPayloads.Ohlc::volume).isEmpty()
                        || fields.contains(Field.VOLUME))
                    && (q.openInterest().isEmpty() || fields.contains(Field.OPEN_INTEREST));
            case ProviderPayloads.Candle c -> (c.volume().isEmpty() || fields.contains(Field.VOLUME))
                    && (c.openInterest().isEmpty() || fields.contains(Field.OPEN_INTEREST));
            case ProviderPayloads.News n -> scope().product() == Product.UPSTOX_INSTRUMENT_NEWS
                    && scope().instruments().contains(n.instrumentTag())
                    && (n.headline().isEmpty() || fields.contains(Field.HEADLINE))
                    && (n.summary().isEmpty() || fields.contains(Field.SUMMARY));
            case GlobalMaster ignored -> fields.contains(Field.MASTER);
            default -> false;
        };
    }

    boolean storageAllowed(Instant now, Duration requested) {
        return requested.isPositive() && permits(Use.STORE, now) && permits(Use.FINGERPRINT, now)
                && requested.compareTo(pinned.retention()) <= 0
                && requested.compareTo(Duration.between(now, pinned.effective().until())) <= 0;
    }
}

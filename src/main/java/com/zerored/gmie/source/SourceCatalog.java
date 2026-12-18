package com.zerored.gmie.source;

import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/** Immutable discovery metadata. Registration confers no permission or operational status. */
public final class SourceCatalog {
    public static final String CONSTITUENT_FIXTURE_SCHEMA = "fixture-constituent-reference-v1";
    public static final String NEWS_FIXTURE_SCHEMA = "fixture-news-reference-v1";
    public static final String CONSUMER_WITNESS_SCHEMA = "fixture-constituent-consumer-witness-v1";
    public static final String OUTCOME_AUTHORITY_SCHEMA = "fixture-outcome-authority-v1";

    public static boolean internalReferenceSchema(String schema) {
        return CONSTITUENT_FIXTURE_SCHEMA.equals(schema) || NEWS_FIXTURE_SCHEMA.equals(schema)
                || CONSUMER_WITNESS_SCHEMA.equals(schema) || OUTCOME_AUTHORITY_SCHEMA.equals(schema);
    }

    /** MBDC is an upstream service identity, kept outside the external provider registry. */
    public enum Family { UPSTOX, FRED, RBI, SEBI, NSE, NSDL, PIB, MOSPI, SYNTHETIC, MBDC }
    public enum Capability { SNAPSHOT, HISTORY, SCHEDULE, STREAM, PUBLICATION, HEALTH }
    public enum Category { MARKET, ECONOMIC, PUBLICATION, SCHEDULE, DELAYED_REPORT }
    public enum Qualification { BLOCKED, RESEARCH_ONLY, CONDITIONAL, QUALIFIED }
    public enum Route {
        REST(Set.of(Capability.SNAPSHOT, Capability.HISTORY, Capability.HEALTH)),
        STREAM(Set.of(Capability.STREAM, Capability.HEALTH)),
        OFFICIAL_PUBLICATION(Set.of(Capability.SCHEDULE, Capability.PUBLICATION, Capability.HEALTH)),
        LICENSED_FILE(Set.of(Capability.SNAPSHOT, Capability.HISTORY, Capability.PUBLICATION)),
        PUBLIC_SITE_AUTOMATION(Set.of(Capability.PUBLICATION)),
        IN_MEMORY(Set.of(Capability.SNAPSHOT, Capability.HISTORY, Capability.SCHEDULE,
                Capability.PUBLICATION, Capability.HEALTH));

        private final Set<Capability> capabilities;

        Route(Set<Capability> capabilities) {
            this.capabilities = capabilities;
        }

        public boolean supports(Capability capability) {
            return capabilities.contains(capability);
        }
    }

    public record ProviderId(Family family, String name) {
        public ProviderId {
            Objects.requireNonNull(family);
            name = identifier(name);
        }

        public boolean synthetic() {
            return family == Family.SYNTHETIC;
        }
    }

    public record DatasetId(ProviderId provider, String name) {
        public DatasetId {
            Objects.requireNonNull(provider);
            name = identifier(name);
        }
    }

    public record ProviderDefinition(ProviderId id, Qualification qualification, boolean configured, boolean enabled) {
        public ProviderDefinition {
            Objects.requireNonNull(id);
            Objects.requireNonNull(qualification);
            if ((enabled && !configured) || (!id.synthetic() && (enabled || qualification == Qualification.QUALIFIED))) {
                throw new IllegalArgumentException("Provider configuration cannot activate or qualify a real provider");
            }
        }
    }

    public record Dataset(DatasetId id, Route route, Set<Capability> capabilities, Set<Category> categories,
            Qualification qualification, String definitionVersion, String entitlementReference) {
        public Dataset {
            Objects.requireNonNull(id);
            Objects.requireNonNull(route);
            Objects.requireNonNull(qualification);
            capabilities = Set.copyOf(capabilities);
            categories = Set.copyOf(categories);
            definitionVersion = identifier(definitionVersion);
            entitlementReference = identifier(entitlementReference);
            if (capabilities.isEmpty() || categories.isEmpty() || capabilities.stream().anyMatch(c -> !route.supports(c))
                    || id.provider().synthetic() != (route == Route.IN_MEMORY)
                    || (!id.provider().synthetic() && qualification == Qualification.QUALIFIED)
                    || (id.provider().family() == Family.FRED && qualification != Qualification.BLOCKED)
                    || (id.provider().family() == Family.NSE && route == Route.PUBLIC_SITE_AUTOMATION
                        && qualification != Qualification.BLOCKED)) {
                throw new IllegalArgumentException("Dataset capabilities or qualification exceed the approved scope");
            }
        }
    }

    public enum Resolution {
        RESOLVED, PROVIDER_UNREGISTERED, PROVIDER_DISABLED, DATASET_UNSUPPORTED,
        LICENSING_BLOCKED, UNSUPPORTED_CAPABILITY, NOT_QUALIFIED, IMPLEMENTATION_UNAVAILABLE
    }

    public record Lookup(Resolution resolution, Optional<Dataset> dataset) { }

    private final Map<ProviderId, ProviderDefinition> providers;
    private final Map<DatasetId, Dataset> datasets;

    public SourceCatalog(Collection<ProviderDefinition> providers, Collection<Dataset> datasets) {
        if (providers.size() > 64 || datasets.size() > 512) {
            throw new IllegalArgumentException("Source catalog exceeds foundation limits");
        }
        var providerIndex = new HashMap<ProviderId, ProviderDefinition>();
        for (var provider : providers) {
            if (providerIndex.putIfAbsent(provider.id(), provider) != null) {
                throw new IllegalArgumentException("Duplicate provider");
            }
        }
        var datasetIndex = new HashMap<DatasetId, Dataset>();
        for (var dataset : datasets) {
            if (!providerIndex.containsKey(dataset.id().provider()) || datasetIndex.putIfAbsent(dataset.id(), dataset) != null) {
                throw new IllegalArgumentException("Duplicate dataset or missing provider registration");
            }
        }
        this.providers = Map.copyOf(providerIndex);
        this.datasets = Map.copyOf(datasetIndex);
    }

    public Map<ProviderId, ProviderDefinition> providers() {
        return providers;
    }

    public Lookup resolve(DatasetId id, Capability capability, boolean implementationAvailable) {
        Objects.requireNonNull(capability);
        var provider = providers.get(id.provider());
        var dataset = datasets.get(id);
        var resolution = Resolution.RESOLVED;
        if (provider == null) {
            resolution = Resolution.PROVIDER_UNREGISTERED;
        } else if (provider.qualification() == Qualification.BLOCKED
                || (dataset != null && dataset.qualification() == Qualification.BLOCKED)) {
            resolution = Resolution.LICENSING_BLOCKED;
        } else if (!provider.enabled()) {
            resolution = Resolution.PROVIDER_DISABLED;
        } else if (dataset == null) {
            resolution = Resolution.DATASET_UNSUPPORTED;
        } else if (!dataset.capabilities().contains(capability)) {
            resolution = Resolution.UNSUPPORTED_CAPABILITY;
        } else if (provider.qualification() != Qualification.QUALIFIED || dataset.qualification() != Qualification.QUALIFIED) {
            resolution = Resolution.NOT_QUALIFIED;
        } else if (!id.provider().synthetic() || !implementationAvailable) {
            resolution = Resolution.IMPLEMENTATION_UNAVAILABLE;
        }
        return new Lookup(resolution, Optional.ofNullable(dataset));
    }

    /** Reserved fixture outcome lane. Its evidence is never an input feature or an outbox payload. */
    public static boolean researchOutcomeDataset(DatasetId dataset) {
        return dataset.provider().synthetic() && (dataset.name().startsWith("event-memory-outcome-") || dataset.name().startsWith("fixture-outcome-"));
    }

    /** These fixture identities are reserved for invented, non-journaled event inputs. */
    public static boolean eventMemoryDataset(DatasetId dataset) {
        return dataset.provider().synthetic() && dataset.name().startsWith("event-memory-");
    }

    /** Bounded opaque identifier, never a URL, secret, or unrestricted payload. */
    public static String identifier(String value) {
        if (value == null || value.length() > 120 || !value.matches("[A-Za-z0-9][A-Za-z0-9_.:-]*")) {
            throw new IllegalArgumentException("Invalid opaque identifier");
        }
        return value;
    }
}

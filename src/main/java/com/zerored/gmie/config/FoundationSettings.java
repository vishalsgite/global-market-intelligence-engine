package com.zerored.gmie.config;

import com.zerored.gmie.evidence.Eligibility;
import com.zerored.gmie.evidence.Observation.Role;
import com.zerored.gmie.policy.Entitlement.Destination;
import com.zerored.gmie.policy.Entitlement.Purpose;
import com.zerored.gmie.source.SourceCatalog;
import com.zerored.gmie.source.SourceCatalog.Capability;
import com.zerored.gmie.source.SourceCatalog.Category;
import com.zerored.gmie.source.SourceCatalog.Dataset;
import com.zerored.gmie.source.SourceCatalog.DatasetId;
import com.zerored.gmie.source.SourceCatalog.Family;
import com.zerored.gmie.source.SourceCatalog.ProviderDefinition;
import com.zerored.gmie.source.SourceCatalog.ProviderId;
import com.zerored.gmie.source.SourceCatalog.Qualification;
import com.zerored.gmie.source.SourceCatalog.Route;
import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertFalse;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

public record FoundationSettings(
        @AssertFalse(message = "Use the isolated verification profile for Spring-managed fixture processing")
        boolean syntheticProcessingEnabled,
        List<@Valid ConfiguredDataset> datasets,
        Map<Role, @Valid ConfiguredRolePolicy> roles) {

    public FoundationSettings {
        datasets = datasets == null ? List.of() : List.copyOf(datasets);
        roles = roles == null ? Map.of() : Map.copyOf(roles);
    }

    public record ConfiguredDataset(@NotNull Family provider, String id, @NotNull Route route,
            Set<Capability> capabilities, Set<Category> categories, @NotNull Qualification qualification,
            String definitionVersion, String entitlementReference, Set<Purpose> purposes, Set<Destination> destinations) {
        public ConfiguredDataset {
            capabilities = immutable(capabilities);
            categories = immutable(categories);
            purposes = immutable(purposes);
            destinations = immutable(destinations);
        }

        Dataset definition() {
            if (provider == null || provider == Family.SYNTHETIC || purposes.contains(Purpose.FIXTURE)
                    || destinations.contains(Destination.IN_MEMORY) || destinations.contains(Destination.FIXTURE_STORAGE) || purposes.isEmpty() || destinations.isEmpty()) {
                throw new IllegalArgumentException("Invalid configured dataset scope");
            }
            return new Dataset(new DatasetId(providerId(provider), id), route, capabilities, categories,
                    qualification, definitionVersion, entitlementReference);
        }
    }

    public record ConfiguredRolePolicy(@NotNull Duration maximumClockWidth, Duration maximumObservationAge) {
        Eligibility.RolePolicy definition() {
            if (maximumClockWidth == null) {
                throw new IllegalArgumentException("Maximum clock width must be explicit");
            }
            return new Eligibility.RolePolicy(maximumClockWidth, Optional.ofNullable(maximumObservationAge));
        }
    }

    @AssertTrue(message = "GMIE dataset definitions and role rules must have unique identities and valid scope and timing")
    public boolean isFoundationConfigurationValid() {
        try {
            catalog();
            var rules = new java.util.EnumMap<Role, Eligibility.RolePolicy>(Role.class);
            roles.forEach((role, config) -> rules.put(role, config.definition()));
            Eligibility.validatePolicies(rules);
            return true;
        } catch (IllegalArgumentException | NullPointerException invalid) {
            return false;
        }
    }

    public SourceCatalog catalog() {
        if (datasets.size() > 512) {
            throw new IllegalArgumentException("Dataset configuration exceeds foundation limit");
        }
        var configuredDatasets = datasets.stream().map(ConfiguredDataset::definition).toList();
        return new SourceCatalog(Arrays.stream(Family.values()).filter(family -> family != Family.SYNTHETIC && family != Family.MBDC)
                .map(family -> new ProviderDefinition(providerId(family), qualification(family),
                        configuredDatasets.stream().anyMatch(dataset -> dataset.id().provider().family() == family), false))
                .toList(), configuredDatasets);
    }

    private static ProviderId providerId(Family family) {
        return new ProviderId(family, family.name());
    }

    private static Qualification qualification(Family family) {
        return switch (family) {
            case UPSTOX -> Qualification.CONDITIONAL;
            case FRED -> Qualification.BLOCKED;
            default -> Qualification.RESEARCH_ONLY;
        };
    }

    private static <T> Set<T> immutable(Set<T> values) {
        return values == null ? Set.of() : Set.copyOf(values);
    }
}

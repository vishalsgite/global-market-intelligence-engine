package com.zerored.gmie.acquisition;

import com.zerored.gmie.evidence.Observation;
import com.zerored.gmie.evidence.Observation.Coverage;
import com.zerored.gmie.source.SourceCatalog.Capability;
import com.zerored.gmie.source.SourceCatalog.DatasetId;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/** Controlled fixture data. No callback, credential, transport or filesystem dependency. */
public final class InMemorySource implements SourceAdapter {
    private final DatasetId dataset;
    private final Set<Capability> capabilities;
    private final Health health;
    private final List<Observation> observations;
    private final Coverage emptyCoverage;

    public InMemorySource(DatasetId dataset, Set<Capability> capabilities, Health health,
            List<Observation> observations, Coverage emptyCoverage) {
        this.dataset = Objects.requireNonNull(dataset);
        this.capabilities = Set.copyOf(capabilities);
        this.health = Objects.requireNonNull(health);
        this.observations = List.copyOf(observations);
        this.emptyCoverage = Objects.requireNonNull(emptyCoverage);
        if (!dataset.provider().synthetic() || observations.size() > MAX_BATCH || emptyCoverage == Coverage.OBSERVED
                || !this.capabilities.stream().allMatch(com.zerored.gmie.source.SourceCatalog.Route.IN_MEMORY::supports)) {
            throw new IllegalArgumentException("Only bounded synthetic source data is supported");
        }
    }

    @Override public DatasetId dataset() { return dataset; }
    @Override public Health health() { return health; }

    @Override
    public boolean supports(Capability capability) {
        return capabilities.contains(capability);
    }

    @Override
    public Response read(AcquisitionCoordinator.ReadPermit permit) {
        var query = permit.query();
        if (!dataset.equals(query.dataset()) || !supports(query.capability())) {
            return new Response(Coverage.DATASET_UNSUPPORTED, List.of());
        }
        if (health == Health.UNAVAILABLE) {
            return new Response(Coverage.PROVIDER_UNAVAILABLE, List.of());
        }
        var results = observations.stream().filter(item -> item.category() == query.category())
                .limit(query.limit()).toList();
        return new Response(results.isEmpty() ? emptyCoverage : Coverage.OBSERVED, results);
    }
}

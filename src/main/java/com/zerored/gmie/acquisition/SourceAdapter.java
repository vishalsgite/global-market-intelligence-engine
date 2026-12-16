package com.zerored.gmie.acquisition;

import com.zerored.gmie.evidence.Observation;
import com.zerored.gmie.evidence.Observation.Coverage;
import com.zerored.gmie.source.SourceCatalog.Capability;
import com.zerored.gmie.source.SourceCatalog.Category;
import com.zerored.gmie.source.SourceCatalog.DatasetId;
import java.util.List;
import java.util.Objects;

/** Capability-specific bounded reads, deliberately limited to an in-memory implementation in 4.1A. */
public sealed interface SourceAdapter permits InMemorySource {
    int MAX_BATCH = 32;

    enum Health { AVAILABLE, UNAVAILABLE }

    record Query(DatasetId dataset, Capability capability, Category category, int limit) {
        public Query {
            Objects.requireNonNull(dataset);
            Objects.requireNonNull(capability);
            Objects.requireNonNull(category);
            if (limit < 1 || limit > MAX_BATCH) {
                throw new IllegalArgumentException("Invalid bounded read limit");
            }
        }
    }

    record Response(Coverage coverage, List<Observation> observations) {
        public Response {
            Objects.requireNonNull(coverage);
            observations = List.copyOf(observations);
            if (observations.size() > MAX_BATCH || observations.isEmpty() == (coverage == Coverage.OBSERVED)) {
                throw new IllegalArgumentException("Read outcome does not match observation count");
            }
        }
    }

    DatasetId dataset();
    Health health();
    boolean supports(Capability capability);
    Response read(AcquisitionCoordinator.ReadPermit permit);
}

package com.zerored.gmie.acquisition;

import com.zerored.gmie.constituent.ConstituentPlanner;
import com.zerored.gmie.temporal.TemporalEvidence.Cut;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** Builds one explicitly selected page per bounded batch of the effective configured fixture cohort. */
public record NewsCohortPlan(List<ProviderRequest> requests, List<ProviderRequest.NewsInstrument> withheld) {
    public NewsCohortPlan {
        requests = List.copyOf(requests);
        withheld = List.copyOf(withheld);
    }

    public static NewsCohortPlan page(ConstituentPlanner planner, Cut cut, List<ProviderRequest.NewsInstrument> candidates,
            int keysPerRequest, int pageNumber, int pageSize, int maximumPages) {
        if (candidates.size() > 64 || keysPerRequest < 1 || keysPerRequest > 30 || pageNumber < 1 || pageNumber > maximumPages
                || maximumPages > 4 || pageSize < 1 || pageSize > 100
                || candidates.stream().map(ProviderRequest.NewsInstrument::isin).distinct().count() != candidates.size()) {
            throw new IllegalArgumentException("Invalid bounded constituent acquisition plan");
        }
        var allowed = new ArrayList<ProviderRequest.NewsInstrument>();
        var withheld = new ArrayList<ProviderRequest.NewsInstrument>();
        var requests = new ArrayList<ProviderRequest>();
        for (var target : candidates.stream().sorted(Comparator.comparing(ProviderRequest.NewsInstrument::isin)).toList()) {
            if (ProviderRequest.constituentNews(planner, cut, List.of(target), pageNumber, pageSize).isPresent()) allowed.add(target);
            else withheld.add(target);
        }
        if (allowed.stream().map(ProviderRequest.NewsInstrument::company).distinct().count() > 50) {
            throw new IllegalArgumentException("Unexpected effective constituent universe");
        }
        for (int from = 0; from < allowed.size(); from += keysPerRequest) {
            var batch = allowed.subList(from, Math.min(from + keysPerRequest, allowed.size()));
            var request = ProviderRequest.constituentNews(planner, cut, batch, pageNumber, pageSize);
            if (request.isPresent()) requests.add(request.orElseThrow());
            else withheld.addAll(batch);
        }
        return new NewsCohortPlan(requests, withheld);
    }
}

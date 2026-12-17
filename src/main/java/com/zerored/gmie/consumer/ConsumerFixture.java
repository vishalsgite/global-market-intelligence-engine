package com.zerored.gmie.consumer;

import static com.zerored.gmie.evidence.ObservationIdentity.versionedSourceKey;
import static com.zerored.gmie.source.SourceCatalog.identifier;

import com.zerored.gmie.consumer.ConsumerContract.Category;
import com.zerored.gmie.context.MarketContextEngine;
import com.zerored.gmie.event.EventEvidence;
import com.zerored.gmie.event.EventEvidence.Pointer;
import com.zerored.gmie.event.ReleaseSeries;
import com.zerored.gmie.news.NewsModel;
import com.zerored.gmie.news.NewsPlanning.Scope;
import com.zerored.gmie.news.NewsPlanning.Target;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/** Trusted, bounded fixture inputs. The consumer request never carries publications, watches or monitors. */
public record ConsumerFixture(List<NewsModel.Delivery> deliveries, Set<Scope> scopes, List<NewsModel.Monitor> monitors,
        List<EventEvidence> readers, Optional<Context> context, List<AvailabilityWitness> availability) {
    public ConsumerFixture {
        deliveries = List.copyOf(deliveries);
        var declared = Set.copyOf(scopes);
        scopes = declared;
        monitors = List.copyOf(monitors);
        readers = List.copyOf(readers);
        availability = List.copyOf(availability);
        Objects.requireNonNull(context);
        if (deliveries.size() > 128 || scopes.size() > 32 || monitors.size() > 32 || readers.size() > 64 || availability.size() > 64
                || deliveries.stream().anyMatch(delivery -> !declared.contains(delivery.scope()))
                || monitors.stream().anyMatch(monitor -> !declared.contains(monitor.scope()))
                || readers.stream().map(EventEvidence::key).distinct().count() != readers.size()) {
            throw new IllegalArgumentException("Invalid bounded consumer fixture evidence");
        }
    }

    public record Context(MarketContextEngine engine, Map<String, Category> cells, Optional<ReleaseSeries.Key> surpriseRelease) {
        public Context {
            Objects.requireNonNull(engine);
            cells = Map.copyOf(cells);
            Objects.requireNonNull(surpriseRelease);
            if (cells.size() > 32 || cells.values().stream().anyMatch(category ->
                    category != Category.MACRO && category != Category.GLOBAL_MARKET)) {
                throw new IllegalArgumentException("Invalid consumer context allowlist");
            }
            cells.keySet().forEach(com.zerored.gmie.source.SourceCatalog::identifier);
        }
    }

    public record AvailabilityWitness(String consumer, String version, Target target, String assessmentId, Pointer pointer, Instant available) {
        public AvailabilityWitness {
            consumer = identifier(consumer);
            version = identifier(version);
            assessmentId = identifier(assessmentId);
            Objects.requireNonNull(target);
            Objects.requireNonNull(pointer);
            Objects.requireNonNull(available);
            if (pointer.category() != com.zerored.gmie.source.SourceCatalog.Category.PUBLICATION || pointer.role().isPresent()) {
                throw new IllegalArgumentException("Invalid consumer availability pointer");
            }
        }

        public String reference() {
            return versionedSourceKey("consumer-availability-v1", consumer, version, ConsumerPolicy.targetKey(target),
                    assessmentId, pointer.revision().revisionId().key(), available.toString());
        }
    }
}

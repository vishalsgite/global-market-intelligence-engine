package com.zerored.gmie.acquisition;

import static com.zerored.gmie.acquisition.NewsReceipt.Outcome;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/** Rebuild a bounded round robin from the journal. Only accepted pages move a batch forward. */
final class NewsTraversal {
    record Turn(int batch, int page) { }
    private static final class Batch {
        int next = 1;
        int tries;
        long pages = -1;
        long total;
        boolean failed;
        boolean completed() { return pages >= 0 && next > pages; }
    }

    private final List<String> keys;
    private final NewsCycle.Config config;
    private final List<Batch> batches = new ArrayList<>();
    private final Set<String> seen = new HashSet<>();
    private final Set<String> exact = new HashSet<>();
    private final Set<String> revisions = new HashSet<>();
    private final Set<String> requested = new HashSet<>();
    private final Set<String> returned = new HashSet<>();
    private final Set<String> observed = new HashSet<>();
    private final List<NewsReceipt> receipts;
    private int cursor;
    private int deliveries;
    private Instant retryAt = Instant.MIN;

    NewsTraversal(List<String> keys, NewsCycle.Config config, String hash, List<NewsReceipt> receipts) {
        this.keys = keys;
        this.config = config;
        this.receipts = List.copyOf(receipts);
        for (int start = 0; start < keys.size(); start += config.batchSize()) batches.add(new Batch());
        for (var r : receipts) {
            var turn = new Turn(r.batch(), r.page());
            if (!hash.equals(r.planHash()) || !next().filter(turn::equals).isPresent() || r.checked().isBefore(retryAt)) {
                throw new IllegalArgumentException("Unreconciled news ledger");
            }
            var b = batches.get(r.batch());
            var group = group(r.batch());
            if (r.attempts() > 0) requested.addAll(group);
            deliveries += r.delivered();
            cursor = (r.batch() + 1) % batches.size();
            retryAt = r.retryAt().isAfter(r.checked()) ? r.retryAt() : r.checked();
            b.tries++;
            if (r.outcome() == Outcome.ACCEPTED) {
                var tags = r.returned().stream().map(keys::get).collect(java.util.stream.Collectors.toSet());
                var metadata = new ProviderPayloads.NewsPage(r.page(), config.pageSize(), r.pages(), r.records(),
                        r.delivered(), tags, true);
                if (r.attempts() == 0 || assess(turn, metadata, r.rows()) != Outcome.ACCEPTED) {
                    throw new IllegalArgumentException("Unreconciled news page");
                }
                returned.addAll(tags);
                for (var row : r.rows()) {
                    observed.add(keys.get(row.key()));
                    seen.add(row.association());
                    exact.add(row.exact());
                    if (!row.publisherRevision().isEmpty()) revisions.add(row.publisherRevision());
                }
                b.pages = r.pages();
                b.total = r.records();
                b.tries = 0;
                b.next++;
            } else if (r.outcome() != Outcome.RETRY || b.tries >= config.maxTries()) {
                b.failed = true;
            }
        }
    }

    private List<String> group(int batch) {
        int start = batch * config.batchSize();
        return keys.subList(start, Math.min(keys.size(), start + config.batchSize()));
    }

    Optional<Turn> next() {
        for (int i = 0; i < batches.size(); i++) {
            int index = (cursor + i) % batches.size();
            var batch = batches.get(index);
            if (!batch.failed && !batch.completed()) return Optional.of(new Turn(index, batch.next));
        }
        return Optional.empty();
    }

    Instant retryAt() { return retryAt; }

    Outcome assess(Turn turn, ProviderPayloads.NewsPage page, List<NewsReceipt.Row> rows) {
        var batch = batches.get(turn.batch());
        if (!page.consistent() || page.number() != turn.page() || page.size() != config.pageSize()
                || !group(turn.batch()).containsAll(page.returnedKeys()) || page.delivered() != rows.size()
                || batch.pages >= 0 && (batch.pages != page.totalPages() || batch.total != page.totalRecords())) {
            return Outcome.INCONSISTENT;
        }
        if (page.totalPages() > config.maxPages()) return Outcome.LIMIT;
        var local = new HashSet<String>();
        for (var row : rows) {
            if (!page.returnedKeys().contains(keys.get(row.key()))) return Outcome.INCONSISTENT;
            if (!local.add(row.association()) || seen.contains(row.association())) return Outcome.OVERLAP;
        }
        return Outcome.ACCEPTED;
    }

    NewsCycle.Coverage coverage() {
        var remaining = new ArrayList<NewsCycle.Obligation>();
        var unresolved = new HashSet<>(keys);
        var omitted = new HashSet<String>();
        var empty = new HashSet<String>();
        for (int i = 0; i < batches.size(); i++) {
            var b = batches.get(i);
            if (!b.completed()) {
                remaining.add(new NewsCycle.Obligation(i, b.next, b.failed));
                continue;
            }
            for (var key : group(i)) {
                if (!returned.contains(key)) omitted.add(key);
                else if (!observed.contains(key)) empty.add(key);
                else unresolved.remove(key);
            }
        }
        return new NewsCycle.Coverage(Set.copyOf(keys), Set.copyOf(requested), Set.copyOf(observed),
                Set.copyOf(empty), Set.copyOf(omitted), Set.copyOf(unresolved), List.copyOf(remaining),
                deliveries, exact.size(), seen.size(), revisions.size(), receipts);
    }
}

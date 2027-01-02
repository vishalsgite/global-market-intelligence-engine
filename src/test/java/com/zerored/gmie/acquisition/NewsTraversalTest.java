package com.zerored.gmie.acquisition;

import static com.zerored.gmie.acquisition.NewsReceipt.Outcome.*;
import static com.zerored.gmie.acquisition.ProviderAcquisition.State.*;
import static org.junit.jupiter.api.Assertions.*;

import com.zerored.gmie.acquisition.NewsCycle.Obligation;
import com.zerored.gmie.acquisition.NewsReceipt.Row;
import com.zerored.gmie.acquisition.NewsTraversal.Turn;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

class NewsTraversalTest {
    private static final Instant T = Instant.parse("2026-01-02T10:00:00Z");
    private static final List<String> KEYS = NewsUniverseTest.universe(T).keys();
    private static final String HASH = "a".repeat(64);
    private static final NewsCycle.Config CONFIG = new NewsCycle.Config(
            "fixture-news", 14, 2, 2, 2, Duration.ofMinutes(5));

    @Test
    void rejectsOverlapWithinAndAcrossPagesAndLocallyPlausibleMutatedTotals() {
        var first = page(0, 1, 3, row(0, 1), row(1, 2));
        var start = traversal();
        var initial = new Turn(0, 1);
        assertEquals(OVERLAP, start.assess(initial, metadata(1, 2, 3, 2), List.of(row(0, 1), row(0, 1))));
        assertEquals(LIMIT, start.assess(initial, metadata(1, 3, 5, 2), first.rows()));
        assertEquals(INCONSISTENT, start.assess(initial, metadata(1, 2, 3, 2), List.of(row(14, 8), row(1, 2))));

        var ledger = List.of(first, page(1, 1, 0), page(2, 1, 0), page(3, 1, 0));
        var traversal = new NewsTraversal(KEYS, CONFIG, HASH, ledger);
        var next = new Turn(0, 2);
        assertEquals(next, traversal.next().orElseThrow());
        var repeated = row(1, 2);
        assertEquals(OVERLAP, traversal.assess(next, metadata(2, 2, 3, 1), List.of(repeated)));
        var changed = metadata(2, 2, 4, 2);
        assertTrue(changed.consistent());
        assertEquals(INCONSISTENT, traversal.assess(next, changed, List.of(row(0, 3), row(1, 4))));
        assertEquals(INCONSISTENT, traversal.assess(next, metadata(2, 3, 5, 2), List.of(row(0, 3), row(1, 4))));
        assertEquals(ACCEPTED, traversal.assess(next, metadata(2, 2, 3, 1), List.of(row(0, 3))));
        assertEquals(next, traversal.next().orElseThrow());
        assertThrows(IllegalArgumentException.class, () -> traversal(first, ledger.get(1), ledger.get(2), ledger.get(3),
                page(0, 2, 3, repeated)));
    }

    @Test
    void replayChecksPlanRoundRobinPageAndAccountDelayBeforeResuming() {
        var first = retry(0, false);
        var pending = traversal(first);
        assertTrue(pending.coverage().requested().isEmpty());
        assertEquals(new Turn(1, 1), pending.next().orElseThrow());
        assertEquals(T.plusSeconds(1), pending.retryAt());
        var second = page(1, 1, 0);
        assertThrows(IllegalArgumentException.class, () -> traversal(second, first));
        assertThrows(IllegalArgumentException.class, () -> traversal(first, first));
        assertThrows(IllegalArgumentException.class, () -> traversal(first, page(1, 2, 3, row(14, 3))));
        assertThrows(IllegalArgumentException.class, () -> new NewsTraversal(KEYS, CONFIG, digest(1), List.of(first)));
        var early = new NewsReceipt(HASH, 1, 1, T.plusSeconds(1).minusNanos(1), 1,
                EMPTY_UNCONFIRMED, ACCEPTED, T.plusSeconds(1), 0, 0, 0, group(1), List.of());
        assertThrows(IllegalArgumentException.class, () -> traversal(first, early));
        var resumed = traversal(first, second, page(2, 1, 0), page(3, 1, 0));
        assertEquals(new Turn(0, 1), resumed.next().orElseThrow());
        assertEquals(List.of(new Obligation(0, 1, false)), resumed.coverage().remaining());
        assertEquals(Set.copyOf(KEYS.subList(14, 50)), resumed.coverage().requested());
    }

    @Test
    void replayCannotMoveTheCheckClockBackEvenWithAnEarlierRetryMarker() {
        var checked = new NewsReceipt(HASH, 0, 1, T.plusSeconds(2), 1, EMPTY_UNCONFIRMED, ACCEPTED, T,
                0, 0, 0, group(0), List.of());
        assertEquals(checked.checked(), traversal(checked).retryAt());
        assertThrows(IllegalArgumentException.class, () -> traversal(checked, page(1, 1, 0)));
    }

    @Test
    void repeatedProjectionAcrossTagsAndBatchesCountsOnePublisherRevision() {
        var tracker = traversal(page(0, 1, 2, row(0, 4), row(1, 4)), page(1, 1, 1, row(14, 4)),
                page(2, 1, 0), omitted(3));
        var result = tracker.coverage();
        assertTrue(tracker.next().isEmpty());
        assertTrue(result.paginationCompleted());
        assertEquals(3, result.deliveries());
        assertEquals(3, result.associations());
        assertEquals(1, result.distinctProjections());
        assertEquals(1, result.publisherRevisions());
        assertEquals(Set.of(KEYS.get(0), KEYS.get(1), KEYS.get(14)), result.observed());
        assertEquals(Set.copyOf(KEYS.subList(42, 50)), result.omitted());
        assertEquals(39, result.explicitEmpty().size());
        assertEquals(47, result.unresolved().size());
    }

    private enum Script { EMPTY, OMITTED, ONE, SPLIT, RECOVERED, EXHAUSTED, FAILED_TAIL }

    @Test
    void everyCombinationOfFourIndependentBatchScriptsMatchesTheCoverageOracle() {
        // Assemble the ledger by transposing independent batch scripts. No production turn, page arithmetic
        // or classification supplies the expected outcome. The last batch has only eight instruments.
        var scripts = Script.values();
        var fixtures = new ArrayList<List<List<NewsReceipt>>>();
        for (int batch = 0; batch < 4; batch++) {
            var choices = new ArrayList<List<NewsReceipt>>();
            for (var script : scripts) choices.add(script(batch, script));
            fixtures.add(choices);
        }
        // Seven possible histories per batch yield 7^4 = 2,401 ledgers and 15,092 receipt transitions.
        int transitions = 0;
        for (int variant = 0; variant < 2401; variant++) {
            var first = new ArrayList<NewsReceipt>();
            var second = new ArrayList<NewsReceipt>();
            var observed = new HashSet<String>();
            var empty = new HashSet<String>();
            var omitted = new HashSet<String>();
            var unresolved = new HashSet<>(KEYS);
            var remaining = new ArrayList<Obligation>();
            int code = variant;
            for (int batch = 0; batch < 4; batch++) {
                int choice = code % scripts.length;
                code /= scripts.length;
                var steps = fixtures.get(batch).get(choice);
                first.add(steps.getFirst());
                if (steps.size() == 2) second.add(steps.getLast());

                int start = batch * 14;
                var batchKeys = KEYS.subList(start, Math.min(start + 14, 50));
                switch (scripts[choice]) {
                    case EMPTY -> empty.addAll(batchKeys);
                    case OMITTED -> omitted.addAll(batchKeys);
                    case EXHAUSTED -> remaining.add(new Obligation(batch, 1, true));
                    case FAILED_TAIL -> {
                        observed.addAll(batchKeys.subList(0, 2));
                        remaining.add(new Obligation(batch, 2, true));
                    }
                    case ONE, RECOVERED, SPLIT -> {
                        int count = scripts[choice] == Script.SPLIT ? 3 : 1;
                        observed.addAll(batchKeys.subList(0, count));
                        unresolved.removeAll(batchKeys.subList(0, count));
                        empty.addAll(batchKeys.subList(count, batchKeys.size()));
                    }
                }
            }
            first.addAll(second);
            transitions += first.size();
            var replay = new NewsTraversal(KEYS, CONFIG, HASH, first);
            var result = replay.coverage();
            String label = "script " + variant;
            assertTrue(replay.next().isEmpty(), label);
            assertEquals(Set.copyOf(KEYS), result.expected(), label);
            assertEquals(Set.copyOf(KEYS), result.requested(), label);
            assertEquals(observed, result.observed(), label);
            assertEquals(empty, result.explicitEmpty(), label);
            assertEquals(omitted, result.omitted(), label);
            assertEquals(unresolved, result.unresolved(), label);
            assertEquals(remaining, result.remaining(), label);
            assertEquals(remaining.isEmpty(), result.paginationCompleted(), label);
            assertEquals(observed.size(), result.deliveries(), label);
            assertEquals(observed.size(), result.distinctProjections(), label);
            assertEquals(observed.size(), result.associations(), label);
            assertEquals(observed.size(), result.publisherRevisions(), label);
            assertEquals(first, result.receipts(), label);
        }
        assertEquals(15092, transitions);
    }

    private static List<NewsReceipt> script(int batch, Script script) {
        int key = 14 * batch;
        var one = row(key, key);
        var pair = page(batch, 1, 3, one, row(key + 1, key + 1));
        return switch (script) {
            case EMPTY -> List.of(page(batch, 1, 0));
            case OMITTED -> List.of(omitted(batch));
            case ONE -> List.of(page(batch, 1, 1, one));
            case SPLIT -> List.of(pair, page(batch, 2, 3, row(key + 2, key + 2)));
            case RECOVERED -> List.of(retry(batch, false), accepted(batch, 1, 1, 1, one));
            case EXHAUSTED -> List.of(retry(batch, false), retry(batch, true));
            case FAILED_TAIL -> {
                var at = T.plusSeconds(4 + batch);
                yield List.of(pair, new NewsReceipt(HASH, batch, 2, at, 1, REJECTED, FAILED, at,
                        0, 0, 0, List.of(), List.of()));
            }
        };
    }

    private static NewsTraversal traversal(NewsReceipt... ledger) {
        return new NewsTraversal(KEYS, CONFIG, HASH, List.of(ledger));
    }

    private static ProviderPayloads.NewsPage metadata(int number, int pages, int total, int delivered) {
        return new ProviderPayloads.NewsPage(number, 2, pages, total, delivered, Set.of(KEYS.get(0), KEYS.get(1)), true);
    }

    private static NewsReceipt omitted(int batch) {
        var at = T.plusSeconds(batch);
        return new NewsReceipt(HASH, batch, 1, at, 1, EMPTY_UNCONFIRMED, ACCEPTED, at,
                0, 0, 0, List.of(), List.of());
    }

    private static NewsReceipt retry(int batch, boolean second) {
        var at = T.plusSeconds(batch + (second ? 4 : 0));
        return new NewsReceipt(HASH, batch, 1, at, second ? 1 : 0, second ? TRANSIENT_FAILURE : BUSY, RETRY,
                at.plusSeconds(1), 0, 0, 0, List.of(), List.of());
    }

    private static NewsReceipt page(int batch, int page, int total, Row... rows) {
        return accepted(batch, page - 1, page, total, rows);
    }

    private static NewsReceipt accepted(int batch, int round, int page, int total, Row... rows) {
        var at = T.plusSeconds(batch + 4L * round);
        var state = total == 0 ? EMPTY_UNCONFIRMED : total > 2 ? PARTIAL : COMPLETE;
        return new NewsReceipt(HASH, batch, page, at, 1, state, ACCEPTED, at, total > 2 ? 2 : 1, total,
                rows.length, group(batch), List.of(rows));
    }

    private static List<Integer> group(int batch) {
        return IntStream.range(batch * 14, Math.min(50, batch * 14 + 14)).boxed().toList();
    }

    private static Row row(int tag, int story) {
        return new Row(tag, T.minusSeconds(1), T, digest(story), digest(100 + 100 * story + tag),
                digest(10000 + story), "", digest(20000 + story));
    }

    private static String digest(int value) {
        return "0".repeat(56) + HexFormat.of().toHexDigits(value);
    }
}

package com.zerored.gmie.acquisition;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

/** Retention-limited transport ledger. Key ordinals refer to a pinned ordered roster. No publisher text or URLs. */
public record NewsReceipt(String planHash, int batch, int page, Instant checked, int attempts,
                          ProviderAcquisition.State transport, Outcome outcome, Instant retryAt,
                          long pages, long records, int delivered, List<Integer> returned, List<Row> rows) {
    public enum Outcome { ACCEPTED, RETRY, FAILED, INCONSISTENT, OVERLAP, LIMIT, AMBIGUOUS }
    public record Row(int key, Instant published, Instant received, String exact, String association,
                      String originCandidate, String headlineCandidate, String publisherRevision) {
        public Row {
            Objects.requireNonNull(published);
            if (key < 0 || key >= 50 || published.isAfter(received)
                    || !digest(exact) || !digest(association) || !digest(originCandidate)
                    || !headlineCandidate.isEmpty() && !digest(headlineCandidate)
                    || !publisherRevision.isEmpty() && !digest(publisherRevision)) {
                throw new IllegalArgumentException("Invalid news delivery");
            }
        }
        @Override public String toString() { return "NewsRow[redacted]"; }
    }

    public NewsReceipt {
        Objects.requireNonNull(checked);
        Objects.requireNonNull(retryAt);
        Objects.requireNonNull(transport);
        Objects.requireNonNull(outcome);
        returned = List.copyOf(returned);
        rows = List.copyOf(rows);
        if (!digest(planHash) || batch < 0 || batch >= 50 || page < 1 || page > 100 || attempts < 0 || attempts > 4
                || pages < 0 || records < 0 || delivered < 0 || delivered > 512 || returned.size() > 30
                || returned.stream().anyMatch(i -> i < 0 || i >= 50) || rows.size() > 100
                || rows.stream().anyMatch(row -> row.received().isAfter(checked))
                || outcome == Outcome.ACCEPTED && delivered != rows.size()) {
            throw new IllegalArgumentException("Invalid news receipt");
        }
    }

    private static boolean digest(String value) { return value.matches("[a-f0-9]{64}"); }

    @Override public String toString() {
        return "NewsReceipt[batch=" + batch + ", page=" + page + ", outcome=" + outcome + "]";
    }
}

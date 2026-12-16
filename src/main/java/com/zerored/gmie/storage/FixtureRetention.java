package com.zerored.gmie.storage;

import com.zerored.gmie.policy.Entitlement;
import com.zerored.gmie.policy.Entitlement.Decision;
import com.zerored.gmie.policy.Entitlement.Destination;
import com.zerored.gmie.policy.Entitlement.Operation;
import com.zerored.gmie.storage.JournalRequest.Policy;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

/** Keeps policy evaluation and PostgreSQL storage time separate. */
final class FixtureRetention {
    record Rights(Decision normalized, Decision historical) {
        boolean allowed() {
            return normalized.allowed() && historical.allowed();
        }

        Instant deadline(Instant storageTime, Duration configured) {
            var bound = storageTime.plus(minimum(window(normalized, configured), window(historical, configured)));
            return earlier(earlier(bound, grantsExpire(normalized)), grantsExpire(historical));
        }
    }

    static Rights rights(Policy policy, Duration configured) {
        return new Rights(permission(policy, Operation.NORMALIZED_RETENTION, configured),
                permission(policy, Operation.HISTORICAL_RETENTION, configured));
    }

    static Decision permission(Policy policy, Operation operation, Duration configured) {
        var scope = policy.scope(operation, Destination.FIXTURE_STORAGE);
        var trial = policy.rights().evaluate(new Entitlement.Request(scope, Optional.of(Duration.ZERO)));
        if (!trial.allowed()) {
            return trial;
        }
        return policy.rights().evaluate(new Entitlement.Request(scope, Optional.of(window(trial, configured))));
    }

    private static Duration window(Decision decision, Duration configured) {
        return decision.evidence().stream().filter(grant -> decision.evaluatedAt().isBefore(grant.expiresAt()))
                .flatMap(grant -> grant.conditions().stream()).filter(Entitlement.MaximumRetention.class::isInstance)
                .map(Entitlement.MaximumRetention.class::cast).map(Entitlement.MaximumRetention::duration)
                .reduce(configured, FixtureRetention::minimum);
    }

    static Instant grantsExpire(Decision decision) {
        return decision.evidence().stream().filter(grant -> decision.evaluatedAt().isBefore(grant.expiresAt()))
                .map(Entitlement.Grant::expiresAt).min(Instant::compareTo).orElseThrow();
    }

    static Instant earlier(Instant a, Instant b) {
        return a.isBefore(b) ? a : b;
    }

    private static Duration minimum(Duration a, Duration b) {
        return a.compareTo(b) < 0 ? a : b;
    }

    static Instant storageNow(Connection connection) throws SQLException {
        try (var statement = connection.createStatement(); var row = statement.executeQuery("SELECT fixture_now_ns()")) {
            row.next();
            return instant(row.getBigDecimal(1));
        }
    }

    static Instant instant(BigDecimal nanos) {
        var seconds = nanos.divideToIntegralValue(BigDecimal.valueOf(1_000_000_000L));
        return Instant.ofEpochSecond(seconds.longValueExact(), nanos.subtract(seconds.scaleByPowerOfTen(9)).longValueExact());
    }

    private FixtureRetention() { }
}

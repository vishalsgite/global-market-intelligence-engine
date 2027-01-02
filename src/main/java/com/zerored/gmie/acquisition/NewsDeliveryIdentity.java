package com.zerored.gmie.acquisition;

import java.net.URI;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.text.Normalizer;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.StringJoiner;

/**
 * B005 keys within an authorized dataset and field projection. Only exact equality identifies a redelivery
 * of the visible fields. Neither candidate proves a common article, original publisher, revision or event.
 */
public record NewsDeliveryIdentity(String exact, String association, String originCandidate, Optional<String> headlineCandidate) {
    private static final Set<String> CAMPAIGN_PARAMETERS = Set.of("utm_source", "utm_medium", "utm_campaign",
            "utm_term", "utm_content");

    /** The caller must establish current field, derivation and fingerprint rights before entering here. */
    static NewsDeliveryIdentity of(ProviderPayloads.News news) {
        var exact = digest("exact", news.document().toString(), news.published().toString(),
                news.headline().orElse(null), news.summary().orElse(null));
        return new NewsDeliveryIdentity(exact, digest("association", exact, news.instrumentTag()),
                digest("url", candidateUrl(news.document())),
                news.headline().map(value -> digest("headline",
                        Normalizer.normalize(value.strip(), Normalizer.Form.NFC).replaceAll(" +", " ").toLowerCase(Locale.ROOT))));
    }

    // Keep raw path, query order, repeated keys, escaped characters and fragment. Never request the result.
    private static String candidateUrl(URI uri) {
        var result = new StringBuilder("https://").append(uri.getHost().toLowerCase(Locale.ROOT)).append(uri.getRawPath());
        if (uri.getRawQuery() != null) {
            var query = new StringJoiner("&", "?", "").setEmptyValue("");
            for (var parameter : uri.getRawQuery().split("&", -1)) {
                int equals = parameter.indexOf('=');
                if (equals < 1 || !CAMPAIGN_PARAMETERS.contains(parameter.substring(0, equals))) query.add(parameter);
            }
            result.append(query);
        }
        if (uri.getRawFragment() != null) result.append('#').append(uri.getRawFragment());
        return result.toString();
    }

    private static String digest(String purpose, String... fields) {
        try {
            var digest = MessageDigest.getInstance("SHA-256");
            digest.update(("upstox-instrument-news-v2." + purpose + ".v1").getBytes(StandardCharsets.UTF_8));
            var length = ByteBuffer.allocate(Integer.BYTES);
            for (var field : fields) {
                var bytes = field == null ? null : field.getBytes(StandardCharsets.UTF_8);
                digest.update(length.putInt(0, bytes == null ? -1 : bytes.length).array());
                if (bytes != null) digest.update(bytes);
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException unavailable) {
            throw new IllegalStateException("SHA-256 unavailable", unavailable);
        }
    }

    @Override public String toString() { return "NewsDeliveryIdentity[redacted]"; }
}

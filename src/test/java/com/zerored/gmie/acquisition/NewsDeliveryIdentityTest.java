package com.zerored.gmie.acquisition;

import static com.zerored.gmie.acquisition.ProviderAcquisition.State.*;
import static com.zerored.gmie.acquisition.ProviderAcquisitionTest.NOW;
import static com.zerored.gmie.acquisition.ProviderAcquisitionTest.json;
import static org.junit.jupiter.api.Assertions.*;

import java.time.Duration;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class NewsDeliveryIdentityTest {
    private static final ProviderPayloads.TextPermissions BOTH = new ProviderPayloads.TextPermissions(true, true);
    private static final NewsUniverse UNIVERSE = NewsUniverseTest.universe(NOW);
    private static final ProviderRequest FIRST = request(1, 1);
    private static final String A = FIRST.keys().getFirst();
    private static final String B = request(2, 1).keys().getLast();
    private static final String URL = "https://example.invalid/story?id=4";
    private static final long PUBLISHED = NOW.minusMillis(123).toEpochMilli();
    private static final String ARTICLE = """
            {"heading":"Invented 5%% change","summary":"Invented details","thumbnail":"https://example.invalid/image",
             "article_link":"%s","published_time":%d}
            """.formatted(URL, PUBLISHED).strip();

    @Test
    void completePageArithmeticIsIndependentOfRemainingPagesAndKeyCoverage() {
        var first = decode(FIRST, page(group(A, ARTICLE, ARTICLE.replace("id=4", "id=6")), 1, 2, 3));
        assertEquals(PARTIAL, first.state());
        var info = first.newsPage().orElseThrow();
        assertTrue(info.consistent());
        assertEquals(2, info.delivered());
        assertEquals(Set.of(A), info.returnedKeys());
        assertFalse(info.toString().contains(A));
        assertThrows(UnsupportedOperationException.class, () -> info.returnedKeys().add(B));
        var last = decode(request(1, 2), page(group(A, ARTICLE), 2, 2, 3));
        assertEquals(PARTIAL, last.state());
        assertTrue(last.newsPage().orElseThrow().consistent());
        var missing = decode(request(2, 1), page(group(A, ARTICLE), 1, 1, 1));
        assertEquals(PARTIAL, missing.state());
        assertTrue(missing.newsPage().orElseThrow().consistent());
        assertEquals(Set.of(A), missing.newsPage().orElseThrow().returnedKeys());
    }

    @Test
    void wrongTotalsTruncationAndDuplicateRowsCannotCompleteAPage() {
        for (var data : List.of(page(group(A, ARTICLE), 1, 2, 3), page(group(A, ARTICLE), 1, 1, 3),
                page(group(A, ARTICLE), 1, 3, 1), page(group(A, ARTICLE), 1, 1, Long.MAX_VALUE))) {
            var decoded = decode(FIRST, data);
            assertEquals(PARTIAL, decoded.state());
            assertFalse(decoded.newsPage().orElseThrow().consistentTotals());
            assertFalse(decoded.newsPage().orElseThrow().consistent());
        }
        var repeated = decode(FIRST, page(group(A, ARTICLE, ARTICLE), 1, 2, 4));
        assertTrue(repeated.newsPage().orElseThrow().consistentTotals());
        assertFalse(repeated.newsPage().orElseThrow().consistent());
        assertEquals(1, repeated.items().size());
        invalid(FIRST, page(group(A, ARTICLE), 1, 0, 0));
        invalid(request(1, 2), page("", 2, 0, 0));
    }

    @Test
    void emptyGroupsAndAbsentGroupsRemainUnconfirmed() {
        for (int pages : List.of(0, 1)) {
            var absent = decode(FIRST, page("", 1, pages, 0));
            var empty = decode(FIRST, page(group(A), 1, pages, 0));
            assertEquals(EMPTY_UNCONFIRMED, absent.state());
            assertEquals(EMPTY_UNCONFIRMED, empty.state());
            assertEquals(Set.of(), absent.newsPage().orElseThrow().returnedKeys());
            assertEquals(Set.of(A), empty.newsPage().orElseThrow().returnedKeys());
        }
    }

    @Test
    void millisecondsSurviveAndSevenDayBoundaryCannotBeExtended() {
        var limit = NOW.minus(Duration.ofDays(7)).toEpochMilli();
        for (var accepted : List.of(limit, PUBLISHED, NOW.toEpochMilli())) {
            var response = decode(FIRST, one(ARTICLE.replace(Long.toString(PUBLISHED), Long.toString(accepted))));
            assertEquals(COMPLETE, response.state());
            assertEquals(accepted, response.items().getFirst().sourceTime().orElseThrow().toEpochMilli());
        }
        for (var rejected : List.of(limit - 1, NOW.toEpochMilli() + 1, NOW.getEpochSecond())) {
            var response = decode(FIRST, one(ARTICLE.replace(Long.toString(PUBLISHED), Long.toString(rejected))));
            assertEquals(PARTIAL, response.state());
            assertFalse(response.newsPage().orElseThrow().consistent());
            assertTrue(response.items().isEmpty());
        }
    }

    @Test
    void malformedFieldsUnauthorizedKeysAndSchemaDriftAreWithheld() {
        var valid = one(ARTICLE);
        for (var invalid : List.of(valid.replace(A, B), valid.replace("\"heading\":", "\"heading\":\"X\",\"heading\":"),
                valid.replace(Long.toString(PUBLISHED), PUBLISHED + ".01"), valid.replace(URL, "https://user@example.invalid/a"),
                valid.replace("thumbnail", "publisher"), valid.replace("Invented details", "\\uD800"),
                valid.replace("\"status\":", "\"other\":1,\"status\":"),
                valid.replace("\"page\":", "\"other\":1,\"page\":"),
                valid.replace("\"page_number\":1", "\"other\":1,\"page_number\":1"),
                valid.replace("\"page_size\":2", "\"page_size\":3"))) {
            invalid(FIRST, invalid);
        }
    }

    @Test
    void repeatedDeliveryAcrossTagsIsOneProjectionWithTwoDistinctAssociations() {
        var response = decode(request(2, 1), page(group(A, ARTICLE) + "," + group(B, ARTICLE), 1, 1, 2));
        assertEquals(2, response.items().size());
        var news = (ProviderPayloads.News) response.items().getFirst();
        var first = NewsDeliveryIdentity.of(news);
        var second = NewsDeliveryIdentity.of((ProviderPayloads.News) response.items().getLast());
        var later = NewsDeliveryIdentity.of(new ProviderPayloads.News(A, news.document(), news.published(),
                news.headline(), news.summary(), NOW.plusSeconds(3)));
        assertEquals(first, later);
        assertEquals(first.exact(), second.exact());
        assertNotEquals(first.association(), second.association());
        assertFalse(first.toString().contains(first.exact()));
        assertFalse(news.toString().contains(URL));
        assertFalse(news.toString().contains("Invented"));
        var ambiguous = decode(request(2, 1), page(group(A, ARTICLE) + "," + group(B, ARTICLE), 1, 1, 1));
        assertFalse(ambiguous.newsPage().orElseThrow().consistent());
        assertEquals(PARTIAL, ambiguous.state());
    }

    @Test
    void noHiddenTextIsUsedForIdentityAndHeadingAndSummaryAreIndependent() {
        var full = identity(ARTICLE, BOTH);
        var metadata = new ProviderPayloads.TextPermissions(false, false);
        var key = identity(ARTICLE, metadata);
        assertEquals(key, identity(ARTICLE.replace("Invented", "Changed"), metadata));
        assertTrue(key.headlineCandidate().isEmpty());
        assertNotEquals(full.exact(), key.exact());
        var heading = identity(ARTICLE, new ProviderPayloads.TextPermissions(true, false));
        var summary = identity(ARTICLE, new ProviderPayloads.TextPermissions(false, true));
        assertTrue(summary.headlineCandidate().isEmpty());
        assertEquals(full.headlineCandidate(), heading.headlineCandidate());
        assertEquals(4, Set.of(full.exact(), key.exact(), heading.exact(), summary.exact()).size());
        assertNotEquals(full.exact(), identity(ARTICLE.replace("Invented details", "Changed"), BOTH).exact());
        assertNotEquals(full.exact(), identity(ARTICLE.replace(Long.toString(PUBLISHED), Long.toString(PUBLISHED - 1)), BOTH).exact());
    }

    @Test
    void candidateSimilarityNeverCollapsesChangedContentOrRawUrls() {
        var original = identity(ARTICLE, BOTH);
        for (String variant : List.of(ARTICLE.replace(URL, URL + "&utm_campaign=a"),
                ARTICLE.replace("example.invalid", "Example.invalid"),
                ARTICLE.replace("Invented 5", "INVENTED  5"))) {
            var changed = identity(variant, BOTH);
            assertEquals(original.originCandidate(), changed.originCandidate());
            assertEquals(original.headlineCandidate(), changed.headlineCandidate());
            assertNotEquals(original.exact(), changed.exact());
        }
        for (String suffix : List.of("&source=b", "&utm_unknown=a", "&id=4", "#correction")) {
            var changed = identity(ARTICLE.replace(URL, URL + suffix), BOTH);
            assertNotEquals(original.originCandidate(), changed.originCandidate());
        }
        assertNotEquals(original.headlineCandidate(), identity(ARTICLE.replace("5%", "-5%"), BOTH).headlineCandidate());
        var pair = decode(FIRST, page(group(A, ARTICLE, ARTICLE.replace("example.invalid", "Example.invalid")), 1, 1, 2));
        assertEquals(2, pair.items().size());
    }

    private static NewsDeliveryIdentity identity(String article, ProviderPayloads.TextPermissions fields) {
        var decoded = ProviderPayloads.decode(FIRST, json(one(article)), 10, NOW, fields);
        return NewsDeliveryIdentity.of((ProviderPayloads.News) decoded.items().getFirst());
    }

    private static ProviderRequest request(int keys, int page) {
        return UNIVERSE.page(keys, page, 2, NOW).orElseThrow().getFirst();
    }

    private static void invalid(ProviderRequest request, String response) {
        assertThrows(ProviderPayloads.InvalidPayload.class, () -> decode(request, response));
    }

    private static ProviderPayloads.Decoded decode(ProviderRequest request, String response) {
        return ProviderPayloads.decode(request, json(response), 10, NOW, BOTH);
    }

    private static String one(String article) { return page(group(A, article), 1, 1, 1); }

    private static String group(String tag, String... rows) {
        return "\"%s\":[%s]".formatted(tag, String.join(",", rows));
    }

    private static String page(String data, int number, int pages, long count) {
        return """
                {"status":"success","data":{%s},
                 "metadata":{"page":{"page_number":%d,"page_size":2,"total_records":%d,"total_pages":%d}}}
                """.formatted(data, number, count, pages);
    }
}

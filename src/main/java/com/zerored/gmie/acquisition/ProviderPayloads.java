package com.zerored.gmie.acquisition;

import static com.zerored.gmie.acquisition.ProviderAcquisition.State;

import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.net.URI;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import org.w3c.dom.Element;
import org.xml.sax.SAXParseException;
import org.xml.sax.helpers.DefaultHandler;

/** Narrow wire schemas. These fields alone confer no publisher, basis, session or revision authority. */
public final class ProviderPayloads {
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS, DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
            .build();
    // Other documented V3 fields (depth, auction, etc.) confer no evidence and are never projected.
    private static final Set<String> QUOTE_FIELDS = Set.of("instrument_token", "symbol", "last_price",
            "last_trade_time", "timestamp", "prev_close_price", "volume", "oi", "ohlc", "depth",
            "average_price", "net_change", "total_buy_quantity", "total_sell_quantity", "lower_circuit_limit",
            "upper_circuit_limit", "oi_day_high", "oi_day_low", "year_high", "year_low", "previous_oi",
            "indicative_equilibrium_price", "reference_price", "indicative_equilibrium_quantity",
            "indicative_imbalance_quantity_total", "indicative_imbalance_quantity_market", "cas_eligible");
    private static final Set<String> OHLC_FIELDS = Set.of("open", "high", "low", "close", "volume", "ts");
    private static final Set<String> NEWS_FIELDS = Set.of("heading", "summary", "thumbnail", "article_link", "published_time");

    private ProviderPayloads() { }

    public sealed interface Item permits GlobalMaster, Quote, Candle, News, Publication {
        Optional<Instant> sourceTime();
        Instant received();
    }

    /** An in-session quote component. Its close is neither a settled candle nor a previous-session close. */
    public record Ohlc(BigDecimal open, BigDecimal high, BigDecimal low, BigDecimal close,
            Optional<BigDecimal> volume, Optional<Instant> start) { }

    public record Quote(String instrument, BigDecimal value, Optional<Instant> lastTrade, Optional<Instant> generated,
            Optional<BigDecimal> previousClose, Instant received, Optional<String> symbol, Optional<BigDecimal> volume,
            Optional<BigDecimal> openInterest, Optional<Ohlc> ohlc) implements Item {
        public Quote(String instrument, BigDecimal value, Optional<Instant> lastTrade, Optional<Instant> generated,
                Optional<BigDecimal> previousClose, Instant received) {
            this(instrument, value, lastTrade, generated, previousClose, received,
                    Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty());
        }
        @Override public Optional<Instant> sourceTime() { return lastTrade; }
    }

    public record Candle(String instrument, OffsetDateTime start, BigDecimal open, BigDecimal high, BigDecimal low,
            BigDecimal close, Optional<BigDecimal> volume, Optional<BigDecimal> openInterest, Instant received) implements Item {
        @Override public Optional<Instant> sourceTime() { return Optional.of(start.toInstant()); }
    }

    public record News(String instrumentTag, URI document, Instant published, Optional<String> headline, Optional<String> summary,
            Instant received) implements Item {
        @Override public Optional<Instant> sourceTime() { return Optional.of(published); }
        @Override public String toString() { return "ProviderNews[published=" + published + "]"; }
    }

    /** Page-local checks only. Returned keys include explicitly empty groups. No assertion of issuer or story coverage. */
    public record NewsPage(int number, int size, long totalPages, long totalRecords, int delivered,
            Set<String> returnedKeys, boolean consistent) {
        public NewsPage {
            returnedKeys = Set.copyOf(returnedKeys);
            consistent &= totalsMatch(number, size, totalPages, totalRecords, delivered);
        }

        public boolean consistentTotals() {
            return totalsMatch(number, size, totalPages, totalRecords, delivered);
        }

        private static boolean totalsMatch(int number, int size, long pages, long records, int delivered) {
            if (records == 0) return number == 1 && (pages == 0 || pages == 1) && delivered == 0;
            // A grouped response may count tags differently. Require positive evidence before accepting a full page.
            return number >= 1 && size >= 1 && records > 0 && number <= pages
                    && pages == 1 + (records - 1) / size
                    && delivered == Math.min(size, records - (long) (number - 1) * size);
        }

        @Override public String toString() { return "NewsPage[number=" + number + ", consistent=" + consistent + "]"; }
    }

    public record Publication(ProviderRequest.Product source, Optional<String> guid, URI document,
            Optional<Instant> published, Instant received) implements Item {
        @Override public Optional<Instant> sourceTime() { return published; }
        @Override public String toString() { return "ProviderPublication[source=" + source + "]"; }
    }

    /** Legacy API rows have no publication or revision identity and cannot themselves qualify as headline releases. */
    public record LegacyCpiRow(java.time.YearMonth period, String geography, String population, String group,
            Optional<String> subgroup, Optional<BigDecimal> index, Optional<BigDecimal> inflation, String stage) { }

    public static Optional<List<LegacyCpiRow>> readInventedLegacyCpiRows(byte[] bytes, int maximum) {
        if (bytes.length > 1_048_576 || maximum < 1 || maximum > 512) return Optional.empty();
        try {
            var rows = array(object(JSON.readTree(bytes)).path("data"), maximum);
            var result = new ArrayList<LegacyCpiRow>();
            for (var row : rows) {
                var year = Math.toIntExact(integer(row.path("year")));
                var month = java.time.Month.valueOf(text(row.path("month"), 12).toUpperCase(Locale.ROOT));
                var stage = text(row.path("status"), 1);
                if (!Set.of("P", "F").contains(stage) || year < 1900 || year > 2200) throw new InvalidPayload();
                result.add(new LegacyCpiRow(java.time.YearMonth.of(year, month), text(row.path("state"), 100),
                        text(row.path("sector"), 40), text(row.path("group"), 120), optionalText(row.path("subgroup"), 120),
                        optionalNumber(row.path("index")), optionalNumber(row.path("inflation")), stage));
            }
            return Optional.of(List.copyOf(result));
        } catch (RuntimeException invalid) {
            return Optional.empty();
        }
    }

    record Decoded(State state, List<Item> items, Instant received, Optional<NewsPage> newsPage) {
        Decoded {
            items = List.copyOf(items);
        }
        Decoded(State state, List<Item> items, Instant received) {
            this(state, items, received, Optional.empty());
        }
    }
    static final class InvalidPayload extends RuntimeException { }
    record TextPermissions(boolean headline, boolean summary) { }

    static Decoded decode(ProviderRequest request, ProviderAcquisition.WireResponse response, int maximum, Instant received,
            TextPermissions textPermissions) {
        var media = response.contentType().split(";", 2)[0].strip().toLowerCase(Locale.ROOT);
        try {
            if (request.product().rss()) {
                if (!Set.of("application/rss+xml", "application/xml", "text/xml").contains(media)) throw new InvalidPayload();
                return feed(request, response.body(), maximum, received);
            }
            if (request.product() == ProviderRequest.Product.UPSTOX_GLOBAL_MASTER) {
                if (!Set.of("application/gzip", "application/x-gzip", "application/octet-stream").contains(media)) {
                    throw new InvalidPayload();
                }
                var master = GlobalMaster.decode(response.body(), 1_048_576, maximum, received);
                return batch(List.of(master), false, received);
            }
            if (!media.equals("application/json")) throw new InvalidPayload();
            var envelope = object(JSON.readTree(response.body()));
            if (!text(envelope.path("status"), 16).equals("success")) throw new InvalidPayload();
            var data = object(envelope.path("data"));
            if (request.product().category == com.zerored.gmie.source.SourceCatalog.Category.MARKET && envelope.size() != 2) {
                throw new InvalidPayload();
            }
            return switch (request.product()) {
                case UPSTOX_GLOBAL_QUOTE -> quotes(request, data, maximum, received);
                case UPSTOX_GLOBAL_HISTORY, UPSTOX_GLOBAL_INTRADAY -> {
                    if (data.size() != 1) throw new InvalidPayload();
                    yield history(request, array(data.path("candles"), maximum), received);
                }
                case UPSTOX_INSTRUMENT_NEWS -> news(request, envelope, data, maximum, received, textPermissions);
                default -> throw new InvalidPayload();
            };
        } catch (Exception unsupported) {
            // Jackson, URI, XML and time exceptions can contain source text. Expose only a closed reason.
            throw new InvalidPayload();
        }
    }

    private static Decoded quotes(ProviderRequest request, JsonNode data, int maximum, Instant receipt) {
        if (data.size() > maximum) throw new InvalidPayload();
        var output = new ArrayList<Item>();
        var seen = new HashSet<String>();
        boolean partial = false;
        for (var entry : data.properties()) {
            var row = object(entry.getValue());
            String instrument = text(row.path("instrument_token"), 100);
            if (!request.keys().contains(instrument) || !seen.add(instrument)
                    || !QUOTE_FIELDS.containsAll(row.propertyNames())) throw new InvalidPayload();
            // Reject explicit contradictory global keys. Opaque display labels never supply identity.
            if ((entry.getKey().startsWith("GLOBAL_INDEX:") || entry.getKey().startsWith("GLOBAL_INDICATOR:"))
                    && !entry.getKey().equals(instrument.replace('|', ':'))) {
                throw new InvalidPayload();
            }
            try {
                var lastTrade = optionalText(row.path("last_trade_time"), 24).map(ProviderPayloads::millis);
                var generated = optionalText(row.path("timestamp"), 42).map(ProviderPayloads::timestamp).map(OffsetDateTime::toInstant);
                if (lastTrade.filter(value -> value.isAfter(generated.orElse(receipt))).isPresent()
                        || generated.filter(value -> value.isAfter(receipt)).isPresent()) throw new InvalidPayload();
                var previous = row.path("prev_close_price");
                output.add(new Quote(instrument, price(row.path("last_price")), lastTrade, generated,
                        previous.isMissingNode() || previous.isNull() ? Optional.empty() : Optional.of(price(previous)),
                        receipt, optionalText(row.path("symbol"), 100), count(row.path("volume")), count(row.path("oi")),
                        ohlc(row.path("ohlc"), generated.orElse(receipt))));
                partial |= lastTrade.isEmpty() || generated.isEmpty();
            } catch (RuntimeException invalid) {
                partial = true;
            }
        }
        return batch(output, partial || !data.isEmpty() && seen.size() != request.keys().size(), receipt);
    }

    private static Optional<Ohlc> ohlc(JsonNode row, Instant latest) {
        if (row.isMissingNode() || row.isNull()) return Optional.empty();
        if (!OHLC_FIELDS.containsAll(object(row).propertyNames())) throw new InvalidPayload();
        var open = price(row.path("open"));
        var high = price(row.path("high"));
        var low = price(row.path("low"));
        var close = price(row.path("close"));
        validateRange(open, high, low, close);
        var ts = row.path("ts");
        Optional<Instant> start = ts.isMissingNode() || ts.isNull() ? Optional.empty()
                : Optional.of(millis(Long.toString(integer(ts))));
        if (start.filter(time -> time.isAfter(latest)).isPresent()) throw new InvalidPayload();
        return Optional.of(new Ohlc(open, high, low, close, count(row.path("volume")), start));
    }

    private static Decoded history(ProviderRequest request, JsonNode rows, Instant receipt) {
        var output = new ArrayList<Item>();
        var seen = new HashSet<Instant>();
        boolean partial = false;
        for (var row : rows) {
            if (!row.isArray() || row.size() != 7) throw new InvalidPayload();
            var start = timestamp(text(row.get(0), 42));
            if (!seen.add(start.toInstant())) throw new InvalidPayload();
            boolean minute = request.product() == ProviderRequest.Product.UPSTOX_GLOBAL_INTRADAY;
            if (start.toLocalDate().isBefore(request.from().orElseThrow()) || start.toLocalDate().isAfter(request.through().orElseThrow())
                    || start.toInstant().isAfter(receipt)
                    || minute && (start.getSecond() != 0 || start.getNano() != 0 || start.plusMinutes(1).toInstant().isAfter(receipt)
                        || !start.toLocalDate().equals(receipt.atOffset(start.getOffset()).toLocalDate()))) {
                partial = true;
                continue;
            }
            var open = price(row.get(1));
            var high = price(row.get(2));
            var low = price(row.get(3));
            var close = price(row.get(4));
            validateRange(open, high, low, close);
            output.add(new Candle(request.keys().getFirst(), start, open, high, low, close, count(row.get(5)), count(row.get(6)), receipt));
        }
        return batch(output, partial, receipt);
    }

    private static void validateRange(BigDecimal open, BigDecimal high, BigDecimal low, BigDecimal close) {
        if (high.compareTo(open.max(close)) < 0 || low.compareTo(open.min(close)) > 0) throw new InvalidPayload();
    }

    private static OffsetDateTime timestamp(String value) {
        if (value.endsWith("-00:00")) throw new InvalidPayload();
        return OffsetDateTime.parse(value);
    }

    /** Exact intersection of the observation limit and the journal's NUMERIC(38,18). Never round a source price. */
    private static BigDecimal price(JsonNode node) {
        if (!node.isNumber()) throw new InvalidPayload();
        var value = node.decimalValue();
        if (value.precision() > 30 || Math.abs((long) value.scale()) > 18 || value.precision() - value.scale() > 20) {
            throw new InvalidPayload();
        }
        return value;
    }

    private static Decoded news(ProviderRequest request, JsonNode envelope, JsonNode data, int maximum, Instant receipt,
            TextPermissions fields) {
        var metadata = object(envelope.path("metadata"));
        var page = object(metadata.path("page"));
        if (envelope.size() != 3 || metadata.size() != 1 || page.size() != 4) throw new InvalidPayload();
        if (integer(page.path("page_number")) != request.page() || integer(page.path("page_size")) != request.pageSize()) throw new InvalidPayload();
        var totalPages = integer(page.path("total_pages"));
        var totalRecords = integer(page.path("total_records"));
        if (totalPages < 0 || totalRecords < 0 || request.page() > Math.max(totalPages, 1)
                || totalRecords > 0 && totalPages == 0
                || data.size() > request.keys().size()) throw new InvalidPayload();
        var output = new ArrayList<Item>();
        // Raw URL spelling matters here. URI.equals can collapse distinct wire representations.
        record Row(String tag, String url, Instant published, Optional<String> heading, Optional<String> summary) { }
        var seen = new HashSet<Row>();
        var oldest = receipt.minus(java.time.Duration.ofDays(7));
        int delivered = 0;
        for (var entry : data.properties()) {
            var key = entry.getKey();
            if (!request.keys().contains(key)) throw new InvalidPayload();
            for (var row : array(entry.getValue(), maximum)) {
                if (++delivered > maximum || !NEWS_FIELDS.containsAll(object(row).propertyNames())) throw new InvalidPayload();
                var time = Instant.ofEpochMilli(integer(row.path("published_time")));
                if (time.isAfter(receipt) || time.isBefore(oldest)) continue;
                var url = newsText(row.path("article_link"), 1024);
                var heading = fields.headline() ? Optional.of(newsText(row.path("heading"), 512)) : Optional.<String>empty();
                var summary = fields.summary() && row.hasNonNull("summary")
                        ? Optional.of(newsText(row.path("summary"), 4096)) : Optional.<String>empty();
                if (seen.add(new Row(key, url, time, heading, summary))) {
                    output.add(new News(key, link(url), time, heading, summary, receipt));
                }
            }
        }
        if (totalRecords == 0 && delivered > 0) throw new InvalidPayload();
        var info = new NewsPage(request.page(), request.pageSize(), totalPages, totalRecords, delivered,
                Set.copyOf(data.propertyNames()), delivered == output.size());
        boolean partial = totalPages > 1 || !info.consistent() || !data.isEmpty() && data.size() != request.keys().size();
        return new Decoded(partial ? State.PARTIAL : output.isEmpty() ? State.EMPTY_UNCONFIRMED : State.COMPLETE,
                output, receipt, Optional.of(info));
    }

    private static String newsText(JsonNode node, int maximum) {
        var value = text(node, maximum);
        // UTF-8 encoding replaces unpaired surrogates, which would make distinct inputs share an exact key.
        if (value.codePoints().anyMatch(c -> Character.getType(c) == Character.SURROGATE)) throw new InvalidPayload();
        return value;
    }

    private static Decoded feed(ProviderRequest request, byte[] body, int maximum, Instant receipt) throws Exception {
        var factory = DocumentBuilderFactory.newInstance();
        factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
        factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
        factory.setXIncludeAware(false);
        factory.setExpandEntityReferences(false);
        var builder = factory.newDocumentBuilder();
        builder.setErrorHandler(new DefaultHandler() {
            @Override public void error(SAXParseException error) throws SAXParseException { throw error; }
            @Override public void fatalError(SAXParseException error) throws SAXParseException { throw error; }
        });
        var root = builder.parse(new ByteArrayInputStream(body)).getDocumentElement();
        if (!root.getTagName().equals("rss") || !root.getAttribute("version").equals("2.0")) throw new InvalidPayload();
        var channel = child(root, "channel").orElseThrow(InvalidPayload::new);
        var records = new ArrayList<Item>();
        var seen = new HashSet<Publication>();
        boolean partial = false;
        int scanned = 0;
        for (var node = channel.getFirstChild(); node != null; node = node.getNextSibling()) {
            if (!(node instanceof Element row) || !row.getTagName().equals("item")) continue;
            if (++scanned > maximum) throw new InvalidPayload();
            try {
                var document = link(content(row, "link", 1024).orElseThrow(InvalidPayload::new));
                var time = content(row, "pubDate", 60).filter(value -> value.matches(".*[0-9]{2}:[0-9]{2}:[0-9]{2} .*"))
                        .map(value -> ZonedDateTime.parse(value, DateTimeFormatter.RFC_1123_DATE_TIME)).map(ZonedDateTime::toInstant);
                if (!publicationHost(request.product(), document) || time.filter(value -> value.isAfter(receipt)).isPresent()) {
                    throw new InvalidPayload();
                }
                var pub = new Publication(request.product(), content(row, "guid", 1024), document, time, receipt);
                if (seen.add(pub)) records.add(pub);
            } catch (RuntimeException invalid) {
                partial = true;
            }
        }
        return batch(records, partial, receipt);
    }

    private static boolean publicationHost(ProviderRequest.Product product, URI document) {
        var publisher = URI.create(product.endpoint).getHost().replaceFirst("^www\\.", "");
        return document.getHost().equalsIgnoreCase(publisher) || document.getHost().equalsIgnoreCase("www." + publisher);
    }

    private static Optional<Element> child(Element parent, String name) {
        Element found = null;
        for (var node = parent.getFirstChild(); node != null; node = node.getNextSibling()) {
            if (node instanceof Element element && element.getTagName().equals(name)) {
                if (found != null) throw new InvalidPayload();
                found = element;
            }
        }
        return Optional.ofNullable(found);
    }

    private static Optional<String> content(Element element, String name, int maximum) {
        return child(element, name).map(node -> boundedText(node.getTextContent().strip(), maximum));
    }

    private static Decoded batch(List<Item> items, boolean partial, Instant receipt) {
        return new Decoded(partial ? State.PARTIAL : items.isEmpty() ? State.EMPTY_UNCONFIRMED : State.COMPLETE, items, receipt);
    }

    private static URI link(String value) {
        var uri = URI.create(value);
        if (!"https".equals(uri.getScheme()) || uri.getHost() == null || uri.getUserInfo() != null || uri.getPort() != -1) {
            throw new InvalidPayload();
        }
        return uri;
    }

    private static Instant millis(String value) {
        if (!value.matches("[0-9]{12,13}")) throw new InvalidPayload();
        return Instant.ofEpochMilli(Long.parseLong(value));
    }

    private static long integer(JsonNode node) {
        if (!node.isIntegralNumber() || !node.canConvertToLong()) throw new InvalidPayload();
        return node.asLong();
    }

    private static Optional<BigDecimal> count(JsonNode node) {
        return optionalNumber(node).map(value -> {
            if (value.signum() < 0 || value.stripTrailingZeros().scale() > 0) throw new InvalidPayload();
            return value;
        });
    }

    private static BigDecimal number(JsonNode node) {
        if (!node.isNumber()) throw new InvalidPayload();
        var value = node.decimalValue();
        if (value.precision() > 28 || Math.abs((long) value.scale()) > 12) throw new InvalidPayload();
        return value;
    }

    private static Optional<BigDecimal> optionalNumber(JsonNode node) {
        return node.isMissingNode() || node.isNull() ? Optional.empty() : Optional.of(number(node));
    }

    private static JsonNode object(JsonNode node) {
        if (!node.isObject()) throw new InvalidPayload();
        return node;
    }

    private static JsonNode array(JsonNode node, int maximum) {
        if (!node.isArray() || node.size() > maximum) throw new InvalidPayload();
        return node;
    }

    private static Optional<String> optionalText(JsonNode node, int maximum) {
        return node.isMissingNode() || node.isNull() ? Optional.empty() : Optional.of(text(node, maximum));
    }

    private static String text(JsonNode node, int maximum) {
        if (!node.isString()) throw new InvalidPayload();
        return boundedText(node.stringValue(), maximum);
    }

    private static String boundedText(String value, int maximum) {
        if (value.isBlank() || value.length() > maximum || value.chars().anyMatch(Character::isISOControl)) throw new InvalidPayload();
        return value;
    }
}

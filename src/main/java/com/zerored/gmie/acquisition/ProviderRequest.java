package com.zerored.gmie.acquisition;

import com.zerored.gmie.constituent.ConstituentAuthority;
import com.zerored.gmie.constituent.ConstituentPlan;
import com.zerored.gmie.constituent.ConstituentPlanner;
import com.zerored.gmie.source.SourceCatalog.Capability;
import com.zerored.gmie.source.SourceCatalog.Category;
import com.zerored.gmie.source.SourceCatalog.Family;
import com.zerored.gmie.source.SourceCatalog.Route;
import com.zerored.gmie.temporal.TemporalEvidence;
import com.zerored.gmie.temporal.TemporalEvidence.Cut;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/** Closed set of read-only product routes. Document and article links are data, never request targets. */
public final class ProviderRequest {
    public enum Product {
        UPSTOX_GLOBAL_MASTER(Family.UPSTOX, "https://assets.upstox.com/market-quote/instruments/exchange/global.json.gz",
                Capability.SNAPSHOT, Category.MARKET),
        UPSTOX_GLOBAL_QUOTE(Family.UPSTOX, "https://api.upstox.com/v3/market-quote/quotes", Capability.SNAPSHOT, Category.MARKET),
        UPSTOX_GLOBAL_HISTORY(Family.UPSTOX, "https://api.upstox.com/v3/historical-candle", Capability.HISTORY, Category.MARKET),
        UPSTOX_GLOBAL_INTRADAY(Family.UPSTOX, "https://api.upstox.com/v3/historical-candle/intraday",
                Capability.HISTORY, Category.MARKET),
        UPSTOX_INSTRUMENT_NEWS(Family.UPSTOX, "https://api.upstox.com/v2/news", Capability.SNAPSHOT, Category.PUBLICATION),
        RBI_PRESS_FEED(Family.RBI, "https://www.rbi.org.in/Scripts/pressreleases_rss.xml", Capability.PUBLICATION, Category.PUBLICATION),
        PIB_PRESS_FEED(Family.PIB, "https://pib.gov.in/RssMain.aspx?ModId=6&Lang=1&Regid=1", Capability.PUBLICATION, Category.PUBLICATION),
        SEBI_FEED(Family.SEBI, "https://www.sebi.gov.in/sebirss.xml", Capability.PUBLICATION, Category.PUBLICATION);

        final Family provider;
        final String endpoint;
        final Capability capability;
        final Category category;

        Product(Family provider, String endpoint, Capability capability, Category category) {
            this.provider = provider;
            this.endpoint = endpoint;
            this.capability = capability;
            this.category = category;
        }

        public Family provider() { return provider; }
        public Route route() { return rss() ? Route.OFFICIAL_PUBLICATION : Route.REST; }
        boolean rss() { return capability == Capability.PUBLICATION; }
        boolean historical() { return capability == Capability.HISTORY; }
        boolean requiresToken() { return provider == Family.UPSTOX && this != UPSTOX_GLOBAL_MASTER; }

        public String schema() {
            return switch (this) {
                case UPSTOX_GLOBAL_MASTER -> "upstox-global-master";
                case UPSTOX_GLOBAL_QUOTE -> "upstox-full-quote-v3";
                case UPSTOX_GLOBAL_HISTORY -> "upstox-history-v3";
                case UPSTOX_GLOBAL_INTRADAY -> "upstox-intraday-v3";
                case UPSTOX_INSTRUMENT_NEWS -> "upstox-instrument-news-v2";
                default -> "rss-2-publication-metadata";
            };
        }
    }

    public enum Unit { DAYS, WEEKS, MONTHS, MINUTES }

    private final Product product;
    private final URI uri;
    private final List<String> keys;
    private final int page;
    private final int pageSize;
    private final Optional<LocalDate> from;
    private final Optional<LocalDate> through;
    private final Optional<NewsAuthority> newsAuthority;
    private final Optional<Unit> historyUnit;

    private record NewsAuthority(ConstituentPlanner planner, ConstituentPlan.Request request,
            List<NewsInstrument> instruments) {
        boolean permitsAcquisitionAt(Instant now) {
            if (now.isBefore(request.cut().decisionAt())) return false;
            // Historical ordering evidence belongs to the original interpretation cut. A poll has its own knowledge cut.
            var currentCut = new Cut(now, now, request.cut().mode(), TemporalEvidence.Use.KNOWN_CONTEXT, Optional.empty());
            var current = new ConstituentPlan.Request(request.index(), currentCut, new ConstituentPlan.EventSpan(now, now),
                    request.mentions());
            return authorized(planner, current, instruments);
        }
    }

    public record NewsInstrument(ConstituentAuthority.CompanyId company, String isin) {
        public NewsInstrument {
            Objects.requireNonNull(company);
            isin = new ConstituentPlan.Isin(isin).value();
        }

        String key() { return "NSE_EQ|" + isin; }
    }

    private ProviderRequest(Product product, String suffix, List<String> keys, int page, int pageSize,
            Optional<LocalDate> from, Optional<LocalDate> through, Optional<NewsAuthority> newsAuthority, Optional<Unit> historyUnit) {
        this.product = product;
        this.uri = URI.create(product.endpoint + suffix);
        this.keys = List.copyOf(keys);
        this.page = page;
        this.pageSize = pageSize;
        this.from = from;
        this.through = through;
        this.newsAuthority = newsAuthority;
        this.historyUnit = historyUnit;
    }

    public static ProviderRequest master() {
        return new ProviderRequest(Product.UPSTOX_GLOBAL_MASTER, "", List.of(), 0, 0,
                Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty());
    }

    public static ProviderRequest quotes(List<String> keys) {
        keys = List.copyOf(keys);
        if (keys.isEmpty() || keys.size() > 32 || keys.stream().distinct().count() != keys.size()) {
            throw new IllegalArgumentException("Invalid quote key count");
        }
        keys.forEach(ProviderRequest::checkGlobalKey);
        return new ProviderRequest(Product.UPSTOX_GLOBAL_QUOTE, "?instrument_key=" + encode(String.join(",", keys)),
                keys, 0, 0, Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty());
    }

    public static ProviderRequest history(String key, Unit unit, LocalDate from, LocalDate through) {
        checkGlobalKey(key);
        Objects.requireNonNull(unit);
        Objects.requireNonNull(from);
        Objects.requireNonNull(through);
        if (unit == Unit.MINUTES || from.isAfter(through) || from.getYear() < 1900 || through.getYear() > 2200
                || ChronoUnit.DAYS.between(from, through) > 365) {
            throw new IllegalArgumentException("Invalid bounded history dates");
        }
        return new ProviderRequest(Product.UPSTOX_GLOBAL_HISTORY, "/" + encode(key) + "/"
                + unit.name().toLowerCase(java.util.Locale.ROOT) + "/1/" + through + "/" + from,
                List.of(key), 0, 0, Optional.of(from), Optional.of(through), Optional.empty(), Optional.of(unit));
    }

    /** One minute on the dedicated current-day route. The expected source date is a response guard only. */
    public static ProviderRequest intraday(String key, LocalDate sessionDate) {
        checkGlobalKey(key);
        if (sessionDate.getYear() < 1900 || sessionDate.getYear() > 2200) {
            throw new IllegalArgumentException("Invalid intraday date");
        }
        return new ProviderRequest(Product.UPSTOX_GLOBAL_INTRADAY, "/" + encode(key) + "/minutes/1",
                List.of(key), 0, 0, Optional.of(sessionDate), Optional.of(sessionDate), Optional.empty(), Optional.of(Unit.MINUTES));
    }

    public static Optional<ProviderRequest> constituentNews(ConstituentPlanner planner, Cut cut,
            List<NewsInstrument> instruments, int page, int pageSize) {
        instruments = List.copyOf(instruments);
        var keys = instruments.stream().map(NewsInstrument::key).toList();
        if (instruments.isEmpty() || instruments.size() > 30 || keys.stream().distinct().count() != keys.size()
                || page < 1 || page > 100 || pageSize < 1 || pageSize > 100) {
            throw new IllegalArgumentException("Invalid bounded instrument-news page");
        }
        var scope = new ConstituentPlan.EventSpan(cut.decisionAt(), cut.decisionAt());
        var mentions = instruments.stream().map(instrument -> new ConstituentPlan.Mention(new ConstituentPlan.Isin(instrument.isin()),
                ConstituentPlan.MentionRole.DIRECT_SUBJECT, Optional.empty())).toList();
        var plan = new ConstituentPlan.Request(ConstituentAuthority.INDEX, cut, scope, mentions);
        if (!authorized(planner, plan, instruments)) return Optional.empty();
        return Optional.of(new ProviderRequest(Product.UPSTOX_INSTRUMENT_NEWS, "?category=instrument_keys&instrument_keys="
                + encode(String.join(",", keys)) + "&page_number=" + page + "&page_size=" + pageSize,
                keys, page, pageSize, Optional.empty(), Optional.empty(), Optional.of(new NewsAuthority(planner, plan, instruments)), Optional.empty()));
    }

    private static boolean authorized(ConstituentPlanner planner, ConstituentPlan.Request request, List<NewsInstrument> instruments) {
        var result = planner.plan(request);
        for (int i = 0; i < instruments.size(); i++) {
            var decision = result.decisions().get(i);
            var instrument = instruments.get(i);
            if (!decision.monitoringAllowed()) return false;
            var entity = decision.identity().company().orElseThrow().definition();
            if (!entity.company().equals(instrument.company()) || entity.securities().stream().noneMatch(security ->
                    security.isin().filter(instrument.isin()::equals).isPresent() && request.event().within(security.effective())
                    && security.listings().stream().anyMatch(listing -> listing.venue().equals("NSE")
                            && request.event().within(listing.effective())))) return false;
        }
        return true;
    }

    public static ProviderRequest feed(Product product) {
        if (!product.rss()) throw new IllegalArgumentException("Not a publication feed");
        return new ProviderRequest(product, "", List.of(), 0, 0, Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty());
    }

    public Product product() { return product; }
    public URI uri() { return uri; }
    public int instrumentCount() { return keys.size(); }
    List<String> keys() { return keys; }
    int page() { return page; }
    int pageSize() { return pageSize; }
    Optional<LocalDate> from() { return from; }
    Optional<LocalDate> through() { return through; }
    Optional<Unit> historyUnit() { return historyUnit; }
    boolean routesNewsFor(String instrumentTag, ConstituentAuthority.CompanyId company) {
        return newsAuthority.filter(authority -> authority.instruments().stream()
                .anyMatch(instrument -> instrument.key().equals(instrumentTag) && instrument.company().equals(company))).isPresent();
    }

    boolean permitsAcquisitionAt(Instant now) {
        return newsAuthority.map(authority -> authority.permitsAcquisitionAt(now)).orElse(true);
    }

    static void checkGlobalKey(String key) {
        if (!key.matches("GLOBAL_(INDEX|INDICATOR)\\|[A-Za-z0-9^][A-Za-z0-9^ ._&-]{0,63}")) {
            throw new IllegalArgumentException("Invalid configured global instrument key");
        }
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
    }

    @Override public String toString() { return "ProviderRequest[" + product + "]"; }
}

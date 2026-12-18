package com.zerored.gmie.acquisition;

import com.zerored.gmie.integration.MbdcInput;
import com.zerored.gmie.storage.OperationalEvidenceJournal;
import com.zerored.gmie.storage.OperationalRepository;
import com.zerored.gmie.temporal.TemporalEvidence;
import java.io.IOException;
import java.net.ProxySelector;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import javax.net.ssl.SSLContext;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

/** Bounded read of MBDC's published, service-token authenticated verified calendar endpoint. */
public final class MbdcCalendarInput implements AutoCloseable {
    private static final Duration TIMEOUT = Duration.ofSeconds(4);
    private static final int MAX_BYTES = 65_536;
    private static final JsonMapper JSON = JsonMapper.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();

    public record Route(URI origin, MbdcInput.Segment segment, String name, String venue, String version,
                        OperationalEvidenceJournal.Stream stream, String credentialEdition) {
        public Route {
            if (origin == null || !"https".equals(origin.getScheme()) || origin.getHost() == null
                    || !origin.getRawPath().isEmpty() || origin.getRawUserInfo()!=null || origin.getRawQuery()!=null
                    || origin.getRawFragment()!=null || origin.getPort()==0 || origin.getPort()>65535
                    || credentialEdition == null || !credentialEdition.matches("[A-Za-z0-9][A-Za-z0-9_-]{0,79}")) {
                throw new IllegalArgumentException("Invalid MBDC calendar endpoint or credential reference");
            }
            Objects.requireNonNull(segment);
            Objects.requireNonNull(stream);
            name=com.zerored.gmie.source.SourceCatalog.identifier(name);
            venue=com.zerored.gmie.source.SourceCatalog.identifier(venue);
            version=com.zerored.gmie.source.SourceCatalog.identifier(version);
        }
    }

    private final OperationalEvidenceJournal journal;
    private final OperationalQuoteWorker.Credential credentials;
    private final Clock clock;
    private final HttpClient http;

    public MbdcCalendarInput(OperationalEvidenceJournal journal, MountedQuoteCredential credentials, Clock clock, SSLContext trust) {
        this(journal,(OperationalQuoteWorker.Credential)credentials,clock,trust);
    }

    MbdcCalendarInput(OperationalEvidenceJournal journal, OperationalQuoteWorker.Credential credentials, Clock clock, SSLContext trust) {
        this.journal=Objects.requireNonNull(journal);
        this.credentials=Objects.requireNonNull(credentials);
        this.clock=Objects.requireNonNull(clock);
        http=HttpClient.newBuilder().sslContext(Objects.requireNonNull(trust)).connectTimeout(TIMEOUT)
                .proxy(ProxySelector.of(null)).followRedirects(HttpClient.Redirect.NEVER).build();
    }

    public Optional<MbdcInput.CalendarResult> fetch(Route route, LocalDate end, Instant knownBy, int count)
            throws IOException, InterruptedException {
        var now = clock.instant();
        if (count<1 || count>32 || end.getYear()<1900 || end.getYear()>2200 || !knownBy.isBefore(now)) return Optional.empty();
        var deadline = authorization(route);
        if (deadline.filter(ends -> ends.isAfter(now.plus(TIMEOUT))).isEmpty()) return Optional.empty();
        var secret=credentials.resolve(route.credentialEdition()).filter(ProviderHttpTransport::validToken);
        if (secret.isEmpty() || !authorization(route).equals(deadline)) return Optional.empty();

        var path = "/api/v1/calendar/evidence/"+route.segment()+"/sessions?endDate="+end+"&knownBy="+knownBy+"&count="+count;
        var request=HttpRequest.newBuilder(route.origin().resolve(path)).timeout(TIMEOUT).GET()
                .header("Accept","application/json").header("Authorization","Bearer " + secret.orElseThrow()).build();
        var pending=http.sendAsync(request, ignored -> new ProviderHttpTransport.BoundedBody(MAX_BYTES));
        HttpResponse<byte[]> response;
        try {
            response=pending.get(TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException cancelled) {
            pending.cancel(true);
            throw cancelled;
        } catch (TimeoutException | ExecutionException unavailable) {
            pending.cancel(true);
            throw new IOException("MBDC calendar request unavailable");
        }
        var received=clock.instant();
        if (response.statusCode()!=200 || !response.headers().firstValue("Content-Type").orElse("").startsWith("application/json")
                || !authorization(route).equals(deadline)) return Optional.empty();
        try {
            var result=JSON.readTree(response.body());
            if (!end.toString().equals(result.path("endDate").asString(null))
                    || !knownBy.equals(Instant.parse(result.path("knownBy").asString("")))
                    || result.path("sessions").size()!=count) return Optional.empty();
            var qualified=clock.instant();
            var synthetic=journal.environment()==OperationalRepository.Environment.VERIFICATION;
            var origin=synthetic ? TemporalEvidence.Origin.SYNTHETIC : TemporalEvidence.Origin.CONTEMPORANEOUS;
            var decoded=MbdcInput.calendar(response.body(),route.segment(),route.name(),route.venue(),route.version(),
                    route.stream().dataset(),new MbdcInput.Arrival("mbdc-verified-calendar",received,received,qualified,qualified,origin));
            if (decoded.isEmpty() || !authorization(route).equals(deadline)) return Optional.empty();
            var admission=journal.appendCalendar(route.stream(),decoded.orElseThrow().proof(),route.segment().name(),
                    route.origin().toASCIIString(),route.name(),route.venue(),route.version());
            if (admission!=OperationalRepository.Admission.STORED && admission!=OperationalRepository.Admission.DUPLICATE) {
                return Optional.empty();
            }
            journal.witness(route.stream());
            return decoded;
        } catch (IllegalArgumentException | java.time.DateTimeException | tools.jackson.core.JacksonException incompatible) {
            return Optional.empty();
        }
    }

    private Optional<Instant> authorization(Route route) {
        return journal.calendarAccess(route.stream(),route.segment().name(),route.origin().toASCIIString(),route.name(),route.venue(),route.version());
    }

    @Override
    public void close() { http.shutdownNow(); }
}

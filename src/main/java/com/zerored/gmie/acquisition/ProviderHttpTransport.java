package com.zerored.gmie.acquisition;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.ProxySelector;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/** Java TLS transport with redirects disabled and a byte-bounded subscriber. */
final class ProviderHttpTransport implements AutoCloseable {
    private final Duration connectionTimeout;
    private HttpClient client;
    private boolean closed;

    ProviderHttpTransport(Duration connectionTimeout) { this.connectionTimeout = connectionTimeout; }

    private synchronized CompletableFuture<HttpResponse<byte[]>> dispatch(HttpRequest request, int maxBytes)
            throws InterruptedException {
        if (closed || Thread.currentThread().isInterrupted()) throw new InterruptedException();
        if (client == null) {
            client = HttpClient.newBuilder().connectTimeout(connectionTimeout)
                    .followRedirects(HttpClient.Redirect.NEVER).proxy(ProxySelector.of(null)).build();
        }
        return client.sendAsync(request, info -> new BoundedBody(maxBytes));
    }

    static boolean validToken(String token) {
        return token.length() <= 4096 && token.matches("[A-Za-z0-9._~+/-]+={0,2}");
    }

    ProviderAcquisition.WireResponse get(ProviderRequest plan, Duration timeout, int maxBytes, Optional<String> bearer)
            throws IOException, InterruptedException {
        if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
        var request = HttpRequest.newBuilder(plan.uri()).timeout(timeout).GET()
                .header("Accept", switch (plan.product()) {
                    case UPSTOX_GLOBAL_MASTER -> "application/gzip, application/octet-stream";
                    default -> plan.product().rss() ? "application/rss+xml, application/xml, text/xml" : "application/json";
                });
        bearer.ifPresent(token -> request.header("Authorization", "Bearer " + token));
        var pending = dispatch(request.build(), maxBytes);
        try {
            var response = pending.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
            return new ProviderAcquisition.WireResponse(response.statusCode(),
                    response.headers().firstValue("Content-Type").orElse(""), response.headers().firstValue("Retry-After"), response.body());
        } catch (TimeoutException ignored) {
            pending.cancel(true);
            throw new HttpTimeoutException("Provider response timed out");
        } catch (InterruptedException cancelled) {
            pending.cancel(true);
            throw cancelled;
        } catch (ExecutionException failed) {
            if (failed.getCause() instanceof ResponseLimit) throw new ResponseLimit();
            throw new IOException("Provider transport failed");
        }
    }

    @Override public synchronized void close() {
        closed = true;
        if (client != null) client.shutdownNow();
    }

    static final class ResponseLimit extends IOException { }

    static final class BoundedBody implements HttpResponse.BodySubscriber<byte[]> {
        private final int limit;
        private final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        private final CompletableFuture<byte[]> body = new CompletableFuture<>();
        private Flow.Subscription upstream;

        BoundedBody(int limit) { this.limit = limit; }
        @Override public CompletionStage<byte[]> getBody() { return body; }

        @Override public void onSubscribe(Flow.Subscription subscription) {
            upstream = subscription;
            subscription.request(1);
        }

        @Override public void onNext(List<ByteBuffer> buffers) {
            for (var buffer : buffers) {
                if (buffer.remaining() > limit - bytes.size()) {
                    body.completeExceptionally(new ResponseLimit());
                    upstream.cancel();
                    return;
                }
                var part = new byte[buffer.remaining()];
                buffer.get(part);
                bytes.writeBytes(part);
            }
            upstream.request(1);
        }

        @Override public void onError(Throwable failure) { body.completeExceptionally(failure); }
        @Override public void onComplete() { body.complete(bytes.toByteArray()); }
    }
}

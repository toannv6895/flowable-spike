package com.example.spike.eventregistry.application;

import java.io.IOException;
import java.time.Duration;
import java.util.Map;

import javax.net.ssl.SSLContext;

import com.example.spike.web.api.EgressGuard;
import com.example.spike.web.api.EgressTarget;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Real outbound webhook transport: pinned-address connect (P0
 * residual cụm G). {@link EventRuntimeService} runs the
 * USER_DEFINED {@link EgressGuard} first (before the channel auth
 * secret is resolved) and passes the {@link EgressTarget}; this
 * transport claims it (single-use, 30s TTL) and connects only to
 * the checked addresses, keeping the canonical hostname for TLS
 * SNI/hostname verification and Host. Redirects are never
 * followed (DL-P0-07) so a checked webhook URL cannot bounce to
 * a private/metadata address; the 3xx is returned as a normal
 * response. JVM proxy system properties are ignored. Response
 * body is capped while streaming
 * ({@code spike.egress.max-response-bytes}, default 1 MiB here).
 * The raw-URL form is refused (no unpinned connect).
 */
@Component
public class JdkWebhookTransport implements WebhookTransport {

    static final int DEFAULT_MAX_RESPONSE_BYTES = 1024 * 1024;

    private final int maxResponseBytes;
    private final SSLContext sslContext;

    @Autowired
    public JdkWebhookTransport(
            @Value("${" + EgressGuard.MAX_RESPONSE_BYTES + ":"
                    + DEFAULT_MAX_RESPONSE_BYTES + "}")
            int maxResponseBytes) {
        this(maxResponseBytes, null);
    }

    public JdkWebhookTransport() {
        this(DEFAULT_MAX_RESPONSE_BYTES, null);
    }

    /** Test seam: custom trust store for TLS stub certificates. */
    JdkWebhookTransport(int maxResponseBytes, SSLContext sslContext) {
        this.maxResponseBytes = Math.max(1024, maxResponseBytes);
        this.sslContext = sslContext;
    }

    @Override
    public Response send(String method, String url,
                         Map<String, String> headers, String body)
            throws IOException {
        throw new IOException("Unpinned webhook send refused: run "
                + "the egress guard and send the pinned "
                + "EgressTarget");
    }

    @Override
    public Response send(EgressTarget target, String method,
                         Map<String, String> headers, String body)
            throws IOException {
        target.claim();
        try {
            PinnedHttpSender.Result result = PinnedHttpSender.send(
                    target.uri(), target.host(),
                    target.pinnedAddresses(), target.checkedAt(),
                    method == null ? "POST" : method, headers, body,
                    Map.of(), Duration.ofSeconds(3),
                    Duration.ofSeconds(5), maxResponseBytes,
                    sslContext);
            return new Response(result.status(), result.body());
        } catch (IOException e) {
            if (e.getMessage() != null
                    && e.getMessage().contains("egress cap")) {
                throw new IOException("Webhook response exceeds the "
                        + maxResponseBytes + "-byte egress cap ("
                        + EgressGuard.MAX_RESPONSE_BYTES + ")", e);
            }
            throw e;
        }
    }
}

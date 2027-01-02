package com.example.spike.web.infrastructure;

import java.io.IOException;
import java.time.Duration;
import java.util.Map;

import javax.net.ssl.SSLContext;

import com.example.spike.web.api.EgressGuard;
import com.example.spike.web.api.EgressTarget;
import com.example.spike.web.api.HttpConstants;
import com.example.spike.web.api.HttpTransport;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Production HTTP transport: pinned-address connect (P0 residual
 * cụm G). The caller runs {@link EgressGuard} first and passes the
 * resulting {@link EgressTarget}; this transport claims it
 * (single-use, 30s TTL) and connects only to the checked
 * addresses via {@link PinnedHttpSender}, keeping the canonical
 * hostname for TLS SNI/hostname verification and Host. Redirects
 * are never followed (DL-P0-07): a 3xx is returned to the caller
 * as a normal response, so a checked public URL cannot bounce
 * the call to a private/metadata address; following a redirect
 * would require a fresh guard check + re-pin by the caller.
 * JVM proxy system properties are ignored (explicit no-proxy
 * policy). The response body is capped while streaming
 * ({@code spike.egress.max-response-bytes}, default 10 MiB).
 *
 * <p>The raw-URL form is refused: there is no unpinned connect
 * path in production. (Class name kept from the JDK-client era
 * to avoid churn in wiring/tests; the client is now Apache
 * HttpClient 5 behind the pinned sender, see ADR-0001.)
 */
@Component
public class JdkHttpTransport implements HttpTransport {

    static final int DEFAULT_MAX_RESPONSE_BYTES = 10 * 1024 * 1024;
    private static final Duration CONNECT_TIMEOUT =
            Duration.ofSeconds(5);
    private static final Duration REQUEST_TIMEOUT =
            Duration.ofSeconds(10);

    private final int maxResponseBytes;
    private final SSLContext sslContext;

    @Autowired
    public JdkHttpTransport(
            @Value("${" + EgressGuard.MAX_RESPONSE_BYTES + ":"
                    + DEFAULT_MAX_RESPONSE_BYTES + "}")
            int maxResponseBytes) {
        this(maxResponseBytes, null);
    }

    public JdkHttpTransport() {
        this(DEFAULT_MAX_RESPONSE_BYTES, null);
    }

    /** Test seam: custom trust store for TLS stub certificates. */
    JdkHttpTransport(int maxResponseBytes, SSLContext sslContext) {
        this.maxResponseBytes = Math.max(1024, maxResponseBytes);
        this.sslContext = sslContext;
    }

    @Override
    public Response send(String method, String url,
                         Map<String, String> headers, String body)
            throws IOException {
        throw new IOException("Unpinned HTTP send refused: run the "
                + "egress guard and send the pinned EgressTarget");
    }

    @Override
    public Response send(EgressTarget target, String method,
                         Map<String, String> headers, String body)
            throws IOException {
        return send(target, method, headers, body,
                CONNECT_TIMEOUT, REQUEST_TIMEOUT);
    }

    @Override
    public Response send(EgressTarget target, String method,
                         Map<String, String> headers, String body,
                         Duration connectTimeout,
                         Duration requestTimeout) throws IOException {
        return send(target, method, headers, body,
                connectTimeout, requestTimeout, null);
    }

    @Override
    public Response send(EgressTarget target, String method,
                         Map<String, String> headers, String body,
                         Duration connectTimeout,
                         Duration requestTimeout,
                         SSLContext perCallSslContext) throws IOException {
        target.claim();
        PinnedHttpSender.Result result = PinnedHttpSender.send(
                target.uri(), target.host(), target.pinnedAddresses(),
                target.checkedAt(), method, headers, body,
                Map.of(HttpConstants.ACCEPT,
                        HttpConstants.APPLICATION_JSON),
                connectTimeout == null ? CONNECT_TIMEOUT : connectTimeout,
                requestTimeout == null ? REQUEST_TIMEOUT : requestTimeout,
                maxResponseBytes,
                perCallSslContext == null ? sslContext
                        : perCallSslContext);
        // Q4: response headers are returned (Digest auth needs
        // WWW-Authenticate); additive for existing callers.
        return new Response(result.status(), result.body(),
                result.headers());
    }
}

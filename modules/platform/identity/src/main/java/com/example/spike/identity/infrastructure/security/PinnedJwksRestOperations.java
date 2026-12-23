package com.example.spike.identity.infrastructure.security;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;

import com.example.spike.web.api.EgressBlockedException;
import com.example.spike.web.api.EgressGuard;
import com.example.spike.web.api.EgressTarget;
import com.example.spike.web.api.HttpTransport;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.client.AbstractClientHttpRequest;
import org.springframework.http.client.ClientHttpRequest;
import org.springframework.http.client.ClientHttpRequestFactory;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.web.client.RestOperations;
import org.springframework.web.client.RestTemplate;

/**
 * {@link RestOperations} for the Nimbus JWKS fetch, pinned like
 * every other egress path (P0 residual cụm G): each request runs
 * the OPERATOR {@link EgressGuard} and connects only to the
 * checked addresses through the pinned {@link HttpTransport}
 * (canonical hostname for SNI/hostname verification/Host, no
 * proxy, redirects never followed — a 3xx JWKS response fails
 * parsing instead of bouncing to another host). Without this,
 * Nimbus would fetch JWKS with a default RestTemplate
 * (unpinned, proxy- and redirect-following).
 */
final class PinnedJwksRestOperations {

    private PinnedJwksRestOperations() {
    }

    static RestOperations create(EgressGuard egressGuard,
                                 HttpTransport transport) {
        ClientHttpRequestFactory factory = (uri, method) ->
                new PinnedRequest(uri, method, egressGuard, transport);
        return new RestTemplate(factory);
    }

    private static final class PinnedRequest
            extends AbstractClientHttpRequest {

        private final URI uri;
        private final HttpMethod method;
        private final EgressGuard egressGuard;
        private final HttpTransport transport;
        private final ByteArrayOutputStream body =
                new ByteArrayOutputStream();

        PinnedRequest(URI uri, HttpMethod method,
                      EgressGuard egressGuard,
                      HttpTransport transport) {
            this.uri = uri;
            this.method = method;
            this.egressGuard = egressGuard;
            this.transport = transport;
        }

        @Override
        public HttpMethod getMethod() {
            return method;
        }

        @Override
        public URI getURI() {
            return uri;
        }

        @Override
        protected OutputStream getBodyInternal(HttpHeaders headers) {
            return body;
        }

        @Override
        protected ClientHttpResponse executeInternal(
                HttpHeaders headers) throws IOException {
            EgressTarget target;
            try {
                target = egressGuard.checkOperator(uri.toString());
            } catch (EgressBlockedException e) {
                throw new IOException(e.getMessage(), e);
            }
            Map<String, String> flat = new LinkedHashMap<>();
            headers.forEach((name, values) -> {
                if (!name.equalsIgnoreCase("host")
                        && !name.equalsIgnoreCase("content-length")) {
                    flat.put(name, String.join(",", values));
                }
            });
            try {
                HttpTransport.Response response = transport.send(
                        target, method.name(), flat,
                        body.size() == 0 ? null
                                : body.toString(StandardCharsets.UTF_8),
                        Duration.ofSeconds(5), Duration.ofSeconds(10));
                return new PinnedResponse(response.status(),
                        response.body());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException("JWKS fetch interrupted", e);
            }
        }
    }

    private record PinnedResponse(int status, String body)
            implements ClientHttpResponse {

        @Override
        public HttpStatusCode getStatusCode() {
            return HttpStatusCode.valueOf(status);
        }

        @Override
        public String getStatusText() {
            HttpStatus httpStatus = HttpStatus.resolve(status);
            return httpStatus == null ? "" : httpStatus.getReasonPhrase();
        }

        @Override
        public HttpHeaders getHeaders() {
            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.APPLICATION_JSON);
            return headers;
        }

        @Override
        public InputStream getBody() {
            return new ByteArrayInputStream(
                    (body == null ? "" : body)
                            .getBytes(StandardCharsets.UTF_8));
        }

        @Override
        public void close() {
        }
    }
}

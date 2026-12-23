package com.example.spike.secrets.infrastructure;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;

import org.springframework.stereotype.Component;

/** HTTP seam to external secret stores; tests substitute a fake. */
public interface SecretHttpTransport {
    record Response(int status, String body) {
    }

    Response send(String method, String uri, Map<String, String> headers,
                  String body) throws Exception;

    @Component
    class Jdk implements SecretHttpTransport {
        private final HttpClient client = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(5))
                .version(HttpClient.Version.HTTP_1_1).build();

        @Override
        public Response send(String method, String uri,
                             Map<String, String> headers, String body)
                throws Exception {
            HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(uri))
                    .timeout(Duration.ofSeconds(10));
            headers.forEach(request::header);
            if ("POST".equals(method)) {
                request.POST(HttpRequest.BodyPublishers.ofString(
                        body == null ? "" : body));
            } else {
                request.GET();
            }
            HttpResponse<String> response = client.send(request.build(),
                    HttpResponse.BodyHandlers.ofString());
            return new Response(response.statusCode(), response.body());
        }
    }
}

package com.example.spike.web.infrastructure;

import java.io.IOException;

import org.apache.catalina.Lifecycle;
import org.apache.catalina.Pipeline;
import org.apache.catalina.Valve;
import org.apache.catalina.connector.Request;
import org.apache.catalina.connector.Response;
import org.apache.catalina.valves.ErrorReportValve;
import org.springframework.boot.tomcat.servlet.TomcatServletWebServerFactory;
import org.springframework.boot.web.server.WebServerFactoryCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import com.example.spike.web.api.JsonErrorController;

/**
 * Container-level error hygiene:
 *
 * <ul>
 *   <li>Requests the container itself rejects before any servlet runs
 *       (for example the encoded traversal {@code %2e%2e%2fetc}, which
 *       path normalization refuses) never reach {@link
 *       JsonErrorController}; the host error-report valve is replaced
 *       with one that writes the same {@code {errorCode, message}}
 *       JSON contract instead of the container's default HTML page —
 *       no technology fingerprint, no HTTP status text.</li>
 * </ul>
 */
@Configuration
public class WebServerErrorConfig {

    @Bean
    WebServerFactoryCustomizer<TomcatServletWebServerFactory>
            tomcatErrorHygiene() {
        return factory -> {
            // Encoded solidus (%2f) in a path segment is rejected by
            // the connector before any valve/servlet runs, and the
            // rejection never finishes the response (client hangs,
            // then resets). Pass it through so routing sees one
            // segment and the API answers its JSON 404 instead.
            factory.addConnectorCustomizers(connector -> {
                connector.setEncodedSolidusHandling("passThrough");
                connector.setEncodedReverseSolidusHandling("passThrough");
            });
            factory.addContextCustomizers(context ->
                    // Replace at BEFORE_START, when the host pipeline
                    // is complete: adding a second valve alongside the
                    // container's own ErrorReportValve leaves the HTML
                    // page (or a double report) in place.
                    context.addLifecycleListener(event -> {
                        if (!Lifecycle.BEFORE_START_EVENT
                                .equals(event.getType())) {
                            return;
                        }
                        Pipeline pipeline =
                                context.getParent().getPipeline();
                        for (Valve valve : pipeline.getValves()) {
                            if (valve instanceof ErrorReportValve) {
                                pipeline.removeValve(valve);
                            }
                        }
                        pipeline.addValve(new JsonErrorReportValve());
                    }));
        };
    }


    /** Error report valve that answers the JSON error contract. */
    static final class JsonErrorReportValve extends ErrorReportValve {

        JsonErrorReportValve() {
            setShowReport(false);
            setShowServerInfo(false);
        }

        @Override
        protected void report(Request request, Response response,
                Throwable throwable) {
            int status = response.getStatus();
            if (status < 400 || response.isCommitted()) {
                return;
            }
            try {
                String body = "{\"errorCode\":\""
                        + JsonErrorController.errorCodeFor(status)
                        + "\",\"message\":\""
                        + JsonErrorController.messageFor(status)
                        + "\"}";
                byte[] bytes = body.getBytes(
                        java.nio.charset.StandardCharsets.UTF_8);
                // Take the output stream BEFORE touching headers:
                // when a filter already wrote its own error body via
                // the Writer (uncommitted), getOutputStream throws
                // IllegalStateException and this valve must leave
                // that response alone — stamping this valve's
                // Content-Length over the filter's shorter body
                // breaks HTTP framing for strict clients
                // (IncompleteRead, wave1b adv-2 retest).
                java.io.OutputStream out = response.getOutputStream();
                response.setContentType("application/json");
                response.setCharacterEncoding("UTF-8");
                response.setContentLength(bytes.length);
                // Write bytes, not the Writer: flushing the response
                // buffer before the writer's char buffer commits the
                // headers with a Content-Length the body never fills,
                // and the client hangs until the connection resets.
                out.write(bytes);
                out.flush();
                response.flushBuffer();
            } catch (IOException | IllegalStateException ignored) {
                // Response already partly written; nothing clean left
                // to send, and the status line already went out.
            }
        }
    }
}

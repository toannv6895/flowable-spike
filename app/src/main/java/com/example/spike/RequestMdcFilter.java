package com.example.spike;

import java.io.IOException;
import java.util.Map;
import java.util.UUID;

import com.example.spike.audit.api.AuditRequestContext;
import com.example.spike.kernel.http.ApiHeaders;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.MDC;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Per-request MDC: {@code correlationId} (client {@code X-Request-Id}
 * when it passes {@link ObservabilityMdc#sanitize}, otherwise a
 * generated UUID, echoed back in the response header) and
 * {@code tenantId} from the resolved tenant header.
 *
 * <p>Runs after the security chain and after
 * {@code TenantHeaderFilter} (order 100), so in OIDC mode the
 * session/JWT-bridged tenant header is already in place and the
 * alias spelling has been resolved into {@code X-Tenant}. The
 * previous MDC map is restored in {@code finally}: a Tomcat thread
 * returning to the pool carries no request context into the next
 * request, and Micrometer's trace keys (owned by the observation
 * scope around this filter) are left untouched.
 *
 * <p>Also publishes the {@link AuditRequestContext} for the
 * request (module/screen derived from the path with ids
 * normalised out, raw session-cookie value and remote address —
 * the audit writer stores only truncated hash/prefix forms), so
 * every audit row written while handling the request carries
 * module/screen/session/IP/correlation without call sites
 * threading HTTP state through services. Cleared in
 * {@code finally} for the same thread-pool reason. The remote
 * address is the direct peer; {@code X-Forwarded-For} is not
 * trusted here (no trusted-proxy configuration exists yet), so
 * behind a proxy the prefix is the proxy's — recorded honestly
 * rather than spoofable.
 */
@Component
@Order(110)
public class RequestMdcFilter extends OncePerRequestFilter {

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain chain)
            throws ServletException, IOException {
        Map<String, String> previous = ObservabilityMdc.snapshot();
        String correlationId = ObservabilityMdc.sanitize(
                request.getHeader(ObservabilityMdc.REQUEST_ID_HEADER));
        if (correlationId == null) {
            correlationId = UUID.randomUUID().toString();
        }
        MDC.put(ObservabilityMdc.CORRELATION_ID, correlationId);
        ObservabilityMdc.put(ObservabilityMdc.TENANT_ID,
                ObservabilityMdc.sanitize(
                        request.getHeader(ApiHeaders.TENANT)));
        response.setHeader(ObservabilityMdc.REQUEST_ID_HEADER,
                correlationId);
        AuditRequestContext.Current previousAudit =
                AuditRequestContext.current();
        AuditRequestContext.set(new AuditRequestContext.Current(
                moduleOf(request.getRequestURI()),
                screenOf(request.getRequestURI()),
                sessionCookie(request), request.getRemoteAddr(),
                correlationId));
        try {
            chain.doFilter(request, response);
        } finally {
            AuditRequestContext.set(previousAudit);
            ObservabilityMdc.restore(previous);
        }
    }

    /** BFF session cookie value (raw; hashed by the audit writer). */
    private static String sessionCookie(HttpServletRequest request) {
        if (request.getCookies() == null) {
            return null;
        }
        for (jakarta.servlet.http.Cookie cookie
                : request.getCookies()) {
            if ("SPIKE_SESSION".equals(cookie.getName())) {
                return cookie.getValue();
            }
        }
        return null;
    }

    /** Module from the first path segment after /api (or /). */
    static String moduleOf(String uri) {
        String[] segments = segments(uri);
        for (int i = 0; i < segments.length; i++) {
            if ("api".equals(segments[i]) && i + 1 < segments.length) {
                return moduleName(segments[i + 1]);
            }
        }
        return segments.length == 0 ? null : moduleName(segments[0]);
    }

    private static String moduleName(String segment) {
        return switch (segment) {
            case "audit", "hub" -> "hub";
            case "identity", "auth", "oidc", "saml" -> "identity";
            case "work", "tasks" -> "work";
            case "design" -> "design";
            case "governance" -> "governance";
            case "inspect" -> "inspect";
            case "org" -> "org";
            case "pages" -> "page";
            case "forms" -> "form";
            case "records", "data" -> "recordstore";
            default -> segment.length() <= 64 ? segment : null;
        };
    }

    /**
     * Screen = normalised path: uuid/numeric/long opaque segments
     * become {@code {id}} so screens group by route, not by row,
     * and no resource id leaks into the screen field.
     */
    static String screenOf(String uri) {
        String[] segments = segments(uri);
        if (segments.length == 0) {
            return null;
        }
        StringBuilder screen = new StringBuilder();
        for (String segment : segments) {
            if (screen.length() > 0) {
                screen.append('/');
            }
            screen.append(isOpaque(segment) ? "{id}" : segment);
        }
        String value = screen.toString();
        return value.length() <= 255 ? value : value.substring(0, 255);
    }

    private static String[] segments(String uri) {
        if (uri == null || uri.isBlank()) {
            return new String[0];
        }
        return java.util.Arrays.stream(uri.split("/"))
                .filter(part -> !part.isBlank())
                .toArray(String[]::new);
    }

    private static boolean isOpaque(String segment) {
        if (segment.length() >= 32) {
            return true;
        }
        boolean digits = segment.chars().allMatch(Character::isDigit);
        if (digits && segment.length() >= 4) {
            return true;
        }
        return segment.matches(
                "[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}"
                        + "-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");
    }
}

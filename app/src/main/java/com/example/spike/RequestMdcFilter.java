package com.example.spike;

import java.io.IOException;
import java.util.Map;
import java.util.UUID;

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
        try {
            chain.doFilter(request, response);
        } finally {
            ObservabilityMdc.restore(previous);
        }
    }
}

package com.example.spike;

import java.io.IOException;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Internal-only guard for {@code /actuator/prometheus}.
 *
 * <p>The endpoint shares the application port (health must stay on
 * that port for the ALB/ECS checks), and the identity chain permits
 * non-{@code /api} paths, so without this filter anyone who can
 * reach the app port could read metrics. Rules, fail-closed:
 * <ul>
 *   <li>when a scrape token is configured
 *       ({@code PROMETHEUS_SCRAPE_TOKEN}), every scrape — loopback
 *       included — must present it as a Bearer token
 *       (constant-time comparison);</li>
 *   <li>when no token is configured, only a loopback peer may
 *       scrape (local Prometheus / same-host sidecar). A private
 *       VPC address is <b>not</b> trusted: behind the ALB the peer
 *       address of an external request is the ALB's private IP, so
 *       "private network" would not mean "internal caller".
 *       Production must set the token; Prometheus sends it via
 *       {@code authorization.credentials_file}.</li>
 * </ul>
 *
 * <p>Runs before the security chain so a token scrape works in
 * OIDC mode without a user session; {@code /actuator/prometheus}
 * is in the OIDC public paths for the same reason and this filter
 * is the actual gate. Denied scrapes answer the neutral JSON 404
 * contract, revealing nothing about the endpoint. The peer address
 * is the socket address; {@code server.forward-headers-strategy}
 * is not enabled, so it cannot be spoofed through a header — if
 * that ever changes, the loopback rule must be revisited and the
 * token becomes mandatory.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 20)
public class PrometheusAccessFilter extends OncePerRequestFilter {

    static final String PROMETHEUS_PATH = "/actuator/prometheus";

    private final String scrapeToken;

    public PrometheusAccessFilter(
            @Value("${spike.observability.prometheus.scrape-token:}")
            String scrapeToken) {
        this.scrapeToken = scrapeToken == null ? "" : scrapeToken.trim();
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain chain)
            throws ServletException, IOException {
        if (!isPrometheusPath(request) || isAllowed(request)) {
            chain.doFilter(request, response);
            return;
        }
        byte[] body = ("{\"errorCode\":\"NOT_FOUND\",\"message\":"
                + "\"The requested resource was not found\"}")
                .getBytes(StandardCharsets.UTF_8);
        response.setStatus(HttpServletResponse.SC_NOT_FOUND);
        response.setContentType("application/json");
        response.setCharacterEncoding("UTF-8");
        response.setContentLength(body.length);
        response.getOutputStream().write(body);
        response.flushBuffer();
    }

    private boolean isPrometheusPath(HttpServletRequest request) {
        String uri = request.getRequestURI();
        String contextPath = request.getContextPath();
        if (contextPath != null && !contextPath.isEmpty()
                && uri.startsWith(contextPath)) {
            uri = uri.substring(contextPath.length());
        }
        return PROMETHEUS_PATH.equals(uri);
    }

    private boolean isAllowed(HttpServletRequest request) {
        if (!scrapeToken.isEmpty()) {
            String header = request.getHeader("Authorization");
            if (header == null || !header.startsWith("Bearer ")) {
                return false;
            }
            String presented = header.substring("Bearer ".length()).trim();
            return MessageDigest.isEqual(
                    scrapeToken.getBytes(StandardCharsets.UTF_8),
                    presented.getBytes(StandardCharsets.UTF_8));
        }
        return isLoopback(request.getRemoteAddr());
    }

    static boolean isLoopback(String remoteAddr) {
        if (remoteAddr == null || remoteAddr.isBlank()) {
            return false;
        }
        try {
            return InetAddress.getByName(remoteAddr.trim())
                    .isLoopbackAddress();
        } catch (Exception e) {
            return false;
        }
    }
}

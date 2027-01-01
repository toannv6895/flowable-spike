package com.example.spike;

import com.example.spike.kernel.concurrent.TokenBucket;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicLong;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Load-shedding + per-tenant rate fairness (Robert L75, own-decision
 * defaults, all env-tunable and reversible):
 *
 * <ul>
 *   <li>Global concurrency bulkhead: beyond
 *       {@code spike.reliability.max-concurrent-requests} in-flight
 *       requests the filter sheds immediately with 429 +
 *       Retry-After instead of queueing into Tomcat/DB-pool
 *       collapse (the measured 30s cliff in the postgres profile
 *       notes).</li>
 *   <li>Per-tenant token bucket
 *       ({@code spike.reliability.tenant-requests-per-minute},
 *       burst {@code tenant-burst}): one tenant cannot starve the
 *       others. Tenant key is the canonical X-Tenant header (alias
 *       X-Tenant-Id), falling back to remote address.</li>
 * </ul>
 *
 * Health/prometheus probes are never shed (the ALB must always be
 * able to read readiness, especially while shedding). Rejections are
 * counted in {@link #shedCount()} for tests/metrics. Single-JVM
 * limits; see docs/reliability-capacity-runbook.md.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
public class LoadShedFilter extends OncePerRequestFilter {

    private static final AtomicLong SHED = new AtomicLong();

    private final boolean enabled;
    private final Semaphore concurrent;
    private final TokenBucket tenantBucket;

    public LoadShedFilter(
            @Value("${spike.reliability.load-shed-enabled:true}")
            boolean enabled,
            @Value("${spike.reliability.max-concurrent-requests:160}")
            int maxConcurrent,
            @Value("${spike.reliability.tenant-requests-per-minute:6000}")
            int tenantPerMinute,
            @Value("${spike.reliability.tenant-burst:1000}")
            int tenantBurst) {
        this.enabled = enabled;
        this.concurrent = new Semaphore(Math.max(1, maxConcurrent));
        this.tenantBucket = new TokenBucket(
                Math.max(1, tenantBurst),
                Math.max(1, tenantPerMinute) / 60.0,
                10_000);
    }

    /** Total shed (429) responses since boot. */
    public static long shedCount() {
        return SHED.get();
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getRequestURI();
        return !enabled || path.startsWith("/actuator/");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain chain)
            throws ServletException, IOException {
        String tenant = request.getHeader("X-Tenant");
        if (tenant == null || tenant.isBlank()) {
            tenant = request.getHeader("X-Tenant-Id");
        }
        if (tenant == null || tenant.isBlank()) {
            tenant = "addr:" + request.getRemoteAddr();
        }
        TokenBucket.Decision decision = tenantBucket.tryAcquire(tenant);
        if (!decision.allowed()) {
            shed(response, decision.retryAfter().toSeconds() + 1);
            return;
        }
        if (!concurrent.tryAcquire()) {
            shed(response, 1);
            return;
        }
        try {
            chain.doFilter(request, response);
        } finally {
            concurrent.release();
        }
    }

    private void shed(HttpServletResponse response, long retryAfterSec)
            throws IOException {
        SHED.incrementAndGet();
        response.setStatus(429);
        response.setHeader("Retry-After",
                Long.toString(Math.max(1, retryAfterSec)));
        response.setContentType("application/json");
        response.getWriter().write(
                "{\"error\":\"RATE_LIMITED\",\"message\":"
                        + "\"Too many requests; retry later\"}");
    }
}

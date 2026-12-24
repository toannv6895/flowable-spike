package com.example.spike.audit.infrastructure;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * {@code spike.audit.chain.*} + {@code spike.audit.retention.*} —
 * hash-chain and retention configuration.
 *
 * <ul>
 *   <li>{@code chain.enabled} (default true): stamp seq/prev/entry
 *       hash on every new row. Turning it off is a break-glass
 *       measure; rows written while off are legacy (unchained)
 *       and verification reports them as such.</li>
 *   <li>{@code chain.diff-hmac-key}: key for diff value hashes of
 *       secret/sensitive fields, injected from the environment
 *       ({@code AUDIT_DIFF_HMAC_KEY}), never committed. Unset:
 *       secret fields store no hash at all.</li>
 *   <li>{@code retention.default-days} (default 365, 0 = keep
 *       forever): platform default, per-tenant override in
 *       {@code audit_retention_config}.</li>
 *   <li>{@code retention.schedule-enabled} (default false):
 *       daily scheduled purge of every configured tenant. Off by
 *       default so enabling retention never deletes by surprise;
 *       manual purge via the hub API works regardless.</li>
 * </ul>
 */
@Component
@ConfigurationProperties(prefix = "spike.audit")
public class AuditChainProperties {

    private final Chain chain = new Chain();
    private final Retention retention = new Retention();

    public Chain getChain() { return chain; }
    public Retention getRetention() { return retention; }

    public static class Chain {
        private boolean enabled = true;
        private String diffHmacKey;

        public boolean isEnabled() { return enabled; }
        public void setEnabled(boolean v) { enabled = v; }
        public String getDiffHmacKey() { return diffHmacKey; }
        public void setDiffHmacKey(String v) { diffHmacKey = v; }
    }

    public static class Retention {
        private int defaultDays = 365;
        private boolean scheduleEnabled;
        private String cron = "0 30 3 * * *";

        public int getDefaultDays() { return defaultDays; }
        public void setDefaultDays(int v) { defaultDays = v; }
        public boolean isScheduleEnabled() { return scheduleEnabled; }
        public void setScheduleEnabled(boolean v) {
            scheduleEnabled = v;
        }
        public String getCron() { return cron; }
        public void setCron(String v) { cron = v; }
    }
}

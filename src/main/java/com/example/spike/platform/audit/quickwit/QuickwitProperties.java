package com.example.spike.platform.audit.quickwit;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * {@code spike.audit.quickwit.*} — Quickwit audit projection config.
 *
 * <p>{@code enabled} gates reads (search/aggregations) and the relay;
 * {@code captureEnabled} independently gates writing outbox rows in
 * the audit transaction, so capture can run before Quickwit exists
 * and nothing is lost when it is switched on. The metastore password
 * is deliberately not a property: the bootstrap reads the
 * {@code QUICKWIT_METASTORE_PASSWORD} environment variable directly.
 */
@Component
@ConfigurationProperties(prefix = "spike.audit.quickwit")
public class QuickwitProperties {

    private boolean enabled;
    private boolean captureEnabled = true;
    private String baseUrl = QuickwitConstants.DEFAULT_BASE_URL;
    private String index = QuickwitConstants.DEFAULT_INDEX;
    private boolean relayEnabled = true;
    private long relayPollMs = 2000;
    private int batchSize = 200;
    private int maxAttempts = 10;
    private int searchTimeoutMs = 2000;
    private int ingestTimeoutMs = 10000;
    /** SENT outbox rows are purged after this many days. */
    private int sentRetentionDays = 7;
    /** Quickwit index retention (whole splits older than this drop). */
    private int retentionDays = 365;
    /**
     * App-log capture into the app-logs index. Default on, but only
     * effective while {@code enabled} (Quickwit on); set false to
     * stop capture without disabling audit search.
     */
    private boolean appLogsEnabled = true;
    private String appLogIndex = QuickwitConstants.DEFAULT_APP_LOG_INDEX;
    /** App-log retention: shorter than audit (operational, not audit). */
    private int appLogRetentionDays = 90;
    /** Minimum captured level (TRACE/DEBUG/INFO/WARN/ERROR). */
    private String appLogMinLevel = "INFO";
    /** Bounded async buffer; overflow drops (counted), never blocks. */
    private int appLogBufferSize = 1000;
    private long appLogFlushMs = 2000;
    private final MetastoreBootstrap metastoreBootstrap =
            new MetastoreBootstrap();

    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean v) { enabled = v; }
    public boolean isCaptureEnabled() { return captureEnabled; }
    public void setCaptureEnabled(boolean v) { captureEnabled = v; }
    public String getBaseUrl() { return baseUrl; }
    public void setBaseUrl(String v) { baseUrl = v; }
    public String getIndex() { return index; }
    public void setIndex(String v) { index = v; }
    public boolean isRelayEnabled() { return relayEnabled; }
    public void setRelayEnabled(boolean v) { relayEnabled = v; }
    public long getRelayPollMs() { return relayPollMs; }
    public void setRelayPollMs(long v) { relayPollMs = v; }
    public int getBatchSize() { return batchSize; }
    public void setBatchSize(int v) { batchSize = v; }
    public int getMaxAttempts() { return maxAttempts; }
    public void setMaxAttempts(int v) { maxAttempts = v; }
    public int getSearchTimeoutMs() { return searchTimeoutMs; }
    public void setSearchTimeoutMs(int v) { searchTimeoutMs = v; }
    public int getIngestTimeoutMs() { return ingestTimeoutMs; }
    public void setIngestTimeoutMs(int v) { ingestTimeoutMs = v; }
    public int getSentRetentionDays() { return sentRetentionDays; }
    public void setSentRetentionDays(int v) { sentRetentionDays = v; }
    public int getRetentionDays() { return retentionDays; }
    public void setRetentionDays(int v) { retentionDays = v; }
    public boolean isAppLogsEnabled() { return appLogsEnabled; }
    public void setAppLogsEnabled(boolean v) { appLogsEnabled = v; }
    /** Capture runs only when Quickwit itself is on. */
    public boolean appLogCaptureActive() {
        return enabled && appLogsEnabled;
    }
    public String getAppLogIndex() { return appLogIndex; }
    public void setAppLogIndex(String v) { appLogIndex = v; }
    public int getAppLogRetentionDays() { return appLogRetentionDays; }
    public void setAppLogRetentionDays(int v) {
        appLogRetentionDays = v;
    }
    public String getAppLogMinLevel() { return appLogMinLevel; }
    public void setAppLogMinLevel(String v) { appLogMinLevel = v; }
    public int getAppLogBufferSize() { return appLogBufferSize; }
    public void setAppLogBufferSize(int v) { appLogBufferSize = v; }
    public long getAppLogFlushMs() { return appLogFlushMs; }
    public void setAppLogFlushMs(long v) { appLogFlushMs = v; }
    public MetastoreBootstrap getMetastoreBootstrap() {
        return metastoreBootstrap;
    }

    /** Base URL without trailing slash, for path joining. */
    public String normalizedBaseUrl() {
        String url = baseUrl == null ? "" : baseUrl.trim();
        while (url.endsWith("/")) {
            url = url.substring(0, url.length() - 1);
        }
        return url;
    }

    public static class MetastoreBootstrap {
        private boolean enabled;
        private String database = "quickwit_metastore";
        private String username = "quickwit";

        public boolean isEnabled() { return enabled; }
        public void setEnabled(boolean v) { enabled = v; }
        public String getDatabase() { return database; }
        public void setDatabase(String v) { database = v; }
        public String getUsername() { return username; }
        public void setUsername(String v) { username = v; }
    }
}

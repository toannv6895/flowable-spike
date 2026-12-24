package com.example.spike.recordstore.infrastructure;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * {@code spike.record.projection.*} — lớp chiếu tìm kiếm/lịch sử.
 * Mặc định chiếu cục bộ trong PostgreSQL (tương đương, rebuildable);
 * chỉ mục ngoài chỉ bật khi cấu hình tường minh và không bao giờ lộ
 * tên ra bề mặt người dùng.
 */
@Component
public class ProjectionProperties {

    @Value("${spike.record.projection.enabled:true}")
    private boolean enabled = true;
    @Value("${spike.record.projection.poll-ms:2000}")
    private long pollMs = 2000;
    @Value("${spike.record.projection.batch-size:200}")
    private int batchSize = 200;
    /** local | external — đường tìm kiếm chính. */
    @Value("${spike.record.projection.backend:local}")
    private String backend = "local";
    @Value("${spike.record.projection.external-enabled:false}")
    private boolean externalEnabled;
    @Value("${spike.record.projection.external-base-url:http://localhost:7280}")
    private String externalBaseUrl = "http://localhost:7280";
    @Value("${spike.record.projection.external-index:record-projection-v1}")
    private String externalIndex = "record-projection-v1";
    @Value("${spike.record.projection.external-timeout-ms:5000}")
    private int externalTimeoutMs = 5000;

    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean v) { enabled = v; }
    public long getPollMs() { return pollMs; }
    public void setPollMs(long v) { pollMs = v; }
    public int getBatchSize() { return batchSize; }
    public void setBatchSize(int v) { batchSize = v; }
    public String getBackend() { return backend; }
    public void setBackend(String v) { backend = v; }
    public boolean isExternalEnabled() { return externalEnabled; }
    public void setExternalEnabled(boolean v) { externalEnabled = v; }
    public String getExternalBaseUrl() { return externalBaseUrl; }
    public void setExternalBaseUrl(String v) { externalBaseUrl = v; }
    public String getExternalIndex() { return externalIndex; }
    public void setExternalIndex(String v) { externalIndex = v; }
    public int getExternalTimeoutMs() { return externalTimeoutMs; }
    public void setExternalTimeoutMs(int v) { externalTimeoutMs = v; }

    public boolean externalBackend() {
        return externalEnabled && "external".equalsIgnoreCase(backend);
    }

    public String normalizedBaseUrl() {
        String url = externalBaseUrl == null ? ""
                : externalBaseUrl.trim();
        while (url.endsWith("/")) {
            url = url.substring(0, url.length() - 1);
        }
        return url;
    }
}

package com.example.spike.recordstore.application;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Cấu hình journal gọi ngoài ({@code spike.externalcall.*},
 * {@code @Value} để không thêm dependency spring-boot vào module
 * recordstore). Mặc định tắt: relay/sweeper/đối soát chỉ chạy
 * khi vận hành bật sau khi adapter transport + đích allowlist +
 * khoá mã hoá thân yêu cầu đã nối (cổng P0 secret/SSRF). Khoá
 * thân yêu cầu cấp qua biến môi trường
 * {@code SPIKE_EXTERNALCALL_BODY_KEY_BASE64}, không commit giá
 * trị vào properties/repo.
 */
@Component
public class ExternalCallJournalProperties {

    @Value("${spike.externalcall.enabled:false}")
    private boolean enabled;
    @Value("${spike.externalcall.poll-ms:5000}")
    private long pollMs = 5_000;
    @Value("${spike.externalcall.batch-size:50}")
    private int batchSize = 50;
    @Value("${spike.externalcall.body-key-base64:}")
    private String bodyKeyBase64;
    @Value("${spike.externalcall.max-body-bytes:262144}")
    private int maxBodyBytes = 262_144;
    @Value("${spike.externalcall.max-send-attempts:8}")
    private int maxSendAttempts = 8;
    @Value("${spike.externalcall.stale-sent-seconds:120}")
    private long staleSentSeconds = 120;
    @Value("${spike.externalcall.reconcile-initial-delay-seconds:60}")
    private long reconcileInitialDelaySeconds = 60;
    @Value("${spike.externalcall.reconcile-max-delay-seconds:3600}")
    private long reconcileMaxDelaySeconds = 3_600;
    @Value("${spike.externalcall.reconcile-auto-window-hours:24}")
    private long reconcileAutoWindowHours = 24;
    @Value("${spike.externalcall.reconcile-claim-lease-seconds:120}")
    private long reconcileClaimLeaseSeconds = 120;
    @Value("${spike.externalcall.body-retention-days:90}")
    private int bodyRetentionDays = 90;

    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean v) { enabled = v; }
    public long getPollMs() { return pollMs; }
    public void setPollMs(long v) { pollMs = v; }
    public int getBatchSize() { return batchSize; }
    public void setBatchSize(int v) { batchSize = v; }
    public String getBodyKeyBase64() { return bodyKeyBase64; }
    public void setBodyKeyBase64(String v) { bodyKeyBase64 = v; }
    public int getMaxBodyBytes() { return maxBodyBytes; }
    public void setMaxBodyBytes(int v) { maxBodyBytes = v; }
    public int getMaxSendAttempts() { return maxSendAttempts; }
    public void setMaxSendAttempts(int v) { maxSendAttempts = v; }
    public long getStaleSentSeconds() { return staleSentSeconds; }
    public void setStaleSentSeconds(long v) { staleSentSeconds = v; }
    public long getReconcileInitialDelaySeconds() {
        return reconcileInitialDelaySeconds;
    }
    public void setReconcileInitialDelaySeconds(long v) {
        reconcileInitialDelaySeconds = v;
    }
    public long getReconcileMaxDelaySeconds() {
        return reconcileMaxDelaySeconds;
    }
    public void setReconcileMaxDelaySeconds(long v) {
        reconcileMaxDelaySeconds = v;
    }
    public long getReconcileAutoWindowHours() {
        return reconcileAutoWindowHours;
    }
    public void setReconcileAutoWindowHours(long v) {
        reconcileAutoWindowHours = v;
    }
    public long getReconcileClaimLeaseSeconds() {
        return reconcileClaimLeaseSeconds;
    }
    public void setReconcileClaimLeaseSeconds(long v) {
        reconcileClaimLeaseSeconds = v;
    }
    public int getBodyRetentionDays() { return bodyRetentionDays; }
    public void setBodyRetentionDays(int v) { bodyRetentionDays = v; }
}

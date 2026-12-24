package com.example.spike.recordstore.application;

import java.net.InetAddress;
import java.time.Duration;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import com.example.spike.recordstore.api.ExternalCallJournal;

/**
 * Vòng relay journal: dispatch PREPARED tới hạn, sweeper SENT
 * quá hạn → UNKNOWN, đối soát UNKNOWN tới hạn, dọn thân hết
 * TTL. Mặc định tắt ({@code spike.externalcall.enabled=false})
 * tới khi adapter transport + đích allowlist nối xong; nhiều
 * instance chạy song song an toàn nhờ CAS claim (F4), không bầu
 * leader. Lỗi một vòng không giết scheduler; journal ở trạng
 * thái an toàn và vòng sau thử lại theo backoff đã ghi.
 */
@Component
@Profile("postgres")
public class ExternalCallJournalJobs {

    private static final Logger LOG = LoggerFactory.getLogger(
            ExternalCallJournalJobs.class);

    private final ExternalCallJournal journal;
    private final ExternalCallJournalProperties properties;
    private final String workerId = workerId();

    public ExternalCallJournalJobs(ExternalCallJournal journal,
            ExternalCallJournalProperties properties) {
        this.journal = journal;
        this.properties = properties;
    }

    @Scheduled(fixedDelayString =
            "${spike.externalcall.poll-ms:5000}")
    public void runOnce() {
        if (!properties.isEnabled()) {
            return;
        }
        int batch = Math.max(1, properties.getBatchSize());
        try {
            journal.sweepStaleSent(workerId, Duration.ofSeconds(
                    Math.max(1, properties.getStaleSentSeconds())),
                    batch);
            journal.dispatchDue(workerId, batch);
            journal.reconcileDue(workerId, batch);
            journal.purgeExpiredBodies(batch);
        } catch (RuntimeException e) {
            LOG.warn("External call journal cycle failed: {}",
                    e.getMessage());
        }
    }

    private static String workerId() {
        String host;
        try {
            host = InetAddress.getLocalHost().getHostName();
        } catch (Exception e) {
            host = "unknown-host";
        }
        return host + "-" + UUID.randomUUID().toString()
                .substring(0, 8);
    }
}

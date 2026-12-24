package com.example.spike.recordstore.application;

import java.time.Instant;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import com.example.spike.recordstore.api.DataActionExecutor;

/**
 * Job dọn retention execution (GĐ2-B): xoá theo lô hàng
 * {@code succeeded} quá {@code expires_at} (90 ngày từ
 * {@code finished_at} ở lát này; retention theo định nghĩa
 * 30–365 ngày thuộc cụm định nghĩa, job chỉ đọc
 * {@code expires_at} đã chốt lúc đóng execution nên không đổi
 * khi cụm đó hạ). Không xoá hàng chưa succeeded, không xoá
 * change log. Nhiều node chạy song song an toàn nhờ
 * {@code SKIP LOCKED} trong câu xoá. Tắt bằng
 * {@code spike.recordstore.execution-retention.enabled=false}.
 */
@Service
@Profile("postgres")
public class ExecutionRetentionJob {

    private static final Logger LOG =
            LoggerFactory.getLogger(ExecutionRetentionJob.class);
    private static final int BATCH_SIZE = 1_000;
    private static final int MAX_BATCHES_PER_RUN = 20;

    private final DataActionExecutor executor;
    private final boolean enabled;

    public ExecutionRetentionJob(
            DataActionExecutor executor,
            @Value("${spike.recordstore.execution-retention.enabled:true}")
            boolean enabled) {
        this.executor = executor;
        this.enabled = enabled;
    }

    @Scheduled(
            initialDelayString =
                    "${spike.recordstore.execution-retention.initial-delay-ms:300000}",
            fixedDelayString =
                    "${spike.recordstore.execution-retention.interval-ms:3600000}")
    public void purge() {
        if (!enabled) {
            return;
        }
        int total = 0;
        try {
            for (int batch = 0; batch < MAX_BATCHES_PER_RUN; batch++) {
                int deleted = executor.purgeExpiredExecutions(
                        Instant.now(), BATCH_SIZE);
                total += deleted;
                if (deleted < BATCH_SIZE) {
                    break;
                }
            }
        } catch (RuntimeException e) {
            // Job nền hỏng không được giết scheduler; lần chạy sau
            // dọn tiếp, hàng quá hạn chỉ ở lại lâu hơn.
            LOG.warn("dọn retention execution lỗi, thử lại lượt sau", e);
            return;
        }
        if (total > 0) {
            LOG.info("dọn retention execution: đã xoá {} hàng quá hạn",
                    total);
        }
    }
}

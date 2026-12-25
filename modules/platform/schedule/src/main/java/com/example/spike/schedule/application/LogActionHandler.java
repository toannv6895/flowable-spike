package com.example.spike.schedule.application;

import com.example.spike.schedule.api.ScheduleActionHandler;
import com.example.spike.schedule.api.ScheduleEffectLedger;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Handler tích hợp {@code log}: ghi hiệu ứng vào sổ idempotent đúng
 * một lần theo idempotency key. Là handler mặc định để schedule chạy
 * thật end-to-end khi chưa gắn handler nghiệp vụ; module khác đăng
 * ký handler riêng qua port {@link ScheduleActionHandler}.
 */
@Component
public class LogActionHandler implements ScheduleActionHandler {

    private static final Logger LOG =
            LoggerFactory.getLogger(LogActionHandler.class);
    private final ScheduleEffectLedger ledger;

    public LogActionHandler(ScheduleEffectLedger ledger) {
        this.ledger = ledger;
    }

    @Override
    public String key() {
        return "log";
    }

    @Override
    public void execute(Context context) {
        boolean first = ledger.recordOnce(context.tenantId(),
                context.idempotencyKey(), "log",
                context.scheduleKey() + "@" + context.scheduledFor());
        if (first) {
            LOG.info("schedule occurrence {} {}",
                    context.scheduleKey(), context.scheduledFor());
        }
    }
}

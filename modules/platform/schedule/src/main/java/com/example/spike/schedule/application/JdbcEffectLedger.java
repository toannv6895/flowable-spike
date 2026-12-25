package com.example.spike.schedule.application;

import java.time.Instant;

import com.example.spike.schedule.api.ScheduleEffectLedger;
import com.example.spike.schedule.infrastructure.JdbcScheduleStore;
import org.springframework.stereotype.Component;

/** Sổ hiệu ứng idempotent trên bảng sched_effect. */
@Component
public class JdbcEffectLedger implements ScheduleEffectLedger {

    private final JdbcScheduleStore store;

    public JdbcEffectLedger(JdbcScheduleStore store) {
        this.store = store;
    }

    @Override
    public boolean recordOnce(String tenantId, String idempotencyKey,
            String effectType, String detail) {
        return store.recordEffectOnce(tenantId, idempotencyKey,
                effectType, detail, Instant.now());
    }
}

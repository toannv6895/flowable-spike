package com.example.spike;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;

import com.example.spike.sla.application.SlaSummaryService;
import com.example.spike.sla.domain.IndicatorStatuses;
import com.example.spike.sla.domain.InstanceStates;
import com.example.spike.sla.infrastructure.persistence.SlaInstanceEntity;
import org.junit.jupiter.api.Test;

/**
 * Regression W2-GEN-3 / W3-SLA-2: a fresh 4h SLA must not be atRisk;
 * atRisk starts when at most 25% of the createdAt-to-dueAt window remains.
 */
class SlaWave3RegressionTest {

    private final SlaSummaryService summary = new SlaSummaryService();
    private final Instant created = Instant.parse("2026-12-22T00:00:00Z");

    private SlaInstanceEntity instance(Instant completionDue) {
        SlaInstanceEntity entity = new SlaInstanceEntity();
        entity.setTenantId("default");
        entity.setDefinitionKey("loanApplicationSLA");
        entity.setDefinitionVersion(1);
        entity.setDefinitionSnapshot("{}");
        entity.setScopeType("TASK");
        entity.setScopeId("scope-1");
        entity.setState(InstanceStates.ACTIVE);
        entity.setTimezone("Asia/Ho_Chi_Minh");
        entity.setCreatedAt(created);
        entity.setCompletionDue(completionDue);
        return entity;
    }

    @Test
    void freshFourHourSlaIsOnTrackNotAtRisk() {
        SlaInstanceEntity entity = instance(created.plusSeconds(4 * 3600));
        var view = summary.summarize(entity, created.plusSeconds(60));
        assertThat(view.minutesRemaining()).isEqualTo(239);
        assertThat(view.status()).isEqualTo(IndicatorStatuses.ON_TRACK);
    }

    @Test
    void atRiskWhenQuarterOfWindowRemains() {
        SlaInstanceEntity entity = instance(created.plusSeconds(4 * 3600));
        assertThat(summary.summarize(entity, created.plusSeconds(3 * 3600)).status())
                .isEqualTo(IndicatorStatuses.AT_RISK);
        assertThat(summary.summarize(entity, created.plusSeconds(2 * 3600)).status())
                .isEqualTo(IndicatorStatuses.ON_TRACK);
    }
}

package com.example.spike.hub;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;

import com.example.spike.history.application.DomainEventTrendService;
import com.example.spike.history.domain.HistoryException;
import com.example.spike.hub.application.HubInstanceService;
import com.example.spike.hub.domain.HubException;
import org.junit.jupiter.api.Test;

/**
 * Wave1b hub-audit dev round 1: trend filter validation (adv-3)
 * and instance bulk guard rails (ui-4). Endpoint behaviour
 * (delete/full variable/scoped trail) is covered by API probe.
 */
class HubAuditWave1bDevRound1UnitTest {

    @Test
    void trendRejectsUnknownCategoryAndOutOfRangeDays() {
        DomainEventTrendService trend = new DomainEventTrendService(null);
        assertThatThrownBy(() -> trend.trend("default", 30, "BOGUS", null))
                .isInstanceOf(HistoryException.class);
        assertThatThrownBy(() -> trend.trend("default", -5, null, null))
                .isInstanceOf(HistoryException.class);
        assertThatThrownBy(() -> trend.trend("default", 100000, null, null))
                .isInstanceOf(HistoryException.class);
        assertThatThrownBy(() -> trend.trend("default", 0, null, null))
                .isInstanceOf(HistoryException.class);
    }

    @Test
    void bulkRejectsUnknownActionAndEmptyItems() {
        HubInstanceService instances = new HubInstanceService(
                null, null, null, null, null, null, null, null);
        assertThatThrownBy(() -> instances.bulk(null, "bogus", null,
                List.of(new HubInstanceService.BulkItem("case", "x"))))
                .isInstanceOf(HubException.class);
        assertThatThrownBy(() -> instances.bulk(null, "delete", null,
                List.of()))
                .isInstanceOf(HubException.class);
    }
}

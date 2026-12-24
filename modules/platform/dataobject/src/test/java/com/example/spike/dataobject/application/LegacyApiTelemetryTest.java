package com.example.spike.dataobject.application;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import com.example.spike.dataobject.api.LegacyApiTelemetry.CounterKey;
import org.junit.jupiter.api.Test;

/** Đếm telemetry + phân loại consumer (P3.1). */
class LegacyApiTelemetryTest {

    @Test
    void countersAggregateByTenantOperationConsumerOwnerOutcome() {
        LegacyApiTelemetryImpl telemetry = new LegacyApiTelemetryImpl();
        telemetry.record("t1", "instance.search", "form", "legacy", "ok");
        telemetry.record("t1", "instance.search", "form", "legacy", "ok");
        telemetry.record("t1", "instance.create", "rest", "record",
                "DATA_OBJECT_INSTANCE_INVALID");
        telemetry.recordSystemActorCall();

        var snapshot = telemetry.snapshot();
        assertThat(snapshot.totalCalls()).isEqualTo(3);
        assertThat(snapshot.systemActorCalls()).isEqualTo(1);
        assertThat(snapshot.counters()).containsEntry(
                new CounterKey("t1", "instance.search", "form", "legacy", "ok"), 2L);

        telemetry.reset();
        assertThat(telemetry.snapshot().totalCalls()).isZero();
    }

    @Test
    void classifyConsumerFromCallStack() {
        assertThat(LegacyApiTelemetryImpl.classify(List.of(
                "com.example.spike.dataobject.application.DataObjectInstanceServiceImpl",
                "com.example.spike.dataobject.api.DataObjectController")))
                .isEqualTo("rest");
        assertThat(LegacyApiTelemetryImpl.classify(List.of(
                "com.example.spike.dataobject.application.DataObjectInstanceServiceImpl",
                "com.example.spike.form.application.FormDatasourceService")))
                .isEqualTo("form");
        assertThat(LegacyApiTelemetryImpl.classify(List.of(
                "com.example.spike.dataobject.application.DataObjectInstanceServiceImpl",
                "com.example.spike.dataobject.engine.DataObjectTask")))
                .isEqualTo("engine-task");
        assertThat(LegacyApiTelemetryImpl.classify(List.of(
                "com.example.spike.design.application.AppPackageService")))
                .isEqualTo("design");
    }
}

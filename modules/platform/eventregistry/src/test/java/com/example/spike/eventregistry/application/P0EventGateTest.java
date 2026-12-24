package com.example.spike.eventregistry.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.spike.eventregistry.api.EventRegistryException;
import org.junit.jupiter.api.Test;

/**
 * P0 gate family A-&gt;B (DL-P0-03): an empty identity is never system
 * at the Channel/Event gate and receives exactly the 403 a declared
 * caller without the permission receives.
 */
class P0EventGateTest {

    private final EventAccessControl gate = new EventAccessControl();

    @Test
    void emptyIdentityGetsSameForbiddenAsDeclaredWithoutPermission() {
        // GĐ5 F-G5-01: danh tính rỗng bị từ chối ngay khi dựng,
        // không tenant mặc định, không system-bypass.
        assertThatThrownBy(() -> gate.identity(null, null, null))
                .isInstanceOf(EventRegistryException.class);
        var empty = gate.identity("nobody", "tenant-a", null);
        assertThat(empty.isSystem()).isFalse();
        assertThatThrownBy(() -> gate.requireAccessEvents(empty))
                .isInstanceOfSatisfying(EventRegistryException.class, e -> {
                    assertThat(e.getErrorCode()).isEqualTo("EVENT_FORBIDDEN");
                    assertThat(e.getStatus()).isEqualTo(403);
                    assertThat(e.getMessage()).isEqualTo(
                            "Permission access-events is required");
                });
        assertThatThrownBy(() -> gate.requireAccessChannels(empty))
                .isInstanceOfSatisfying(EventRegistryException.class, e -> {
                    assertThat(e.getErrorCode()).isEqualTo("EVENT_FORBIDDEN");
                    assertThat(e.getStatus()).isEqualTo(403);
                    assertThat(e.getMessage()).isEqualTo(
                            "Permission access-channels is required");
                });

        var declaredNoPermission =
                gate.identity("alice", "tenant-a", "access-forms");
        assertThatThrownBy(() -> gate.requireAccessEvents(declaredNoPermission))
                .isInstanceOfSatisfying(EventRegistryException.class, e -> {
                    assertThat(e.getErrorCode()).isEqualTo("EVENT_FORBIDDEN");
                    assertThat(e.getStatus()).isEqualTo(403);
                    assertThat(e.getMessage()).isEqualTo(
                            "Permission access-events is required");
                });
    }

    @Test
    void declaredWithPermissionPassesPerPermission() {
        var events = gate.identity("alice", "tenant-a", "access-events");
        assertThatCode(() -> gate.requireAccessEvents(events))
                .doesNotThrowAnyException();
        assertThatThrownBy(() -> gate.requireAccessChannels(events))
                .isInstanceOf(EventRegistryException.class);

        var channels = gate.identity("alice", "tenant-a", "access-channels");
        assertThatCode(() -> gate.requireAccessChannels(channels))
                .doesNotThrowAnyException();
        assertThat(channels.effectiveTenant()).isEqualTo("tenant-a");
    }
}

package com.example.spike.eventregistry.relay;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import com.example.spike.eventregistry.api.EventRegistryException;
import com.example.spike.eventregistry.application.EventRuntimeService;

/**
 * Event Registry bridge: dedupKey = eventId (F8), duplicate is
 * success, config errors are permanent, outbound channels fall back
 * to sendOutbound.
 */
class EventRegistryDeliveryHandlerTest {

    private final EventRuntimeService runtime =
            mock(EventRuntimeService.class);
    private final EventInbox inbox = mock(EventInbox.class);
    private final EventRegistryDeliveryHandler handler =
            new EventRegistryDeliveryHandler(runtime, inbox);

    private DeliveryContext delivery(String consumerKey) {
        UUID eventId = UUID.randomUUID();
        return new DeliveryContext(UUID.randomUUID(), eventId, "tenant-a",
                consumerKey, RelayConstants.KIND_EVENT_REGISTRY,
                "record.transitioned", 1, "leaveRequest",
                UUID.randomUUID(), 3L, null, null, UUID.randomUUID(), 0,
                "user-1", "ui", "{\"toStatus\":\"APPROVED\"}",
                "sha256:test", Instant.now(), 1);
    }

    @SuppressWarnings("unchecked")
    private void inboxRunsEffect() {
        when(inbox.processOnce(any(), any(), any(), any()))
                .thenAnswer(invocation -> {
                    Supplier<String> effect = invocation.getArgument(3);
                    return new EventInbox.ProcessResult(false,
                            effect.get());
                });
    }

    private EventRuntimeService.PublishResult result(boolean duplicate,
                                                     String error) {
        return new EventRuntimeService.PublishResult(7L,
                "record.transitioned", "leaveChannel", "INBOUND",
                duplicate ? "DUPLICATE" : "RECEIVED", duplicate,
                Map.of(), error);
    }

    @Test
    void publishesWithEventIdAsDedupKeyAndEnvelopePayload() {
        inboxRunsEffect();
        when(runtime.publishInbound(any(), any(), any(), any(), any(),
                any())).thenReturn(result(false, null));
        DeliveryContext delivery = delivery("eventRegistry:leaveChannel");
        handler.handle(delivery);
        ArgumentCaptor<Map<String, Object>> payload =
                ArgumentCaptor.forClass(Map.class);
        verify(runtime).publishInbound(eq("tenant-a"),
                eq("leaveChannel"), isNull(),
                payload.capture(),
                eq(delivery.eventId().toString()),
                eq(RelayConstants.SOURCE_RELAY));
        assertEquals(delivery.eventId().toString(),
                payload.getValue().get("eventId"));
        assertEquals("APPROVED", payload.getValue().get("toStatus"));
        assertEquals(delivery.correlationId().toString(),
                payload.getValue().get("correlationId"));
    }

    @Test
    void duplicatePublishIsSuccess() {
        inboxRunsEffect();
        when(runtime.publishInbound(any(), any(), any(), any(), any(),
                any())).thenReturn(result(true, null));
        handler.handle(delivery("eventRegistry:leaveChannel"));
    }

    @Test
    void publishErrorIsTransient() {
        inboxRunsEffect();
        when(runtime.publishInbound(any(), any(), any(), any(), any(),
                any())).thenReturn(result(false, "engine down"));
        assertThrows(DeliveryFailure.Transient.class,
                () -> handler.handle(
                        delivery("eventRegistry:leaveChannel")));
    }

    @Test
    void missingChannelIsPermanent() {
        inboxRunsEffect();
        when(runtime.publishInbound(any(), any(), any(), any(), any(),
                any())).thenThrow(new EventRegistryException(
                        "CHANNEL_DEFINITION_NOT_FOUND", 404, "no channel"));
        assertThrows(DeliveryFailure.Permanent.class,
                () -> handler.handle(
                        delivery("eventRegistry:leaveChannel")));
    }

    @Test
    void outboundChannelFallsBackToSendOutbound() {
        inboxRunsEffect();
        when(runtime.publishInbound(any(), any(), any(), any(), any(),
                any())).thenThrow(new EventRegistryException(
                        "CHANNEL_NOT_INBOUND", 400, "not inbound"));
        when(runtime.sendOutbound(any(), any(), any(), any(), any(),
                any())).thenReturn(result(false, null));
        DeliveryContext delivery = delivery("eventRegistry:webhookOut");
        handler.handle(delivery);
        verify(runtime).sendOutbound(eq("tenant-a"), eq("webhookOut"),
                isNull(), any(),
                eq(delivery.eventId().toString()),
                eq(RelayConstants.SOURCE_RELAY));
    }

    @Test
    void malformedConsumerKeyIsPermanent() {
        assertThrows(DeliveryFailure.Permanent.class,
                () -> handler.handle(delivery("eventRegistry")));
    }

    @Test
    void backoffGrowsCapsAndJitters() {
        for (int i = 0; i < 50; i++) {
            long first = EventOutboxRelay.backoffSeconds(1, 5, 300);
            assertTrue(first >= 5 && first <= 6, "first=" + first);
            long capped = EventOutboxRelay.backoffSeconds(20, 5, 300);
            assertTrue(capped >= 300 && capped <= 360,
                    "capped=" + capped);
        }
    }
}

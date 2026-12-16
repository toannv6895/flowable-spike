package com.example.spike;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;

import com.example.spike.notification.application.NotificationService;
import com.example.spike.notification.domain.EmailSendResult;
import com.example.spike.notification.infrastructure.persistence.EmailQueueEntity;
import com.example.spike.sla.application.SlaEmailNotificationSender;
import com.example.spike.sla.domain.AuditEventTypes;
import com.example.spike.sla.infrastructure.persistence.SlaAuditEntity;
import com.example.spike.sla.infrastructure.persistence.SlaAuditRepository;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/**
 * SLA email action enqueues into the shared notification queue (source
 * "sla", cc/bodyType preserved, already-rendered body verbatim) and audits
 * EMAIL_SENT / EMAIL_QUEUED / EMAIL_FAILED honestly from the queue outcome.
 */
class SlaEmailNotificationSenderTest {

    @Test
    void auditsOutcomeOfNotificationQueue() {
        assertAudit(EmailSendResult.sent(), AuditEventTypes.EMAIL_SENT);
        assertAudit(EmailSendResult.queued("smtp not configured"), AuditEventTypes.EMAIL_QUEUED);
        assertAudit(EmailSendResult.failed("smtp down"), AuditEventTypes.EMAIL_FAILED);
    }

    private void assertAudit(EmailSendResult result, String expectedEventType) {
        NotificationService notificationService = mock(NotificationService.class);
        EmailQueueEntity queuedRow = new EmailQueueEntity("default",
                "a@example.com", "lead@example.com", "Subject", "Body ${literal}",
                "html", NotificationService.SOURCE_SLA, null, null, Instant.now());
        when(notificationService.enqueueRendered(any(), any(), any(), any(), any(),
                any(), any(), any(), any()))
                .thenReturn(new NotificationService.QueuedEmail(queuedRow, result));
        SlaAuditRepository auditRepository = mock(SlaAuditRepository.class);
        SlaEmailNotificationSender sender =
                new SlaEmailNotificationSender(notificationService, auditRepository);

        sender.sendEmail("default", 42L, List.of("a@example.com"),
                List.of("lead@example.com"), "Subject", "Body ${literal}", "html");

        // Goes through the common queue, not a direct SMTP send.
        verify(notificationService).enqueueRendered(eq("default"),
                eq(List.of("a@example.com")), eq(List.of("lead@example.com")),
                eq("Subject"), eq("Body ${literal}"), eq("html"),
                eq(NotificationService.SOURCE_SLA), isNull(), isNull());
        ArgumentCaptor<SlaAuditEntity> captor = ArgumentCaptor.forClass(SlaAuditEntity.class);
        verify(auditRepository).save(captor.capture());
        assertEquals(expectedEventType, captor.getValue().getEventType());
        assertEquals("default", captor.getValue().getTenantId());
        assertEquals(42L, captor.getValue().getSlaInstanceId());
        assertTrue(captor.getValue().getDetail().contains("queueId="),
                captor.getValue().getDetail());
    }
}

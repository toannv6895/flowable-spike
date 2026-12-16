package com.example.spike;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;

import com.example.spike.notification.EmailSender;
import com.example.spike.notification.EmailSendResult;
import com.example.spike.sla.application.SlaEmailNotificationSender;
import com.example.spike.sla.domain.AuditEventTypes;
import com.example.spike.sla.infrastructure.persistence.SlaAuditEntity;
import com.example.spike.sla.infrastructure.persistence.SlaAuditRepository;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** SLA email action audits EMAIL_SENT / EMAIL_QUEUED / EMAIL_FAILED honestly. */
class SlaEmailNotificationSenderTest {

    @Test
    void auditsOutcomeOfNotificationModule() {
        assertAudit(EmailSendResult.sent(), AuditEventTypes.EMAIL_SENT);
        assertAudit(EmailSendResult.queued("smtp not configured"), AuditEventTypes.EMAIL_QUEUED);
        assertAudit(EmailSendResult.failed("smtp down"), AuditEventTypes.EMAIL_FAILED);
    }

    private void assertAudit(EmailSendResult result, String expectedEventType) {
        EmailSender emailSender = mock(EmailSender.class);
        when(emailSender.send(any())).thenReturn(result);
        SlaAuditRepository auditRepository = mock(SlaAuditRepository.class);
        SlaEmailNotificationSender sender = new SlaEmailNotificationSender(emailSender, auditRepository);

        sender.sendEmail("default", 42L, List.of("a@example.com"), List.of(),
                "Subject", "Body", "text");

        ArgumentCaptor<SlaAuditEntity> captor = ArgumentCaptor.forClass(SlaAuditEntity.class);
        verify(auditRepository).save(captor.capture());
        assertEquals(expectedEventType, captor.getValue().getEventType());
        assertEquals("default", captor.getValue().getTenantId());
        assertEquals(42L, captor.getValue().getSlaInstanceId());
    }
}

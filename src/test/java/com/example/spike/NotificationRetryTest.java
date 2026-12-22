package com.example.spike;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.Optional;

import com.example.spike.notification.application.EmailSender;
import com.example.spike.notification.application.NotificationService;
import com.example.spike.notification.application.NotificationTemplateRenderer;
import com.example.spike.notification.domain.EmailSendResult;
import com.example.spike.notification.domain.EmailStatuses;
import com.example.spike.notification.domain.NotificationException;
import com.example.spike.notification.infrastructure.persistence.EmailQueueEntity;
import com.example.spike.notification.infrastructure.persistence.EmailQueueRepository;
import org.junit.jupiter.api.Test;

/**
 * Manual retry of QUEUED/FAILED email rows: same row, honest outcome,
 * SENT never re-sent, cross-tenant id indistinguishable from missing.
 */
class NotificationRetryTest {

    private EmailQueueEntity row(String status) {
        EmailQueueEntity entity = new EmailQueueEntity("default",
                "a@example.com", "", "Subject", "Body", null,
                NotificationService.SOURCE_API_TEST, null, null,
                Instant.now());
        if (EmailStatuses.FAILED.equals(status)) {
            entity.markFailed("smtp down");
        } else if (EmailStatuses.SENT.equals(status)) {
            entity.markSent(Instant.now());
        }
        return entity;
    }

    private NotificationService service(EmailQueueRepository repository,
                                        EmailSender sender) {
        return new NotificationService(repository,
                new NotificationTemplateRenderer(), sender);
    }

    @Test
    void retryFailedRowSendsAndMarksSent() {
        EmailQueueRepository repository = mock(EmailQueueRepository.class);
        EmailSender sender = mock(EmailSender.class);
        EmailQueueEntity entity = row(EmailStatuses.FAILED);
        when(repository.findByIdAndTenantId(7L, "default"))
                .thenReturn(Optional.of(entity));
        when(repository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(sender.send(any())).thenReturn(EmailSendResult.sent());

        EmailQueueEntity retried = service(repository, sender)
                .retry("default", 7L);

        assertEquals(EmailStatuses.SENT, retried.getStatus());
    }

    @Test
    void retryQueuedRowWhileUnconfiguredRestsQueued() {
        EmailQueueRepository repository = mock(EmailQueueRepository.class);
        EmailSender sender = mock(EmailSender.class);
        EmailQueueEntity entity = row(EmailStatuses.QUEUED);
        when(repository.findByIdAndTenantId(7L, "default"))
                .thenReturn(Optional.of(entity));
        when(repository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(sender.send(any()))
                .thenReturn(EmailSendResult.queued("smtp not configured"));

        EmailQueueEntity retried = service(repository, sender)
                .retry("default", 7L);

        assertEquals(EmailStatuses.QUEUED, retried.getStatus());
    }

    @Test
    void retrySentRowIsRejectedWithoutSending() {
        EmailQueueRepository repository = mock(EmailQueueRepository.class);
        EmailSender sender = mock(EmailSender.class);
        when(repository.findByIdAndTenantId(7L, "default"))
                .thenReturn(Optional.of(row(EmailStatuses.SENT)));

        NotificationException error = assertThrows(
                NotificationException.class,
                () -> service(repository, sender).retry("default", 7L));

        assertEquals(409, error.getStatus());
        verify(sender, never()).send(any());
    }

    @Test
    void retryUnknownOrCrossTenantIdIsNotFound() {
        EmailQueueRepository repository = mock(EmailQueueRepository.class);
        EmailSender sender = mock(EmailSender.class);
        when(repository.findByIdAndTenantId(7L, "other-tenant"))
                .thenReturn(Optional.empty());

        NotificationException error = assertThrows(
                NotificationException.class,
                () -> service(repository, sender).retry("other-tenant", 7L));

        assertEquals(404, error.getStatus());
        verify(sender, never()).send(any());
    }
}

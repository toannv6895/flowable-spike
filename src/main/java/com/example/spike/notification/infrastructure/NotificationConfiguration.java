package com.example.spike.notification.infrastructure;

import com.example.spike.notification.application.EmailSender;
import com.example.spike.notification.application.NotificationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Notification infrastructure wiring: the single SMTP {@link EmailSender}
 * behind the email queue (Lifecycle automation, SLA, API test-send).
 */
@Configuration
public class NotificationConfiguration {

    @Bean
    public EmailSender emailSender(NotificationProperties properties,
                                   NotificationSecretResolver secretResolver) {
        return new SmtpEmailSender(properties, secretResolver);
    }
}

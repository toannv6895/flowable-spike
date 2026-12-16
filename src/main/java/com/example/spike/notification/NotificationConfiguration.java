package com.example.spike.notification;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Platform notification module wiring (SMTP email). */
@Configuration
@EnableConfigurationProperties(NotificationProperties.class)
public class NotificationConfiguration {

    @Bean
    public EmailSender emailSender(NotificationProperties properties,
                                   NotificationSecretResolver secretResolver) {
        return new SmtpEmailSender(properties, secretResolver);
    }
}

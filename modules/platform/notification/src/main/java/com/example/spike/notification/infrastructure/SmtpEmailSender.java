package com.example.spike.notification.infrastructure;

import com.example.spike.notification.application.EmailSender;
import com.example.spike.notification.application.NotificationProperties;
import com.example.spike.notification.domain.EmailMessage;
import com.example.spike.notification.domain.EmailSendResult;
import com.example.spike.secrets.api.SecretContext;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Properties;
import java.util.function.Supplier;

import jakarta.mail.MessagingException;
import jakarta.mail.internet.MimeMessage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.mail.javamail.MimeMessageHelper;

/**
 * SMTP email sender built on spring-boot-starter-mail
 * ({@link JavaMailSenderImpl} + {@link MimeMessageHelper}).
 *
 * <p>State machine, so callers can audit honestly:
 * <ul>
 *   <li>mail disabled ({@code spike.notification.mail.enabled=false}, the
 *       default) → {@code QUEUED_NOT_CONFIGURED}, nothing is sent;</li>
 *   <li>enabled but host/from missing, a credential is a plain value instead
 *       of a {@code secret://} reference, the secret cannot be resolved, no
 *       recipients, or the SMTP server rejects/fails → {@code FAILED};</li>
 *   <li>SMTP accepts the message → {@code SENT}.</li>
 * </ul>
 * The {@link JavaMailSender} is built lazily on first send (secrets resolved
 * then, never logged) and cached. The supplier seam lets tests inject a fake
 * transport while still exercising a real {@link MimeMessage}.
 */
public class SmtpEmailSender implements EmailSender {

    private static final Logger log = LoggerFactory.getLogger(SmtpEmailSender.class);
    private static final int MAX_DETAIL_LENGTH = 500;

    private final NotificationProperties properties;
    private final NotificationSecretResolver secretResolver;
    private final Supplier<JavaMailSender> mailSenderSupplier;
    private volatile JavaMailSender mailSender;

    public SmtpEmailSender(NotificationProperties properties,
                           NotificationSecretResolver secretResolver) {
        this(properties, secretResolver, null);
    }

    /** Test seam: supply the transport instead of building one from properties. */
    public SmtpEmailSender(NotificationProperties properties,
                           NotificationSecretResolver secretResolver,
                           Supplier<JavaMailSender> mailSenderSupplier) {
        this.properties = properties;
        this.secretResolver = secretResolver;
        this.mailSenderSupplier = mailSenderSupplier;
    }

    @Override
    public EmailSendResult send(EmailMessage message) {
        NotificationProperties.Mail mail = properties.getMail();
        if (!mail.isEnabled()) {
            return EmailSendResult.queued("smtp not configured (spike.notification.mail.enabled=false)");
        }
        if (isBlank(mail.getHost()) || isBlank(mail.getFrom())) {
            return EmailSendResult.failed("smtp enabled but host/from is not configured");
        }
        List<String> to = clean(message.to());
        if (to.isEmpty()) {
            return EmailSendResult.failed("no recipients");
        }
        String username = null;
        String password = null;
        try {
            SecretContext context = SecretContext.operator(
                    SecretContext.Purpose.OPERATOR,
                    SecretContext.Destination.of(
                            mail.isSsl() ? "smtps" : "smtp",
                            mail.getHost(), mail.getPort()));
            username = secretResolver.resolve(context,
                    mail.getUsernameSecret());
            password = secretResolver.resolve(context,
                    mail.getPasswordSecret());
            JavaMailSender sender = mailSender(username, password);
            MimeMessage mime = sender.createMimeMessage();
            MimeMessageHelper helper = new MimeMessageHelper(mime, false,
                    StandardCharsets.UTF_8.name());
            helper.setFrom(mail.getFrom().trim());
            helper.setTo(to.toArray(String[]::new));
            List<String> cc = clean(message.cc());
            if (!cc.isEmpty()) {
                helper.setCc(cc.toArray(String[]::new));
            }
            helper.setSubject(message.subject() == null ? "" : message.subject());
            helper.setText(message.body() == null ? "" : message.body(), message.isHtml());
            sender.send(mime);
            return EmailSendResult.sent();
        } catch (MessagingException | RuntimeException e) {
            String detail = scrub(e.getClass().getSimpleName() + ": " + e.getMessage(),
                    username, password);
            log.warn("SMTP send failed: {}", detail);
            return EmailSendResult.failed(detail);
        }
    }

    private JavaMailSender mailSender(String username, String password) {
        JavaMailSender local = mailSender;
        if (local != null) {
            return local;
        }
        synchronized (this) {
            if (mailSender == null) {
                mailSender = mailSenderSupplier != null
                        ? mailSenderSupplier.get()
                        : buildMailSender(username, password);
            }
            return mailSender;
        }
    }

    private JavaMailSender buildMailSender(String username, String password) {
        NotificationProperties.Mail mail = properties.getMail();
        JavaMailSenderImpl sender = new JavaMailSenderImpl();
        sender.setHost(mail.getHost().trim());
        sender.setPort(mail.getPort());
        sender.setDefaultEncoding(StandardCharsets.UTF_8.name());
        if (username != null) {
            sender.setUsername(username);
        }
        if (password != null) {
            sender.setPassword(password);
        }
        Properties javaMail = sender.getJavaMailProperties();
        javaMail.put("mail.transport.protocol", "smtp");
        if (mail.getLocalHost() != null && !mail.getLocalHost().isBlank()) {
            javaMail.put("mail.smtp.localhost", mail.getLocalHost().trim());
        }
        javaMail.put("mail.smtp.auth", Boolean.toString(username != null));
        javaMail.put("mail.smtp.starttls.enable", Boolean.toString(mail.isStarttls() && !mail.isSsl()));
        javaMail.put("mail.smtp.ssl.enable", Boolean.toString(mail.isSsl()));
        javaMail.put("mail.smtp.connectiontimeout", Integer.toString(mail.getConnectionTimeoutMs()));
        javaMail.put("mail.smtp.timeout", Integer.toString(mail.getReadTimeoutMs()));
        javaMail.put("mail.smtp.writetimeout", Integer.toString(mail.getWriteTimeoutMs()));
        return sender;
    }

    private static List<String> clean(List<String> addresses) {
        if (addresses == null) {
            return List.of();
        }
        return addresses.stream()
                .filter(a -> a != null && !a.isBlank())
                .map(String::trim)
                .toList();
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    /** Removes credential values from an error detail before it is audited/logged. */
    private static String scrub(String detail, String... secrets) {
        String result = detail == null ? "" : detail;
        for (String secret : secrets) {
            if (secret != null && !secret.isBlank()) {
                result = result.replace(secret, "***");
            }
        }
        return result.length() > MAX_DETAIL_LENGTH
                ? result.substring(0, MAX_DETAIL_LENGTH) : result;
    }
}

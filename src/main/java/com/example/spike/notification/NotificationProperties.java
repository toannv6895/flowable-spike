package com.example.spike.notification;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Platform notification (SMTP) configuration.
 *
 * <p>Credentials are only ever {@code secret://name} references
 * ({@code username-secret} / {@code password-secret}); plain values are
 * rejected at send time and never logged. The referenced values are resolved
 * from {@code spike.notification.secrets.<name>} configuration or the
 * {@code NOTIFICATION_SECRET_<NAME>} environment variable (in production:
 * Vault/KMS injected as environment).
 *
 * <p>Mail is disabled by default: with {@code enabled=false} senders report
 * {@link EmailSendResult.Status#QUEUED_NOT_CONFIGURED} so callers can audit
 * the intent instead of silently dropping it.
 */
@ConfigurationProperties(prefix = "spike.notification")
public class NotificationProperties {

    private final Mail mail = new Mail();

    public Mail getMail() {
        return mail;
    }

    public static class Mail {
        private boolean enabled;
        private String host;
        private int port = 587;
        private String from;
        private String usernameSecret;
        private String passwordSecret;
        private boolean starttls = true;
        private String localHost;
        private boolean ssl;
        private int connectionTimeoutMs = 10_000;
        private int readTimeoutMs = 10_000;
        private int writeTimeoutMs = 10_000;

        public boolean isEnabled() { return enabled; }
        public void setEnabled(boolean enabled) { this.enabled = enabled; }
        public String getHost() { return host; }
        public void setHost(String host) { this.host = host; }
        public int getPort() { return port; }
        public void setPort(int port) { this.port = port; }
        public String getFrom() { return from; }
        public void setFrom(String from) { this.from = from; }
        public String getUsernameSecret() { return usernameSecret; }
        public void setUsernameSecret(String usernameSecret) { this.usernameSecret = usernameSecret; }
        public String getPasswordSecret() { return passwordSecret; }
        public void setPasswordSecret(String passwordSecret) { this.passwordSecret = passwordSecret; }
        public String getLocalHost() { return localHost; }
        public void setLocalHost(String localHost) { this.localHost = localHost; }
        public boolean isStarttls() { return starttls; }
        public void setStarttls(boolean starttls) { this.starttls = starttls; }
        public boolean isSsl() { return ssl; }
        public void setSsl(boolean ssl) { this.ssl = ssl; }
        public int getConnectionTimeoutMs() { return connectionTimeoutMs; }
        public void setConnectionTimeoutMs(int connectionTimeoutMs) { this.connectionTimeoutMs = connectionTimeoutMs; }
        public int getReadTimeoutMs() { return readTimeoutMs; }
        public void setReadTimeoutMs(int readTimeoutMs) { this.readTimeoutMs = readTimeoutMs; }
        public int getWriteTimeoutMs() { return writeTimeoutMs; }
        public void setWriteTimeoutMs(int writeTimeoutMs) { this.writeTimeoutMs = writeTimeoutMs; }
    }
}

package com.example.spike;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;

import com.example.spike.notification.domain.EmailMessage;
import com.example.spike.notification.domain.EmailSendResult;
import com.example.spike.notification.application.NotificationProperties;
import com.example.spike.notification.infrastructure.NotificationSecretResolver;
import com.example.spike.notification.infrastructure.SmtpEmailSender;
import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.springframework.mail.MailSendException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessagePreparator;
import org.springframework.mock.env.MockEnvironment;

/**
 * SMTP sender tests: queued fallback, secret:// enforcement, a fake
 * JavaMailSender seam capturing a real MimeMessage, and a real
 * JavaMailSenderImpl talking SMTP to a local fake SMTP server socket
 * (GreenMail not needed; no extra test dependency).
 */
class SmtpEmailSenderTest {

    private NotificationProperties properties(boolean enabled) {
        NotificationProperties properties = new NotificationProperties();
        properties.getMail().setEnabled(enabled);
        properties.getMail().setHost("smtp.example.com");
        properties.getMail().setPort(587);
        properties.getMail().setFrom("sla@example.com");
        return properties;
    }

    private EmailMessage message() {
        return new EmailMessage(List.of("assignee@example.com"), List.of("lead@example.com"),
                "SLA breach", "<b>Overdue</b>", "html");
    }

    @Test
    void disabledMailQueuesInsteadOfSending() {
        FakeMailSender fake = new FakeMailSender();
        SmtpEmailSender sender = new SmtpEmailSender(properties(false),
                new NotificationSecretResolver(new MockEnvironment()), () -> fake);

        EmailSendResult result = sender.send(message());

        assertEquals(EmailSendResult.Status.QUEUED_NOT_CONFIGURED, result.status());
        assertTrue(fake.sent.isEmpty());
    }

    @Test
    void enabledWithoutHostOrFromFails() {
        NotificationProperties properties = properties(true);
        properties.getMail().setHost("");
        SmtpEmailSender sender = new SmtpEmailSender(properties,
                new NotificationSecretResolver(new MockEnvironment()), FakeMailSender::new);

        assertEquals(EmailSendResult.Status.FAILED, sender.send(message()).status());
    }

    @Test
    void plainPasswordIsRejectedAndNeverEchoed() {
        NotificationProperties properties = properties(true);
        properties.getMail().setUsernameSecret("secret://smtp-user");
        properties.getMail().setPasswordSecret("plain-password-value");
        MockEnvironment env = new MockEnvironment()
                .withProperty("spike.notification.secrets.smtp-user", "smtp-user");
        SmtpEmailSender sender = new SmtpEmailSender(properties,
                new NotificationSecretResolver(env), FakeMailSender::new);

        EmailSendResult result = sender.send(message());

        assertEquals(EmailSendResult.Status.FAILED, result.status());
        assertFalse(result.detail().contains("plain-password-value"));
    }

    @Test
    void unresolvableSecretFails() {
        NotificationProperties properties = properties(true);
        properties.getMail().setPasswordSecret("secret://missing-secret");
        SmtpEmailSender sender = new SmtpEmailSender(properties,
                new NotificationSecretResolver(new MockEnvironment()), FakeMailSender::new);

        EmailSendResult result = sender.send(message());

        assertEquals(EmailSendResult.Status.FAILED, result.status());
        // Raw reference is never echoed (P0 residual no-oracle).
        assertFalse(result.detail().contains("secret://missing-secret"));
    }

    @Test
    void fakeTransportCapturesRealMimeMessage() throws Exception {
        FakeMailSender fake = new FakeMailSender();
        SmtpEmailSender sender = new SmtpEmailSender(properties(true),
                new NotificationSecretResolver(new MockEnvironment()), () -> fake);

        EmailSendResult result = sender.send(message());

        assertEquals(EmailSendResult.Status.SENT, result.status());
        assertEquals(1, fake.sent.size());
        MimeMessage mime = fake.sent.get(0);
        assertEquals("sla@example.com", mime.getFrom()[0].toString());
        assertEquals("assignee@example.com",
                mime.getRecipients(MimeMessage.RecipientType.TO)[0].toString());
        assertEquals("lead@example.com",
                mime.getRecipients(MimeMessage.RecipientType.CC)[0].toString());
        assertEquals("SLA breach", mime.getSubject());
        assertTrue(mime.getContentType().contains("text/html"));
        assertTrue(String.valueOf(mime.getContent()).contains("Overdue"));
    }

    @Test
    void smtpFailureIsFailedAndScrubsPassword() {
        NotificationProperties properties = properties(true);
        properties.getMail().setUsernameSecret("secret://smtp-user");
        properties.getMail().setPasswordSecret("secret://smtp-password");
        MockEnvironment env = new MockEnvironment()
                .withProperty("spike.notification.secrets.smtp-user", "smtp-user")
                .withProperty("spike.notification.secrets.smtp-password", "s3cr3t-value");
        FakeMailSender fake = new FakeMailSender();
        fake.failure = new MailSendException("auth failed for s3cr3t-value");
        SmtpEmailSender sender = new SmtpEmailSender(properties,
                new NotificationSecretResolver(env), () -> fake);

        EmailSendResult result = sender.send(message());

        assertEquals(EmailSendResult.Status.FAILED, result.status());
        assertFalse(result.detail().contains("s3cr3t-value"));
    }

    @Test
    void realSmtpProtocolAgainstLocalFakeServer() throws Exception {
        assumeLocalhostTcpDataWorks();
        try (FakeSmtpServer server = new FakeSmtpServer()) {
            NotificationProperties properties = properties(true);
            properties.getMail().setHost("127.0.0.1");
            properties.getMail().setPort(server.port());
            properties.getMail().setStarttls(false);
            properties.getMail().setLocalHost("127.0.0.1");
            properties.getMail().setUsernameSecret("secret://smtp-user");
            properties.getMail().setPasswordSecret("secret://smtp-password");
            MockEnvironment env = new MockEnvironment()
                    .withProperty("spike.notification.secrets.smtp-user", "smtp-user")
                    .withProperty("spike.notification.secrets.smtp-password", "s3cr3t-value");
            SmtpEmailSender sender = new SmtpEmailSender(properties,
                    new NotificationSecretResolver(env));

            EmailSendResult result = sender.send(new EmailMessage(
                    List.of("assignee@example.com"), List.of(), "SLA breach local",
                    "Overdue body", "text"));

            assertEquals(EmailSendResult.Status.SENT, result.status(),
                    result.detail() + " transcript=" + server.lines);
            server.awaitData();
            String transcript = String.join("\n", server.lines);
            assertTrue(transcript.contains("MAIL FROM:<sla@example.com>"), transcript);
            assertTrue(transcript.contains("RCPT TO:<assignee@example.com>"), transcript);
            assertTrue(transcript.contains("Subject: SLA breach local"), transcript);
            assertTrue(transcript.contains("Overdue body"), transcript);
            assertFalse(transcript.contains("s3cr3t-value"), "password must be base64 AUTH, not plain");
        }
    }

    /**
     * The sandbox blocks Java localhost TCP data (connect succeeds, bytes
     * never arrive — verified with a raw socket probe), so a real SMTP
     * socket conversation (this fake server or GreenMail alike) is BLOCKED
     * here and skipped; it runs on a dev machine / CI. The fake-transport
     * MimeMessage test above covers message construction in the sandbox.
     */
    private void assumeLocalhostTcpDataWorks() {
        try (ServerSocket probeServer = new ServerSocket(0)) {
            Thread echo = new Thread(() -> {
                try (Socket accepted = probeServer.accept()) {
                    accepted.getOutputStream().write("220 probe\r\n"
                            .getBytes(StandardCharsets.UTF_8));
                    accepted.getOutputStream().flush();
                } catch (Exception ignored) {
                    // probe client gave up
                }
            });
            echo.setDaemon(true);
            echo.start();
            try (Socket client = new Socket()) {
                client.connect(new java.net.InetSocketAddress("127.0.0.1",
                        probeServer.getLocalPort()), 2_000);
                client.setSoTimeout(2_000);
                String greeting = new BufferedReader(new InputStreamReader(
                        client.getInputStream(), StandardCharsets.UTF_8)).readLine();
                Assumptions.assumeTrue(greeting != null && greeting.startsWith("220"),
                        "BLOCKED: Java localhost TCP data blocked in sandbox");
            }
        } catch (org.opentest4j.TestAbortedException aborted) {
            throw aborted;
        } catch (Exception e) {
            Assumptions.abort("BLOCKED: Java localhost TCP unavailable in sandbox: " + e);
        }
    }

    /** JavaMailSender seam capturing real MimeMessages. */
    static final class FakeMailSender implements JavaMailSender {
        final List<MimeMessage> sent = new ArrayList<>();
        RuntimeException failure;

        @Override
        public MimeMessage createMimeMessage() {
            return new MimeMessage(Session.getInstance(new Properties()));
        }

        @Override
        public MimeMessage createMimeMessage(InputStream contentStream) {
            try {
                return new MimeMessage(Session.getInstance(new Properties()), contentStream);
            } catch (Exception e) {
                throw new MailSendException("cannot parse", e);
            }
        }

        @Override
        public void send(MimeMessage... mimeMessages) {
            if (failure != null) {
                throw failure;
            }
            for (MimeMessage mime : mimeMessages) {
                try {
                    mime.saveChanges();
                } catch (Exception e) {
                    throw new MailSendException("saveChanges failed", e);
                }
            }
            sent.addAll(List.of(mimeMessages));
        }

        @Override
        public void send(MimeMessagePreparator... preparators) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void send(SimpleMailMessage... simpleMessages) {
            throw new UnsupportedOperationException();
        }
    }

    /** Minimal SMTP server: EHLO/AUTH LOGIN/MAIL/RCPT/DATA/QUIT. */
    static final class FakeSmtpServer implements AutoCloseable {
        final List<String> lines = new CopyOnWriteArrayList<>();
        private final ServerSocket serverSocket;
        private final Thread thread;
        private final AtomicReference<Exception> error = new AtomicReference<>();

        FakeSmtpServer() throws Exception {
            serverSocket = new ServerSocket(0);
            thread = new Thread(this::serve, "fake-smtp");
            thread.setDaemon(true);
            thread.start();
        }

        int port() {
            return serverSocket.getLocalPort();
        }

        private static void crlf(PrintWriter out, String line) {
            out.print(line + "\r\n");
            out.flush();
        }

        void awaitData() throws Exception {
            thread.join(10_000);
            if (error.get() != null) {
                throw error.get();
            }
        }

        private void serve() {
            try (Socket socket = serverSocket.accept();
                 BufferedReader in = new BufferedReader(new InputStreamReader(
                         socket.getInputStream(), StandardCharsets.UTF_8));
                 PrintWriter out = new PrintWriter(new OutputStreamWriter(
                         socket.getOutputStream(), StandardCharsets.UTF_8), true)) {
                crlf(out, "220 fake.smtp ESMTP");
                boolean inData = false;
                boolean authUser = false;
                boolean authPassword = false;
                String line;
                while ((line = in.readLine()) != null) {
                    lines.add(line);
                    String upper = line.toUpperCase();
                    if (inData) {
                        if (line.equals(".")) {
                            inData = false;
                            crlf(out, "250 OK queued");
                        }
                    } else if (authUser) {
                        authUser = false;
                        authPassword = true;
                        crlf(out, "334 UGFzc3dvcmQ6");
                    } else if (authPassword) {
                        authPassword = false;
                        crlf(out, "235 Authentication successful");
                    } else if (upper.startsWith("EHLO") || upper.startsWith("HELO")) {
                        crlf(out, "250-fake.smtp");
                        crlf(out, "250 AUTH LOGIN");
                    } else if (upper.startsWith("AUTH LOGIN")) {
                        if (upper.trim().equals("AUTH LOGIN")) {
                            authUser = true;
                            crlf(out, "334 VXNlcm5hbWU6");
                        } else {
                            authPassword = true;
                            crlf(out, "334 UGFzc3dvcmQ6");
                        }
                    } else if (upper.startsWith("MAIL FROM") || upper.startsWith("RCPT TO")
                            || upper.startsWith("RSET") || upper.startsWith("NOOP")) {
                        crlf(out, "250 OK");
                    } else if (upper.startsWith("DATA")) {
                        inData = true;
                        crlf(out, "354 End data with <CR><LF>.<CR><LF>");
                    } else if (upper.startsWith("QUIT")) {
                        crlf(out, "221 Bye");
                        return;
                    } else {
                        crlf(out, "250 OK");
                    }
                }
            } catch (Exception e) {
                if (!serverSocket.isClosed()) {
                    error.set(e);
                }
            }
        }

        @Override
        public void close() throws Exception {
            serverSocket.close();
        }
    }
}

package com.example.spike.eventregistry.external;

import java.util.ArrayList;
import java.util.List;
import java.util.Properties;

import com.example.spike.eventregistry.application.EventSecretResolver;
import com.example.spike.eventregistry.domain.ChannelDefinition;
import com.example.spike.secrets.api.SecretContext;
import jakarta.mail.Flags;
import jakarta.mail.Folder;
import jakarta.mail.Message;
import jakarta.mail.MessagingException;
import jakarta.mail.Multipart;
import jakarta.mail.Part;
import jakarta.mail.Session;
import jakarta.mail.Store;
import jakarta.mail.Transport;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;
import jakarta.mail.search.FlagTerm;
import org.springframework.stereotype.Component;

/**
 * Jakarta Mail (Angus) implementation of {@link EmailTransport}: SMTP send
 * for outbound channels, IMAP poll for inbound channels.
 *
 * <p>Options: host, port, username, passwordSecretRef (secret://), ssl,
 * startTls; outbound from/to (destination = to) and subject; inbound
 * destination = folder (default INBOX), onlyUnseen (default true),
 * maxMessages, markSeen / deleteAfterFetch after a successful fetch.
 * Fetch marks/deletes only when configured; the runtime dedup key
 * (Message-ID) still guards against double delivery.
 */
@Component
public class JakartaMailEmailTransport implements EmailTransport {

    private final EventSecretResolver secretResolver;

    public JakartaMailEmailTransport(EventSecretResolver secretResolver) {
        this.secretResolver = secretResolver;
    }

    @Override
    public String send(ChannelDefinition channel, String subject, String body) {
        try {
            Session session = session(channel, "smtp");
            MimeMessage message = new MimeMessage(session);
            String from = firstNonBlank(channel.option("from"), channel.option("username"));
            if (from != null) {
                message.setFrom(new InternetAddress(from));
            }
            message.setRecipients(Message.RecipientType.TO,
                    InternetAddress.parse(channel.destination()));
            message.setSubject(subject, "UTF-8");
            message.setText(body, "UTF-8");
            String username = channel.option("username");
            if (username == null) {
                Transport.send(message);
            } else {
                try (Transport transport = session.getTransport("smtp")) {
                    transport.connect(channel.option("host"), port(channel, 25),
                            username, password(channel, "smtp"));
                    transport.sendMessage(message, message.getAllRecipients());
                }
            }
            return "SMTP mail sent to " + channel.destination();
        } catch (MessagingException e) {
            throw new IllegalStateException("SMTP send failed: " + e.getMessage(), e);
        }
    }

    @Override
    public List<EmailMessage> fetch(ChannelDefinition channel) {
        String folderName = firstNonBlank(channel.destination(), "INBOX");
        boolean markSeen = booleanOption(channel, "markSeen", true);
        boolean delete = booleanOption(channel, "deleteAfterFetch", false);
        int max = intOption(channel, "maxMessages", 20);
        try (Store store = connectStore(channel)) {
            Folder folder = store.getFolder(folderName);
            folder.open(markSeen || delete ? Folder.READ_WRITE : Folder.READ_ONLY);
            try {
                Message[] messages = booleanOption(channel, "onlyUnseen", true)
                        ? folder.search(new FlagTerm(new Flags(Flags.Flag.SEEN), false))
                        : folder.getMessages();
                List<EmailMessage> result = new ArrayList<>();
                for (Message message : messages) {
                    if (result.size() >= max) {
                        break;
                    }
                    result.add(new EmailMessage(messageId(message), message.getSubject(),
                            from(message), textBody(message)));
                    if (markSeen) {
                        message.setFlag(Flags.Flag.SEEN, true);
                    }
                    if (delete) {
                        message.setFlag(Flags.Flag.DELETED, true);
                    }
                }
                return result;
            } finally {
                folder.close(delete);
            }
        } catch (MessagingException e) {
            throw new IllegalStateException("IMAP fetch failed: " + e.getMessage(), e);
        }
    }

    @Override
    public String testConnection(ChannelDefinition channel) {
        try {
            if (channel.isInbound()) {
                try (Store store = connectStore(channel)) {
                    return "IMAP connected to " + channel.option("host")
                            + " folder " + firstNonBlank(channel.destination(), "INBOX");
                }
            }
            Session session = session(channel, "smtp");
            try (Transport transport = session.getTransport("smtp")) {
                String username = channel.option("username");
                if (username == null) {
                    transport.connect();
                } else {
                    transport.connect(channel.option("host"), port(channel, 25),
                            username, password(channel, "smtp"));
                }
                return "SMTP connected to " + channel.option("host");
            }
        } catch (MessagingException e) {
            throw new IllegalStateException("Email connection test failed: "
                    + e.getMessage(), e);
        }
    }

    private Store connectStore(ChannelDefinition channel) throws MessagingException {
        Session session = session(channel, "imap");
        Store store = session.getStore(booleanOption(channel, "ssl", false) ? "imaps" : "imap");
        String username = channel.option("username");
        if (username == null) {
            store.connect(channel.option("host"), port(channel, 143), null, null);
        } else {
            store.connect(channel.option("host"), port(channel, 143),
                    username, password(channel, "smtp"));
        }
        return store;
    }

    private Session session(ChannelDefinition channel, String protocol) {
        Properties props = new Properties();
        String host = channel.option("host");
        props.put("mail." + protocol + ".host", host == null ? "" : host);
        props.put("mail." + protocol + ".port",
                String.valueOf(port(channel, "smtp".equals(protocol) ? 25 : 143)));
        props.put("mail." + protocol + ".connectiontimeout", "10000");
        props.put("mail." + protocol + ".timeout", "10000");
        if (channel.option("username") != null) {
            props.put("mail." + protocol + ".auth", "true");
        }
        if (booleanOption(channel, "ssl", false)) {
            props.put("mail." + protocol + ".ssl.enable", "true");
        }
        if (booleanOption(channel, "startTls", false)) {
            props.put("mail." + protocol + ".starttls.enable", "true");
        }
        return Session.getInstance(props);
    }

    private String password(ChannelDefinition channel, String protocol) {
        String ref = channel.option("passwordSecretRef");
        if (ref == null) {
            return null;
        }
        boolean ssl = booleanOption(channel, "ssl", false);
        String scheme = ssl ? protocol + "s" : protocol;
        int fallback = "smtp".equals(protocol) ? 25 : 143;
        String value = secretResolver.resolve(
                SecretContext.tenant(channel.effectiveTenant(),
                        SecretContext.Purpose.CHANNEL_EXTERNAL,
                        SecretContext.Destination.of(scheme,
                                channel.option("host"),
                                port(channel, fallback))), ref);
        if (value == null) {
            throw new IllegalStateException(
                    "Email password secret cannot be resolved "
                            + "for the requested scope");
        }
        return value;
    }

    private String messageId(Message message) throws MessagingException {
        String[] headers = message.getHeader("Message-ID");
        return headers == null || headers.length == 0 ? null : headers[0];
    }

    private String from(Message message) throws MessagingException {
        return message.getFrom() == null || message.getFrom().length == 0
                ? null : message.getFrom()[0].toString();
    }

    private String textBody(Part part) throws MessagingException {
        try {
            Object content = part.getContent();
            if (content instanceof String text) {
                return text;
            }
            if (content instanceof Multipart multipart) {
                for (int i = 0; i < multipart.getCount(); i++) {
                    Part child = multipart.getBodyPart(i);
                    if (child.isMimeType("text/plain")) {
                        return textBody(child);
                    }
                }
                return multipart.getCount() == 0 ? "" : textBody(multipart.getBodyPart(0));
            }
            return content == null ? "" : String.valueOf(content);
        } catch (java.io.IOException e) {
            throw new MessagingException("Cannot read mail body: " + e.getMessage(), e);
        }
    }

    private int port(ChannelDefinition channel, int fallback) {
        return intOption(channel, "port", fallback);
    }

    private int intOption(ChannelDefinition channel, String name, int fallback) {
        String value = channel.option(name);
        return value == null ? fallback : Integer.parseInt(value.trim());
    }

    private boolean booleanOption(ChannelDefinition channel, String name, boolean fallback) {
        String value = channel.option(name);
        return value == null ? fallback : Boolean.parseBoolean(value.trim());
    }

    private String firstNonBlank(String... values) {
        for (String value : values) {
            if (value != null && !value.isBlank()) {
                return value;
            }
        }
        return null;
    }
}

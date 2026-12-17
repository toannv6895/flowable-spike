package com.example.spike.eventregistry.external;

import java.util.List;

import com.example.spike.eventregistry.domain.ChannelDefinition;

/**
 * Seam for the Email channel (EVT-06 subset): IMAP poll inbound, SMTP send
 * outbound. Production implementation is Jakarta Mail (Angus); tests inject
 * a fake through this interface. The mailbox password only ever comes from
 * options.passwordSecretRef (secret://), never a plain model value.
 */
public interface EmailTransport {

    /** One fetched mail. dedupId is the Message-ID header when present. */
    record EmailMessage(String dedupId, String subject, String from, String body) {
    }

    /** Sends one mail through SMTP; returns a detail string for audit. */
    String send(ChannelDefinition channel, String subject, String body);

    /** Fetches up to options.maxMessages mails from the IMAP folder. */
    List<EmailMessage> fetch(ChannelDefinition channel);

    /** Real connection test detail; throws on failure. */
    String testConnection(ChannelDefinition channel);
}

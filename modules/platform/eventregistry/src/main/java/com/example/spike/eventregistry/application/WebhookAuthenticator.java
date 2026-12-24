package com.example.spike.eventregistry.application;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import com.example.spike.eventregistry.domain.ChannelDefinition;
import com.example.spike.eventregistry.domain.ChannelTypes;
import com.example.spike.secrets.api.SecretContext;
import org.springframework.stereotype.Component;

/**
 * Inbound REST webhook authentication: API key (constant-time compare, or
 * SHA-256 hash comparison when only a hash is configured) and HMAC-SHA256
 * hex signature over the raw body. Secrets come from secret:// references.
 */
@Component
public class WebhookAuthenticator {

    private final EventSecretResolver secretResolver;

    public WebhookAuthenticator(EventSecretResolver secretResolver) {
        this.secretResolver = secretResolver;
    }

    public record AuthResult(boolean ok, String detail) {
    }

    public AuthResult authenticate(ChannelDefinition channel, String providedValue, String rawBody) {
        String mode = channel.authMode() == null ? ChannelTypes.AUTH_NONE : channel.authMode();
        if (ChannelTypes.AUTH_NONE.equals(mode)) {
            return new AuthResult(true, "no auth configured");
        }
        if (providedValue == null || providedValue.isBlank()) {
            return new AuthResult(false, "missing authentication header");
        }
        // Inbound verify: the value never leaves this machine,
        // so a tenant-store reference is allowed (matrix §3.4).
        String secret = secretResolver.resolve(
                SecretContext.tenant(channel.effectiveTenant(),
                        SecretContext.Purpose.CHANNEL_INBOUND, null),
                channel.authSecretRef(), true);
        if (ChannelTypes.AUTH_API_KEY.equals(mode)) {
            if (secret != null) {
                return new AuthResult(constantTimeEquals(secret, providedValue),
                        "api key check");
            }
            String hash = secretResolver.resolveHash(
                    SecretContext.tenant(channel.effectiveTenant(),
                            SecretContext.Purpose.CHANNEL_INBOUND, null),
                    channel.authSecretRef());
            if (hash != null) {
                return new AuthResult(constantTimeEquals(hash, sha256Hex(providedValue)),
                        "api key hash check");
            }
            return new AuthResult(false, "webhook secret is not configured on the server");
        }
        if (ChannelTypes.AUTH_HMAC.equals(mode)) {
            if (secret == null) {
                return new AuthResult(false, "webhook secret is not configured on the server");
            }
            String expected = hmacHex(secret, rawBody == null ? "" : rawBody);
            String provided = providedValue.trim().toLowerCase()
                    .replaceFirst("^sha256=", "");
            return new AuthResult(constantTimeEquals(expected, provided), "hmac check");
        }
        return new AuthResult(false, "unknown auth mode " + mode);
    }

    /**
     * Signature header value for an outbound webhook to
     * {@code destinationUrl}, or null when not applicable. The
     * secret scope binds to that exact destination.
     */
    public String outboundAuthValue(ChannelDefinition channel,
                                    String rawBody,
                                    String destinationUrl) {
        String mode = channel.authMode() == null ? ChannelTypes.AUTH_NONE : channel.authMode();
        // Outbound: HMAC sends only a signature (tenant store
        // allowed); apiKey sends the value itself to a
        // designer-chosen destination (tenant store refused,
        // operator binding with fixed destination only).
        String secret = secretResolver.resolve(
                SecretContext.tenant(channel.effectiveTenant(),
                        SecretContext.Purpose.CHANNEL_OUTBOUND,
                        SecretContext.Destination.fromUrl(destinationUrl)),
                channel.authSecretRef(),
                ChannelTypes.AUTH_HMAC.equals(mode));
        if (secret == null || ChannelTypes.AUTH_NONE.equals(mode)) {
            return null;
        }
        return ChannelTypes.AUTH_HMAC.equals(mode) ? hmacHex(secret, rawBody) : secret;
    }

    public static String hmacHex(String secret, String body) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(body.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException("HMAC computation failed", e);
        }
    }

    public static String sha256Hex(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException("SHA-256 computation failed", e);
        }
    }

    private boolean constantTimeEquals(String expected, String provided) {
        return MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8),
                provided.getBytes(StandardCharsets.UTF_8));
    }
}

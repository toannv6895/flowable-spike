package com.example.spike.secrets.application;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

import com.example.spike.secrets.api.BoundSecretPort;
import com.example.spike.secrets.api.SecretContext;
import com.example.spike.secrets.api.SecretLookup;
import com.example.spike.secrets.api.SecretRefs;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/**
 * {@link BoundSecretPort} implementation: tenant-store refs read
 * ciphertext + version in one tenant-predicated query (the
 * version is the fingerprint, so a rotate is visible on the very
 * next resolve), operator refs delegate to the existing binding
 * resolver unchanged. No value cache anywhere on this path.
 */
@Service
public class BoundSecretResolver implements BoundSecretPort {

    private final JdbcTemplate jdbc;
    private final TenantSecretCrypto crypto;
    private final SecretLookup legacy;

    public BoundSecretResolver(JdbcTemplate jdbc,
                               TenantSecretCrypto crypto,
                               SecretLookup legacy) {
        this.jdbc = jdbc;
        this.crypto = crypto;
        this.legacy = legacy;
    }

    @Override
    public ResolvedSecret resolveBound(SecretContext context,
                                       String secretRef) {
        if (context == null || secretRef == null
                || (context.destination() == null
                        && context.purpose()
                                != SecretContext.Purpose
                                        .CHANNEL_INBOUND)) {
            throw notFound();
        }
        String tenantStoreName =
                SecretRefs.tenantStoreName(secretRef);
        if (tenantStoreName != null) {
            return resolveTenantStore(context, tenantStoreName);
        }
        if (SecretRefs.tenantName(secretRef) == null) {
            throw notFound();
        }
        String value = legacy.resolveOrNull(context, secretRef);
        if (value == null || value.isBlank()) {
            throw notFound();
        }
        return new ResolvedSecret(value,
                "op:" + sha256(value));
    }

    private ResolvedSecret resolveTenantStore(
            SecretContext context, String name) {
        String tenant = context.tenantId();
        if (!context.isTenantAuthored() || tenant == null
                || tenant.isBlank() || !crypto.enabled()) {
            throw notFound();
        }
        List<Map<String, Object>> rows = jdbc.queryForList(
                "select ciphertext, version from tenant_secret "
                        + "where tenant_id = ? and name = ?",
                tenant, name);
        if (rows.isEmpty()) {
            throw notFound();
        }
        String ciphertext = (String) rows.get(0).get("ciphertext");
        Object version = rows.get(0).get("version");
        String value;
        try {
            value = crypto.decrypt(tenant, name, ciphertext);
        } catch (RuntimeException e) {
            throw notFound();
        }
        if (value == null || value.isBlank()) {
            throw notFound();
        }
        return new ResolvedSecret(value, "tenant:" + version);
    }

    private static RuntimeException notFound() {
        return new PlatformSecretResolver
                .SecretResolutionException("SECRET_NOT_FOUND");
    }

    private static String sha256(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest
                    .getInstance("SHA-256")
                    .digest(value.getBytes(
                            StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw notFound();
        }
    }
}

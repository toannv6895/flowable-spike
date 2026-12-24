package com.example.spike.secrets.application;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;

import com.example.spike.secrets.api.BoundSecretPort;
import com.example.spike.secrets.api.SecretContext;
import com.example.spike.secrets.api.SecretLookup;
import com.example.spike.secrets.api.SecretRefs;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * {@link BoundSecretPort} implementation: the single gate a
 * tenant-store secret resolves through at runtime. Scope is
 * checked before any lookup and every failure is the same
 * generic {@link SecretNotFoundException}, so a caller cannot
 * probe another tenant's secret names, purposes or
 * destinations. Nothing here logs a reference or a value.
 */
@Component
public class BoundSecretResolver implements BoundSecretPort {

    private final TenantSecretStoreService tenantStore;
    private final SecretLookup legacy;

    @Autowired
    public BoundSecretResolver(
            TenantSecretStoreService tenantStore,
            SecretLookup legacy) {
        this.tenantStore = tenantStore;
        this.legacy = legacy;
    }

    @Override
    public ResolvedSecret resolveBound(SecretContext context,
                                       String secretRef) {
        if (secretRef == null || secretRef.isBlank()
                || context == null
                || !context.isTenantAuthored()
                || context.tenantId() == null
                || context.purpose()
                        == SecretContext.Purpose.OPERATOR
                || context.purpose()
                        == SecretContext.Purpose.PLATFORM
                || !destinationShapeOk(context)) {
            throw new SecretNotFoundException();
        }
        String storeName = SecretRefs.tenantStoreName(secretRef);
        if (storeName != null) {
            ResolvedSecret resolved = tenantStore == null ? null
                    : tenantStore.resolveBoundTenant(
                            context.tenantId(), storeName);
            if (resolved == null || resolved.value() == null
                    || resolved.value().isBlank()) {
                throw new SecretNotFoundException();
            }
            return resolved;
        }
        if (secretRef.startsWith(SecretRefs.TENANT_STORE_PREFIX)) {
            // Malformed tenant-store name: never reinterpreted
            // as a legacy or backend reference.
            throw new SecretNotFoundException();
        }
        if (SecretRefs.tenantName(secretRef) != null) {
            // Legacy tenant reference: the operator binding for
            // exactly this tenant/purpose/destination decides,
            // with the caller's context passed through unchanged.
            String value = legacy == null ? null
                    : legacy.resolveOrNull(context, secretRef);
            if (value == null || value.isBlank()) {
                throw new SecretNotFoundException();
            }
            return new ResolvedSecret(value,
                    "op:" + sha256Hex(value));
        }
        throw new SecretNotFoundException();
    }

    private static boolean destinationShapeOk(
            SecretContext context) {
        return context.purpose()
                == SecretContext.Purpose.CHANNEL_INBOUND
                ? context.destination() == null
                : context.destination() != null;
    }

    private static String sha256Hex(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest
                    .getInstance("SHA-256").digest(
                            value.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}

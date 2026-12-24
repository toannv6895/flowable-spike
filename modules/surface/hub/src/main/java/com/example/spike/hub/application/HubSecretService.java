package com.example.spike.hub.application;

import com.example.spike.audit.api.AuditDefaults;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.example.spike.hub.api.HubException;
import com.example.spike.secrets.api.TenantSecrets;
import com.example.spike.secrets.api.TenantSecrets.TenantSecretException;
import org.springframework.stereotype.Service;
import com.example.spike.web.api.HeaderAccessService;

/**
 * Hub tenant-secret admin (design §5.2): write-only surface over
 * {@link TenantSecrets}. Responses carry metadata only — never a
 * value, not even masked or its exact length — and audit rows
 * carry the name and version only.
 *
 * <p>Gate: {@code hub:secret:read} / {@code hub:secret:write},
 * operator/admin by default. The Cluster Reader role deliberately
 * does <em>not</em> pass, unlike other Hub read areas:
 * {@link HubAccessControl#canRead} grants the reader every read,
 * so both checks here use the write-side rule (operator or the
 * exact/wildcard fine-grained grant); holding write also implies
 * read, per the Hub permission model. No empty-identity bypass.
 */
@Service
public class HubSecretService {

    public static final String PERM_SECRET_READ = "hub:secret:read";
    public static final String PERM_SECRET_WRITE = "hub:secret:write";
    static final String RES_SECRET = "hubSecret";
    static final String ERR_SECRET_UNAVAILABLE =
            "HUB_SECRET_UNAVAILABLE";

    private final HubSupport support;
    private final TenantSecrets secrets;

    public HubSecretService(HubSupport support, TenantSecrets secrets) {
        this.support = support;
        this.secrets = secrets;
    }

    public Map<String, Object> list(
            HeaderAccessService.Identity identity) {
        require(identity, false);
        return support.audited(identity, AuditDefaults.VIEW, "secret.list", RES_SECRET,
                support.tenant(identity), null, () -> {
                    TenantSecrets.Listing listing = call(() ->
                            secrets.list(support.tenant(identity)));
                    Map<String, Object> body = new LinkedHashMap<>();
                    body.put("items", listing.items().stream()
                            .map(HubSecretService::view).toList());
                    body.put("total", listing.total());
                    return body;
                });
    }

    /** Create or rotate; the value is never echoed back. */
    public Map<String, Object> put(
            HeaderAccessService.Identity identity, String name,
            Object rawValue) {
        require(identity, true);
        return support.audited(identity, AuditDefaults.SECRET, "secret.put", RES_SECRET,
                name, null, () -> {
                    if (!(rawValue instanceof String value)) {
                        throw HubException.invalid(
                                "Secret value must be a string");
                    }
                    return view(call(() -> secrets.put(
                            support.tenant(identity), name, value,
                            identity.userId())));
                });
    }

    public Map<String, Object> delete(
            HeaderAccessService.Identity identity, String name) {
        require(identity, true);
        return support.audited(identity, AuditDefaults.SECRET, "secret.delete", RES_SECRET,
                name, null, () -> {
                    call(() -> {
                        secrets.delete(support.tenant(identity), name);
                        return null;
                    });
                    Map<String, Object> body = new LinkedHashMap<>();
                    body.put("name", name);
                    body.put("deleted", true);
                    return body;
                });
    }

    private static void require(HeaderAccessService.Identity identity,
                                boolean write) {
        List<String> groups = List.copyOf(identity.groups());
        boolean allowed = write
                ? HubAccessControl.canWrite(groups, PERM_SECRET_WRITE)
                : HubAccessControl.canWrite(groups, PERM_SECRET_READ)
                        || HubAccessControl.canWrite(groups,
                                PERM_SECRET_WRITE);
        if (!allowed) {
            throw HubException.forbidden();
        }
    }

    /** Metadata view; the reference is safe to show, the value is
     * not part of this surface at all. */
    static Map<String, Object> view(TenantSecrets.Metadata metadata) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", metadata.name());
        body.put("reference", "secret://tenant/" + metadata.name());
        body.put("version", metadata.version());
        body.put("createdBy", metadata.createdBy());
        body.put("updatedBy", metadata.updatedBy());
        body.put("createdAt", metadata.createdAt() == null ? null
                : metadata.createdAt().toString());
        body.put("updatedAt", metadata.updatedAt() == null ? null
                : metadata.updatedAt().toString());
        return body;
    }

    private static <T> T call(java.util.function.Supplier<T> work) {
        try {
            return work.get();
        } catch (TenantSecretException e) {
            throw switch (e.kind()) {
                case INVALID -> HubException.invalid(e.getMessage());
                case NOT_FOUND -> HubException.notFound("Secret");
                case UNAVAILABLE -> new HubException(
                        ERR_SECRET_UNAVAILABLE, 503, e.getMessage());
            };
        }
    }
}

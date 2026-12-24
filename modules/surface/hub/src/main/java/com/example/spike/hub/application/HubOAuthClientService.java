package com.example.spike.hub.application;

import java.net.URI;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.example.spike.hub.api.HubException;
import com.example.spike.secrets.api.OAuthClientAdmin;
import com.example.spike.secrets.api.OAuthClientAdmin.OAuthClientException;
import org.springframework.stereotype.Service;
import com.example.spike.web.api.HeaderAccessService;

/**
 * Hub OAuth2 client admin (design 2026-12-24 §3.3):
 * tenant-scoped CRUD over {@link OAuthClientAdmin}. Responses
 * carry the registration including the secret
 * <em>reference</em> — never a secret value, which this surface
 * does not accept in any field: an unknown field (in
 * particular a plain {@code clientSecret}) is a 400, not
 * silently dropped. Audit detail carries only key, version,
 * changed field names and token host — not the full clientId,
 * not the secret reference, never a value. Disabling an
 * ACTIVE client or rotating a credential-bearing field
 * revokes minted tokens (denylist immediately, RFC 7009 at
 * {@code revocationUrl} when registered); the audit detail
 * marks that with {@code tokenRevoke=cutover} and the
 * response carries {@code tokenRevocation} outcome counts
 * (pending/revoked/unsupported) — counts only, never a token
 * value or hash.
 *
 * <p>Gate: {@code hub:oauth:read} / {@code hub:oauth:write},
 * operator/admin by default. The Cluster Reader role
 * deliberately does <em>not</em> pass, as with tenant secrets:
 * both checks use the write-side rule (operator or the
 * exact/wildcard fine-grained grant); holding write also
 * implies read. No empty-identity bypass. Another tenant's
 * client is 404, indistinguishable from missing.
 */
@Service
public class HubOAuthClientService {

    public static final String PERM_OAUTH_READ = "hub:oauth:read";
    public static final String PERM_OAUTH_WRITE = "hub:oauth:write";
    static final String RES_OAUTH_CLIENT = "oauth-client";
    static final String ERR_CONFLICT =
            "HUB_OAUTH_CLIENT_CONFLICT";
    static final String ERR_ACTIVE = "HUB_OAUTH_CLIENT_ACTIVE";

    private static final Set<String> FIELDS = Set.of(
            "displayName", "tokenUrl", "tokenExchangeUrl",
            "clientId", "clientSecretRef", "authMethod", "scope",
            "audience", "allowedPropagationModes", "status",
            "expectedVersion", "revocationUrl");

    private final HubSupport support;
    private final OAuthClientAdmin clients;

    public HubOAuthClientService(HubSupport support,
                                 OAuthClientAdmin clients) {
        this.support = support;
        this.clients = clients;
    }

    public Map<String, Object> list(
            HeaderAccessService.Identity identity) {
        require(identity, false);
        return support.audited(identity, "oauth-client.list",
                RES_OAUTH_CLIENT, support.tenant(identity), null,
                () -> {
                    OAuthClientAdmin.Listing listing = call(() ->
                            clients.list(support.tenant(identity)));
                    Map<String, Object> body = new LinkedHashMap<>();
                    body.put("items", listing.items().stream()
                            .map(HubOAuthClientService::view)
                            .toList());
                    body.put("total", listing.total());
                    return body;
                });
    }

    public Map<String, Object> get(
            HeaderAccessService.Identity identity, String key) {
        require(identity, false);
        return support.audited(identity, "oauth-client.get",
                RES_OAUTH_CLIENT, key, "key=" + key,
                () -> view(call(() -> clients.get(
                        support.tenant(identity), key)),
                        summary(identity, key)));
    }

    /**
     * Create ({@code expectedVersion} absent) or replace
     * (matching {@code expectedVersion}); a stale version or a
     * create over an existing key is 409, never a silent
     * overwrite.
     */
    public Map<String, Object> put(
            HeaderAccessService.Identity identity, String key,
            Map<String, Object> body) {
        require(identity, true);
        OAuthClientAdmin.ClientDraft draft = draft(body);
        Long expectedVersion = expectedVersion(body);
        OAuthClientAdmin.Client before = existing(identity, key);
        long intendedVersion = expectedVersion == null
                ? 1L : expectedVersion + 1L;
        String detail = "key=" + key + " version="
                + intendedVersion + " changed="
                + changedFields(before, draft)
                + " host=" + tokenHost(draft.tokenUrl())
                + (revokesMinted(before, draft)
                        ? " tokenRevoke=cutover" : "");
        return support.audited(identity, "oauth-client.put",
                RES_OAUTH_CLIENT, key, detail, () -> {
                    OAuthClientAdmin.Client saved = call(() ->
                            clients.put(support.tenant(identity),
                                    key, draft, identity.userId(),
                                    expectedVersion));
                    return view(saved, summary(identity, key));
                });
    }

    public Map<String, Object> delete(
            HeaderAccessService.Identity identity, String key) {
        require(identity, true);
        return support.audited(identity, "oauth-client.delete",
                RES_OAUTH_CLIENT, key,
                "key=" + key + " tokenRevoke=cutover", () -> {
                    call(() -> {
                        clients.delete(support.tenant(identity),
                                key);
                        return null;
                    });
                    Map<String, Object> body = new LinkedHashMap<>();
                    body.put("clientKey", key);
                    body.put("deleted", true);
                    return body;
                });
    }

    /** Outcome counts; another tenant's key is 404 here too. */
    private OAuthClientAdmin.RevocationSummary summary(
            HeaderAccessService.Identity identity, String key) {
        return call(() -> clients.revocationSummary(
                support.tenant(identity), key));
    }

    /** Mirror of the store cutover rule, for audit detail. */
    private static boolean revokesMinted(
            OAuthClientAdmin.Client before,
            OAuthClientAdmin.ClientDraft draft) {
        if (before == null || !OAuthClientAdmin.STATUS_ACTIVE
                .equals(before.status())) {
            return false;
        }
        String status = draft.status() == null
                || draft.status().isBlank()
                ? OAuthClientAdmin.STATUS_ACTIVE
                : draft.status().trim().toUpperCase();
        return OAuthClientAdmin.STATUS_DISABLED.equals(status)
                || !eq(before.tokenUrl(), draft.tokenUrl())
                || !eq(before.tokenExchangeUrl(),
                        draft.tokenExchangeUrl())
                || !eq(before.clientId(), draft.clientId())
                || !eq(before.clientSecretRef(),
                        draft.clientSecretRef())
                || !eq(before.authMethod(),
                        draft.authMethod() == null
                                || draft.authMethod().isBlank()
                                ? OAuthClientAdmin
                                        .AUTH_METHOD_POST
                                : draft.authMethod().trim()
                                        .toUpperCase())
                || !eq(before.revocationUrl(),
                        draft.revocationUrl());
    }

    private OAuthClientAdmin.Client existing(
            HeaderAccessService.Identity identity, String key) {
        try {
            return clients.get(support.tenant(identity), key);
        } catch (OAuthClientException e) {
            if (e.kind() == OAuthClientException.Kind.NOT_FOUND) {
                return null;
            }
            throw map(e);
        }
    }

    /** Names of fields whose value changes; never the values. */
    private static String changedFields(
            OAuthClientAdmin.Client before,
            OAuthClientAdmin.ClientDraft draft) {
        if (before == null) {
            return "create";
        }
        List<String> changed = new ArrayList<>();
        if (!eq(before.displayName(), draft.displayName())) {
            changed.add("displayName");
        }
        if (!eq(before.tokenUrl(), draft.tokenUrl())) {
            changed.add("tokenUrl");
        }
        if (!eq(before.tokenExchangeUrl(),
                draft.tokenExchangeUrl())) {
            changed.add("tokenExchangeUrl");
        }
        if (!eq(before.clientId(), draft.clientId())) {
            changed.add("clientId");
        }
        if (!eq(before.clientSecretRef(),
                draft.clientSecretRef())) {
            changed.add("clientSecretRef");
        }
        if (!eq(before.authMethod(), draft.authMethod())) {
            changed.add("authMethod");
        }
        if (!eq(before.scope(), draft.scope())) {
            changed.add("scope");
        }
        if (!eq(before.audience(), draft.audience())) {
            changed.add("audience");
        }
        if (!before.allowedPropagationModes().equals(
                draft.allowedPropagationModes() == null
                        ? List.of("NONE")
                        : draft.allowedPropagationModes())) {
            changed.add("allowedPropagationModes");
        }
        if (!eq(before.status(), draft.status())) {
            changed.add("status");
        }
        if (!eq(before.revocationUrl(), draft.revocationUrl())) {
            changed.add("revocationUrl");
        }
        return changed.isEmpty() ? "none"
                : String.join(",", changed);
    }

    private static boolean eq(String a, String b) {
        String left = a == null || a.isBlank() ? null : a.trim();
        String right = b == null || b.isBlank() ? null : b.trim();
        return java.util.Objects.equals(left, right);
    }

    private static String tokenHost(String tokenUrl) {
        try {
            String host = URI.create(tokenUrl).getHost();
            return host == null ? "-" : host;
        } catch (Exception e) {
            return "-";
        }
    }

    /**
     * Parse the payload strictly: only the registration fields.
     * A plain-secret field is rejected by name without its value
     * ever reaching a log, audit row or response.
     */
    private static OAuthClientAdmin.ClientDraft draft(
            Map<String, Object> body) {
        if (body == null) {
            throw HubException.invalid(
                    "OAuth client payload is required");
        }
        for (String field : body.keySet()) {
            if (!FIELDS.contains(field)) {
                throw HubException.invalid("Unknown field '"
                        + field + "': the client secret itself is "
                        + "never accepted here, only "
                        + "clientSecretRef");
            }
        }
        return new OAuthClientAdmin.ClientDraft(
                text(body, "displayName", false),
                text(body, "tokenUrl", true),
                text(body, "tokenExchangeUrl", false),
                text(body, "clientId", true),
                text(body, "clientSecretRef", true),
                text(body, "authMethod", false),
                text(body, "scope", false),
                text(body, "audience", false),
                modes(body),
                text(body, "status", false),
                text(body, "revocationUrl", false));
    }

    private static List<String> modes(Map<String, Object> body) {
        Object value = body.get("allowedPropagationModes");
        if (value == null) {
            return null;
        }
        if (!(value instanceof List<?> list)) {
            throw HubException.invalid(
                    "allowedPropagationModes must be an array");
        }
        List<String> modes = new ArrayList<>();
        for (Object item : list) {
            if (!(item instanceof String mode)) {
                throw HubException.invalid(
                        "allowedPropagationModes must be an "
                                + "array of strings");
            }
            modes.add(mode);
        }
        return modes;
    }

    private static Long expectedVersion(Map<String, Object> body) {
        Object value = body == null ? null
                : body.get("expectedVersion");
        if (value == null) {
            return null;
        }
        if (value instanceof Number number) {
            return number.longValue();
        }
        throw HubException.invalid(
                "expectedVersion must be a number");
    }

    private static String text(Map<String, Object> body,
                               String field, boolean required) {
        Object value = body.get(field);
        if (value == null) {
            if (required) {
                throw HubException.invalid(field + " is required");
            }
            return null;
        }
        if (!(value instanceof String text)) {
            throw HubException.invalid(
                    field + " must be a string");
        }
        return text;
    }

    private static void require(HeaderAccessService.Identity identity,
                                boolean write) {
        List<String> groups = List.copyOf(identity.groups());
        boolean allowed = write
                ? HubAccessControl.canWrite(groups, PERM_OAUTH_WRITE)
                : HubAccessControl.canWrite(groups, PERM_OAUTH_READ)
                        || HubAccessControl.canWrite(groups,
                                PERM_OAUTH_WRITE);
        if (!allowed) {
            throw HubException.forbidden();
        }
    }

    /** Registration view; the secret reference is safe to show,
     * the secret value is not part of this surface at all. */
    static Map<String, Object> view(OAuthClientAdmin.Client client) {
        return view(client, null);
    }

    static Map<String, Object> view(
            OAuthClientAdmin.Client client,
            OAuthClientAdmin.RevocationSummary revocation) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("clientKey", client.clientKey());
        body.put("displayName", client.displayName());
        body.put("tokenUrl", client.tokenUrl());
        body.put("tokenExchangeUrl", client.tokenExchangeUrl());
        body.put("clientId", client.clientId());
        body.put("clientSecretRef", client.clientSecretRef());
        body.put("authMethod", client.authMethod());
        body.put("scope", client.scope());
        body.put("audience", client.audience());
        body.put("allowedPropagationModes",
                client.allowedPropagationModes());
        body.put("status", client.status());
        body.put("version", client.version());
        body.put("createdBy", client.createdBy());
        body.put("updatedBy", client.updatedBy());
        body.put("createdAt", client.createdAt() == null ? null
                : client.createdAt().toString());
        body.put("updatedAt", client.updatedAt() == null ? null
                : client.updatedAt().toString());
        body.put("revocationUrl", client.revocationUrl());
        if (revocation != null) {
            Map<String, Object> counts = new LinkedHashMap<>();
            counts.put("pending", revocation.pending());
            counts.put("revoked", revocation.revoked());
            counts.put("unsupported", revocation.unsupported());
            body.put("tokenRevocation", counts);
        }
        return body;
    }

    private static <T> T call(java.util.function.Supplier<T> work) {
        try {
            return work.get();
        } catch (OAuthClientException e) {
            throw map(e);
        }
    }

    private static HubException map(OAuthClientException e) {
        return switch (e.kind()) {
            case INVALID -> HubException.invalid(e.getMessage());
            case NOT_FOUND -> HubException.notFound("OAuth client");
            case CONFLICT -> new HubException(ERR_CONFLICT, 409,
                    e.getMessage());
            case ACTIVE -> new HubException(ERR_ACTIVE, 409,
                    e.getMessage());
        };
    }
}

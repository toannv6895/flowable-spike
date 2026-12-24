package com.example.spike.hub.api;

import java.util.Map;

import com.example.spike.hub.application.HubAccessControl;
import com.example.spike.hub.application.HubOAuthClientService;
import com.example.spike.kernel.http.ApiHeaders;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/**
 * Hub OAuth2 client admin (design 2026-12-24 §3.3),
 * tenant-scoped:
 * <ul>
 *   <li>GET /api/hub/oauth-clients -&gt; {items:[metadata],
 *       total}</li>
 *   <li>GET /api/hub/oauth-clients/{key} -&gt; metadata</li>
 *   <li>PUT /api/hub/oauth-clients/{key} {displayName?,
 *       tokenUrl, tokenExchangeUrl?, clientId, clientSecretRef,
 *       authMethod?, scope?, audience?,
 *       allowedPropagationModes?, status?, expectedVersion?,
 *       revocationUrl?}
 *       -&gt; metadata + tokenRevocation counts; absent
 *       expectedVersion is create-only (existing key 409), a
 *       stale version is 409. Disabling or rotating a
 *       credential-bearing field revokes minted tokens
 *       (denylist immediately, RFC 7009 at revocationUrl
 *       when registered)</li>
 *   <li>DELETE /api/hub/oauth-clients/{key} -&gt; {clientKey,
 *       deleted}; only when DISABLED, ACTIVE is 409</li>
 * </ul>
 * {@code clientSecretRef} is {@code secret://tenant/<name>} or
 * {@code secret://<name>}; a plain client secret is never
 * accepted, stored or returned. Gate hub:oauth:read/write
 * (operator/admin default; the read-only role does not pass —
 * see {@link HubOAuthClientService}). Another tenant's client
 * is 404, indistinguishable from missing. Paths are declared
 * here, not in {@link ApiPaths}, to keep this slice disjoint
 * from the Hub instances slice.
 */
@RestController
public class HubOAuthClientController {

    static final String CLIENTS = "/api/hub/oauth-clients";
    static final String CLIENT = CLIENTS + "/{key}";

    private final HubOAuthClientService clients;
    private final HubAccessControl access;

    public HubOAuthClientController(HubOAuthClientService clients,
                                    HubAccessControl access) {
        this.clients = clients;
        this.access = access;
    }

    @GetMapping(CLIENTS)
    public Map<String, Object> list(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        var identity = access.requireAnyHub(user, tenant, groups);
        return clients.list(identity);
    }

    @GetMapping(CLIENT)
    public Map<String, Object> get(
            @PathVariable String key,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        var identity = access.requireAnyHub(user, tenant, groups);
        return clients.get(identity, key);
    }

    @PutMapping(CLIENT)
    public Map<String, Object> put(
            @PathVariable String key,
            @RequestBody(required = false) Map<String, Object> body,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        var identity = access.requireAnyHub(user, tenant, groups);
        return clients.put(identity, key, body);
    }

    @DeleteMapping(CLIENT)
    public Map<String, Object> delete(
            @PathVariable String key,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        var identity = access.requireAnyHub(user, tenant, groups);
        return clients.delete(identity, key);
    }
}

package com.example.spike.hub.api;

import java.util.Map;

import com.example.spike.hub.application.HubAccessControl;
import com.example.spike.hub.application.HubSecretService;
import com.example.spike.kernel.http.ApiHeaders;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/**
 * Hub tenant-secret admin (design §5.2), write-only:
 * <ul>
 *   <li>GET /api/hub/secrets -&gt; {items:[{name, reference,
 *       version, createdBy, updatedBy, createdAt, updatedAt}],
 *       total} — metadata only, never a value</li>
 *   <li>PUT /api/hub/secrets/{name} {value} -&gt; metadata;
 *       rotate is PUT again (version+1)</li>
 *   <li>DELETE /api/hub/secrets/{name} -&gt; {name, deleted}</li>
 * </ul>
 * Gate hub:secret:read/write (operator/admin default; the
 * read-only role does not pass — see {@link HubSecretService}).
 * Another tenant's secret is 404, indistinguishable from missing.
 * Paths are declared here, not in {@link ApiPaths}, to keep this
 * slice disjoint from the Hub instances slice.
 */
@RestController
public class HubSecretController {

    static final String SECRETS = "/api/hub/secrets";
    static final String SECRET = SECRETS + "/{name}";

    private final HubSecretService secrets;
    private final HubAccessControl access;

    public HubSecretController(HubSecretService secrets,
                               HubAccessControl access) {
        this.secrets = secrets;
        this.access = access;
    }

    @GetMapping(SECRETS)
    public Map<String, Object> list(
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        var identity = access.requireAnyHub(user, tenant, groups);
        return secrets.list(identity);
    }

    @PutMapping(SECRET)
    public Map<String, Object> put(
            @PathVariable String name,
            @RequestBody(required = false) Map<String, Object> body,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        var identity = access.requireAnyHub(user, tenant, groups);
        return secrets.put(identity, name,
                body == null ? null : body.get("value"));
    }

    @DeleteMapping(SECRET)
    public Map<String, Object> delete(
            @PathVariable String name,
            @RequestHeader(value = ApiHeaders.USER, required = false)
            String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false)
            String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false)
            String groups) {
        var identity = access.requireAnyHub(user, tenant, groups);
        return secrets.delete(identity, name);
    }
}

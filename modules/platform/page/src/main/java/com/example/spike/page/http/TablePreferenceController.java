package com.example.spike.page.http;

import com.example.spike.web.api.HeaderAccessService;
import com.example.spike.page.application.TablePreferenceService;
import com.example.spike.page.domain.ErrorCodes;
import com.example.spike.page.api.PageException;
import com.example.spike.kernel.http.ApiHeaders;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Persisted grid layout (contract addendum section 6), extending
 * table-preferences: personal layout with the personal > role >
 * tenant > element default chain, admin/DESIGN defaults under
 * .../default, read-only sharing under /shares/{shareId}
 * (copy-to-own, owner/admin revoke, cross-tenant 404). Tenant and
 * user come from the principal only; anonymous is rejected 403.
 */
@RestController
@RequestMapping("/api/table-preferences")
public class TablePreferenceController {

    private final TablePreferenceService service;
    private final HeaderAccessService accessControl;
    private final ObjectMapper mapper = new ObjectMapper();

    public TablePreferenceController(TablePreferenceService service,
                                     HeaderAccessService accessControl) {
        this.service = service;
        this.accessControl = accessControl;
    }

    @GetMapping("/{scopeKey}/{componentId}")
    public JsonNode get(@PathVariable String scopeKey,
            @PathVariable String componentId,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        var id = requireUser(user, tenant, groups);
        return service.get(id.effectiveTenant(), id.userId(), id.groups(),
                scopeKey, componentId);
    }

    @PutMapping("/{scopeKey}/{componentId}")
    public JsonNode put(@PathVariable String scopeKey,
            @PathVariable String componentId,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @RequestBody(required = false) JsonNode body) {
        var id = requireUser(user, tenant, groups);
        return service.put(id.effectiveTenant(), id.userId(), scopeKey,
                componentId, body);
    }

    @DeleteMapping("/{scopeKey}/{componentId}")
    public ResponseEntity<Void> delete(@PathVariable String scopeKey,
            @PathVariable String componentId,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        var id = requireUser(user, tenant, groups);
        service.delete(id.effectiveTenant(), id.userId(), scopeKey,
                componentId);
        return ResponseEntity.noContent().build();
    }

    @PutMapping("/{scopeKey}/{componentId}/default")
    public JsonNode putDefault(@PathVariable String scopeKey,
            @PathVariable String componentId,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @RequestBody(required = false) JsonNode body) {
        var id = requireUser(user, tenant, groups);
        return service.putDefault(id.effectiveTenant(), id.userId(),
                id.groups(), scopeKey, componentId, body);
    }

    @DeleteMapping("/{scopeKey}/{componentId}/default")
    public ResponseEntity<Void> deleteDefault(@PathVariable String scopeKey,
            @PathVariable String componentId,
            @RequestParam(required = false) String target,
            @RequestParam(required = false) String role,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        var id = requireUser(user, tenant, groups);
        service.deleteDefault(id.effectiveTenant(), id.userId(), id.groups(),
                scopeKey, componentId, target, role);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/{scopeKey}/{componentId}/shares")
    public ResponseEntity<JsonNode> share(@PathVariable String scopeKey,
            @PathVariable String componentId,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
            @RequestBody(required = false) JsonNode body) {
        var id = requireUser(user, tenant, groups);
        return ResponseEntity.status(HttpStatus.CREATED).body(service.share(
                id.effectiveTenant(), id.userId(), scopeKey, componentId,
                body));
    }

    @GetMapping("/shares/{shareId}")
    public JsonNode getShare(@PathVariable String shareId,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        var id = requireUser(user, tenant, groups);
        return service.getShare(id.effectiveTenant(), shareId);
    }

    @PostMapping("/shares/{shareId}/copy")
    public JsonNode copyShare(@PathVariable String shareId,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        var id = requireUser(user, tenant, groups);
        return service.copyShare(id.effectiveTenant(), id.userId(), shareId);
    }

    @DeleteMapping("/shares/{shareId}")
    public ResponseEntity<Void> revokeShare(@PathVariable String shareId,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        var id = requireUser(user, tenant, groups);
        service.revokeShare(id.effectiveTenant(), id.userId(), id.groups(),
                shareId);
        return ResponseEntity.noContent().build();
    }

    /** Contract error shape: {code, message, errors[]?, current?}. */
    @ExceptionHandler(TablePreferenceService.LayoutException.class)
    public ResponseEntity<JsonNode> handleLayout(
            TablePreferenceService.LayoutException e) {
        ObjectNode body = mapper.createObjectNode();
        body.put("code", e.code());
        body.put("errorCode", e.code());
        body.put("message", e.getMessage());
        if (!e.problems().isEmpty()) {
            var errors = mapper.createArrayNode();
            e.problems().forEach(p -> {
                ObjectNode node = mapper.createObjectNode();
                node.put("path", p.path());
                node.put("code", p.code());
                node.put("message", p.message());
                errors.add(node);
            });
            body.set("errors", errors);
        }
        if (e.current() != null) {
            body.set("current", e.current());
        }
        return ResponseEntity.status(e.status()).body(body);
    }

    private HeaderAccessService.Identity requireUser(String user,
            String tenant, String groups) {
        var identity = accessControl.identity(user, tenant, groups);
        if (identity.userId() == null || identity.userId().isBlank()) {
            throw new PageException(ErrorCodes.FORBIDDEN, 403,
                    "An identified user is required for table preferences");
        }
        return identity;
    }
}

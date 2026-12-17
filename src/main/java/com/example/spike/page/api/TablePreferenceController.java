package com.example.spike.page.api;

import com.example.spike.form.application.FormAccessControl;
import com.example.spike.page.application.TablePreferenceService;
import com.example.spike.page.domain.ErrorCodes;
import com.example.spike.page.domain.PageException;
import com.example.spike.serviceregistry.api.ApiHeaders;
import tools.jackson.databind.JsonNode;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Per-user datatable preferences shared by Form and Page tables:
 * GET/PUT/DELETE /api/table-preferences/{scopeKey}/{componentId}
 * where scopeKey is the page/form definition key. Any identified user
 * may manage their own preferences (tenant-scoped); anonymous/system
 * identity without a user id is rejected.
 */
@RestController
@RequestMapping("/api/table-preferences")
public class TablePreferenceController {

    private final TablePreferenceService service;
    private final FormAccessControl accessControl;

    public TablePreferenceController(TablePreferenceService service,
                                     FormAccessControl accessControl) {
        this.service = service;
        this.accessControl = accessControl;
    }

    @GetMapping("/{scopeKey}/{componentId}")
    public JsonNode get(@PathVariable String scopeKey,
                        @PathVariable String componentId,
                        @RequestHeader(value = ApiHeaders.USER, required = false) String user,
                        @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
                        @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        var identity = requireUser(user, tenant, groups);
        return service.get(identity.effectiveTenant(), identity.userId(),
                scopeKey, componentId);
    }

    @PutMapping("/{scopeKey}/{componentId}")
    public JsonNode put(@PathVariable String scopeKey,
                        @PathVariable String componentId,
                        @RequestHeader(value = ApiHeaders.USER, required = false) String user,
                        @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
                        @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
                        @RequestBody(required = false) JsonNode preference) {
        var identity = requireUser(user, tenant, groups);
        return service.put(identity.effectiveTenant(), identity.userId(),
                scopeKey, componentId, preference);
    }

    @DeleteMapping("/{scopeKey}/{componentId}")
    public ResponseEntity<Void> delete(
            @PathVariable String scopeKey,
            @PathVariable String componentId,
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        var identity = requireUser(user, tenant, groups);
        service.delete(identity.effectiveTenant(), identity.userId(),
                scopeKey, componentId);
        return ResponseEntity.noContent().build();
    }

    private FormAccessControl.Identity requireUser(String user, String tenant,
                                                   String groups) {
        var identity = accessControl.identity(user, tenant, groups);
        if (identity.userId() == null || identity.userId().isBlank()) {
            throw new PageException(ErrorCodes.FORBIDDEN, 403,
                    "An identified user is required for table preferences");
        }
        return identity;
    }
}

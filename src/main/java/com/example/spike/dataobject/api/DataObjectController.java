package com.example.spike.dataobject.api;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.example.spike.dataobject.application.DataObjectDefinitionService;
import com.example.spike.dataobject.application.DataObjectInstanceService;
import com.example.spike.dataobject.domain.DataObjectDefaults;
import com.example.spike.dataobject.domain.DataObjectDefinition;
import com.example.spike.dataobject.domain.DataObjectInstance;
import com.example.spike.dataobject.infrastructure.persistence.AuditLogEntity;
import com.example.spike.serviceregistry.api.ApiHeaders;
import com.example.spike.dataobject.domain.ErrorCodes;
import com.example.spike.dataobject.domain.DataObjectException;
import com.example.spike.serviceregistry.application.CurrentUserContext;
import com.example.spike.serviceregistry.application.ManagementAccessControl;
import tools.jackson.databind.JsonNode;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Data Object management + runtime API. Identity headers stand in for OIDC. */
@RestController
@RequestMapping(ApiPaths.BASE)
public class DataObjectController {

    private final DataObjectDefinitionService definitionService;
    private final DataObjectInstanceService instanceService;
    private final CurrentUserContext userContext;
    private final ManagementAccessControl accessControl;

    public DataObjectController(DataObjectDefinitionService definitionService,
                                DataObjectInstanceService instanceService,
                                CurrentUserContext userContext,
                                ManagementAccessControl accessControl) {
        this.definitionService = definitionService;
        this.instanceService = instanceService;
        this.userContext = userContext;
        this.accessControl = accessControl;
    }

    private ManagementAccessControl.Identity requireDesign(String user, String tenant, String groups) {
        var identity = accessControl.identity(user, tenant, groups);
        accessControl.requireDesign(identity, () -> new DataObjectException(
                ErrorCodes.FORBIDDEN, 403, "Permission access-design is required"));
        return identity;
    }

    private void authenticate(String user, String tenant, String groups) {
        userContext.set(new CurrentUserContext.Principal(
                user == null ? DataObjectDefaults.ANONYMOUS_USER : user,
                tenant == null ? DataObjectDefaults.DEFAULT_TENANT : tenant,
                groups == null || groups.isBlank() ? Set.of() : Set.of(groups.split(","))));
    }

    @GetMapping(ApiPaths.DEFINITIONS)
    public List<DataObjectDefinition> listDefinitions(
            @RequestHeader(value = ApiHeaders.USER, required = false) String user,
            @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
            @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        var identity = requireDesign(user, tenant, groups);
        return definitionService.list(accessControl.tenantForRead(identity, tenant, DataObjectDefaults.DEFAULT_TENANT));
    }

    @GetMapping(ApiPaths.DEFINITION)
    public DataObjectDefinition getDefinition(@PathVariable String key,
                                              @RequestHeader(value = ApiHeaders.USER, required = false) String user,
                                              @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
                                              @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        var identity = requireDesign(user, tenant, groups);
        return definitionService.getRequired(
                accessControl.tenantForRead(identity, tenant, DataObjectDefaults.DEFAULT_TENANT), key);
    }

    @PostMapping(ApiPaths.DEFINITIONS)
    public DataObjectDefinition deploy(@RequestHeader(value = ApiHeaders.USER, required = false) String user,
                                       @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
                                       @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
                                       @RequestBody DataObjectDefinition definition) {
        var identity = requireDesign(user, tenant, groups);
        return definitionService.deploy(definition.withTenant(accessControl.tenantForWrite(
                identity, definition.tenantId(), DataObjectDefaults.DEFAULT_TENANT)));
    }

    @DeleteMapping(ApiPaths.DEFINITION)
    public ResponseEntity<Void> deleteDefinition(@PathVariable String key,
                                                 @RequestHeader(value = ApiHeaders.USER, required = false) String user,
                                                 @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
                                                 @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        var identity = requireDesign(user, tenant, groups);
        definitionService.delete(
                accessControl.tenantForRead(identity, tenant, DataObjectDefaults.DEFAULT_TENANT), key);
        return ResponseEntity.noContent().build();
    }

    @PostMapping(ApiPaths.INSTANCES)
    public DataObjectInstance create(@PathVariable String key, @RequestBody JsonNode data,
                                     @RequestHeader(value = ApiHeaders.USER, required = false) String user,
                                     @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
                                     @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        authenticate(user, tenant, groups);
        try {
            return instanceService.create(key, data);
        } finally {
            userContext.clear();
        }
    }

    @GetMapping(ApiPaths.INSTANCES)
    public DataObjectInstance.Page search(@PathVariable String key,
                                          @RequestHeader(value = ApiHeaders.USER, required = false) String user,
                                          @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
                                          @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
                                          @RequestParam(defaultValue = "") String q,
                                          @RequestParam(defaultValue = "0") int page,
                                          @RequestParam(defaultValue = "20") int size,
                                          @RequestParam Map<String, String> params) {
        authenticate(user, tenant, groups);
        try {
            Map<String, String> filters = new HashMap<>(params);
            filters.keySet().removeAll(Set.of("q", "page", "size"));
            return instanceService.search(key, q, filters, page, size);
        } finally {
            userContext.clear();
        }
    }

    @GetMapping(ApiPaths.INSTANCE)
    public DataObjectInstance get(@PathVariable String key, @PathVariable Long id,
                                  @RequestHeader(value = ApiHeaders.USER, required = false) String user,
                                  @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
                                  @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        authenticate(user, tenant, groups);
        try {
            return instanceService.get(key, id);
        } finally {
            userContext.clear();
        }
    }

    @PutMapping(ApiPaths.INSTANCE)
    public DataObjectInstance update(@PathVariable String key, @PathVariable Long id, @RequestBody JsonNode data,
                                     @RequestHeader(value = ApiHeaders.USER, required = false) String user,
                                     @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
                                     @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        authenticate(user, tenant, groups);
        try {
            return instanceService.update(key, id, data);
        } finally {
            userContext.clear();
        }
    }

    @DeleteMapping(ApiPaths.INSTANCE)
    public ResponseEntity<Void> delete(@PathVariable String key, @PathVariable Long id,
                                       @RequestHeader(value = ApiHeaders.USER, required = false) String user,
                                       @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
                                       @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        authenticate(user, tenant, groups);
        try {
            instanceService.delete(key, id);
            return ResponseEntity.noContent().build();
        } finally {
            userContext.clear();
        }
    }

    @GetMapping(ApiPaths.LOOKUP)
    public DataObjectInstance lookup(@PathVariable String key, @RequestParam String externalId,
                                     @RequestHeader(value = ApiHeaders.USER, required = false) String user,
                                     @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
                                     @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        authenticate(user, tenant, groups);
        try {
            return instanceService.lookup(key, externalId);
        } finally {
            userContext.clear();
        }
    }

    @PostMapping(ApiPaths.LINKS)
    public DataObjectInstance.IdentityLink addLink(@PathVariable Long id, @RequestBody LinkRequest request,
                                                   @RequestHeader(value = ApiHeaders.USER, required = false) String user,
                                                   @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
                                                   @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        authenticate(user, tenant, groups);
        try {
            return instanceService.addLink(id, request.linkType(), request.targetType(), request.targetId());
        } finally {
            userContext.clear();
        }
    }

    @GetMapping(ApiPaths.LINKS)
    public List<DataObjectInstance.IdentityLink> links(@PathVariable Long id,
                                                       @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant) {
        authenticate(null, tenant, null);
        try {
            return instanceService.links(id);
        } finally {
            userContext.clear();
        }
    }

    @GetMapping(ApiPaths.AUDIT)
    public List<AuditLogEntity> audit(@RequestHeader(value = ApiHeaders.USER, required = false) String user,
                                      @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
                                      @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        var identity = requireDesign(user, tenant, groups);
        authenticate(user, accessControl.tenantForRead(identity, tenant, DataObjectDefaults.DEFAULT_TENANT), groups);
        try {
            return instanceService.auditLog();
        } finally {
            userContext.clear();
        }
    }
}

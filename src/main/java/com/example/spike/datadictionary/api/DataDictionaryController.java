package com.example.spike.datadictionary.api;

import java.util.List;
import java.util.Map;

import com.example.spike.datadictionary.application.DataDictionaryService;
import com.example.spike.datadictionary.domain.DataDictionaryDefinition;
import com.example.spike.datadictionary.domain.DataDictionaryException;
import com.example.spike.datadictionary.domain.DictionaryDefaults;
import com.example.spike.datadictionary.domain.ErrorCodes;
import com.example.spike.serviceregistry.application.ManagementAccessControl;
import com.example.spike.serviceregistry.api.ApiHeaders;
import tools.jackson.databind.JsonNode;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Data Dictionary management + value validation API. Identity headers stand in for OIDC. */
@RestController
@RequestMapping(ApiPaths.BASE)
public class DataDictionaryController {

    private final DataDictionaryService service;
    private final ManagementAccessControl accessControl;

    public DataDictionaryController(DataDictionaryService service,
                                    ManagementAccessControl accessControl) {
        this.service = service;
        this.accessControl = accessControl;
    }

    private ManagementAccessControl.Identity requireDesign(String user, String tenant, String groups) {
        var identity = accessControl.identity(user, tenant, groups);
        accessControl.requireDesign(identity, () -> new DataDictionaryException(
                ErrorCodes.FORBIDDEN, 403, "Permission access-design is required"));
        return identity;
    }

    @GetMapping(ApiPaths.DEFINITIONS)
    public List<DataDictionaryDefinition> list(@RequestHeader(value = ApiHeaders.USER, required = false) String user,
                                               @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
                                               @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        var identity = requireDesign(user, tenant, groups);
        return service.list(accessControl.tenantForRead(identity, tenant, DictionaryDefaults.DEFAULT_TENANT));
    }

    @GetMapping(ApiPaths.DEFINITION)
    public DataDictionaryDefinition get(@PathVariable String key,
                                        @RequestHeader(value = ApiHeaders.USER, required = false) String user,
                                        @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
                                        @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
                                        @RequestParam(required = false) Integer version) {
        var identity = requireDesign(user, tenant, groups);
        return service.getRequired(
                accessControl.tenantForRead(identity, tenant, DictionaryDefaults.DEFAULT_TENANT), key, version);
    }

    @PostMapping(ApiPaths.DEFINITIONS)
    public DataDictionaryDefinition deploy(@RequestHeader(value = ApiHeaders.USER, required = false) String user,
                                           @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
                                           @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
                                           @RequestBody DataDictionaryDefinition definition) {
        var identity = requireDesign(user, tenant, groups);
        return service.deploy(definition.withTenant(accessControl.tenantForWrite(
                identity, definition.tenantId(), DictionaryDefaults.DEFAULT_TENANT)));
    }

    @DeleteMapping(ApiPaths.DEFINITION)
    public ResponseEntity<Void> delete(@PathVariable String key,
                                       @RequestHeader(value = ApiHeaders.USER, required = false) String user,
                                       @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
                                       @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        var identity = requireDesign(user, tenant, groups);
        service.delete(accessControl.tenantForRead(identity, tenant, DictionaryDefaults.DEFAULT_TENANT), key);
        return ResponseEntity.noContent().build();
    }

    @PostMapping(ApiPaths.VALIDATE)
    public Map<String, Object> validate(@PathVariable String key, @PathVariable String typeName,
                                        @RequestHeader(value = ApiHeaders.USER, required = false) String user,
                                        @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
                                        @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups,
                                        @RequestBody JsonNode value) {
        var identity = requireDesign(user, tenant, groups);
        List<String> errors = service.validateValue(
                accessControl.tenantForRead(identity, tenant, DictionaryDefaults.DEFAULT_TENANT), key, typeName, value);
        return Map.of("valid", errors.isEmpty(), "errors", errors);
    }
}

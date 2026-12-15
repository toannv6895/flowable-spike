package com.example.spike.serviceregistry.api;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.example.spike.serviceregistry.application.CurrentUserContext;
import com.example.spike.serviceregistry.application.OpenApiImporter;
import com.example.spike.serviceregistry.application.ServiceDefinitionService;
import com.example.spike.serviceregistry.application.ServiceExecutionService;
import com.example.spike.serviceregistry.domain.ExecutionStatuses;
import com.example.spike.serviceregistry.domain.RegistryDefaults;
import com.example.spike.serviceregistry.domain.ServiceDefinition;
import com.example.spike.serviceregistry.infrastructure.persistence.ExecutionLogEntity;
import com.example.spike.serviceregistry.infrastructure.persistence.ExecutionLogRepository;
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

/**
 * Management + runtime API for the Service Registry: definition CRUD/deploy,
 * test/preview, form-binding search/lookup, execution logs, OpenAPI import.
 * Identity headers stand in for the platform OIDC security context.
 */
@RestController
@RequestMapping(ApiPaths.BASE)
public class ServiceRegistryController {

    private final ServiceDefinitionService definitionService;
    private final ServiceExecutionService executionService;
    private final ExecutionLogRepository logRepository;
    private final CurrentUserContext userContext;
    private final OpenApiImporter openApiImporter;

    public ServiceRegistryController(ServiceDefinitionService definitionService,
                                     ServiceExecutionService executionService,
                                     ExecutionLogRepository logRepository, CurrentUserContext userContext,
                                     OpenApiImporter openApiImporter) {
        this.definitionService = definitionService;
        this.executionService = executionService;
        this.logRepository = logRepository;
        this.userContext = userContext;
        this.openApiImporter = openApiImporter;
    }

    private void authenticate(String user, String tenant, String groups) {
        userContext.set(new CurrentUserContext.Principal(
                user == null ? RegistryDefaults.ANONYMOUS_USER : user,
                tenant == null ? RegistryDefaults.DEFAULT_TENANT : tenant,
                groups == null || groups.isBlank() ? Set.of() : Set.of(groups.split(","))));
    }

    @GetMapping(ApiPaths.DEFINITIONS)
    public List<ServiceDefinition> list(@RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant) {
        return definitionService.list(tenant);
    }

    @GetMapping(ApiPaths.DEFINITION)
    public ServiceDefinition get(@PathVariable String key,
                                 @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
                                 @RequestParam(required = false) Integer version) {
        return definitionService.getRequired(tenant, key, version);
    }

    @PostMapping(ApiPaths.DEFINITIONS)
    public ServiceDefinition deploy(@RequestBody ServiceDefinition definition) {
        return definitionService.deploy(definition);
    }

    @DeleteMapping(ApiPaths.DEFINITION)
    public ResponseEntity<Void> delete(@PathVariable String key,
                                       @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant) {
        definitionService.delete(tenant, key);
        return ResponseEntity.noContent().build();
    }

    /** Test/preview an operation without deploying a process (Design test runner). */
    @PostMapping(ApiPaths.OPERATION_TEST)
    public JsonNode test(@PathVariable String key, @PathVariable String operation,
                         @RequestBody TestOperationRequest request,
                         @RequestHeader(value = ApiHeaders.USER, required = false) String user,
                         @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
                         @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        authenticate(user, tenant, groups);
        try {
            return executionService.executeRaw(key, operation,
                    request.inputs() == null ? Map.of() : request.inputs());
        } finally {
            userContext.clear();
        }
    }

    /** Form binding: Service Model Select / Data Table search + lookup. */
    @GetMapping(ApiPaths.OPERATION_SEARCH)
    public JsonNode search(@PathVariable String key, @PathVariable String operation,
                           @RequestParam Map<String, String> params,
                           @RequestHeader(value = ApiHeaders.USER, required = false) String user,
                           @RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant,
                           @RequestHeader(value = ApiHeaders.GROUPS, required = false) String groups) {
        authenticate(user, tenant, groups);
        try {
            Map<String, Object> inputs = new HashMap<>(params);
            return executionService.executeRaw(key, operation, inputs);
        } finally {
            userContext.clear();
        }
    }

    @GetMapping(ApiPaths.LOGS)
    public List<ExecutionLogEntity> logs(@RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant) {
        return logRepository.findTop100ByTenantIdOrderByCreatedAtDesc(
                tenant == null ? RegistryDefaults.DEFAULT_TENANT : tenant);
    }

    @GetMapping(ApiPaths.METRICS)
    public Map<String, Long> metrics(@RequestHeader(value = ApiHeaders.TENANT, required = false) String tenant) {
        String t = tenant == null ? RegistryDefaults.DEFAULT_TENANT : tenant;
        return Map.of(
                "success", logRepository.countByTenantIdAndStatus(t, ExecutionStatuses.SUCCESS),
                "error", logRepository.countByTenantIdAndStatus(t, ExecutionStatuses.ERROR));
    }

    @PostMapping(ApiPaths.IMPORT_OPENAPI)
    public ServiceDefinition importOpenApi(@RequestParam String key, @RequestBody String openApiJson) {
        return definitionService.deploy(openApiImporter.importDefinition(key, openApiJson));
    }
}

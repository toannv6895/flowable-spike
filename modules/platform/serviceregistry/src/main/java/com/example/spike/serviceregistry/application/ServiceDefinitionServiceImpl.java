package com.example.spike.serviceregistry.application;

import java.util.List;
import java.util.Map;

import com.example.spike.serviceregistry.api.ErrorCodes;
import com.example.spike.serviceregistry.api.ServiceDefinitionService;
import com.example.spike.serviceregistry.domain.OperationTypes;
import com.example.spike.serviceregistry.domain.ParameterTypes;
import com.example.spike.serviceregistry.domain.PropertyKeys;
import com.example.spike.serviceregistry.api.RegistryDefaults;
import com.example.spike.serviceregistry.api.ServiceDefinition;
import com.example.spike.serviceregistry.api.ServiceRegistryException;
import com.example.spike.serviceregistry.api.ServiceTypes;
import com.example.spike.serviceregistry.execution.HttpMethods;
import com.example.spike.serviceregistry.infrastructure.persistence.ServiceDefinitionEntity;
import com.example.spike.serviceregistry.infrastructure.persistence.ServiceDefinitionRepository;
import tools.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Persistent, versioned, tenant-scoped service definitions.
 * Deploying a definition creates a new version; runtime resolves the latest
 * version (or a pinned version) for the tenant.
 */
@Component
public class ServiceDefinitionServiceImpl implements ServiceDefinitionService {

    private static final String SAMPLE_SERVICE_KEY = "customerService";
    private static final String SAMPLE_OPERATION_KEY = "lookupCustomer";

    private final ServiceDefinitionRepository repository;
    private final DefinitionValidator validator;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public ServiceDefinitionServiceImpl(ServiceDefinitionRepository repository, DefinitionValidator validator,
                                    @Value("${" + PropertyKeys.CUSTOMER_SERVICE_BASE_URL + ":"
                                            + PropertyKeys.CUSTOMER_SERVICE_BASE_URL_DEFAULT + "}")
                                    String customerBaseUrl) {
        this.repository = repository;
        this.validator = validator;
        seedSampleDefinition(customerBaseUrl);
    }

    @Override
    @Transactional
    public ServiceDefinition deploy(ServiceDefinition definition) {
        validator.validate(definition);
        String tenant = definition.effectiveTenant();
        int nextVersion = repository
                .findFirstByTenantIdAndServiceKeyOrderByVersionDesc(tenant, definition.key())
                .map(e -> e.getVersion() + 1)
                .orElse(1);
        ServiceDefinition versioned = definition.withVersion(nextVersion);
        try {
            repository.save(new ServiceDefinitionEntity(tenant, definition.key(), nextVersion,
                    objectMapper.writeValueAsString(versioned)));
        } catch (Exception e) {
            throw new ServiceRegistryException(ErrorCodes.DEPLOY_FAILED, 0, e.getMessage());
        }
        return versioned;
    }

    @Override
    public ServiceDefinition getRequired(String tenantId, String key) {
        return getRequired(tenantId, key, null);
    }

    @Override
    public ServiceDefinition getRequired(String tenantId, String key, Integer version) {
        String tenant = RegistryDefaults.tenantOrDefault(tenantId);
        ServiceDefinitionEntity entity = (version == null
                ? repository.findFirstByTenantIdAndServiceKeyOrderByVersionDesc(tenant, key)
                : repository.findByTenantIdAndServiceKeyAndVersion(tenant, key, version))
                .orElseThrow(() -> new ServiceRegistryException(ErrorCodes.SERVICE_NOT_FOUND, 404,
                        "No service definition " + key + " for tenant " + tenant));
        return readDefinition(entity);
    }

    @Override
    public List<ServiceDefinition> list(String tenantId) {
        String tenant = RegistryDefaults.tenantOrDefault(tenantId);
        return repository.findByTenantIdOrderByServiceKeyAscVersionDesc(tenant).stream()
                .map(this::readDefinition)
                .toList();
    }

    @Override
    @Transactional
    public void delete(String tenantId, String key) {
        repository.deleteByTenantIdAndServiceKey(RegistryDefaults.tenantOrDefault(tenantId), key);
    }

    @Override
    public boolean exists(String tenantId, String key) {
        // Exact tenant, no tenantOrDefault and no JSON parsing: this is
        // the existence check the BPMN validator has always run against
        // the repository, so a blank/other tenant matches nothing and a
        // corrupt stored definition still counts as existing.
        return repository.findFirstByTenantIdAndServiceKeyOrderByVersionDesc(tenantId, key)
                .isPresent();
    }

    private ServiceDefinition readDefinition(ServiceDefinitionEntity entity) {
        try {
            return objectMapper.readValue(entity.getDefinitionJson(), ServiceDefinition.class);
        } catch (Exception e) {
            throw new ServiceRegistryException(ErrorCodes.DEFINITION_CORRUPT, 0, e.getMessage());
        }
    }

    private void seedSampleDefinition(String customerBaseUrl) {
        if (repository.findFirstByTenantIdAndServiceKeyOrderByVersionDesc(
                RegistryDefaults.DEFAULT_TENANT, SAMPLE_SERVICE_KEY).isPresent()) {
            return;
        }
        deploy(new ServiceDefinition(
                SAMPLE_SERVICE_KEY, "Customer Service", ServiceTypes.REST, RegistryDefaults.DEFAULT_TENANT, 0,
                customerBaseUrl, ServiceDefinition.AuthProfile.none(), List.of(),
                Map.of(SAMPLE_OPERATION_KEY, new ServiceDefinition.OperationDefinition(
                        SAMPLE_OPERATION_KEY, OperationTypes.LOOKUP, HttpMethods.GET, "/customers/{customerId}",
                        Map.of(), null,
                        List.of(new ServiceDefinition.ParameterDef("customerId", ParameterTypes.STRING, true, null)),
                        List.of(new ServiceDefinition.ParameterDef("name", ParameterTypes.STRING, false, "name"),
                                new ServiceDefinition.ParameterDef("riskTier", ParameterTypes.STRING, false, "risk.tier")),
                        List.of(), null, null, null))));
    }
}

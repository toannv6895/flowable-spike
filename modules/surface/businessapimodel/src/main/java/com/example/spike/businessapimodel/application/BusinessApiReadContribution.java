package com.example.spike.businessapimodel.application;

import java.util.List;

import com.example.spike.design.api.VersionedModelReadContribution;
import com.example.spike.businessapimodel.infrastructure.persistence.BusinessApiDefinitionRepository;
import org.springframework.stereotype.Component;

/**
 * Read contribution of the businessApi model type (step 6b B2):
 * repository only, no definition service, no seed, no write
 * transaction.
 */
@Component
public class BusinessApiReadContribution
        implements VersionedModelReadContribution {

    private final BusinessApiDefinitionRepository repository;

    public BusinessApiReadContribution(
            BusinessApiDefinitionRepository repository) {
        this.repository = repository;
    }

    @Override
    public String type() {
        return "businessApi";
    }

    @Override
    public List<VersionedRow> rows(String tenant) {
        return repository.findByTenantIdOrderByNameAsc(tenant).stream()
                .map(row -> new VersionedRow(row.getModelKey(),
                        row.getName(), row.getVersion(),
                        row.isDeleted(), row.getContentJson()))
                .toList();
    }
}

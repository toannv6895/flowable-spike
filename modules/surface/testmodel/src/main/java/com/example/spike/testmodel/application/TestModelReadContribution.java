package com.example.spike.testmodel.application;

import java.util.List;

import com.example.spike.design.api.VersionedModelReadContribution;
import com.example.spike.testmodel.infrastructure.persistence.TestModelDefinitionRepository;
import org.springframework.stereotype.Component;

/**
 * Read contribution of the test model type (step 6b B2):
 * repository only, no definition service, no seed, no write
 * transaction.
 */
@Component
public class TestModelReadContribution
        implements VersionedModelReadContribution {

    private final TestModelDefinitionRepository repository;

    public TestModelReadContribution(
            TestModelDefinitionRepository repository) {
        this.repository = repository;
    }

    @Override
    public String type() {
        return "test";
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

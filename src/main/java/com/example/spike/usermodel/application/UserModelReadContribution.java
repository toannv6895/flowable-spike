package com.example.spike.usermodel.application;

import java.util.List;

import com.example.spike.design.api.VersionedModelReadContribution;
import com.example.spike.usermodel.infrastructure.persistence.UserModelDefinitionRepository;
import org.springframework.stereotype.Component;

/**
 * Read contribution of the user model type (step 6b B2):
 * repository only, no definition service, no seed, no write
 * transaction.
 */
@Component
public class UserModelReadContribution
        implements VersionedModelReadContribution {

    private final UserModelDefinitionRepository repository;

    public UserModelReadContribution(
            UserModelDefinitionRepository repository) {
        this.repository = repository;
    }

    @Override
    public String type() {
        return "user";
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

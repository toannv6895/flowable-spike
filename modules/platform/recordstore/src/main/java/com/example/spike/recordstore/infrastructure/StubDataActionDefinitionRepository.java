package com.example.spike.recordstore.infrastructure;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Repository;

import com.example.spike.recordstore.api.DataActionDefinition;
import com.example.spike.recordstore.api.ErrorCodes;
import com.example.spike.recordstore.api.RecordStoreException;
import com.example.spike.recordstore.application.DataActionDefinitionRepository;

/**
 * Profile không phải PostgreSQL: định nghĩa hành động trả 503 rõ
 * ràng thay vì giả lập bảng JSONB, app cũ boot nguyên trạng.
 */
@Repository
@Profile("!postgres")
public class StubDataActionDefinitionRepository
        implements DataActionDefinitionRepository {

    private RecordStoreException requiresPostgres() {
        return new RecordStoreException(ErrorCodes.REQUIRES_POSTGRES,
                "Định nghĩa hành động cần PostgreSQL (profile postgres)");
    }

    @Override
    public Optional<DataActionDefinition> findDraft(String tenantId,
                                                    String actionKey) {
        throw requiresPostgres();
    }

    @Override
    public Optional<DataActionDefinition> findPublished(String tenantId,
                                                        String actionKey) {
        throw requiresPostgres();
    }

    @Override
    public Optional<DataActionDefinition> findVersion(String tenantId,
                                                      String actionKey,
                                                      int version) {
        throw requiresPostgres();
    }

    @Override
    public List<DataActionDefinition> findVersions(String tenantId,
                                                   String actionKey) {
        throw requiresPostgres();
    }

    @Override
    public List<String> findActionKeys(String tenantId) {
        throw requiresPostgres();
    }

    @Override
    public int maxVersion(String tenantId, String actionKey) {
        throw requiresPostgres();
    }

    @Override
    public DataActionDefinition upsertDraft(DataActionDefinition draft,
                                            String userId, Instant now) {
        throw requiresPostgres();
    }

    @Override
    public boolean markPublished(DataActionDefinition published,
                                 String userId, Instant now) {
        throw requiresPostgres();
    }

    @Override
    public boolean markRetired(String tenantId, String actionKey,
                               String userId, Instant now) {
        throw requiresPostgres();
    }
}

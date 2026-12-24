package com.example.spike.recordmodel.infrastructure;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import com.example.spike.recordmodel.api.ErrorCodes;
import com.example.spike.recordmodel.api.RecordModelException;
import com.example.spike.recordmodel.api.RecordTypeDefinition;
import com.example.spike.recordmodel.application.RecordDefinitionRepository;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Repository;

/**
 * Profile không phải PostgreSQL (vd H2 dev): định nghĩa bản ghi trả
 * 503 rõ ràng thay vì giả lập bảng JSONB, app cũ boot nguyên trạng
 * (gd1-design.md §3, cổng nghiệm thu §8.8).
 */
@Repository
@Profile("!postgres")
public class StubRecordDefinitionRepository implements RecordDefinitionRepository {

    private RecordModelException requiresPostgres() {
        return new RecordModelException(ErrorCodes.REQUIRES_POSTGRES, 503,
                "Định nghĩa loại bản ghi cần PostgreSQL (profile postgres)");
    }

    @Override
    public Optional<RecordTypeDefinition> findDraft(String tenantId, String typeKey) {
        throw requiresPostgres();
    }

    @Override
    public Optional<RecordTypeDefinition> findPublished(String tenantId, String typeKey) {
        throw requiresPostgres();
    }

    @Override
    public Optional<RecordTypeDefinition> findVersion(String tenantId, String typeKey,
                                                      int version) {
        throw requiresPostgres();
    }

    @Override
    public List<RecordTypeDefinition> findVersions(String tenantId, String typeKey) {
        throw requiresPostgres();
    }

    @Override
    public List<String> findTypeKeys(String tenantId) {
        throw requiresPostgres();
    }

    @Override
    public int maxVersion(String tenantId, String typeKey) {
        throw requiresPostgres();
    }

    @Override
    public RecordTypeDefinition upsertDraft(RecordTypeDefinition draft,
                                            String userId, Instant now) {
        throw requiresPostgres();
    }

    @Override
    public boolean markPublished(RecordTypeDefinition published, String userId,
                                 Instant now) {
        throw requiresPostgres();
    }
}

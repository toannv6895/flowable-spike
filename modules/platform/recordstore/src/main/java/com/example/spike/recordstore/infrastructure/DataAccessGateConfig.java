package com.example.spike.recordstore.infrastructure;

import javax.sql.DataSource;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

import com.example.spike.recordstore.api.SubjectAttributes;
import com.example.spike.recordstore.application.DataAccessPolicyService;

import tools.jackson.databind.ObjectMapper;

/**
 * Nối cổng phân quyền GĐ5: thuộc tính chủ thể mặc định rỗng
 * (fail-closed, chỉ userId/groups từ actor) và tra định nghĩa
 * published cho overload rowMap. Identity/org cấp provider thật
 * bằng bean {@link SubjectAttributes} riêng khi có thuộc tính
 * region/employeeId/orgUnit.
 */
@Configuration
@Profile("postgres")
class DataAccessGateConfig {

    @Bean
    SubjectAttributes subjectAttributes() {
        return SubjectAttributes.empty();
    }

    @Bean
    DataAccessPolicyService.DefinitionLookup definitionLookup(
            DataSource dataSource, ObjectMapper mapper) {
        DefinitionRepository repository = new DefinitionRepository(mapper);
        return (tenantId, typeKey) -> {
            try (var conn = dataSource.getConnection()) {
                return repository.latestPublished(conn, tenantId, typeKey)
                        .map(snapshot -> snapshot.definition())
                        .orElse(null);
            } catch (Exception e) {
                return null;
            }
        };
    }
}

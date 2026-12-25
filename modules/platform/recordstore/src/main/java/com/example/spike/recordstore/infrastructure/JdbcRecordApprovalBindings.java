package com.example.spike.recordstore.infrastructure;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import com.example.spike.recordstore.api.ActorContext;
import com.example.spike.recordstore.api.ErrorCodes;
import com.example.spike.recordstore.api.RecordApprovalBinding;
import com.example.spike.recordstore.api.RecordApprovalBindings;
import com.example.spike.recordstore.api.RecordApprovalPolicy;
import com.example.spike.recordstore.api.RecordStoreException;
import tools.jackson.databind.ObjectMapper;

/**
 * Lưu khai báo duyệt generic (bảng {@code record_approval_binding},
 * migration V63; tạo-if-not-exists cho profile dev không Flyway).
 * Nội dung khai báo ở {@code definition_json} dạng text để cùng một
 * đường JDBC chạy PostgreSQL lẫn H2 dev.
 */
@Component
public class JdbcRecordApprovalBindings
        implements RecordApprovalBindings,
        org.springframework.beans.factory.InitializingBean {

    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper = new ObjectMapper();

    public JdbcRecordApprovalBindings(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void afterPropertiesSet() {
        try {
            jdbc.execute("CREATE TABLE IF NOT EXISTS "
                    + "record_approval_binding ("
                    + "tenant_id text NOT NULL, "
                    + "binding_key text NOT NULL, "
                    + "type_key text NOT NULL, "
                    + "definition_json text NOT NULL, "
                    + "updated_at timestamp NOT NULL, "
                    + "updated_by text NOT NULL, "
                    + "PRIMARY KEY (tenant_id, binding_key))");
        } catch (RuntimeException ignored) {
            // Bảng do Flyway quản ở postgres; lỗi tạo ở đây không
            // được chặn khởi động — đọc/ghi sẽ báo lỗi thật.
        }
    }

    @Override
    public List<RecordApprovalBinding> list(String tenantId) {
        try {
            return jdbc.query("SELECT definition_json FROM "
                    + "record_approval_binding WHERE tenant_id = ? "
                    + "ORDER BY binding_key",
                    (rs, i) -> fromJson(rs.getString(1)), tenantId)
                    .stream().filter(RecordApprovalBinding::enabled)
                    .toList();
        } catch (RuntimeException e) {
            return List.of();
        }
    }

    @Override
    public List<String> tenants() {
        try {
            return jdbc.queryForList("SELECT DISTINCT tenant_id "
                    + "FROM record_approval_binding", String.class);
        } catch (RuntimeException e) {
            return List.of();
        }
    }

    @Override
    public Optional<RecordApprovalBinding> find(String tenantId,
                                                String bindingKey) {
        return list(tenantId).stream()
                .filter(b -> b.bindingKey().equals(bindingKey))
                .findFirst();
    }

    @Override
    public RecordApprovalBinding upsert(ActorContext actor,
                                        RecordApprovalBinding binding) {
        if (!actor.groups().contains("admin")
                && !actor.groups().contains("designer")) {
            throw new RecordStoreException(
                    ErrorCodes.ACCESS_FORBIDDEN,
                    "Chỉ quản trị hoặc người thiết kế khai được "
                            + "hàng đợi duyệt");
        }
        validate(binding);
        String json;
        try {
            json = mapper.writeValueAsString(binding);
        } catch (Exception e) {
            throw new RecordStoreException(ErrorCodes.VALIDATION_FAILED,
                    "Khai báo duyệt chưa đúng hình dạng");
        }
        Timestamp now = Timestamp.from(Instant.now());
        int updated = jdbc.update("UPDATE record_approval_binding "
                + "SET type_key = ?, definition_json = ?, "
                + "updated_at = ?, updated_by = ? "
                + "WHERE tenant_id = ? AND binding_key = ?",
                binding.typeKey(), json, now, actor.userId(),
                actor.tenantId(), binding.bindingKey());
        if (updated == 0) {
            jdbc.update("INSERT INTO record_approval_binding "
                    + "(tenant_id, binding_key, type_key, "
                    + "definition_json, updated_at, updated_by) "
                    + "VALUES (?, ?, ?, ?, ?, ?)",
                    actor.tenantId(), binding.bindingKey(),
                    binding.typeKey(), json, now, actor.userId());
        }
        return binding;
    }

    static void validate(RecordApprovalBinding binding) {
        if (binding == null || blank(binding.bindingKey())
                || blank(binding.typeKey())) {
            throw new RecordStoreException(ErrorCodes.VALIDATION_FAILED,
                    "Khai báo duyệt cần bindingKey và typeKey");
        }
        if (!binding.bindingKey()
                .matches("[A-Za-z][A-Za-z0-9_-]*")) {
            throw new RecordStoreException(ErrorCodes.VALIDATION_FAILED,
                    "bindingKey chỉ gồm chữ/số/_/-");
        }
        if (binding.approverGroups().isEmpty()
                && blank(binding.approverUserField())) {
            throw new RecordStoreException(ErrorCodes.VALIDATION_FAILED,
                    "Khai báo duyệt cần nhóm duyệt hoặc trường "
                            + "người duyệt");
        }
        if (blank(binding.approveActionKey())
                && blank(binding.approveTransition())) {
            throw new RecordStoreException(ErrorCodes.VALIDATION_FAILED,
                    "Khai báo duyệt cần hành động duyệt hoặc "
                            + "chuyển trạng thái duyệt");
        }
        RecordApprovalPolicy policy = binding.policy();
        if (!java.util.Set.of(RecordApprovalPolicy.QUORUM_ANY,
                RecordApprovalPolicy.QUORUM_ALL,
                RecordApprovalPolicy.QUORUM_N_OF_M)
                .contains(policy.quorumMode())) {
            throw new RecordStoreException(ErrorCodes.VALIDATION_FAILED,
                    "quorumMode chỉ gồm ANY/ALL/N_OF_M");
        }
        if (RecordApprovalPolicy.QUORUM_N_OF_M
                .equals(policy.quorumMode())
                && (policy.quorumCount() == null
                        || policy.quorumCount() < 1)) {
            throw new RecordStoreException(ErrorCodes.VALIDATION_FAILED,
                    "Quorum N_OF_M cần quorumCount từ 1");
        }
        if (!java.util.Set.of(
                RecordApprovalPolicy.ON_EXPIRE_ESCALATE_ONLY,
                RecordApprovalPolicy.ON_EXPIRE_EXPIRE)
                .contains(policy.onExpire())) {
            throw new RecordStoreException(ErrorCodes.VALIDATION_FAILED,
                    "onExpire chỉ gồm ESCALATE_ONLY/EXPIRE");
        }
        if (policy.expireHours() != null
                && policy.expireHours() <= 0) {
            throw new RecordStoreException(ErrorCodes.VALIDATION_FAILED,
                    "expireHours phải dương");
        }
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }

    private RecordApprovalBinding fromJson(String json) {
        try {
            return mapper.readValue(json,
                    RecordApprovalBinding.class);
        } catch (Exception e) {
            throw new IllegalStateException(
                    "Khai báo duyệt hỏng trong kho", e);
        }
    }
}
